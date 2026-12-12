package net.rimaki.rimakisb.downloader;

import net.rimaki.rimakisb.sound.AudioDecoder;
import net.rimaki.rimakisb.sound.AudioResampler;
import net.rimaki.rimakisb.util.ThreadUtil;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/** Fetches and decodes a short source preview away from the client thread. */
public final class AudioPreviewer {
    /** How long a preview clip stays around waiting to be reused by a download. */
    private static final long CLIP_LIFETIME_MS = 30 * 60 * 1000L;
    private static final int MAX_CLIPS = 8;
    private static final Map<String, Clip> CLIPS = new ConcurrentHashMap<>();

    private AudioPreviewer() {}

    /** The opening seconds of a source, kept so a download can start after them instead of over. */
    public static final class Clip {
        public final Path file;
        private final long created;

        private Clip(Path file) {
            this.file = file;
            this.created = System.currentTimeMillis();
        }
    }

    public static final class Request {
        private final AtomicBoolean cancelled = new AtomicBoolean();
        private volatile Process process;
        public void cancel() {
            cancelled.set(true);
            Process active = process;
            if (active != null) active.destroyForcibly();
        }
        private boolean isCancelled() { return cancelled.get(); }
    }

    /** Claims the clip kept for this source, or null when the preview was never fetched. */
    public static Clip takeCachedPreview(String url) {
        pruneClips();
        Clip clip = CLIPS.remove(url);
        if (clip == null) return null;
        if (System.currentTimeMillis() - clip.created > CLIP_LIFETIME_MS || !Files.isRegularFile(clip.file)) {
            deleteClip(clip);
            return null;
        }
        return clip;
    }

    public static boolean hasCachedPreview(String url) {
        Clip clip = CLIPS.get(url);
        return clip != null && System.currentTimeMillis() - clip.created <= CLIP_LIFETIME_MS && Files.isRegularFile(clip.file);
    }

    public static void deleteClip(Clip clip) {
        if (clip == null) return;
        try {
            Files.deleteIfExists(clip.file);
        } catch (IOException ignored) {}
    }

    public static CompletableFuture<short[]> fetch(String url, Request request) {
        return CompletableFuture.supplyAsync(() -> {
            Path tempDir = null;
            try {
                YtDlpResolver.ensureBinaries().join();
                if (request.isCancelled()) return null;
                tempDir = Files.createTempDirectory("rimakisb_preview_");
                Path output = tempDir.resolve("preview.%(ext)s");
                List<String> args = new java.util.ArrayList<>(List.of(
                    YtDlpResolver.resolveYtDlpPath(), "--newline", "--no-playlist", "--no-warnings",
                    "--download-sections", "*0-8", "--force-keyframes-at-cuts", "-f", "bestaudio",
                    "-x", "--audio-format", "wav", "--audio-quality", "5"
                ));
                ProviderClient.ProviderAuth providerAuth = ProviderClient.findAuthForUrl(url);
                if (providerAuth != null && providerAuth.isConfigured()) {
                    args.add("--add-header");
                    args.add(providerAuth.effectiveHeaderName() + ":" + providerAuth.effectiveHeaderValue());
                }
                args.add("-o"); args.add(output.toString()); args.add("--"); args.add(url);
                ProcessBuilder builder = new ProcessBuilder(args);
                builder.redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD);
                Process process = builder.start();
                request.process = process;
                if (request.isCancelled()) process.destroyForcibly();
                try {
                    if (!process.waitFor(60, java.util.concurrent.TimeUnit.SECONDS)) {
                        process.destroyForcibly();
                        process.waitFor(2, java.util.concurrent.TimeUnit.SECONDS);
                        throw new IOException("Preview request timed out");
                    }
                } finally {
                    request.process = null;
                }
                if (request.isCancelled()) return null;
                if (process.waitFor() != 0) throw new IOException("Preview extraction failed");
                Path wav;
                try (var files = Files.list(tempDir)) {
                    wav = files.filter(path -> path.getFileName().toString().toLowerCase(java.util.Locale.ROOT).endsWith(".wav"))
                        .findFirst().orElseThrow(() -> new IOException("No preview audio was produced"));
                }
                AudioDecoder.DecodedAudio decoded = AudioDecoder.decode(wav);
                if (!request.isCancelled()) keepClip(url, wav);
                short[] pcm = AudioResampler.resampleToVoiceFormat(decoded.toShortArray(), decoded.sampleRate, decoded.channels);
                int maximumSamples = AudioResampler.getTargetSampleRate() * 8;
                if (pcm.length > maximumSamples) pcm = java.util.Arrays.copyOf(pcm, maximumSamples);
                return request.isCancelled() ? null : pcm;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return null;
            } catch (Exception e) {
                if (!request.isCancelled()) net.rimaki.rimakisb.RimakiSB.LOGGER.debug("Could not prepare audio preview", e);
                return null;
            } finally {
                request.process = null;
                if (tempDir != null) {
                    try (var paths = Files.walk(tempDir)) {
                        paths.sorted(java.util.Comparator.reverseOrder()).forEach(path -> { try { Files.deleteIfExists(path); } catch (IOException ignored) {} });
                    } catch (IOException ignored) {}
                }
            }
        });
    }

    /** Keeps the lossless preview audio so the full download does not fetch those seconds again. */
    private static void keepClip(String url, Path wav) {
        try {
            pruneClips();
            Path target = cacheDirectory().resolve(Integer.toHexString(url.hashCode()) + "-" + System.nanoTime() + ".wav");
            Files.copy(wav, target, StandardCopyOption.REPLACE_EXISTING);
            Clip previous = CLIPS.put(url, new Clip(target));
            if (previous != null) deleteClip(previous);
        } catch (Exception e) {
            net.rimaki.rimakisb.RimakiSB.LOGGER.debug("Could not keep the preview clip for reuse", e);
        }
    }

    private static void pruneClips() {
        long now = System.currentTimeMillis();
        CLIPS.entrySet().removeIf(entry -> {
            boolean expired = now - entry.getValue().created > CLIP_LIFETIME_MS || !Files.isRegularFile(entry.getValue().file);
            if (expired) deleteClip(entry.getValue());
            return expired;
        });
        while (CLIPS.size() > MAX_CLIPS) {
            Map.Entry<String, Clip> oldest = null;
            for (Map.Entry<String, Clip> entry : CLIPS.entrySet()) {
                if (oldest == null || entry.getValue().created < oldest.getValue().created) oldest = entry;
            }
            if (oldest == null) break;
            CLIPS.remove(oldest.getKey());
            deleteClip(oldest.getValue());
        }
    }

    private static Path cacheDirectory() throws IOException {
        Path dir = net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir()
            .resolve("rimakisb").resolve("preview-cache");
        Files.createDirectories(dir);
        return dir;
    }
}
