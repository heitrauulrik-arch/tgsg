package dev.obsidian.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.obsidian.client.gui.ObsidianScreen;
import dev.obsidian.client.module.ActivityInspector;
import dev.obsidian.client.module.BlockEsp;
import dev.obsidian.client.module.ChunkFinder;
import dev.obsidian.client.module.Esp;
import dev.obsidian.client.module.Freecam;
import dev.obsidian.client.module.Module;
import dev.obsidian.client.module.Nametags;
import dev.obsidian.client.module.PlayerMemory;
import dev.obsidian.client.render.Notifications;
import dev.obsidian.client.render.Projector;
import dev.obsidian.client.render.Theme;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderEvents;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.resources.Identifier;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

public class ObsidianClient implements ClientModInitializer {
    public static final String MOD_ID = "obsidianclient";
    public static final String VERSION = "0.11.0";

    private static final ActivityInspector INSPECTOR = new ActivityInspector();
    private static final Esp ESP = new Esp();
    private static final ChunkFinder CHUNK_FINDER = new ChunkFinder();
    private static final Freecam FREECAM = new Freecam();
    private static final BlockEsp BLOCK_ESP = new BlockEsp();
    private static final Nametags NAMETAGS = new Nametags();
    /** Reihenfolge = Reihenfolge der Kaestchen im GUI (genau 6). */
    public static final List<Module> MODULES = List.of(INSPECTOR, ESP, CHUNK_FINDER, FREECAM, BLOCK_ESP, NAMETAGS);

    private static KeyMapping openKey;
    private static final List<KeyMapping> TOGGLE_KEYS = new ArrayList<>();
    private static ClientLevel lastLevel;
    private static int saveCountdown = -1;

    public static ActivityInspector inspector() {
        return INSPECTOR;
    }

    public static ChunkFinder chunkFinder() {
        return CHUNK_FINDER;
    }

    public static BlockEsp blockEsp() {
        return BLOCK_ESP;
    }

    public static Freecam freecam() {
        return FREECAM;
    }

    public static KeyMapping openKey() {
        return openKey;
    }

    public static void saveConfig() {
        saveCountdown = -1;
        Config.save(MODULES);
    }

    /** Speichert gesammelt eine Sekunde spaeter (z. B. nach Umschalten per Taste). */
    public static void saveSoon() {
        if (saveCountdown < 0) saveCountdown = 20;
    }

    @Override
    public void onInitializeClient() {
        Config.load(MODULES);

        openKey = KeyBindingHelper.registerKeyBinding(new KeyMapping(
                "key.obsidianclient.open", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_RIGHT_SHIFT, KeyMapping.Category.MISC));
        // Eine Umschalt-Taste je Modul; Freecam hat F6, die anderen sind frei belegbar
        String[] ids = { "inspector", "esp", "chunkfinder", "freecam", "blockesp", "nametags" };
        for (int i = 0; i < MODULES.size(); i++) {
            Module m = MODULES.get(i);
            int def = m == FREECAM ? GLFW.GLFW_KEY_F6 : GLFW.GLFW_KEY_UNKNOWN;
            KeyMapping k = KeyBindingHelper.registerKeyBinding(new KeyMapping(
                    "key.obsidianclient." + ids[i], InputConstants.Type.KEYSYM, def, KeyMapping.Category.MISC));
            m.setKey(k);
            TOGGLE_KEYS.add(k);
        }

        // Vor der Tastenverarbeitung: in Freecam keine Klicks/Abbau an die Welt durchlassen
        ClientTickEvents.START_CLIENT_TICK.register(FREECAM::blockWorldInput);

        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            while (openKey.consumeClick()) {
                if (mc.screen == null) mc.setScreen(new ObsidianScreen());
            }
            for (int i = 0; i < MODULES.size(); i++) {
                KeyMapping k = TOGGLE_KEYS.get(i);
                while (k.consumeClick()) {
                    if (mc.screen != null || mc.player == null) continue;
                    Module m = MODULES.get(i);
                    m.toggle();
                    if (m != FREECAM) {
                        Notifications.push(m.name, m.isEnabled() ? "eingeschaltet" : "ausgeschaltet",
                                m.isEnabled() ? Theme.ACCENT : Theme.FAINT);
                        saveSoon();
                    }
                }
            }
            checkLevel(mc.level);
            Notifications.tick(mc);
            // Laeuft auch ohne Welt: Auto-Reconnect des Activity Inspectors
            try {
                INSPECTOR.clientTick(mc);
            } catch (RuntimeException e) {
                moduleError(INSPECTOR, e);
            }
            if (saveCountdown > 0 && --saveCountdown == 0) saveConfig();
            if (mc.level == null) {
                if (FREECAM.isEnabled()) FREECAM.setEnabled(false);
                return;
            }
            PlayerMemory.tick(mc);
            for (Module m : MODULES) {
                if (!m.isEnabled()) continue;
                try {
                    m.onTick(mc);
                } catch (RuntimeException e) {
                    moduleError(m, e);
                }
            }
        });

        ClientChunkEvents.CHUNK_LOAD.register((level, chunk) -> {
            // Neue Welt? Erst zuruecksetzen, damit die ersten Chunks nicht verloren gehen
            checkLevel(level);
            CHUNK_FINDER.onChunkLoad(chunk);
            BLOCK_ESP.onChunkLoad(chunk);
            INSPECTOR.onChunkLoad(chunk);
        });
        ClientChunkEvents.CHUNK_UNLOAD.register((level, chunk) -> {
            // Nachzuegler der alten Welt ignorieren (gleiche Koordinaten wie neue Chunks)
            if (level != lastLevel) return;
            CHUNK_FINDER.onChunkUnload(chunk);
            BLOCK_ESP.onChunkUnload(chunk);
            INSPECTOR.onChunkUnload(chunk);
        });

        // /artp start | stop | status (wie bei maxaddon)
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> dispatcher.register(
                ClientCommandManager.literal("artp")
                        .executes(ctx -> {
                            INSPECTOR.printUsage();
                            return 1;
                        })
                        .then(ClientCommandManager.literal("start").executes(ctx -> {
                            INSPECTOR.startRtp();
                            return 1;
                        }))
                        .then(ClientCommandManager.literal("stop").executes(ctx -> {
                            INSPECTOR.stopRtp();
                            return 1;
                        }))
                        .then(ClientCommandManager.literal("status").executes(ctx -> {
                            INSPECTOR.printStatus();
                            return 1;
                        }))));

        // Jeder Frame: echte Kamera (F5, Freelook, Freecam) + Projektionsmatrix merken, Freecam-Drehung
        WorldRenderEvents.BEFORE_TRANSLUCENT.register(context -> {
            Projector.captureFrame(context.worldState().cameraRenderState.pos,
                    context.worldState().cameraRenderState.orientation);
            Minecraft mc = Minecraft.getInstance();
            for (Module m : MODULES) {
                if (!m.isEnabled()) continue;
                try {
                    m.onFrame(mc);
                } catch (RuntimeException e) {
                    moduleError(m, e);
                }
            }
        });

        // Markierungen in der Welt (zuerst registriert = liegen unter den Panels und Meldungen)
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath(MOD_ID, "world"), (g, delta) -> {
            Minecraft mc = Minecraft.getInstance();
            if (mc.options.hideGui || mc.level == null || mc.player == null) return;
            for (Module m : MODULES) {
                if (!m.isEnabled()) continue;
                try {
                    m.renderWorld(mc, g, delta);
                } catch (RuntimeException e) {
                    moduleError(m, e);
                }
            }
        });

        // Panels und Meldungen ganz oben
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath(MOD_ID, "overlay"), (g, delta) -> {
            Minecraft mc = Minecraft.getInstance();
            if (mc.options.hideGui || mc.level == null) return;
            for (Module m : MODULES) {
                if (!m.isEnabled()) continue;
                try {
                    m.renderOverlay(mc, g, delta);
                } catch (RuntimeException e) {
                    moduleError(m, e);
                }
            }
            Notifications.render(mc, g);
        });
    }

    /** Welt-/Serverwechsel: alle Scanner leeren. */
    private static void checkLevel(ClientLevel level) {
        if (level == lastLevel) return;
        CHUNK_FINDER.reset();
        BLOCK_ESP.reset();
        INSPECTOR.reset();
        PlayerMemory.reset();
        lastLevel = level;
    }

    private static long lastErrorMs = 0;

    /** Ein Fehler in einem Modul soll nie das Spiel abstuerzen lassen – einmal melden, weiterlaufen. */
    private static void moduleError(Module m, RuntimeException e) {
        long now = System.currentTimeMillis();
        if (now - lastErrorMs < 10_000L) return;
        lastErrorMs = now;
        Notifications.push("Fehler in " + m.name, e.getClass().getSimpleName() + ": " + e.getMessage(), Theme.BAD);
        e.printStackTrace();
    }
}
