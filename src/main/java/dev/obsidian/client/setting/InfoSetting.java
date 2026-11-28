package dev.obsidian.client.setting;

import java.util.function.Supplier;

/** Reine Anzeige ohne Bedienung, z. B. "Immer an", eine Farbe oder ein Live-Wert. */
public class InfoSetting extends Setting {
    private final Supplier<String> value;
    /** Farbfeld vor dem Text, 0 = keins. */
    public final int swatch;

    public InfoSetting(String name, String value, int swatch) {
        this(name, () -> value, swatch);
    }

    public InfoSetting(String name, Supplier<String> value, int swatch) {
        super(name);
        this.value = value;
        this.swatch = swatch;
    }

    public String value() {
        try {
            String v = value.get();
            return v == null ? "" : v;
        } catch (RuntimeException e) {
            return "–";
        }
    }
}
