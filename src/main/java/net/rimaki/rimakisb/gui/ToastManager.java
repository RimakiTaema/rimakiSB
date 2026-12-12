package net.rimaki.rimakisb.gui;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/** Small in-game notification stack for download and soundboard feedback. */
public final class ToastManager {
    private static final long LIFETIME_MS = 4_000;
    private static final Deque<Toast> TOASTS = new ArrayDeque<>();

    private ToastManager() {}

    public static void showSuccess(String message) { add(message, 0xFF4ADE80); }
    public static void showError(String message) { add(message, 0xFFF87171); }
    public static void showInfo(String message) { add(message, 0xFF4A9EFF); }

    private static synchronized void add(String message, int color) {
        long now = System.currentTimeMillis();
        prune(now);
        TOASTS.addLast(new Toast(message == null ? "" : message, color, now));
        while (TOASTS.size() > 4) TOASTS.removeFirst();
    }

    public static void render(GuiGraphicsExtractor g, Font font, int screenWidth, int screenHeight) {
        List<Toast> visible;
        synchronized (ToastManager.class) {
            prune(System.currentTimeMillis());
            visible = new ArrayList<>(TOASTS);
        }
        int row = 0;
        for (int i = visible.size() - 1; i >= 0; i--, row++) {
            Toast toast = visible.get(i);
            int w = Math.min(190, Math.max(110, font.width(toast.message) + 22));
            int x = screenWidth - w - 12;
            int y = screenHeight - 12 - (row + 1) * 25;
            g.fill(x, y, x + w, y + 21, 0xF21E1E1E);
            g.fill(x, y, x + 2, y + 21, toast.color);
            g.outline(x, y, w, 21, toast.color);
            g.text(font, net.rimaki.rimakisb.gui.components.PixelFont.of(font.plainSubstrByWidth(toast.message, w - 16)), x + 8, y + 7, 0xFFE0E0E0);
        }
    }

    private static void prune(long now) {
        while (!TOASTS.isEmpty() && now - TOASTS.peekFirst().createdAt > LIFETIME_MS) TOASTS.removeFirst();
    }

    private record Toast(String message, int color, long createdAt) {}
}
