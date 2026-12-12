package net.rimaki.rimakisb.gui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.rimaki.rimakisb.config.ConfigManager;
import net.rimaki.rimakisb.gui.components.PixelFont;
import net.rimaki.rimakisb.sound.PlaybackManager;
import net.rimaki.rimakisb.sound.SoundEntry;
import net.rimaki.rimakisb.sound.SourceMetadata;

/**
 * In-game HUD Now Playing pill shown outside SoundboardScreen (Figma "Queue / HUD now playing").
 */
public final class HudPlayerOverlay {
    private static final int BG = 0xF21E1E1E;
    private static final int BORDER_STRONG = 0xFF3F3F3F;
    private static final int RAIL = 0xFF252525;
    private static final int ACCENT = 0xFF4A9EFF;
    private static final int TEXT = 0xFFE0E0E0;
    private static final int MUTED = 0xFF9A9A9A;

    private HudPlayerOverlay() {}

    public static void render(GuiGraphicsExtractor g, Font font, int screenWidth, int screenHeight) {
        if (!ConfigManager.get().showHudPlayer || !PlaybackManager.hasCurrent()) return;
        SoundEntry entry = PlaybackManager.getCurrentEntry();
        if (entry == null) return;

        boolean playing = PlaybackManager.isPlaying();
        boolean paused = PlaybackManager.isPaused();
        if (!playing && !paused) return;

        int guiScale = Math.max(1, Minecraft.getInstance().getWindow().getGuiScale());
        float forced = 3f / guiScale;
        float uiScale = Math.max(0.5f, Math.min(forced, Math.min(screenWidth / 480f, screenHeight / 270f)));
        float availW = screenWidth / uiScale;

        String name = font.plainSubstrByWidth(entry.name, 110);
        double duration = PlaybackManager.getDurationSeconds();
        double pos = PlaybackManager.getPositionSeconds();
        String timeText = SourceMetadata.formatDuration(pos) + " / " + SourceMetadata.formatDuration(duration);
        String nextTitle = PlaybackManager.getNextTrackTitle();
        String nextText = nextTitle == null ? null : font.plainSubstrByWidth("Next: " + nextTitle, 90);

        int eqW = 8;
        int progressW = 56;
        int gap = 8;
        int padX = 8;
        int h = 22;

        int w = padX + eqW + gap + font.width(name) + gap + progressW + gap + font.width(timeText)
            + (nextText != null ? gap + font.width(nextText) : 0) + padX;
        int x = Math.max(8, Math.round((availW - w) / 2f));
        int y = 14;

        g.pose().pushMatrix();
        g.pose().scale(uiScale, uiScale);

        g.fill(x, y, x + w, y + h, BG);
        g.outline(x, y, w, h, BORDER_STRONG);

        int cursor = x + padX;
        int eqBottom = y + 15;
        if (playing) {
            long t = System.currentTimeMillis();
            for (int i = 0; i < 3; i++) {
                int barH = 3 + Math.abs((int) Math.round(5 * Math.sin(t / 180.0 + i * 1.7)));
                g.fill(cursor + i * 3, eqBottom - barH, cursor + i * 3 + 2, eqBottom, ACCENT);
            }
        } else {
            g.fill(cursor + 1, eqBottom - 7, cursor + 3, eqBottom, MUTED);
            g.fill(cursor + 5, eqBottom - 7, cursor + 7, eqBottom, MUTED);
        }
        cursor += eqW + gap;

        int textY = y + (h - font.lineHeight) / 2;
        g.text(font, PixelFont.of(name), cursor, textY, TEXT);
        cursor += font.width(name) + gap;

        int barY = y + (h - 3) / 2;
        g.fill(cursor, barY, cursor + progressW, barY + 3, RAIL);
        float frac = duration > 0 ? (float) Math.max(0, Math.min(1, pos / duration)) : 0f;
        int fillW = Math.round(progressW * frac);
        if (fillW > 0) g.fill(cursor, barY, cursor + fillW, barY + 3, playing ? ACCENT : BORDER_STRONG);
        cursor += progressW + gap;

        g.text(font, PixelFont.of(timeText), cursor, textY, MUTED);
        cursor += font.width(timeText) + gap;

        if (nextText != null) {
            g.text(font, PixelFont.of(nextText), cursor, textY, MUTED);
        }

        g.pose().popMatrix();
    }
}
