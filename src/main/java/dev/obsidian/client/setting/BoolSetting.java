package dev.obsidian.client.setting;

/** An/Aus-Schalter. */
public class BoolSetting extends Setting {
    private final boolean def;
    private boolean value;

    public BoolSetting(String name, boolean defaultValue) {
        super(name);
        this.def = defaultValue;
        this.value = defaultValue;
    }

    public boolean get() {
        return value;
    }

    public void set(boolean value) {
        this.value = value;
    }

    public void toggle() {
        value = !value;
    }

    @Override
    public void reset() {
        value = def;
    }
}
