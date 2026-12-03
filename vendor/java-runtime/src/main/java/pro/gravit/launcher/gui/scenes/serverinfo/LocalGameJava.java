package pro.gravit.launcher.gui.scenes.serverinfo;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import pro.gravit.launcher.core.backend.LauncherBackendAPI;
import pro.gravit.utils.helper.IOHelper;
import pro.gravit.utils.helper.JVMHelper;
import pro.gravit.utils.helper.JavaHelper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

final class LocalGameJava {
    static final String GUIDE_URL = "https://gd-network.ddns.net/java";
    private static final Logger logger = LoggerFactory.getLogger(LocalGameJava.class);

    static LauncherBackendAPI.Java find(LauncherBackendAPI.ClientProfileSettings settings,
                                       String savedPath, List<LauncherBackendAPI.Java> candidates) {
        if (savedPath != null) {
            try {
                var saved = check(settings, Path.of(savedPath));
                if (saved != null) return saved;
            } catch (IllegalArgumentException error) {
                logger.debug("Invalid saved Java path", error);
            }
        }
        var selected = settings.getSelectedJava();
        if (selected != null && selected.getPath() != null) {
            var local = check(settings, selected.getPath());
            if (local != null) return local;
        }
        for (var candidate : candidates) {
            if (candidate == selected || candidate.getPath() == null) continue;
            var local = check(settings, candidate.getPath());
            if (local != null) return local;
        }
        return null;
    }

    static LauncherBackendAPI.Java checkPicked(LauncherBackendAPI.ClientProfileSettings settings, Path file) {
        try {
            Path binary = file.toRealPath();
            Path bin = binary.getParent();
            if (bin == null || bin.getParent() == null) return null;
            Path home = bin.getParent();
            if (!Files.isSameFile(binary, IOHelper.resolveJavaBin(home, true))) return null;
            return check(settings, home);
        } catch (IOException | RuntimeException error) {
            logger.debug("Could not check the selected Java executable", error);
            return null;
        }
    }

    static LauncherBackendAPI.Java check(LauncherBackendAPI.ClientProfileSettings settings, Path home) {
        Process process = null;
        try {
            home = home.toRealPath();
            if (!Files.isDirectory(home.resolve("bin"))) return null;
            Path binary = IOHelper.resolveJavaBin(home, true);
            if (!Files.isExecutable(binary)) return null;
            var version = JavaHelper.JavaVersion.getByPath(home);
            boolean supportedArch = version.arch == JVMHelper.ARCH_TYPE || (version.arch == JVMHelper.ARCH.X86_64
                    && JVMHelper.ARCH_TYPE == JVMHelper.ARCH.ARM64
                    && (JVMHelper.OS_TYPE == JVMHelper.OS.MUSTDIE || JVMHelper.OS_TYPE == JVMHelper.OS.MACOSX));
            if (!supportedArch || !settings.isCompatible(version)) return null;
            process = new ProcessBuilder(binary.toString(), "-version")
                    .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            if (process.waitFor(5, TimeUnit.SECONDS) && process.exitValue() == 0) return version;
            logger.debug("Java failed its startup check at {}", home);
        } catch (IOException | RuntimeException error) {
            logger.debug("Could not check Java at {}", home, error);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
        } finally {
            if (process != null && process.isAlive()) process.destroyForcibly();
        }
        return null;
    }

    private LocalGameJava() {}
}
