package dev.obsidian.client.setting;

/** Kurzer Text, z. B. ein Spielername. Im GUI anklicken, tippen, Enter = fertig. */
public class StringSetting extends Setting {
    public final int maxLength;
    public final String placeholder;
    private final String def;
    private String value;

    public StringSetting(String name, String defaultValue, int maxLength, String placeholder) {
        super(name);
        this.maxLength = Math.max(1, maxLength);
        this.placeholder = placeholder == null ? "" : placeholder;
        this.def = clean(defaultValue);
        this.value = this.def;
    }

    private String clean(String s) {
        if (s == null) return "";
        s = s.trim();
        return s.length() > maxLength ? s.substring(0, maxLength) : s;
    }

    public String get() {
        return value;
    }

    public void set(String v) {
        value = clean(v);
    }

    /** Ein getipptes Zeichen anhaengen (nur Buchstaben, Ziffern und _ wie bei Minecraft-Namen). */
    public boolean type(int codepoint) {
        if (value.length() >= maxLength) return false;
        boolean ok = (codepoint >= 'a' && codepoint <= 'z') || (codepoint >= 'A' && codepoint <= 'Z')
                || (codepoint >= '0' && codepoint <= '9') || codepoint == '_';
        if (!ok) return false;
        value = value + (char) codepoint;
        return true;
    }

    public void backspace() {
        if (!value.isEmpty()) value = value.substring(0, value.length() - 1);
    }

    @Override
    public void reset() {
        value = def;
    }
}
