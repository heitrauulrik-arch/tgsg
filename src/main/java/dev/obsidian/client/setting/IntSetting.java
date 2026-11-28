package dev.obsidian.client.setting;

/** Zahl mit Schieberegler (Klicken, Ziehen, Mausrad). */
public class IntSetting extends Setting {
    public final int min;
    public final int max;
    public final int step;
    public final String singular;
    public final String plural;
    private final int def;
    private int value;

    public IntSetting(String name, int defaultValue, int min, int max, int step, String singular, String plural) {
        super(name);
        this.min = min;
        this.max = max;
        this.step = Math.max(1, step);
        this.singular = singular;
        this.plural = plural;
        this.def = clamp(defaultValue);
        this.value = this.def;
    }

    private int clamp(int v) {
        return Math.max(min, Math.min(max, v));
    }

    public int get() {
        return value;
    }

    public void set(int v) {
        value = clamp(v);
    }

    public void increase() {
        value = clamp(value + step);
    }

    public void decrease() {
        value = clamp(value - step);
    }

    /** Position des Reglers 0..1. */
    public float fraction() {
        return max == min ? 0f : (value - min) / (float) (max - min);
    }

    /** Setzt den Wert aus einer Reglerposition 0..1 und rastet auf die Schrittweite ein. */
    public void setFraction(float f) {
        f = Math.max(0f, Math.min(1f, f));
        float raw = min + f * (max - min);
        int steps = Math.round((raw - min) / step);
        set(min + steps * step);
    }

    public String display() {
        String unit = value == 1 ? singular : plural;
        if (unit == null || unit.isEmpty()) return String.valueOf(value);
        if (unit.equals("%")) return value + " %";
        return value + " " + unit;
    }

    @Override
    public void reset() {
        value = def;
    }
}
