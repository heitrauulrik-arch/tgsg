package dev.obsidian.client.setting;

import java.util.List;

/**
 * Ein Kaestchen auf der Einstellungsseite: Ueberschrift + Einstellungen + optionaler Hinweis.
 * wide = ueber die volle Breite statt in einer der zwei Spalten.
 */
public record Section(String title, List<Setting> settings, String note, boolean wide) {
    public Section(String title, Setting... settings) {
        this(title, List.of(settings), null, false);
    }

    public Section withNote(String note) {
        return new Section(title, settings, note, wide);
    }

    public Section asWide() {
        return new Section(title, settings, note, true);
    }
}
