package pro.gravit.launcher.gui.scenes.update;

import javafx.animation.Animation;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.util.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import pro.gravit.launcher.core.backend.LauncherBackendAPI;
import pro.gravit.launcher.gui.core.JavaFXApplication;
import pro.gravit.launcher.gui.core.impl.ContextHelper;

import java.util.Locale;
import java.util.function.Consumer;

public class VisualDownloader extends LauncherBackendAPI.DownloadCallback {
    private static final Logger logger = LoggerFactory.getLogger(VisualDownloader.class);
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
    private volatile long checkedFiles;
    private long checkStarted;
    private long lastCheckReport;
    private final Timeline checkTimer = new Timeline(new KeyFrame(Duration.millis(500), e -> showCheckProgress()));

    public VisualDownloader(JavaFXApplication application, ProgressBar progressBar, Label metrics, Label status, Consumer<String> addLog) {
        this.application = application;
        this.progressBar = progressBar;
        this.metrics = metrics;
        this.status = status;
        this.addLog = addLog;
        checkTimer.setCycleCount(Animation.INDEFINITE);
    }

    @Override
    public synchronized void onStartPhase(UpdatePhase updatePhase) {
        stopCheckProgress();
        String heading = application.getTranslation("runtime.scenes.update.phase." + updatePhase.name().toLowerCase(Locale.ROOT));
        addLog.accept(heading);
        phase = heading.strip().replaceFirst("^\\[\\s*", "").replaceFirst("\\s*\\]$", "");
        totalSize = 0;
        showStage(phase, ProgressBar.INDETERMINATE_PROGRESS);
    }

    @Override
    public synchronized void onStage(String stage) {
        if (checkStarted != 0 && STAGE_DIFF.equals(stage)) {
            addLog.accept(checkDetail(checkStarted));
        }
        stopCheckProgress();
        if (!STAGE_DOWNLOAD.equals(stage)) totalSize = 0;
        String activity = application.getTranslation("runtime.scenes.update.stage." + stage);
        addLog.accept(activity);
        boolean done = STAGE_DONE_PART.equals(stage) || STAGE_DONE.equals(stage);
        showStage(phase.isBlank() ? activity : phase + " · " + activity, done ? 1 : ProgressBar.INDETERMINATE_PROGRESS);
        if (STAGE_HASHING.equals(stage)) {
            checkedFiles = 0;
            checkStarted = System.nanoTime();
            lastCheckReport = checkStarted;
            ContextHelper.runInFxThreadStatic(() -> {
                showCheckProgress();
                checkTimer.playFromStart();
            });
        }
    }

    // Overrides the GDWorld core callback while keeping the runtime build compatible with the upstream API.
    public void onFilesChecked(long count) {
        checkedFiles = count;
    }

    private synchronized void showCheckProgress() {
        if (checkStarted == 0) return;
        String detail = checkDetail(checkStarted);
        metrics.setText(detail);
        long now = System.nanoTime();
        if (logger.isDebugEnabled() && now - lastCheckReport >= 10_000_000_000L) {
            logger.debug("{}: {} files checked in {} ms", phase, checkedFiles, (now - checkStarted) / 1_000_000);
            lastCheckReport = now;
        }
    }

    private String checkDetail(long started) {
        long seconds = (System.nanoTime() - started) / 1_000_000_000;
        String elapsed = "%d:%02d".formatted(seconds / 60, seconds % 60);
        return application.getTranslation("runtime.scenes.update.checkProgress",
                "Files checked: %,d  ·  Elapsed: %s").formatted(checkedFiles, elapsed);
    }

    public synchronized void stopCheckProgress() {
        checkStarted = 0;
        ContextHelper.runInFxThreadStatic(checkTimer::stop);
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
        stopCheckProgress();
        var callback = cancelCallback;
        if (callback != null) callback.run();
    }
}
