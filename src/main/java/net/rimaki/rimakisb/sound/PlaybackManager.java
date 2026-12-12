package net.rimaki.rimakisb.sound;

import net.rimaki.rimakisb.config.ConfigManager;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Shared playback transport, queue, loop, and speed controller living outside SoundboardScreen
 * so playback continues, advances through the queue, and renders on the in-game HUD while the
 * soundboard UI is closed.
 */
public final class PlaybackManager {
    public enum LoopMode { OFF, ONE, ALL }

    public static final float[] SPEED_OPTIONS = {0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f};

    private static final List<String> PLAY_QUEUE = new ArrayList<>();
    private static String currentId;
    private static float seekBase;
    private static boolean currentWasPlaying;
    private static LoopMode loopMode = LoopMode.OFF;
    private static float playbackSpeed = 1.0f;
    private static boolean queueOpen;

    private PlaybackManager() {}

    public static String getCurrentId() { return currentId; }
    public static boolean hasCurrent() { return currentId != null && SoundRegistry.getSound(currentId) != null; }
    public static SoundEntry getCurrentEntry() { return currentId == null ? null : SoundRegistry.getSound(currentId); }

    public static boolean isPlaying() {
        return hasCurrent() && SoundPlayer.getInstance().isPlaying(currentId) && !SoundPlayer.getInstance().isPaused(currentId);
    }

    public static boolean isPaused() {
        return hasCurrent() && SoundPlayer.getInstance().isPaused(currentId);
    }

    public static double getPositionSeconds() {
        SoundEntry entry = getCurrentEntry();
        if (entry == null) return 0;
        double pos = seekBase + SoundPlayer.getInstance().getPositionSeconds(currentId) * playbackSpeed;
        return entry.duration > 0 ? Math.min(entry.duration, pos) : pos;
    }

    public static double getDurationSeconds() {
        SoundEntry entry = getCurrentEntry();
        return entry == null ? 0 : entry.duration;
    }

    public static LoopMode getLoopMode() { return loopMode; }
    public static void setLoopMode(LoopMode mode) { loopMode = mode == null ? LoopMode.OFF : mode; }
    public static boolean isLoopActive() { return loopMode != LoopMode.OFF; }

    public static float getPlaybackSpeed() { return playbackSpeed; }
    public static void setPlaybackSpeed(float speed) {
        float clamped = Math.max(0.25f, Math.min(4.0f, speed));
        if (Math.abs(clamped - playbackSpeed) < 0.001f) return;
        double currentPos = getPositionSeconds();
        boolean active = isPlaying();
        boolean paused = isPaused();
        playbackSpeed = clamped;
        if (hasCurrent() && (active || paused)) {
            SoundPlayer.getInstance().stop(currentId);
            seekBase = (float) currentPos;
            SoundRegistry.playSoundFrom(currentId, currentPos, playbackSpeed);
            currentWasPlaying = SoundPlayer.getInstance().isPlaying(currentId);
            if (paused) SoundPlayer.getInstance().setPaused(currentId, true);
        }
    }

    public static boolean isFadeOutOnStop() { return ConfigManager.get().fadeOutOnStop; }
    public static void setFadeOutOnStop(boolean fade) {
        ConfigManager.get().fadeOutOnStop = fade;
        ConfigManager.saveImmediate();
    }

    public static boolean isQueueOpen() { return queueOpen; }
    public static void setQueueOpen(boolean open) { queueOpen = open; }
    public static void toggleQueueOpen() { queueOpen = !queueOpen; }

    public static List<String> getQueue() { return Collections.unmodifiableList(PLAY_QUEUE); }
    public static int getQueueSize() { return PLAY_QUEUE.size(); }
    public static boolean isInQueue(String id) { return PLAY_QUEUE.contains(id); }
    public static void addToQueue(String id) { if (id != null && !PLAY_QUEUE.contains(id)) PLAY_QUEUE.add(id); }
    public static void removeFromQueue(String id) { PLAY_QUEUE.remove(id); }
    public static void clearQueue() { PLAY_QUEUE.clear(); }
    public static void moveQueueItem(int from, int to) {
        if (from < 0 || from >= PLAY_QUEUE.size() || to < 0 || to >= PLAY_QUEUE.size() || from == to) return;
        String id = PLAY_QUEUE.remove(from);
        PLAY_QUEUE.add(to, id);
    }

    /** Returns the display name of the next sound in queue/loop, or null when nothing is queued next. */
    public static String getNextTrackTitle() {
        if (PLAY_QUEUE.isEmpty()) {
            if (loopMode == LoopMode.ONE && hasCurrent()) return getCurrentEntry().name;
            return null;
        }
        int idx = currentId == null ? -1 : PLAY_QUEUE.indexOf(currentId);
        String nextId = null;
        if (idx >= 0 && idx + 1 < PLAY_QUEUE.size()) nextId = PLAY_QUEUE.get(idx + 1);
        else if (idx < 0) nextId = PLAY_QUEUE.get(0);
        else if (loopMode == LoopMode.ALL) nextId = PLAY_QUEUE.get(0);
        else if (loopMode == LoopMode.ONE && hasCurrent()) nextId = currentId;
        if (nextId == null) return null;
        SoundEntry entry = SoundRegistry.getSound(nextId);
        return entry == null ? null : entry.name;
    }

    public static void playEntry(String id) {
        if (id == null) return;
        SoundPlayer player = SoundPlayer.getInstance();
        if (id.equals(currentId) && player.isPaused(id)) {
            player.setPaused(id, false);
            currentWasPlaying = true;
            return;
        }
        if (currentId != null && !currentId.equals(id)) stopSound(currentId);
        currentId = id;
        seekBase = 0;
        SoundRegistry.playSound(id, playbackSpeed);
        currentWasPlaying = player.isPlaying(id);
    }

    /** Records an external hotkey trigger so the HUD Now Playing bar reflects the triggered sound. */
    public static void playFromHotkey(String id) {
        if (id == null) return;
        currentId = id;
        seekBase = 0;
        SoundRegistry.playSound(id, playbackSpeed);
        currentWasPlaying = SoundPlayer.getInstance().isPlaying(id);
    }

    public static void togglePlayPause() {
        if (currentId == null) {
            if (!PLAY_QUEUE.isEmpty()) playEntry(PLAY_QUEUE.get(0));
            return;
        }
        SoundPlayer player = SoundPlayer.getInstance();
        if (player.isPaused(currentId)) {
            player.setPaused(currentId, false);
            currentWasPlaying = true;
        } else if (player.isPlaying(currentId)) {
            player.setPaused(currentId, true);
        } else {
            seekBase = 0;
            SoundRegistry.playSound(currentId, playbackSpeed);
            currentWasPlaying = player.isPlaying(currentId);
        }
    }

    public static void stopCurrent() {
        if (currentId != null) stopSound(currentId);
        currentId = null;
        seekBase = 0;
        currentWasPlaying = false;
    }

    public static void stopAll() {
        if (isFadeOutOnStop()) SoundPlayer.getInstance().stopAllWithFade();
        else SoundPlayer.getInstance().stopAll();
        net.rimaki.rimakisb.voice.VoiceManager.stopVoiceChat();
        currentId = null;
        seekBase = 0;
        currentWasPlaying = false;
    }

    private static void stopSound(String id) {
        if (isFadeOutOnStop()) SoundPlayer.getInstance().stopWithFade(id);
        else SoundPlayer.getInstance().stop(id);
    }

    public static void nextTrack(List<SoundEntry> libraryOrder) {
        if (!PLAY_QUEUE.isEmpty()) {
            int idx = currentId == null ? -1 : PLAY_QUEUE.indexOf(currentId);
            if (idx + 1 < PLAY_QUEUE.size()) { playEntry(PLAY_QUEUE.get(idx + 1)); return; }
            if (idx >= 0 && loopMode == LoopMode.ALL) { playEntry(PLAY_QUEUE.get(0)); return; }
            if (idx < 0) { playEntry(PLAY_QUEUE.get(0)); return; }
            return;
        }
        List<SoundEntry> list = libraryOrder != null ? libraryOrder : SoundRegistry.getSortedSounds("", false);
        if (list.isEmpty()) return;
        int idx = -1;
        for (int i = 0; i < list.size(); i++) if (list.get(i).id.equals(currentId)) { idx = i; break; }
        if (idx + 1 < list.size()) playEntry(list.get(idx + 1).id);
        else if (idx >= 0 && loopMode == LoopMode.ALL) playEntry(list.get(0).id);
        else if (idx < 0) playEntry(list.get(0).id);
    }

    public static void prevTrack(List<SoundEntry> libraryOrder) {
        if (!PLAY_QUEUE.isEmpty()) {
            int idx = currentId == null ? -1 : PLAY_QUEUE.indexOf(currentId);
            if (idx > 0) playEntry(PLAY_QUEUE.get(idx - 1));
            else if (idx == 0) restartCurrent();
            return;
        }
        List<SoundEntry> list = libraryOrder != null ? libraryOrder : SoundRegistry.getSortedSounds("", false);
        int idx = -1;
        for (int i = 0; i < list.size(); i++) if (list.get(i).id.equals(currentId)) { idx = i; break; }
        if (idx > 0) playEntry(list.get(idx - 1).id);
        else if (idx == 0 && currentId != null) restartCurrent();
    }

    private static void restartCurrent() {
        if (currentId == null) return;
        seekBase = 0;
        SoundPlayer.getInstance().stop(currentId);
        SoundRegistry.playSound(currentId, playbackSpeed);
        currentWasPlaying = SoundPlayer.getInstance().isPlaying(currentId);
    }

    public static void seekToFraction(double frac) {
        if (currentId == null) return;
        SoundEntry entry = SoundRegistry.getSound(currentId);
        if (entry == null || entry.duration <= 0) return;
        SoundPlayer player = SoundPlayer.getInstance();
        boolean wasPaused = player.isPaused(currentId);
        player.stop(currentId);
        double target = Math.max(0, Math.min(1, frac)) * entry.duration;
        seekBase = (float) target;
        SoundRegistry.playSoundFrom(currentId, target, playbackSpeed);
        currentWasPlaying = player.isPlaying(currentId);
        if (wasPaused) player.setPaused(currentId, true);
    }

    public static void seekBy(double deltaSeconds) {
        if (currentId == null) return;
        SoundEntry entry = SoundRegistry.getSound(currentId);
        if (entry == null || entry.duration <= 0) return;
        double pos = getPositionSeconds();
        double target = Math.max(0, Math.min(entry.duration, pos + deltaSeconds));
        seekToFraction(entry.duration > 0 ? target / entry.duration : 0);
    }

    /** Advances queue/loop state every client tick regardless of whether SoundboardScreen is open. */
    public static void tick(List<SoundEntry> libraryOrder) {
        if (currentId == null) return;
        SoundPlayer player = SoundPlayer.getInstance();
        if (player.isPaused(currentId)) { currentWasPlaying = false; return; }
        if (player.isPlaying(currentId)) { currentWasPlaying = true; return; }
        if (currentWasPlaying) {
            currentWasPlaying = false;
            onTrackEnded(libraryOrder);
        }
    }

    private static void onTrackEnded(List<SoundEntry> libraryOrder) {
        if (loopMode == LoopMode.ONE && currentId != null) {
            restartCurrent();
            return;
        }
        int idx = currentId == null ? -1 : PLAY_QUEUE.indexOf(currentId);
        if (idx >= 0 && idx + 1 < PLAY_QUEUE.size()) {
            playEntry(PLAY_QUEUE.get(idx + 1));
            return;
        }
        if (loopMode == LoopMode.ALL) {
            if (!PLAY_QUEUE.isEmpty()) {
                playEntry(PLAY_QUEUE.get(0));
                return;
            }
            List<SoundEntry> list = libraryOrder != null ? libraryOrder : SoundRegistry.getSortedSounds("", false);
            if (!list.isEmpty()) {
                int libIdx = -1;
                for (int i = 0; i < list.size(); i++) if (list.get(i).id.equals(currentId)) { libIdx = i; break; }
                playEntry(list.get((libIdx + 1) % list.size()).id);
                return;
            }
        }
        currentId = null;
        seekBase = 0;
    }
}
