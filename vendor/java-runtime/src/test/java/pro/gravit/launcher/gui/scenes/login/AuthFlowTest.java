package pro.gravit.launcher.gui.scenes.login;

import org.junit.jupiter.api.Test;
import pro.gravit.launcher.base.Launcher;
import pro.gravit.launcher.base.LauncherConfig;
import pro.gravit.launcher.base.events.request.AuthRequestEvent;
import pro.gravit.launcher.base.request.RequestException;
import pro.gravit.launcher.core.api.method.AuthMethod;
import pro.gravit.launcher.core.api.method.AuthMethodDetails;
import pro.gravit.launcher.core.api.method.details.AuthPasswordDetails;
import pro.gravit.launcher.core.api.method.details.AuthTotpDetails;
import pro.gravit.launcher.core.api.method.password.AuthPlainPassword;
import pro.gravit.launcher.core.api.model.SelfUser;
import pro.gravit.launcher.core.backend.LauncherBackendAPI;
import pro.gravit.launcher.core.backend.LauncherBackendAPIHolder;
import pro.gravit.launcher.gui.core.JavaFXApplication;
import pro.gravit.launcher.gui.core.config.GuiModuleConfig;
import pro.gravit.launcher.gui.core.impl.ContextHelper;
import pro.gravit.launcher.gui.core.impl.GuiObjectsContainer;
import pro.gravit.launcher.gui.scenes.login.methods.AbstractAuthMethod;
import pro.gravit.launcher.runtime.backend.BackendSettings;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

class AuthFlowTest {
    @Test
    void repeatedWrongPasswordsAndSecondFactorRemainSingleFlight() {
        Launcher.setConfig(new LauncherConfig("fixture", null, null, Map.of(), "Fixture"));
        var application = new JavaFXApplication();
        application.guiModuleConfig = new GuiModuleConfig();
        application.guiModuleConfig.lazy = false;
        application.gui = new GuiObjectsContainer(application);
        var scene = new LoginScene(application);
        var accessor = new FixtureAccessor(scene, application);
        var requests = new ArrayList<CompletableFuture<SelfUser>>();
        var savedSession = new BackendSettings();
        var restore = new CompletableFuture<SelfUser>();
        var restores = new AtomicInteger();
        var successes = new AtomicInteger();
        var flow = new AuthFlow(accessor, success -> successes.incrementAndGet());
        flow.authMethods.clear();
        flow.authMethods.put(AuthPasswordDetails.class, new Factor<AuthPasswordDetails>());
        flow.authMethods.put(AuthTotpDetails.class, new Factor<AuthTotpDetails>());
        flow.init(new TestProvider());
        var previous = LauncherBackendAPIHolder.getApi();
        var backend = (LauncherBackendAPI) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{LauncherBackendAPI.class}, (proxy, method, args) -> {
                    if (method.getName().equals("getUserSettings")) return savedSession;
                    if (method.getName().equals("tryAuthorize")) {
                        restores.incrementAndGet();
                        return restore;
                    }
                    assertEquals("authorize", method.getName());
                    var request = new CompletableFuture<SelfUser>();
                    requests.add(request);
                    return request;
                });
        LauncherBackendAPIHolder.setApi(backend);
        try {
            flow.loginWithGui();
            for (int i = 1; i <= 5; i++) {
                clickRepeatedly(flow);
                assertEquals(i, requests.size());
                assertTrue(accessor.submitting);
                requests.getLast().completeExceptionally(new RequestException("auth.wrongpassword"));
                assertFalse(accessor.submitting);
            }
            clickRepeatedly(flow);
            assertEquals(6, requests.size());
            requests.getLast().completeExceptionally(new RequestException(AuthRequestEvent.TWO_FACTOR_NEED_ERROR_MESSAGE));
            assertFalse(accessor.submitting);
            assertEquals(6, requests.size());
            clickRepeatedly(flow);
            assertEquals(7, requests.size());
            requests.getLast().complete(null);
            clickRepeatedly(flow);
            assertEquals(7, requests.size());
            assertEquals(1, successes.get());
            assertEquals(5, accessor.errors.size());

            flow.init(new TestProvider());
            savedSession.auth = new BackendSettings.AuthorizationData();
            savedSession.auth.accessToken = "fixture-token";
            clickRepeatedly(flow);
            assertEquals(1, restores.get());
            assertEquals(7, requests.size());
            restore.completeExceptionally(new RequestException("auth.expiretoken"));
            clickRepeatedly(flow);
            assertEquals(8, requests.size());
            requests.getLast().complete(null);
            assertEquals(2, successes.get());
        } finally {
            LauncherBackendAPIHolder.setApi(previous);
        }
    }

    private static void clickRepeatedly(AuthFlow flow) {
        for (int click = 0; click < 20; click++) flow.loginWithGui();
    }

    private static class FixtureAccessor extends LoginScene.LoginSceneAccessor {
        private final AuthButton button;
        private final List<Throwable> errors = new ArrayList<>();
        private boolean submitting;

        FixtureAccessor(LoginScene scene, JavaFXApplication app) {
            scene.super();
            button = new AuthButton(null, app) {
                @Override void setSubmitting(boolean value) { submitting = value; }
            };
        }

        @Override public AuthButton getAuthButton() { return button; }
        @Override public void setState(AuthButton.AuthButtonState state) {}
        @Override public boolean isEmptyContent() { return true; }
        @Override public void errorHandle(Throwable error) { errors.add(error); }
        @Override public void runInFxThread(ContextHelper.GuiExceptionRunnable runnable) {
            try {
                runnable.call();
            } catch (Throwable error) {
                fail(error);
            }
        }
        @Override <T> void processAuthRequest(CompletableFuture<T> request, Consumer<T> success, Consumer<Throwable> failure) {
            request.whenComplete((result, error) -> {
                if (error == null) success.accept(result);
                else failure.accept(error);
            });
        }
    }

    private static class Factor<T extends AuthMethodDetails> extends AbstractAuthMethod<T> {
        private CompletableFuture<AuthFlow.LoginAndPasswordResult> input;

        @Override public void prepare() {}
        @Override public void reset() {}
        @Override public CompletableFuture<Void> show(T details) { return CompletableFuture.completedFuture(null); }
        @Override public CompletableFuture<AuthFlow.LoginAndPasswordResult> auth(T details) {
            input = new CompletableFuture<>();
            return input;
        }
        @Override public void onAuthClicked() {
            input.complete(new AuthFlow.LoginAndPasswordResult("fixture", new AuthPlainPassword("fixture")));
        }
        @Override public void onUserCancel() { input.cancel(false); }
        @Override public CompletableFuture<Void> hide() { return CompletableFuture.completedFuture(null); }
        @Override public boolean isOverlay() { return false; }
    }

    private static class TestProvider implements AuthMethod {
        public List<AuthMethodDetails> getDetails() { return List.of(new AuthPasswordDetails(), new AuthTotpDetails(6)); }
        public String getName() { return "fixture"; }
        public String getDisplayName() { return "Fixture"; }
        public boolean isVisible() { return true; }
        public Set<String> getFeatures() { return Set.of(); }
    }
}
