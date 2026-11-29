package dev.obsidian.client.module;

import dev.obsidian.client.render.Draw;
import dev.obsidian.client.render.Notifications;
import dev.obsidian.client.render.Theme;
import dev.obsidian.client.setting.ActionSetting;
import dev.obsidian.client.setting.BoolSetting;
import dev.obsidian.client.setting.InfoSetting;
import dev.obsidian.client.setting.IntSetting;
import dev.obsidian.client.setting.Section;
import net.minecraft.client.CameraType;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.ClientInput;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.phys.Vec3;

/**
 * Freecam nach Meteor-Vorbild: Die Kamera loest sich vom Spieler und fliegt frei,
 * dein Spieler bleibt stehen und ist von aussen sichtbar.
 *
 * Technik: Die Kamera haengt an einem unsichtbaren Hilfs-Objekt (nicht in der Welt),
 * die Steuerung deines Spielers wird solange abgeklemmt. Klicks, Abbauen und Benutzen
 * werden geblockt, damit du nicht versehentlich aus der Ferne etwas anstoesst.
 */
public class Freecam extends Module {
    private final IntSetting speed = new IntSetting("Geschwindigkeit", 5, 1, 50, 1, "", "");
    private final BoolSetting sprintBoost = new BoolSetting("Sprinttaste = 3× schneller", true);
    private final BoolSetting smoothMove = new BoolSetting("Weich anfahren & bremsen", true);
    private final BoolSetting blockInput = new BoolSetting("Klicks & Abbauen blockieren", true);
    private final BoolSetting hideHand = new BoolSetting("Eigene Hand ausblenden", true);
    private final BoolSetting hud = new BoolSetting("Anzeige oben (Position, Tempo)", true);
    private final BoolSetting toggleOnDamage = new BoolSetting("Aus bei Schaden", true);
    private final BoolSetting toggleOnDeath = new BoolSetting("Aus beim Tod", true);
    private final BoolSetting toggleOnWorld = new BoolSetting("Aus bei Weltwechsel", true);
    private final BoolSetting seeAll = new BoolSetting("Alles sehen (nichts ausblenden)", true);
    private final BoolSetting nightVision = new BoolSetting("Nachtsicht", true);

    /** Unser lokaler Nachtsicht-Effekt (nur bei dir, der Server weiss davon nichts). */
    private MobEffectInstance ourNightVision;
    private boolean cullingChanged;
    private boolean savedSmartCull = true;

    private ArmorStand camera;
    private ClientInput savedInput;
    private CameraType savedCameraType;
    private float savedYaw, savedPitch;
    private float lastHealth;
    private ClientLevel level;
    private double vx, vy, vz;
    private long enabledAt;

    public Freecam() {
        super("Freecam", "Kamera frei bewegen, dein Spieler bleibt stehen.", Icon.CAMERA, false);
        sections.add(new Section("Steuerung", speed, sprintBoost, smoothMove,
                new InfoSetting("Tempo", () -> blocksPerSecond(false) + " Blöcke/s", 0))
                .withNote("WASD bewegen, Springen hoch, Schleichen runter. Umschalten mit F6 "
                        + "(in Optionen → Steuerung änderbar)."));
        sections.add(new Section("Während Freecam", blockInput, hideHand, hud,
                new ActionSetting("Kamera zurück zu dir", "Zurück", this::returnToPlayer))
                .withNote("Geblockt: Abbauen, Angreifen, Benutzen und Mittelklick – der Server würde das "
                        + "aus der Entfernung sowieso ablehnen."));
        sections.add(new Section("Sicht", seeAll, nightVision)
                .withNote("Alles sehen: Minecraft blendet sonst alles aus, was es von deinem Spieler aus für "
                        + "verdeckt hält – fliegt die Kamera durch Stein oder in Höhlen, sieht man fast nichts. "
                        + "Mit der Option verhält sich die Kamera wie im Zuschauermodus. Nachtsicht macht Höhlen "
                        + "hell; der Effekt existiert nur bei dir und wird beim Ausschalten entfernt."));
        sections.add(new Section("Automatisch aus", toggleOnDamage, toggleOnDeath, toggleOnWorld));
    }

    @Override
    public boolean persistEnabled() {
        return false;
    }

    public boolean isActive() {
        return isEnabled() && camera != null;
    }

    /** Fuer das GameRenderer-Mixin. */
    public boolean hidesHand() {
        return isActive() && hideHand.get();
    }

    /** Fuer das LevelRenderer-Mixin: wie im Zuschauermodus rendern (Hoehlen-Culling aus)? */
    public boolean seesEverything() {
        return isActive() && seeAll.get();
    }

    private void applyCulling(Minecraft mc, boolean off) {
        if (off == cullingChanged) return;
        if (off) {
            savedSmartCull = mc.smartCull;
            mc.smartCull = false;
        } else {
            mc.smartCull = savedSmartCull;
        }
        cullingChanged = off;
        mc.levelRenderer.needsUpdate();
    }

    private void applyNightVision(LocalPlayer p, boolean on) {
        if (p == null) {
            ourNightVision = null;
            return;
        }
        if (on) {
            if (ourNightVision != null && p.getEffect(MobEffects.NIGHT_VISION) == ourNightVision) return;
            if (p.getEffect(MobEffects.NIGHT_VISION) != null) return; // echte Nachtsicht vom Server: nicht anfassen
            ourNightVision = new MobEffectInstance(MobEffects.NIGHT_VISION, -1, 0, true, false, false);
            p.forceAddEffect(ourNightVision, null);
        } else {
            if (ourNightVision != null && p.getEffect(MobEffects.NIGHT_VISION) == ourNightVision) {
                p.removeEffectNoUpdate(MobEffects.NIGHT_VISION);
            }
            ourNightVision = null;
        }
    }

    @Override
    public String status() {
        if (!isActive()) return null;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return "aktiv";
        double d = Math.sqrt(camera.position().distanceToSqr(mc.player.position()));
        return Math.round(d) + " m von dir";
    }

    private int blocksPerSecond(boolean boosted) {
        return (int) Math.round(speed.get() * 0.1 * 20 * (boosted ? 3 : 1));
    }

    @Override
    protected void onEnable(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (p == null || mc.level == null) {
            loadEnabled(false);
            return;
        }
        level = mc.level;
        camera = new ArmorStand(EntityType.ARMOR_STAND, mc.level);
        camera.setInvisible(true);
        camera.setNoGravity(true);
        // Augenhoehe angleichen, damit die Kamera genau an deinem Kopf startet
        Vec3 eye = p.getEyePosition();
        double eyeOffset = camera.getEyeHeight();
        camera.setPos(eye.x, eye.y - eyeOffset, eye.z);
        camera.xo = camera.getX();
        camera.yo = camera.getY();
        camera.zo = camera.getZ();
        camera.setYRot(p.getYRot());
        camera.setXRot(p.getXRot());
        camera.yRotO = camera.getYRot();
        camera.xRotO = camera.getXRot();
        vx = vy = vz = 0;
        enabledAt = System.currentTimeMillis();

        savedYaw = p.getYRot();
        savedPitch = p.getXRot();
        lastHealth = p.getHealth();

        savedInput = p.input;
        p.input = new ClientInput();

        savedCameraType = mc.options.getCameraType();
        mc.options.setCameraType(CameraType.FIRST_PERSON);
        mc.setCameraEntity(camera);
        applyCulling(mc, seeAll.get());
        applyNightVision(p, nightVision.get());
    }

    @Override
    protected void onDisable(Minecraft mc) {
        LocalPlayer p = mc.player;
        applyCulling(mc, false);
        applyNightVision(p, false);
        if (p != null) {
            if (savedInput != null) p.input = savedInput;
            p.setYRot(savedYaw);
            p.setXRot(savedPitch);
            mc.setCameraEntity(p);
        }
        if (savedCameraType != null) mc.options.setCameraType(savedCameraType);
        // Tasten, die waehrend Freecam gedrueckt waren, nicht "festhaengen" lassen
        mc.options.keyAttack.setDown(false);
        mc.options.keyUse.setDown(false);
        camera = null;
        savedInput = null;
        savedCameraType = null;
    }

    private void autoOff(String reason) {
        setEnabled(false);
        Notifications.push("Freecam aus", reason, Theme.ACCENT);
    }

    private void returnToPlayer() {
        Minecraft mc = Minecraft.getInstance();
        if (camera == null || mc.player == null) {
            Notifications.push("Freecam", "Ist gerade nicht an", Theme.FAINT);
            return;
        }
        Vec3 eye = mc.player.getEyePosition();
        camera.setPos(eye.x, eye.y - camera.getEyeHeight(), eye.z);
        camera.xo = camera.getX();
        camera.yo = camera.getY();
        camera.zo = camera.getZ();
        vx = vy = vz = 0;
    }

    /**
     * START_CLIENT_TICK, vor Minecrafts Tastenverarbeitung: Klicks verschlucken und
     * gehaltene Maustasten loslassen, damit nichts abgebaut/benutzt wird.
     */
    public void blockWorldInput(Minecraft mc) {
        if (!isActive() || !blockInput.get() || mc.screen != null) return;
        while (mc.options.keyAttack.consumeClick()) {
            // verschlucken
        }
        while (mc.options.keyUse.consumeClick()) {
            // verschlucken
        }
        while (mc.options.keyPickItem.consumeClick()) {
            // verschlucken
        }
        mc.options.keyAttack.setDown(false);
        mc.options.keyUse.setDown(false);
    }

    @Override
    public void onTick(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (camera == null || p == null) return;
        if (toggleOnWorld.get() && mc.level != level) {
            autoOff("Welt gewechselt");
            return;
        }
        if (toggleOnDeath.get() && p.isDeadOrDying()) {
            autoOff("Du bist gestorben");
            return;
        }
        if (toggleOnDamage.get() && p.getHealth() < lastHealth) {
            lastHealth = p.getHealth();
            autoOff("Du hast Schaden bekommen");
            return;
        }
        lastHealth = p.getHealth();

        // Falls ein anderes Mod die Kamera zurueckgesetzt hat
        if (mc.getCameraEntity() != camera) mc.setCameraEntity(camera);
        // Einstellungen live umschalten
        applyCulling(mc, seeAll.get());
        applyNightVision(p, nightVision.get());

        double forward = 0, strafe = 0, vertical = 0;
        if (mc.screen == null) {
            if (mc.options.keyUp.isDown()) forward++;
            if (mc.options.keyDown.isDown()) forward--;
            if (mc.options.keyLeft.isDown()) strafe++;
            if (mc.options.keyRight.isDown()) strafe--;
            if (mc.options.keyJump.isDown()) vertical++;
            if (mc.options.keyShift.isDown()) vertical--;
        }

        double s = speed.get() * 0.1;
        if (sprintBoost.get() && mc.options.keySprint.isDown()) s *= 3;

        double yaw = Math.toRadians(camera.getYRot());
        double sin = Math.sin(yaw), cos = Math.cos(yaw);
        double len = Math.sqrt(forward * forward + strafe * strafe);
        if (len > 0) {
            forward /= len;
            strafe /= len;
        }
        double tx = (-sin * forward + cos * strafe) * s;
        double tz = (cos * forward + sin * strafe) * s;
        double ty = vertical * s;

        if (smoothMove.get()) {
            // Schnell anfahren (≈3 Ticks), etwas weicher bremsen
            double kIn = 0.45, kOut = 0.35;
            vx += (tx - vx) * (tx != 0 ? kIn : kOut);
            vy += (ty - vy) * (ty != 0 ? kIn : kOut);
            vz += (tz - vz) * (tz != 0 ? kIn : kOut);
            if (Math.abs(vx) < 1e-4) vx = 0;
            if (Math.abs(vy) < 1e-4) vy = 0;
            if (Math.abs(vz) < 1e-4) vz = 0;
        } else {
            vx = tx;
            vy = ty;
            vz = tz;
        }

        camera.xo = camera.getX();
        camera.yo = camera.getY();
        camera.zo = camera.getZ();
        camera.setPos(camera.getX() + vx, camera.getY() + vy, camera.getZ() + vz);
    }

    /** Jeden Frame: Mausbewegung vom Spieler auf die Kamera umleiten. */
    @Override
    public void onFrame(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (camera == null || p == null) return;
        float dYaw = p.getYRot() - savedYaw;
        float dPitch = p.getXRot() - savedPitch;
        if (dYaw != 0 || dPitch != 0) {
            camera.setYRot(camera.getYRot() + dYaw);
            camera.setXRot(Math.max(-90f, Math.min(90f, camera.getXRot() + dPitch)));
            p.setYRot(savedYaw);
            p.setXRot(savedPitch);
            p.yRotO = savedYaw;
            p.xRotO = savedPitch;
        }
        camera.yRotO = camera.getYRot();
        camera.xRotO = camera.getXRot();
        camera.setYHeadRot(camera.getYRot());
    }

    @Override
    public void renderOverlay(Minecraft mc, GuiGraphics g, DeltaTracker delta) {
        if (!isActive() || !hud.get() || mc.player == null) return;
        Font font = mc.font;
        float pt = delta.getGameTimeDeltaPartialTick(true);
        Vec3 c = camera.getPosition(pt);
        double dist = Math.sqrt(c.distanceToSqr(mc.player.position()));
        boolean boost = sprintBoost.get() && mc.options.keySprint.isDown();
        String a = "FREECAM";
        String b = "X " + (int) Math.floor(c.x) + "  Y " + (int) Math.floor(c.y) + "  Z " + (int) Math.floor(c.z);
        String d = Math.round(dist) + " m · " + blocksPerSecond(boost) + " B/s";
        int w = font.width(a) + font.width(b) + font.width(d) + 8 * 2 + 12 * 2;
        int x = (g.guiWidth() - w) / 2;
        int y = 6;
        float fade = Math.min(1f, (System.currentTimeMillis() - enabledAt) / 200f);
        Draw.card(g, x, y, w, 16, 8f, Theme.withAlpha(Theme.CARD_DARK, 0.9f * fade), Theme.withAlpha(Theme.ACCENT, 0.7f * fade));
        int tx = x + 12;
        g.drawString(font, a, tx, y + 4, Theme.withAlpha(Theme.ACCENT, fade), false);
        tx += font.width(a) + 8;
        Draw.circle(g, tx, y + 8, 2.5f, Theme.withAlpha(Theme.FAINT, fade));
        tx += 8;
        g.drawString(font, b, tx, y + 4, Theme.withAlpha(Theme.TEXT, fade), false);
        tx += font.width(b) + 8;
        Draw.circle(g, tx, y + 8, 2.5f, Theme.withAlpha(Theme.FAINT, fade));
        tx += 8;
        g.drawString(font, d, tx, y + 4, Theme.withAlpha(boost ? Theme.ACCENT_LIGHT : Theme.MUTED, fade), false);
    }
}
