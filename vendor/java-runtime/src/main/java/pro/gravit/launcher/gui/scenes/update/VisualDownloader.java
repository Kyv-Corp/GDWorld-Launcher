package pro.gravit.launcher.gui.scenes.update;

import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import pro.gravit.launcher.core.backend.LauncherBackendAPI;
import pro.gravit.launcher.gui.core.JavaFXApplication;
import pro.gravit.launcher.gui.core.impl.ContextHelper;

import java.util.Locale;
import java.util.function.Consumer;

public class VisualDownloader extends LauncherBackendAPI.DownloadCallback {
    private static final double MIB = 1024.0 * 1024.0;

    private final JavaFXApplication application;
    private final ProgressBar progressBar;
    private final Label metrics;
    private final Label status;
    private final Consumer<String> addLog;
    private volatile Runnable cancelCallback;
    private String phase = "";
    private long totalSize;
    private long downloaded;
    private long lastSampleBytes;
    private long lastSampleTime;

    public VisualDownloader(JavaFXApplication application, ProgressBar progressBar, Label metrics, Label status, Consumer<String> addLog) {
        this.application = application;
        this.progressBar = progressBar;
        this.metrics = metrics;
        this.status = status;
        this.addLog = addLog;
    }

    @Override
    public synchronized void onStartPhase(UpdatePhase updatePhase) {
        String heading = application.getTranslation("runtime.scenes.update.phase." + updatePhase.name().toLowerCase(Locale.ROOT));
        addLog.accept(heading);
        phase = heading.strip().replaceFirst("^\\[\\s*", "").replaceFirst("\\s*\\]$", "");
        totalSize = 0;
        showStage(phase, ProgressBar.INDETERMINATE_PROGRESS);
    }

    @Override
    public synchronized void onStage(String stage) {
        if (!STAGE_DOWNLOAD.equals(stage)) totalSize = 0;
        String activity = application.getTranslation("runtime.scenes.update.stage." + stage);
        addLog.accept(activity);
        boolean done = STAGE_DONE_PART.equals(stage) || STAGE_DONE.equals(stage);
        showStage(phase.isBlank() ? activity : phase + " · " + activity, done ? 1 : ProgressBar.INDETERMINATE_PROGRESS);
    }

    @Override
    public void onCanCancel(Runnable cancel) {
        cancelCallback = cancel;
    }

    @Override
    public synchronized void onTotalDownload(long total) {
        totalSize = total;
        downloaded = 0;
        lastSampleBytes = 0;
        lastSampleTime = System.nanoTime();
        if (total > 0) {
            String activity = application.getTranslation("runtime.scenes.update.stage." + STAGE_DOWNLOAD);
            addLog.accept(activity);
            showStage(phase.isBlank() ? activity : phase + " · " + activity, 0);
        }
    }

    @Override
    public synchronized void onCurrentDownloaded(long current) {
        if (totalSize <= 0) return;
        downloaded = Math.min(totalSize, downloaded + current);
        long now = System.nanoTime();
        double elapsed = (now - lastSampleTime) / 1_000_000_000.0;
        if (elapsed < 0.15 && downloaded < totalSize) return;
        double progress = (double) downloaded / totalSize;
        double rate = (downloaded - lastSampleBytes) / Math.max(elapsed, 0.001) / MIB;
        String detail = "%.0f%%  ·  %.1f / %.1f MiB  ·  %.1f MiB/s".formatted(progress * 100, downloaded / MIB, totalSize / MIB, rate);
        lastSampleBytes = downloaded;
        lastSampleTime = now;
        ContextHelper.runInFxThreadStatic(() -> {
            progressBar.setProgress(progress);
            metrics.setText(detail);
        });
    }

    private void showStage(String text, double progress) {
        ContextHelper.runInFxThreadStatic(() -> {
            status.setText(text);
            metrics.setText("");
            progressBar.setProgress(progress);
        });
    }

    public void cancel() {
        var callback = cancelCallback;
        if (callback != null) callback.run();
    }
}
