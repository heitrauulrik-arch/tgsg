package dev.obsidian.client;

import dev.obsidian.client.module.Module;
import dev.obsidian.client.setting.BoolSetting;
import dev.obsidian.client.setting.ColorToggleSetting;
import dev.obsidian.client.setting.HintSetting;
import dev.obsidian.client.setting.IntSetting;
import dev.obsidian.client.setting.ModeSetting;
import dev.obsidian.client.setting.Section;
import dev.obsidian.client.setting.Setting;
import dev.obsidian.client.setting.StringSetting;
import net.fabricmc.loader.api.FabricLoader;

import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Properties;

/**
 * Speichert alle Einstellungen in config/obsidianclient.properties.
 * Die Schluessel sind "Modul.Abschnitt.Einstellung" – alte Dateien bleiben lesbar,
 * neue Einstellungen bekommen einfach ihren Standardwert.
 */
public final class Config {
    private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("obsidianclient.properties");
    private static final Path TMP = FabricLoader.getInstance().getConfigDir().resolve("obsidianclient.properties.tmp");

    private Config() {}

    private static String key(Module m, Section s, Setting st) {
        return m.name + "." + s.title() + "." + st.name;
    }

    public static void load(List<Module> modules) {
        if (!Files.exists(FILE)) return;
        Properties p = new Properties();
        try (Reader r = Files.newBufferedReader(FILE, StandardCharsets.UTF_8)) {
            p.load(r);
        } catch (Exception e) {
            return;
        }
        for (Module m : modules) {
            String en = p.getProperty(m.name + ".enabled");
            if (en != null && m.persistEnabled()) m.loadEnabled(Boolean.parseBoolean(en));
            for (Section s : m.sections()) {
                for (Setting st : s.settings()) {
                    String v = p.getProperty(key(m, s, st));
                    if (v == null) continue;
                    try {
                        if (st instanceof BoolSetting b) b.set(Boolean.parseBoolean(v.trim()));
                        else if (st instanceof IntSetting i) i.set(Integer.parseInt(v.trim()));
                        else if (st instanceof ModeSetting md) md.select(Integer.parseInt(v.trim()));
                        else if (st instanceof ColorToggleSetting c) c.set(Boolean.parseBoolean(v.trim()));
                        else if (st instanceof StringSetting t) t.set(v);
                        else if (st instanceof HintSetting h) {
                            String[] parts = v.split(",");
                            h.set(Boolean.parseBoolean(parts[0].trim()), Integer.parseInt(parts[1].trim()));
                        }
                    } catch (Exception ignored) {
                        // Kaputter Eintrag: Standardwert behalten
                    }
                }
            }
        }
    }

    public static void save(List<Module> modules) {
        Properties p = new Properties();
        for (Module m : modules) {
            if (m.persistEnabled()) p.setProperty(m.name + ".enabled", String.valueOf(m.isEnabled()));
            for (Section s : m.sections()) {
                for (Setting st : s.settings()) {
                    String v = null;
                    if (st instanceof BoolSetting b) v = String.valueOf(b.get());
                    else if (st instanceof IntSetting i) v = String.valueOf(i.get());
                    else if (st instanceof ModeSetting md) v = String.valueOf(md.index());
                    else if (st instanceof ColorToggleSetting c) v = String.valueOf(c.enabled());
                    else if (st instanceof HintSetting h) v = h.enabled() + "," + h.weight();
                    else if (st instanceof StringSetting t) v = t.get();
                    if (v != null) p.setProperty(key(m, s, st), v);
                }
            }
        }
        try {
            Files.createDirectories(FILE.getParent());
            // Erst in eine Hilfsdatei schreiben, dann ersetzen: so geht die Datei bei einem Absturz nie kaputt
            try (Writer w = Files.newBufferedWriter(TMP, StandardCharsets.UTF_8)) {
                p.store(w, "Obsidian Client");
            }
            try {
                Files.move(TMP, FILE, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (Exception atomicNotSupported) {
                Files.move(TMP, FILE, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Exception ignored) {
            // Speichern ist nicht kritisch
        }
    }
}
