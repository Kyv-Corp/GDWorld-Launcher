package pro.gravit.launcher.start;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import pro.gravit.launcher.base.Launcher;
import pro.gravit.launcher.base.LauncherConfig;
import pro.gravit.launcher.core.LauncherDiagnostics;
import pro.gravit.launcher.core.LauncherInject;
import pro.gravit.utils.Version;
import pro.gravit.utils.helper.*;

import javax.swing.*;
import java.io.IOException;
import java.nio.file.Path;
import java.util.*;

public class ClientLauncherWrapper {

    private static final Logger logger =
            LoggerFactory.getLogger(ClientLauncherWrapper.class);

    public static final String MAGIC_ARG = "-Djdk.attach.allowAttachSelf";
    public static final String WAIT_PROCESS_PROPERTY = "launcher.waitProcess";
    public static final String NO_JAVA_CHECK_PROPERTY = "launcher.noJavaCheck";
    public static final String WRAPPED_LAUNCH_PROPERTY = "launcher.wrappedLaunch";
    public static final String BRIDGED_FROM_ENGINE_PROPERTY = "launcher.bridgedFromEngine";
    public static boolean noJavaCheck = Boolean.getBoolean(NO_JAVA_CHECK_PROPERTY);
    public static boolean waitProcess = Boolean.getBoolean(WAIT_PROCESS_PROPERTY);
    @LauncherInject("launcher.memory")
    public static int launcherMemoryLimit;
    @LauncherInject("launcher.customJvmOptions")
    public static List<String> customJvmOptions;
    public static RuntimeModuleManager modulesManager;

    public static boolean contains(String[] array, String value) {
        for(String s : array) {
            if(s.equals(value)) {
                return true;
            }
        }
        return false;
    }

    public static void main(String[] arguments) throws IOException, InterruptedException {
        boolean diagnostics = LauncherDiagnostics.configure(arguments);
        long started = System.nanoTime();
        LauncherDiagnostics.log("Java bootstrap started");
        LogHelper.printVersion("Launcher");
        LogHelper.printLicense("Launcher");
        if (!Boolean.getBoolean(BRIDGED_FROM_ENGINE_PROPERTY)) {
            JVMHelper.checkStackTrace(ClientLauncherWrapper.class);
        }
        JVMHelper.verifySystemProperties(Launcher.class, true);
        EnvHelper.checkDangerousParams();
        LauncherConfig config = Launcher.getConfig();
        modulesManager = new RuntimeModuleManager();
        LauncherConfig.initModules(modulesManager);
        if(contains(arguments, "--debug")) {
            waitProcess = true;
        }
        ClientLauncherWrapperContext context = new ClientLauncherWrapperContext();
        context.processBuilder = new ProcessBuilder();
        if (waitProcess) context.processBuilder.inheritIO();

        context.javaVersion = null;
        LauncherDiagnostics.log("Looking for launcher Java");
        try {
            if (!noJavaCheck) {
                List<JavaHelper.JavaVersion> javaVersions = JavaHelper.findJava();
                for (JavaHelper.JavaVersion version : javaVersions) {
                    logger.debug("Found Java {} b{} in {} javafx {}", version.version, version.build, version.jvmDir.toString(), version.enabledJavaFX ? "supported" : "not supported");
                    if (context.javaVersion == null) {
                        context.javaVersion = version;
                        continue;
                    }
                    if (version.enabledJavaFX && !context.javaVersion.enabledJavaFX) {
                        context.javaVersion = version;
                        continue;
                    }
                    if (version.enabledJavaFX == context.javaVersion.enabledJavaFX) {
                        if (context.javaVersion.version < version.version) {
                            context.javaVersion = version;
                        } else if (context.javaVersion.version == version.version && context.javaVersion.build < version.build) {
                            context.javaVersion = version;
                        }
                    }
                }
            }
        } catch (Throwable e) {
            logger.error("", e);
        }
        if (context.javaVersion == null) {
            context.javaVersion = JavaHelper.JavaVersion.getCurrentJavaVersion();
        }

        if(context.javaVersion.version < 17) {
            String message = String.format("GravitLauncher v%s required Java 17 or higher", Version.getVersion());
            logger.error("{}", message);
            JOptionPane.showMessageDialog(null, message, "GravitLauncher", JOptionPane.ERROR_MESSAGE);
            System.exit(0);
        }

        LauncherDiagnostics.log("Launcher Java " + context.javaVersion.version + " selected in "
                + LauncherDiagnostics.elapsedMillis(started) + " ms");
        context.executePath = IOHelper.resolveJavaBin(context.javaVersion.jvmDir);
        String pathLauncher = IOHelper.getCodeSource(ClientLauncherWrapper.class).toString();
        context.mainClass = "pro.gravit.launcher.runtime.LauncherEngineWrapper";
        context.memoryLimit = launcherMemoryLimit;
        context.classpath.add(pathLauncher);
        context.jvmModules.add("javafx.base");
        context.jvmModules.add("javafx.graphics");
        context.jvmModules.add("javafx.fxml");
        context.jvmModules.add("javafx.controls");
        context.jvmModules.add("javafx.media");
        context.jvmModules.add("javafx.web");
        context.args.add(MAGIC_ARG);
        context.args.add("-XX:+DisableAttachMechanism");
        context.clientArgs.addAll(Arrays.asList(arguments));
        EnvHelper.addEnv(context.processBuilder);
        modulesManager.callWrapper(context);
        context.jvmProperties.put(WRAPPED_LAUNCH_PROPERTY, "true");
        if (diagnostics) context.jvmProperties.put(LauncherDiagnostics.PROPERTY, "true");
        // ---------
        List<String> args = new ArrayList<>(16);
        args.add(context.executePath.toAbsolutePath().toString());
        args.addAll(context.args);
        context.jvmProperties.forEach((key, value) -> args.add(String.format("-D%s=%s", key, value)));
        if (context.memoryLimit != 0) {
            args.add(String.format("-Xmx%dM", context.memoryLimit));
        }
        if (customJvmOptions != null) {
            args.addAll(customJvmOptions);
        }
        if(context.useLegacyClasspathProperty) {
            args.add(String.format("-Djava.class.path=%s", String.join(IOHelper.PLATFORM_SEPARATOR, context.classpath)));
        } else {
            args.add("-cp");
            args.add(String.join(IOHelper.PLATFORM_SEPARATOR, context.classpath));
        }
        args.add(context.mainClass);
        args.addAll(context.clientArgs);
        context.processBuilder.command(args);
        Process process;
        try {
            process = context.processBuilder.start();
        } catch (IOException e) {
            LauncherDiagnostics.log("Could not start launcher JVM: " + e);
            throw e;
        }
        LauncherDiagnostics.log("Launcher JVM started with PID " + process.pid());
        if (!waitProcess) {
            Thread.sleep(3000);
            if (!process.isAlive()) {
                int errorcode = process.exitValue();
                LauncherDiagnostics.log("Launcher JVM exited with code " + errorcode);
                if (errorcode != 0)
                    logger.error("Process exit with error code: {}", errorcode);
                else
                    logger.info("Process exit with code 0");
            } else {
                logger.debug("Process started success");
            }
        } else {
            int exitCode = process.waitFor();
            LauncherDiagnostics.log("Launcher JVM exited with code " + exitCode);
        }
    }


    public static class ClientLauncherWrapperContext {
        public JavaHelper.JavaVersion javaVersion;
        public Path executePath;
        public String mainClass;
        public int memoryLimit;
        public boolean useLegacyClasspathProperty;
        public ProcessBuilder processBuilder;
        public List<String> args = new ArrayList<>(8);
        public Map<String, String> jvmProperties = new HashMap<>();
        public List<String> classpath = new ArrayList<>();
        public List<String> jvmModules = new ArrayList<>();
        public List<String> clientArgs = new ArrayList<>();
        public List<Path> javaFXPaths = new ArrayList<>();

        public void addSystemProperty(String name) {
            String property = System.getProperty(name);
            if (property != null)
                jvmProperties.put(name, property);
        }
    }
}
