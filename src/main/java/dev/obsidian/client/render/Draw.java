package dev.obsidian.client.render;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;
import org.joml.Matrix3x2fStack;

/**
 * 2D-Zeichenhelfer fuer das cleane Design.
 * Alle Koordinaten sind normale GUI-Koordinaten (float erlaubt). Gezeichnet wird
 * intern in echter Bildschirmaufloesung mit Kantenglaettung, dadurch sind
 * Rundungen, Schalter und Kreise weich statt treppig.
 *
 * Schnell: Jede Form besteht aus 4 Eck-Texturen (vorberechnet, eingefaerbt) und
 * hoechstens 4 Rechtecken - statt hunderter einzelner Pixelstreifen.
 */
public final class Draw {
    private Draw() {}

    /** Aktueller GUI-Scale (echte Pixel pro GUI-Pixel). */
    public static float scale() {
        double s = Minecraft.getInstance().getWindow().getGuiScale();
        return s <= 0 ? 1f : (float) s;
    }

    private static void begin(GuiGraphics g, float s) {
        Matrix3x2fStack pose = g.pose();
        pose.pushMatrix();
        pose.scale(1f / s, 1f / s);
    }

    private static void end(GuiGraphics g) {
        g.pose().popMatrix();
    }

    private static void shape(GuiGraphics g, float x, float y, float w, float h, float r, int borderPx, int color) {
        if (w <= 0 || h <= 0 || (color >>> 24) == 0) return;
        float s = scale();
        int X = Math.round(x * s), Y = Math.round(y * s);
        int W = Math.round((x + w) * s) - X, H = Math.round((y + h) * s) - Y;
        begin(g, s);
        shapePx(g, X, Y, W, H, r * s, borderPx, color);
        end(g);
    }

    /**
     * Form in echten Pixeln (Pose muss schon auf 1/scale stehen).
     * border = 0: gefuellt, sonst Ring mit dieser Dicke.
     */
    private static void shapePx(GuiGraphics g, int X, int Y, int W, int H, float rf, int b, int color) {
        if (W <= 0 || H <= 0 || (color >>> 24) == 0) return;
        int R = Math.max(0, Math.min(Math.round(rf), Math.min(W, H) / 2));
        if (b > 0 && (W <= b * 2 || H <= b * 2)) b = 0;
        if (R == 0) {
            if (b == 0) {
                g.fill(X, Y, X + W, Y + H, color);
            } else {
                g.fill(X, Y, X + W, Y + b, color);
                g.fill(X, Y + H - b, X + W, Y + H, color);
                g.fill(X, Y + b, X + b, Y + H - b, color);
                g.fill(X + W - b, Y + b, X + W, Y + H - b, color);
            }
            return;
        }
        Identifier tex = RoundTex.get(R, Math.min(b, R));
        int T = R * 2;
        corner(g, tex, X, Y, 0, 0, R, T, color);
        corner(g, tex, X + W - R, Y, R, 0, R, T, color);
        corner(g, tex, X, Y + H - R, 0, R, R, T, color);
        corner(g, tex, X + W - R, Y + H - R, R, R, R, T, color);
        if (b == 0) {
            if (W > 2 * R) {
                g.fill(X + R, Y, X + W - R, Y + R, color);
                g.fill(X + R, Y + H - R, X + W - R, Y + H, color);
            }
            if (H > 2 * R) g.fill(X, Y + R, X + W, Y + H - R, color);
        } else {
            if (W > 2 * R) {
                g.fill(X + R, Y, X + W - R, Y + b, color);
                g.fill(X + R, Y + H - b, X + W - R, Y + H, color);
            }
            if (H > 2 * R) {
                g.fill(X, Y + R, X + b, Y + H - R, color);
                g.fill(X + W - b, Y + R, X + W, Y + H - R, color);
            }
        }
    }

    private static void corner(GuiGraphics g, Identifier tex, int x, int y, int u, int v, int r, int texSize, int color) {
        g.blit(RenderPipelines.GUI_TEXTURED, tex, x, y, (float) u, (float) v, r, r, texSize, texSize, color);
    }

    // ---------------- Grundformen ----------------

    /** Gefuelltes Rechteck mit Radius r (GUI-Pixel), kantengeglaettet. */
    public static void rrect(GuiGraphics g, float x, float y, float w, float h, float r, int color) {
        shape(g, x, y, w, h, r, 0, color);
    }

    /** Nur der Rand (Haarlinie, 1 echter Pixel). */
    public static void outline(GuiGraphics g, float x, float y, float w, float h, float r, int color) {
        shape(g, x, y, w, h, r, 1, color);
    }

    /** Flaeche mit feinem Rand. Rand und Flaeche ueberlappen nicht, also auch halbtransparent sauber. */
    public static void card(GuiGraphics g, float x, float y, float w, float h, float r, int fill, int border) {
        if (w <= 0 || h <= 0) return;
        float s = scale();
        int X = Math.round(x * s), Y = Math.round(y * s);
        int W = Math.round((x + w) * s) - X, H = Math.round((y + h) * s) - Y;
        float R = r * s;
        begin(g, s);
        shapePx(g, X + 1, Y + 1, W - 2, H - 2, Math.max(0f, R - 1f), 0, fill);
        shapePx(g, X, Y, W, H, R, 1, border);
        end(g);
    }

    /** Kreis (Mittelpunkt + Durchmesser). */
    public static void circle(GuiGraphics g, float cx, float cy, float d, int color) {
        rrect(g, cx - d / 2f, cy - d / 2f, d, d, d / 2f, color);
    }

    /**
     * Weicher Schatten/Schein um eine Form, nach aussen auslaufend (ein paar Ringe mit abnehmender Deckkraft).
     */
    public static void shadow(GuiGraphics g, float x, float y, float w, float h, float r, float spread, int color, float strength) {
        if (strength <= 0.005f || spread <= 0) return;
        float s = scale();
        int X = Math.round(x * s), Y = Math.round(y * s);
        int W = Math.round((x + w) * s) - X, H = Math.round((y + h) * s) - Y;
        int layers = Math.max(2, Math.min(6, Math.round(spread / 2.5f)));
        int step = Math.max(1, Math.round(spread * s / layers));
        float R = r * s;
        begin(g, s);
        // Grundflaeche, damit bei versetztem Schatten keine Luecke unter der Form bleibt
        shapePx(g, X, Y, W, H, R, 0, Theme.mulAlpha(color, strength));
        for (int i = 0; i < layers; i++) {
            int grow = (i + 1) * step;
            float t = (i + 0.5f) / layers;
            float a = strength * (1f - t) * (1f - t);
            shapePx(g, X - grow, Y - grow, W + grow * 2, H + grow * 2, R + grow, step, Theme.mulAlpha(color, a));
        }
        end(g);
    }

    /** Duenne Linie in echter Aufloesung (fuer Icons). */
    public static void stroke(GuiGraphics g, float x1, float y1, float x2, float y2, float thick, int color) {
        float s = scale();
        float dx = (x2 - x1) * s, dy = (y2 - y1) * s;
        float len = (float) Math.sqrt(dx * dx + dy * dy);
        if (len < 0.5f || len > 40000f) return;
        int th = Math.max(1, Math.round(thick * s));
        begin(g, s);
        Matrix3x2fStack pose = g.pose();
        pose.pushMatrix();
        pose.translate(x1 * s, y1 * s);
        pose.rotate((float) Math.atan2(dy, dx));
        g.fill(-th / 2, -th / 2, Math.round(len) + (th - th / 2), th - th / 2, color);
        pose.popMatrix();
        end(g);
    }

    /** Haarlinie waagerecht (1 echter Pixel hoch). */
    public static void hairline(GuiGraphics g, float x, float y, float w, int color) {
        float s = scale();
        begin(g, s);
        int X = Math.round(x * s), Y = Math.round(y * s);
        g.fill(X, Y, Math.round((x + w) * s), Y + 1, color);
        end(g);
    }

    /** Akzentlinie mit Farbverlauf, an den Enden weich ausgeblendet (1 echter Pixel). */
    public static void accentLine(GuiGraphics g, float x, float y, float w, int left, int right) {
        float s = scale();
        begin(g, s);
        int X = Math.round(x * s), Y = Math.round(y * s), W = Math.round(w * s);
        int seg = 48;
        for (int i = 0; i < seg; i++) {
            int a = X + W * i / seg, b = X + W * (i + 1) / seg;
            if (b <= a) continue;
            float t = (i + 0.5f) / seg;
            float fade = Math.min(1f, Math.min(t, 1f - t) * 5f);
            g.fill(a, Y, b, Y + 1, Theme.mulAlpha(Theme.lerp(left, right, t), fade));
        }
        end(g);
    }

    // ---------------- Bausteine ----------------

    /**
     * Ovaler Schalter. t = 0 (aus) bis 1 (an), Zwischenwerte fuer die Animation.
     */
    public static void toggle(GuiGraphics g, float x, float y, float w, float h, float t) {
        t = Math.max(0f, Math.min(1f, t));
        rrect(g, x, y, w, h, h / 2f, Theme.lerp(Theme.TRACK_OFF, Theme.ACCENT, t));
        float pad = Math.max(1.5f, h * 0.14f);
        float d = h - pad * 2;
        float kx = x + pad + t * (w - h);
        float ky = y + pad;
        rrect(g, kx, ky, d, d, d / 2f, Theme.lerp(Theme.KNOB_OFF, Theme.KNOB, t));
    }

    /** Alter Aufruf: Standardgroesse, ohne Animation. */
    public static void toggle(GuiGraphics g, int x, int y, boolean on) {
        toggle(g, x, y, 20, 11, on ? 1f : 0f);
    }

    /** Rechteck mit abgerundeten Ecken (Radius 3). */
    public static void round(GuiGraphics g, int x, int y, int w, int h, int color) {
        rrect(g, x, y, w, h, 3f, color);
    }

    /** Abgerundete Flaeche mit feinem Rand (Radius 4). */
    public static void card(GuiGraphics g, int x, int y, int w, int h, int fill, int border) {
        card(g, x, y, w, h, 4f, fill, border);
    }

    /** Pillenform (voll abgerundet). */
    public static void pill(GuiGraphics g, float x, float y, float w, float h, int color) {
        rrect(g, x, y, w, h, h / 2f, color);
    }

    /** Gestrichelter Rahmen. */
    public static void dashed(GuiGraphics g, int x, int y, int w, int h, int color) {
        for (int i = 0; i < w; i += 4) {
            int e = Math.min(i + 2, w);
            g.fill(x + i, y, x + e, y + 1, color);
            g.fill(x + i, y + h - 1, x + e, y + h, color);
        }
        for (int i = 0; i < h; i += 4) {
            int e = Math.min(i + 2, h);
            g.fill(x, y + i, x + 1, y + e, color);
            g.fill(x + w - 1, y + i, x + w, y + e, color);
        }
    }

    /** Waagerechter Farbverlauf. */
    public static void hGradient(GuiGraphics g, int x, int y, int w, int h, int left, int right) {
        for (int i = 0; i < w; i++) {
            g.fill(x + i, y, x + i + 1, y + h, Theme.lerp(left, right, w <= 1 ? 0 : i / (float) (w - 1)));
        }
    }

    // ---------------- Neue Bausteine ----------------

    /**
     * Schieberegler: duenne Spur, gefuellter Teil mit Farbverlauf, runder Knopf.
     * t = Position 0..1, hover/drag 0..1 fuer die Animation.
     */
    public static void slider(GuiGraphics g, float x, float y, float w, float t, float hover, float drag) {
        t = Math.max(0f, Math.min(1f, t));
        float trackH = 4f;
        float ty = y - trackH / 2f;
        pill(g, x, ty, w, trackH, Theme.lerp(Theme.TRACK_OFF, Theme.TRACK_BORDER, hover * 0.6f));
        float fillW = Math.max(trackH, w * t);
        // Farbverlauf Orange → Magenta in wenigen Stuecken, damit es weich aussieht
        int seg = Math.max(1, Math.min(12, Math.round(fillW / 6f)));
        pill(g, x, ty, fillW, trackH, Theme.ACCENT);
        if (fillW > 8f) {
            for (int i = 1; i < seg; i++) {
                float a = x + 2f + (fillW - 4f) * i / seg;
                float b = x + 2f + (fillW - 4f) * (i + 1) / seg;
                float k = (i + 0.5f) / seg * t;
                rrect(g, a, ty, b - a, trackH, 0f, Theme.lerp(Theme.ACCENT, Theme.ACCENT_2, k));
            }
            pill(g, x + fillW - trackH, ty, trackH, trackH, Theme.lerp(Theme.ACCENT, Theme.ACCENT_2, t));
        }
        float d = 9f + 1.5f * Math.max(hover, drag);
        float kx = x + w * t;
        if (drag > 0.01f) circle(g, kx, y, d + 6f, Theme.withAlpha(Theme.ACCENT, 0.18f * drag));
        circle(g, kx, y, d, Theme.KNOB);
        circle(g, kx, y, d - 4f, Theme.lerp(Theme.ACCENT, Theme.ACCENT_2, t));
    }

    /** Fortschritts-/Lebensbalken als Pille. */
    public static void bar(GuiGraphics g, float x, float y, float w, float h, float frac, int color, int background) {
        frac = Math.max(0f, Math.min(1f, frac));
        pill(g, x, y, w, h, background);
        if (frac > 0.001f) pill(g, x, y, Math.max(h, w * frac), h, color);
    }

    /** Farbige Pille mit Text, gibt die Breite zurueck. */
    public static int chip(GuiGraphics g, Font font, float x, float y, String text, int color, float alpha) {
        int w = font.width(text) + 8;
        rrect(g, x, y, w, 11, 5.5f, Theme.withAlpha(color, 0.18f * alpha));
        outline(g, x, y, w, 11, 5.5f, Theme.withAlpha(color, 0.55f * alpha));
        g.drawString(font, text, Math.round(x + 4), Math.round(y + 2), Theme.withAlpha(Theme.lerp(color, Theme.TEXT, 0.35f), alpha), false);
        return w;
    }

    /** Taste als kleine Kappe (z. B. "F6"), gibt die Breite zurueck. */
    public static int keycap(GuiGraphics g, Font font, float x, float y, String text, boolean active) {
        int w = Math.max(14, font.width(text) + 8);
        card(g, x, y, w, 12, 3.5f, active ? Theme.CHIP : Theme.CARD_DARK, active ? Theme.BORDER_HOVER : Theme.PANEL_BORDER);
        hairline(g, x + 2, y + 11, w - 4, Theme.withAlpha(0xFF000000, 0.35f));
        g.drawString(font, text, Math.round(x + (w - font.width(text)) / 2f), Math.round(y + 2), active ? Theme.TEXT : Theme.FAINT, false);
        return w;
    }

    /** Kleiner Richtungspfeil (Winkel in Grad, 0 = nach oben, im Uhrzeigersinn). */
    public static void arrow(GuiGraphics g, float cx, float cy, float angleDeg, float size, int color) {
        double a = Math.toRadians(angleDeg);
        float sin = (float) Math.sin(a), cos = (float) Math.cos(a);
        // Spitze, linke und rechte Ecke, Kerbe
        float[][] pts = { { 0, -size }, { -size * 0.7f, size * 0.75f }, { 0, size * 0.35f }, { size * 0.7f, size * 0.75f } };
        float[][] r = new float[4][2];
        for (int i = 0; i < 4; i++) {
            r[i][0] = cx + pts[i][0] * cos - pts[i][1] * sin;
            r[i][1] = cy + pts[i][0] * sin + pts[i][1] * cos;
        }
        float t = Math.max(1f, size * 0.32f);
        stroke(g, r[0][0], r[0][1], r[1][0], r[1][1], t, color);
        stroke(g, r[1][0], r[1][1], r[2][0], r[2][1], t, color);
        stroke(g, r[2][0], r[2][1], r[3][0], r[3][1], t, color);
        stroke(g, r[3][0], r[3][1], r[0][0], r[0][1], t, color);
        stroke(g, r[0][0], r[0][1], r[2][0], r[2][1], t, color);
    }

    /** Linie beliebiger Richtung (1 GUI-Pixel dick). */
    public static void line(GuiGraphics g, float x1, float y1, float x2, float y2, int color) {
        float dx = x2 - x1;
        float dy = y2 - y1;
        float len = (float) Math.sqrt(dx * dx + dy * dy);
        if (len < 0.5f || len > 20000f) return;
        Matrix3x2fStack pose = g.pose();
        pose.pushMatrix();
        pose.translate(x1, y1);
        pose.rotate((float) Math.atan2(dy, dx));
        g.fill(0, 0, Math.round(len), 1, color);
        pose.popMatrix();
    }
}
