package net.rimaki.rimakisb.config;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.rimaki.rimakisb.downloader.SourceRegistry;
import net.rimaki.rimakisb.gui.ToastManager;
import net.rimaki.rimakisb.gui.components.PixelFont;
import net.rimaki.rimakisb.util.ThreadUtil;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;

/**
 * Hosted RimakiSB sound provider management, shown from Settings > Library.
 *
 * <p>Adding a provider is gated on a live check: the pasted base URL must serve a
 * RimakiSB provider manifest, otherwise the source is rejected. A provider is any
 * HTTP(S) host that answers one of these paths with a RimakiSB manifest, e.g.
 * {@code GET <base>/rimakisb/manifest.json} returning
 * {@code {"rimakisb":true,"provider":"rimakisb","name":"My Sounds","version":"1.0"}}
 * (also tried: {@code /.well-known/rimakisb} and {@code /rimakisb.json}).
 * Only verified providers are registered, keyed by host so pasted links from
 * that host are recognised in Add Sound.</p>
 */
public final class SourceSettingsScreen extends Screen {
    private static final int PANEL = 0xF21E1E1E, CARD = 0xFF2D2D2D, HOVER = 0xFF3A3A3A, INPUT = 0xFF252525;
    private static final int BORDER = 0xFF333333, BORDER_STRONG = 0xFF3F3F3F;
    private static final int TEXT = 0xFFE0E0E0, MUTED = 0xFF9A9A9A, BLUE = 0xFF4A9EFF, ON_ACCENT = 0xFF0B1220;
    private static final int DANGER = 0xFFF87171, GREEN = 0xFF4ADE80, DISABLED = 0xFF777777;
    private static final HttpClient PROVIDER_HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();
    private static final String[] MANIFEST_PATHS = {"/rimakisb/manifest.json", "/.well-known/rimakisb", "/rimakisb.json"};

    private final Screen parent;
    private int panelX, panelY, panelW, panelH, scroll;
    private EditBox urlField;
    private String urlText = "";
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
    private int urlRowY() { return panelY + 42; }
    private int addBtnX() { return panelX + panelW - 14 - 70 - 8 - 92; }
    private int removeBtnX() { return panelX + panelW - 14 - 70; }
    private int urlFieldW() { return addBtnX() - 8 - (panelX + 14); }
    private int listTop() { return panelY + 98; }
    private int footerTop() { return panelY + panelH - 24; }
    private int builtinLabelY() { return footerTop() - 84; }
    private int listBottom() { return builtinLabelY() - 8; }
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
        urlField = new EditBox(font, panelX + 14, urlRowY(), urlFieldW(), 24, Component.literal("Provider URL"));
        urlField.setMaxLength(300);
        urlField.setHint(Component.literal("https://sounds.example.com"));
        urlField.setValue(urlText);
        urlField.setResponder(v -> {
            urlText = v;
            if (statusColor == DANGER) { statusText = ""; statusColor = MUTED; }
        });
        addRenderableWidget(urlField);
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
        drawButton(g, addBtnX(), urlRowY(), 92, 24, checking ? "Checking…" : "Add source", mx, my, true, !checking);
        SourceRegistry.SourceInfo selected = selectedId == null ? null : SourceRegistry.getSource(selectedId);
        boolean canRemove = selected != null && !selected.builtIn;
        drawButton(g, removeBtnX(), urlRowY(), 70, 24, "Remove", mx, my, false, canRemove);

        // Status line: checking bar (moving blue segment), error/success, or idle helper.
        if (checking) {
            g.text(font, PixelFont.of("Checking provider…"), panelX + 14, panelY + 70, MUTED);
            int bw = urlFieldW(), bx = panelX + 14, by = panelY + 82, segW = bw * 3 / 10;
            g.fill(bx, by, bx + bw, by + 5, INPUT); g.outline(bx, by, bw, 5, BORDER);
            double phase = (System.currentTimeMillis() % 1800) / 1800.0, tri = phase < 0.5 ? phase * 2 : 2 - phase * 2;
            int fx = bx + (int) (tri * (bw - segW)); g.fill(fx, by, fx + segW, by + 5, BLUE);
        } else if (statusText.isBlank()) {
            g.text(font, PixelFont.of("Only verified RimakiSB sound providers can be added."), panelX + 14, panelY + 72, MUTED);
        } else {
            g.text(font, PixelFont.of(font.plainSubstrByWidth(statusText, panelW - 28)), panelX + 14, panelY + 72, statusColor);
        }
        g.horizontalLine(panelX + 14, panelX + panelW - 14, panelY + 92, BORDER);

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
                if (source.providerUrl != null && !source.providerUrl.isBlank())
                    g.text(font, PixelFont.of("✓ RimakiSB provider"), x + w - 118, y + 9, GREEN);
                else
                    g.text(font, PixelFont.of("Custom"), x + w - 118, y + 9, BLUE);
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
            if (hit(mx, my, addBtnX(), urlRowY(), 92, 24)) { if (!checking) startProviderCheck(); return true; }
            if (hit(mx, my, removeBtnX(), urlRowY(), 70, 24)) { removeSelected(); return true; }
            int settingsW = font.width("Settings");
            if (hit(mx, my, panelX + panelW - 14 - settingsW, panelY + panelH - 19, settingsW, 12)) { onClose(); return true; }

            List<SourceRegistry.SourceInfo> customs = customSources();
            int y = listTop() - scroll;
            for (SourceRegistry.SourceInfo source : customs) {
                if (y >= listTop() - 30 && y < listBottom()) {
                    int x = panelX + 14, w = panelW - 28;
                    if (hit(mx, my, x + w - 34, y + 6, 30, 18)) { SourceRegistry.setEnabled(source.id, !source.enabled); return true; }
                    if (hit(mx, my, x, y, w, 30)) { selectedId = source.id; return true; }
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
        ParsedProvider parsed = parseProviderUrl(urlField.getValue());
        if (parsed == null) {
            statusText = "Enter a valid provider URL, e.g. https://sounds.example.com";
            statusColor = DANGER;
            return;
        }
        for (SourceRegistry.SourceInfo s : SourceRegistry.getAllSources()) {
            if (parsed.host().equalsIgnoreCase(s.urlPattern) || parsed.baseUrl().equalsIgnoreCase(s.providerUrl)) {
                statusText = "That provider is already added.";
                statusColor = DANGER;
                return;
            }
        }
        checking = true;
        statusText = "Checking provider…";
        statusColor = MUTED;
        int generation = ++checkGeneration;
        CompletableFuture.supplyAsync(() -> probeProvider(parsed.baseUrl()), ThreadUtil.downloaderExec())
            .whenComplete((result, error) -> Minecraft.getInstance().execute(() -> {
                if (generation != checkGeneration || !checking) return;
                checking = false;
                if (result != null && result.ok()) {
                    String displayName = result.name() == null || result.name().isBlank() ? parsed.host() : result.name();
                    String slug = parsed.host().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_").replaceAll("^_|_$", "");
                    if (slug.isBlank()) slug = "provider";
                    String id = slug;
                    for (int n = 2; SourceRegistry.getSource(id) != null; n++) id = slug + "_" + n;
                    SourceRegistry.addHostedProvider(id, displayName, parsed.host(), parsed.baseUrl());
                    selectedId = id;
                    scroll = 0;
                    urlField.setValue("");
                    statusText = "Verified RimakiSB provider — added \"" + displayName + "\".";
                    statusColor = GREEN;
                    ToastManager.showSuccess("RimakiSB provider added");
                } else {
                    statusText = result != null && result.message() != null && !result.message().isBlank()
                            ? result.message() : "Couldn't reach that host — check the URL and your connection.";
                    statusColor = DANGER;
                    ToastManager.showError("Not a RimakiSB provider");
                }
            }));
    }

    private record ParsedProvider(String baseUrl, String host) {}
    private record ProviderCheck(boolean ok, String name, String message) {}

    private static ParsedProvider parseProviderUrl(String raw) {
        if (raw == null) return null;
        String candidate = raw.trim();
        if (candidate.isBlank() || candidate.contains(" ") || candidate.contains("\t")) return null;
        if (!candidate.contains("://")) candidate = "https://" + candidate;
        try {
            URI uri = new URI(candidate);
            String scheme = uri.getScheme(), host = uri.getHost();
            if (host == null || scheme == null || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))) return null;
            String path = uri.getRawPath() == null ? "" : uri.getRawPath();
            while (path.endsWith("/")) path = path.substring(0, path.length() - 1);
            String base = scheme.toLowerCase(Locale.ROOT) + "://" + uri.getAuthority() + path;
            return new ParsedProvider(base, host.toLowerCase(Locale.ROOT));
        } catch (Exception e) {
            return null;
        }
    }

    /** Probes the provider manifest endpoints; ok only when a RimakiSB manifest marker is served. */
    private static ProviderCheck probeProvider(String baseUrl) {
        boolean reached = false;
        for (String path : MANIFEST_PATHS) {
            try {
                HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + path))
                        .timeout(Duration.ofSeconds(4))
                        .header("Accept", "application/json")
                        .header("User-Agent", "RimakiSB/1.0 (provider check)")
                        .GET().build();
                HttpResponse<String> response = PROVIDER_HTTP.send(request, HttpResponse.BodyHandlers.ofString());
                reached = true;
                if (response.statusCode() == 200) {
                    String name = manifestProviderName(response.body());
                    if (name != null) return new ProviderCheck(true, name, "");
                }
            } catch (Exception ignored) {}
        }
        return reached
                ? new ProviderCheck(false, null, "Not a RimakiSB sound provider — no RimakiSB manifest found at that URL.")
                : new ProviderCheck(false, null, "Couldn't reach that host — check the URL and your connection.");
    }

    /** Returns the manifest's provider name ("" if anonymous) when the body is a RimakiSB manifest, else null. */
    private static String manifestProviderName(String body) {
        try {
            JsonObject obj = JsonParser.parseString(body).getAsJsonObject();
            boolean marker = obj.has("rimakisb") && obj.get("rimakisb").isJsonPrimitive()
                    && obj.getAsJsonPrimitive("rimakisb").isBoolean() && obj.getAsJsonPrimitive("rimakisb").getAsBoolean()
                    || stringField(obj, "provider").equalsIgnoreCase("rimakisb")
                    || stringField(obj, "type").equalsIgnoreCase("rimakisb-sound-provider")
                    || stringField(obj, "app").equalsIgnoreCase("rimakisb");
            if (!marker) return null;
            String name = stringField(obj, "name").trim();
            return name.length() > 48 ? name.substring(0, 48) : name;
        } catch (Exception e) {
            return null;
        }
    }

    private static String stringField(JsonObject obj, String key) {
        return obj.has(key) && obj.get(key).isJsonPrimitive() && obj.getAsJsonPrimitive(key).isString()
                ? obj.getAsJsonPrimitive(key).getAsString() : "";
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
        if (!checking && urlField != null && urlField.isFocused() && (e.key() == 257 || e.key() == 335)) {
            startProviderCheck();
            return true;
        }
        return super.keyPressed(e);
    }
    @Override public void onClose() { Minecraft.getInstance().setScreenAndShow(parent); }
}
