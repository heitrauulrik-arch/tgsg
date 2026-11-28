package dev.obsidian.client.module;

import dev.obsidian.client.render.Draw;
import dev.obsidian.client.render.Projector;
import dev.obsidian.client.render.Theme;
import dev.obsidian.client.setting.BoolSetting;
import dev.obsidian.client.setting.ColorToggleSetting;
import dev.obsidian.client.setting.InfoSetting;
import dev.obsidian.client.setting.IntSetting;
import dev.obsidian.client.setting.ModeSetting;
import dev.obsidian.client.setting.Section;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * ESP nach Meteor-Vorbild: Box (3D), 2D oder Leuchten, Linien/Flaechen/beides,
 * Farbe je Entity-Art, Verblassen in der Naehe, Ziel hervorheben, Tracers.
 * Spieler sind wie gewuenscht standardmaessig orange und durch Waende sichtbar.
 */
public class Esp extends Module {
    private static Esp instance;

    private final ModeSetting mode = new ModeSetting("Modus", 0, "Box", "2D", "Leuchten");
    private final ModeSetting shape = new ModeSetting("Form", 2, "Linien", "Flächen", "Beides");
    private final IntSetting fill = new IntSetting("Füllung", 20, 0, 100, 5, "%", "%");
    private final IntSetting lineWidth = new IntSetting("Linienstärke", 2, 1, 4, 1, "px", "px");

    private final ColorToggleSetting players = new ColorToggleSetting("Spieler", Theme.ESP_ORANGE, true);
    private final ColorToggleSetting monsters = new ColorToggleSetting("Monster", 0xFFFF4D4D, false);
    private final ColorToggleSetting animals = new ColorToggleSetting("Tiere", 0xFF5BD66B, false);
    private final ColorToggleSetting water = new ColorToggleSetting("Wassertiere", 0xFF4C9AFF, false);
    private final ColorToggleSetting ambient = new ColorToggleSetting("Fledermäuse & Co.", 0xFFC084FC, false);
    private final ColorToggleSetting items = new ColorToggleSetting("Items", 0xFFFFD24D, false);
    private final BoolSetting itemLabels = new BoolSetting("Items beschriften (z. B. „Stone ×3“)", true);
    private final IntSetting itemLabelRange = new IntSetting("Item-Namen bis", 48, 8, 128, 8, "Block", "Blöcke");
    private final ColorToggleSetting misc = new ColorToggleSetting("Sonstiges", 0xFFB8B2C8, false);

    private final BoolSetting tracers = new BoolSetting("Tracers", true);
    private final ModeSetting tracerTarget = new ModeSetting("Tracer zu", 0, "Körper", "Kopf", "Füße");
    private final BoolSetting tracerPlayersOnly = new BoolSetting("Tracers nur zu Spielern", true);
    private final BoolSetting distanceColors = new BoolSetting("Spieler-Farbe nach Abstand", false);

    // Ausser Reichweite: Spieler, die der Server nicht (mehr) schickt
    private final BoolSetting ghostOn = new BoolSetting("Letzte Position zeigen", true);
    private final IntSetting ghostTime = new IntSetting("Merken für", 60, 10, 600, 10, "Sekunde", "Sekunden");
    private final BoolSetting soundOn = new BoolSetting("Geräusch-Ortung", true);
    private final IntSetting soundTime = new IntSetting("Geräusche anzeigen", 8, 2, 30, 1, "Sekunde", "Sekunden");
    private final BoolSetting soundSteps = new BoolSetting("Schritte", true);
    private final BoolSetting soundBlocks = new BoolSetting("Abbauen, Bauen, Türen", true);
    private final BoolSetting soundOther = new BoolSetting("Sonstige Spieler-Geräusche", true);
    private final BoolSetting labels = new BoolSetting("Beschriftung mit Name/Abstand", true);

    private final IntSetting fade = new IntSetting("Verblassen unter", 6, 0, 32, 2, "Block", "Blöcken");
    private final BoolSetting highlight = new BoolSetting("Anvisiertes Ziel hervorheben", true);
    private final BoolSetting healthBars = new BoolSetting("Lebensbalken (2D-Modus)", true);

    private int visiblePlayers = 0;

    public Esp() {
        super("ESP", "Spieler leuchten orange durch Wände, Tracers optional.", Icon.ESP, true);
        instance = this;
        sections.add(new Section("Darstellung", mode, shape, fill, lineWidth));
        sections.add(new Section("Entities", players, monsters, animals, water, ambient, items, misc)
                .withNote("Alles ist immer durch Wände sichtbar."));
        sections.add(new Section("Tracers", tracers, tracerTarget, tracerPlayersOnly, distanceColors)
                .withNote("Farbe nach Abstand: rot = sehr nah, gelb = mittel, grün = weit weg (ab 64 Blöcken)."));
        sections.add(new Section("Item-Namen", itemLabels, itemLabelRange)
                .withNote("Schreibt über Items auf dem Boden, was dort liegt – auch durch Wände. "
                        + "Funktioniert, wenn „Items“ bei Entities an ist."));
        sections.add(new Section("Außer Reichweite", ghostOn, ghostTime, soundOn, soundTime, soundSteps, soundBlocks,
                soundOther, labels)
                .withNote("Viele Server schicken andere Spieler hinter Wänden nur in der Nähe. Dann zeigt das ESP "
                        + "die letzte bekannte Position (blass, mit „vor 12 s“) und Orte, an denen gerade "
                        + "Schritte, Abbau- oder Bau-Geräusche von Spielern kamen."));
        sections.add(new Section("Extras", fade, highlight, healthBars,
                new InfoSetting("Durch Wände", "Immer an", 0),
                new InfoSetting("Kamera-Abgleich", () -> Projector.exact() ? "Exakt" : "Näherung", 0))
                .withNote("„Exakt“: Markierungen nutzen dieselbe Kamera-Matrix wie Minecraft – sie sitzen auch "
                        + "beim Sprinten, mit Tränken und bei Kamerawackeln genau."));
    }

    @Override
    public String status() {
        if (visiblePlayers == 0) return "keine Spieler in Sicht";
        return visiblePlayers == 1 ? "1 Spieler in Sicht" : visiblePlayers + " Spieler in Sicht";
    }

    @Override
    public void onTick(Minecraft mc) {
        int n = 0;
        if (mc.level != null) {
            for (AbstractClientPlayer p : mc.level.players()) {
                if (p != mc.player && !p.isSpectator()) n++;
            }
        }
        visiblePlayers = n;
    }

    /** Farbe fuer eine Entity, oder 0 wenn sie nicht angezeigt wird. */
    private int colorFor(Minecraft mc, Entity e) {
        if (e == mc.player || e == mc.getCameraEntity()) return 0;
        if (e instanceof Player p) return p.isSpectator() || !players.enabled() ? 0 : players.color;
        if (e instanceof ItemEntity) return items.enabled() ? items.color : 0;
        MobCategory cat = e.getType().getCategory();
        return switch (cat) {
            case MONSTER -> monsters.enabled() ? monsters.color : 0;
            case CREATURE, AXOLOTLS -> animals.enabled() ? animals.color : 0;
            case WATER_CREATURE, WATER_AMBIENT, UNDERGROUND_WATER_CREATURE -> water.enabled() ? water.color : 0;
            case AMBIENT -> ambient.enabled() ? ambient.color : 0;
            default -> misc.enabled() && e instanceof LivingEntity ? misc.color : 0;
        };
    }

    // ---------- Leuchten-Modus (ueber Mixins) ----------

    /** Wird vom Mixin abgefragt: soll diese Entity leuchten? */
    public static boolean shouldGlow(Entity e) {
        Esp esp = instance;
        if (esp == null || !esp.isEnabled() || esp.mode.index() != 2) return false;
        return esp.colorFor(Minecraft.getInstance(), e) != 0;
    }

    /** Leuchtfarbe (RGB) fuer das Mixin, oder -1. */
    public static int glowColor(Entity e) {
        if (!shouldGlow(e)) return -1;
        Minecraft mc = Minecraft.getInstance();
        int c = instance.colorFor(mc, e);
        if (e instanceof Player && instance.distanceColors.get() && mc.player != null) {
            c = Theme.distance(Math.sqrt(e.distanceToSqr(mc.player)), 8, 64);
        }
        return c & 0xFFFFFF;
    }

    // ---------- Zeichnen ----------

    private record Label(Vec3 pos, String text, int color, boolean backdrop) {}

    @Override
    public void renderWorld(Minecraft mc, GuiGraphics g, DeltaTracker delta) {
        if (mc.level == null || mc.player == null) return;
        float pt = delta.getGameTimeDeltaPartialTick(true);
        Projector proj = Projector.create(mc, pt);
        if (proj == null) return;
        Vec3 eye = proj.eye();
        Projector.Shape form = Projector.Shape.values()[shape.index()];
        float fillA = fill.get() / 100f;
        int w = lineWidth.get();
        Entity target = mc.crosshairPickEntity;

        List<Label> texts = new ArrayList<>();
        List<Label> itemTexts = new ArrayList<>();
        proj.begin(g);
        for (Entity e : mc.level.entitiesForRendering()) {
            int color = colorFor(mc, e);
            if (color == 0) continue;
            Vec3 offset = e.getPosition(pt).subtract(e.position());
            AABB box = e.getBoundingBox().move(offset);

            float alpha = 1f;
            double dist = eye.distanceTo(box.getCenter());
            if (fade.get() > 0 && dist < fade.get()) alpha = (float) Math.max(0.15, dist / fade.get());
            if (e instanceof Player && distanceColors.get()) color = Theme.distance(dist, 8, 64);
            if (highlight.get() && e == target) color = Theme.TEXT;

            int lineC = Theme.withAlpha(color, alpha);
            int sideC = Theme.withAlpha(color, fillA * alpha);

            if (e instanceof ItemEntity it && itemLabels.get() && dist <= itemLabelRange.get()) {
                ItemStack st = it.getItem();
                if (!st.isEmpty()) {
                    String name = st.getHoverName().getString() + (st.getCount() > 1 ? " ×" + st.getCount() : "");
                    itemTexts.add(new Label(new Vec3(box.getCenter().x, box.maxY + 0.3, box.getCenter().z), name,
                            Theme.withAlpha(color, Math.max(0.7f, alpha)), true));
                }
            }

            if (mode.index() == 0) {
                proj.shape(g, box, form, lineC, sideC, w);
            } else if (mode.index() == 1) {
                int[] r = proj.box2D(g, box, form, lineC, sideC, w);
                if (r != null && healthBars.get() && e instanceof LivingEntity le) drawHealthBar(g, r, le, alpha);
            }

            if (tracers.get() && (!tracerPlayersOnly.get() || e instanceof Player)) {
                Vec3 end = switch (tracerTarget.index()) {
                    case 1 -> new Vec3(box.getCenter().x, box.maxY - 0.1, box.getCenter().z);
                    case 2 -> new Vec3(box.getCenter().x, box.minY, box.getCenter().z);
                    default -> box.getCenter();
                };
                proj.line(g, proj.inFront(1.0), end, Theme.withAlpha(color, 0.85f * alpha), Math.max(1, w - 1));
            }
        }

        // ---------- ausser Reichweite ----------
        long nowMs = System.currentTimeMillis();
        if (ghostOn.get() && players.enabled()) {
            long max = ghostTime.get() * 1000L;
            for (PlayerMemory.Ghost gh : PlayerMemory.ghosts(max)) {
                float age = (nowMs - gh.lastSeen) / (float) max;
                float a = Math.max(0.25f, 0.75f * (1f - age));
                AABB box = new AABB(gh.pos.x - gh.width / 2, gh.pos.y, gh.pos.z - gh.width / 2,
                        gh.pos.x + gh.width / 2, gh.pos.y + gh.height, gh.pos.z + gh.width / 2);
                int c = players.color;
                proj.shape(g, box, Projector.Shape.LINES, Theme.withAlpha(c, a), 0, 1);
                if (tracers.get()) {
                    proj.line(g, proj.inFront(1.0), box.getCenter(), Theme.withAlpha(c, 0.4f * a), 1);
                }
                if (labels.get()) {
                    long secs = (nowMs - gh.lastSeen) / 1000;
                    texts.add(new Label(new Vec3(gh.pos.x, gh.pos.y + gh.height + 0.35, gh.pos.z),
                            gh.name + " · vor " + ago(secs) + " · " + Math.round(eye.distanceTo(gh.pos)) + " m",
                            Theme.withAlpha(c, Math.max(0.6f, a)), true));
                }
            }
        }
        if (soundOn.get()) {
            long max = soundTime.get() * 1000L;
            for (PlayerMemory.Ping pg : PlayerMemory.pings()) {
                long ageMs = nowMs - pg.time;
                if (ageMs > max) continue;
                boolean show = switch (pg.kind) {
                    case STEP -> soundSteps.get();
                    case BREAK, PLACE, USE -> soundBlocks.get();
                    case PLAYER -> soundOther.get();
                };
                if (!show) continue;
                float a = 1f - ageMs / (float) max;
                int c = switch (pg.kind) {
                    case STEP -> Theme.WARN;
                    case BREAK -> Theme.CHUNK_CYAN;
                    case PLACE -> Theme.GOOD;
                    case USE -> Theme.LILAC;
                    case PLAYER -> Theme.ESP_ORANGE;
                };
                // Kleiner Puls, damit frische Geraeusche auffallen
                double r = 0.25 + 0.12 * Math.max(0, 1 - ageMs / 600.0);
                AABB box = new AABB(pg.pos.x - r, pg.pos.y - r, pg.pos.z - r, pg.pos.x + r, pg.pos.y + r, pg.pos.z + r);
                proj.shape(g, box, Projector.Shape.BOTH, Theme.withAlpha(c, a), Theme.withAlpha(c, 0.25f * a), 1);
                if (labels.get()) {
                    String n = pg.count > 1 ? pg.kind.label + " ×" + pg.count : pg.kind.label;
                    texts.add(new Label(new Vec3(pg.pos.x, pg.pos.y + 0.6, pg.pos.z),
                            n + " · " + Math.round(eye.distanceTo(pg.pos)) + " m",
                            Theme.withAlpha(c, Math.max(0.5f, a)), false));
                }
            }
        }
        proj.end(g);

        // Item-Namen: nur die naechsten 40, damit grosse Haufen nicht alles zukleistern
        if (itemTexts.size() > 40) {
            itemTexts.sort(Comparator.comparingDouble(l -> l.pos().distanceToSqr(eye)));
            itemTexts = itemTexts.subList(0, 40);
        }
        texts.addAll(itemTexts);
        Font font = mc.font;
        for (Label t : texts) {
            float[] sp = proj.toGui(t.pos());
            if (!proj.onScreen(sp, 40)) continue;
            int tw = font.width(t.text());
            int tx = Math.round(sp[0] - tw / 2f), ty = Math.round(sp[1] - 9);
            if (t.backdrop()) Draw.rrect(g, tx - 3, ty - 2, tw + 6, 12, 3f, 0x990D0B14);
            g.drawString(font, t.text(), tx, ty, t.color(), true);
        }
    }

    /** Lebensbalken links neben dem 2D-Rahmen (Echtpixel). */
    private void drawHealthBar(GuiGraphics g, int[] r, LivingEntity le, float alpha) {
        float max = Math.max(1f, le.getMaxHealth());
        float frac = Math.max(0f, Math.min(1f, le.getHealth() / max));
        int h = r[3] - r[1];
        if (h < 6) return;
        int bw = Math.max(2, lineWidth.get() + 1);
        int x1 = r[0] - 3, x0 = x1 - bw;
        g.fill(x0 - 1, r[1] - 1, x1 + 1, r[3] + 1, Theme.withAlpha(0xFF000000, 0.6f * alpha));
        int top = r[3] - Math.round(h * frac);
        g.fill(x0, top, x1, r[3], Theme.withAlpha(Theme.health(frac), alpha));
    }

    private static String ago(long secs) {
        if (secs < 60) return secs + " s";
        return (secs / 60) + " min";
    }
}
