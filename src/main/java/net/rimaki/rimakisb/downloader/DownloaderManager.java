package net.rimaki.rimakisb.downloader;

import net.rimaki.rimakisb.gui.ToastManager;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.function.Consumer;

/** Runs downloads one at a time and holds the rest in a queue. */
public final class DownloaderManager {
    private static final Deque<DownloadTask> QUEUE = new ArrayDeque<>();
    private static final Object LOCK = new Object();
    private static volatile DownloadTask currentTask;
    private static Consumer<DownloadTask> progressCallback;
    private static Consumer<DownloadTask> completionCallback;

    private DownloaderManager() {}

    public static void setProgressCallback(Consumer<DownloadTask> callback) {
        progressCallback = callback;
    }

    public static void setCompletionCallback(Consumer<DownloadTask> callback) {
        completionCallback = callback;
    }

    public static boolean download(String url, String name, Double trimStart, Double trimEnd, String source) {
        return download(url, name, trimStart, trimEnd, source, net.rimaki.rimakisb.config.ConfigManager.get().normalizeLoudness);
    }

    public static boolean download(String url, String name, Double trimStart, Double trimEnd, String source, boolean normalize) {
        return download(url, name, trimStart, trimEnd, source, normalize, "OGG");
    }

    public static boolean download(String url, String name, Double trimStart, Double trimEnd, String source, boolean normalize, String format) {
        enqueue(url, name, trimStart, trimEnd, source, normalize, format);
        return true;
    }

    /** Adds a download to the queue and starts it right away when nothing else is running. */
    public static DownloadTask enqueue(String url, String name, Double trimStart, Double trimEnd, String source, boolean normalize, String format) {
        DownloadTask task = new DownloadTask(url, name, trimStart, trimEnd, source, normalize, format);
        boolean startNow;
        synchronized (LOCK) {
            QUEUE.addLast(task);
            startNow = currentTask == null;
        }
        if (startNow) startNext();
        else ToastManager.showInfo("Queued: " + label(task));
        return task;
    }

    private static void startNext() {
        DownloadTask task;
        synchronized (LOCK) {
            if (currentTask != null) return;
            task = QUEUE.pollFirst();
            if (task == null) return;
            currentTask = task;
        }
        task.execute().whenComplete((result, failure) -> {
            if (result != null) {
                net.rimaki.rimakisb.sound.SoundRegistry.reloadAsync().whenComplete((ignored, loadError) -> {
                    boolean registered = loadError == null && net.rimaki.rimakisb.sound.SoundRegistry.getAllSounds().stream()
                        .anyMatch(sound -> sound.file.equals(result) && net.rimaki.rimakisb.sound.SoundRegistry.getPcm(sound.id) != null);
                    if (registered) {
                        task.status = "Complete";
                        ToastManager.showSuccess("Download complete: " + result.getFileName());
                    } else {
                        task.status = "Failed";
                        task.error = "Downloaded audio could not be added to the library.";
                        ToastManager.showError(task.error);
                    }
                    finish(task);
                });
                return;
            }
            if (task.error != null && !"Cancelled".equals(task.status)) ToastManager.showError(task.error);
            finish(task);
        });
    }

    private static void finish(DownloadTask task) {
        synchronized (LOCK) {
            if (currentTask == task) currentTask = null;
        }
        if (completionCallback != null) completionCallback.accept(task);
        startNext();
    }

    /** A short readable name for a task, used by the queue list and toasts. */
    public static String label(DownloadTask task) {
        if (task.customName != null && !task.customName.isBlank()) return task.customName;
        try {
            String host = java.net.URI.create(task.url).getHost();
            return host == null || host.isBlank() ? "download" : host;
        } catch (Exception ignored) {
            return "download";
        }
    }

    public static void cancelCurrent() {
        DownloadTask task = currentTask;
        if (task != null) task.cancel();
    }

    /** Cancels one queued task, or the running one when it is that task. */
    public static void cancel(DownloadTask task) {
        if (task == null) return;
        boolean removed;
        synchronized (LOCK) {
            removed = QUEUE.remove(task);
        }
        if (removed) {
            task.status = "Cancelled";
            task.error = "Download cancelled";
            ToastManager.showInfo("Removed from queue: " + label(task));
            if (completionCallback != null) completionCallback.accept(task);
        } else if (currentTask == task) {
            task.cancel();
        }
    }

    public static DownloadTask getCurrentTask() {
        return currentTask;
    }

    /** Tasks waiting for their turn, in order. */
    public static List<DownloadTask> getQueue() {
        synchronized (LOCK) {
            return new ArrayList<>(QUEUE);
        }
    }

    public static void reportProgress(String status, double progress) {
        DownloadTask task = currentTask;
        if (task != null) reportProgress(task, status, progress);
    }

    public static void reportProgress(DownloadTask task, String status, double progress) {
        if (task != null && currentTask == task) {
            task.status = status;
            task.progress = progress;
            if (progressCallback != null) progressCallback.accept(task);
        }
    }

    public static boolean isDownloading() {
        return currentTask != null;
    }
}
