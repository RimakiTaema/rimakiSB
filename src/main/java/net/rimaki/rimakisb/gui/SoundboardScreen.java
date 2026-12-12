package net.rimaki.rimakisb.gui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.network.chat.Component;
import com.mojang.blaze3d.platform.InputConstants;
import net.rimaki.rimakisb.config.ConfigManager;
import net.rimaki.rimakisb.config.ConfigScreen;
import net.rimaki.rimakisb.config.SoundSettings;
import net.rimaki.rimakisb.gui.components.SearchBar;
import net.rimaki.rimakisb.sound.SoundEntry;
import net.rimaki.rimakisb.sound.SoundRegistry;
import net.rimaki.rimakisb.sound.SoundPlayer;
import net.rimaki.rimakisb.keybind.HotkeyRegistry;
import net.rimaki.rimakisb.voice.VoiceManager;

import java.awt.Desktop;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Soundboard matching the RimakiSB Figma design, drawn in 480x270 design units scaled to fill the window (up to 3x). */
public final class SoundboardScreen extends Screen {
    private static final int PANEL = 0xF21E1E1E, CARD = 0xFF2D2D2D, HOVER = 0xFF3A3A3A, INPUT = 0xFF252525;
    private static final int BORDER = 0xFF333333, BORDER_STRONG = 0xFF3F3F3F, TEXT = 0xFFE0E0E0, MUTED = 0xFF9A9A9A;
    private static final int BLUE = 0xFF4A9EFF, BLUE_HOVER = 0xFF6BB0FF, DANGER = 0xFFF87171, GREEN = 0xFF4ADE80;
    private static final int GOLD = 0xFFFBBF24, ON_ACCENT = 0xFF0B1220, DISABLED = 0xFF777777;
    // Figma frame geometry (design units)
    private static final int PANEL_X = 20, PANEL_Y = 16;
    private static final int TOOLBAR_Y = PANEL_Y + 45, CONTENT_Y = PANEL_Y + 77;
    private static final int PLAYER_H = 54;
    private SearchBar search;
    private String query = "";
    private boolean favoritesOnly;
    private int scroll;
    private int columns = 3, cardW = 130, gridW = 406;
    private SoundEntry contextEntry;
    private int menuX, menuY;
    private boolean filtersOpen, confirmRemove;
    private boolean removeHotkeyWithSound, infoDialog;
    private boolean volumeDragging, playerVolDragging, seekDragging;
    private boolean scrollbarDragging;
    private boolean hotkeyDialog, volumeDialog, localOverrideDragging, voiceOverrideDragging;
    private int capturedHotkey = -1;
    private int hotIndex = -1;
    private int searchGeneration;
    private int tourStep = -1;
    // Forced effective 3x UI scale; the panel expands into spare GUI space instead of scaling up further.
    private float uiScale = 1f, offX, offY;
    private int panelW = 440, panelH = 238, inX = 33, inRight = 447, availW = 480, availH = 270, playerY = 193;
    // Playback transport + queue (Player Bar / Queue drawer). Static so the controls survive closing and reopening the screen (playback continues in SoundPlayer while away).
    private static String currentId;
    private static float seekBase;
    private static boolean currentWasPlaying, loopEnabled, queueOpen;
    private static final List<String> playQueue = new ArrayList<>();
    private int queueDragIndex = -1, queueDragFrom = -1;
    private double queueDragMouseY;

    public SoundboardScreen() { this(false); }
    public SoundboardScreen(boolean startTour) { super(Component.translatable("rimakisb.title")); if (startTour) tourStep = 0; }

    @Override protected void init() {
        // Force an effective 3x design scale (pose scale x game GUI scale), shrinking only to fit small windows.
        int guiScale = Math.max(1, Minecraft.getInstance().getWindow().getGuiScale());
        float forced = 3f / guiScale;
        uiScale = Math.max(0.5f, Math.min(forced, Math.min(width / 480f, height / 270f)));
        layout();
        offX = (width - availW * uiScale) / 2f;
        offY = (height - availH * uiScale) / 2f;
        search = new SearchBar(inX + 20, TOOLBAR_Y + 2, Math.max(60, inRight - inX - 112 - 44), 20, value -> {
            int generation = ++searchGeneration;
            java.util.concurrent.CompletableFuture.delayedExecutor(150, java.util.concurrent.TimeUnit.MILLISECONDS).execute(() -> Minecraft.getInstance().execute(() -> {
                if (generation == searchGeneration && Minecraft.getInstance().gui.screen() == this) { query = value; scroll = 0; hotIndex = -1; }
            }));
        });
        search.setBordered(false);
        search.setTextColor(TEXT);
        search.setHint(Component.translatable("rimakisb.gui.search"));
        search.setValue(query);
        addRenderableWidget(search);
        layout();
        if (!ConfigManager.get().introCompleted) Minecraft.getInstance().setScreenAndShow(new IntroScreen(this));
    }

    private void layout() {
        // Expand the panel into whatever GUI space is available at the forced scale (minimum 480x270 design frame).
        availW = Math.max(480, Math.round(width / uiScale));
        availH = Math.max(270, Math.round(height / uiScale));
        panelW = availW - PANEL_X * 2;
        panelH = availH - PANEL_Y * 2;
        inX = PANEL_X + 13;
        inRight = PANEL_X + panelW - 13;
        playerY = PANEL_Y + panelH - 7 - PLAYER_H;
        if (search != null) {
            search.setX(inX + 20);
            search.setWidth(Math.max(60, inRight - inX - 112 - 44));
        }
        int totalW = inRight - inX;
        int gridArea = totalW - 8 - (queueOpen ? 180 : 0);
        int fits = Math.max(1, (gridArea + 8) / 138);
        int wanted = Math.max(1, Math.min(10, ConfigManager.get().guiColumns));
        columns = queueOpen ? Math.max(2, Math.min(wanted, fits)) : Math.min(wanted, fits);
        columns = Math.max(1, columns);
        gridW = gridArea;
        cardW = Math.max(60, (gridW - (columns - 1) * 8) / columns);
        scroll = Math.max(0, Math.min(scroll, maxScroll()));
    }

    private boolean showPlayerBar() {
        return currentId != null;
    }
    // Footer row (Vol / Queue / Reload / Stop All) always stays visible, with the player/control bar under it while a sound is loaded.
    private int footerY() {
        return showPlayerBar() ? playerY - 4 - 28 : PANEL_Y + panelH - 7 - 28;
    }
    private int contentH() {
        return footerY() - 8 - CONTENT_Y;
    }
    private int seekTrackX, seekTrackW;
    private int footerSliderX = inX + 42, footerSliderW = 140;
    private int volSliderX, volSliderW = 44;
    private List<SoundEntry> sounds() { return SoundRegistry.getSortedSounds(query, favoritesOnly); }
    private int rows() { return (sounds().size() + columns - 1) / Math.max(1, columns); }
    private int maxScroll() { return Math.max(0, rows() * 48 - contentH()); }
    private double designX(double guiX) { return (guiX - offX) / uiScale; }
    private double designY(double guiY) { return (guiY - offY) / uiScale; }
    private MouseButtonEvent designEvent(MouseButtonEvent e) {
        return new MouseButtonEvent(designX(e.x()), designY(e.y()), e.buttonInfo());
    }

    private String clip(String s, int max) { return font.plainSubstrByWidth(s, max); }
    private boolean inside(double x, double y, int rx, int ry, int w, int h) { return x >= rx && y >= ry && x < rx + w && y < ry + h; }

    private void heading(GuiGraphicsExtractor g, String text, int x, int y) {
        g.pose().pushMatrix(); g.pose().translate(x, y); g.pose().scale(1.35f, 1.35f);
        g.text(font, text, 0, 0, TEXT); g.pose().popMatrix();
    }

    private void button(GuiGraphicsExtractor g, int x, int y, int w, int h, String text, int mx, int my) {
        button(g, x, y, w, h, text, mx, my, false);
    }
    private void button(GuiGraphicsExtractor g, int x, int y, int w, int h, String text, int mx, int my, boolean primary) {
        boolean hov = inside(mx, my, x, y, w, h);
        int fill = primary ? (hov ? BLUE_HOVER : BLUE) : (hov ? HOVER : CARD);
        int border = primary ? BLUE_HOVER : BORDER_STRONG;
        int color = primary ? ON_ACCENT : TEXT;
        g.fill(x, y, x + w, y + h, fill); g.outline(x, y, w, h, border);
        g.centeredText(font, text, x + w / 2, y + (h - font.lineHeight) / 2, color);
    }
    private void iconButton(GuiGraphicsExtractor g, int x, int y, int w, int h, String text, int mx, int my, boolean active) {
        boolean hov = inside(mx, my, x, y, w, h);
        g.fill(x, y, x + w, y + h, hov ? HOVER : CARD);
        g.outline(x, y, w, h, active ? BLUE : BORDER_STRONG);
        g.centeredText(font, text, x + w / 2, y + (h - font.lineHeight) / 2, active ? BLUE : TEXT);
    }
    private void dangerButton(GuiGraphicsExtractor g, int x, int y, int w, int h, String text, int mx, int my) {
        boolean hov = inside(mx, my, x, y, w, h);
        g.fill(x, y, x + w, y + h, hov ? HOVER : CARD); g.outline(x, y, w, h, BORDER_STRONG);
        g.centeredText(font, text, x + w / 2, y + (h - font.lineHeight) / 2, DANGER);
    }

    private void drawSearchIcon(GuiGraphicsExtractor g, int cx, int cy, int color) {
        g.outline(cx - 4, cy - 4, 7, 7, color);
        g.fill(cx + 2, cy + 2, cx + 4, cy + 3, color);
        g.fill(cx + 3, cy + 3, cx + 5, cy + 4, color);
    }
    private void drawEq(GuiGraphicsExtractor g, int x, int y, boolean animated) {
        long t = System.currentTimeMillis();
        int[] base = {4, 8, 6};
        for (int i = 0; i < 3; i++) {
            int hgt = base[i];
            if (animated) hgt = 3 + Math.abs((int) Math.round(4 * Math.sin(t / 180.0 + i * 1.7)));
            g.fill(x + i * 4, y + 8 - hgt, x + i * 4 + 2, y + 8, BLUE);
        }
    }
    private void drawRepeatIcon(GuiGraphicsExtractor g, int cx, int cy, int color) {
        g.fill(cx - 6, cy - 4, cx + 3, cy - 2, color);
        g.fill(cx + 3, cy - 6, cx + 5, cy - 4, color); g.fill(cx + 3, cy - 4, cx + 6, cy - 2, color); g.fill(cx + 3, cy - 2, cx + 5, cy, color);
        g.fill(cx - 3, cy + 2, cx + 6, cy + 4, color);
        g.fill(cx - 5, cy, cx - 3, cy + 2, color); g.fill(cx - 6, cy + 2, cx - 3, cy + 4, color); g.fill(cx - 5, cy + 4, cx - 3, cy + 6, color);
    }
    private void drawSpeakerIcon(GuiGraphicsExtractor g, int cx, int cy, int color) {
        g.fill(cx - 6, cy - 2, cx - 3, cy + 2, color);
        g.fill(cx - 3, cy - 4, cx - 1, cy + 4, color);
        g.fill(cx + 1, cy - 3, cx + 2, cy + 3, color);
        g.fill(cx + 3, cy - 4, cx + 4, cy + 4, color);
    }
    private void drawStopIcon(GuiGraphicsExtractor g, int cx, int cy, int color) {
        g.fill(cx - 4, cy - 4, cx + 4, cy + 4, color);
    }
    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float partialTick) {
        g.fill(0, 0, width, height, 0x99000000);
        int dmx = (int) designX(mx), dmy = (int) designY(my);
        g.pose().pushMatrix();
        g.pose().translate(offX, offY); g.pose().scale(uiScale, uiScale);
        g.fill(PANEL_X, PANEL_Y, PANEL_X + panelW, PANEL_Y + panelH, PANEL);
        g.outline(PANEL_X, PANEL_Y, panelW, panelH, BORDER);
        layout();
        heading(g, title.getString(), inX, PANEL_Y + 17);
        drawVoicePill(g, dmx, dmy);
        iconButton(g, inRight - 24, PANEL_Y + 11, 24, 24, "⚙", dmx, dmy, false);
        drawToolbar(g, dmx, dmy);
        super.extractRenderState(g, dmx, dmy, partialTick);
        drawContent(g, dmx, dmy);
        drawFooter(g, dmx, dmy);
        if (showPlayerBar()) drawPlayerBar(g, dmx, dmy);
        renderContext(g, dmx, dmy);
        renderDialogs(g, dmx, dmy);
        renderTour(g, dmx, dmy);
        g.pose().popMatrix();
        ToastManager.render(g, font, width, height);
    }

    private void drawVoicePill(GuiGraphicsExtractor g, int mx, int my) {
        String status = VoiceManager.getBackendStatus();
        String label = switch (status) {
            case "connected" -> "SVC";
            case "connecting" -> "Connecting";
            case "disconnected" -> "No voice chat";
            case "muted" -> "Muted";
            default -> "No voice chat";
        };
        int color = switch (status) {
            case "connected" -> GREEN;
            case "connecting", "muted" -> GOLD;
            case "disconnected" -> DANGER;
            default -> MUTED;
        };
        int w = font.width(label) + 18;
        int x = inRight - 24 - 8 - w, y = PANEL_Y + 15;
        g.fill(x, y, x + w, y + 16, 0xFF303030); g.outline(x, y, w, 16, BORDER_STRONG);
        g.fill(x + 5, y + 6, x + 9, y + 10, color);
        g.text(font, label, x + 12, y + 4, TEXT);
        if (inside(mx, my, x, y, w, 16)) {
            String detail = switch (status) {
                case "connected" -> "Voice chat connected. Soundboard audio follows the selected voice mod's rules.";
                case "connecting" -> "Waiting for the voice chat connection.";
                case "disconnected" -> "Join a voice chat server to send soundboard audio.";
                case "muted" -> "The voice chat currently reports the microphone as muted.";
                default -> "Install Simple Voice Chat or Plasmo Voice to enable voice integration.";
            };
            int tw = Math.min(210, font.width(detail) + 12);
            int tx = Math.max(4, Math.min(availW - 4 - tw, x));
            g.fill(tx, y + 20, tx + tw, y + 38, 0xF21E1E1E); g.outline(tx, y + 20, tw, 18, BORDER_STRONG);
            g.text(font, clip(detail, tw - 10), tx + 5, y + 25, TEXT);
        }
    }

    private void drawToolbar(GuiGraphicsExtractor g, int mx, int my) {
        int sy = TOOLBAR_Y;
        int searchW = inRight - inX - 112;
        g.fill(inX, sy, inX + searchW, sy + 24, INPUT);
        g.outline(inX, sy, searchW, 24, search != null && search.isFocused() ? BLUE : BORDER_STRONG);
        drawSearchIcon(g, inX + 12, sy + 12, MUTED);
        if (search != null && !search.getValue().isBlank()) {
            boolean hov = inside(mx, my, inX + searchW - 20, sy + 2, 18, 20);
            g.centeredText(font, "×", inX + searchW - 11, sy + 7, hov ? TEXT : MUTED);
        }
        iconButton(g, inX + searchW + 8, sy, 24, 24, favoritesOnly ? "★" : "☆", mx, my, favoritesOnly);
        button(g, inX + searchW + 40, sy, 72, 24, "+ Add Sound", mx, my, true);
    }

    private void drawContent(GuiGraphicsExtractor g, int mx, int my) {
        int gridBottom = CONTENT_Y + contentH();
        List<SoundEntry> list = sounds();
        SoundEntry hovered = null;
        if (queueOpen) drawQueueDrawer(g, mx, my);
        if (list.isEmpty()) {
            int c240 = (inX + inRight) / 2;
            boolean trulyEmpty = SoundRegistry.getAllSounds().isEmpty();
            int cy = (CONTENT_Y + gridBottom) / 2;
            if (trulyEmpty) {
                g.centeredText(font, "♪", c240, cy - 34, MUTED);
                g.centeredText(font, "No sounds yet", c240, cy - 16, TEXT);
                String desc = "Drop .ogg, .wav or .mp3 files into the sounds folder, or download one.";
                g.centeredText(font, clip(desc, 320), c240, cy - 2, MUTED);
                String rest = desc.substring(Math.min(desc.length(), font.plainSubstrByWidth(desc, 320).length())).trim();
                if (!rest.isBlank()) g.centeredText(font, clip(rest, 320), c240, cy + 9, MUTED);
                button(g, c240 - 76, cy + 24, 72, 24, "Open Folder", mx, my);
                button(g, c240 + 4, cy + 24, 72, 24, "Add Sound", mx, my, true);
            } else if (!query.isBlank()) {
                drawSearchIcon(g, c240, cy - 26, MUTED);
                g.centeredText(font, clip("No results for \"" + query + "\"", 300), c240, cy - 10, TEXT);
                g.centeredText(font, "Check the spelling or try a shorter name.", c240, cy + 3, MUTED);
                button(g, c240 - 39, cy + 20, 78, 24, "Clear search", mx, my);
            } else {
                drawSearchIcon(g, c240, cy - 26, MUTED);
                g.centeredText(font, "No favorite sounds yet", c240, cy - 10, TEXT);
                g.centeredText(font, "Star a sound to pin it here.", c240, cy + 3, MUTED);
                button(g, c240 - 39, cy + 20, 78, 24, "Clear filter", mx, my);
            }
            return;
        }
        g.enableScissor(inX, CONTENT_Y, inX + gridW, CONTENT_Y + contentH());
        for (int i = 0; i < list.size(); i++) {
            int x = inX + (i % columns) * (cardW + 8);
            int y = CONTENT_Y + (i / columns) * 48 - scroll;
            if (y + 40 < CONTENT_Y || y > gridBottom) continue;
            SoundEntry e = list.get(i);
            hovered = drawCard(g, e, x, y, mx, my);
            if (hovered == null) { /* keep first non-null below */ }
        }
        g.disableScissor();
        // recompute hovered for tooltip
        hovered = cardAt(mx, my);
        if (!list.isEmpty() && maxScroll() > 0) {
            int trackX = inX + gridW + 4, trackH = contentH();
            int thumbH = Math.max(14, trackH * trackH / (trackH + maxScroll()));
            int thumbY = CONTENT_Y + (int) ((trackH - thumbH) * Math.min(1, (double) scroll / Math.max(1, maxScroll())));
            g.fill(trackX, CONTENT_Y, trackX + 4, CONTENT_Y + trackH, 0xFF292929);
            g.fill(trackX, thumbY, trackX + 4, thumbY + thumbH, BLUE);
        }
        if (hovered != null && contextEntry == null && tourStep < 0 && !queueDragActive()) {
            int tw = Math.min(81 * 2, 200), th = 36;
            int tx = Math.max(4, Math.min(availW - 4 - tw, mx + 10)), ty = my + 14;
            if (ty + th > availH - 4) ty = my - th - 6;
            String source = hovered.metadata != null && hovered.metadata.platform != null ? hovered.metadata.platform : "Local file";
            String hot = HotkeyRegistry.getHotkey(hovered.id) < 0 ? "No hotkey" : InputConstants.Type.KEYSYM.getOrCreate(HotkeyRegistry.getHotkey(hovered.id)).getDisplayName().getString();
            g.fill(tx, ty, tx + tw, ty + th, 0xF21E1E1E); g.outline(tx, ty, tw, th, BORDER_STRONG);
            g.text(font, clip(hovered.name, tw - 12), tx + 6, ty + 5, TEXT);
            g.text(font, clip(source + " · " + net.rimaki.rimakisb.sound.SourceMetadata.formatDuration(hovered.duration) + " · " + hot, tw - 12), tx + 6, ty + 18, MUTED);
            g.text(font, clip(net.rimaki.rimakisb.sound.SourceMetadata.formatDuration(hovered.duration), tw - 12), tx + 6, ty + 29, MUTED);
        }
    }

    private SoundEntry drawCard(GuiGraphicsExtractor g, SoundEntry e, int x, int y, int mx, int my) {
        boolean failed = e.loadError != null || SoundRegistry.getPcm(e.id) == null;
        boolean playing = SoundPlayer.getInstance().isPlaying(e.id) && !SoundPlayer.getInstance().isPaused(e.id);
        boolean pausedHere = e.id.equals(currentId) && SoundPlayer.getInstance().isPaused(e.id);
        boolean hover = inside(mx, my, x, y, cardW, 40);
        g.fill(x, y, x + cardW, y + 40, hover ? HOVER : CARD);
        g.outline(x, y, cardW, 40, failed ? DANGER : (hover ? BORDER_STRONG : BORDER));
        if ((playing || pausedHere || e.id.equals(currentId)) && !failed) g.fill(x, y, x + 2, y + 40, BLUE);
        int nameColor = failed ? DANGER : TEXT;
        g.text(font, clip(e.name, cardW - 24), x + 8, y + 5, nameColor);
        boolean favorite = ConfigManager.get().getOrCreateSoundSettings(e.id).favorite;
        if (failed) {
            g.text(font, "!", x + cardW - 12, y + 4, DANGER);
        } else if (favorite) {
            g.text(font, "★", x + cardW - 14, y + 4, GOLD);
        }
        int soundHotkey = HotkeyRegistry.getHotkey(e.id);
        if (e.id.equals(currentId) && !failed) {
            drawEq(g, x + 8, y + 23, playing);
        } else if (soundHotkey >= 0 && !failed) {
            String badge = InputConstants.Type.KEYSYM.getOrCreate(soundHotkey).getDisplayName().getString();
            int badgeW = Math.max(16, font.width(badge) + 8);
            g.fill(x + 8, y + 23, x + 8 + badgeW, y + 35, 0xFF242424); g.outline(x + 8, y + 23, badgeW, 12, BORDER);
            g.centeredText(font, badge, x + 8 + badgeW / 2, y + 25, MUTED);
        }
        String dur = net.rimaki.rimakisb.sound.SourceMetadata.formatDuration(e.duration);
        g.text(font, dur, x + cardW - 8 - font.width(dur), y + 24, failed ? DANGER : MUTED);
        return hover ? e : null;
    }

    private SoundEntry cardAt(int mx, int my) {
        int gridBottom = CONTENT_Y + contentH();
        if (!inside(mx, my, inX, CONTENT_Y, gridW, contentH())) return null;
        int relY = my - CONTENT_Y + scroll, row = relY / 48, col = (mx - inX) / (cardW + 8);
        List<SoundEntry> list = sounds();
        int i = row * columns + col;
        if (col < 0 || col >= columns || i < 0 || i >= list.size()) return null;
        int cx = inX + col * (cardW + 8), cy = CONTENT_Y + row * 48 - scroll;
        return inside(mx, my, cx, cy, cardW, 40) ? list.get(i) : null;
    }
    private boolean queueDragActive() { return queueDragIndex >= 0; }
    private void drawFooter(GuiGraphicsExtractor g, int mx, int my) {
        int fy = footerY();
        g.horizontalLine(inX, inRight, fy - 2, BORDER);
        g.text(font, "Vol", inX, fy + 9, MUTED);
        int sx = footerSliderX, sw = footerSliderW;
        float prop = Math.max(0, Math.min(1, ConfigManager.get().masterVolume / 2f));
        g.fill(sx, fy + 12, sx + sw, fy + 15, 0xFF484848);
        g.fill(sx, fy + 12, sx + (int) (sw * prop), fy + 15, BLUE);
        int knobX = sx + (int) (sw * prop);
        g.fill(knobX - 2, fy + 8, knobX + 3, fy + 19, TEXT); g.outline(knobX - 2, fy + 8, 5, 11, BORDER_STRONG);
        int pct = Math.round(ConfigManager.get().masterVolume * 100);
        g.text(font, pct + "%", sx + sw + 8, fy + 9, MUTED);
        int stopX = inRight - 56, reloadX = stopX - 8 - 52;
        button(g, reloadX, fy + 2, 52, 24, "Reload", mx, my);
        button(g, stopX, fy + 2, 56, 24, "Stop All", mx, my);
        {
            int qx = reloadX - 8 - 62;
            button(g, qx, fy + 2, 62, 24, "Queue (" + playQueue.size() + ")", mx, my, queueOpen);
        }
    }

    private void transportButton(GuiGraphicsExtractor g, int x, int y, int w, String kind, int mx, int my, boolean primary, boolean active) {
        boolean hov = inside(mx, my, x, y, w, 24);
        int fill = primary ? (hov ? BLUE_HOVER : BLUE) : (hov ? HOVER : CARD);
        int border = primary ? BLUE_HOVER : (active ? BLUE : BORDER_STRONG);
        int color = primary ? ON_ACCENT : (active ? BLUE : TEXT);
        g.fill(x, y, x + w, y + 24, fill); g.outline(x, y, w, 24, border);
        int cx = x + w / 2, cy = y + 12;
        switch (kind) {
            case "prev" -> g.centeredText(font, "|◀", cx, cy - 4, color);
            case "rewind" -> g.centeredText(font, "◀◀", cx, cy - 4, color);
            case "next" -> g.centeredText(font, "▶|", cx, cy - 4, color);
            case "ff" -> g.centeredText(font, "▶▶", cx, cy - 4, color);
            case "play" -> g.centeredText(font, "▶", cx, cy - 4, color);
            case "pause" -> { g.fill(cx - 3, cy - 5, cx - 1, cy + 5, color); g.fill(cx + 1, cy - 5, cx + 3, cy + 5, color); }
            case "loop" -> drawRepeatIcon(g, cx, cy, color);
            case "stop" -> drawStopIcon(g, cx, cy, color);
            case "volume" -> drawSpeakerIcon(g, cx, cy, color);
            case "close" -> g.centeredText(font, "×", cx, cy - 5, color);
            case "queue" -> g.centeredText(font, "☰", cx, cy - 4, color);
            default -> {}
        }
    }

    private void drawPlayerBar(GuiGraphicsExtractor g, int mx, int my) {
        int bx = inX, by = playerY, barW = inRight - inX;
        g.fill(bx, by, bx + barW, by + PLAYER_H, INPUT);
        g.outline(bx, by, barW, PLAYER_H, BORDER_STRONG);
        int cy = by + 6;
        // Now playing block
        int thumbX = bx + 8;
        g.fill(thumbX, cy, thumbX + 24, cy + 24, CARD); g.outline(thumbX, cy, 24, 24, BORDER_STRONG);
        boolean hasCurrent = currentId != null && SoundRegistry.getSound(currentId) != null;
        boolean paused = hasCurrent && SoundPlayer.getInstance().isPaused(currentId);
        boolean playing = hasCurrent && SoundPlayer.getInstance().isPlaying(currentId) && !paused;
        if (hasCurrent) {
            long t = System.currentTimeMillis();
            int[] hs = playing ? new int[]{3 + Math.abs((int) Math.round(3 * Math.sin(t / 200.0))), 8, 5 + Math.abs((int) Math.round(2 * Math.cos(t / 230.0)))} : new int[]{4, 8, 6};
            for (int i = 0; i < 3; i++) g.fill(thumbX + 7 + i * 4, cy + 12 - hs[i] / 2, thumbX + 9 + i * 4, cy + 12 + hs[i] / 2, BLUE);
            SoundEntry cur = SoundRegistry.getSound(currentId);
            int tx = thumbX + 30;
            g.text(font, clip(cur.name, 76), tx, cy + 2, TEXT);
            String src = cur.metadata != null && cur.metadata.platform != null ? cur.metadata.platform : "Local file";
            if (VoiceManager.hasVoiceChat()) src += "  -  Voice chat";
            g.text(font, clip(src, 76), tx, cy + 13, MUTED);
        } else {
            g.centeredText(font, "♪", thumbX + 12, cy + 8, MUTED);
            int tx = thumbX + 30;
            g.text(font, "Nothing playing", tx, cy + 2, TEXT);
            g.text(font, "Click a sound to play", tx, cy + 13, MUTED);
        }
        // Transport
        int tx0 = bx + 120;
        transportButton(g, tx0, cy, 24, "prev", mx, my, false, false);
        transportButton(g, tx0 + 28, cy, 24, "rewind", mx, my, false, false);
        transportButton(g, tx0 + 56, cy, 32, playing ? "pause" : "play", mx, my, true, false);
        transportButton(g, tx0 + 92, cy, 24, "ff", mx, my, false, false);
        transportButton(g, tx0 + 120, cy, 24, "next", mx, my, false, false);
        transportButton(g, tx0 + 148, cy, 24, "loop", mx, my, false, loopEnabled);
        // Volume + stop
        int vx = bx + barW - 120;
        transportButton(g, vx, cy, 24, "volume", mx, my, false, false);
        volSliderX = vx + 28; volSliderW = 28;
        float prop = Math.max(0, Math.min(1, ConfigManager.get().masterVolume / 2f));
        g.fill(volSliderX, cy + 10, volSliderX + volSliderW, cy + 14, CARD); g.outline(volSliderX, cy + 10, volSliderW, 4, BORDER);
        g.fill(volSliderX, cy + 10, volSliderX + (int) (volSliderW * prop), cy + 14, BLUE);
        int kx = volSliderX + (int) (volSliderW * prop);
        g.fill(kx - 2, cy + 7, kx + 3, cy + 17, TEXT); g.outline(kx - 2, cy + 7, 5, 10, BORDER_STRONG);
        transportButton(g, vx + 60, cy, 24, "stop", mx, my, false, false);
        transportButton(g, vx + 88, cy, 24, "queue", mx, my, false, queueOpen);
        // Seek bar
        int sy = by + 34;
        double dur = hasCurrent ? SoundRegistry.getSound(currentId).duration : 0;
        double pos = hasCurrent ? Math.min(dur, seekBase + SoundPlayer.getInstance().getPositionSeconds(currentId)) : 0;
        String elapsed = net.rimaki.rimakisb.sound.SourceMetadata.formatDuration(pos);
        String total = net.rimaki.rimakisb.sound.SourceMetadata.formatDuration(dur);
        g.text(font, elapsed, bx + 8, sy + 2, MUTED);
        seekTrackX = bx + 8 + font.width(elapsed) + 6;
        seekTrackW = (bx + barW - 8 - font.width(total) - 6) - seekTrackX;
        float frac = dur > 0 ? (float) (pos / dur) : 0f;
        g.fill(seekTrackX, sy + 4, seekTrackX + seekTrackW, sy + 8, CARD); g.outline(seekTrackX, sy + 4, seekTrackW, 4, BORDER);
        g.fill(seekTrackX, sy + 4, seekTrackX + (int) (seekTrackW * frac), sy + 8, BLUE);
        int thumbX2 = seekTrackX + (int) (seekTrackW * frac);
        g.fill(thumbX2 - 2, sy + 1, thumbX2 + 3, sy + 11, TEXT); g.outline(thumbX2 - 2, sy + 1, 5, 10, BORDER_STRONG);
        g.text(font, total, bx + barW - 8 - font.width(total), sy + 2, MUTED);
    }

    private int queueVisible() {
        return Math.max(1, (contentH() - 23 - 26) / 30 + 1);
    }
    private int queueStart() {
        int count = queueVisible();
        if (playQueue.size() <= count) return 0;
        int idx = currentId == null ? -1 : playQueue.indexOf(currentId);
        if (idx < 0) return 0;
        return Math.min(idx, playQueue.size() - count);
    }

    private void drawQueueDrawer(GuiGraphicsExtractor g, int mx, int my) {
        int dx = inRight - 172, dy = CONTENT_Y, dw = 172;
        g.fill(dx, dy, dx + dw, dy + contentH(), INPUT);
        g.outline(dx, dy, dw, contentH(), BORDER);
        g.text(font, "Queue (" + playQueue.size() + ")", dx + 7, dy + 7, TEXT);
        if (!playQueue.isEmpty()) {
            boolean hov = inside(mx, my, dx + dw - 29, dy + 5, 22, 12);
            g.text(font, "Clear", dx + dw - 29, dy + 7, hov ? DANGER : MUTED);
        }
        if (playQueue.isEmpty()) {
            int mid = dy + contentH() / 2;
            g.centeredText(font, "Queue is empty", dx + dw / 2, mid - 12, TEXT);
            g.centeredText(font, "Right-click a sound and", dx + dw / 2, mid + 3, MUTED);
            g.centeredText(font, "choose Add to queue.", dx + dw / 2, mid + 14, MUTED);
        } else {
            int start = queueStart();
            for (int i = start; i < Math.min(playQueue.size(), start + queueVisible()); i++) {
                if (i == queueDragIndex) continue;
                drawQueueItem(g, i, dx + 7, dy + 23 + (i - start) * 30, dw - 14, mx, my);
            }
            if (queueDragIndex >= 0) {
                int gy = (int) queueDragMouseY - 13;
                g.fill(dx + 7, gy, dx + dw - 7, gy + 26, HOVER);
                g.outline(dx + 7, gy, dw - 14, 26, BLUE);
                String nm = queueName(queueDragIndex);
                g.text(font, clip(nm, dw - 40), dx + 14, gy + 5, TEXT);
            }
        }
    }

    private String queueName(int i) {
        if (i < 0 || i >= playQueue.size()) return "";
        SoundEntry e = SoundRegistry.getSound(playQueue.get(i));
        return e == null ? playQueue.get(i) : e.name;
    }

    private void drawQueueItem(GuiGraphicsExtractor g, int i, int x, int y, int w, int mx, int my) {
        String id = playQueue.get(i);
        SoundEntry e = SoundRegistry.getSound(id);
        boolean isCurrent = id.equals(currentId);
        boolean hov = inside(mx, my, x, y, w, 26);
        g.fill(x, y, x + w, y + 26, hov ? HOVER : CARD);
        g.outline(x, y, w, 26, isCurrent ? BLUE : BORDER);
        g.outline(x + 4, y + 7, 12, 12, BORDER_STRONG);
        g.centeredText(font, String.valueOf(i + 1), x + 10, y + 8, MUTED);
        String name = e == null ? id : e.name;
        g.text(font, clip(name, w - 52), x + 20, y + 4, TEXT);
        String dur = e == null ? "" : net.rimaki.rimakisb.sound.SourceMetadata.formatDuration(e.duration);
        if (!dur.isEmpty()) g.text(font, dur, x + w - 6 - font.width(dur), y + 4, MUTED);
        if (isCurrent && e != null && e.duration > 0) {
            double pos = Math.min(e.duration, seekBase + SoundPlayer.getInstance().getPositionSeconds(id));
            float frac = (float) (pos / e.duration);
            g.fill(x + 20, y + 20, x + w - 8, y + 22, BORDER);
            g.fill(x + 20, y + 20, x + 20 + (int) ((w - 28) * frac), y + 22, BLUE);
        }
    }
    private static final int MENU_PAD = 5, MENU_ITEM_H = 20;
    private List<String> menuLabels() {
        List<String> labels = new ArrayList<>();
        labels.add("Play");
        labels.add("Edit sound");
        labels.add(playQueue.contains(contextEntry.id) ? "Remove from queue" : "Add to queue");
        labels.add("Sound filters  ›");
        labels.add(HotkeyRegistry.getHotkey(contextEntry.id) < 0 ? "Set hotkey"
            : "Hotkey · " + InputConstants.Type.KEYSYM.getOrCreate(HotkeyRegistry.getHotkey(contextEntry.id)).getDisplayName().getString());
        labels.add("Volume override");
        labels.add(ConfigManager.get().getOrCreateSoundSettings(contextEntry.id).favorite ? "★  Unfavorite" : "☆  Favorite");
        labels.add("Show info");
        labels.add("Delete");
        return labels;
    }
    private int menuWidth() {
        int w = 124;
        for (String s : menuLabels()) w = Math.max(w, font.width(s) + 18);
        return w;
    }
    private int menuHeight() { return MENU_PAD * 2 + 8 * MENU_ITEM_H + 6 + MENU_ITEM_H; }

    private void renderContext(GuiGraphicsExtractor g, int mx, int my) {
        if (contextEntry == null || confirmRemove) return;
        int w = menuWidth(), h = menuHeight();
        menuX = Math.max(2, Math.min(availW - 2 - w, menuX)); menuY = Math.max(2, Math.min(availH - 2 - h, menuY));
        g.fill(menuX, menuY, menuX + w, menuY + h, 0xFF1C1C1C); g.outline(menuX, menuY, w, h, 0xFF444444);
        List<String> labels = menuLabels();
        for (int i = 0; i < 8; i++) {
            int y = menuY + MENU_PAD + i * MENU_ITEM_H;
            int color = i == 6 && ConfigManager.get().getOrCreateSoundSettings(contextEntry.id).favorite ? BLUE : TEXT;
            menuItem(g, labels.get(i), menuX + 1, y, w - 2, mx, my, color);
        }
        int divY = menuY + MENU_PAD + 8 * MENU_ITEM_H + 3;
        g.horizontalLine(menuX + 6, menuX + w - 6, divY, BORDER);
        menuItem(g, labels.get(8), menuX + 1, divY + 3, w - 2, mx, my, DANGER);
        if (filtersOpen) {
            int sx = Math.min(availW - 2 - 104, menuX + w), sy = menuY + MENU_PAD + 3 * MENU_ITEM_H;
            sy = Math.max(2, Math.min(availH - 2 - 146, sy));
            g.fill(sx, sy, sx + 104, sy + 146, 0xFF1C1C1C); g.outline(sx, sy, 104, 146, 0xFF444444);
            String[] names = {"Bass Boost", "Treble", "Reverb", "Echo", "Pitch", "Distortion"};
            SoundSettings set = ConfigManager.get().getOrCreateSoundSettings(contextEntry.id);
            boolean[] enabled = {set.bassBoost, set.treble, set.reverb, set.echo, set.pitch, set.distortion};
            for (int i = 0; i < names.length; i++) menuItem(g, names[i], sx + 1, sy + 5 + i * MENU_ITEM_H, 102, mx, my, enabled[i] ? BLUE : TEXT, enabled[i] ? "ON" : "OFF");
            g.horizontalLine(sx + 6, sx + 98, sy + 125, BORDER);
            menuItem(g, "Reset filters", sx + 1, sy + 126, 102, mx, my, MUTED);
        }
    }
    private void menuItem(GuiGraphicsExtractor g, String text, int x, int y, int w, int mx, int my, int color) {
        menuItem(g, text, x, y, w, mx, my, color, null);
    }
    private void menuItem(GuiGraphicsExtractor g, String text, int x, int y, int w, int mx, int my, int color, String state) {
        if (inside(mx, my, x, y, w, MENU_ITEM_H)) g.fill(x, y, x + w, y + MENU_ITEM_H, 0xFF303030);
        g.text(font, text, x + 7, y + 6, color);
        if (state != null) g.text(font, state, x + w - 26, y + 6, color);
    }
    private void finishTour() { tourStep = -1; ConfigManager.get().tourCompleted = true; ConfigManager.saveImmediate(); }

    private void renderTour(GuiGraphicsExtractor g, int mx, int my) {
        if (tourStep < 0) return;
        int hx = inX, hy = tourStep == 0 ? TOOLBAR_Y : tourStep == 1 ? CONTENT_Y : footerY();
        int hw = inRight - inX, hh = tourStep == 0 ? 24 : tourStep == 1 ? contentH() : (showPlayerBar() ? playerY + PLAYER_H - footerY() : 28);
        g.fill(0, 0, availW, availH, 0x99000000);
        g.fill(hx - 2, hy - 2, hx + hw + 2, hy + hh + 2, 0x224A9EFF); g.outline(hx - 2, hy - 2, hw + 4, hh + 4, BLUE);
        int w = 270, x = availW - w - 12, y = availH - 104;
        g.fill(x, y, x + w, y + 88, PANEL); g.outline(x, y, w, 88, BORDER_STRONG);
        String[] titles = {"1 / 3  Find sounds", "2 / 3  Play a sound", "3 / 3  Sound controls"};
        String[] descriptions = {"Search by name or source, and filter your favorites.", "Click a card to play it. Scroll to browse your library.", "Right-click a card for filters, hotkeys and volume."};
        g.text(font, titles[tourStep], x + 10, y + 10, TEXT);
        g.text(font, clip(descriptions[tourStep], w - 20), x + 10, y + 29, MUTED);
        button(g, x + 10, y + 58, 54, 20, "Skip", mx, my);
        button(g, x + w - 76, y + 58, 66, 20, tourStep == 2 ? "Done" : "Next", mx, my, true);
    }

    private void renderDialogs(GuiGraphicsExtractor g, int mx, int my) {
        if (contextEntry == null) return;
        if (confirmRemove) {
            g.fill(0, 0, availW, availH, 0xA6000000);
            int w = 260, h = 106;
            int x = (availW - w) / 2, y = (availH - h) / 2;
            g.fill(x, y, x + w, y + h, PANEL); g.outline(x, y, w, h, DANGER);
            heading(g, clip("Delete \"" + contextEntry.name + "\"?", 170), x + 12, y + 10);
            g.text(font, "The file will be removed from your sounds folder.", x + 12, y + 34, MUTED);
            g.fill(x + 12, y + 52, x + 24, y + 64, INPUT); g.outline(x + 12, y + 52, 12, 12, BORDER_STRONG);
            if (removeHotkeyWithSound) g.fill(x + 15, y + 55, x + 21, y + 61, BLUE);
            g.text(font, "Also remove its hotkey", x + 30, y + 53, MUTED);
            dangerButton(g, x + w - 76, y + 74, 64, 24, "Delete", mx, my);
            button(g, x + w - 148, y + 74, 64, 24, "Cancel", mx, my);
            return;
        }
        if (!hotkeyDialog && !volumeDialog && !infoDialog) return;
        g.fill(0, 0, availW, availH, 0xA6000000);
        if (hotkeyDialog) {
            int w = 240;
            int x = (availW - w) / 2, y = (availH - 148) / 2, h = 148;
            g.fill(x, y, x + w, y + h, PANEL); g.outline(x, y, w, h, BORDER);
            heading(g, "Set hotkey", x + 12, y + 12);
            g.text(font, clip("Press a key to trigger \"" + contextEntry.name + "\".", 216), x + 12, y + 36, MUTED);
            String conflict = HotkeyRegistry.getSoundUsingHotkey(contextEntry.id, capturedHotkey);
            boolean has = capturedHotkey >= 0 && conflict == null;
            g.fill(x + 12, y + 52, x + 228, y + 86, CARD); g.outline(x + 12, y + 52, 216, 34, has ? GREEN : BORDER_STRONG);
            String key = capturedHotkey >= 0 ? InputConstants.Type.KEYSYM.getOrCreate(capturedHotkey).getDisplayName().getString() : "Press a key...";
            g.centeredText(font, key, x + 120, y + 64, TEXT);
            if (capturedHotkey >= 0) {
                if (conflict != null) g.text(font, clip("Already used by \"" + conflict + "\".", 216), x + 12, y + 92, DANGER);
                else g.text(font, key + " is free", x + 12, y + 92, GREEN);
            }
            button(g, x + 12, y + 114, 54, 24, "Clear", mx, my);
            button(g, x + 90, y + 114, 60, 24, "Cancel", mx, my);
            button(g, x + 170, y + 114, 58, 24, conflict == null ? "Save" : "Replace", mx, my, true);
            return;
        }
        int w = 260, h = 124;
        int x = (availW - w) / 2, y = (availH - h) / 2;
        g.fill(x, y, x + w, y + h, PANEL); g.outline(x, y, w, h, BORDER);
        if (infoDialog) {
            heading(g, "Sound info", x + 12, y + 12);
            g.text(font, clip(contextEntry.name, 236), x + 12, y + 34, TEXT);
            g.text(font, "Duration: " + net.rimaki.rimakisb.sound.SourceMetadata.formatDuration(contextEntry.duration), x + 12, y + 52, MUTED);
            String source = contextEntry.metadata == null || contextEntry.metadata.platform == null ? "Local file" : contextEntry.metadata.platform;
            g.text(font, clip("Source: " + source, 236), x + 12, y + 68, MUTED);
            g.text(font, clip("File: " + contextEntry.file.getFileName().toString(), 236), x + 12, y + 84, MUTED);
            button(g, x + w - 76, y + 96, 64, 20, "Done", mx, my, true);
        } else {
            SoundSettings settings = ConfigManager.get().getOrCreateSoundSettings(contextEntry.id);
            heading(g, "Volume override", x + 12, y + 10);
            g.text(font, clip(contextEntry.name, 236), x + 12, y + 27, MUTED);
            drawOverrideSlider(g, x + 12, y + 48, "Local", settings.localVolume, mx, my);
            drawOverrideSlider(g, x + 12, y + 72, "Voice chat", settings.voiceVolume, mx, my);
            button(g, x + 12, y + 96, 58, 20, "Reset", mx, my);
            button(g, x + w - 76, y + 96, 64, 20, "Done", mx, my, true);
        }
    }

    private void drawOverrideSlider(GuiGraphicsExtractor g, int x, int y, String label, float value, int mx, int my) {
        g.text(font, label, x, y + 4, TEXT);
        int sx = x + 76, sw = 126;
        g.fill(sx, y + 8, sx + sw, y + 11, 0xFF484848);
        g.fill(sx, y + 8, sx + Math.round(sw * Math.max(0, Math.min(2, value)) / 2f), y + 11, BLUE);
        g.fill(sx + Math.round(sw * Math.max(0, Math.min(2, value)) / 2f) - 2, y + 4, sx + Math.round(sw * Math.max(0, Math.min(2, value)) / 2f) + 2, y + 15, TEXT);
        g.text(font, Math.round(value * 100) + "%", sx + sw + 7, y + 4, MUTED);
    }
    private void playEntry(String id) {
        if (id == null) return;
        SoundPlayer player = SoundPlayer.getInstance();
        if (id.equals(currentId) && player.isPaused(id)) { player.setPaused(id, false); currentWasPlaying = true; return; }
        if (currentId != null && !currentId.equals(id)) player.stop(currentId);
        currentId = id; seekBase = 0;
        SoundRegistry.playSound(id);
        currentWasPlaying = player.isPlaying(id);
    }

    private void togglePlayPause() {
        if (currentId == null) return;
        SoundPlayer player = SoundPlayer.getInstance();
        if (player.isPaused(currentId)) { player.setPaused(currentId, false); currentWasPlaying = true; }
        else if (player.isPlaying(currentId)) player.setPaused(currentId, true);
        else { seekBase = 0; SoundRegistry.playSound(currentId); currentWasPlaying = player.isPlaying(currentId); }
    }

    private void stopCurrent() {
        if (currentId != null) SoundPlayer.getInstance().stop(currentId);
        currentId = null; seekBase = 0; currentWasPlaying = false;
    }

    private void nextTrack() {
        if (!playQueue.isEmpty()) {
            int idx = currentId == null ? -1 : playQueue.indexOf(currentId);
            if (idx + 1 < playQueue.size()) { playEntry(playQueue.get(idx + 1)); return; }
            if (idx >= 0 && loopEnabled) { playEntry(playQueue.get(0)); return; }
            if (idx < 0) { playEntry(playQueue.get(0)); return; }
            return;
        }
        List<SoundEntry> list = sounds();
        if (list.isEmpty()) return;
        int idx = -1;
        for (int i = 0; i < list.size(); i++) if (list.get(i).id.equals(currentId)) idx = i;
        if (idx + 1 < list.size()) playEntry(list.get(idx + 1).id);
        else if (idx >= 0 && loopEnabled) playEntry(list.get(0).id);
    }

    private void prevTrack() {
        List<String> source = !playQueue.isEmpty() ? playQueue : null;
        if (source != null) {
            int idx = currentId == null ? -1 : source.indexOf(currentId);
            if (idx > 0) playEntry(source.get(idx - 1));
            else if (idx == 0) { seekBase = 0; SoundPlayer.getInstance().stop(currentId); SoundRegistry.playSound(currentId); currentWasPlaying = SoundPlayer.getInstance().isPlaying(currentId); }
            return;
        }
        List<SoundEntry> list = sounds();
        int idx = -1;
        for (int i = 0; i < list.size(); i++) if (list.get(i).id.equals(currentId)) idx = i;
        if (idx > 0) playEntry(list.get(idx - 1).id);
        else if (idx == 0 && currentId != null) { seekBase = 0; SoundPlayer.getInstance().stop(currentId); SoundRegistry.playSound(currentId); currentWasPlaying = SoundPlayer.getInstance().isPlaying(currentId); }
    }

    private void onTrackEnded() {
        if (loopEnabled && currentId != null) {
            seekBase = 0; SoundRegistry.playSound(currentId);
            currentWasPlaying = SoundPlayer.getInstance().isPlaying(currentId);
            return;
        }
        int idx = currentId == null ? -1 : playQueue.indexOf(currentId);
        if (idx >= 0 && idx + 1 < playQueue.size()) playEntry(playQueue.get(idx + 1));
    }

    private void seekToFraction(double frac) {
        if (currentId == null) return;
        SoundEntry e = SoundRegistry.getSound(currentId);
        if (e == null || e.duration <= 0) return;
        SoundPlayer player = SoundPlayer.getInstance();
        boolean wasPaused = player.isPaused(currentId);
        player.stop(currentId);
        double target = Math.max(0, Math.min(1, frac)) * e.duration;
        seekBase = (float) target;
        SoundRegistry.playSoundFrom(currentId, target);
        currentWasPlaying = player.isPlaying(currentId);
        if (wasPaused) player.setPaused(currentId, true);
    }

    private void seekBy(double deltaSeconds) {
        if (currentId == null) return;
        SoundEntry e = SoundRegistry.getSound(currentId);
        if (e == null || e.duration <= 0) return;
        double pos = seekBase + SoundPlayer.getInstance().getPositionSeconds(currentId);
        double target = Math.max(0, Math.min(e.duration, pos + deltaSeconds));
        seekToFraction(e.duration > 0 ? target / e.duration : 0);
    }

    private void setMasterFromSlider(double designMx, int sx, int sw) {
        float v = (float) Math.max(0, Math.min(2, (designMx - sx) / (double) Math.max(1, sw) * 2));
        ConfigManager.get().masterVolume = v;
    }

    private void reloadSounds() {
        ToastManager.showInfo("Reloading sounds");
        SoundRegistry.reloadAsync().whenComplete((ignored, error) -> Minecraft.getInstance().execute(() -> {
            if (error != null) {
                Throwable cause = error.getCause() == null ? error : error.getCause();
                net.rimaki.rimakisb.RimakiSB.LOGGER.warn("Could not reload sounds", cause);
                ToastManager.showError("Could not read the sound folder");
            } else {
                int total = SoundRegistry.getAllSounds().size();
                long failed = SoundRegistry.getFailedSoundCount();
                ToastManager.showSuccess(failed == 0 ? "Reloaded " + total + " sounds" : "Loaded " + (total - failed) + " · " + failed + " failed");
            }
        }));
    }

    private void openSoundFolder() {
        java.nio.file.Path folder = ConfigManager.getSoundFolder();
        java.util.concurrent.CompletableFuture.runAsync(() -> {
            try {
                Files.createDirectories(folder);
                if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
                    Desktop.getDesktop().open(folder.toFile());
                } else {
                    String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
                    String command = os.contains("mac") ? "open" : os.contains("win") ? "explorer" : "xdg-open";
                    new ProcessBuilder(command, folder.toString()).start();
                }
                Minecraft.getInstance().execute(() -> ToastManager.showInfo("Opened sounds folder"));
            } catch (Exception error) {
                net.rimaki.rimakisb.RimakiSB.LOGGER.warn("Could not open sound folder {}", folder, error);
                Minecraft.getInstance().execute(() -> ToastManager.showError("Could not open sounds folder"));
            }
        });
    }

    private void removeSound(SoundEntry e) {
        try {
            Files.deleteIfExists(e.file);
            Files.deleteIfExists(e.file.resolveSibling(e.file.getFileName() + ".json"));
            playQueue.removeIf(id -> id.equals(e.id));
            if (e.id.equals(currentId)) stopCurrent();
            SoundRegistry.reloadAsync();
        } catch (Exception ex) {
            net.rimaki.rimakisb.RimakiSB.LOGGER.warn("Could not remove sound {}", e.file, ex);
        }
    }

    private void scrollFromScrollbar(double designMy) {
        int trackH = contentH(), thumbH = Math.max(14, trackH * trackH / (trackH + maxScroll()));
        double position = Math.max(0, Math.min(trackH - thumbH, designMy - CONTENT_Y - thumbH / 2.0));
        scroll = (int) Math.round(position * maxScroll() / Math.max(1, trackH - thumbH));
    }

    private void setOverrideAt(double designMx, boolean voice) {
        SoundSettings s = ConfigManager.get().getOrCreateSoundSettings(contextEntry.id);
        float value = (float) Math.max(0, Math.min(2, (designMx - ((availW - 260) / 2 + 88)) / 126.0 * 2));
        if (voice) s.voiceVolume = value;
        else { s.localVolume = value; SoundPlayer.getInstance().setSoundVolume(contextEntry.id, value); }
    }
    @Override public boolean mouseClicked(MouseButtonEvent e, boolean doubleClick) {
        double mx = designX(e.x()), my = designY(e.y()); int b = e.button();
        if (tourStep >= 0) {
            if (b != 0) return true;
            int tw = 270, tx = availW - tw - 12, ty = availH - 104;
            if (inside(mx, my, tx + 10, ty + 58, 54, 20)) finishTour();
            else if (inside(mx, my, tx + tw - 76, ty + 58, 66, 20)) { if (tourStep == 2) finishTour(); else tourStep++; }
            return true;
        }
        if (confirmRemove && contextEntry != null) {
            if (b != 0) return true;
            int w = 260;
            int x = (availW - w) / 2, y = (availH - 106) / 2;
            if (inside(mx, my, x + 12, y + 52, 170, 12)) { removeHotkeyWithSound = !removeHotkeyWithSound; return true; }
            if (inside(mx, my, x + w - 148, y + 74, 64, 24)) { confirmRemove = false; contextEntry = null; return true; }
            if (inside(mx, my, x + w - 76, y + 74, 64, 24)) {
                if (removeHotkeyWithSound) HotkeyRegistry.clearHotkey(contextEntry.id);
                removeSound(contextEntry); contextEntry = null; confirmRemove = false; return true;
            }
            if (!inside(mx, my, x, y, w, 106)) { confirmRemove = false; contextEntry = null; }
            return true;
        }
        if (hotkeyDialog && contextEntry != null) {
            if (b != 0) return true;
            int x = (availW - 240) / 2, y = (availH - 148) / 2;
            if (inside(mx, my, x + 12, y + 114, 54, 24)) { HotkeyRegistry.clearHotkey(contextEntry.id); capturedHotkey = -1; return true; }
            if (inside(mx, my, x + 90, y + 114, 60, 24)) { hotkeyDialog = false; capturedHotkey = -1; return true; }
            if (inside(mx, my, x + 170, y + 114, 58, 24)) {
                if (capturedHotkey >= 0) { HotkeyRegistry.setHotkey(contextEntry.id, capturedHotkey); ToastManager.showSuccess("Hotkey saved"); }
                hotkeyDialog = false; capturedHotkey = -1; return true;
            }
            return true;
        }
        if (volumeDialog && contextEntry != null) {
            if (b != 0) return true;
            int x = (availW - 260) / 2, y = (availH - 124) / 2;
            if (inside(mx, my, x + 12, y + 96, 58, 20)) { SoundSettings s = ConfigManager.get().getOrCreateSoundSettings(contextEntry.id); s.localVolume = 1f; s.voiceVolume = 1f; SoundPlayer.getInstance().setSoundVolume(contextEntry.id, 1f); ConfigManager.saveImmediate(); return true; }
            if (inside(mx, my, x + 184, y + 96, 64, 20)) { volumeDialog = false; return true; }
            if (inside(mx, my, x + 86, y + 50, 134, 18)) { localOverrideDragging = true; setOverrideAt(mx, false); return true; }
            if (inside(mx, my, x + 86, y + 74, 134, 18)) { voiceOverrideDragging = true; setOverrideAt(mx, true); return true; }
            return true;
        }
        if (infoDialog) {
            int ix = (availW - 260) / 2, iy = (availH - 124) / 2;
            if (b == 0 && inside(mx, my, ix + 184, iy + 96, 64, 20)) { infoDialog = false; contextEntry = null; }
            else if (b == 0 && !inside(mx, my, ix, iy, 260, 124)) { infoDialog = false; contextEntry = null; }
            return true;
        }
        if (contextEntry != null) {
            int w = menuWidth(), h = menuHeight();
            int fx = Math.min(availW - 2 - 104, menuX + w);
            int fy = Math.max(2, Math.min(availH - 2 - 146, menuY + MENU_PAD + 3 * MENU_ITEM_H));
            if (filtersOpen && inside(mx, my, fx, fy, 104, 146)) { toggleFilterAt(my, fy); return true; }
            if (b == 0 && inside(mx, my, menuX, menuY, w, h)) {
                int rel = (int) my - menuY - MENU_PAD;
                int divY = MENU_PAD + 8 * MENU_ITEM_H + 3;
                if (rel >= divY + 3 && rel < divY + 3 + MENU_ITEM_H) { confirmRemove = true; removeHotkeyWithSound = false; return true; }
                int idx = rel >= 0 ? rel / MENU_ITEM_H : -1;
                if (idx >= 0 && idx < 8) { onMenuItem(idx); return true; }
                return true;
            }
            if (!inside(mx, my, menuX, menuY, w, h) && !(filtersOpen && inside(mx, my, fx, fy, 104, 146))) { contextEntry = null; filtersOpen = false; }
            else return true;
        }
        layout();
        if (b == 0 && maxScroll() > 0 && inside(mx, my, inX + gridW + 2, CONTENT_Y, 10, contentH())) { scrollbarDragging = true; scrollFromScrollbar(my); return true; }
        if (b == 1) {
            SoundEntry picked = cardAt((int) mx, (int) my);
            if (picked != null) { contextEntry = picked; menuX = (int) mx; menuY = (int) my; filtersOpen = false; return true; }
        }
        if (b != 0) return super.mouseClicked(designEvent(e), doubleClick);
        // Header / toolbar
        if (inside(mx, my, inRight - 24, PANEL_Y + 11, 24, 24)) { Minecraft.getInstance().setScreenAndShow(new ConfigScreen(this)); return true; }
        int searchW = inRight - inX - 112;
        if (search != null && !search.getValue().isBlank() && inside(mx, my, inX + searchW - 20, TOOLBAR_Y + 2, 18, 20)) { search.setValue(""); query = ""; scroll = 0; search.setFocused(true); return true; }
        if (inside(mx, my, inX + searchW + 8, TOOLBAR_Y, 24, 24)) { favoritesOnly = !favoritesOnly; scroll = 0; return true; }
        if (inside(mx, my, inX + searchW + 40, TOOLBAR_Y, 72, 24)) { Minecraft.getInstance().setScreenAndShow(new AddSoundScreen(this)); return true; }
        // Queue drawer
        if (queueOpen) {
            int dx = inRight - 172, dy = CONTENT_Y;
            if (!playQueue.isEmpty() && inside(mx, my, dx + 172 - 29, dy + 5, 22, 12)) { playQueue.clear(); return true; }
            int start = queueStart();
            for (int i = start; i < Math.min(playQueue.size(), start + queueVisible()); i++) {
                int iy = dy + 23 + (i - start) * 30;
                if (inside(mx, my, dx + 7, iy, 158, 26)) { queueDragIndex = i; queueDragFrom = i; queueDragMouseY = my; return true; }
            }
        }
        {
            int fy = footerY(), stopX = inRight - 56, reloadX = stopX - 8 - 52;
            if (inside(mx, my, reloadX, fy + 2, 52, 24)) { reloadSounds(); return true; }
            if (inside(mx, my, stopX, fy + 2, 56, 24)) {
                SoundRegistry.stopAll(); stopCurrent(); currentWasPlaying = false;
                ToastManager.showInfo("Stopped all sounds"); return true;
            }
            if (inside(mx, my, reloadX - 8 - 62, fy + 2, 62, 24)) { queueOpen = !queueOpen; layout(); return true; }
            if (inside(mx, my, footerSliderX, fy + 6, footerSliderW, 16)) { volumeDragging = true; setMasterFromSlider(mx, footerSliderX, footerSliderW); return true; }
        }
        if (showPlayerBar()) {
            int bx = inX, by = playerY, cy = by + 6, tx0 = bx + 120, barW = inRight - inX;
            if (inside(mx, my, tx0, cy, 24, 24)) { prevTrack(); return true; }
            if (inside(mx, my, tx0 + 28, cy, 24, 24)) { seekBy(-10); return true; }
            if (inside(mx, my, tx0 + 56, cy, 32, 24)) { togglePlayPause(); return true; }
            if (inside(mx, my, tx0 + 92, cy, 24, 24)) { seekBy(10); return true; }
            if (inside(mx, my, tx0 + 120, cy, 24, 24)) { nextTrack(); return true; }
            if (inside(mx, my, tx0 + 148, cy, 24, 24)) { loopEnabled = !loopEnabled; return true; }
            if (inside(mx, my, volSliderX, cy + 6, volSliderW, 14)) { playerVolDragging = true; setMasterFromSlider(mx, volSliderX, volSliderW); return true; }
            if (inside(mx, my, bx + barW - 60, cy, 24, 24)) { stopCurrent(); return true; }
            if (inside(mx, my, bx + barW - 32, cy, 24, 24)) { queueOpen = !queueOpen; layout(); return true; }
            if (inside(mx, my, seekTrackX, by + 34, Math.max(1, seekTrackW), 12)) {
                seekDragging = true;
                seekToFraction((mx - seekTrackX) / (double) Math.max(1, seekTrackW));
                return true;
            }
        }
        // Empty / no-results actions
        if (sounds().isEmpty()) {
            int c240 = (inX + inRight) / 2;
            int cy = (CONTENT_Y + CONTENT_Y + contentH()) / 2;
            if (SoundRegistry.getAllSounds().isEmpty()) {
                if (inside(mx, my, c240 - 76, cy + 24, 72, 24)) { openSoundFolder(); return true; }
                if (inside(mx, my, c240 + 4, cy + 24, 72, 24)) { Minecraft.getInstance().setScreenAndShow(new AddSoundScreen(this)); return true; }
            } else if (!query.isBlank()) {
                if (inside(mx, my, c240 - 39, cy + 20, 78, 24)) { if (search != null) search.setValue(""); query = ""; scroll = 0; return true; }
            } else if (favoritesOnly) {
                if (inside(mx, my, c240 - 39, cy + 20, 78, 24)) { favoritesOnly = false; scroll = 0; return true; }
            }
            return super.mouseClicked(designEvent(e), doubleClick);
        }
        // Cards
        SoundEntry picked = cardAt((int) mx, (int) my);
        if (picked != null) {
            int relY = (int) my - CONTENT_Y + scroll, row = relY / 48, col = ((int) mx - inX) / (cardW + 8);
            int cardX = inX + col * (cardW + 8);
            if (mx >= cardX + cardW - 20 && picked.loadError == null) {
                SoundSettings settings = ConfigManager.get().getOrCreateSoundSettings(picked.id);
                settings.favorite = !settings.favorite; ConfigManager.saveImmediate(); return true;
            }
            hotIndex = sounds().indexOf(picked);
            if (picked.id.equals(currentId) && SoundPlayer.getInstance().isPlaying(picked.id) && !SoundPlayer.getInstance().isPaused(picked.id)) {
                SoundPlayer.getInstance().setPaused(picked.id, true);
            } else playEntry(picked.id);
            return true;
        }
        return super.mouseClicked(designEvent(e), doubleClick);
    }

    private void onMenuItem(int idx) {
        switch (idx) {
            case 0 -> { playEntry(contextEntry.id); contextEntry = null; }
            case 1 -> { Minecraft.getInstance().setScreenAndShow(new EditSoundScreen(this, contextEntry)); contextEntry = null; }
            case 2 -> {
                if (playQueue.contains(contextEntry.id)) playQueue.remove(contextEntry.id);
                else { playQueue.add(contextEntry.id); queueOpen = true; layout(); ToastManager.showInfo("Added to queue"); }
                contextEntry = null;
            }
            case 3 -> filtersOpen = !filtersOpen;
            case 4 -> { capturedHotkey = -1; hotkeyDialog = true; }
            case 5 -> volumeDialog = true;
            case 6 -> { SoundSettings s = ConfigManager.get().getOrCreateSoundSettings(contextEntry.id); s.favorite = !s.favorite; ConfigManager.saveImmediate(); contextEntry = null; }
            case 7 -> infoDialog = true;
            default -> {}
        }
    }

    private void toggleFilterAt(double my, int submenuY) {
        int row = ((int) my - (submenuY + 5)) / MENU_ITEM_H;
        SoundSettings s = ConfigManager.get().getOrCreateSoundSettings(contextEntry.id);
        switch (row) {
            case 0 -> s.bassBoost = !s.bassBoost;
            case 1 -> s.treble = !s.treble;
            case 2 -> s.reverb = !s.reverb;
            case 3 -> s.echo = !s.echo;
            case 4 -> s.pitch = !s.pitch;
            case 5 -> s.distortion = !s.distortion;
            case 6 -> { s.bassBoost = s.treble = s.reverb = s.echo = s.pitch = s.distortion = false; }
            default -> { return; }
        }
        ConfigManager.saveImmediate();
    }
    @Override public boolean mouseDragged(MouseButtonEvent e, double dragX, double dragY) {
        double mx = designX(e.x()), my = designY(e.y());
        if (scrollbarDragging) { scrollFromScrollbar(my); return true; }
        if (volumeDragging) { setMasterFromSlider(mx, footerSliderX, footerSliderW); return true; }
        if (playerVolDragging) { setMasterFromSlider(mx, volSliderX, volSliderW); return true; }
        if (seekDragging) { seekToFraction((mx - seekTrackX) / (double) Math.max(1, seekTrackW)); return true; }
        if (localOverrideDragging || voiceOverrideDragging) { setOverrideAt(mx, voiceOverrideDragging); return true; }
        if (queueDragIndex >= 0) { queueDragMouseY = my; return true; }
        return super.mouseDragged(designEvent(e), dragX, dragY);
    }

    @Override public boolean mouseReleased(MouseButtonEvent e) {
        double mx = designX(e.x()), my = designY(e.y());
        boolean wasDragging = scrollbarDragging || volumeDragging || playerVolDragging || seekDragging || localOverrideDragging || voiceOverrideDragging;
        scrollbarDragging = false;
        if (volumeDragging || playerVolDragging) ConfigManager.saveImmediate();
        volumeDragging = false; playerVolDragging = false; seekDragging = false;
        if (localOverrideDragging || voiceOverrideDragging) { localOverrideDragging = voiceOverrideDragging = false; ConfigManager.saveImmediate(); }
        if (queueDragIndex >= 0 && queueOpen) {
            int from = queueDragIndex;
            int start = queueStart();
            int target = start + (int) Math.round((my - (CONTENT_Y + 23)) / 30.0);
            target = Math.max(0, Math.min(playQueue.size() - 1, target));
            if (target == from) {
                if (from >= 0 && from < playQueue.size()) playEntry(playQueue.get(from));
            } else if (from >= 0 && from < playQueue.size()) {
                String id = playQueue.remove(from);
                playQueue.add(target, id);
            }
            queueDragIndex = -1; queueDragFrom = -1;
            return true;
        }
        queueDragIndex = -1; queueDragFrom = -1;
        if (wasDragging) return true;
        return super.mouseReleased(designEvent(e));
    }

    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        double dx = designX(x), dy = designY(y);
        if (inside(dx, dy, inX, CONTENT_Y, gridW, contentH())) {
            scroll = Math.max(0, Math.min(maxScroll(), scroll - (int) Math.signum(vertical) * 24));
            return true;
        }
        return super.mouseScrolled(dx, dy, horizontal, vertical);
    }

    @Override public void tick() {
        super.tick();
        if (currentId == null) return;
        SoundPlayer player = SoundPlayer.getInstance();
        if (player.isPaused(currentId)) { currentWasPlaying = false; return; }
        if (player.isPlaying(currentId)) { currentWasPlaying = true; return; }
        if (currentWasPlaying) { currentWasPlaying = false; onTrackEnded(); }
    }

    @Override public boolean keyPressed(KeyEvent e) {
        if (tourStep >= 0 && e.key() == 256) { finishTour(); return true; }
        if (hotkeyDialog) {
            if (e.key() == 256) { hotkeyDialog = false; capturedHotkey = -1; }
            else capturedHotkey = e.key();
            return true;
        }
        if (e.key() == 256 && (volumeDialog || infoDialog || confirmRemove || contextEntry != null)) {
            volumeDialog = false; infoDialog = false; confirmRemove = false; contextEntry = null; filtersOpen = false; return true;
        }
        if (e.key() == 32 && currentId != null && (search == null || !search.isFocused())) { togglePlayPause(); return true; }
        if (search == null || !search.isFocused()) HotkeyRegistry.checkHotkeys(e.key());
        if (e.key() == 264) { hotIndex = Math.min(sounds().size() - 1, hotIndex + columns); return true; }
        if (e.key() == 265) { hotIndex = Math.max(0, hotIndex - columns); return true; }
        if (e.key() == 257 && hotIndex >= 0 && hotIndex < sounds().size()) { playEntry(sounds().get(hotIndex).id); return true; }
        return super.keyPressed(e);
    }

    @Override public void onClose() { Minecraft.getInstance().setScreenAndShow(null); }
}
