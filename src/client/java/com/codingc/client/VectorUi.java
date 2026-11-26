package com.codingc.client;

import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * Crisp vector-style UI drawing helpers (rounded rects, pills, vector icons, scrollbars)
 * for the Coding C IDE in Minecraft 26.3.
 */
public final class VectorUi {
    private VectorUi() {
    }

    public static void fillRoundedRect(GuiGraphicsExtractor g, int x, int y, int w, int h, int r, int color) {
        if (w <= 0 || h <= 0) return;
        r = Math.max(0, Math.min(r, Math.min(w / 2, h / 2)));
        if (r == 0) {
            g.fill(x, y, x + w, y + h, color);
            return;
        }
        // Center body
        g.fill(x, y + r, x + w, y + h - r, color);
        // Top & bottom rounded caps
        for (int i = 0; i < r; i++) {
            int dy = r - i;
            int dx = (int) Math.floor(r - Math.sqrt((double) r * r - (double) dy * dy));
            g.fill(x + dx, y + i, x + w - dx, y + i + 1, color);
            g.fill(x + dx, y + h - 1 - i, x + w - dx, y + h - i, color);
        }
    }

    public static void drawRoundedOutline(GuiGraphicsExtractor g, int x, int y, int w, int h, int r, int color) {
        if (w <= 1 || h <= 1) return;
        r = Math.max(0, Math.min(r, Math.min(w / 2, h / 2)));
        // Straight edges
        g.fill(x + r, y, x + w - r, y + 1, color);
        g.fill(x + r, y + h - 1, x + w - r, y + h, color);
        g.fill(x, y + r, x + 1, y + h - r, color);
        g.fill(x + w - 1, y + r, x + w, y + h - r, color);
        // Rounded corners
        for (int i = 0; i < r; i++) {
            int dy = r - i;
            int dx = (int) Math.floor(r - Math.sqrt((double) r * r - (double) dy * dy));
            g.fill(x + dx, y + i, x + dx + 1, y + i + 1, color);
            g.fill(x + w - 1 - dx, y + i, x + w - dx, y + i + 1, color);
            g.fill(x + dx, y + h - 1 - i, x + dx + 1, y + h - i, color);
            g.fill(x + w - 1 - dx, y + h - 1 - i, x + w - dx, y + h - i, color);
        }
    }

    public static void fillCard(GuiGraphicsExtractor g, int x, int y, int w, int h, int r, int bg, int border) {
        fillRoundedRect(g, x, y, w, h, r, bg);
        drawRoundedOutline(g, x, y, w, h, r, border);
    }

    public static void drawPlayIcon(GuiGraphicsExtractor g, int x, int y, int color) {
        // 7x7 right-pointing vector triangle
        g.fill(x, y, x + 2, y + 7, color);
        g.fill(x + 2, y + 1, x + 4, y + 6, color);
        g.fill(x + 4, y + 2, x + 6, y + 5, color);
        g.fill(x + 6, y + 3, x + 7, y + 4, color);
    }

    public static void drawCheckIcon(GuiGraphicsExtractor g, int x, int y, int color) {
        // Crisp 8x7 checkmark
        g.fill(x, y + 4, x + 1, y + 5, color);
        g.fill(x + 1, y + 5, x + 2, y + 6, color);
        g.fill(x + 2, y + 6, x + 3, y + 7, color);
        g.fill(x + 3, y + 5, x + 4, y + 6, color);
        g.fill(x + 4, y + 4, x + 5, y + 5, color);
        g.fill(x + 5, y + 3, x + 6, y + 4, color);
        g.fill(x + 6, y + 2, x + 7, y + 3, color);
        g.fill(x + 7, y + 1, x + 8, y + 2, color);
    }

    public static void drawPlusIcon(GuiGraphicsExtractor g, int x, int y, int color) {
        g.fill(x + 3, y, x + 4, y + 7, color);
        g.fill(x, y + 3, x + 7, y + 4, color);
    }

    public static void drawSaveIcon(GuiGraphicsExtractor g, int x, int y, int color) {
        // Minimal 8x8 disk icon
        g.fill(x, y, x + 7, y + 1, color);
        g.fill(x, y, x + 1, y + 8, color);
        g.fill(x + 7, y + 1, x + 8, y + 8, color);
        g.fill(x, y + 7, x + 8, y + 8, color);
        g.fill(x + 2, y + 1, x + 6, y + 3, color);
        g.fill(x + 2, y + 5, x + 6, y + 7, color);
    }

    public static void drawTrashIcon(GuiGraphicsExtractor g, int x, int y, int color) {
        g.fill(x + 2, y, x + 5, y + 1, color);
        g.fill(x, y + 1, x + 7, y + 2, color);
        g.fill(x + 1, y + 2, x + 2, y + 8, color);
        g.fill(x + 5, y + 2, x + 6, y + 8, color);
        g.fill(x + 1, y + 7, x + 6, y + 8, color);
        g.fill(x + 3, y + 3, x + 4, y + 6, color);
    }

    public static void drawCloseIcon(GuiGraphicsExtractor g, int x, int y, int color) {
        for (int i = 0; i < 7; i++) {
            g.fill(x + i, y + i, x + i + 1, y + i + 1, color);
            g.fill(x + 6 - i, y + i, x + 7 - i, y + i + 1, color);
        }
    }

    public static void drawFileBadge(GuiGraphicsExtractor g, int x, int y, int accentColor) {
        g.fill(x, y + 1, x + 6, y + 8, accentColor);
        g.fill(x + 1, y + 2, x + 5, y + 7, 0xFF1A1D24);
        g.fill(x + 2, y + 3, x + 4, y + 4, accentColor);
        g.fill(x + 2, y + 5, x + 4, y + 6, accentColor);
    }

    public static void drawScrollbar(
            GuiGraphicsExtractor g,
            int x,
            int y,
            int w,
            int h,
            int totalItems,
            int visibleItems,
            int scrollOffset
    ) {
        if (totalItems <= visibleItems || h <= 8) return;
        g.fill(x, y, x + w, y + h, 0x33FFFFFF);
        int thumbH = Math.max(16, (int) ((double) visibleItems / totalItems * h));
        int maxScroll = Math.max(1, totalItems - visibleItems);
        int thumbY = y + (int) ((double) scrollOffset / maxScroll * (h - thumbH));
        fillRoundedRect(g, x, thumbY, w, thumbH, 2, 0x887C8798);
    }
}
