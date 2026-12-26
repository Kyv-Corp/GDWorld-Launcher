package pro.gravit.launcher.gui.scenes.serverinfo;

import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBase;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.Pane;
import javafx.stage.FileChooser;
import pro.gravit.launcher.base.profiles.ClientProfile;
import pro.gravit.launcher.core.api.features.ProfileFeatureAPI;
import pro.gravit.launcher.core.backend.LauncherBackendAPI;
import pro.gravit.launcher.core.backend.LauncherBackendAPIHolder;
import pro.gravit.launcher.gui.core.JavaFXApplication;
import pro.gravit.launcher.gui.components.ServerButton;
import pro.gravit.launcher.gui.components.UserBlock;
import pro.gravit.launcher.gui.helper.LookupHelper;
import pro.gravit.launcher.gui.core.impl.FxScene;
import pro.gravit.launcher.gui.scenes.interfaces.SceneSupportUserBlock;

import java.util.concurrent.CompletableFuture;

import static pro.gravit.launcher.gui.components.GdWorldI18n.t;

public class ServerInfoScene extends FxScene implements SceneSupportUserBlock {
    private ServerButton serverButton;
    private UserBlock userBlock;
    private boolean checkingJava;

    public ServerInfoScene(JavaFXApplication application) {
        super("scenes/serverinfo/serverinfo.fxml", application);
    }

    @Override
    protected void doInit() {
        this.userBlock = use(layout, UserBlock::new);
        LookupHelper.<Button>lookup(layout, "#back").setOnAction((e) -> {
            try {
                switchToBackScene();
            } catch (Exception exception) {
                errorHandle(exception);
            }
        });

        LookupHelper.<ButtonBase>lookup(header, "#controls", "#clientSettings").setOnAction((e) -> {
            try {
                if (application.profileService.getCurrentProfile() == null) return;
                switchScene(application.gui.optionsScene);
            } catch (Exception ex) {
                errorHandle(ex);
            }
        });
        LookupHelper.<ButtonBase>lookup(header, "#controls", "#settings").setOnAction((e) -> {
            try {
                switchScene(application.gui.settingsScene);
            } catch (Exception exception) {
                errorHandle(exception);
            }
        });
        isResetOnShow = true;
    }

    @Override
    public void reset() {
        ProfileFeatureAPI.ClientProfile profile = application.profileService.getCurrentProfile();
        LookupHelper.<Label>lookupIfPossible(layout, "#serverName").ifPresent((e) -> e.setText(profile.getName()));
        LookupHelper.<ScrollPane>lookupIfPossible(layout, "#serverDescriptionPane").ifPresent((e) -> {
            var label = (Label) e.getContent();
            label.setText(profile.getDescription());
        });
        Pane serverButtonContainer = LookupHelper.lookup(layout, "#serverButton");
        serverButtonContainer.getChildren().clear();
        serverButton = application.serverButtonCacheService.attachServerInfoButton(profile, serverButtonContainer,
                application.getTranslation("runtime.scenes.serverinfo.serverButton.game"), e -> runClient());
        this.userBlock.reset();
    }

    private void runClient() {
        var profile = application.profileService.getCurrentProfile();
        if (checkingJava || profile == null) return;
        var api = LauncherBackendAPIHolder.getApi();
        var settings = api.makeClientProfileSettings(profile);
        String saved = application.runtimeSettings.gameJavaPaths.get(profile.getUUID().toString());
        finishJavaCheck(profile, settings,
                api.getAvailableJava().thenApplyAsync(candidates -> LocalGameJava.find(settings, saved, candidates)),
                "javaMissing", false);
    }

    private void finishJavaCheck(ProfileFeatureAPI.ClientProfile profile, LauncherBackendAPI.ClientProfileSettings settings,
                                 CompletableFuture<LauncherBackendAPI.Java> check, String message, boolean remember) {
        checkingJava = true;
        check.whenComplete((java, error) -> contextHelper.runInFxThread(() -> {
            checkingJava = false;
            if (application.getCurrentScene() != this || application.profileService.getCurrentProfile() != profile) return;
            if (error != null) {
                errorHandle(error);
            } else if (java == null) {
                showJavaHelp(profile, settings, message);
            } else {
                if (remember) application.runtimeSettings.gameJavaPaths.put(profile.getUUID().toString(), java.getPath().toString());
                settings.setSelectedJava(java);
                downloadClient(profile, settings);
            }
        }));
    }

    private void showJavaHelp(ProfileFeatureAPI.ClientProfile profile, LauncherBackendAPI.ClientProfileSettings settings,
                              String message) {
        var guide = new ButtonType(t("javaGuide"));
        var choose = new ButtonType(t("javaChoose"));
        var cancel = new ButtonType(t("cancel"), ButtonBar.ButtonData.CANCEL_CLOSE);
        var owner = layout.getScene().getWindow();
        int recommended = profile instanceof ClientProfile configured ? configured.getRecommendJavaVersion() : 21;
        var dialog = new Alert(Alert.AlertType.WARNING, t(message, recommended), guide, choose, cancel);
        dialog.initOwner(owner);
        dialog.setTitle(t("javaTitle"));
        dialog.setHeaderText(null);
        var action = dialog.showAndWait().orElse(cancel);
        if (action == guide) application.openURL(LocalGameJava.GUIDE_URL);
        if (action != choose) return;

        var picker = new FileChooser();
        picker.setTitle(t("javaChoose"));
        var file = picker.showOpenDialog(owner);
        if (file == null) return;
        finishJavaCheck(profile, settings,
                CompletableFuture.supplyAsync(() -> LocalGameJava.checkPicked(settings, file.toPath())), "javaInvalid", true);
    }

    private void downloadClient(ProfileFeatureAPI.ClientProfile profile, LauncherBackendAPI.ClientProfileSettings settings) throws Exception {
        switchScene(application.gui.updateScene);
        LauncherBackendAPIHolder.getApi().downloadProfile(profile, settings, application.gui.updateScene.makeDownloadCallback())
                .thenAccept(readyProfile -> contextHelper.runInFxThread(() -> {
                    switchScene(application.gui.debugScene);
                    application.gui.debugScene.run(readyProfile);
                })).exceptionally(error -> {
                    contextHelper.runInFxThread(() -> application.gui.updateScene.errorHandle(error));
                    return null;
                });
    }

    @Override
    public String getName() {
        return "serverinfo";
    }

    @Override
    public UserBlock getUserBlock() {
        return userBlock;
    }
}
