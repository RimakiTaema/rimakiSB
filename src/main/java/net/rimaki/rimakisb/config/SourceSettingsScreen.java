package net.rimaki.rimakisb.config;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.rimaki.rimakisb.downloader.ProviderClient;
import net.rimaki.rimakisb.downloader.SourceRegistry;
import net.rimaki.rimakisb.gui.ToastManager;
import net.rimaki.rimakisb.gui.components.PixelFont;
import net.rimaki.rimakisb.util.ThreadUtil;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;

/**
 * Hosted RimakiSB sound provider management, shown from Settings > Library.
 *
 * <p>Adding a provider is gated on a live check: the pasted base URL must serve a
 * RimakiSB provider manifest, otherwise the source is rejected. Supports optional
 * Bearer, API Key, or Basic authentication declared by the provider manifest or
 * configured by the user.</p>
 */
public final class SourceSettingsScreen extends Screen {
    private static final int PANEL = 0xF21E1E1E, CARD = 0xFF2D2D2D, HOVER = 0xFF3A3A3A, INPUT = 0xFF252525;
    private static final int BORDER = 0xFF333333, BORDER_STRONG = 0xFF3F3F3F;
    private static final int TEXT = 0xFFE0E0E0, MUTED = 0xFF9A9A9A, BLUE = 0xFF4A9EFF, ON_ACCENT = 0xFF0B1220;
    private static final int DANGER = 0xFFF87171, GREEN = 0xFF4ADE80, GOLD = 0xFFFBBF24, DISABLED = 0xFF777777;

    private final Screen parent;
    private int panelX, panelY, panelW, panelH, scroll;
    private EditBox urlField, tokenField;
    private String urlText = "";
    private String tokenText = "";
    private ProviderClient.AuthType authType = ProviderClient.AuthType.NONE;
    private String discoveredHeader = "";
    private String selectedId;
    private boolean checking;
    private int checkGeneration;
    private String statusText = "";
    private int statusColor = MUTED;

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

    // Layout helpers (design units, panel-relative offsets converted to absolute design coords).
    private int gearX() { return panelX + panelW - 36; }
    private int urlRowY() { return panelY + 38; }
    private int authRowY() { return panelY + 66; }
    private int addBtnX() { return panelX + panelW - 14 - 70 - 8 - 92; }
    private int removeBtnX() { return panelX + panelW - 14 - 70; }
    private int urlFieldW() { return addBtnX() - 8 - (panelX + 14); }
    private int authBtnW() { return 88; }
    private int tokenFieldX() { return panelX + 14 + authBtnW() + 6; }
    private int tokenFieldW() { return panelX + panelW - 14 - tokenFieldX(); }
    private int listTop() { return panelY + 114; }
    private int footerTop() { return panelY + panelH - 24; }
    private int builtinLabelY() { return footerTop() - 78; }
    private int listBottom() { return builtinLabelY() - 6; }
    private List<SourceRegistry.SourceInfo> customSources() {
        List<SourceRegistry.SourceInfo> customs = new ArrayList<>();
        for (SourceRegistry.SourceInfo s : SourceRegistry.getAllSources()) if (!s.builtIn) customs.add(s);
        return customs;
    }
    private List<SourceRegistry.SourceInfo> builtinSources() {
        List<SourceRegistry.SourceInfo> builtins = new ArrayList<>();
        for (SourceRegistry.SourceInfo s : SourceRegistry.getAllSources()) if (s.builtIn) builtins.add(s);
        return builtins;
    }

    public SourceSettingsScreen(Screen parent) { super(Component.literal("Sources")); this.parent = parent; }

    @Override protected void init() {
        layoutScale();
        panelW = Math.max(440, availW - 40); panelH = Math.max(238, availH - 32);
        panelX = 20; panelY = 16;
        urlField = new EditBox(font, panelX + 14, urlRowY(), urlFieldW(), 22, Component.literal("Provider URL"));
        urlField.setMaxLength(300);
        urlField.setHint(Component.literal("https://sounds.example.com"));
        urlField.setValue(urlText);
        urlField.setResponder(v -> {
            urlText = v;
            if (statusColor == DANGER || statusColor == GOLD) { statusText = ""; statusColor = MUTED; }
        });
        addRenderableWidget(urlField);

        tokenField = new EditBox(font, tokenFieldX(), authRowY(), tokenFieldW(), 20, Component.literal("API Token / Key"));
        tokenField.setMaxLength(512);
        tokenField.setHint(Component.literal("Token / API key (optional; Basic uses user:pass)"));
        tokenField.setValue(tokenText);
        tokenField.setResponder(v -> {
            tokenText = v;
            if (authType == ProviderClient.AuthType.NONE && !v.isBlank()) authType = ProviderClient.AuthType.BEARER;
            if (statusColor == DANGER || statusColor == GOLD) { statusText = ""; statusColor = MUTED; }
        });
        addRenderableWidget(tokenField);
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float partialTick) {
        layoutScale();
        mx = (int) designX(mx); my = (int) designY(my);
        g.fill(0, 0, width, height, 0x99000000);
        g.pose().pushMatrix(); g.pose().translate(offX, offY); g.pose().scale(uiScale, uiScale);
        g.fill(panelX, panelY, panelX + panelW, panelY + panelH, PANEL);
        g.outline(panelX, panelY, panelW, panelH, BORDER);
        super.extractRenderState(g, mx, my, partialTick);

        // Header: title, subtitle, gear (back to Settings).
        g.text(font, PixelFont.of("RimakiSB Sources"), panelX + 14, panelY + 10, TEXT);
        g.text(font, PixelFont.of("Managed by Settings"), panelX + 14, panelY + 23, MUTED);
        boolean gearHover = hit(mx, my, gearX(), panelY + 8, 24, 24);
        g.fill(gearX(), panelY + 8, gearX() + 24, panelY + 32, gearHover ? HOVER : CARD);
        g.outline(gearX(), panelY + 8, 24, 24, BORDER);
        g.centeredText(font, PixelFont.of("⚙"), gearX() + 12, panelY + 15, gearHover ? TEXT : MUTED);

        // Add-provider row: URL field + Add source + Remove.
        drawButton(g, addBtnX(), urlRowY(), 92, 22, checking ? "Checking…" : "Add source", mx, my, true, !checking);
        SourceRegistry.SourceInfo selected = selectedId == null ? null : SourceRegistry.getSource(selectedId);
        boolean canRemove = selected != null && !selected.builtIn;
        drawButton(g, removeBtnX(), urlRowY(), 70, 22, "Remove", mx, my, false, canRemove);

        // Auth row: Auth type cycle button + token field (rendered by widget).
        drawButton(g, panelX + 14, authRowY(), authBtnW(), 20, "Auth: " + authType.displayName, mx, my, false, !checking);

        // Status line: checking bar (moving blue segment), error/success, or idle helper.
        if (checking) {
            g.text(font, PixelFont.of("Checking provider…"), panelX + 14, panelY + 90, MUTED);
            int bw = urlFieldW(), bx = panelX + 14, by = panelY + 101, segW = bw * 3 / 10;
            g.fill(bx, by, bx + bw, by + 5, INPUT); g.outline(bx, by, bw, 5, BORDER);
            double phase = (System.currentTimeMillis() % 1800) / 1800.0, tri = phase < 0.5 ? phase * 2 : 2 - phase * 2;
            int fx = bx + (int) (tri * (bw - segW)); g.fill(fx, by, fx + segW, by + 5, BLUE);
        } else if (statusText.isBlank()) {
            g.text(font, PixelFont.of("Supports public & authenticated RimakiSB providers (Bearer / API Key / Basic)."), panelX + 14, panelY + 92, MUTED);
        } else {
            g.text(font, PixelFont.of(font.plainSubstrByWidth(statusText, panelW - 28)), panelX + 14, panelY + 92, statusColor);
        }
        g.horizontalLine(panelX + 14, panelX + panelW - 14, panelY + 108, BORDER);

        drawCustomList(g, mx, my);
        drawBuiltins(g, mx, my);

        // Footer tabs: Sources (active) / Settings.
        int tabY = panelY + panelH - 19;
        g.text(font, PixelFont.of("Sources"), panelX + 14, tabY, TEXT);
        g.fill(panelX + 14, tabY + 11, panelX + 14 + font.width("Sources"), tabY + 13, BLUE);
        int settingsW = font.width("Settings");
        g.text(font, PixelFont.of("Settings"), panelX + panelW - 14 - settingsW, tabY, hit(mx, my, panelX + panelW - 14 - settingsW, tabY, settingsW, 12) ? TEXT : MUTED);
        g.pose().popMatrix();
        ToastManager.render(g, font, width, height);
    }

    private void drawCustomList(GuiGraphicsExtractor g, int mx, int my) {
        List<SourceRegistry.SourceInfo> customs = customSources();
        int top = listTop(), bottom = listBottom();
        if (customs.isEmpty()) {
            int box = 28, bx = panelX + (panelW - box) / 2, by = top + Math.max(4, (bottom - top - 64) / 2);
            g.fill(bx, by, bx + box, by + box, CARD); g.outline(bx, by, box, box, BORDER);
            g.centeredText(font, PixelFont.of("♫"), bx + box / 2, by + 9, BLUE);
            g.centeredText(font, PixelFont.of("No custom sources yet"), panelX + panelW / 2, by + box + 8, TEXT);
            g.centeredText(font, PixelFont.of(font.plainSubstrByWidth("Add a hosted RimakiSB source to start sharing sounds.", panelW - 80)), panelX + panelW / 2, by + box + 21, MUTED);
            return;
        }
        int viewH = bottom - top, contentH = customs.size() * 34;
        scroll = Math.max(0, Math.min(Math.max(0, contentH - viewH), scroll));
        g.enableScissor(panelX + 10, top, panelX + panelW - 10, bottom);
        int y = top - scroll;
        for (SourceRegistry.SourceInfo source : customs) {
            if (y + 30 >= top && y < bottom) {
                int x = panelX + 14, w = panelW - 28;
                boolean hover = hit(mx, my, x, y, w, 30), sel = source.id.equals(selectedId);
                g.fill(x, y, x + w, y + 30, hover ? HOVER : CARD);
                if (sel) g.outline(x, y, w, 30, BLUE);
                g.text(font, PixelFont.of(font.plainSubstrByWidth(source.name, panelW - 150)), x + 8, y + 4, source.enabled ? TEXT : MUTED);
                String sub = source.providerUrl != null && !source.providerUrl.isBlank() ? source.providerUrl : source.urlPattern;
                g.text(font, PixelFont.of(font.plainSubstrByWidth(sub == null ? "" : sub, panelW - 150)), x + 8, y + 17, MUTED);
                if (source.providerUrl != null && !source.providerUrl.isBlank()) {
                    ProviderClient.ProviderAuth auth = ProviderClient.authFromSource(source);
                    String badge = auth.isConfigured() ? "✓ " + auth.type().displayName + " Auth" : "✓ RimakiSB provider";
                    g.text(font, PixelFont.of(badge), x + w - 134, y + 9, auth.isConfigured() ? GOLD : GREEN);
                } else {
                    g.text(font, PixelFont.of("Custom"), x + w - 134, y + 9, BLUE);
                }
                drawToggle(g, source.enabled, x + w - 30, y + 9);
            }
            y += 34;
        }
        g.disableScissor();
        if (contentH > viewH) {
            int trackX = panelX + panelW - 7, trackH = viewH;
            int thumbH = Math.max(18, trackH * viewH / contentH);
            int thumbY = top + (trackH - thumbH) * scroll / Math.max(1, contentH - viewH);
            g.fill(trackX, top, trackX + 2, top + trackH, 0xFF292929);
            g.fill(trackX, thumbY, trackX + 2, thumbY + thumbH, BLUE);
        }
    }

    private void drawBuiltins(GuiGraphicsExtractor g, int mx, int my) {
        int labelY = builtinLabelY();
        g.text(font, PixelFont.of("BUILT-IN SOURCES"), panelX + 14, labelY, BLUE);
        g.horizontalLine(panelX + 14, panelX + panelW - 14, labelY + 10, BORDER);
        List<SourceRegistry.SourceInfo> builtins = builtinSources();
        int cellW = (panelW - 36) / 2;
        for (int i = 0; i < builtins.size(); i++) {
            SourceRegistry.SourceInfo s = builtins.get(i);
            int x = panelX + 14 + (i % 2) * (cellW + 8), y = labelY + 14 + (i / 2) * 22;
            g.text(font, PixelFont.of(font.plainSubstrByWidth(s.name, cellW - 34)), x + 2, y + 3, s.enabled ? TEXT : MUTED);
            drawToggle(g, s.enabled, x + cellW - 24, y + 2);
        }
    }

    private void drawToggle(GuiGraphicsExtractor g, boolean enabled, int x, int y) {
        g.fill(x, y, x + 22, y + 12, enabled ? BLUE : CARD); g.outline(x, y, 22, 12, enabled ? BLUE : 0xFF555555);
        g.fill(enabled ? x + 12 : x + 2, y + 2, enabled ? x + 20 : x + 10, y + 10, 0xFFE0E0E0);
    }

    private void drawButton(GuiGraphicsExtractor g, int x, int y, int w, int h, String label, int mx, int my, boolean primary, boolean enabled) {
        boolean over = enabled && hit(mx, my, x, y, w, h);
        int fill = !enabled ? CARD : primary ? (over ? 0xFF6BB0FF : BLUE) : (over ? HOVER : CARD);
        g.fill(x, y, x + w, y + h, fill);
        g.outline(x, y, w, h, primary && enabled ? BLUE : BORDER);
        int color = !enabled ? DISABLED : primary ? ON_ACCENT : TEXT;
        g.centeredText(font, PixelFont.of(label), x + w / 2, y + (h - font.lineHeight) / 2, color);
    }

    @Override public boolean mouseClicked(MouseButtonEvent e, boolean doubleClick) {
        int mx = (int) designX(e.x()), my = (int) designY(e.y());
        if (e.button() == 0) {
            if (hit(mx, my, gearX(), panelY + 8, 24, 24)) { onClose(); return true; }
            if (hit(mx, my, addBtnX(), urlRowY(), 92, 22)) { if (!checking) startProviderCheck(); return true; }
            if (hit(mx, my, removeBtnX(), urlRowY(), 70, 22)) { removeSelected(); return true; }
            if (hit(mx, my, panelX + 14, authRowY(), authBtnW(), 20) && !checking) {
                authType = authType.next();
                discoveredHeader = "";
                return true;
            }
            int settingsW = font.width("Settings");
            if (hit(mx, my, panelX + panelW - 14 - settingsW, panelY + panelH - 19, settingsW, 12)) { onClose(); return true; }

            List<SourceRegistry.SourceInfo> customs = customSources();
            int y = listTop() - scroll;
            for (SourceRegistry.SourceInfo source : customs) {
                if (y >= listTop() - 30 && y < listBottom()) {
                    int x = panelX + 14, w = panelW - 28;
                    if (hit(mx, my, x + w - 34, y + 6, 30, 18)) { SourceRegistry.setEnabled(source.id, !source.enabled); return true; }
                    if (hit(mx, my, x, y, w, 30)) {
                        selectedId = source.id;
                        if (source.providerUrl != null && !source.providerUrl.isBlank()) {
                            urlField.setValue(source.providerUrl);
                            ProviderClient.ProviderAuth existingAuth = ProviderClient.authFromSource(source);
                            authType = existingAuth.type();
                            discoveredHeader = existingAuth.headerName();
                        }
                        return true;
                    }
                }
                y += 34;
            }

            List<SourceRegistry.SourceInfo> builtins = builtinSources();
            int cellW = (panelW - 36) / 2;
            for (int i = 0; i < builtins.size(); i++) {
                int x = panelX + 14 + (i % 2) * (cellW + 8), by = builtinLabelY() + 14 + (i / 2) * 22;
                if (hit(mx, my, x + cellW - 28, by, 28, 16)) { SourceRegistry.setEnabled(builtins.get(i).id, !builtins.get(i).enabled); return true; }
            }
        }
        return super.mouseClicked(designEvent(e), doubleClick);
    }

    private void removeSelected() {
        if (selectedId == null) return;
        SourceRegistry.SourceInfo selected = SourceRegistry.getSource(selectedId);
        if (selected == null || selected.builtIn) return;
        SourceRegistry.removeCustomSource(selectedId);
        selectedId = null;
        ToastManager.showInfo("Source removed");
    }

    // ---- Hosted RimakiSB provider verification ----

    private void startProviderCheck() {
        ProviderClient.ParsedProvider parsed = ProviderClient.parseProviderUrl(urlField.getValue());
        if (parsed == null) {
            statusText = "Enter a valid provider URL, e.g. https://sounds.example.com";
            statusColor = DANGER;
            return;
        }
        SourceRegistry.SourceInfo existing = null;
        for (SourceRegistry.SourceInfo s : SourceRegistry.getAllSources()) {
            if (parsed.host().equalsIgnoreCase(s.urlPattern) || parsed.baseUrl().equalsIgnoreCase(s.providerUrl)) {
                existing = s;
                break;
            }
        }
        ProviderClient.AuthType effectiveType = authType == ProviderClient.AuthType.NONE && !tokenField.getValue().isBlank()
            ? ProviderClient.AuthType.BEARER : authType;
        ProviderClient.ProviderAuth auth = new ProviderClient.ProviderAuth(effectiveType, discoveredHeader, tokenField.getValue());
        if (existing != null && !auth.isConfigured()) {
            statusText = "That provider is already added (enter a token to update auth).";
            statusColor = DANGER;
            return;
        }

        final SourceRegistry.SourceInfo updateTarget = existing;
        checking = true;
        statusText = "Checking provider…";
        statusColor = MUTED;
        int generation = ++checkGeneration;
        CompletableFuture.supplyAsync(() -> ProviderClient.probeProvider(parsed.baseUrl(), auth), ThreadUtil.downloaderExec())
            .whenComplete((result, error) -> Minecraft.getInstance().execute(() -> {
                if (generation != checkGeneration || !checking) return;
                checking = false;
                if (result != null && result.ok()) {
                    String hdr = result.authHeader() == null || result.authHeader().isBlank() ? discoveredHeader : result.authHeader();
                    String wireType = auth.isConfigured() ? auth.type().wireName : result.authType().wireName;
                    if (updateTarget != null) {
                        SourceRegistry.updateHostedProviderAuth(updateTarget.id, wireType, hdr, auth.token());
                        selectedId = updateTarget.id;
                        tokenField.setValue("");
                        statusText = "Updated credentials for \"" + updateTarget.name + "\".";
                        statusColor = GREEN;
                        ToastManager.showSuccess("Provider credentials updated");
                        return;
                    }
                    String displayName = result.name() == null || result.name().isBlank() ? parsed.host() : result.name();
                    String slug = parsed.host().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_").replaceAll("^_|_$", "");
                    if (slug.isBlank()) slug = "provider";
                    String id = slug;
                    for (int n = 2; SourceRegistry.getSource(id) != null; n++) id = slug + "_" + n;
                    SourceRegistry.addHostedProvider(id, displayName, parsed.host(), parsed.baseUrl(), wireType, hdr, auth.token());
                    selectedId = id;
                    scroll = 0;
                    urlField.setValue("");
                    tokenField.setValue("");
                    authType = ProviderClient.AuthType.NONE;
                    discoveredHeader = "";
                    statusText = "Verified RimakiSB provider — added \"" + displayName + "\".";
                    statusColor = GREEN;
                    ToastManager.showSuccess("RimakiSB provider added");
                } else if (result != null && result.status() == ProviderClient.ProbeStatus.AUTH_REQUIRED) {
                    if (result.authType() != ProviderClient.AuthType.NONE) authType = result.authType();
                    if (result.authHeader() != null) discoveredHeader = result.authHeader();
                    statusText = result.message();
                    statusColor = GOLD;
                    if (tokenField != null) tokenField.setFocused(true);
                    ToastManager.showInfo("Authentication required");
                } else if (result != null && result.status() == ProviderClient.ProbeStatus.AUTH_FAILED) {
                    statusText = result.message();
                    statusColor = DANGER;
                    ToastManager.showError("Authentication failed");
                } else {
                    statusText = result != null && result.message() != null && !result.message().isBlank()
                            ? result.message() : "Couldn't reach that host — check the URL and your connection.";
                    statusColor = DANGER;
                    ToastManager.showError("Not a RimakiSB provider");
                }
            }));
    }

    private boolean hit(double x, double y, int rx, int ry, int w, int h) { return x >= rx && y >= ry && x < rx + w && y < ry + h; }
    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (hit(designX(x), designY(y), panelX + 8, listTop(), panelW - 16, listBottom() - listTop())) {
            int contentH = customSources().size() * 34;
            scroll = Math.max(0, Math.min(Math.max(0, contentH - (listBottom() - listTop())), scroll - (int) Math.signum(vertical) * 24));
            return true;
        }
        return super.mouseScrolled(designX(x), designY(y), horizontal, vertical);
    }
    @Override public boolean keyPressed(KeyEvent e) {
        if (e.key() == 256 && checking) {
            checkGeneration++;
            checking = false;
            statusText = "";
            statusColor = MUTED;
            return true;
        }
        boolean fieldFocused = (urlField != null && urlField.isFocused()) || (tokenField != null && tokenField.isFocused());
        if (!checking && fieldFocused && (e.key() == 257 || e.key() == 335)) {
            startProviderCheck();
            return true;
        }
        return super.keyPressed(e);
    }
    @Override public void onClose() { Minecraft.getInstance().setScreenAndShow(parent); }
}
