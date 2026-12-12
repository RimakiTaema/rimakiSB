package net.rimaki.rimakisb.config;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.rimaki.rimakisb.gui.ToastManager;
import net.rimaki.rimakisb.voice.VoiceManager;

import java.awt.Desktop;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** Compact, tabbed settings panel styled to match the RimakiSB component reference. */
public final class ConfigScreen extends Screen {
    private static final int PANEL = 0xF21E1E1E, CARD = 0xFF2D2D2D, HOVER = 0xFF3A3A3A;
    private static final int BORDER = 0xFF333333, TEXT = 0xFFE0E0E0, MUTED = 0xFF9A9A9A, BLUE = 0xFF4A9EFF;
    private final Screen parent;
    private final RimakiConfig config;
    private Tab tab = Tab.AUDIO;
    private int panelX, panelY, panelW, panelH, draggingSlider = -1;
    private EditBox folderField, ytDlpField, ffmpegField;
    private volatile String ytDlpStatus = "Not checked", ffmpegStatus = "Not checked";
    private boolean installingTools;
    private boolean backendOpen;
    private volatile int probeGeneration;
    // Same convention as the main screen: forced effective 3x scale, panel expands into spare GUI space.
    private float uiScale = 1f, offX, offY;
    private int availW = 480, availH = 270;
    private void layoutScale() {
        int guiScale = Math.max(1, Minecraft.getInstance().getWindow().getGuiScale());
        float forced = 3f / guiScale;
        uiScale = Math.max(0.5f, Math.min(forced, Math.min(width / 480f, height / 270f)));
        availW = Math.max(480, Math.round(width / uiScale));
        availH = Math.max(270, Math.round(height / uiScale));
        offX = (width - availW * uiScale) / 2f;
        offY = (height - availH * uiScale) / 2f;
    }
    private double designX(double x) { return (x - offX) / uiScale; }
    private double designY(double y) { return (y - offY) / uiScale; }
    private MouseButtonEvent designEvent(MouseButtonEvent e) { return new MouseButtonEvent(designX(e.x()), designY(e.y()), e.buttonInfo()); }
    private int sliderW() { return Math.max(140, panelW / 2 - 22); }

    private enum Tab { AUDIO, LIBRARY, EXECUTABLE }

    public ConfigScreen(Screen parent) {
        super(Component.literal("Settings"));
        this.parent = parent;
        this.config = ConfigManager.get();
    }

    @Override protected void init() {
        layoutScale();
        panelW = Math.max(440, availW - 40);
        panelH = Math.max(238, availH - 32);
        panelX = 20;
        panelY = 16;
        if (tab == Tab.LIBRARY) {
            folderField = new EditBox(font, panelX + 12, panelY + 79, panelW - 180, 20, Component.literal("Sound folder"));
            folderField.setMaxLength(4096);
            folderField.setValue(ConfigManager.getSoundFolder().toString());
            addRenderableWidget(folderField);
        } else if (tab == Tab.EXECUTABLE) {
            ytDlpField = new EditBox(font, panelX + 12, panelY + 82, panelW - 100, 20, Component.literal("yt-dlp path"));
            ytDlpField.setMaxLength(4096);
            ytDlpField.setHint(Component.literal("Auto-detect yt-dlp"));
            ytDlpField.setValue(config.ytDlpPath == null ? "" : config.ytDlpPath);
            ytDlpField.setResponder(value -> { config.ytDlpPath = value; ConfigManager.save(); scheduleExecutableStatusCheck(); });
            addRenderableWidget(ytDlpField);
            ffmpegField = new EditBox(font, panelX + 12, panelY + 132, panelW - 100, 20, Component.literal("ffmpeg path"));
            ffmpegField.setMaxLength(4096);
            ffmpegField.setHint(Component.literal("Auto-detect ffmpeg"));
            ffmpegField.setValue(config.ffmpegPath == null ? "" : config.ffmpegPath);
            ffmpegField.setResponder(value -> { config.ffmpegPath = value; ConfigManager.save(); scheduleExecutableStatusCheck(); });
            addRenderableWidget(ffmpegField);
            refreshExecutableStatus();
        }
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float partialTick) {
        layoutScale();
        int dmx = (int) designX(mx), dmy = (int) designY(my);
        mx = dmx; my = dmy;
        g.fill(0, 0, width, height, 0x99000000);
        g.pose().pushMatrix(); g.pose().translate(offX, offY); g.pose().scale(uiScale, uiScale);
        g.fill(panelX, panelY, panelX + panelW, panelY + panelH, PANEL);
        g.outline(panelX, panelY, panelW, panelH, BORDER);
        super.extractRenderState(g, mx, my, partialTick);
        g.text(font, net.rimaki.rimakisb.gui.components.PixelFont.of("Settings"), panelX + 12, panelY + 10, TEXT);
        drawButton(g, panelX + panelW - 86, panelY + 8, 22, 20, "?", mx, my, false);
        drawButton(g, panelX + panelW - 58, panelY + 8, 46, 20, "Done", mx, my, true);
        drawTabs(g, mx, my);
        switch (tab) {
            case AUDIO -> drawAudio(g, mx, my);
            case LIBRARY -> drawLibrary(g, mx, my);
            case EXECUTABLE -> drawExecutable(g, mx, my);
        }
        g.pose().popMatrix();
        ToastManager.render(g, font, width, height);
    }

    private void drawTabs(GuiGraphicsExtractor g, int mx, int my) {
        int x = panelX + 12, y = panelY + 34;
        for (Tab item : Tab.values()) {
            int w = item == Tab.EXECUTABLE ? 72 : 54;
            String label = switch (item) { case AUDIO -> "Audio"; case LIBRARY -> "Library"; case EXECUTABLE -> "Executable"; };
            boolean selected = tab == item, hover = hit(mx, my, x, y, w, 18);
            g.fill(x, y, x + w, y + 18, selected ? 0xFF242424 : hover ? HOVER : CARD);
            g.outline(x, y, w, 18, selected ? BLUE : BORDER);
            g.centeredText(font, net.rimaki.rimakisb.gui.components.PixelFont.of(label), x + w / 2, y + 5, selected ? BLUE : TEXT);
            x += w + 6;
        }
    }

    private void drawAudio(GuiGraphicsExtractor g, int mx, int my) {
        int left = panelX + 12, right = panelX + panelW / 2 + 6, top = panelY + 62;
        section(g, "VOLUME", left, top, panelW / 2 - 22);
        drawSlider(g, "Master", config.masterVolume, left, top + 16, sliderW(), 0);
        drawSlider(g, "Local", config.localVolume, left, top + 40, sliderW(), 1);
        drawSlider(g, "Voice", config.voiceVolume, left, top + 64, sliderW(), 2);

        section(g, "VOICE CHAT", right, top, panelW / 2 - 20);
        String backend = switch (config.voiceBackend) {
            case AUTO -> "Auto (Simple Voice Chat)";
            case SIMPLE_VOICE_CHAT -> "Simple Voice Chat";
            case PLASMO_VOICE -> "Plasmo Voice";
        };
        drawButton(g, right, top + 16, panelW / 2 - 20, 20, backend + "  ▾", mx, my, false);
        String status = VoiceManager.getBackendStatus();
        int statusColor = status.equals("connected") ? 0xFF4ADE80 : status.equals("muted") ? 0xFFFBBF24 : MUTED;
        g.fill(right, top + 42, right + 7, top + 49, statusColor);
        String statusText = switch (status) {
            case "connected" -> "Connected";
            case "muted" -> "Microphone muted";
            case "disconnected" -> "Voice chat disconnected";
            default -> "No voice chat mod detected";
        };
        g.text(font, net.rimaki.rimakisb.gui.components.PixelFont.of(statusText), right + 12, top + 40, MUTED);
        g.text(font, net.rimaki.rimakisb.gui.components.PixelFont.of("Uses active mic / PTT transmission"), right, top + 52, MUTED);
        section(g, "PLAYBACK", right, top + 63, panelW / 2 - 20);
        drawToggle(g, "Play sounds locally", config.playLocally, right, top + 81);
        drawToggle(g, "Send to voice chat", config.pushToVoiceChat, right, top + 99);
        drawToggle(g, "Show HUD now playing", config.showHudPlayer, right, top + 117);
        if (backendOpen) drawBackendPopup(g, mx, my);
    }

    private static final String[] BACKEND_LABELS = {"Auto (Simple Voice Chat)", "Simple Voice Chat", "Plasmo Voice"};
    private int backendPopupY() {
        int h = BACKEND_LABELS.length * 20 + 2, y = panelY + 62 + 16 + 22;
        if (y + h > panelY + panelH - 4) y = panelY + 62 + 16 - h - 2;
        return Math.max(panelY + 2, y);
    }
    private void drawBackendPopup(GuiGraphicsExtractor g, int mx, int my) {
        int x = panelX + panelW / 2 + 6, w = panelW / 2 - 20, y = backendPopupY(), h = BACKEND_LABELS.length * 20 + 2;
        g.fill(x, y, x + w, y + h, 0xFF1E1E1E); g.outline(x, y, w, h, 0xFF3F3F3F);
        for (int i = 0; i < BACKEND_LABELS.length; i++) {
            int iy = y + 1 + i * 20;
            if (hit(mx, my, x + 1, iy, w - 2, 20)) g.fill(x + 1, iy, x + w - 1, iy + 20, HOVER);
            boolean sel = config.voiceBackend.ordinal() == i;
            g.text(font, net.rimaki.rimakisb.gui.components.PixelFont.of(font.plainSubstrByWidth(BACKEND_LABELS[i], w - 16)), x + 8, iy + 6, sel ? BLUE : TEXT);
        }
    }

    private void drawLibrary(GuiGraphicsExtractor g, int mx, int my) {
        int x = panelX + 12, y = panelY + 62;
        section(g, "SOUND FOLDER", x, y, panelW - 24);
        drawButton(g, panelX + panelW - 146, panelY + 78, 62, 22, "Browse", mx, my, false);
        drawButton(g, panelX + panelW - 78, panelY + 78, 66, 22, "Show folder", mx, my, false);
        section(g, "LAYOUT", x, panelY + 115, panelW - 24);
        g.text(font, net.rimaki.rimakisb.gui.components.PixelFont.of("GUI columns"), x, panelY + 141, TEXT);
        drawButton(g, panelX + panelW - 104, panelY + 136, 24, 20, "−", mx, my, false);
        g.centeredText(font, net.rimaki.rimakisb.gui.components.PixelFont.of(Integer.toString(config.guiColumns)), panelX + panelW - 66, panelY + 142, TEXT);
        drawButton(g, panelX + panelW - 52, panelY + 136, 40, 20, "+", mx, my, false);
        drawToggle(g, "Normalize downloaded audio", config.normalizeLoudness, x, panelY + 174);
        drawButton(g, panelX + panelW - 112, panelY + panelH - 24, 100, 20, "Sources…", mx, my, false);
    }

    private void drawExecutable(GuiGraphicsExtractor g, int mx, int my) {
        int x = panelX + 12;
        section(g, "DOWNLOADER", x, panelY + 62, panelW - 24);
        g.text(font, net.rimaki.rimakisb.gui.components.PixelFont.of("yt-dlp path (blank uses auto-detect)"), x, panelY + 70, MUTED);
        g.text(font, "ffmpeg path (blank uses auto-detect)", x, panelY + 120, MUTED);
        drawButton(g, panelX + panelW - 78, panelY + 82, 66, 20, "Browse", mx, my, false);
        drawButton(g, panelX + panelW - 78, panelY + 132, 66, 20, "Browse", mx, my, false);
        statusBadge(g, ytDlpStatus, x, panelY + 105);
        statusBadge(g, ffmpegStatus, x, panelY + 155);
        drawToggle(g, "Download required tools automatically", config.autoDownloadBinaries, x, panelY + 176);
        drawButton(g, panelX + panelW - 100, panelY + panelH - 28, 88, 20, installingTools ? "Installing…" : "Install tools", mx, my, true);
    }

    private void statusBadge(GuiGraphicsExtractor g, String status, int x, int y) {
        boolean ready = status.startsWith("Detected");
        int color = ready ? 0xFF4ADE80 : "Missing".equals(status) ? 0xFFF87171 : 0xFFFBBF24;
        g.fill(x, y + 4, x + 6, y + 10, color);
        g.text(font, net.rimaki.rimakisb.gui.components.PixelFont.of(font.plainSubstrByWidth(status, 150)), x + 11, y + 2, ready ? 0xFF4ADE80 : color);
    }

    private void refreshExecutableStatus() {
        int generation = ++probeGeneration;
        ytDlpStatus = ffmpegStatus = "Checking…";
        CompletableFuture.supplyAsync(() -> {
            String yt=resolveToolCommand(true), ff=resolveToolCommand(false);
            String ffStatus=executableAvailable(ff)?(ff.contains("homebrew")||ff.contains("Cellar/ffmpeg")?"Detected · Homebrew":"Detected · "+ff):"Missing";
            return new String[]{executableAvailable(yt)?"Detected · "+yt:"Missing",ffStatus,yt,ff};
        }).thenAccept(result -> Minecraft.getInstance().execute(() -> {
            if (generation != probeGeneration) return;
            ytDlpStatus = result[0];
            ffmpegStatus = result[1];
            // Show and persist a resolved Homebrew/local executable so users can verify
            // which binary is used by yt-dlp after an automatic detection.
            if (ffmpegStatus.startsWith("Detected") && Path.of(result[3]).isAbsolute()
                && (config.ffmpegPath == null || config.ffmpegPath.isBlank())) {
                config.ffmpegPath = result[3];
                ConfigManager.saveImmediate();
            }
            if (ytDlpField != null && ytDlpField.getValue().isBlank() && config.ytDlpPath != null && !config.ytDlpPath.isBlank()) ytDlpField.setValue(config.ytDlpPath);
            if (ffmpegField != null && ffmpegField.getValue().isBlank() && config.ffmpegPath != null && !config.ffmpegPath.isBlank()) ffmpegField.setValue(config.ffmpegPath);
            if (installingTools) {
                installingTools = false;
                if (ytDlpStatus.startsWith("Detected") && ffmpegStatus.startsWith("Detected")) ToastManager.showSuccess("Download tools are ready");
                else ToastManager.showError("Could not install every download tool");
            }
        }));
    }

    private void scheduleExecutableStatusCheck() {
        int generation = ++probeGeneration;
        ytDlpStatus = ffmpegStatus = "Checking…";
        CompletableFuture.delayedExecutor(650, TimeUnit.MILLISECONDS).execute(() -> {
            if (generation == probeGeneration) refreshExecutableStatus();
        });
    }

    private static String resolveToolCommand(boolean ytDlp) {
        try { return ytDlp ? net.rimaki.rimakisb.downloader.YtDlpResolver.resolveYtDlpPath() : net.rimaki.rimakisb.downloader.YtDlpResolver.resolveFfmpegPath(); }
        catch (RuntimeException ignored) { return ""; }
    }

    private static boolean executableAvailable(String command) {
        try {
            String name = Path.of(command).getFileName().toString().toLowerCase(java.util.Locale.ROOT);
            String versionFlag = name.equals("ffmpeg") || name.equals("ffmpeg.exe") ? "-version" : "--version";
            Process process = new ProcessBuilder(command, versionFlag).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            if (!process.waitFor(10, TimeUnit.SECONDS)) { process.destroyForcibly(); return false; }
            return process.exitValue() == 0;
        } catch (Exception ignored) { return false; }
    }

    private void installTools() {
        if (installingTools) return;
        config.autoDownloadBinaries = true;
        ConfigManager.saveImmediate();
        installingTools = true;
        ytDlpStatus = ffmpegStatus = "Installing…";
        net.rimaki.rimakisb.downloader.YtDlpResolver.ensureBinaries().whenComplete((unused, error) -> refreshExecutableStatus());
    }

    private void section(GuiGraphicsExtractor g, String label, int x, int y, int width) {
        g.text(font, net.rimaki.rimakisb.gui.components.PixelFont.of(label), x, y, BLUE);
        g.horizontalLine(x, x + width, y + 12, BORDER);
    }

    private void drawSlider(GuiGraphicsExtractor g, String label, float value, int x, int y, int width, int id) {
        g.text(font, net.rimaki.rimakisb.gui.components.PixelFont.of(label), x, y + 3, TEXT);
        int trackX = x + 52, trackW = width - 78;
        float normalized = Math.max(0, Math.min(2, value)) / 2f;
        g.fill(trackX, y + 7, trackX + trackW, y + 10, 0xFF484848);
        int fill = trackX + Math.round(trackW * normalized);
        g.fill(trackX, y + 7, fill, y + 10, BLUE);
        g.fill(fill - 2, y + 3, fill + 2, y + 14, 0xFFE0E0E0);
        g.text(font, net.rimaki.rimakisb.gui.components.PixelFont.of(Math.round(value * 100) + "%"), trackX + trackW + 5, y + 3, MUTED);
    }

    private void drawToggle(GuiGraphicsExtractor g, String label, boolean enabled, int x, int y) {
        g.fill(x, y, x + 22, y + 12, enabled ? BLUE : CARD);
        g.outline(x, y, 22, 12, enabled ? BLUE : 0xFF444444);
        g.fill(enabled ? x + 12 : x + 2, y + 2, enabled ? x + 20 : x + 10, y + 10, 0xFFE0E0E0);
        g.text(font, net.rimaki.rimakisb.gui.components.PixelFont.of(label), x + 30, y + 2, TEXT);
    }

    private void drawButton(GuiGraphicsExtractor g, int x, int y, int w, int h, String label, int mx, int my, boolean primary) {
        boolean hover = hit(mx, my, x, y, w, h);
        g.fill(x, y, x + w, y + h, primary ? (hover ? 0xFF6BB0FF : BLUE) : (hover ? HOVER : CARD));
        g.outline(x, y, w, h, primary ? BLUE : BORDER);
        g.centeredText(font, net.rimaki.rimakisb.gui.components.PixelFont.of(label), x + w / 2, y + (h - font.lineHeight) / 2, primary ? 0xFF242424 : TEXT);
    }

    @Override public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        int mx = (int) designX(event.x()), my = (int) designY(event.y());
        if (event.button() == 0) {
            if (hit(mx, my, panelX + panelW - 86, panelY + 8, 22, 20)) { Minecraft.getInstance().setScreenAndShow(new net.rimaki.rimakisb.gui.SoundboardScreen(true)); return true; }
            if (hit(mx, my, panelX + panelW - 58, panelY + 8, 46, 20)) { saveAndClose(); return true; }
            int tx = panelX + 12, ty = panelY + 34;
            for (Tab item : Tab.values()) {
                int tw = item == Tab.EXECUTABLE ? 72 : 54;
                if (hit(mx, my, tx, ty, tw, 18)) { persistFolderField(); backendOpen = false; tab = item; Minecraft.getInstance().setScreenAndShow(this); return true; }
                tx += tw + 6;
            }
            if (tab == Tab.AUDIO) {
                int left = panelX + 12, right = panelX + panelW / 2 + 6, top = panelY + 62;
                int trackHitW = sliderW() - 78 + 4;
                if (hit(mx, my, left + 52, top + 16, trackHitW, 18)) { draggingSlider = 0; setAudioSlider(mx); return true; }
                if (hit(mx, my, left + 52, top + 40, trackHitW, 18)) { draggingSlider = 1; setAudioSlider(mx); return true; }
                if (hit(mx, my, left + 52, top + 64, trackHitW, 18)) { draggingSlider = 2; setAudioSlider(mx); return true; }
                if (backendOpen) {
                    int pw2 = panelW / 2 - 20, py2 = backendPopupY(), idx = (my - (py2 + 1)) / 20;
                    if (idx >= 0 && idx < BACKEND_LABELS.length && hit(mx, my, right + 1, py2 + 1 + idx * 20, pw2 - 2, 20)) {
                        config.voiceBackend = RimakiConfig.VoiceBackend.values()[idx]; VoiceManager.onConfigChanged(); ConfigManager.saveImmediate();
                    }
                    backendOpen = false; return true;
                }
                if (hit(mx, my, right, top + 16, panelW / 2 - 20, 20)) { backendOpen = true; return true; }
                if (hit(mx, my, right, top + 81, panelW / 2 - 20, 16)) { config.playLocally = !config.playLocally; ConfigManager.saveImmediate(); return true; }
                if (hit(mx, my, right, top + 99, panelW / 2 - 20, 16)) { config.pushToVoiceChat = !config.pushToVoiceChat; ConfigManager.saveImmediate(); return true; }
                if (hit(mx, my, right, top + 117, panelW / 2 - 20, 16)) { config.showHudPlayer = !config.showHudPlayer; ConfigManager.saveImmediate(); return true; }
            } else if (tab == Tab.LIBRARY) {
                if (hit(mx, my, panelX + panelW - 146, panelY + 78, 62, 22)) { chooseSoundFolder(); return true; }
                if (hit(mx, my, panelX + panelW - 78, panelY + 78, 66, 22)) { openSoundFolder(); return true; }
                if (hit(mx, my, panelX + panelW - 104, panelY + 136, 24, 20)) { config.guiColumns = Math.max(1, config.guiColumns - 1); ConfigManager.saveImmediate(); return true; }
                if (hit(mx, my, panelX + panelW - 52, panelY + 136, 40, 20)) { config.guiColumns = Math.min(10, config.guiColumns + 1); ConfigManager.saveImmediate(); return true; }
                if (hit(mx, my, panelX + 12, panelY + 174, 250, 18)) { config.normalizeLoudness = !config.normalizeLoudness; ConfigManager.saveImmediate(); return true; }
                if (hit(mx, my, panelX + panelW - 112, panelY + panelH - 24, 100, 20)) { Minecraft.getInstance().setScreenAndShow(new SourceSettingsScreen(this)); return true; }
            } else if (tab == Tab.EXECUTABLE && hit(mx, my, panelX + panelW - 78, panelY + 82, 66, 20)) {
                chooseExecutable(true); return true;
            } else if (tab == Tab.EXECUTABLE && hit(mx, my, panelX + panelW - 78, panelY + 132, 66, 20)) {
                chooseExecutable(false); return true;
            } else if (tab == Tab.EXECUTABLE && hit(mx, my, panelX + 12, panelY + 176, 280, 18)) {
                config.autoDownloadBinaries = !config.autoDownloadBinaries; ConfigManager.saveImmediate(); return true;
            } else if (tab == Tab.EXECUTABLE && hit(mx, my, panelX + panelW - 100, panelY + panelH - 28, 88, 20)) {
                installTools(); return true;
            }
        }
        return super.mouseClicked(designEvent(event), doubleClick);
    }

    private void setAudioSlider(int mx) {
        int left = panelX + 12, trackX = left + 52, trackW = sliderW() - 78;
        float value = Math.max(0f, Math.min(2f, (mx - trackX) / (float) trackW * 2f));
        if (draggingSlider == 0) config.masterVolume = value;
        else if (draggingSlider == 1) config.localVolume = value;
        else if (draggingSlider == 2) config.voiceVolume = value;
        ConfigManager.save();
    }

    @Override public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (draggingSlider >= 0) { setAudioSlider((int) designX(event.x())); return true; }
        return super.mouseDragged(designEvent(event), dx, dy);
    }

    @Override public boolean mouseReleased(MouseButtonEvent event) {
        if (draggingSlider >= 0) { draggingSlider = -1; ConfigManager.saveImmediate(); return true; }
        return super.mouseReleased(designEvent(event));
    }

    private void chooseSoundFolder() {
        javax.swing.SwingUtilities.invokeLater(() -> {
            try {
                javax.swing.JFileChooser chooser = new javax.swing.JFileChooser(ConfigManager.getSoundFolder().toFile());
                chooser.setFileSelectionMode(javax.swing.JFileChooser.DIRECTORIES_ONLY);
                chooser.setDialogTitle("Choose RimakiSB sound folder");
                if (chooser.showOpenDialog(null) == javax.swing.JFileChooser.APPROVE_OPTION) {
                    Path selected = chooser.getSelectedFile().toPath().toAbsolutePath().normalize();
                    Minecraft.getInstance().execute(() -> {
                        try {
                            ConfigManager.setSoundFolder(selected);
                            if (folderField != null) folderField.setValue(selected.toString());
                            net.rimaki.rimakisb.sound.SoundRegistry.reloadAsync();
                            ToastManager.showSuccess("Sound folder updated");
                        } catch (RuntimeException error) {
                            ToastManager.showError("Could not use that sound folder");
                        }
                    });
                }
            } catch (Exception error) {
                net.rimaki.rimakisb.RimakiSB.LOGGER.warn("Could not open sound folder chooser", error);
                Minecraft.getInstance().execute(() -> ToastManager.showError("Could not open folder chooser"));
            }
        });
    }

    private void openSoundFolder() {
        Path folder = ConfigManager.getSoundFolder();
        CompletableFuture.runAsync(() -> {
            try {
                java.nio.file.Files.createDirectories(folder);
                if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
                    Desktop.getDesktop().open(folder.toFile());
                } else {
                    String os = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT);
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

    private void chooseExecutable(boolean ytDlp) {
        String configured = ytDlp ? config.ytDlpPath : config.ffmpegPath;
        Path initial = ConfigManager.getSoundFolder();
        if (configured != null && !configured.isBlank()) {
            try { Path parent = Path.of(configured).toAbsolutePath().getParent(); if (parent != null) initial = parent; }
            catch (RuntimeException ignored) { /* Fall back to the sound folder. */ }
        }
        Path chooserDirectory = initial;
        javax.swing.SwingUtilities.invokeLater(() -> {
            javax.swing.JFileChooser chooser = new javax.swing.JFileChooser(chooserDirectory == null ? null : chooserDirectory.toFile());
            chooser.setFileSelectionMode(javax.swing.JFileChooser.FILES_ONLY);
            chooser.setDialogTitle(ytDlp ? "Choose yt-dlp executable" : "Choose ffmpeg executable");
            if (chooser.showOpenDialog(null) == javax.swing.JFileChooser.APPROVE_OPTION) {
                String selected = chooser.getSelectedFile().toPath().toAbsolutePath().toString();
                Minecraft.getInstance().execute(() -> {
                    if (ytDlp) { config.ytDlpPath = selected; if (ytDlpField != null) ytDlpField.setValue(selected); }
                    else { config.ffmpegPath = selected; if (ffmpegField != null) ffmpegField.setValue(selected); }
                    ConfigManager.saveImmediate(); refreshExecutableStatus();
                });
            }
        });
    }

    private void persistFolderField() {
        if (folderField != null && folderField.getValue().isBlank()) {
            config.soundFolder = "";
        } else if (folderField != null) {
            try {
                Path path = Path.of(folderField.getValue()).toAbsolutePath().normalize();
                ConfigManager.setSoundFolder(path);
            } catch (RuntimeException e) { ToastManager.showError("Invalid sound folder path"); }
        }
        folderField = null;
    }

    private void saveAndClose() {
        persistFolderField();
        ConfigManager.saveImmediate();
        onClose();
    }

    private boolean hit(double x, double y, int rx, int ry, int w, int h) { return x >= rx && y >= ry && x < rx + w && y < ry + h; }

    @Override public void onClose() { persistFolderField(); ConfigManager.saveImmediate(); Minecraft.getInstance().setScreenAndShow(parent); }
    public static Screen create(Screen parent) { return new ConfigScreen(parent); }
}
