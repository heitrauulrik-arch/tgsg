package dev.obsidian.client.render;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;

import java.util.ArrayList;
import java.util.List;

/**
 * Meldungen oben rechts. Laufen nur ab, wenn kein Menue offen ist,
 * damit keine Meldung ungesehen verschwindet (z. B. waehrend des Ladebildschirms).
 * Gleiche Meldungen kurz hintereinander werden zusammengefasst ("×3") statt gestapelt.
 */
public final class Notifications {
    private static final int SHOW_TICKS = 140;
    private static final int MAX_VISIBLE = 4;
    private static final int H = 30;
    private static final int GAP = 4;
    private static final int MAX_W = 260;

    private static final class Toast {
        final String title;
        final String line;
        final int color;
        int ticks = SHOW_TICKS;
        int age = 0;
        int repeats = 1;
        float y = -1f;

        Toast(String title, String line, int color) {
            this.title = title;
            this.line = line;
            this.color = color;
        }
    }

    private static final List<Toast> TOASTS = new ArrayList<>();
    private static long lastFrame = 0;

    private Notifications() {}

    public static void push(String title, String line, int color) {
        if (title == null) title = "";
        if (line == null) line = "";
        for (Toast t : TOASTS) {
            if (t.title.equals(title) && t.line.equals(line)) {
                t.repeats++;
                t.ticks = SHOW_TICKS;
                return;
            }
        }
        TOASTS.add(new Toast(title, line, color));
        while (TOASTS.size() > 12) TOASTS.remove(0);
    }

    public static void tick(Minecraft mc) {
        if (mc.screen != null) return;
        int n = Math.min(MAX_VISIBLE, TOASTS.size());
        for (int i = 0; i < n; i++) {
            Toast t = TOASTS.get(i);
            t.ticks--;
            t.age++;
        }
        TOASTS.removeIf(t -> t.ticks <= 0);
    }

    /** Hoehe, die die Meldungen oben rechts gerade belegen. */
    public static int occupiedHeight() {
        int n = Math.min(MAX_VISIBLE, TOASTS.size());
        return n == 0 ? 0 : n * (H + GAP) + 4;
    }

    public static void render(Minecraft mc, GuiGraphics g) {
        long now = System.nanoTime();
        float dt = lastFrame == 0 ? 0f : Math.min(0.1f, (now - lastFrame) / 1_000_000_000f);
        lastFrame = now;

        Font font = mc.font;
        int n = Math.min(MAX_VISIBLE, TOASTS.size());
        int targetY = 8;
        for (int i = 0; i < n; i++) {
            Toast t = TOASTS.get(i);
            if (t.y < 0) t.y = targetY;
            t.y += (targetY - t.y) * Math.min(1f, dt * 14f);
            int y = Math.round(t.y);

            String title = t.repeats > 1 ? t.title + "  ×" + t.repeats : t.title;
            String line = font.plainSubstrByWidth(t.line, MAX_W - 24);
            title = font.plainSubstrByWidth(title, MAX_W - 24);
            int w = Math.max(font.width(title), font.width(line)) + 24;
            float in = Math.min(1f, t.age / 5f);
            float out = Math.min(1f, t.ticks / 10f);
            float a = Math.min(in, out);
            float ease = 1f - (1f - in) * (1f - in);
            int slide = Math.round((1f - ease) * 34);
            int x = g.guiWidth() - w - 8 + slide;

            Draw.shadow(g, x, y + 2, w, H, 7f, 6f, 0xFF000000, 0.35f * a);
            Draw.card(g, x, y, w, H, 7f, Theme.withAlpha(Theme.CARD_DARK, 0.96f * a), Theme.withAlpha(Theme.lerp(Theme.PANEL_BORDER, t.color, 0.55f), a));
            Draw.pill(g, x + 5, y + 6, 3, H - 12, Theme.withAlpha(t.color, a));
            g.drawString(font, title, x + 14, y + 6, Theme.withAlpha(t.color, a), false);
            g.drawString(font, line, x + 14, y + 17, Theme.withAlpha(Theme.MUTED, a), false);
            // Fortschrittsbalken
            float frac = t.ticks / (float) SHOW_TICKS;
            Draw.pill(g, x + 14, y + H - 3.5f, (w - 22) * frac, 1.5f, Theme.withAlpha(t.color, 0.45f * a));
            targetY += H + GAP;
        }
    }
}
