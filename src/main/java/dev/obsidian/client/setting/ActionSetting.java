package dev.obsidian.client.setting;

/** Ein Knopf, der beim Klick etwas ausloest. */
public class ActionSetting extends Setting {
    public final String button;
    public final Runnable action;

    public ActionSetting(String name, String button, Runnable action) {
        super(name);
        this.button = button;
        this.action = action;
    }
}
