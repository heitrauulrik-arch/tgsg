package dev.obsidian.client.module;

import dev.obsidian.client.ObsidianClient;
import dev.obsidian.client.render.Draw;
import dev.obsidian.client.render.Notifications;
import dev.obsidian.client.render.Projector;
import dev.obsidian.client.render.Theme;
import dev.obsidian.client.setting.ActionSetting;
import dev.obsidian.client.setting.BoolSetting;
import dev.obsidian.client.setting.InfoSetting;
import dev.obsidian.client.setting.IntSetting;
import dev.obsidian.client.setting.ModeSetting;
import dev.obsidian.client.setting.Section;
import dev.obsidian.client.setting.StringSetting;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundLightUpdatePacketData;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.lighting.LayerLightEventListener;
import net.minecraft.world.phys.AABB;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Activity Inspector: automatischer Base-Finder.
 *
 * Schickt /rtp in einer Schleife (ausgewaehlte Regionen der Reihe nach, einstellbarer Abstand) und
 * prueft dabei die Himmelslicht-Daten jedes Chunks, die der Server schickt (siehe {@link SkyLightTracker}).
 * Ein Fund wird als rote Platte auf Y 64 ueber dem ganzen Chunk markiert, gemeldet und stoppt das RTP:
 * entweder Verbindung trennen oder – mit Crown-Account – nach 1 s /tpahere an den Crown schicken.
 */
public class ActivityInspector extends Module {
    public enum CrownState { IDLE, WAITING_CONFIRMATION, COUNTDOWN }

    /** Markierungen bis zu so vielen Chunks um dich herum zeichnen. */
    private static final int RENDER_DISTANCE_CHUNKS = 16;
    /** Platte: unten Y 64, oben Y 65. */
    private static final double PLATE_Y0 = 64, PLATE_Y1 = 65;
    /** Farbe der Markierung (Rot, wie die Zustandsfarbe "Nullen-Feld"). */
    private static final int MARK_RGB = 0xFF2828;
    /** Eckenradius im Stil "Abgerundet" (Bloecke). */
    private static final double CORNER_RADIUS = 6.0;
    private static final int ARC_STEPS = 6;
    /** Wartezeit vor jedem Reconnect-Versuch. */
    private static final int RETRY_DELAY_TICKS = 70;

    // ---------------- Allgemein ----------------
    private final ModeSetting boxStyle = new ModeSetting("Box-Stil", 0, "Standard", "Abgerundet");
    private final IntSetting opacity = new IntSetting("Deckkraft", 140, 10, 255, 5, "", "");
    private final BoolSetting toastOnSpotted = new BoolSetting("Meldung beim Fund", true);
    private final BoolSetting chatOnSpotted = new BoolSetting("Chat beim Fund", true);
    private final BoolSetting showCoordinates = new BoolSetting("Koordinaten im Chat", true);

    // ---------------- RTP-Methode ----------------
    private final BoolSetting rtpEast = new BoolSetting("/rtp east", false);
    private final BoolSetting rtpWest = new BoolSetting("/rtp west", false);
    private final BoolSetting rtpEuWest = new BoolSetting("/rtp eu west", false);
    private final BoolSetting rtpEuCentral = new BoolSetting("/rtp eu central", false);
    private final BoolSetting rtpAsia = new BoolSetting("/rtp asia", false);
    private final BoolSetting rtpOceania = new BoolSetting("/rtp oceania", false);
    private final BoolSetting autoReconnect = new BoolSetting("Auto-Reconnect", true);
    private final IntSetting rtpDelay = new IntSetting("RTP-Verzögerung", 40, 0, 200, 1, "Tick", "Ticks");
    private final BoolSetting statusHud = new BoolSetting("RTP-Status oben anzeigen", true);

    // ---------------- Crown-Account ----------------
    private final BoolSetting crownEnabled = new BoolSetting("Crown-Account aktivieren", false);
    private final StringSetting crownName = new StringSetting("Crown-Name", "", 16, "Spielername");
    private final BoolSetting crownFeedback = new BoolSetting("Chat-Feedback", true);
    private final IntSetting crownTimeout = new IntSetting("tpahere-Timeout", 20, 0, 120, 1, "Sekunde", "Sekunden");

    // ---------------- Genauigkeit (Zusatz, aendert die Erkennung nicht) ----------------
    private final BoolSetting showHeight = new BoolSetting("Fundhöhe zeigen", true);
    private final BoolSetting findSources = new BoolSetting("Lichtquellen suchen", true);
    private final IntSetting sourceLight = new IntSetting("Lichtquellen ab", 10, 1, 15, 1, "", "");

    /** Lichtquellen-Suche: so viele Ticks nach dem Fund, dann alle 100 Ticks erneut. */
    private static final int SOURCE_SCAN_DELAY = 20, SOURCE_RESCAN = 100;
    private static final int MAX_PLATEAU = 4, MAX_SOURCES = 12;

    private final SkyLightTracker tracker = new SkyLightTracker();
    /** Gefundene Lichtquellen je Fund-Chunk (Block-Positionen). */
    private final Map<Long, long[]> sources = new HashMap<>();
    private final Map<Long, Long> sourceScanDue = new HashMap<>();
    private final Set<Long> sourcesAnnounced = new HashSet<>();
    private long ticks = 0;

    // RTP-Zustand
    private boolean rtpRunning = false;
    private int rtpTimer = 0;
    private int rtpIndex = 0;
    private CrownState crownState = CrownState.IDLE;
    private int crownWaitTicks = 0;
    private int crownCountdownTicks = 0;

    // Reconnect
    private ServerData lastServer = null;
    private boolean wasInWorld = false;
    private boolean reconnectPending = false;
    private int reconnectTicks = 0;
    private ServerAddress reconnectAddress = null;
    private ServerData reconnectInfo = null;
    private Screen reconnectScreen = null;

    public ActivityInspector() {
        super("Activity Inspector", "Findet Basen über die Lichtdaten des Servers und macht dabei automatisch RTP.",
                Icon.EYE, true);
        sections.add(new Section("Allgemein", boxStyle, opacity, toastOnSpotted, chatOnSpotted, showCoordinates,
                new InfoSetting("Erkannt", () -> tracker.markerCount() + " markiert · "
                        + tracker.snapshotCount() + " geprüft", 0),
                new ActionSetting("Markierungen", "Vergessen", () -> {
                    tracker.forgetMarkers();
                    clearSources();
                    msg("Markierungen für diesen Server gelöscht.");
                }))
                .withNote("Box-Stil: Aussehen der Platte über einem erkannten Chunk. Deckkraft gilt für die "
                        + "Linien, die Fläche ist automatisch blasser. Die Platte erscheint immer – die Schalter "
                        + "steuern nur Meldung oben rechts bzw. Chat-Zeile beim ersten Fund."));
        sections.add(new Section("RTP-Methode", rtpEast, rtpWest, rtpEuWest, rtpEuCentral, rtpAsia, rtpOceania,
                autoReconnect, rtpDelay, statusHud,
                new ActionSetting("RTP starten", "Start", this::startRtp),
                new ActionSetting("RTP stoppen", "Stopp", this::stopRtp),
                new InfoSetting("Status", this::rtpStatusText, 0))
                .withNote("Schickt die ausgewählten /rtp-Befehle der Reihe nach, mit der Verzögerung dazwischen. "
                        + "Auto-Reconnect: nach einem unerwarteten Verbindungsabbruch neu verbinden und weitermachen. "
                        + "Selbst trennen oder ein Base-Fund stoppen das RTP. Auch per Befehl: /artp start | stop | status."));
        sections.add(new Section("Genauigkeit", showHeight, findSources, sourceLight)
                .withNote("Zusatz zur Erkennung: Fundhöhe zeigt, in welchen 16 Blöcken Höhe die auffällige "
                        + "Section liegt (Rahmen + Y-Angabe in Chat und Meldung). Lichtquellen suchen prüft dort "
                        + "das Blocklicht und markiert Fackeln, Laternen usw. gelb – auch wenn der Server die "
                        + "Blöcke selbst versteckt. Lava, Glühflechten u. Ä. werden ignoriert."));
        sections.add(new Section("Crown-Account", crownEnabled, crownName, crownFeedback, crownTimeout)
                .withNote("Wenn aktiv, wird bei einem Base-Fund nicht getrennt: RTP stoppt sofort, nach 1 s (Chunk "
                        + "bestätigen, Position ruhig) geht /tpahere an den Crown-Account. Nach dem Timeout läuft "
                        + "RTP weiter – bei 0 bleibst du dauerhaft an der Base."));
    }

    // ---------------- Status ----------------

    @Override
    public String status() {
        if (crownState == CrownState.WAITING_CONFIRMATION) return "Crown: bestätige Fund …";
        if (crownState == CrownState.COUNTDOWN) {
            return crownCountdownTicks > 0 ? "Crown: RTP in " + Math.max(1, (crownCountdownTicks + 19) / 20) + " s"
                    : "Crown: bleibt an der Base";
        }
        if (reconnectPending) return "verbindet neu …";
        int n = tracker.markerCount();
        if (rtpRunning) return "RTP läuft · " + n + (n == 1 ? " Base" : " Basen");
        return n == 0 ? "bereit" : n + (n == 1 ? " Base erkannt" : " Basen erkannt");
    }

    private String rtpStatusText() {
        if (reconnectPending) return "verbindet neu";
        if (crownState == CrownState.WAITING_CONFIRMATION) return "Crown wartet";
        if (crownState == CrownState.COUNTDOWN) {
            return crownCountdownTicks > 0 ? "Crown " + Math.max(1, (crownCountdownTicks + 19) / 20) + " s" : "an der Base";
        }
        return rtpRunning ? "läuft" : "gestoppt";
    }

    public boolean isRtpRunning() {
        return rtpRunning;
    }

    private List<String> activeRtpCommands() {
        List<String> out = new ArrayList<>();
        if (rtpEast.get()) out.add("rtp east");
        if (rtpWest.get()) out.add("rtp west");
        if (rtpEuWest.get()) out.add("rtp eu west");
        if (rtpEuCentral.get()) out.add("rtp eu central");
        if (rtpAsia.get()) out.add("rtp asia");
        if (rtpOceania.get()) out.add("rtp oceania");
        return out;
    }

    // ---------------- Chat ----------------

    private static void chat(String text) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) {
            mc.player.displayClientMessage(Component.literal(text), false);
        } else {
            Notifications.push("Activity Inspector", text.replaceAll("§.", ""), Theme.ACCENT);
        }
    }

    private static void msg(String text) {
        chat("§6(Activity Inspector) §f" + text);
    }

    private static void warn(String text) {
        chat("§6(Activity Inspector) §e" + text);
    }

    private void crownInfo(String text) {
        if (crownFeedback.get()) msg("§d[Crown] §f" + text);
    }

    private void crownWarn(String text) {
        if (crownFeedback.get()) warn("§d[Crown] §e" + text);
    }

    private static void sendCommand(Minecraft mc, String command) {
        ClientPacketListener conn = mc.getConnection();
        if (conn != null) conn.sendCommand(command);
    }

    // ---------------- An / Aus ----------------

    @Override
    protected void onEnable(Minecraft mc) {
        tracker.clear();
        rtpRunning = false;
        rtpTimer = 0;
        rtpIndex = 0;
        resetCrownState();
    }

    @Override
    protected void onDisable(Minecraft mc) {
        clearRecovery();
        tracker.clear();
        clearSources();
        rtpRunning = false;
        resetCrownState();
    }

    private void clearSources() {
        sources.clear();
        sourceScanDue.clear();
        sourcesAnnounced.clear();
    }

    private void resetCrownState() {
        crownState = CrownState.IDLE;
        crownWaitTicks = 0;
        crownCountdownTicks = 0;
    }

    // ---------------- RTP steuern ----------------

    public void startRtp() {
        clearRecovery();
        if (!isEnabled()) {
            setEnabled(true);
            ObsidianClient.saveSoon();
        }
        rtpRunning = true;
        rtpTimer = 0;
        rtpIndex = 0;
        resetCrownState();
        msg("Starte RTP …");
        if (activeRtpCommands().isEmpty()) warn("Warnung: Im Activity Inspector ist keine RTP-Region aktiviert!");
    }

    public void stopRtp() {
        clearRecovery();
        rtpRunning = false;
        rtpTimer = 0;
        rtpIndex = 0;
        resetCrownState();
        msg("RTP gestoppt.");
    }

    public void printUsage() {
        msg("Benutzung: /artp [start|stop|status]");
    }

    public void printStatus() {
        List<String> regions = new ArrayList<>();
        for (String c : activeRtpCommands()) regions.add("/" + c);
        msg(String.format("Aktiv: %s, RTP läuft: %s, Verzögerung: %d Ticks, Regionen: %s",
                isEnabled() ? "§aJA§f" : "§cNEIN§f", rtpRunning ? "§aJA§f" : "§cNEIN§f", rtpDelay.get(),
                regions.isEmpty() ? "§cKeine§f" : String.join(", ", regions)));
        msg(String.format("Gecachte Chunks: %d, wartende Licht-Pakete: %d, verworfene Pakete: %d, markiert: %d",
                tracker.snapshotCount(), tracker.pendingCount(), tracker.droppedCount(), tracker.markerCount()));
    }

    // ---------------- Pakete & Chunks ----------------

    /** Aus dem Paket-Mixin: Chunk mit Licht oder Licht-Update, bevor der Client es anwendet. */
    public void onLightData(int chunkX, int chunkZ, ClientboundLightUpdatePacketData data) {
        if (!isEnabled()) return;
        tracker.offer(Minecraft.getInstance(), chunkX, chunkZ, data);
    }

    public void onChunkLoad(LevelChunk chunk) {
        // Die Erkennung kommt komplett aus den Licht-Paketen.
    }

    public void onChunkUnload(LevelChunk chunk) {
        long key = chunk.getPos().toLong();
        tracker.onChunkUnloaded(ChunkPos.getX(key), ChunkPos.getZ(key));
        sources.remove(key);
        sourceScanDue.remove(key);
    }

    /** Neue Welt/Server: Cache leeren, Funde dieses Servers/dieser Dimension waehlen. */
    public void reset() {
        clearSources();
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) tracker.disconnect();
        else tracker.sync(mc, mc.level);
    }

    // ---------------- Reconnect (laeuft jeden Client-Tick, auch ohne Welt) ----------------

    public void clientTick(Minecraft mc) {
        boolean inWorld = mc.level != null && mc.player != null;
        if (inWorld) {
            ServerData sd = mc.getCurrentServer();
            if (sd != null) lastServer = sd;
            if (!wasInWorld) onGameJoined(sd);
        } else if (wasInWorld) {
            onGameLeft(mc);
        }
        wasInWorld = inWorld;
        if (isEnabled()) tickRecovery(mc);
    }

    private void onGameLeft(Minecraft mc) {
        tracker.disconnect();
        if (!isEnabled()) return;
        // Nur nach einem unerwarteten Abbruch (Trennungs-Bildschirm) neu verbinden
        reconnectPending = autoReconnect.get() && rtpRunning && mc.screen instanceof DisconnectedScreen && lastServer != null;
        reconnectTicks = RETRY_DELAY_TICKS;
        if (reconnectPending) {
            reconnectInfo = lastServer;
            reconnectAddress = ServerAddress.parseString(lastServer.ip);
            reconnectScreen = mc.screen;
        } else {
            cancelRecovery();
        }
    }

    private void onGameJoined(ServerData sd) {
        boolean wasPending = reconnectPending;
        if (wasPending && sd != null && reconnectInfo != null && !sd.ip.equalsIgnoreCase(reconnectInfo.ip)) {
            // Anderer Server als vorher → nicht einfach weitermachen
            cancelRecovery();
            return;
        }
        clearRecovery();
        // Den Licht-Cache leert schon der Weltwechsel (SkyLightTracker.sync) – hier nicht nochmal,
        // sonst gingen die ersten Chunk-Pakete nach dem Join verloren.
        if (wasPending && isEnabled()) {
            resetCrownState();
            rtpTimer = rtpDelay.get();
            msg("Wiederverbunden. RTP läuft weiter …");
        }
    }

    private void tickRecovery(Minecraft mc) {
        if (!reconnectPending) return;
        if (!autoReconnect.get() || !rtpRunning) {
            cancelRecovery();
            return;
        }
        Screen screen = mc.screen;
        boolean disconnected = screen instanceof DisconnectedScreen;
        if (disconnected && screen != reconnectScreen) {
            // Neuer Trennungs-Bildschirm (Versuch fehlgeschlagen) → Wartezeit neu starten
            reconnectScreen = screen;
            reconnectTicks = RETRY_DELAY_TICKS;
        }
        if (screen instanceof ConnectScreen) return; // verbindet gerade
        if (!disconnected) {
            // Du hast den Trennungs-Bildschirm selbst verlassen
            cancelRecovery();
            Notifications.push("Activity Inspector", "Reconnect abgebrochen, RTP gestoppt", Theme.FAINT);
            return;
        }
        if (--reconnectTicks > 0) return;
        reconnectTicks = RETRY_DELAY_TICKS;
        ConnectScreen.startConnecting(new TitleScreen(), mc, reconnectAddress, reconnectInfo, false, null);
    }

    private void clearRecovery() {
        reconnectPending = false;
        reconnectTicks = 0;
        reconnectAddress = null;
        reconnectInfo = null;
        reconnectScreen = null;
    }

    private void cancelRecovery() {
        clearRecovery();
        rtpRunning = false;
        rtpTimer = 0;
        resetCrownState();
    }

    // ---------------- Tick (nur wenn aktiv und in einer Welt) ----------------

    @Override
    public void onTick(Minecraft mc) {
        if (mc.level == null || mc.player == null) return;

        ticks++;
        // 1. Licht-Pakete auswerten
        tracker.tick(mc, this::onChunkSpotted);
        // 1b. In den Fund-Chunks nach Lichtquellen suchen (genauer Ort der Base)
        if (findSources.get()) tickSourceScans(mc, mc.level);

        // 2. Crown-Ablauf
        if (crownEnabled.get()) {
            switch (crownState) {
                case WAITING_CONFIRMATION -> {
                    if (crownWaitTicks > 0) crownWaitTicks--;
                    if (crownWaitTicks <= 0) {
                        String name = crownName.get().trim();
                        if (name.isEmpty()) {
                            crownWarn("Crown-Name ist leer. /tpahere abgebrochen.");
                            crownState = CrownState.IDLE;
                        } else {
                            crownInfo("1 s Wartezeit vorbei. Sende /tpahere " + name + " …");
                            sendCommand(mc, "tpahere " + name);
                            startCountdown();
                        }
                    }
                }
                case COUNTDOWN -> {
                    if (crownCountdownTicks > 0 && --crownCountdownTicks == 0) {
                        if (crownTimeout.get() > 0) {
                            crownInfo("Countdown vorbei! RTP-Zyklus geht weiter …");
                            crownState = CrownState.IDLE;
                            rtpRunning = true;
                            rtpTimer = 0;
                            rtpIndex = 0;
                        } else {
                            crownInfo("Bleibe dauerhaft an der Base.");
                            crownState = CrownState.IDLE;
                        }
                    }
                }
                default -> {}
            }
        } else {
            resetCrownState();
        }

        // 3. RTP-Schleife
        if (rtpRunning) {
            List<String> cmds = activeRtpCommands();
            if (!cmds.isEmpty()) {
                if (rtpTimer <= 0) {
                    if (rtpIndex >= cmds.size()) rtpIndex = 0;
                    sendCommand(mc, cmds.get(rtpIndex));
                    rtpIndex = (rtpIndex + 1) % cmds.size();
                    rtpTimer = rtpDelay.get();
                } else {
                    rtpTimer--;
                }
            }
        }
    }

    private void startCountdown() {
        int timeout = crownTimeout.get();
        if (timeout > 0) crownInfo("/tpahere gesendet! RTP geht in " + timeout + " s weiter …");
        else crownInfo("/tpahere gesendet! Bleibe dauerhaft an der Base (Timeout ist 0).");
        crownState = CrownState.COUNTDOWN;
        crownCountdownTicks = timeout * 20;
    }

    /** Ein neuer Chunk hat die Signatur. */
    private void onChunkSpotted(int cx, int cz) {
        Minecraft mc = Minecraft.getInstance();
        int x = (cx << 4) + 8, z = (cz << 4) + 8;
        String height = "";
        if (showHeight.get() && mc.level != null) {
            int[] yr = SkyLightTracker.yRange(tracker.sectionMask(ChunkPos.asLong(cx, cz)), mc.level.getMinSectionY());
            if (yr != null) height = " · Y " + yr[0] + " bis " + yr[1];
        }
        if (chatOnSpotted.get()) warn(showCoordinates.get() ? "Base erkannt: " + x + ", " + z + height : "Base erkannt");
        if (toastOnSpotted.get()) Notifications.push("Activity Inspector: Base erkannt", x + ", " + z + height, Theme.BAD);

        clearRecovery();
        boolean wasRunning = rtpRunning;
        rtpRunning = false;
        rtpTimer = 0;

        if (crownEnabled.get()) {
            if (crownState != CrownState.IDLE) return;
            if (crownName.get().trim().isEmpty()) {
                crownWarn("Base erkannt, RTP gestoppt. Crown-Name ist leer!");
                return;
            }
            if (wasRunning) crownWarn("Base erkannt! RTP sofort gestoppt.");
            crownInfo("Warte 1,0 s, um den Chunk zu bestätigen und die Position zu beruhigen …");
            crownState = CrownState.WAITING_CONFIRMATION;
            crownWaitTicks = 20;
        } else if (wasRunning) {
            warn("Base erkannt! Trenne Verbindung und pausiere RTP.");
            mc.execute(() -> {
                ClientPacketListener conn = mc.getConnection();
                if (conn != null && conn.getConnection() != null) {
                    conn.getConnection().disconnect(Component.literal("Activity Inspector: Base erkannt bei " + x + ", " + z));
                }
            });
        }
    }

    @Override
    protected void onSettingsReset() {
        tracker.clear();
        clearSources();
    }

    // ---------------- Lichtquellen in den Fund-Sections ----------------

    /** Natuerliche Lichtquellen, die nicht auf eine Base hindeuten. */
    private static final Set<Block> NATURAL_LIGHT = Set.of(
            Blocks.MAGMA_BLOCK, Blocks.GLOW_LICHEN, Blocks.CAVE_VINES, Blocks.CAVE_VINES_PLANT,
            Blocks.AMETHYST_CLUSTER, Blocks.LARGE_AMETHYST_BUD, Blocks.MEDIUM_AMETHYST_BUD, Blocks.SMALL_AMETHYST_BUD,
            Blocks.SCULK_SENSOR, Blocks.CALIBRATED_SCULK_SENSOR, Blocks.SCULK_CATALYST, Blocks.BROWN_MUSHROOM,
            Blocks.REDSTONE_ORE, Blocks.DEEPSLATE_REDSTONE_ORE, Blocks.FIRE, Blocks.SOUL_FIRE, Blocks.CRYING_OBSIDIAN,
            Blocks.SEA_PICKLE, Blocks.TRIAL_SPAWNER, Blocks.VAULT, Blocks.LAVA);

    private void tickSourceScans(Minecraft mc, ClientLevel level) {
        if (mc.player == null || !tracker.hasRetainedMarkers()) return;
        int pcx = (int) Math.floor(mc.player.getX()) >> 4, pcz = (int) Math.floor(mc.player.getZ()) >> 4;
        long start = System.nanoTime();
        for (long key : new ArrayList<>(tracker.markedKeys())) {
            int cx = ChunkPos.getX(key), cz = ChunkPos.getZ(key);
            if (Math.abs(cx - pcx) > RENDER_DISTANCE_CHUNKS || Math.abs(cz - pcz) > RENDER_DISTANCE_CHUNKS) continue;
            if (!level.getChunkSource().hasChunk(cx, cz)) continue;
            Long due = sourceScanDue.get(key);
            if (due == null) {
                sourceScanDue.put(key, ticks + SOURCE_SCAN_DELAY);
                continue;
            }
            if (due > ticks) continue;
            if (System.nanoTime() - start > 2_000_000L) break; // max. 2 ms pro Tick
            sourceScanDue.put(key, ticks + SOURCE_RESCAN);
            long mask = tracker.sectionMask(key);
            if (mask == 0) continue;
            long[] found = scanSources(level, cx, cz, mask, sourceLight.get());
            sources.put(key, found);
            if (found.length > 0 && sourcesAnnounced.add(key) && chatOnSpotted.get() && showCoordinates.get()) {
                long best = found[0];
                msg(found.length + (found.length == 1 ? " Lichtquelle" : " Lichtquellen") + " im Fund, hellste bei "
                        + BlockPos.getX(best) + " " + BlockPos.getY(best) + " " + BlockPos.getZ(best));
            }
        }
    }

    /**
     * Sucht im Blocklicht der auffaelligen Sections (und je einer darueber/darunter) nach Stellen,
     * um die es dunkler wird. Grosse gleich helle Flaechen (Lava-Seen) und natuerliche Leuchtbloecke
     * zaehlen nicht. Ergebnis: hellste zuerst.
     */
    static long[] scanSources(ClientLevel level, int cx, int cz, long mask, int minLevel) {
        int minSec = level.getMinSectionY(), maxSec = level.getMaxSectionY();
        TreeSet<Integer> secs = new TreeSet<>();
        for (int i = 1; i < 64; i++) {
            if ((mask >>> i & 1L) == 0) continue;
            int sy = minSec + i - 1;
            for (int d = -1; d <= 1; d++) {
                int y = sy + d;
                if (y >= minSec && y <= maxSec && y * 16 < SkyLightTracker.BASE_DETECT_CEILING_Y) secs.add(y);
            }
        }
        LayerLightEventListener blockLight = level.getLightEngine().getLayerListener(LightLayer.BLOCK);
        BlockPos.MutableBlockPos mp = new BlockPos.MutableBlockPos();
        Map<Long, Integer> candidates = new HashMap<>();
        for (int sy : secs) {
            DataLayer dl = blockLight.getDataLayerData(SectionPos.of(cx, sy, cz));
            if (dl == null || dl.isDefinitelyFilledWith(0)) continue;
            for (int y = 0; y < 16; y++) {
                int wy = (sy << 4) + y;
                for (int z = 0; z < 16; z++) {
                    for (int x = 0; x < 16; x++) {
                        int v = dl.get(x, y, z);
                        if (v < minLevel) continue;
                        int wx = (cx << 4) + x, wz = (cz << 4) + z;
                        if (!isLocalMax(level, mp, wx, wy, wz, v)) continue;
                        candidates.put(BlockPos.asLong(wx, wy, wz), v);
                    }
                }
            }
        }
        if (candidates.isEmpty()) return new long[0];

        // Zusammenhaengende gleich helle Stellen = eine Quelle
        List<long[]> found = new ArrayList<>(); // {pos, licht}
        Set<Long> seen = new HashSet<>();
        for (Map.Entry<Long, Integer> e : candidates.entrySet()) {
            long first = e.getKey();
            if (!seen.add(first)) continue;
            int v = e.getValue();
            int size = 0;
            ArrayDeque<Long> queue = new ArrayDeque<>();
            queue.add(first);
            while (!queue.isEmpty() && size < 4096) {
                long p = queue.poll();
                size++;
                int px = BlockPos.getX(p), py = BlockPos.getY(p), pz = BlockPos.getZ(p);
                long[] nb = { BlockPos.asLong(px + 1, py, pz), BlockPos.asLong(px - 1, py, pz), BlockPos.asLong(px, py + 1, pz),
                        BlockPos.asLong(px, py - 1, pz), BlockPos.asLong(px, py, pz + 1), BlockPos.asLong(px, py, pz - 1) };
                for (long n : nb) {
                    Integer nv = candidates.get(n);
                    if (nv != null && nv == v && seen.add(n)) queue.add(n);
                }
            }
            if (size > MAX_PLATEAU) continue; // Lava-See, Glowstone-Decke o. Ae.
            mp.set(BlockPos.getX(first), BlockPos.getY(first), BlockPos.getZ(first));
            BlockState state = level.getBlockState(mp);
            if (!state.getFluidState().isEmpty()) continue;
            if (state.getLightEmission() > 0 && NATURAL_LIGHT.contains(state.getBlock())) continue;
            found.add(new long[] { first, v });
        }
        found.sort((a, b) -> Long.compare(b[1], a[1]));
        int n = Math.min(MAX_SOURCES, found.size());
        long[] out = new long[n];
        for (int i = 0; i < n; i++) out[i] = found.get(i)[0];
        return out;
    }

    /** Ist (x, y, z) mit Licht v eine Lichtquelle – also nirgends daneben heller? */
    private static boolean isLocalMax(ClientLevel level, BlockPos.MutableBlockPos mp, int x, int y, int z, int v) {
        if (level.getBrightness(LightLayer.BLOCK, mp.set(x + 1, y, z)) > v) return false;
        if (level.getBrightness(LightLayer.BLOCK, mp.set(x - 1, y, z)) > v) return false;
        if (level.getBrightness(LightLayer.BLOCK, mp.set(x, y + 1, z)) > v) return false;
        if (level.getBrightness(LightLayer.BLOCK, mp.set(x, y - 1, z)) > v) return false;
        if (level.getBrightness(LightLayer.BLOCK, mp.set(x, y, z + 1)) > v) return false;
        return level.getBrightness(LightLayer.BLOCK, mp.set(x, y, z - 1)) <= v;
    }

    // ---------------- Zeichnen ----------------

    @Override
    public void renderWorld(Minecraft mc, GuiGraphics g, DeltaTracker delta) {
        if (mc.level == null || mc.player == null) return;
        if (!tracker.hasSnapshots() && !tracker.hasRetainedMarkers()) return;
        int pcx = (int) Math.floor(mc.player.getX()) >> 4, pcz = (int) Math.floor(mc.player.getZ()) >> 4;
        Set<Long> cells = new HashSet<>();
        for (int x = pcx - RENDER_DISTANCE_CHUNKS; x <= pcx + RENDER_DISTANCE_CHUNKS; x++) {
            for (int z = pcz - RENDER_DISTANCE_CHUNKS; z <= pcz + RENDER_DISTANCE_CHUNKS; z++) {
                long key = ChunkPos.asLong(x, z);
                if (tracker.shouldDraw(key)) cells.add(key);
            }
        }
        if (cells.isEmpty()) return;
        Projector proj = Projector.create(mc, delta.getGameTimeDeltaPartialTick(true));
        if (proj == null) return;
        int o = opacity.get();
        int sideA = Math.max(8, Math.min(255, o / 3));
        int lineA = Math.max(20, Math.min(255, o));
        int sideC = (sideA << 24) | MARK_RGB;
        int lineC = (lineA << 24) | MARK_RGB;

        proj.begin(g);
        // Fundhoehe: Rahmen um die auffaelligen Sections (zusammenhaengende als ein Rahmen)
        int minSec = mc.level.getMinSectionY();
        if (showHeight.get()) {
            int heightC = (Math.max(20, lineA * 3 / 5) << 24) | MARK_RGB;
            for (long key : cells) {
                long mask = tracker.sectionMask(key);
                double x0 = ChunkPos.getX(key) * 16.0, z0 = ChunkPos.getZ(key) * 16.0;
                for (int i = 1; i < 64; i++) {
                    if ((mask >>> i & 1L) == 0) continue;
                    int j = i;
                    while (j + 1 < 64 && (mask >>> (j + 1) & 1L) != 0) j++;
                    double y0 = (minSec + i - 1) * 16.0, y1 = (minSec + j - 1) * 16.0 + 16;
                    proj.shape(g, new AABB(x0, y0, z0, x0 + 16, y1, z0 + 16), Projector.Shape.LINES, heightC, 0, 1);
                    i = j;
                }
            }
        }
        // Lichtquellen (gelb)
        if (findSources.get()) {
            int srcLine = Theme.WARN, srcFill = Theme.withAlpha(Theme.WARN, 0.3f);
            for (long key : cells) {
                long[] src = sources.get(key);
                if (src == null) continue;
                for (long p : src) {
                    int bx = BlockPos.getX(p), by = BlockPos.getY(p), bz = BlockPos.getZ(p);
                    proj.shape(g, new AABB(bx + 0.2, by + 0.2, bz + 0.2, bx + 0.8, by + 0.8, bz + 0.8),
                            Projector.Shape.BOTH, srcLine, srcFill, 1);
                }
            }
        }
        if (boxStyle.index() == 1) {
            roundedPlates(cells, new PlateSink() {
                @Override
                public void fill(double[] xyz) {
                    proj.polygon(g, xyz, sideC);
                }

                @Override
                public void line(double x1, double y1, double z1, double x2, double y2, double z2) {
                    proj.line(g, x1, y1, z1, x2, y2, z2, lineC, 1);
                }
            });
        } else {
            for (long key : cells) {
                double x0 = ChunkPos.getX(key) * 16.0, z0 = ChunkPos.getZ(key) * 16.0;
                proj.shape(g, new AABB(x0, PLATE_Y0, z0, x0 + 16, PLATE_Y1, z0 + 16), Projector.Shape.BOTH, lineC, sideC, 1);
            }
        }
        proj.end(g);

        // Kleines Schild ueber nahen Funden: Hoehe und Lichtquellen
        if (!showHeight.get()) return;
        Font font = mc.font;
        double ex = proj.eyeX(), ez = proj.eyeZ();
        for (long key : cells) {
            int[] yr = SkyLightTracker.yRange(tracker.sectionMask(key), minSec);
            if (yr == null) continue;
            double cx = ChunkPos.getX(key) * 16.0 + 8, cz = ChunkPos.getZ(key) * 16.0 + 8;
            double dx = cx - ex, dz = cz - ez;
            if (dx * dx + dz * dz > 128 * 128) continue;
            // Schild an der Platte oder am Hoehenrahmen – je nachdem, was naeher an der Kamera liegt
            double frameTop = yr[1] + 1.8, plateY = PLATE_Y1 + 0.8;
            double labelY = Math.abs(proj.eyeY() - plateY) <= Math.abs(proj.eyeY() - frameTop) ? plateY : frameTop;
            float[] sp = proj.toGui(cx, labelY, cz);
            if (!proj.onScreen(sp, 30)) continue;
            long[] src = sources.get(key);
            String t = "Base · Y " + yr[0] + " bis " + yr[1]
                    + (src != null && src.length > 0 ? " · " + src.length + (src.length == 1 ? " Licht" : " Lichter") : "");
            int w = font.width(t) + 8;
            Draw.card(g, (int) sp[0] - w / 2, (int) sp[1] - 7, w, 13, 4f,
                    Theme.withAlpha(Theme.CARD_DARK, 0.85f), Theme.withAlpha(Theme.BAD, 0.8f));
            g.drawString(font, t, (int) sp[0] - w / 2 + 4, (int) sp[1] - 4, Theme.lerp(Theme.BAD, Theme.TEXT, 0.45f), false);
        }
    }

    /** Ziel fuer die Platten-Geometrie (im Spiel der Projector, im Test ein Recorder). */
    interface PlateSink {
        void fill(double[] xyz);

        void line(double x1, double y1, double z1, double x2, double y2, double z2);
    }

    /**
     * Zusammenhaengende Chunks als eine Platte mit runden Ecken: aussen abgerundet,
     * innere Ecken (L-Formen) mit einer Rundung aufgefuellt.
     */
    static void roundedPlates(Set<Long> cells, PlateSink sink) {
        double r = CORNER_RADIUS;
        // Die vier Ecken einer Zelle im Uhrzeigersinn (Blick von oben): NW, NO, SO, SW
        int[][] corners = { { 0, 0 }, { 1, 0 }, { 1, 1 }, { 0, 1 } };
        Set<Long> doneConcave = new HashSet<>();
        for (long key : cells) {
            int cx = ChunkPos.getX(key), cz = ChunkPos.getZ(key);
            double x0 = cx * 16.0, z0 = cz * 16.0;

            // 1. Flaeche: Quadrat, aussen liegende Ecken als Viertelkreis
            List<double[]> pts = new ArrayList<>();
            for (int[] c : corners) {
                int sx = c[0] == 0 ? -1 : 1, sz = c[1] == 0 ? -1 : 1;
                double px = x0 + c[0] * 16.0, pz = z0 + c[1] * 16.0;
                if (convexCorner(cells, cx, cz, sx, sz)) {
                    double ccx = px - sx * r, ccz = pz - sz * r, start = cornerStart(c);
                    for (int i = 0; i <= ARC_STEPS; i++) {
                        double ang = start + Math.PI / 2 * i / ARC_STEPS;
                        pts.add(new double[] { ccx + Math.cos(ang) * r, ccz + Math.sin(ang) * r });
                    }
                } else {
                    pts.add(new double[] { px, pz });
                }
            }
            for (double y : new double[] { PLATE_Y1, PLATE_Y0 }) {
                double[] poly = new double[pts.size() * 3];
                for (int i = 0; i < pts.size(); i++) {
                    poly[i * 3] = pts.get(i)[0];
                    poly[i * 3 + 1] = y;
                    poly[i * 3 + 2] = pts.get(i)[1];
                }
                sink.fill(poly);
            }

            // 2. Gerade Kanten zu fehlenden Nachbarn, an runden Ecken um r gekuerzt
            for (int side = 0; side < 4; side++) {
                int[] a = corners[side], b = corners[(side + 1) % 4];
                int nx = cx + (side == 1 ? 1 : side == 3 ? -1 : 0), nz = cz + (side == 0 ? -1 : side == 2 ? 1 : 0);
                if (cells.contains(ChunkPos.asLong(nx, nz))) continue;
                double ax = x0 + a[0] * 16.0, az = z0 + a[1] * 16.0, bx = x0 + b[0] * 16.0, bz = z0 + b[1] * 16.0;
                double dx = (bx - ax) / 16.0, dz = (bz - az) / 16.0;
                if (roundedEnd(cells, cx, cz, a, side)) { ax += dx * r; az += dz * r; }
                if (roundedEnd(cells, cx, cz, b, side)) { bx -= dx * r; bz -= dz * r; }
                sink.line(ax, PLATE_Y1, az, bx, PLATE_Y1, bz);
                sink.line(ax, PLATE_Y0, az, bx, PLATE_Y0, bz);
            }

            // 3. Aussen-Rundungen als Linie
            for (int[] c : corners) {
                int sx = c[0] == 0 ? -1 : 1, sz = c[1] == 0 ? -1 : 1;
                if (!convexCorner(cells, cx, cz, sx, sz)) continue;
                double ccx = x0 + c[0] * 16.0 - sx * r, ccz = z0 + c[1] * 16.0 - sz * r, start = cornerStart(c);
                for (int i = 0; i < ARC_STEPS; i++) {
                    double a0 = start + Math.PI / 2 * i / ARC_STEPS, a1 = start + Math.PI / 2 * (i + 1) / ARC_STEPS;
                    for (double y : new double[] { PLATE_Y1, PLATE_Y0 }) {
                        sink.line(ccx + Math.cos(a0) * r, y, ccz + Math.sin(a0) * r,
                                ccx + Math.cos(a1) * r, y, ccz + Math.sin(a1) * r);
                    }
                }
            }

            // 4. Innere Ecken (drei von vier Zellen belegt): Rundung in die freie Zelle hinein
            for (int[] c : corners) {
                int sx = c[0] == 0 ? -1 : 1, sz = c[1] == 0 ? -1 : 1;
                if (!concaveCorner(cells, cx, cz, sx, sz)) continue;
                double px = x0 + c[0] * 16.0, pz = z0 + c[1] * 16.0;
                long pkey = ChunkPos.asLong((int) Math.round(px), (int) Math.round(pz));
                if (!doneConcave.add(pkey)) continue;
                concaveFillet(sink, px, pz, sx, sz, r);
            }
        }
    }

    /** Ecke (sx, sz) der Zelle liegt aussen: beide angrenzenden Nachbarn fehlen. */
    private static boolean convexCorner(Set<Long> cells, int cx, int cz, int sx, int sz) {
        return !cells.contains(ChunkPos.asLong(cx + sx, cz)) && !cells.contains(ChunkPos.asLong(cx, cz + sz));
    }

    /** Ecke (sx, sz) ist eine innere Ecke: beide Nachbarn da, die diagonale Zelle frei. */
    private static boolean concaveCorner(Set<Long> cells, int cx, int cz, int sx, int sz) {
        return cells.contains(ChunkPos.asLong(cx + sx, cz)) && cells.contains(ChunkPos.asLong(cx, cz + sz))
                && !cells.contains(ChunkPos.asLong(cx + sx, cz + sz));
    }

    /**
     * Endet die Aussenkante `side` an Ecke c gerundet? Nein nur dann, wenn die Kante gerade in die
     * Nachbarzelle weiterlaeuft (anderer Nachbar an dieser Ecke da, Diagonale frei).
     */
    private static boolean roundedEnd(Set<Long> cells, int cx, int cz, int[] c, int side) {
        int sx = c[0] == 0 ? -1 : 1, sz = c[1] == 0 ? -1 : 1;
        // Seiten 0 (Nord) und 2 (Sued) laufen in x-Richtung → der andere Nachbar liegt in x
        boolean alongX = side == 0 || side == 2;
        boolean other = alongX ? cells.contains(ChunkPos.asLong(cx + sx, cz)) : cells.contains(ChunkPos.asLong(cx, cz + sz));
        boolean diag = cells.contains(ChunkPos.asLong(cx + sx, cz + sz));
        return !other || diag;
    }

    /** Startwinkel des Viertelkreises fuer Ecke c (Bogen in Umlaufrichtung). */
    private static double cornerStart(int[] c) {
        if (c[0] == 0 && c[1] == 0) return Math.PI;       // NW: von West nach Nord
        if (c[0] == 1 && c[1] == 0) return -Math.PI / 2;  // NO: von Nord nach Ost
        if (c[0] == 1) return 0;                          // SO: von Ost nach Sued
        return Math.PI / 2;                               // SW: von Sued nach West
    }

    /**
     * Innere Ecke am Punkt (px, pz) mit freier Diagonalzelle in Richtung (sx, sz):
     * gefuellt wird das Stueck zwischen den beiden Kanten und einem Viertelkreis um (px+sx*r, pz+sz*r).
     */
    private static void concaveFillet(PlateSink sink, double px, double pz, int sx, int sz, double r) {
        double ccx = px + sx * r, ccz = pz + sz * r;
        double[][] arc = new double[ARC_STEPS + 1][];
        // Bogen von (px + sx*r, pz) bis (px, pz + sz*r)
        double a0 = Math.atan2(-sz, 0), a1 = Math.atan2(0, -sx);
        double d = a1 - a0;
        while (d > Math.PI) d -= 2 * Math.PI;
        while (d < -Math.PI) d += 2 * Math.PI;
        for (int i = 0; i <= ARC_STEPS; i++) {
            double ang = a0 + d * i / ARC_STEPS;
            arc[i] = new double[] { ccx + Math.cos(ang) * r, ccz + Math.sin(ang) * r };
        }
        for (double y : new double[] { PLATE_Y1, PLATE_Y0 }) {
            for (int i = 0; i < ARC_STEPS; i++) {
                sink.fill(new double[] { px, y, pz, arc[i][0], y, arc[i][1], arc[i + 1][0], y, arc[i + 1][1] });
                sink.line(arc[i][0], y, arc[i][1], arc[i + 1][0], y, arc[i + 1][1]);
            }
        }
    }

    @Override
    public void renderOverlay(Minecraft mc, GuiGraphics g, DeltaTracker delta) {
        if (!statusHud.get() || (!rtpRunning && crownState == CrownState.IDLE && !reconnectPending)) return;
        Font font = mc.font;
        String a = "RTP";
        String b;
        int accent = Theme.ACCENT_2;
        int n = tracker.markerCount();
        if (crownState == CrownState.WAITING_CONFIRMATION) {
            b = "Crown · bestätige Fund …";
        } else if (crownState == CrownState.COUNTDOWN) {
            b = crownCountdownTicks > 0 ? "Crown · weiter in " + Math.max(1, (crownCountdownTicks + 19) / 20) + " s"
                    : "Crown · bleibt an der Base";
        } else {
            List<String> cmds = activeRtpCommands();
            String next = cmds.isEmpty() ? "keine Region" : "/" + cmds.get(rtpIndex % cmds.size());
            b = cmds.isEmpty() ? "keine Region aktiv" : "nächstes: " + next + " in " + Math.max(0, (rtpTimer + 19) / 20)
                    + " s · " + n + (n == 1 ? " Base" : " Basen");
            accent = Theme.ACCENT;
        }
        int w = font.width(a) + font.width(b) + 12 * 2 + 10;
        int x = (g.guiWidth() - w) / 2;
        int y = ObsidianClient.freecam().isActive() ? 26 : 6;
        Draw.card(g, x, y, w, 16, 8f, Theme.withAlpha(Theme.CARD_DARK, 0.9f), Theme.withAlpha(accent, 0.7f));
        g.drawString(font, a, x + 12, y + 4, accent, false);
        Draw.circle(g, x + 12 + font.width(a) + 5, y + 8, 2.5f, Theme.FAINT);
        g.drawString(font, b, x + 12 + font.width(a) + 10, y + 4, Theme.TEXT, false);
    }
}
