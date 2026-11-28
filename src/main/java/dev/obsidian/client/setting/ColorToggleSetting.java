package dev.obsidian.client.setting;

/** Schalter mit fester Farbe (z. B. Entity-Art im ESP oder Block im Block ESP). */
public class ColorToggleSetting extends Setting {
    public final int color;
    private final boolean def;
    private boolean enabled;

    public ColorToggleSetting(String name, int color, boolean enabled) {
        super(name);
        this.color = color;
        this.def = enabled;
        this.enabled = enabled;
    }

    public boolean enabled() {
        return enabled;
    }

    public void set(boolean enabled) {
        this.enabled = enabled;
    }

    public void toggle() {
        enabled = !enabled;
    }

    @Override
    public void reset() {
        enabled = def;
    }
}
