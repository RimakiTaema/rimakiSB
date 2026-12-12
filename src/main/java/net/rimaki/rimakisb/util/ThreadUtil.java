package net.rimaki.rimakisb.util;

import net.minecraft.client.Minecraft;

import java.util.concurrent.*;
import java.util.function.Supplier;

public final class ThreadUtil {
    private static final ExecutorService DECODER_POOL = new ThreadPoolExecutor(
        1, 2, 60L, TimeUnit.SECONDS,
        new LinkedBlockingQueue<>(),
        r -> { Thread t = new Thread(r, "RimakiSB-Decoder"); t.setDaemon(true); return t; }
    );

    private static final ExecutorService DOWNLOADER_EXEC = new ThreadPoolExecutor(
        1, 1, 60L, TimeUnit.SECONDS,
        new LinkedBlockingQueue<>(),
        r -> { Thread t = new Thread(r, "RimakiSB-Downloader"); t.setDaemon(true); return t; }
    );

    private static final ExecutorService BINARY_EXEC = Executors.newSingleThreadExecutor(
        r -> { Thread t = new Thread(r, "RimakiSB-BinarySetup"); t.setDaemon(true); return t; }
    );

    private static final ScheduledExecutorService SCHEDULED = Executors.newSingleThreadScheduledExecutor(
        r -> { Thread t = new Thread(r, "RimakiSB-Scheduled"); t.setDaemon(true); return t; }
    );

    private ThreadUtil() {}

    public static ExecutorService decoderPool() { return DECODER_POOL; }
    public static ExecutorService downloaderExec() { return DOWNLOADER_EXEC; }
    public static ExecutorService binaryExec() { return BINARY_EXEC; }
    public static ScheduledExecutorService scheduled() { return SCHEDULED; }

    public static <T> CompletableFuture<T> runOnGameThread(Supplier<T> task) {
        CompletableFuture<T> future = new CompletableFuture<>();
        Minecraft.getInstance().execute(() -> {
            try {
                future.complete(task.get());
            } catch (Exception e) {
                future.completeExceptionally(e);
            }
        });
        return future;
    }

    public static CompletableFuture<Void> runOnGameThread(Runnable task) {
        CompletableFuture<Void> future = new CompletableFuture<>();
        Minecraft.getInstance().execute(() -> {
            try {
                task.run();
                future.complete(null);
            } catch (Exception e) {
                future.completeExceptionally(e);
            }
        });
        return future;
    }

    public static void shutdown() {
        DECODER_POOL.shutdown();
        DOWNLOADER_EXEC.shutdown();
        BINARY_EXEC.shutdown();
        SCHEDULED.shutdown();
    }
}
