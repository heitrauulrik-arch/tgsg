package dev.obsidian.client.module;

import dev.obsidian.client.render.Draw;
import dev.obsidian.client.render.Projector;
import dev.obsidian.client.render.Theme;
import dev.obsidian.client.setting.BoolSetting;
import dev.obsidian.client.setting.IntSetting;
import dev.obsidian.client.setting.ModeSetting;
import dev.obsidian.client.setting.Section;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3x2fStack;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Eigene Namensschilder ueber anderen Spielern – auch wenn sie einen Unsichtbarkeitstrank
 * getrunken haben (Minecraft blendet den Namen dann normalerweise aus) und auf Wunsch durch Waende.
 * Optional mit Ruestung/Items als Icons (inkl. Haltbarkeit), Leben und Ping.
 */
public class Nametags extends Module {
    private static Nametags instance;

    private final BoolSetting invisible = new BoolSetting("Unsichtbare Spieler zeigen", true);
    private final BoolSetting markInvisible = new BoolSetting("„Unsichtbar“ dazuschreiben", true);
    private final BoolSetting throughWalls = new BoolSetting("Durch Wände", true);
    private final BoolSetting replaceVanilla = new BoolSetting("Normale Namen ausblenden", true);
    private final BoolSetting hideOwn = new BoolSetting("Eigenen Namen ausblenden", true);

    private final BoolSetting distance = new BoolSetting("Abstand", true);
    private final BoolSetting health = new BoolSetting("Leben", true);
    private final ModeSetting healthStyle = new ModeSetting("Leben als", 0, "Zahl", "Balken", "Beides");
    private final BoolSetting ping = new BoolSetting("Ping", false);
    private final BoolSetting heldItem = new BoolSetting("Gehaltenes Item", false);
    private final IntSetting size = new IntSetting("Größe", 100, 50, 200, 10, "%", "%");
    private final IntSetting background = new IntSetting("Hintergrund", 60, 0, 100, 10, "%", "%");

    private final BoolSetting equipment = new BoolSetting("Rüstung & Items als Icons", true);
    private final BoolSetting durability = new BoolSetting("Haltbarkeit anzeigen", true);
    private final IntSetting equipRange = new IntSetting("Icons bis", 48, 8, 128, 8, "Block", "Blöcke");

    public Nametags() {
        super("Nametags", "Namen über Spielern – auch unsichtbar und durch Wände.", Icon.TAG, true);
        instance = this;
        sections.add(new Section("Wer", invisible, markInvisible, throughWalls, replaceVanilla, hideOwn)
                .withNote("Mit Unsichtbarkeitstrank zeigt Minecraft keinen Namen mehr – hier schon. "
                        + "Der Server muss den Spieler aber schicken. Eigenen Namen ausblenden: kein Namensschild "
                        + "über dir in F5 oder Freecam (z. B. für Aufnahmen) – gilt auch, wenn Nametags aus ist."));
        sections.add(new Section("Anzeige", distance, health, healthStyle, ping, heldItem, size, background));
        sections.add(new Section("Ausrüstung", equipment, durability, equipRange)
                .withNote("Zeigt über dem Namen Haupthand, Rüstung und Nebenhand – wie bei Meteor. "
                        + "Verzauberte Items glitzern."));
    }

    /** Fuer das Mixin: Minecrafts eigenes Namensschild bei Spielern ausblenden? */
    public static boolean hideVanilla(Entity e) {
        Nametags n = instance;
        if (n == null) return false;
        if (e == Minecraft.getInstance().player) return n.hideOwn.get();
        return n.isEnabled() && n.replaceVanilla.get() && e instanceof Player;
    }

    @Override
    public String status() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return null;
        int n = 0, inv = 0;
        for (AbstractClientPlayer p : mc.level.players()) {
            if (p == mc.player || p.isSpectator()) continue;
            n++;
            if (p.isInvisible()) inv++;
        }
        if (n == 0) return "niemand in der Nähe";
        return n + (n == 1 ? " Name" : " Namen") + (inv > 0 ? " · " + inv + " unsichtbar" : "");
    }

    private record Part(String text, int color) {}

    @Override
    public void renderWorld(Minecraft mc, GuiGraphics g, DeltaTracker delta) {
        if (mc.level == null || mc.player == null) return;
        float pt = delta.getGameTimeDeltaPartialTick(true);
        Projector proj = Projector.create(mc, pt);
        if (proj == null) return;
        Vec3 eye = proj.eye();

        List<AbstractClientPlayer> list = new ArrayList<>();
        for (AbstractClientPlayer p : mc.level.players()) {
            if (p == mc.player || p == mc.getCameraEntity() || p.isSpectator()) continue;
            if (p.isInvisible() && !invisible.get()) continue;
            list.add(p);
        }
        // Weit weg zuerst, damit nahe Schilder oben liegen
        list.sort(Comparator.comparingDouble(p -> -p.getPosition(pt).distanceToSqr(eye)));

        Font font = mc.font;
        float scale = size.get() / 100f;
        ClientPacketListener conn = mc.getConnection();
        for (AbstractClientPlayer p : list) {
            Vec3 pos = p.getPosition(pt);
            Vec3 head = pos.add(0, p.getBbHeight() + 0.5, 0);
            if (!throughWalls.get() && !visible(mc, eye, head)) continue;
            float[] sp = proj.toGui(head);
            if (!proj.onScreen(sp, 60)) continue;
            double dist = Math.sqrt(pos.distanceToSqr(eye));

            boolean inv = p.isInvisible();
            float hp = p.getHealth() + p.getAbsorptionAmount();
            float hpFrac = Math.max(0f, Math.min(1f, p.getHealth() / Math.max(1f, p.getMaxHealth())));
            boolean hpText = health.get() && healthStyle.index() != 1;
            boolean hpBar = health.get() && healthStyle.index() != 0;

            List<Part> parts = new ArrayList<>();
            parts.add(new Part(p.getName().getString(), inv ? Theme.LILAC : Theme.TEXT));
            if (inv && markInvisible.get()) parts.add(new Part("Unsichtbar", Theme.LILAC));
            if (hpText) parts.add(new Part("❤ " + Math.round(hp), Theme.health(hpFrac)));
            if (distance.get()) parts.add(new Part(Math.round(dist) + " m", Theme.MUTED));
            if (ping.get() && conn != null) {
                PlayerInfo info = conn.getPlayerInfo(p.getUUID());
                if (info != null) {
                    int ms = info.getLatency();
                    parts.add(new Part(ms + " ms", ms < 80 ? Theme.GOOD : ms < 200 ? Theme.WARN : Theme.BAD));
                }
            }

            int w = 0;
            for (Part part : parts) w += font.width(part.text()) + 6;
            w -= 6;
            String itemLine = null;
            if (heldItem.get()) {
                ItemStack held = p.getMainHandItem();
                if (!held.isEmpty()) {
                    itemLine = held.getHoverName().getString() + (held.getCount() > 1 ? " ×" + held.getCount() : "");
                    w = Math.max(w, font.width(itemLine));
                }
            }
            int textH = itemLine == null ? 9 : 19;
            int barH = hpBar ? 3 : 0;
            int h = textH + (hpBar ? barH + 2 : 0);

            // Ausruestung: Haupthand, Helm, Brust, Hose, Schuhe, Nebenhand
            List<ItemStack> gear = new ArrayList<>();
            if (equipment.get() && dist <= equipRange.get()) {
                EquipmentSlot[] order = { EquipmentSlot.MAINHAND, EquipmentSlot.HEAD, EquipmentSlot.CHEST,
                        EquipmentSlot.LEGS, EquipmentSlot.FEET, EquipmentSlot.OFFHAND };
                for (EquipmentSlot slot : order) {
                    ItemStack st = p.getItemBySlot(slot);
                    if (!st.isEmpty()) gear.add(st);
                }
            }

            Matrix3x2fStack pose = g.pose();
            pose.pushMatrix();
            pose.translate(sp[0], sp[1]);
            pose.scale(scale, scale);
            int x0 = -w / 2, y0 = -h;
            int accent = inv ? Theme.LILAC : Theme.ESP_ORANGE;
            if (background.get() > 0) {
                Draw.rrect(g, x0 - 4, y0 - 3, w + 8, h + 5, 3f, Theme.withAlpha(Theme.CARD_DARK, background.get() / 100f));
            }
            g.fill(x0 - 2, y0 + h + 1, x0 + w + 2, y0 + h + 2, Theme.withAlpha(accent, 0.9f));
            int x = x0;
            for (Part part : parts) {
                g.drawString(font, part.text(), x, y0, part.color(), true);
                x += font.width(part.text()) + 6;
            }
            int ly = y0 + 10;
            if (itemLine != null) {
                g.drawString(font, itemLine, -font.width(itemLine) / 2, ly, Theme.MUTED, true);
                ly += 10;
            }
            if (hpBar) {
                Draw.bar(g, x0, ly, w, barH, hpFrac, Theme.health(hpFrac), Theme.withAlpha(0xFF000000, 0.5f));
            }
            if (!gear.isEmpty()) {
                int gw = gear.size() * 17 - 1;
                int gx = -gw / 2;
                int gy = y0 - 3 - 18;
                for (ItemStack st : gear) {
                    g.renderItem(st, gx, gy);
                    if (durability.get()) g.renderItemDecorations(font, st, gx, gy);
                    gx += 17;
                }
            }
            pose.popMatrix();
        }
    }

    private static boolean visible(Minecraft mc, Vec3 from, Vec3 to) {
        HitResult hit = mc.level.clip(new ClipContext(from, to, ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, mc.player));
        return hit.getType() == HitResult.Type.MISS;
    }
}
