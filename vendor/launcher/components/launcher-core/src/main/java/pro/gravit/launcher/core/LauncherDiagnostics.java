package pro.gravit.launcher.core;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import static java.nio.file.StandardOpenOption.APPEND;
import static java.nio.file.StandardOpenOption.CREATE;

public final class LauncherDiagnostics {
    public static final String PROPERTY = "gdworld.launcher.debug";
    public static final String FLAG_PATH_PROPERTY = "gdworld.launcher.debug.flag";
    private static final Path DIRECTORY = Path.of(System.getProperty("user.home"), ".gdworld-launcher");
    private static final Path FLAG = DIRECTORY.resolve("debug");
    private static final Path LOG = DIRECTORY.resolve("Launcher-debug.log");

    private LauncherDiagnostics() {
    }

    public static boolean configure(String[] args) {
        System.setProperty(FLAG_PATH_PROPERTY, FLAG.toString());
        if (Boolean.getBoolean(PROPERTY) || List.of(args).contains("--debug") || Files.isRegularFile(FLAG)) {
            System.setProperty(PROPERTY, "true");
            return true;
        }
        return false;
    }

    public static void redirectErrors() throws IOException {
        Files.createDirectories(DIRECTORY);
        System.setErr(new PrintStream(Files.newOutputStream(LOG, CREATE, APPEND), true, StandardCharsets.UTF_8));
    }

    public static void log(String message) {
        if (!Boolean.getBoolean(PROPERTY)) return;
        try {
            Files.createDirectories(DIRECTORY);
            Files.writeString(LOG, Instant.now() + " [" + ProcessHandle.current().pid() + "] " + message
                    + System.lineSeparator(), CREATE, APPEND);
        } catch (IOException e) {
            System.err.println("Could not write launcher diagnostics: " + e);
        }
    }

    public static long elapsedMillis(long started) {
        return (System.nanoTime() - started) / 1_000_000;
    }
}
