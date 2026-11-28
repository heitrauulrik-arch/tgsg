package dev.obsidian.client.setting;

/** Ein Verdachtsfall: an/aus plus Gewichtung (wie viele Punkte ein Fund zaehlt). */
public class HintSetting extends Setting {
    public static final int MIN_WEIGHT = 1;
    public static final int MAX_WEIGHT = 5;

    public final String detail;
    private final boolean defEnabled;
    private final int defWeight;
    private boolean enabled;
    private int weight;

    public HintSetting(String name, String detail, boolean enabled, int weight) {
        super(name);
        this.detail = detail;
        this.defEnabled = enabled;
        this.defWeight = clamp(weight);
        this.enabled = enabled;
        this.weight = this.defWeight;
    }

    private static int clamp(int w) {
        return Math.max(MIN_WEIGHT, Math.min(MAX_WEIGHT, w));
    }

    public boolean enabled() {
        return enabled;
    }

    public void set(boolean enabled, int weight) {
        this.enabled = enabled;
        this.weight = clamp(weight);
    }

    public void toggle() {
        enabled = !enabled;
    }

    public int weight() {
        return weight;
    }

    public void increase() {
        weight = clamp(weight + 1);
    }

    public void decrease() {
        weight = clamp(weight - 1);
    }

    @Override
    public void reset() {
        enabled = defEnabled;
        weight = defWeight;
    }
}
