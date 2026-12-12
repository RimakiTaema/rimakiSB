package net.rimaki.rimakisb.downloader;

import net.rimaki.rimakisb.config.ConfigManager;
import net.rimaki.rimakisb.sound.SourceMetadata;
import net.rimaki.rimakisb.util.FileUtil;

import java.io.*;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class DownloadTask {
    private static final Pattern PROGRESS_PATTERN = Pattern.compile("download:\\s*(\\d+(?:\\.\\d+)?)%");
    private static final Pattern ERROR_PATTERNS = Pattern.compile("(?i)(geo.block|region|unavailable|private|deleted|404|403|network|connection|timeout)");

    public final String url;
    public final String customName;
    public final Double trimStart;
    public final Double trimEnd;
    public final String source;
    public final boolean normalize;
    public final String format;
    public final AtomicBoolean cancelled = new AtomicBoolean(false);
    public volatile double progress = -1;
    public volatile String status = "Starting...";
    public volatile String error = null;
    public volatile Path outputFile = null;
    private volatile Process activeProcess;
    private final AtomicBoolean processTimedOut = new AtomicBoolean(false);

    public DownloadTask(String url, String customName, Double trimStart, Double trimEnd, String source) {
        this(url, customName, trimStart, trimEnd, source, ConfigManager.get().normalizeLoudness);
    }

    public DownloadTask(String url, String customName, Double trimStart, Double trimEnd, String source, boolean normalize) {
        this(url, customName, trimStart, trimEnd, source, normalize, "OGG");
    }

    public DownloadTask(String url, String customName, Double trimStart, Double trimEnd, String source, boolean normalize, String format) {
        this.url = url;
        this.customName = customName;
        this.trimStart = trimStart;
        this.trimEnd = trimEnd;
        this.source = source;
        this.normalize = normalize;
        this.format = "MP3".equalsIgnoreCase(format) ? "MP3" : "WAV".equalsIgnoreCase(format) ? "WAV" : "OGG";
    }

    public CompletableFuture<Path> execute() {
        return CompletableFuture.supplyAsync(() -> {
            Path tempDir = null;
            try {
                validateSourceUrl(url);
                status = "Preparing...";
                DownloaderManager.reportProgress(this, "Preparing download...", 0);

                YtDlpResolver.ensureBinaries().join();
                if (cancelled.get()) throw new InterruptedException("Cancelled");

                String ytDlp = YtDlpResolver.resolveYtDlpPath();
                String ffmpeg = YtDlpResolver.resolveFfmpegPath();

                tempDir = Files.createTempDirectory("rimakisb_dl_");
                Path tempOutput = tempDir.resolve("%(title).200B.%(ext)s");

                Path downloadedFile = null;
                String downloadedTitle = null;
                AudioPreviewer.Clip clip = AudioPreviewer.takeCachedPreview(url);
                if (clip != null) {
                    // The preview already holds the opening seconds; fetch only the rest and join them.
                    Path partDir = tempDir.resolve("part");
                    try {
                        Files.createDirectories(partDir);
                        status = "Continuing after preview...";
                        DownloaderManager.reportProgress(this, "Continuing after preview...", 0);
                        runProcess(buildYtDlpArgs(ytDlp, ffmpeg, partDir.resolve("%(title).200B.%(ext)s"), true), "Downloading...");
                        if (cancelled.get()) throw new InterruptedException("Cancelled");
                        Path remainder = findLargestFile(partDir);
                        if (remainder == null) throw new IOException("No output file found");
                        downloadedTitle = remainder.getFileName().toString();
                        downloadedFile = mergePreviewClip(clip.file, remainder, ffmpeg, tempDir);
                    } catch (InterruptedException e) {
                        throw e;
                    } catch (Exception e) {
                        if (cancelled.get()) throw new InterruptedException("Cancelled");
                        net.rimaki.rimakisb.RimakiSB.LOGGER.warn("Could not reuse the preview for {}, downloading from the start", url, e);
                        deleteDirectory(partDir);
                        try { Files.deleteIfExists(tempDir.resolve("merged.wav")); } catch (IOException ignored) {}
                        status = "Preparing...";
                        downloadedFile = null;
                        downloadedTitle = null;
                    } finally {
                        AudioPreviewer.deleteClip(clip);
                    }
                }
                if (downloadedFile == null) {
                    runProcess(buildYtDlpArgs(ytDlp, ffmpeg, tempOutput, false), "Downloading...");
                    if (cancelled.get()) throw new InterruptedException("Cancelled");
                    downloadedFile = findDownloadedFile(tempDir);
                }
                if (downloadedFile == null) throw new IOException("No output file found");
                if (downloadedTitle == null) downloadedTitle = downloadedFile.getFileName().toString();

                Path finalFile = processWithFfmpeg(downloadedFile, ffmpeg, tempDir);

                if (cancelled.get()) throw new InterruptedException("Cancelled");

                String finalName = customName != null && !customName.isBlank() ? customName : stripExtension(downloadedTitle);
                if (finalName.toLowerCase(Locale.ROOT).matches(".*\\.(ogg|mp3|wav|m4a|aac)$")) finalName = stripExtension(finalName);
                finalName = FileUtil.sanitizeFileName(finalName);
                String extension = switch (format) { case "MP3" -> ".mp3"; case "WAV" -> ".wav"; default -> ".ogg"; };
                if (!finalName.toLowerCase().endsWith(extension)) finalName += extension;

                Path soundFolder = ConfigManager.getSoundFolder();
                Path dest = FileUtil.resolveUnique(soundFolder, finalName);
                double duration = getDuration(finalFile.toString());
                Files.move(finalFile, dest, StandardCopyOption.REPLACE_EXISTING);

                SourceMetadata metadata = new SourceMetadata(
                    stripExtension(downloadedTitle),
                    url, source, duration
                );
                metadata.trimStart = trimStart;
                metadata.trimEnd = trimEnd;
                metadata.downloadDate = Instant.now().toString();
                MetadataWriter.writeMetadata(dest, metadata);

                outputFile = dest;
                status = "Registering sound...";
                progress = 1.0;
                DownloaderManager.reportProgress(this, "Download complete", 1.0);
                return dest;

            } catch (InterruptedException e) {
                status = "Cancelled";
                error = "Download cancelled";
                DownloaderManager.reportProgress(this, "Cancelled", -1);
                return null;
            } catch (Exception e) {
                net.rimaki.rimakisb.RimakiSB.LOGGER.warn("Download failed for source {}", source, e);
                status = "Failed";
                error = classifyError(e);
                DownloaderManager.reportProgress(this, "Error: " + error, -1);
                return null;
            } finally {
                deleteDirectory(tempDir);
            }
        }, net.rimaki.rimakisb.util.ThreadUtil.downloaderExec());
    }

    private List<String> buildYtDlpArgs(String ytDlp, String ffmpeg, Path output, boolean afterPreview) {
        List<String> args = new ArrayList<>();
        args.add(ytDlp);
        // yt-dlp's own process may inherit a launcher PATH without Homebrew. Give it the
        // resolved executable explicitly so extraction works even when ffmpeg isn't on PATH.
        if (ffmpeg != null && !ffmpeg.isBlank()) {
            args.add("--ffmpeg-location");
            args.add(ffmpeg);
        }
        args.add("--newline");
        args.add("--progress-template"); args.add("download:%(progress._percent_str)s");
        args.add("--no-playlist");
        args.add("--socket-timeout"); args.add("20");
        args.add("--retries"); args.add("2");
        args.add("--fragment-retries"); args.add("2");
        args.add("--extractor-retries"); args.add("2");
        ProviderClient.ProviderAuth providerAuth = ProviderClient.findAuthForUrl(url);
        if (providerAuth != null && providerAuth.isConfigured()) {
            args.add("--add-header");
            args.add(providerAuth.effectiveHeaderName() + ":" + providerAuth.effectiveHeaderValue());
        }
        args.add("-f"); args.add("bestaudio");
        if (afterPreview) {
            // The preview clip already covers 0-8s, so only the tail needs downloading.
            args.add("--download-sections"); args.add("*8-inf");
        } else {
            args.add("--extract-audio");
            args.add("--audio-format"); args.add(format.equals("MP3") ? "mp3" : format.equals("WAV") ? "wav" : "vorbis");
            if (!format.equals("MP3") && !format.equals("WAV")) {
                // yt-dlp asks ffmpeg for libvorbis, which builds such as Homebrew's ffmpeg 9
                // ship without; the native encoder needs -strict -2 instead.
                boolean libVorbis = false;
                Process probe = null;
                try {
                    probe = new ProcessBuilder(ffmpeg, "-hide_banner", "-encoders").redirectErrorStream(true).start();
                    try (BufferedReader reader = new BufferedReader(new InputStreamReader(probe.getInputStream()))) {
                        String line;
                        while ((line = reader.readLine()) != null) {
                            if (line.contains("libvorbis")) { libVorbis = true; break; }
                        }
                    }
                    if (!probe.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)) probe.destroyForcibly();
                } catch (Exception ignored) {
                } finally {
                    if (probe != null && probe.isAlive()) probe.destroyForcibly();
                }
                args.add("--postprocessor-args");
                args.add("ffmpeg:" + (libVorbis ? "-c:a libvorbis" : "-c:a vorbis -strict -2"));
            }
            args.add("--audio-quality"); args.add("5");
        }
        args.add("-o"); args.add(output.toString());
        args.add("--");
        args.add(url);
        return args;
    }

    private static void validateSourceUrl(String value) throws IOException {
        if (value == null || value.isBlank() || value.startsWith("-")) throw new IOException("Invalid URL");
        try {
            java.net.URI uri = java.net.URI.create(value);
            String scheme = uri.getScheme();
            if (uri.getHost() == null || uri.getRawUserInfo() != null || scheme == null
                || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))) {
                throw new IOException("Only http and https URLs are supported");
            }
            String host = uri.getHost().toLowerCase(Locale.ROOT);
            if (host.equals("spotify.com") || host.endsWith(".spotify.com")) {
                throw new IOException("This service is unavailable because it does not provide downloadable audio through RimakiSB.");
            }
        } catch (IllegalArgumentException e) {
            throw new IOException("Invalid URL", e);
        }
    }

    private void runProcess(List<String> args, String description) throws IOException, InterruptedException {
        ProcessBuilder pb = new ProcessBuilder(args);
        pb.redirectErrorStream(true);
        if (cancelled.get()) throw new InterruptedException("Cancelled");
        Process process = pb.start();
        activeProcess = process;
        processTimedOut.set(false);
        var timeout = net.rimaki.rimakisb.util.ThreadUtil.scheduled().schedule(() -> {
            if (process.isAlive()) { processTimedOut.set(true); process.destroyForcibly(); }
        }, 15, java.util.concurrent.TimeUnit.MINUTES);

        ArrayDeque<String> diagnostics = new ArrayDeque<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (cancelled.get()) {
                    process.destroyForcibly();
                    throw new InterruptedException("Cancelled");
                }
                parseProgress(line);
                if (line.indexOf('%') < 0) appendDiagnostic(diagnostics, line);
                DownloaderManager.reportProgress(this, description, progress);
            }
        } finally {
            timeout.cancel(false);
            activeProcess = null;
        }

        int exitCode = process.waitFor();
        if (cancelled.get()) throw new InterruptedException("Cancelled");
        if (processTimedOut.get()) throw new IOException("Download process timed out");
        if (exitCode != 0) {
            String detail = String.join(" | ", diagnostics);
            throw new IOException("yt-dlp exited with code " + exitCode + (detail.isBlank() ? "" : ": " + detail));
        }
    }

    private static void appendDiagnostic(Deque<String> lines, String line) {
        String cleaned = line == null ? "" : line.replaceAll("https?://\\S+", "[URL]").trim();
        if (cleaned.isBlank()) return;
        if (cleaned.length() > 240) cleaned = cleaned.substring(0, 240);
        lines.addLast(cleaned);
        while (lines.size() > 8) lines.removeFirst();
    }

    private void parseProgress(String line) {
        // yt-dlp's --progress-template prints just " 68.3%" (the "download:" part is a
        // stream selector, not literal text), so read the number in front of the percent.
        int percent = line.lastIndexOf('%');
        if (percent <= 0) return;
        int start = percent - 1;
        while (start >= 0 && (Character.isDigit(line.charAt(start)) || line.charAt(start) == '.')) start--;
        if (start == percent - 1) return;
        try {
            progress = Double.parseDouble(line.substring(start + 1, percent)) / 100.0;
        } catch (NumberFormatException ignored) {}
    }

    private Path findDownloadedFile(Path dir) throws IOException {
        try (var stream = Files.list(dir)) {
            String extension = format.equals("MP3") ? ".mp3" : format.equals("WAV") ? ".wav" : ".ogg";
            return stream.filter(p -> p.toString().toLowerCase(Locale.ROOT).endsWith(extension))
                .max(Comparator.comparingLong(p -> p.toFile().length()))
                .orElse(null);
        }
    }

    private Path findLargestFile(Path dir) throws IOException {
        try (var stream = Files.list(dir)) {
            return stream.filter(Files::isRegularFile)
                .max(Comparator.comparingLong(p -> p.toFile().length()))
                .orElse(null);
        }
    }

    /** Joins the previewed opening seconds with the downloaded tail, losslessly in PCM. */
    private Path mergePreviewClip(Path preview, Path remainder, String ffmpeg, Path tempDir) throws IOException, InterruptedException {
        Path output = tempDir.resolve("merged.wav");
        List<String> args = new ArrayList<>();
        args.add(ffmpeg);
        args.add("-y");
        args.add("-i"); args.add(preview.toString());
        args.add("-i"); args.add(remainder.toString());
        args.add("-filter_complex");
        args.add("[0:a]aformat=sample_fmts=fltp:sample_rates=44100:channel_layouts=stereo[a0];"
            + "[1:a]aformat=sample_fmts=fltp:sample_rates=44100:channel_layouts=stereo[a1];"
            + "[a0][a1]concat=n=2:v=0:a=1[out]");
        args.add("-map"); args.add("[out]");
        args.add("-c:a"); args.add("pcm_s16le");
        args.add(output.toString());
        runFfmpeg(args);
        return output;
    }

    private void runFfmpeg(List<String> args) throws IOException, InterruptedException {
        ProcessBuilder pb = new ProcessBuilder(args);
        pb.redirectErrorStream(true);
        if (cancelled.get()) throw new InterruptedException("Cancelled");
        Process process = pb.start();
        activeProcess = process;

        ArrayDeque<String> diagnostics = new ArrayDeque<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (cancelled.get()) {
                    process.destroyForcibly();
                    throw new InterruptedException("Cancelled");
                }
                appendDiagnostic(diagnostics, line);
            }
        } finally {
            activeProcess = null;
        }

        int exitCode = process.waitFor();
        if (cancelled.get()) throw new InterruptedException("Cancelled");
        if (exitCode != 0) {
            String detail = String.join(" | ", diagnostics);
            throw new IOException("ffmpeg failed with exit code " + exitCode + (detail.isBlank() ? "" : ": " + detail));
        }
    }

    private static void deleteDirectory(Path dir) {
        if (dir == null) return;
        try (var paths = Files.walk(dir)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> { try { Files.deleteIfExists(path); } catch (IOException ignored) {} });
        } catch (IOException ignored) {}
    }

    private Path processWithFfmpeg(Path input, String ffmpeg, Path tempDir) throws IOException, InterruptedException {
        String targetExtension = format.equals("MP3") ? ".mp3" : format.equals("WAV") ? ".wav" : ".ogg";
        if (trimStart == null && trimEnd == null && !normalize
            && input.toString().toLowerCase(Locale.ROOT).endsWith(targetExtension)) {
            return input;
        }

        Path output = tempDir.resolve(format.equals("MP3") ? "processed.mp3" : format.equals("WAV") ? "processed.wav" : "processed.ogg");
        List<String> args = new ArrayList<>();
        args.add(ffmpeg);
        args.add("-y");
        if (trimStart != null) {
            args.add("-ss"); args.add(formatTime(trimStart));
        }
        if (trimEnd != null) {
            args.add("-to"); args.add(formatTime(trimEnd));
        }
        args.add("-i"); args.add(input.toString());
        if (format.equals("MP3")) {
            args.add("-c:a"); args.add("libmp3lame");
        } else if (format.equals("WAV")) {
            args.add("-c:a"); args.add("pcm_s16le");
        } else {
            boolean libVorbis = false;
            Process probe = null;
            try {
                probe = new ProcessBuilder(ffmpeg, "-hide_banner", "-encoders").redirectErrorStream(true).start();
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(probe.getInputStream()))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        if (line.contains("libvorbis")) { libVorbis = true; break; }
                    }
                }
                if (!probe.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)) probe.destroyForcibly();
            } catch (Exception ignored) {
            } finally {
                if (probe != null && probe.isAlive()) probe.destroyForcibly();
            }
            args.add("-c:a"); args.add(libVorbis ? "libvorbis" : "vorbis");
            if (!libVorbis) { args.add("-strict"); args.add("-2"); }
        }
        if (!format.equals("WAV")) { args.add("-q:a"); args.add(format.equals("MP3") ? "3" : "5"); }
        if (normalize) {
            args.add("-af"); args.add("loudnorm=I=-16:TP=-1.5:LRA=11");
        }
        args.add(output.toString());
        runFfmpeg(args);
        return output;
    }

    private String formatTime(double seconds) {
        int hours = (int) (seconds / 3600);
        int mins = (int) ((seconds % 3600) / 60);
        int secs = (int) (seconds % 60);
        int millis = (int) ((seconds - (int) seconds) * 1000);
        return String.format("%02d:%02d:%02d.%03d", hours, mins, secs, millis);
    }

    private static String stripExtension(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    private double getDuration(String file) {
        try {
            String ffmpeg = YtDlpResolver.resolveFfmpegPath();
            ProcessBuilder pb = new ProcessBuilder(ffmpeg, "-i", file);
            pb.redirectErrorStream(true);
            Process process = pb.start();
            double duration = 0;
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.contains("Duration:")) {
                        String[] parts = line.split("Duration:")[1].split(",")[0].trim().split(":");
                        duration = Integer.parseInt(parts[0]) * 3600 + Integer.parseInt(parts[1]) * 60 + Double.parseDouble(parts[2]);
                        break;
                    }
                }
            }
            if (!process.waitFor(3, java.util.concurrent.TimeUnit.SECONDS)) process.destroyForcibly();
            return duration;
        } catch (Exception ignored) {}
        return 0;
    }

    private String classifyError(Exception e) {
        String msg = e.getMessage();
        if (msg == null) msg = e.getClass().getSimpleName();
        if (msg.contains("does not provide downloadable audio")) return msg;
        if (msg.toLowerCase(Locale.ROOT).contains("unsupported url")) return "This URL is not supported by yt-dlp";
        if (msg.toLowerCase(Locale.ROOT).contains("sign in to confirm") || msg.toLowerCase(Locale.ROOT).contains("age-restricted")) return "This video requires sign-in or age verification";
        if (msg.toLowerCase(Locale.ROOT).contains("video unavailable")) return "This video is unavailable from the source";
        Matcher m = ERROR_PATTERNS.matcher(msg);
        if (m.find()) {
            String matched = m.group(1).toLowerCase();
            if (matched.contains("geo") || matched.contains("region")) return "Content not available in your region";
            if (matched.contains("private") || matched.contains("deleted")) return "Video is private or deleted";
            if (matched.contains("404")) return "Content not found (404)";
            if (matched.contains("403")) return "Access forbidden (403)";
            if (matched.contains("network") || matched.contains("connection") || matched.contains("timeout")) return "Network error: " + msg;
        }
        if (msg.contains("ffmpeg")) return "ffmpeg conversion failed: " + msg;
        return "The download failed. Check the URL and try again.";
    }

    public void cancel() {
        cancelled.set(true);
        Process process = activeProcess;
        if (process != null) process.destroyForcibly();
    }
}
