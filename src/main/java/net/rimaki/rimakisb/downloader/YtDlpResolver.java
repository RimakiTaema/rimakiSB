package net.rimaki.rimakisb.downloader;

import net.rimaki.rimakisb.config.ConfigManager;
import net.rimaki.rimakisb.util.FileUtil;

import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class YtDlpResolver {
    private static final String YT_DLP_RELEASES = "https://api.github.com/repos/yt-dlp/yt-dlp/releases/latest";
    private static final String FFMPEG_RELEASES = "https://api.github.com/repos/BtbN/FFmpeg-Builds/releases/latest";
    private static final String BIN_DIR_NAME = "bin";

    private static Path binDir;
    private static volatile boolean resolving = false;
    private static CompletableFuture<Void> resolveFuture = CompletableFuture.completedFuture(null);

    private YtDlpResolver() {}

    public static Path getBinDir() {
        if (binDir == null) {
            binDir = ConfigManager.getSoundFolder().getParent().resolve(BIN_DIR_NAME);
        }
        return binDir;
    }

    public static synchronized CompletableFuture<Void> ensureBinaries() {
        if (resolving) return resolveFuture;
        resolving = true;
        resolveFuture = CompletableFuture.runAsync(() -> {
            try {
                Files.createDirectories(getBinDir());
                ensureYtDlp();
                ensureFfmpeg();
            } catch (Exception e) {
                e.printStackTrace();
            } finally {
                resolving = false;
            }
        }, net.rimaki.rimakisb.util.ThreadUtil.binaryExec());
        return resolveFuture;
    }

    private static void ensureYtDlp() throws IOException {
        Path ytDlpPath = getYtDlpPath();
        if (Files.exists(ytDlpPath) && isExecutable(ytDlpPath)) {
            ConfigManager.get().ytDlpPath = ytDlpPath.toString();
            ConfigManager.save();
            return;
        }
        Path systemYtDlp = findExecutable("yt-dlp");
        if (systemYtDlp != null && isExecutable(systemYtDlp)) {
            ConfigManager.get().ytDlpPath = systemYtDlp.toString();
            ConfigManager.save();
            return;
        }
        if (!ConfigManager.get().autoDownloadBinaries) return;

        String os = System.getProperty("os.name").toLowerCase();
        String arch = System.getProperty("os.arch").toLowerCase();
        String assetName;
        if (os.contains("win")) {
            assetName = "yt-dlp.exe";
        } else if (os.contains("mac")) {
            assetName = (arch.contains("aarch64") || arch.contains("arm64")) ? "yt-dlp_macos_arm64" : "yt-dlp_macos";
        } else {
            assetName = (arch.contains("aarch64") || arch.contains("arm64")) ? "yt-dlp_linux_arm64" : "yt-dlp_linux";
        }

        downloadGitHubAsset("yt-dlp", "yt-dlp", assetName, ytDlpPath);
        if (Files.exists(ytDlpPath)) {
            try {
                ytDlpPath.toFile().setExecutable(true, false);
            } catch (Exception ignored) {}
            ConfigManager.get().ytDlpPath = ytDlpPath.toString();
            ConfigManager.save();
        }
    }

    private static void ensureFfmpeg() throws IOException {
        Path ffmpegPath = getFfmpegPath();
        if (Files.exists(ffmpegPath) && isExecutable(ffmpegPath)) {
            ConfigManager.get().ffmpegPath = ffmpegPath.toString();
            ConfigManager.save();
            return;
        }
        String systemFfmpeg = resolveFfmpegPath();
        Path systemFfmpegPath = Path.of(systemFfmpeg);
        if (!systemFfmpeg.equals("ffmpeg") && isExecutable(systemFfmpegPath)) {
            ConfigManager.get().ffmpegPath = systemFfmpegPath.toString();
            ConfigManager.save();
            return;
        }
        if (!ConfigManager.get().autoDownloadBinaries) return;

        String os = System.getProperty("os.name").toLowerCase();
        String arch = System.getProperty("os.arch").toLowerCase();
        String assetPattern;
        if (os.contains("win")) {
            assetPattern = "ffmpeg-.*-win64-gpl.zip";
        } else if (os.contains("mac")) {
            assetPattern = (arch.contains("aarch64") || arch.contains("arm64")) ? "ffmpeg-.*-macos_arm64.zip" : "ffmpeg-.*-macos64-gpl.zip";
        } else {
            assetPattern = (arch.contains("aarch64") || arch.contains("arm64")) ? "ffmpeg-.*-linux_arm64-gpl.tar.xz" : "ffmpeg-.*-linux64-gpl.tar.xz";
        }

        downloadAndExtractFfmpeg(assetPattern, ffmpegPath);
        if (Files.exists(ffmpegPath)) {
            try {
                ffmpegPath.toFile().setExecutable(true, false);
            } catch (Exception ignored) {}
            ConfigManager.get().ffmpegPath = ffmpegPath.toString();
            ConfigManager.save();
        }
    }

    private static Path getYtDlpPath() {
        return getBinDir().resolve(System.getProperty("os.name").toLowerCase().contains("win") ? "yt-dlp.exe" : "yt-dlp");
    }

    private static Path getFfmpegPath() {
        return getBinDir().resolve(System.getProperty("os.name").toLowerCase().contains("win") ? "ffmpeg.exe" : "ffmpeg");
    }

    private static boolean isExecutable(Path path) {
        try {
            String name = path.getFileName() == null ? "" : path.getFileName().toString().toLowerCase(Locale.ROOT);
            String versionFlag = name.equals("ffmpeg") || name.equals("ffmpeg.exe") ? "-version" : "--version";
            ProcessBuilder pb = new ProcessBuilder(path.toString(), versionFlag);
            pb.redirectErrorStream(true);
            Process p = pb.start();
            if (!p.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return false;
            }
            return p.exitValue() == 0;
        } catch (Exception e) {
            return false;
        }
    }

    private static void downloadGitHubAsset(String owner, String repo, String assetName, Path dest) throws IOException {
        URL url = new URL("https://api.github.com/repos/" + owner + "/" + repo + "/releases/latest");
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setRequestProperty("Accept", "application/vnd.github.v3+json");
        conn.setRequestProperty("User-Agent", "RimakiSB");
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(30000);
        try (InputStream is = conn.getInputStream()) {
            String json = new String(is.readAllBytes());
            String assetUrl = extractAssetUrl(json, assetName);
            if (assetUrl == null) throw new IOException("Asset not found: " + assetName);

            Path temp = Files.createTempFile("rimakisb-dl-", ".tmp");
            try {
                downloadWithProgress(assetUrl, temp, "Downloading " + assetName);
                String expectedSha256 = resolveExpectedSha256(json, owner, repo, assetName);
                verifySha256(temp, expectedSha256, assetName);
                Files.move(temp, dest, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (Exception e) {
                Files.deleteIfExists(temp);
                if (e instanceof IOException io) throw io;
                throw new IOException("Failed to download/verify " + assetName + ": " + e.getMessage(), e);
            }
        }
    }

    private static String extractAssetUrl(String json, String assetName) {
        Pattern p = Pattern.compile("\"name\"\\s*:\\s*\"" + Pattern.quote(assetName) + "\"[\\s\\S]*?\"browser_download_url\"\\s*:\\s*\"([^\"]+)\"");
        Matcher m = p.matcher(json);
        if (m.find()) return m.group(1);
        p = Pattern.compile("\"browser_download_url\"\\s*:\\s*\"([^\"]*" + Pattern.quote(assetName) + ")\"");
        m = p.matcher(json);
        if (m.find()) return m.group(1);
        return null;
    }

    private static void downloadAndExtractFfmpeg(String assetPattern, Path dest) throws IOException {
        URL url = new URL(FFMPEG_RELEASES);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setRequestProperty("Accept", "application/vnd.github.v3+json");
        conn.setRequestProperty("User-Agent", "RimakiSB");
        try (InputStream is = conn.getInputStream()) {
            String json = new String(is.readAllBytes());
            Pattern p = Pattern.compile("\"browser_download_url\"\\s*:\\s*\"([^\"]*" + assetPattern + ")\"");
            Matcher m = p.matcher(json);
            if (!m.find()) throw new IOException("FFmpeg asset not matching: " + assetPattern);
            String assetUrl = m.group(1);
            String assetName = assetUrl.substring(assetUrl.lastIndexOf('/') + 1);

            Path tempArchive = Files.createTempFile("ffmpeg-", ".tmp");
            Path tempBin = Files.createTempFile("ffmpeg-bin-", ".tmp");
            try {
                downloadWithProgress(assetUrl, tempArchive, "Downloading FFmpeg");
                String expectedSha256 = resolveExpectedSha256(json, "BtbN", "FFmpeg-Builds", assetName);
                verifySha256(tempArchive, expectedSha256, assetName);

                if (assetUrl.endsWith(".zip")) {
                    extractZip(tempArchive, tempBin);
                } else if (assetUrl.endsWith(".tar.xz") || assetUrl.endsWith(".tar.gz")) {
                    extractTar(tempArchive, tempBin);
                } else {
                    throw new IOException("Unsupported FFmpeg archive type: " + assetName);
                }
                if (!Files.exists(tempBin) || Files.size(tempBin) == 0) {
                    throw new IOException("FFmpeg binary not found in archive: " + assetName);
                }
                Files.move(tempBin, dest, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (Exception e) {
                Files.deleteIfExists(tempArchive);
                Files.deleteIfExists(tempBin);
                if (e instanceof IOException io) throw io;
                throw new IOException("Failed to download/verify FFmpeg: " + e.getMessage(), e);
            } finally {
                Files.deleteIfExists(tempArchive);
                Files.deleteIfExists(tempBin);
            }
        }
    }

    private static void downloadWithProgress(String urlStr, Path dest, String description) throws IOException {
        URL url = new URL(urlStr);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(300000);
        conn.setRequestProperty("User-Agent", "RimakiSB");
        long total = conn.getContentLengthLong();

        try (InputStream in = conn.getInputStream();
             OutputStream out = Files.newOutputStream(dest, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING)) {
            byte[] buffer = new byte[8192];
            long downloaded = 0;
            int read;
            long lastUpdate = 0;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
                downloaded += read;
                long now = System.currentTimeMillis();
                if (now - lastUpdate > 500) {
                    DownloaderManager.reportProgress(description, total > 0 ? (double) downloaded / total : -1);
                    lastUpdate = now;
                }
            }
        }
    }

    private static String resolveExpectedSha256(String releaseJson, String owner, String repo, String assetName) throws IOException {
        // Preferred: release asset named SHA256SUMS / SHA2-256SUMS / checksums.sha256 containing "<hash>  <name>"
        String[] checksumNames = {"SHA2-256SUMS", "SHA256SUMS", "sha256sums.txt", "checksums.sha256", "checksums.txt"};
        for (String name : checksumNames) {
            String checksumUrl = extractAssetUrl(releaseJson, name);
            if (checksumUrl == null) continue;
            String sums = downloadText(checksumUrl);
            String hash = findHashForAsset(sums, assetName);
            if (hash != null) return hash;
        }

        // Fallback: GitHub release asset digest field (when present): "digest":"sha256:..."
        String digest = extractDigestForAsset(releaseJson, assetName);
        if (digest != null) return digest;

        // Some repos publish per-asset .sha256 files.
        String perAssetUrl = extractAssetUrl(releaseJson, assetName + ".sha256");
        if (perAssetUrl != null) {
            String text = downloadText(perAssetUrl);
            String hash = findHashForAsset(text, assetName);
            if (hash == null) hash = findAnySha256(text);
            if (hash != null) return hash;
        }

        throw new IOException("No SHA256 checksum found for " + owner + "/" + repo + " asset " + assetName + ". Refusing to install unverified binary.");
    }

    private static String extractDigestForAsset(String json, String assetName) {
        // Very small JSON scrape: locate asset block by name then look for "digest":"sha256:..."
        Pattern block = Pattern.compile("\\{[^\\{]*?\\\"name\\\"\\s*:\\s*\\\"" + Pattern.quote(assetName) + "\\\"[\\s\\S]*?\\}", Pattern.DOTALL);
        Matcher m = block.matcher(json);
        if (m.find()) {
            String b = m.group();
            Matcher d = Pattern.compile("\\\"digest\\\"\\s*:\\s*\\\"sha256:([a-fA-F0-9]{64})\\\"").matcher(b);
            if (d.find()) return d.group(1).toLowerCase(Locale.ROOT);
        }
        return null;
    }

    private static String findHashForAsset(String checksumText, String assetName) {
        String[] lines = checksumText.split("\\R");
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || !trimmed.contains(assetName)) continue;
            Matcher m = Pattern.compile("([a-fA-F0-9]{64})").matcher(trimmed);
            if (m.find()) return m.group(1).toLowerCase(Locale.ROOT);
        }
        // Sometimes format is "<hash>" alone in per-file checksum
        if (lines.length == 1) return findAnySha256(lines[0]);
        return null;
    }

    private static String findAnySha256(String text) {
        Matcher m = Pattern.compile("([a-fA-F0-9]{64})").matcher(text);
        return m.find() ? m.group(1).toLowerCase(Locale.ROOT) : null;
    }

    private static String downloadText(String urlStr) throws IOException {
        URL url = new URL(urlStr);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(60000);
        conn.setRequestProperty("User-Agent", "RimakiSB");
        try (InputStream is = conn.getInputStream()) {
            return new String(is.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
    }

    private static void verifySha256(Path file, String expectedHex, String label) throws IOException {
        if (expectedHex == null || !expectedHex.matches("[a-fA-F0-9]{64}")) {
            throw new IOException("Invalid expected SHA256 for " + label);
        }
        String actual = sha256Hex(file);
        if (!actual.equalsIgnoreCase(expectedHex)) {
            throw new IOException("SHA256 mismatch for " + label + ": expected " + expectedHex + " got " + actual);
        }
    }

    private static String sha256Hex(Path file) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream in = Files.newInputStream(file)) {
                byte[] buf = new byte[8192];
                int r;
                while ((r = in.read(buf)) != -1) digest.update(buf, 0, r);
            }
            byte[] bytes = digest.digest();
            StringBuilder sb = new StringBuilder(bytes.length * 2);
            for (byte b : bytes) sb.append(String.format(Locale.ROOT, "%02x", b));
            return sb.toString();
        } catch (Exception e) {
            if (e instanceof IOException io) throw io;
            throw new IOException("Failed to compute SHA256 for " + file, e);
        }
    }

    private static void extractZip(Path archive, Path dest) throws IOException {
        try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(archive.toFile())) {
            zip.stream()
                .filter(e -> e.getName().endsWith("ffmpeg") || e.getName().endsWith("ffmpeg.exe"))
                .findFirst()
                .ifPresent(entry -> {
                    try (InputStream is = zip.getInputStream(entry)) {
                        Files.copy(is, dest, StandardCopyOption.REPLACE_EXISTING);
                    } catch (IOException e) {
                        e.printStackTrace();
                    }
                });
        }
    }

    private static void extractTar(Path archive, Path dest) throws IOException {
        try (InputStream fis = Files.newInputStream(archive);
             InputStream compressed = archive.getFileName().toString().endsWith(".xz")
                 ? new org.apache.commons.compress.compressors.xz.XZCompressorInputStream(fis)
                 : new java.util.zip.GZIPInputStream(fis);
             java.io.BufferedInputStream bis = new java.io.BufferedInputStream(compressed)) {
            byte[] header = new byte[512];
            while (bis.read(header, 0, 512) == 512) {
                String name = new String(header, 0, 100).trim();
                if (name.contains("ffmpeg") && !name.endsWith("/")) {
                    long size = parseOctal(new String(header, 124, 12).trim());
                    try (OutputStream out = Files.newOutputStream(dest, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING)) {
                        byte[] buffer = new byte[8192];
                        long remaining = size;
                        int read;
                        while (remaining > 0 && (read = bis.read(buffer, 0, (int) Math.min(buffer.length, remaining))) != -1) {
                            out.write(buffer, 0, read);
                            remaining -= read;
                        }
                    }
                    break;
                }
                long size = parseOctal(new String(header, 124, 12).trim());
                long skipBlocks = (size + 511) / 512;
                bis.skipNBytes(skipBlocks * 512);
            }
        }
    }

    private static long parseOctal(String s) {
        long val = 0;
        for (char c : s.toCharArray()) {
            if (c >= '0' && c <= '7') val = val * 8 + (c - '0');
        }
        return val;
    }

    public static String resolveYtDlpPath() {
        String configured = ConfigManager.get().ytDlpPath;
        if (configured != null && !configured.isBlank() && Files.isRegularFile(Path.of(configured)) && Files.isExecutable(Path.of(configured))) {
            return configured;
        }
        Path auto = getYtDlpPath();
        if (Files.isExecutable(auto)) return auto.toString();
        Path pathBinary = findExecutable("yt-dlp");
        return pathBinary == null ? "yt-dlp" : pathBinary.toString();
    }

    public static String resolveFfmpegPath() {
        String configured = ConfigManager.get().ffmpegPath;
        if (configured != null && !configured.isBlank() && Files.isRegularFile(Path.of(configured)) && Files.isExecutable(Path.of(configured))) {
            return configured;
        }
        Path auto = getFfmpegPath();
        if (Files.isExecutable(auto)) return auto.toString();
        if (System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("mac")) {
            Path brew = findExecutable("brew");
            if (brew != null) {
                try {
                    Process process = new ProcessBuilder(brew.toString(), "--prefix", "ffmpeg")
                        .redirectErrorStream(true).start();
                    if (!process.waitFor(10, java.util.concurrent.TimeUnit.SECONDS)) {
                        process.destroyForcibly();
                    } else if (process.exitValue() == 0) {
                        String prefix;
                        try (var in = process.getInputStream()) { prefix = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).trim(); }
                        Path candidate = Path.of(prefix).resolve("bin").resolve("ffmpeg");
                        if (Files.isExecutable(candidate)) return candidate.toString();
                    }
                } catch (Exception e) {
                    net.rimaki.rimakisb.RimakiSB.LOGGER.debug("Homebrew ffmpeg probe did not find an installed package", e);
                }
            }
            // Homebrew's standard prefix links remain useful when brew is updating or its
            // prefix command times out during startup. Only accept a runnable executable.
            for (Path candidate : List.of(
                Path.of("/opt/homebrew/opt/ffmpeg/bin/ffmpeg"),
                Path.of("/usr/local/opt/ffmpeg/bin/ffmpeg")
            )) {
                if (Files.isExecutable(candidate)) return candidate.toString();
            }
        }
        Path pathBinary = findExecutable("ffmpeg");
        return pathBinary == null ? "ffmpeg" : pathBinary.toString();
    }

    private static Path findExecutable(String name) {
        String path = System.getenv("PATH");
        if (path != null) for (String entry : path.split(java.io.File.pathSeparator)) {
            if (entry.isBlank()) continue;
            Path candidate = Path.of(entry).resolve(name);
            if (Files.isRegularFile(candidate) && Files.isExecutable(candidate)) return candidate;
        }
        if (name.equals("brew")) {
            for (String candidate : List.of("/opt/homebrew/bin/brew", "/usr/local/bin/brew")) {
                Path p = Path.of(candidate);
                if (Files.isExecutable(p)) return p;
            }
        }
        return null;
    }
}
