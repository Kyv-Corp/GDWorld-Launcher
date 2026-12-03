package pro.gravit.launcher.gui.scenes.login;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import pro.gravit.launcher.base.events.request.AuthRequestEvent;
import pro.gravit.launcher.base.request.RequestException;
import pro.gravit.launcher.core.api.method.AuthMethod;
import pro.gravit.launcher.core.api.method.AuthMethodDetails;
import pro.gravit.launcher.core.api.method.AuthMethodPassword;
import pro.gravit.launcher.core.api.method.details.*;
import pro.gravit.launcher.core.api.method.password.AuthChainPassword;
import pro.gravit.launcher.core.api.model.SelfUser;
import pro.gravit.launcher.core.backend.LauncherBackendAPIHolder;
import pro.gravit.launcher.core.backend.UserSettings;
import pro.gravit.launcher.gui.scenes.login.methods.*;
import pro.gravit.launcher.runtime.backend.BackendSettings;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

public class AuthFlow {

    private static final Logger logger =
            LoggerFactory.getLogger(AuthFlow.class);

    public Map<Class<? extends AuthMethodDetails>, AbstractAuthMethod<? extends AuthMethodDetails>> authMethods = new HashMap<>(
            8);
    private final LoginScene.LoginSceneAccessor accessor;
    private final List<Integer> authFlow = new ArrayList<>();
    private AuthMethod authAvailability;
    private volatile AbstractAuthMethod<AuthMethodDetails> authMethodOnShow;
    private final Consumer<SuccessAuth> onSuccessAuth;
    private CompletableFuture<SuccessAuth> attempt;
    public boolean isLoginStarted;

    public AuthFlow(LoginScene.LoginSceneAccessor accessor, Consumer<SuccessAuth> onSuccessAuth) {
        this.accessor = accessor;
        this.onSuccessAuth = onSuccessAuth;
        authMethods.put(AuthPasswordDetails.class, new LoginAndPasswordAuthMethod(accessor));
        authMethods.put(AuthWebDetails.class, new WebAuthMethod(accessor));
        authMethods.put(AuthDeviceFlowDetails.class, new DeviceFlowAuthMethod(accessor));
        authMethods.put(AuthTotpDetails.class, new TotpAuthMethod(accessor));
        authMethods.put(AuthLoginOnlyDetails.class, new LoginOnlyAuthMethod(accessor));
    }

    public void init(AuthMethod authAvailability) {
        this.authAvailability = authAvailability;
        reset();
    }

    public void reset() {
        authFlow.clear();
        authFlow.add(0);
        var method = authMethodOnShow;
        finishAttempt();
        if (method != null) {
            method.onUserCancel();
        }
        if (!accessor.isEmptyContent()) {
            accessor.clearContent();
            accessor.setState(AuthButton.AuthButtonState.ACTIVE);
        }
        for (var e : authMethods.values()) {
            e.reset();
        }
    }

    void finishAttempt() {
        attempt = null;
        authMethodOnShow = null;
        isLoginStarted = false;
        accessor.getAuthButton().setSubmitting(false);
    }

    private CompletableFuture<LoginAndPasswordResult> tryLogin(String resentLogin,
            AuthMethodPassword resentPassword) {
        CompletableFuture<LoginAndPasswordResult> authFuture = null;
        if (resentPassword != null) {
            authFuture = new CompletableFuture<>();
            authFuture.complete(new LoginAndPasswordResult(resentLogin, resentPassword));
        }
        for (int i : authFlow) {
            var details = authAvailability.getDetails().get(i);
            final var authMethod = detailsToMethod(
                    details);
            if (authFuture == null) authFuture = authMethod.show(details).thenCompose((x) -> {
                authMethodOnShow = authMethod;
                return CompletableFuture.completedFuture(x);
            }).thenCompose((e) -> authMethod.auth(details)).thenCompose((x) -> {
                authMethodOnShow = null;
                return CompletableFuture.completedFuture(x);
            });
            else {
                authFuture = authFuture.thenCompose(e -> authMethod.show(details).thenApply(x -> e));
                authFuture = authFuture.thenCompose((x) -> {
                    authMethodOnShow = authMethod;
                    return CompletableFuture.completedFuture(x);
                });
                authFuture = authFuture.thenCompose(first -> authMethod.auth(details).thenApply(second -> {
                    AuthMethodPassword password;
                    String login = null;
                    if (first.login != null) {
                        login = first.login;
                    }
                    if (second.login != null) {
                        login = second.login;
                    }
                    if (first.password instanceof AuthChainPassword authMultiPassword) {
                        password = first.password;
                        authMultiPassword.list().add(second.password);
                    } else {
                        password = new AuthChainPassword(List.of(first.password, second.password));
                    }
                    return new LoginAndPasswordResult(login, password);
                }));
                authFuture = authFuture.thenCompose((x) -> {
                    authMethodOnShow = null;
                    return CompletableFuture.completedFuture(x);
                });
            }
            authFuture = authFuture.thenCompose(e -> authMethod.hide().thenApply(x -> e));
        }
        return authFuture;
    }

    public AbstractAuthMethod<AuthMethodDetails> getAuthMethodOnShow() {
        return authMethodOnShow;
    }

    private void start(CompletableFuture<SuccessAuth> result, String resentLogin,
            AuthMethodPassword resentPassword) {
        try {
            tryLogin(resentLogin, resentPassword).whenComplete((credentials, error) -> accessor.runInFxThread(() -> {
                if (attempt != result) return;
                if (error == null) {
                    login(credentials.login, credentials.password, result);
                } else {
                    result.completeExceptionally(error);
                }
            }));
        } catch (RuntimeException error) {
            result.completeExceptionally(error);
        }
    }


    private void login(String login, AuthMethodPassword password, CompletableFuture<SuccessAuth> result) {
        isLoginStarted = true;
        accessor.getAuthButton().setSubmitting(true);
        logger.info("Auth with {} authId {}", login, authAvailability);
        try {
            accessor.processAuthRequest(LauncherBackendAPIHolder.getApi().authorize(login, password),
                    user -> result.complete(new SuccessAuth(user, login, password)), error -> {
                        if (attempt != result) return;
                        String message = error.getMessage();
                        try {
                            if (AuthRequestEvent.TWO_FACTOR_NEED_ERROR_MESSAGE.equals(message)) {
                                authFlow.clear();
                                authFlow.add(1);
                            } else if (message != null && message.startsWith(AuthRequestEvent.ONE_FACTOR_NEED_ERROR_MESSAGE_PREFIX)) {
                                authFlow.clear();
                                for (String index : message.substring(
                                        AuthRequestEvent.ONE_FACTOR_NEED_ERROR_MESSAGE_PREFIX.length() + 1).split("\\.")) {
                                    authFlow.add(Integer.parseInt(index));
                                }
                            } else {
                                result.completeExceptionally(error);
                                return;
                            }
                            accessor.getAuthButton().setSubmitting(false);
                            start(result, login, password);
                        } catch (RuntimeException invalidChallenge) {
                            result.completeExceptionally(invalidChallenge);
                        }
                    });
        } catch (RuntimeException error) {
            result.completeExceptionally(error);
        }
    }

    void loginWithGui() {
        var method = getAuthMethodOnShow();
        if (method != null) {
            method.onAuthClicked();
            return;
        }
        if (attempt == null && authAvailability != null) beginAttempt(hasOAuthToken());
    }

    private void beginAttempt(boolean useSavedSession) {
        var result = new CompletableFuture<SuccessAuth>();
        attempt = result;
        result.whenComplete((success, error) -> accessor.runInFxThread(() -> {
            if (attempt != result) return;
            if (error == null) {
                onSuccessAuth.accept(success);
                return;
            }
            finishAttempt();
            authFlow.clear();
            authFlow.add(0);
            Throwable failure = error instanceof CompletionException && error.getCause() != null ? error.getCause() : error;
            if (!(failure instanceof AbstractAuthMethod.UserAuthCanceledException)) {
                accessor.errorHandle(failure);
                if (failure instanceof RequestException || failure instanceof TimeoutException) {
                    accessor.setState(AuthButton.AuthButtonState.ACTIVE);
                    beginAttempt(false);
                }
            }
        }));

        if (!useSavedSession) {
            start(result, null, null);
            return;
        }
        isLoginStarted = true;
        accessor.getAuthButton().setSubmitting(true);
        try {
            accessor.processAuthRequest(LauncherBackendAPIHolder.getApi().tryAuthorize(),
                    user -> result.complete(new SuccessAuth(user, null, null)), error -> {
                        if (attempt != result) return;
                        isLoginStarted = false;
                        accessor.getAuthButton().setSubmitting(false);
                        start(result, null, null);
                    });
        } catch (RuntimeException error) {
            result.completeExceptionally(error);
        }
    }

    private boolean hasOAuthToken() {
        UserSettings settings = LauncherBackendAPIHolder.getApi().getUserSettings("backend", (a) -> null);
        if (settings instanceof BackendSettings backendSettings) {
            return backendSettings.auth != null && backendSettings.auth.accessToken != null;
        }
        return false;
    }

    @SuppressWarnings("unchecked")
    private AbstractAuthMethod<AuthMethodDetails> detailsToMethod(
            AuthMethodDetails details) {
        return (AbstractAuthMethod<AuthMethodDetails>) authMethods.get(
                details.getClass());
    }

    public void prepare() {
        authMethods.forEach((k, v) -> v.prepare());
    }

    public record LoginAndPasswordResult(String login, AuthMethodPassword password) {
    }

    public record SuccessAuth(SelfUser user, String recentLogin,
                              AuthMethodPassword recentPassword) {
    }
}
