package dev.obsidian.client.render;

/** Farben des Obsidian-Designs (ARGB, Alpha muss gesetzt sein). */
public final class Theme {
    public static final int OVERLAY = 0xB80C0616;
    public static final int PANEL = 0xF70D0B14;
    public static final int PANEL_BORDER = 0xFF2A2238;
    public static final int CARD = 0xFF15111F;
    public static final int CARD_DARK = 0xFF0D0B14;
    public static final int CHIP = 0xFF221A31;
    public static final int TRACK_OFF = 0xFF352B47;
    public static final int DASHED = 0xFF352B47;
    public static final int TEXT = 0xFFF2ECFA;
    public static final int MUTED = 0xFFA69CB8;
    public static final int FAINT = 0xFF9186A6;
    public static final int KNOB = 0xFFFFF8F2;
    public static final int KNOB_OFF = 0xFFC9BFD8;

    /** Zusaetzliche Toene fuer das cleane Design. */
    public static final int CARD_HOVER = 0xFF1C1729;
    public static final int BORDER_HOVER = 0xFF3B3150;
    public static final int TRACK_BORDER = 0xFF43385A;
    public static final int SEGMENT = 0xFF2C2440;
    public static final int ACCENT_LIGHT = 0xFFFFA06E;
    public static final int SHADOW = 0xFF000000;

    /** Glut-Orange: Hauptakzent. */
    public static final int ACCENT = 0xFFFF7A3D;
    /** Crying-Obsidian-Magenta: Zweitfarbe. */
    public static final int ACCENT_2 = 0xFFC23CF0;
    /** Text auf Akzentflaechen. */
    public static final int ON_ACCENT = 0xFF1A0D06;

    /** Feste Signalfarben. */
    public static final int ESP_ORANGE = 0xFFFF8A1F;
    public static final int CHUNK_CYAN = 0xFF2EE6D6;
    public static final int GOOD = 0xFF5BD66B;
    public static final int WARN = 0xFFFFD24D;
    public static final int BAD = 0xFFFF4D4D;
    public static final int LILAC = 0xFFC084FC;
    public static final int SKY = 0xFF6FD3FF;

    private Theme() {}

    public static int withAlpha(int color, float alpha) {
        int a = Math.max(0, Math.min(255, Math.round(alpha * 255)));
        return (a << 24) | (color & 0x00FFFFFF);
    }

    /** Multipliziert den vorhandenen Alpha-Wert. */
    public static int mulAlpha(int color, float f) {
        int a = Math.max(0, Math.min(255, Math.round(((color >>> 24) & 255) * f)));
        return (a << 24) | (color & 0x00FFFFFF);
    }

    public static int lerp(int c1, int c2, float t) {
        t = Math.max(0f, Math.min(1f, t));
        int a = (int) (((c1 >>> 24) & 255) + (((c2 >>> 24) & 255) - ((c1 >>> 24) & 255)) * t);
        int r = (int) (((c1 >> 16) & 255) + (((c2 >> 16) & 255) - ((c1 >> 16) & 255)) * t);
        int g = (int) (((c1 >> 8) & 255) + (((c2 >> 8) & 255) - ((c1 >> 8) & 255)) * t);
        int b = (int) ((c1 & 255) + ((c2 & 255) - (c1 & 255)) * t);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    /** Ampelfarbe fuer einen Anteil 0..1 (rot → gelb → gruen). */
    public static int health(float f) {
        f = Math.max(0f, Math.min(1f, f));
        return f < 0.5f ? lerp(BAD, WARN, f * 2f) : lerp(WARN, GOOD, (f - 0.5f) * 2f);
    }

    /** Farbe nach Abstand: nah = rot, mittel = gelb, weit = gruen. */
    public static int distance(double d, double near, double far) {
        float f = (float) ((d - near) / Math.max(1e-3, far - near));
        return health(f);
    }

    /** Stabile, angenehme Farbe aus einem Namen (fuer Avatare). */
    public static int fromName(String s) {
        int h = s == null ? 0 : s.hashCode();
        float hue = ((h & 0x7FFFFFFF) % 360) / 360f;
        return hsv(hue, 0.55f, 0.95f);
    }

    public static int hsv(float h, float s, float v) {
        h = (h % 1f + 1f) % 1f;
        float c = v * s;
        float x = c * (1 - Math.abs((h * 6f) % 2f - 1));
        float m = v - c;
        float r, g, b;
        int seg = (int) (h * 6f);
        switch (seg) {
            case 0 -> { r = c; g = x; b = 0; }
            case 1 -> { r = x; g = c; b = 0; }
            case 2 -> { r = 0; g = c; b = x; }
            case 3 -> { r = 0; g = x; b = c; }
            case 4 -> { r = x; g = 0; b = c; }
            default -> { r = c; g = 0; b = x; }
        }
        int ri = Math.round((r + m) * 255), gi = Math.round((g + m) * 255), bi = Math.round((b + m) * 255);
        return 0xFF000000 | (ri << 16) | (gi << 8) | bi;
    }
}
