package dev.obsidian.client.gui;

import dev.obsidian.client.ObsidianClient;
import dev.obsidian.client.module.Module;
import dev.obsidian.client.render.Draw;
import dev.obsidian.client.render.Theme;
import dev.obsidian.client.setting.ActionSetting;
import dev.obsidian.client.setting.BoolSetting;
import dev.obsidian.client.setting.ColorToggleSetting;
import dev.obsidian.client.setting.HintSetting;
import dev.obsidian.client.setting.InfoSetting;
import dev.obsidian.client.setting.IntSetting;
import dev.obsidian.client.setting.ModeSetting;
import dev.obsidian.client.setting.Section;
import dev.obsidian.client.setting.Setting;
import dev.obsidian.client.setting.StringSetting;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import org.joml.Matrix3x2fStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Das Obsidian-GUI: 6 Kaestchen in der Mitte, Klick oeffnet die Einstellungen,
 * Rechtsklick schaltet ein Modul direkt an/aus. Alles weich gerundet und
 * kantengeglaettet, Schalter, Regler, Hover und Seitenwechsel sind animiert.
 */
public class ObsidianScreen extends Screen {
    private static final int PAD = 14;
    private static final int GAP = 7;
    private static final int TILE_H = 86;
    private static final int ROW_H = 16;
    private static final int SLIDER_ROW_H = 27;
    private static final int MODE_ROW_H = 32;
    private static final int HEADER_H = 22 + 14;
    private static final int DETAIL_TOP = 34;
    private static final int FOOTER_H = 14;

    private static final float R_PANEL = 9f;
    private static final float R_CARD = 7f;
    private static final float R_SMALL = 5f;

    private static final float TOGGLE_W = 20f, TOGGLE_H = 11f;

    /** Klickflaeche. slider != null: Schieberegler zwischen sx und sx+sw. */
    private record Hit(int x, int y, int w, int h, Runnable action, Runnable rightAction, boolean clipped,
                       IntSetting slider, float sx, float sw) {
        boolean contains(double mx, double my) {
            return mx >= x && mx < x + w && my >= y && my < y + h;
        }
    }

    /** Schluessel fuer Animationswerte: Objekt + Art. */
    private record Key(Object o, int kind) {}

    private static final int K_ON = 0, K_HOVER = 1, K_SLIDE = 2, K_DRAG = 3, K_PAGE = 4;
    private static final Object BACK = new Object();
    private static final Object PANEL = new Object();
    private static final Object RESET = new Object();
    private static final Object SCROLL = new Object();

    private final List<Hit> hits = new ArrayList<>();
    private final Map<Key, Float> anims = new HashMap<>();
    private Module detail = null;
    private double scroll = 0;
    private double scrollTarget = 0;
    private int maxScroll = 0;
    private int clipTop = 0, clipBottom = 0;
    private boolean clipping = false;

    private IntSetting dragging = null;
    /** Textfeld, in das gerade getippt wird (oder null). */
    private StringSetting editing = null;
    /** Welches Textfeld war beim letzten Klick offen? (erneuter Klick darauf schliesst es) */
    private StringSetting editingBeforeClick = null;
    private float dragX = 0, dragW = 1;
    private long resetArmedUntil = 0;

    private long lastNanos = 0;
    private float dt = 0f;
    private float openT = 0f;
    private float pageT = 1f;
    private float panelH = -1f;

    public ObsidianScreen() {
        super(Component.literal("Obsidian Client"));
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        if (detail != null) {
            openPage(null);
        } else {
            super.onClose();
        }
    }

    @Override
    public void removed() {
        ObsidianClient.saveConfig();
        super.removed();
    }

    private void openPage(Module m) {
        detail = m;
        scroll = 0;
        scrollTarget = 0;
        dragging = null;
        editing = null;
        resetArmedUntil = 0;
        pageT = 0f;
    }

    // ---------------- Animation ----------------

    private void tickTime() {
        long now = System.nanoTime();
        dt = lastNanos == 0 ? 0f : Math.min(0.1f, (now - lastNanos) / 1_000_000_000f);
        lastNanos = now;
        openT = Math.min(1f, openT + dt / 0.14f);
        pageT = Math.min(1f, pageT + dt / 0.16f);
        scroll += (scrollTarget - scroll) * Math.min(1f, dt * 18f);
        if (Math.abs(scrollTarget - scroll) < 0.25) scroll = scrollTarget;
    }

    /** Laeuft linear mit "speed" pro Sekunde auf das Ziel zu; beim ersten Mal sofort am Ziel. */
    private float approach(Object o, int kind, float target, float speed) {
        Key k = new Key(o, kind);
        Float cur = anims.get(k);
        float c = cur == null ? target : cur;
        float step = dt * speed;
        c += Math.max(-step, Math.min(step, target - c));
        anims.put(k, c);
        return c;
    }

    /** Weiches Nachziehen (exponentiell), z. B. fuer Positionen. */
    private float smooth(Object o, int kind, float target, float rate) {
        Key k = new Key(o, kind);
        Float cur = anims.get(k);
        float c = cur == null ? target : cur;
        c += (target - c) * Math.min(1f, dt * rate);
        if (Math.abs(target - c) < 0.01f) c = target;
        anims.put(k, c);
        return c;
    }

    private static float ease(float t) {
        t = Math.max(0f, Math.min(1f, t));
        return t * t * (3f - 2f * t);
    }

    private static float easeOut(float t) {
        t = Math.max(0f, Math.min(1f, t));
        return 1f - (1f - t) * (1f - t) * (1f - t);
    }

    private float onAnim(Object o, boolean on) {
        return ease(approach(o, K_ON, on ? 1f : 0f, 11f));
    }

    private float hoverAnim(Object o, boolean hover) {
        return ease(approach(o, K_HOVER, hover ? 1f : 0f, 16f));
    }

    private static boolean inside(int mx, int my, float x, float y, float w, float h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    // ---------------- Rahmen ----------------

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float delta) {
        float e = easeOut(openT);
        g.fill(0, 0, width, height, Theme.mulAlpha(Theme.OVERLAY, e));
    }

    private void addHit(int x, int y, int w, int h, Runnable action) {
        addHit(x, y, w, h, action, null);
    }

    private void addHit(int x, int y, int w, int h, Runnable action, Runnable right) {
        if (clipping && (y + h < clipTop || y > clipBottom)) return;
        hits.add(new Hit(x, y, w, h, action, right, clipping, null, 0, 0));
    }

    private void addSlider(int x, int y, int w, int h, IntSetting s, float sx, float sw) {
        if (clipping && (y + h < clipTop || y > clipBottom)) return;
        hits.add(new Hit(x, y, w, h, null, null, clipping, s, sx, sw));
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
        tickTime();
        super.render(g, mouseX, mouseY, delta);
        hits.clear();

        if (dragging != null) dragging.setFraction((mouseX - dragX) / dragW);

        int pw = Math.min(476, width - 16);
        int inner = pw - PAD * 2;
        int contentH = detail == null ? gridHeight() : detailHeight(inner);
        int targetH = Math.min(PAD + HEADER_H + contentH + PAD + (detail == null ? FOOTER_H : 0), height - 16);
        if (panelH < 0) panelH = targetH;
        panelH = smooth(PANEL, K_SLIDE, targetH, 26f);
        int ph = Math.round(panelH);
        int px = (width - pw) / 2;
        int py = Math.max(8, (height - ph) / 2);

        // Oeffnen: leicht reinzoomen
        float e = easeOut(openT);
        float k = 0.965f + 0.035f * e;
        Matrix3x2fStack pose = g.pose();
        pose.pushMatrix();
        float cx = px + pw / 2f, cy = py + ph / 2f;
        pose.translate(cx, cy);
        pose.scale(k, k);
        pose.translate(-cx, -cy - (1f - e) * 4f);

        Draw.shadow(g, px, py + 3, pw, ph, R_PANEL, 18f, Theme.lerp(Theme.SHADOW, Theme.ACCENT_2, 0.14f), 0.6f);
        Draw.card(g, px, py, pw, ph, R_PANEL, Theme.PANEL, Theme.PANEL_BORDER);
        Draw.accentLine(g, px + R_PANEL, py, pw - R_PANEL * 2, Theme.ACCENT, Theme.ACCENT_2);

        drawHeader(g, px, py, pw, mouseX, mouseY);
        int top = py + PAD + HEADER_H;
        int footer = detail == null ? FOOTER_H : 0;
        int visible = ph - PAD - HEADER_H - PAD - footer;
        int targetVisible = targetH - PAD - HEADER_H - PAD - footer;
        maxScroll = Math.max(0, contentH - targetVisible);
        scrollTarget = Math.max(0, Math.min(scrollTarget, maxScroll));
        scroll = Math.max(0, Math.min(scroll, maxScroll));

        clipTop = top - 4;
        clipBottom = top + visible + 4;
        clipping = true;
        g.enableScissor(px + 1, clipTop, px + pw - 1, Math.min(py + ph - 2, clipBottom));
        // Seitenwechsel: kurz von rechts hereingleiten
        float pe = easeOut(pageT);
        int slideX = Math.round((1f - pe) * 10f);
        if (detail == null) {
            drawGrid(g, px + PAD + slideX, top, inner, mouseX, mouseY);
        } else {
            drawDetail(g, px + PAD + slideX, top - (int) Math.round(scroll), inner, mouseX, mouseY);
        }
        g.disableScissor();
        clipping = false;

        if (detail == null) {
            String hint = "Klick: Einstellungen   ·   Rechtsklick: an/aus";
            g.drawString(font, hint, px + (pw - font.width(hint)) / 2, py + ph - PAD - 6, Theme.FAINT, false);
        }

        if (detail != null && maxScroll > 0) {
            int barH = Math.max(18, visible * visible / Math.max(1, contentH));
            int barY = top + (int) ((visible - barH) * (scroll / maxScroll));
            float hb = hoverAnim(SCROLL, inside(mouseX, mouseY, px + pw - 10, top, 10, visible));
            Draw.pill(g, px + pw - 6.5f, barY, 3f, barH, Theme.withAlpha(Theme.ACCENT, 0.45f + 0.35f * hb));
        }
        pose.popMatrix();
    }

    // ---------------- Kopfzeile ----------------

    private void drawHeader(GuiGraphics g, int px, int py, int pw, int mx, int my) {
        Font f = font;
        int x = px + PAD;
        int y = py + PAD;
        Draw.card(g, x, y, 22, 22, R_SMALL + 1, 0xFF1A1426, 0xFF3A2F4D);
        drawShard(g, x + 11, y + 4);

        g.drawString(f, "Obsidian", x + 30, y + 3, Theme.TEXT, false);
        g.drawString(f, "Client", x + 30 + f.width("Obsidian "), y + 3, Theme.ACCENT, false);
        int active = 0;
        for (Module m : ObsidianClient.MODULES) if (m.isEnabled()) active++;
        g.drawString(f, "v" + ObsidianClient.VERSION + " · 1.21.11 · " + active + "/6 aktiv", x + 30, y + 13, Theme.FAINT, false);

        String hint = "zum Öffnen";
        KeyMapping open = ObsidianClient.openKey();
        String key = open != null ? open.getTranslatedKeyMessage().getString() : "Rechte Shift";
        int hx = px + pw - PAD - f.width(hint);
        g.drawString(f, hint, hx, y + 7, Theme.FAINT, false);
        int kw = f.width(key) + 10;
        Draw.card(g, hx - kw - 6, y + 3, kw, 14, 4f, Theme.CARD, Theme.PANEL_BORDER);
        g.drawString(f, key, hx - kw - 1, y + 6, Theme.TEXT, false);

        Draw.hairline(g, px + PAD, y + 22 + 7, pw - PAD * 2, Theme.withAlpha(Theme.PANEL_BORDER, 0.9f));
    }

    private void drawShard(GuiGraphics g, float cx, float top) {
        float t = 1.1f;
        int c2 = Theme.ACCENT_2, c1 = Theme.ACCENT;
        Draw.stroke(g, cx, top, cx + 6, top + 5, t, c2);
        Draw.stroke(g, cx + 6, top + 5, cx + 4, top + 14, t, c2);
        Draw.stroke(g, cx + 4, top + 14, cx - 4, top + 14, t, c2);
        Draw.stroke(g, cx - 4, top + 14, cx - 6, top + 5, t, c2);
        Draw.stroke(g, cx - 6, top + 5, cx, top, t, c2);
        Draw.stroke(g, cx, top, cx - 1, top + 8, 0.8f, c1);
        Draw.stroke(g, cx - 1, top + 8, cx + 1, top + 14, 0.8f, c1);
        Draw.stroke(g, cx - 6, top + 5, cx - 1, top + 8, 0.8f, c1);
        Draw.stroke(g, cx - 1, top + 8, cx + 6, top + 5, 0.8f, c1);
    }

    // ---------------- Uebersicht ----------------

    private int gridHeight() {
        return TILE_H * 2 + GAP;
    }

    private void drawGrid(GuiGraphics g, int x, int y, int w, int mx, int my) {
        int tw = (w - GAP * 2) / 3;
        List<Module> modules = ObsidianClient.MODULES;
        for (int i = 0; i < modules.size() && i < 6; i++) {
            int tx = x + (i % 3) * (tw + GAP);
            int ty = y + (i / 3) * (TILE_H + GAP);
            drawTile(g, modules.get(i), tx, ty, tw, mx, my);
        }
    }

    private void drawTile(GuiGraphics g, Module m, int x, int y, int w, int mx, int my) {
        float hT = hoverAnim(m, inside(mx, my, x, y, w, TILE_H));
        float onT = onAnim(m, m.isEnabled());
        float lift = hT * 1.5f;
        float yy = y - lift;

        Draw.shadow(g, x, yy + 2, w, TILE_H, R_CARD, 6f, Theme.ACCENT, 0.22f * onT + 0.08f * hT);
        int fill = Theme.lerp(Theme.CARD, Theme.CARD_HOVER, hT);
        int border = Theme.lerp(Theme.lerp(Theme.PANEL_BORDER, Theme.BORDER_HOVER, hT), Theme.ACCENT, onT * 0.85f);
        Draw.card(g, x, yy, w, TILE_H, R_CARD, fill, border);
        if (onT > 0.01f) Draw.accentLine(g, x + R_CARD, yy, w - R_CARD * 2, Theme.withAlpha(Theme.ACCENT, onT), Theme.withAlpha(Theme.ACCENT_2, onT));

        // Icon-Chip
        int chip = Theme.lerp(Theme.CHIP, 0xFF2B1B22, onT);
        Draw.rrect(g, x + 8, yy + 8, 20, 20, R_SMALL, chip);
        drawIcon(g, m.icon, x + 9, yy + 9);

        // Schalter direkt auf der Kachel
        float tx = x + w - 8 - TOGGLE_W, ty = yy + 12.5f;
        Draw.toggle(g, tx, ty, TOGGLE_W, TOGGLE_H, onT);
        addHit((int) tx - 3, (int) ty - 3, (int) TOGGLE_W + 6, (int) TOGGLE_H + 6, () -> toggleModule(m), () -> toggleModule(m));

        int iy = Math.round(yy);
        g.drawString(font, m.name, x + 9, iy + 35, Theme.TEXT, false);
        List<String> lines = wrap(m.description, w - 18, 2);
        for (int i = 0; i < lines.size(); i++) {
            g.drawString(font, lines.get(i), x + 9, iy + 47 + i * 10, Theme.MUTED, false);
        }

        // Fusszeile: Live-Status + Taste
        Draw.hairline(g, x + 8, iy + TILE_H - 17, w - 16, Theme.withAlpha(Theme.PANEL_BORDER, 0.8f));
        String status = m.isEnabled() ? safeStatus(m) : "aus";
        if (status == null) status = "aktiv";
        int dot = m.isEnabled() ? Theme.lerp(Theme.ACCENT, Theme.GOOD, 0.0f) : Theme.TRACK_OFF;
        Draw.circle(g, x + 12, iy + TILE_H - 8.5f, 4f, dot);
        int keyW = 0;
        KeyMapping key = m.key();
        if (key != null && !key.isUnbound()) {
            String kt = font.plainSubstrByWidth(key.getTranslatedKeyMessage().getString(), 40);
            keyW = Math.max(14, font.width(kt) + 8);
            Draw.keycap(g, font, x + w - 8 - keyW, iy + TILE_H - 14, kt, m.isEnabled());
        }
        String st = fit(status, w - 30 - keyW);
        g.drawString(font, st, x + 18, iy + TILE_H - 12, m.isEnabled() ? Theme.lerp(Theme.MUTED, Theme.TEXT, 0.4f) : Theme.FAINT, false);

        if (hT > 0.05f) {
            float ax = x + w - 11 + (1f - hT) * -3f;
            float ay = iy + 38;
            int ac = Theme.lerp(fill, Theme.ACCENT, hT);
            Draw.stroke(g, ax, ay, ax + 3, ay + 3, 1f, ac);
            Draw.stroke(g, ax + 3, ay + 3, ax, ay + 6, 1f, ac);
        }

        addHit(x, y, w, TILE_H, () -> openPage(m), () -> toggleModule(m));
    }

    /** Kuerzt einen Text auf die Breite und haengt "…" an, wenn etwas fehlt. */
    private String fit(String s, int width) {
        if (s == null) return "";
        if (font.width(s) <= width) return s;
        String dots = "…";
        String cut = font.plainSubstrByWidth(s, Math.max(0, width - font.width(dots)));
        return cut.stripTrailing() + dots;
    }

    /** Bricht an Leerzeichen um (hoechstens maxLines Zeilen, die letzte bei Bedarf mit "…"). */
    private List<String> wrap(String text, int width, int maxLines) {
        List<String> out = new ArrayList<>();
        String[] words = text.split(" ");
        StringBuilder line = new StringBuilder();
        int i = 0;
        while (i < words.length && out.size() < maxLines) {
            String test = line.isEmpty() ? words[i] : line + " " + words[i];
            if (font.width(test) <= width || line.isEmpty()) {
                line.setLength(0);
                line.append(test);
                i++;
            } else {
                out.add(line.toString());
                line.setLength(0);
            }
        }
        if (out.size() < maxLines && !line.isEmpty()) {
            out.add(line.toString());
            line.setLength(0);
        }
        if (i < words.length || !line.isEmpty()) {
            // Rest passt nicht mehr: letzte Zeile mit "…" abschliessen
            int last = out.size() - 1;
            StringBuilder rest = new StringBuilder(out.get(last));
            for (int k = i; k < words.length; k++) rest.append(' ').append(words[k]);
            out.set(last, fit(rest.toString(), width));
        }
        for (int k = 0; k < out.size(); k++) out.set(k, fit(out.get(k), width));
        return out;
    }

    private static String safeStatus(Module m) {
        try {
            return m.status();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private void toggleModule(Module m) {
        m.toggle();
    }

    private void drawIcon(GuiGraphics g, Module.Icon icon, float x, float y) {
        int c = Theme.ACCENT;
        float t = 1f;
        switch (icon) {
            case EYE -> {
                Draw.stroke(g, x + 2, y + 9, x + 9, y + 4.5f, t, c);
                Draw.stroke(g, x + 9, y + 4.5f, x + 16, y + 9, t, c);
                Draw.stroke(g, x + 2, y + 9, x + 9, y + 13.5f, t, c);
                Draw.stroke(g, x + 9, y + 13.5f, x + 16, y + 9, t, c);
                Draw.circle(g, x + 9, y + 9, 4.5f, c);
            }
            case ESP -> {
                Draw.outline(g, x + 5, y + 2.5f, 8, 13, 2f, c);
                Draw.circle(g, x + 9, y + 6.5f, 2.6f, c);
                Draw.stroke(g, x + 5, y + 15, x + 1.5f, y + 17, t, c);
            }
            case CHUNK -> {
                Draw.outline(g, x + 2, y + 2, 14, 14, 2.5f, c);
                Draw.stroke(g, x + 6.7f, y + 2.5f, x + 6.7f, y + 15.5f, 0.7f, c);
                Draw.stroke(g, x + 11.3f, y + 2.5f, x + 11.3f, y + 15.5f, 0.7f, c);
                Draw.stroke(g, x + 2.5f, y + 6.7f, x + 15.5f, y + 6.7f, 0.7f, c);
                Draw.stroke(g, x + 2.5f, y + 11.3f, x + 15.5f, y + 11.3f, 0.7f, c);
                Draw.rrect(g, x + 7.4f, y + 7.4f, 3.2f, 3.2f, 1f, Theme.CHUNK_CYAN);
            }
            case CAMERA -> {
                Draw.outline(g, x + 1.5f, y + 5, 10.5f, 8.5f, 2f, c);
                Draw.stroke(g, x + 12, y + 8.5f, x + 16.5f, y + 5.5f, t, c);
                Draw.stroke(g, x + 12, y + 10, x + 16.5f, y + 13, t, c);
                Draw.stroke(g, x + 16.5f, y + 5.5f, x + 16.5f, y + 13, t, c);
            }
            case BLOCK -> {
                Draw.stroke(g, x + 9, y + 2, x + 15.5f, y + 5.5f, t, c);
                Draw.stroke(g, x + 15.5f, y + 5.5f, x + 9, y + 9, t, c);
                Draw.stroke(g, x + 9, y + 9, x + 2.5f, y + 5.5f, t, c);
                Draw.stroke(g, x + 2.5f, y + 5.5f, x + 9, y + 2, t, c);
                Draw.stroke(g, x + 2.5f, y + 5.5f, x + 2.5f, y + 12.5f, t, c);
                Draw.stroke(g, x + 15.5f, y + 5.5f, x + 15.5f, y + 12.5f, t, c);
                Draw.stroke(g, x + 9, y + 9, x + 9, y + 16, t, c);
                Draw.stroke(g, x + 2.5f, y + 12.5f, x + 9, y + 16, t, c);
                Draw.stroke(g, x + 9, y + 16, x + 15.5f, y + 12.5f, t, c);
                Draw.circle(g, x + 9, y + 5.5f, 2.6f, Theme.SKY);
            }
            case TAG -> {
                Draw.outline(g, x + 1.5f, y + 4.5f, 15, 9, 2.5f, c);
                Draw.stroke(g, x + 4.5f, y + 7.8f, x + 13.5f, y + 7.8f, t, c);
                Draw.stroke(g, x + 4.5f, y + 10.4f, x + 10.5f, y + 10.4f, t, Theme.withAlpha(c, 0.6f));
                Draw.circle(g, x + 9, y + 2.2f, 2.6f, Theme.LILAC);
            }
        }
    }

    // ---------------- Einstellungsseite: Layout ----------------

    private int colWidth(int inner) {
        return (inner - GAP) / 2;
    }

    private int detailHeight(int inner) {
        int h = DETAIL_TOP;
        for (Section s : detail.sections()) {
            if (s.wide()) h += sectionHeight(s, inner) + GAP;
        }
        int[] cols = new int[2];
        int colW = colWidth(inner);
        for (Section s : detail.sections()) {
            if (s.wide()) continue;
            int col = cols[0] <= cols[1] ? 0 : 1;
            cols[col] += sectionHeight(s, colW) + GAP;
        }
        return h + Math.max(cols[0], cols[1]);
    }

    private int rowHeight(Setting st) {
        if (st instanceof ModeSetting) return MODE_ROW_H;
        if (st instanceof IntSetting) return SLIDER_ROW_H;
        return ROW_H;
    }

    private int sectionHeight(Section s, int w) {
        int h = 10 + 14;
        for (Setting st : s.settings()) h += rowHeight(st);
        if (s.note() != null) h += font.split(Component.literal(s.note()), w - 20).size() * 10 + 4;
        return h + 6;
    }

    // ---------------- Einstellungsseite: Zeichnen ----------------

    private void drawDetail(GuiGraphics g, int x, int y, int w, int mx, int my) {
        Module m = detail;
        float hb = hoverAnim(BACK, inside(mx, my, x, y, 22, 22));
        Draw.card(g, x, y, 22, 22, R_SMALL + 1, Theme.lerp(Theme.CARD, Theme.CARD_HOVER, hb),
                Theme.lerp(Theme.PANEL_BORDER, Theme.BORDER_HOVER, hb));
        float ox = -hb * 0.8f;
        Draw.stroke(g, x + 13 + ox, y + 6.5f, x + 8.5f + ox, y + 11, 1.1f, Theme.TEXT);
        Draw.stroke(g, x + 8.5f + ox, y + 11, x + 13 + ox, y + 15.5f, 1.1f, Theme.TEXT);
        addHit(x, y, 22, 22, () -> openPage(null));

        // Rechts: Schalter, Zuruecksetzen, Taste
        float bw = 26f, bh = 14f;
        float tx = x + w - bw, ty = y + 4;
        Draw.toggle(g, tx, ty, bw, bh, onAnim(m, m.isEnabled()));
        addHit((int) tx - 3, (int) ty - 3, (int) bw + 6, (int) bh + 6, () -> toggleModule(m));

        boolean armed = System.currentTimeMillis() < resetArmedUntil;
        String rl = armed ? "Wirklich?" : "Zurücksetzen";
        int rw = font.width(rl) + 14;
        int rx = (int) tx - 8 - rw;
        float hr = hoverAnim(RESET, inside(mx, my, rx, y + 4, rw, 14));
        int rc = armed ? Theme.BAD : Theme.MUTED;
        Draw.card(g, rx, y + 4, rw, 14, 7f, Theme.lerp(Theme.CARD_DARK, Theme.CARD_HOVER, hr),
                Theme.lerp(Theme.PANEL_BORDER, rc, armed ? 0.8f : hr * 0.6f));
        g.drawString(font, rl, rx + 7, y + 7, Theme.lerp(rc, Theme.TEXT, hr * 0.5f), false);
        addHit(rx, y + 4, rw, 14, () -> {
            if (System.currentTimeMillis() < resetArmedUntil) {
                m.resetSettings();
                resetArmedUntil = 0;
            } else {
                resetArmedUntil = System.currentTimeMillis() + 3000;
            }
        });

        int left = rx - 8;
        KeyMapping key = m.key();
        if (key != null) {
            String kt = key.isUnbound() ? "–" : font.plainSubstrByWidth(key.getTranslatedKeyMessage().getString(), 50);
            int kw = Math.max(14, font.width(kt) + 8);
            String label = "Taste";
            int kx = left - kw;
            Draw.keycap(g, font, kx, y + 5, kt, !key.isUnbound());
            g.drawString(font, label, kx - 4 - font.width(label), y + 7, Theme.FAINT, false);
            left = kx - 8 - font.width(label);
        }

        int textW = Math.max(40, left - (x + 30) - 4);
        g.drawString(font, fit(m.name, textW), x + 30, y + 3, Theme.TEXT, false);
        g.drawString(font, fit(m.description, textW), x + 30, y + 13, Theme.MUTED, false);

        int cy = y + DETAIL_TOP;
        for (Section s : m.sections()) {
            if (!s.wide()) continue;
            int h = sectionHeight(s, w);
            drawSection(g, s, x, cy, w, h, mx, my);
            cy += h + GAP;
        }
        int colW = colWidth(w);
        int[] colY = { cy, cy };
        for (Section s : m.sections()) {
            if (s.wide()) continue;
            int col = colY[0] <= colY[1] ? 0 : 1;
            int sx = x + col * (colW + GAP);
            int h = sectionHeight(s, colW);
            drawSection(g, s, sx, colY[col], colW, h, mx, my);
            colY[col] += h + GAP;
        }
    }

    private void drawSection(GuiGraphics g, Section s, int x, int y, int w, int h, int mx, int my) {
        // Ausserhalb des sichtbaren Bereichs nichts zeichnen (spart viel bei langen Seiten)
        if (y > clipBottom || y + h < clipTop) return;
        Draw.card(g, x, y, w, h, R_CARD, Theme.CARD, Theme.PANEL_BORDER);
        Draw.circle(g, x + 11.5f, y + 13.5f, 4f, Theme.ACCENT);
        g.drawString(font, s.title().toUpperCase(), x + 18, y + 10, Theme.ACCENT, false);
        if (s.wide() && !s.settings().isEmpty() && s.settings().get(0) instanceof HintSetting) {
            String head = "GEWICHTUNG";
            g.drawString(font, head, x + w - 10 - stepperWidth() / 2 - font.width(head) / 2, y + 10, Theme.FAINT, false);
        }
        int ry = y + 24;
        for (Setting st : s.settings()) {
            drawRow(g, st, x, ry, w, mx, my);
            ry += rowHeight(st);
        }
        if (s.note() != null) {
            ry += 4;
            for (FormattedCharSequence line : font.split(Component.literal(s.note()), w - 20)) {
                g.drawString(font, line, x + 10, ry, Theme.FAINT, false);
                ry += 10;
            }
        }
    }

    private int stepperWidth() {
        return 12 + 4 + 40 + 4 + 12;
    }

    /** Minus/Wert/Plus als Pille; registriert die Klicks. */
    private void drawStepper(GuiGraphics g, int right, int ry, String val, Runnable dec, Runnable inc, int mx, int my) {
        int vw = Math.max(font.width(val), 40);
        int plusX = right - 12;
        int valX = plusX - 4 - vw;
        int minusX = valX - 4 - 12;
        Draw.card(g, minusX - 2, ry + 0.5f, right - minusX + 2, 14, 7f, Theme.CARD_DARK, Theme.PANEL_BORDER);
        drawStepButton(g, dec, minusX, ry + 1.5f, false, mx, my);
        drawStepButton(g, inc, plusX, ry + 1.5f, true, mx, my);
        g.drawString(font, val, valX + (vw - font.width(val)) / 2, ry + 4, Theme.TEXT, false);
        addHit(minusX - 2, ry, 14, 15, dec);
        addHit(plusX, ry, 14, 15, inc);
    }

    private void drawStepButton(GuiGraphics g, Object owner, float x, float y, boolean plus, int mx, int my) {
        float hT = hoverAnim(owner, inside(mx, my, x, y, 12, 12));
        if (hT > 0.01f) Draw.circle(g, x + 6, y + 6, 11, Theme.mulAlpha(Theme.BORDER_HOVER, hT));
        int c = Theme.lerp(Theme.MUTED, Theme.TEXT, hT);
        Draw.stroke(g, x + 3.5f, y + 6, x + 8.5f, y + 6, 1f, c);
        if (plus) Draw.stroke(g, x + 6, y + 3.5f, x + 6, y + 8.5f, 1f, c);
    }

    private void rowHover(GuiGraphics g, Object key, int x, int ry, int w, int h, int mx, int my) {
        float hT = hoverAnim(key, inside(mx, my, x + 3, ry, w - 6, h));
        if (hT > 0.01f) Draw.rrect(g, x + 4, ry, w - 8, h, 4f, Theme.withAlpha(0xFFFFFFFF, 0.035f * hT));
    }

    private void drawRow(GuiGraphics g, Setting st, int x, int ry, int w, int mx, int my) {
        int right = x + w - 10;
        float toggleY = ry + (ROW_H - TOGGLE_H) / 2f;
        int labelW = w - 20 - (int) TOGGLE_W - 6;
        if (st instanceof BoolSetting b) {
            rowHover(g, b, x, ry, w, ROW_H, mx, my);
            g.drawString(font, fit(b.name, labelW), x + 10, ry + 4, Theme.TEXT, false);
            Draw.toggle(g, right - TOGGLE_W, toggleY, TOGGLE_W, TOGGLE_H, onAnim(b, b.get()));
            addHit(x + 4, ry, w - 8, ROW_H, b::toggle);
        } else if (st instanceof ColorToggleSetting ct) {
            rowHover(g, ct, x, ry, w, ROW_H, mx, my);
            float onT = onAnim(ct, ct.enabled());
            Draw.circle(g, x + 13.5f, ry + ROW_H / 2f, 7f, Theme.lerp(Theme.withAlpha(ct.color, 0.3f), ct.color, onT));
            g.drawString(font, fit(ct.name, labelW - 11), x + 21, ry + 4, Theme.lerp(Theme.FAINT, Theme.TEXT, onT), false);
            Draw.toggle(g, right - TOGGLE_W, toggleY, TOGGLE_W, TOGGLE_H, onT);
            addHit(x + 4, ry, w - 8, ROW_H, ct::toggle);
        } else if (st instanceof HintSetting hs) {
            float onT = onAnim(hs, hs.enabled());
            Draw.toggle(g, x + 10, toggleY, TOGGLE_W, TOGGLE_H, onT);
            addHit(x + 6, ry, (int) TOGGLE_W + 8, ROW_H, hs::toggle);
            g.drawString(font, hs.name, x + 36, ry + 4, Theme.lerp(Theme.FAINT, Theme.TEXT, onT), false);
            int dx = x + 36 + font.width(hs.name) + 8;
            int maxDetail = right - stepperWidth() - 10 - dx;
            if (maxDetail > 30) {
                String d = fit(hs.detail, maxDetail);
                g.drawString(font, d, dx, ry + 4, Theme.FAINT, false);
            }
            String val = hs.weight() == 1 ? "1 Punkt" : hs.weight() + " Punkte";
            drawStepper(g, right, ry, val, hs::decrease, hs::increase, mx, my);
        } else if (st instanceof IntSetting n) {
            drawSliderRow(g, n, x, ry, w, mx, my);
        } else if (st instanceof StringSetting ts) {
            drawTextRow(g, ts, x, ry, w, mx, my);
        } else if (st instanceof ModeSetting mode) {
            g.drawString(font, mode.name, x + 10, ry + 4, Theme.TEXT, false);
            int sy = ry + ROW_H;
            int bx = x + 10;
            int bw = w - 20;
            float bh = 14f;
            Draw.card(g, bx, sy, bw, bh, bh / 2f, Theme.CARD_DARK, Theme.PANEL_BORDER);
            int count = mode.options.size();
            float segW = (bw - 4f) / count;
            float pos = smooth(mode, K_SLIDE, mode.index(), 30f);
            Draw.card(g, bx + 2 + pos * segW, sy + 2, segW, bh - 4, (bh - 4) / 2f, Theme.SEGMENT, Theme.BORDER_HOVER);
            for (int i = 0; i < count; i++) {
                float sx = bx + 2 + i * segW;
                float near = Math.max(0f, 1f - Math.abs(pos - i));
                String opt = fit(mode.options.get(i), (int) segW - 4);
                boolean hov = inside(mx, my, sx, sy, segW, bh);
                int col = Theme.lerp(hov ? Theme.lerp(Theme.MUTED, Theme.TEXT, 0.5f) : Theme.MUTED, Theme.TEXT, near);
                g.drawString(font, opt, (int) (sx + (segW - font.width(opt)) / 2f), sy + 3, col, false);
                final int idx = i;
                addHit((int) sx, sy, (int) segW, (int) bh, () -> mode.select(idx));
            }
        } else if (st instanceof InfoSetting info) {
            String value = info.value();
            int vw = font.width(value);
            int vx = right - vw;
            g.drawString(font, fit(info.name, Math.max(20, vx - x - 30)), x + 10, ry + 4, Theme.TEXT, false);
            if (info.swatch != 0) {
                Draw.circle(g, vx - 7.5f, ry + ROW_H / 2f, 7f, info.swatch);
                g.drawString(font, value, vx, ry + 4, Theme.MUTED, false);
            } else {
                Draw.pill(g, vx - 12, ry + 2, vw + 12, 12, Theme.CHIP);
                g.drawString(font, value, vx - 6, ry + 4, Theme.MUTED, false);
            }
        } else if (st instanceof ActionSetting a) {
            int bw = font.width(a.button) + 14;
            int bx = right - bw;
            g.drawString(font, fit(a.name, Math.max(20, bx - x - 16)), x + 10, ry + 4, Theme.TEXT, false);
            float hT = hoverAnim(a, inside(mx, my, bx, ry + 1, bw, 14));
            Draw.card(g, bx, ry + 1, bw, 14, 7f, Theme.lerp(Theme.CARD_DARK, 0xFF2A1A14, hT),
                    Theme.lerp(Theme.withAlpha(Theme.ACCENT, 0.7f), Theme.ACCENT, hT));
            g.drawString(font, a.button, bx + 7, ry + 4, Theme.lerp(Theme.ACCENT, Theme.ACCENT_LIGHT, hT), false);
            addHit(bx, ry + 1, bw, 14, a.action);
        }
    }

    /** Zeile mit Name links und Textfeld rechts. Klick = tippen, Enter/Esc = fertig. */
    private void drawTextRow(GuiGraphics g, StringSetting ts, int x, int ry, int w, int mx, int my) {
        int right = x + w - 10;
        int fw = Math.max(70, Math.min(110, w / 2 - 6));
        int fx = right - fw;
        g.drawString(font, fit(ts.name, fx - x - 16), x + 10, ry + 4, Theme.TEXT, false);
        boolean active = editing == ts;
        float hT = hoverAnim(ts, inside(mx, my, fx, ry + 1, fw, 14));
        float aT = approach(ts, K_ON, active ? 1f : 0f, 12f);
        Draw.card(g, fx, ry + 1, fw, 14, 4f, Theme.lerp(Theme.CARD_DARK, Theme.CARD_HOVER, hT * 0.6f),
                Theme.lerp(Theme.lerp(Theme.PANEL_BORDER, Theme.BORDER_HOVER, hT), Theme.ACCENT, aT));
        String v = ts.get();
        boolean empty = v.isEmpty();
        String shown = empty && !active ? ts.placeholder : v;
        // Bei langem Text das Ende zeigen (dort wird getippt)
        int maxW = fw - 10;
        while (font.width(shown) > maxW && shown.length() > 1) shown = shown.substring(1);
        g.drawString(font, shown, fx + 5, ry + 4, empty && !active ? Theme.FAINT : Theme.TEXT, false);
        if (active && (System.currentTimeMillis() / 500) % 2 == 0) {
            int cx = fx + 5 + font.width(empty ? "" : shown) + 1;
            g.fill(cx, ry + 3, cx + 1, ry + 13, Theme.ACCENT);
        }
        addHit(fx, ry + 1, fw, 14, () -> editing = editingBeforeClick == ts ? null : ts);
    }

    /** Zeile mit Name + Wert oben und Schieberegler darunter. */
    private void drawSliderRow(GuiGraphics g, IntSetting n, int x, int ry, int w, int mx, int my) {
        rowHover(g, n, x, ry, w, SLIDER_ROW_H, mx, my);
        String val = n.display();
        int vw = font.width(val);
        int right = x + w - 10;
        g.drawString(font, fit(n.name, w - 32 - vw), x + 10, ry + 3, Theme.TEXT, false);
        // Wert als kleine Pille
        Draw.pill(g, right - vw - 8, ry + 1, vw + 8, 12, Theme.CHIP);
        g.drawString(font, val, right - vw - 4, ry + 3, dragging == n ? Theme.ACCENT_LIGHT : Theme.MUTED, false);

        float sx = x + 14, sw = w - 28;
        float sy = ry + 19;
        boolean hov = inside(mx, my, x + 4, ry + 12, w - 8, SLIDER_ROW_H - 12);
        float hT = approach(n, K_HOVER, hov ? 1f : 0f, 14f);
        float dT = approach(n, K_DRAG, dragging == n ? 1f : 0f, 14f);
        float pos = smooth(n, K_SLIDE, n.fraction(), dragging == n ? 60f : 22f);
        Draw.slider(g, sx, sy, sw, pos, hT, dT);
        addSlider(x + 4, ry + 11, w - 8, SLIDER_ROW_H - 11, n, sx, sw);
    }

    // ---------------- Maus ----------------

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        int button = event.button();
        StringSetting wasEditing = editing;
        editing = null;
        if (button == 0 || button == 1) {
            for (Hit h : new ArrayList<>(hits)) {
                if (h.clipped && (event.y() < clipTop || event.y() > clipBottom)) continue;
                if (!h.contains(event.x(), event.y())) continue;
                if (h.slider != null) {
                    if (button != 0) continue;
                    dragging = h.slider;
                    dragX = h.sx;
                    dragW = Math.max(1f, h.sw);
                    dragging.setFraction((float) ((event.x() - dragX) / dragW));
                    return true;
                }
                Runnable r = button == 0 ? h.action : h.rightAction;
                if (r == null) continue;
                editingBeforeClick = wasEditing;
                r.run();
                return true;
            }
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dragX0, double dragY0) {
        if (dragging != null) {
            dragging.setFraction((float) ((event.x() - dragX) / dragW));
            return true;
        }
        return super.mouseDragged(event, dragX0, dragY0);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (dragging != null) {
            dragging = null;
            return true;
        }
        return super.mouseReleased(event);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (editing != null) {
            int key = event.key();
            if (key == 259) { // Rueckschritt
                editing.backspace();
                return true;
            }
            if (key == 257 || key == 335 || key == 256) { // Enter, Ziffernblock-Enter, Esc
                editing = null;
                return true;
            }
            return true; // waehrend des Tippens keine anderen Tasten (z. B. kein Schliessen mit "E")
        }
        return super.keyPressed(event);
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        if (editing != null) {
            editing.type(event.codepoint());
            return true;
        }
        return super.charTyped(event);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (detail != null && maxScroll > 0) {
            scrollTarget = Math.max(0, Math.min(maxScroll, scrollTarget - scrollY * 24));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }
}
