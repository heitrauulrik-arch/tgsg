package dev.obsidian.client.setting;

/** Basis fuer alle Einstellungen eines Moduls. */
public abstract class Setting {
    public final String name;

    protected Setting(String name) {
        this.name = name;
    }

    /** Zurueck auf den Standardwert (Knopf "Zuruecksetzen" im GUI). */
    public void reset() {}
}
