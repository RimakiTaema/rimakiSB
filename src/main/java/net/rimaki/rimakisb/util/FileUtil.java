package net.rimaki.rimakisb.util;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;

public final class FileUtil {
    private static final Pattern WINDOWS_RESERVED = Pattern.compile(
        "^(CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])(\\..*)?$",
        Pattern.CASE_INSENSITIVE
    );
    private static final Pattern INVALID_CHARS = Pattern.compile("[\\x00-\\x1F\\x7F<>:\"/\\\\|?*]");
    private static final int MAX_FILENAME_LENGTH = 200;

    private FileUtil() {}

    public static String sanitizeFileName(String input) {
        if (input == null || input.isBlank()) {
            return "sound";
        }
        // Replace invalid chars with underscore
        String sanitized = INVALID_CHARS.matcher(input).replaceAll("_");
        // Allow Unicode letters, numbers, dot, underscore, hyphen, space
        sanitized = sanitized.replaceAll("[^\\p{L}\\p{N}._\\- ]", "_");
        // Trim
        sanitized = sanitized.trim();
        // Prevent reserved names on Windows
        if (WINDOWS_RESERVED.matcher(sanitized).matches()) {
            sanitized = "_" + sanitized;
        }
        // Limit length
        if (sanitized.length() > MAX_FILENAME_LENGTH) {
            int dot = sanitized.lastIndexOf('.');
            if (dot > 0 && dot > MAX_FILENAME_LENGTH - 10) {
                sanitized = sanitized.substring(0, MAX_FILENAME_LENGTH);
            } else if (dot > 0) {
                String base = sanitized.substring(0, dot);
                String ext = sanitized.substring(dot);
                if (base.length() > MAX_FILENAME_LENGTH - ext.length()) {
                    base = base.substring(0, MAX_FILENAME_LENGTH - ext.length());
                }
                sanitized = base + ext;
            } else {
                sanitized = sanitized.substring(0, MAX_FILENAME_LENGTH);
            }
        }
        return sanitized.isEmpty() ? "sound" : sanitized;
    }

    public static Path resolveUnique(Path dir, String fileName) throws IOException {
        Path base = dir.resolve(fileName);
        if (!Files.exists(base)) {
            return base;
        }
        int dot = fileName.lastIndexOf('.');
        String name = dot > 0 ? fileName.substring(0, dot) : fileName;
        String ext = dot > 0 ? fileName.substring(dot) : "";
        for (int i = 1; i < 1000; i++) {
            Path candidate = dir.resolve(name + "_" + i + ext);
            if (!Files.exists(candidate)) {
                return candidate;
            }
        }
        throw new IOException("Too many files with same base name: " + fileName);
    }

    public static boolean isSafePath(Path base, Path target) {
        try {
            Path rel = base.toAbsolutePath().normalize().relativize(target.toAbsolutePath().normalize());
            return !rel.toString().startsWith("..") && !rel.toString().contains("..");
        } catch (Exception e) {
            return false;
        }
    }
}