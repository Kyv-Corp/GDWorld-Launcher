package pro.gravit.launcher.runtime;

import pro.gravit.launcher.base.Launcher;
import pro.gravit.launcher.base.LauncherConfig;
import pro.gravit.launcher.core.LauncherDiagnostics;
import pro.gravit.launcher.core.LauncherInject;
import pro.gravit.launcher.core.LauncherNetworkAPI;
import pro.gravit.launcher.start.ClientLauncherWrapper;
import pro.gravit.utils.helper.IOHelper;
import pro.gravit.utils.launch.ClassLoaderControl;
import pro.gravit.utils.launch.LaunchOptions;
import pro.gravit.utils.launch.ModuleLaunch;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@LauncherNetworkAPI
public class LauncherEngineWrapper {
    private static final List<String> modules = new ArrayList<>();
    @LauncherInject("launcher.alwaysUseRelauncher")
    public static boolean alwaysUseRelauncher;



    public static Map<String, String> applyLoggerSettings(String[] arguments) {
        Map<String, String> map = new HashMap<>();
        List<String> args = List.of(arguments);
        boolean diagnostics = Boolean.getBoolean(LauncherDiagnostics.PROPERTY);
        if (diagnostics) {
            map.put("org.slf4j.simpleLogger.defaultLogLevel", "debug");
            map.put("org.slf4j.simpleLogger.logFile", "System.err");
            map.put("org.slf4j.simpleLogger.dateTimeFormat", "yyyy-MM-dd HH:mm:ss.SSS");
        } else {
            var environment = Launcher.getConfig().environment;
            if (args.contains("--dev") && environment != LauncherConfig.LauncherEnvironment.PROD) {
                map.put("org.slf4j.simpleLogger.defaultLogLevel", "trace");
            } else if (args.contains("--debug")) {
                map.put("org.slf4j.simpleLogger.defaultLogLevel", "debug");
            } else {
                map.put("org.slf4j.simpleLogger.defaultLogLevel", "info");
            }
            map.put("org.slf4j.simpleLogger.logFile", args.contains("--output") ? "Launcher.log" : "System.out");
            map.put("org.slf4j.simpleLogger.dateTimeFormat", "HH:mm:ss:SSS");
            if (environment != LauncherConfig.LauncherEnvironment.DEV) {
                map.put("org.slf4j.simpleLogger.showLogName", "false");
                map.put("org.slf4j.simpleLogger.showThreadName", "false");
            }
        }
        map.put("org.slf4j.simpleLogger.showDateTime", "true");
        map.put("launcher.useSlf4j", "true");
        for(var e : map.entrySet()) {
            System.setProperty(e.getKey(), e.getValue());
        }
        return map;
    }

    static {
        modules.add("javafx.base");
        modules.add("javafx.graphics");
        modules.add("javafx.fxml");
        modules.add("javafx.controls");
        modules.add("javafx.media");
        modules.add("javafx.web");
        modules.add("jdk.jsobject"); // https://bugs.openjdk.org/browse/JDK-8338249
    }
    public static void main(String[] args) throws Throwable {
        boolean diagnostics = LauncherDiagnostics.configure(args);
        long started = System.nanoTime();
        LauncherDiagnostics.log("Launcher engine bootstrap started");
        if (alwaysUseRelauncher && !Boolean.getBoolean(ClientLauncherWrapper.WRAPPED_LAUNCH_PROPERTY)) {
            System.setProperty(ClientLauncherWrapper.BRIDGED_FROM_ENGINE_PROPERTY, "true");
            ClientLauncherWrapper.main(args);
            return;
        }
        if (diagnostics) {
            try {
                LauncherDiagnostics.redirectErrors();
            } catch (java.io.IOException e) {
                System.err.println("Could not open launcher diagnostics: " + e);
            }
        }
        applyLoggerSettings(args);
        ModuleLaunch launch = new ModuleLaunch();
        LaunchOptions options = new LaunchOptions();
        options.disablePackageDelegateSupport = true;
        options.moduleConf = new LaunchOptions.ModuleConf();
        List<Path> classpath = new ArrayList<>();
        classpath.add(IOHelper.getCodeSource(LauncherEngine.class));
        var libDirectory = Path.of(System.getProperty("java.home")).resolve("lib");
        int failedModules = 0;
        for(var moduleName : modules) {
            var path = libDirectory.resolve(moduleName.concat(".jar"));
            if(Files.exists(path)) {
                options.moduleConf.modules.add(moduleName);
                options.moduleConf.modulePath.add(path.toAbsolutePath().toString());
            } else {
                failedModules++;
            }
        }
        ClassLoaderControl control;
        try {
            control = launch.init(classpath, null, options);
            ModuleLayer.Controller controller = (ModuleLayer.Controller) control.getJava9ModuleController();
            var javafxModule = controller.layer().findModule("javafx.base");
            if(javafxModule.isEmpty()) {
                // We probably failed to resolve javafx modules, try re-launch
                if(!Boolean.getBoolean(ClientLauncherWrapper.WRAPPED_LAUNCH_PROPERTY)) {
                    LauncherDiagnostics.log("JavaFX modules unavailable, relaunching with Java discovery");
                    System.setProperty(ClientLauncherWrapper.BRIDGED_FROM_ENGINE_PROPERTY, "true");
                    ClientLauncherWrapper.main(args);
                    return;
                }
            }
        } catch (Throwable e) {
            // We probably failed to resolve javafx modules, try re-launch
            LauncherDiagnostics.log("Launcher module resolution failed: " + e.getClass().getName());
            if(!Boolean.getBoolean(ClientLauncherWrapper.WRAPPED_LAUNCH_PROPERTY)) {
                System.setProperty(ClientLauncherWrapper.BRIDGED_FROM_ENGINE_PROPERTY, "true");
                ClientLauncherWrapper.main(args);
                return;
            }
            if (diagnostics) e.printStackTrace(System.err);
            throw e;
        }
        LauncherDiagnostics.log("Launcher modules resolved in " + LauncherDiagnostics.elapsedMillis(started)
                + " ms (" + failedModules + " JavaFX module JARs outside the Java lib directory)");
        try {
            launch.launch(LauncherEngine.class.getName(), null, List.of(args));
        } catch (Throwable e) {
            LauncherDiagnostics.log("Launcher engine failed: " + e.getClass().getName());
            if (diagnostics) e.printStackTrace(System.err);
            throw e;
        }
    }
}
