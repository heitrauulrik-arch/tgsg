package dev.obsidian.client.module;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.network.protocol.game.ClientboundLightUpdatePacketData;
import net.minecraft.world.level.ChunkPos;

import java.util.ArrayDeque;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Erkennung des Activity Inspectors: wertet die Himmelslicht-Daten aus, die der Server mit jedem
 * Chunk und jedem Licht-Update schickt – noch bevor der Client sie verarbeitet.
 *
 * Jede Section (16 Bloecke hoch) wird eingeordnet: Daten vorhanden und gemischt, komplett 0,
 * komplett 15, als "leer" markiert oder gar nicht mitgeschickt. Unberuehrte Hoehlen haben in der Regel
 * gar keine eigenen Himmelslicht-Daten. Wird unter der Erde gebaut oder gegraben, legt der Server fuer
 * die Section ein Lichtfeld an – ist dort danach alles dunkel, kommt ein Feld voller Nullen an.
 * Genau diese Signatur (Section komplett unter Y 62, Daten vorhanden, alles 0) meldet der Inspector.
 *
 * Gefundene Chunks werden pro Server und Dimension gemerkt (auch ueber Reconnects), damit derselbe
 * Chunk nicht zweimal meldet und die Markierung bleibt.
 */
public final class SkyLightTracker {
    public enum SectionState { NORMAL, EMPTY_MASK, ZEROED_PRESENT, UNIFORM_MAX, UNKNOWN }

    /** Sections, deren Oberkante darunter liegt, zaehlen als "unter der Erde". */
    public static final int BASE_DETECT_CEILING_Y = 62;
    public static final int ALERT_MIN_Y = -64;
    public static final int ALERT_MAX_Y = 184;

    private static final int NIBBLES_PER_SECTION = 2048;
    private static final int MAX_PENDING = 2048;
    private static final int MAX_DRAIN_PER_TICK = 4096;
    private static final int KEEP_RADIUS_CHUNKS = 32;
    private static final int MAX_WORLDS = 8;
    private static final int MAX_CHUNKS_PER_WORLD = 1024;

    /** Bereits eingeordnete Lichtdaten eines Pakets, wartet auf den naechsten Tick. */
    private record Pending(int chunkX, int chunkZ, SectionState[] sky) {}

    /** Letzter bekannter Stand eines Chunks (Index 0 = Section unter der Welt, wie im Paket). */
    public static final class Snapshot {
        public final int chunkX, chunkZ, sectionCount, bottomSectionY;
        public final SectionState[] sky;

        Snapshot(int chunkX, int chunkZ, int sectionCount, int bottomSectionY) {
            this.chunkX = chunkX;
            this.chunkZ = chunkZ;
            this.sectionCount = sectionCount;
            this.bottomSectionY = bottomSectionY;
            this.sky = new SectionState[sectionCount + 2];
            java.util.Arrays.fill(sky, SectionState.UNKNOWN);
        }
    }

    /** Callback fuer einen neu gefundenen Chunk. */
    public interface Listener {
        void onChunkSpotted(int chunkX, int chunkZ);
    }

    private final ArrayDeque<Pending> queue = new ArrayDeque<>();
    private long dropped = 0;
    private final Map<Long, Snapshot> snapshots = new HashMap<>();
    private final Set<Long> alerted = new HashSet<>();

    /**
     * Gemerkte Funde: Welt-Schluessel → (Chunk → Maske der auffaelligen Sections), aelteste zuerst.
     * Die zuletzt benutzten Welten bleiben.
     */
    private final LinkedHashMap<String, LinkedHashMap<Long, Long>> worlds = new LinkedHashMap<>(16, 0.75f, true);
    private LinkedHashMap<Long, Long> current = null;
    private ClientLevel lastWorld = null;

    // ---------------- Einordnung ----------------

    /** Ein Himmelslicht-Feld (2048 Bytes = 4096 Werte zu je 4 Bit) einordnen. */
    public static SectionState classifyPayload(byte[] data) {
        if (data == null || data.length != NIBBLES_PER_SECTION) return SectionState.UNKNOWN;
        boolean allZero = true, allMax = true;
        for (byte b : data) {
            if (b != 0) allZero = false;
            if (b != (byte) 0xFF) allMax = false;
            if (!allZero && !allMax) return SectionState.NORMAL;
        }
        if (allZero) return SectionState.ZEROED_PRESENT;
        if (allMax) return SectionState.UNIFORM_MAX;
        return SectionState.NORMAL;
    }

    /**
     * Die Himmelslicht-Spur eines Pakets einordnen. Nicht mitgeschickte Sections bleiben null
     * (= alter Stand bleibt erhalten).
     */
    public static SectionState[] classifyTrack(BitSet mask, BitSet emptyMask, List<byte[]> updates, int count) {
        SectionState[] out = new SectionState[count];
        int next = 0;
        for (int i = 0; i < count; i++) {
            if (mask.get(i)) {
                out[i] = classifyPayload(next < updates.size() ? updates.get(next) : null);
                next++;
            } else if (emptyMask.get(i)) {
                out[i] = SectionState.EMPTY_MASK;
            }
        }
        return out;
    }

    public static SectionState[] classifySky(ClientboundLightUpdatePacketData data, int sectionCount) {
        return classifyTrack(data.getSkyYMask(), data.getEmptySkyYMask(), data.getSkyUpdates(), sectionCount + 2);
    }

    /** Hat dieser Stand die Base-Signatur? (Section komplett unter Y 62 mit Nullen-Feld.) */
    public static boolean hasBaseSignal(Snapshot s) {
        for (int i = 1; i < s.sectionCount + 1; i++) {
            int top = (s.bottomSectionY + i - 1) * 16 + 15;
            if (top < BASE_DETECT_CEILING_Y && s.sky[i] == SectionState.ZEROED_PRESENT) return true;
        }
        return false;
    }

    /** Wie hasBaseSignal, aber mit der Hoehen-Begrenzung fuer Meldungen. */
    static boolean alertSignal(Snapshot s) {
        return signalMask(s) != 0;
    }

    /** Bit i gesetzt = Section mit Paket-Index i hat die Signatur (Index 1 = unterste Section der Welt). */
    public static long signalMask(Snapshot s) {
        long mask = 0;
        for (int i = 1; i < s.sectionCount + 1 && i < 64; i++) {
            int bottom = (s.bottomSectionY + i - 1) * 16;
            int top = bottom + 15;
            if (top >= ALERT_MIN_Y && bottom <= ALERT_MAX_Y && top < BASE_DETECT_CEILING_Y
                    && s.sky[i] == SectionState.ZEROED_PRESENT) mask |= 1L << i;
        }
        return mask;
    }

    // ---------------- Pakete annehmen ----------------

    /** Aus dem Paket-Mixin (Spiel-Thread, bevor das Paket angewendet wird). */
    public void offer(Minecraft mc, int chunkX, int chunkZ, ClientboundLightUpdatePacketData data) {
        if (data == null) return;
        sync(mc, mc.level);
        if (mc.level == null || mc.player == null || mc.player.getY() < 0) return;
        Pending p = new Pending(chunkX, chunkZ, classifySky(data, mc.level.getSectionsCount()));
        synchronized (queue) {
            if (queue.size() >= MAX_PENDING) {
                queue.pollFirst();
                dropped++;
            }
            queue.addLast(p);
        }
    }

    // ---------------- Tick ----------------

    public void tick(Minecraft mc, Listener listener) {
        ClientLevel level = mc.level;
        sync(mc, level);
        if (level == null) return;
        if (mc.player == null || mc.player.getY() < 0) {
            if (!snapshots.isEmpty() || pendingCount() > 0) clear();
            return;
        }
        int pcx = mc.player.getBlockX() >> 4, pcz = mc.player.getBlockZ() >> 4;
        prune(level, pcx, pcz);
        int sectionCount = level.getSectionsCount(), bottom = level.getMinSectionY();
        for (int i = 0; i < MAX_DRAIN_PER_TICK; i++) {
            Pending p;
            synchronized (queue) {
                p = queue.pollFirst();
            }
            if (p == null) break;
            if (!withinRadius(p.chunkX(), p.chunkZ(), pcx, pcz)) continue;
            if (!level.getChunkSource().hasChunk(p.chunkX(), p.chunkZ())) continue;
            ingest(p, sectionCount, bottom, listener);
        }
    }

    private static boolean withinRadius(int x, int z, int cx, int cz) {
        return Math.abs((long) x - cx) <= KEEP_RADIUS_CHUNKS && Math.abs((long) z - cz) <= KEEP_RADIUS_CHUNKS;
    }

    private void prune(ClientLevel level, int pcx, int pcz) {
        Iterator<Map.Entry<Long, Snapshot>> it = snapshots.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Long, Snapshot> e = it.next();
            Snapshot s = e.getValue();
            if (withinRadius(s.chunkX, s.chunkZ, pcx, pcz) && level.getChunkSource().hasChunk(s.chunkX, s.chunkZ)) continue;
            alerted.remove(e.getKey());
            it.remove();
        }
    }

    private void ingest(Pending p, int sectionCount, int bottomSectionY, Listener listener) {
        long key = ChunkPos.asLong(p.chunkX(), p.chunkZ());
        Snapshot s = snapshots.get(key);
        if (s == null || s.sectionCount != sectionCount || s.bottomSectionY != bottomSectionY) {
            s = new Snapshot(p.chunkX(), p.chunkZ(), sectionCount, bottomSectionY);
            snapshots.put(key, s);
        }
        SectionState[] in = p.sky();
        for (int i = 0; i < Math.min(in.length, s.sky.length); i++) {
            if (in[i] != null) s.sky[i] = in[i];
        }
        long mask = signalMask(s);
        if (mask != 0 && isMarked(key)) {
            // Schon bekannt: nur die Hoehen-Info aktuell halten
            current.put(key, current.get(key) | mask);
            return;
        }
        if (alerted.contains(key) || isMarked(key)) return;
        if (mask == 0) return;
        alerted.add(key);
        remember(key, mask);
        if (listener != null) listener.onChunkSpotted(p.chunkX(), p.chunkZ());
    }

    // ---------------- Welt / Aufraeumen ----------------

    /** Bei neuer Welt: Cache leeren und die Fund-Liste dieses Servers/dieser Dimension waehlen. */
    public void sync(Minecraft mc, ClientLevel level) {
        if (level == lastWorld) return;
        clear();
        lastWorld = level;
        if (level == null) {
            current = null;
            return;
        }
        String server;
        ServerData sd = mc.getCurrentServer();
        if (sd != null) server = "server:" + sd.ip;
        else if (mc.getSingleplayerServer() != null) server = "local:" + System.identityHashCode(mc.getSingleplayerServer());
        else {
            current = null;
            return;
        }
        String key = server + "|" + level.dimension();
        current = worlds.computeIfAbsent(key, k -> new LinkedHashMap<>());
        while (worlds.size() > MAX_WORLDS) {
            Iterator<String> it = worlds.keySet().iterator();
            it.next();
            it.remove();
        }
    }

    /** Verbindung weg: Cache leeren, gemerkte Funde behalten. */
    public void disconnect() {
        clear();
        lastWorld = null;
        current = null;
    }

    /** Cache und Warteschlange leeren (die gemerkten Funde bleiben). */
    public void clear() {
        snapshots.clear();
        alerted.clear();
        synchronized (queue) {
            queue.clear();
        }
    }

    public void onChunkUnloaded(int chunkX, int chunkZ) {
        long key = ChunkPos.asLong(chunkX, chunkZ);
        snapshots.remove(key);
        alerted.remove(key);
        synchronized (queue) {
            queue.removeIf(p -> p.chunkX() == chunkX && p.chunkZ() == chunkZ);
        }
    }

    private void remember(long key, long mask) {
        if (current == null) return;
        Long old = current.remove(key);
        if (old == null && current.size() >= MAX_CHUNKS_PER_WORLD) {
            Iterator<Long> it = current.keySet().iterator();
            it.next();
            it.remove();
        }
        current.put(key, mask | (old == null ? 0 : old));
    }

    /** Alle gemerkten Funde dieses Servers vergessen. */
    public void forgetMarkers() {
        if (current != null) current.clear();
        alerted.clear();
    }

    // ---------------- Abfragen ----------------

    public boolean isMarked(long key) {
        return current != null && current.containsKey(key);
    }

    /** Alle gemerkten Funde dieses Servers/dieser Dimension. */
    public java.util.Collection<Long> markedKeys() {
        return current == null ? java.util.List.of() : current.keySet();
    }

    /** Maske der auffaelligen Sections eines Chunks (aktueller Stand oder gemerkt), 0 = unbekannt. */
    public long sectionMask(long key) {
        Snapshot s = snapshots.get(key);
        long live = s == null ? 0 : signalMask(s);
        if (live != 0) return live;
        Long m = current == null ? null : current.get(key);
        return m == null ? 0 : m;
    }

    /** Y-Bereich {unten, oben} der auffaelligen Sections, oder null. */
    public static int[] yRange(long mask, int minSectionY) {
        if (mask == 0) return null;
        int lo = Long.numberOfTrailingZeros(mask), hi = 63 - Long.numberOfLeadingZeros(mask);
        return new int[] { (minSectionY + lo - 1) * 16, (minSectionY + hi - 1) * 16 + 15 };
    }

    public boolean isAlerted(long key) {
        return alerted.contains(key);
    }

    public boolean hasRetainedMarkers() {
        return current != null && !current.isEmpty();
    }

    public int markerCount() {
        return current == null ? 0 : current.size();
    }

    public Snapshot snapshot(long key) {
        return snapshots.get(key);
    }

    public boolean hasSnapshots() {
        return !snapshots.isEmpty();
    }

    public int snapshotCount() {
        return snapshots.size();
    }

    public int pendingCount() {
        synchronized (queue) {
            return queue.size();
        }
    }

    public long droppedCount() {
        return dropped;
    }

    /** Soll dieser Chunk markiert werden? */
    public boolean shouldDraw(long key) {
        if (isMarked(key) || alerted.contains(key)) return true;
        Snapshot s = snapshots.get(key);
        return s != null && hasBaseSignal(s);
    }
}
