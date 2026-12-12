package net.rimaki.rimakisb.sound;

import net.rimaki.rimakisb.config.ConfigManager;
import net.rimaki.rimakisb.util.FileUtil;
import net.rimaki.rimakisb.util.ThreadUtil;
import net.rimaki.rimakisb.voice.VoiceManager;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

public final class SoundRegistry {
    private static final Map<String, SoundEntry> sounds = new ConcurrentHashMap<>();
    private static final Map<String, short[]> decodedPcm = new ConcurrentHashMap<>();
    private static volatile boolean loading = false;
    private static volatile CompletableFuture<Void> activeLoad = CompletableFuture.completedFuture(null);
    private static volatile Runnable previewStop;

    private SoundRegistry() {}

    public static void init() {
        reloadAsync();
    }

    public static synchronized CompletableFuture<Void> reloadAsync() {
        if (loading) return activeLoad.thenCompose(ignored -> reloadAsync());
        loading = true;
        activeLoad = CompletableFuture.runAsync(() -> {
            try {
                doReload();
            } catch (IOException e) {
                throw new java.util.concurrent.CompletionException(e);
            } finally {
                loading = false;
            }
        }, ThreadUtil.decoderPool());
        return activeLoad;
    }

    private static void doReload() throws IOException {
        Path soundFolder = ConfigManager.getSoundFolder();
        Files.createDirectories(soundFolder);

        Map<String, SoundEntry> newSounds = new ConcurrentHashMap<>();
        Map<String, short[]> newPcm = new ConcurrentHashMap<>();

        try (Stream<Path> stream = Files.list(soundFolder)) {
            stream.filter(p -> {
                String name = p.getFileName().toString().toLowerCase();
                return name.endsWith(".ogg") || name.endsWith(".wav") || name.endsWith(".mp3");
            }).forEach(path -> {
                try {
                    String id = FileUtil.sanitizeFileName(path.getFileName().toString());
                    SoundEntry entry = SoundEntry.fromFile(path, id);
                    newSounds.put(id, entry);
                    preload(entry, newPcm);
                } catch (Exception e) {
                    System.err.println("[RimakiSB] Failed to load sound: " + path + " - " + e.getMessage());
                }
            });
        }

        sounds.clear();
        sounds.putAll(newSounds);
        decodedPcm.clear();
        decodedPcm.putAll(newPcm);
    }

    private static void preload(SoundEntry entry, Map<String, short[]> target) {
        try {
            AudioDecoder.DecodedAudio decoded = AudioDecoder.decode(entry.file);
            short[] pcm = decoded.toShortArray();
            short[] resampled = AudioResampler.resampleToVoiceFormat(pcm, decoded.sampleRate, decoded.channels);
            target.put(entry.id, resampled);
        } catch (Exception e) {
            entry.loadError = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            System.err.println("[RimakiSB] Failed to preload: " + entry.file + " - " + e.getMessage());
        }
    }

    public static Collection<SoundEntry> getAllSounds() {
        return Collections.unmodifiableCollection(sounds.values());
    }

    public static long getFailedSoundCount() {
        return sounds.values().stream().filter(sound -> sound.loadError != null).count();
    }

    public static List<SoundEntry> getSortedSounds(String search, boolean favoritesOnly) {
        List<SoundEntry> list = new ArrayList<>(sounds.values());
        if (favoritesOnly) {
            list.removeIf(e -> !ConfigManager.get().getOrCreateSoundSettings(e.id).favorite);
        }
        if (search != null && !search.isBlank()) {
            String lower = search.toLowerCase();
            list.removeIf(e -> !e.name.toLowerCase(Locale.ROOT).contains(lower) &&
                (e.metadata == null || ((e.metadata.title == null || !e.metadata.title.toLowerCase(Locale.ROOT).contains(lower)) &&
                    (e.metadata.platform == null || !e.metadata.platform.toLowerCase(Locale.ROOT).contains(lower)) &&
                    (e.metadata.url == null || !e.metadata.url.toLowerCase(Locale.ROOT).contains(lower)))));
        }
        list.sort((a, b) -> {
            boolean fa = ConfigManager.get().getOrCreateSoundSettings(a.id).favorite;
            boolean fb = ConfigManager.get().getOrCreateSoundSettings(b.id).favorite;
            if (fa != fb) return fb ? 1 : -1;
            return a.name.compareToIgnoreCase(b.name);
        });
        return list;
    }

    public static SoundEntry getSound(String id) { return sounds.get(id); }
    public static short[] getPcm(String id) { return decodedPcm.get(id); }

    public static void playSound(String id) {
        playSound(id, 1.0);
    }

    public static void playSound(String id, double speed) {
        SoundEntry entry = sounds.get(id);
        short[] pcm = decodedPcm.get(id);
        if (entry == null || pcm == null) return;

        // Apply a private PCM copy so effects belong only to this sound and never leak to another play.
        net.rimaki.rimakisb.config.SoundSettings settings = ConfigManager.get().getOrCreateSoundSettings(id);
        pcm = AudioFilters.apply(pcm, settings);
        pcm = AudioFilters.resampleSpeed(pcm, speed);

        // Local playback: create a fresh ring buffer per play
        RingBuffer localRb = new RingBuffer(pcm.length + 960);
        localRb.write(pcm, 0, pcm.length);
        localRb.markEndOfStream();
        SoundPlayer.getInstance().play(entry, localRb);

        // Voice chat: submit frames (bridge queues them)
        VoiceManager.submitToVoiceChat(pcm, settings.voiceVolume);
    }

    /** Restarts local playback of a sound from an offset (seconds) into its decoded PCM. */
    public static void playSoundFrom(String id, double offsetSeconds) {
        playSoundFrom(id, offsetSeconds, 1.0);
    }

    /** Restarts local playback of a sound from an offset (seconds) at the requested playback speed. */
    public static void playSoundFrom(String id, double offsetSeconds, double speed) {
        SoundEntry entry = sounds.get(id);
        short[] pcm = decodedPcm.get(id);
        if (entry == null || pcm == null) return;
        int offset = (int) Math.max(0, Math.min(pcm.length, offsetSeconds * 48000.0));
        if (offset >= pcm.length) offset = pcm.length;
        net.rimaki.rimakisb.config.SoundSettings settings = ConfigManager.get().getOrCreateSoundSettings(id);
        short[] slice = java.util.Arrays.copyOfRange(pcm, offset, pcm.length);
        slice = AudioFilters.apply(slice, settings);
        slice = AudioFilters.resampleSpeed(slice, speed);
        RingBuffer localRb = new RingBuffer(slice.length + 960);
        localRb.write(slice, 0, slice.length);
        localRb.markEndOfStream();
        SoundPlayer.getInstance().play(entry, localRb);
    }

    public static boolean playLocalPreview(short[] pcm) {
        if (pcm == null || pcm.length == 0) return false;
        stopLocalPreview();
        RingBuffer buffer = new RingBuffer(pcm.length + AudioResampler.getFrameSize());
        buffer.write(pcm, 0, pcm.length);
        buffer.markEndOfStream();
        previewStop = SoundPlayer.getInstance().playPreview(buffer);
        return previewStop != null;
    }

    public static void stopLocalPreview() {
        Runnable stop = previewStop;
        previewStop = null;
        if (stop != null) stop.run();
    }

    public static void stopAll() {
        SoundPlayer.getInstance().stopAll();
        VoiceManager.stopVoiceChat();
    }

    public static boolean isLoading() { return loading; }
}
