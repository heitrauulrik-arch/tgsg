package dev.obsidian.client.module;

import dev.obsidian.client.render.Notifications;
import dev.obsidian.client.render.Projector;
import dev.obsidian.client.render.Theme;
import dev.obsidian.client.setting.ActionSetting;
import dev.obsidian.client.setting.BoolSetting;
import dev.obsidian.client.setting.ColorToggleSetting;
import dev.obsidian.client.setting.IntSetting;
import dev.obsidian.client.setting.ModeSetting;
import dev.obsidian.client.setting.Section;
import dev.obsidian.client.setting.Setting;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Block ESP nach Meteor-Vorbild: ausgewaehlte Bloecke leuchten in eigener Farbe durch Waende.
 * Zusammenhaengende Bloecke derselben Art (Erzadern, Doppelkisten, Betten) werden als EINE
 * Form gezeichnet – ohne innere Kanten. Block-Updates vom Server kommen sofort an.
 */
public class BlockEsp extends Module {
    /** Ein Eintrag in der Blockliste. */
    private record Entry(ColorToggleSetting setting, Predicate<Block> matches) {}

    private final List<Entry> entries = new ArrayList<>();

    private final ModeSetting shape = new ModeSetting("Form", 2, "Linien", "Flächen", "Beides");
    private final IntSetting fill = new IntSetting("Füllung", 25, 0, 100, 5, "%", "%");
    private final IntSetting lineWidth = new IntSetting("Linienstärke", 2, 1, 4, 1, "px", "px");
    private final BoolSetting group = new BoolSetting("Gruppen als eine Form", true);
    private final BoolSetting tracers = new BoolSetting("Tracers", false);
    private final IntSetting range = new IntSetting("Reichweite", 96, 16, 256, 16, "Block", "Blöcke");
    private final IntSetting max = new IntSetting("Max. Anzeigen", 512, 64, 2048, 64, "Stück", "Stück");

    /** Fundstellen je Chunk: gepackte BlockPos → Eintrags-Index. */
    private final Map<Long, Map<Long, Integer>> found = new HashMap<>();
    private final Set<Long> loaded = new HashSet<>();
    private final ArrayDeque<Long> queue = new ArrayDeque<>();
    private final Set<Long> queued = new HashSet<>();
    /** Welcher Eintrag passt zu welchem Block? (wird bei Aenderungen der Auswahl geleert) */
    private final Map<Block, Integer> indexCache = new IdentityHashMap<>();
    private int signature = -1;
    private int tickCounter = 0;
    private int lastDrawn = 0, lastTotal = 0;

    public BlockEsp() {
        super("Block ESP", "Erze, Kisten & Spawner leuchten durch Wände.", Icon.BLOCK, false);
        add("Diamanterz", 0xFF6FD3FF, true, Blocks.DIAMOND_ORE, Blocks.DEEPSLATE_DIAMOND_ORE);
        add("Antiker Schutt", 0xFFC27A4A, true, Blocks.ANCIENT_DEBRIS);
        add("Smaragderz", 0xFF3DDC84, false, Blocks.EMERALD_ORE, Blocks.DEEPSLATE_EMERALD_ORE);
        add("Golderz", 0xFFFFD24D, false, Blocks.GOLD_ORE, Blocks.DEEPSLATE_GOLD_ORE, Blocks.NETHER_GOLD_ORE);
        add("Eisenerz", 0xFFE8C9A6, false, Blocks.IRON_ORE, Blocks.DEEPSLATE_IRON_ORE);
        add("Lapiserz", 0xFF3B6BFF, false, Blocks.LAPIS_ORE, Blocks.DEEPSLATE_LAPIS_ORE);
        add("Redstone-Erz", 0xFFFF3B3B, false, Blocks.REDSTONE_ORE, Blocks.DEEPSLATE_REDSTONE_ORE);
        add("Spawner", 0xFFFF4D4D, true, Blocks.SPAWNER, Blocks.TRIAL_SPAWNER);
        add("Kisten & Fässer", 0xFFFF9F43, false, Blocks.CHEST, Blocks.TRAPPED_CHEST, Blocks.BARREL);
        addPredicate("Shulker-Kisten", 0xFFE0418F, false, b -> b instanceof ShulkerBoxBlock);
        add("Ender-Kiste", 0xFF9B5CFF, false, Blocks.ENDER_CHEST);
        addPredicate("Betten", 0xFFFF8FA3, false, b -> b instanceof BedBlock);
        add("Öfen & Werkbänke", 0xFFB8B2C8, false, Blocks.FURNACE, Blocks.BLAST_FURNACE, Blocks.SMOKER, Blocks.CRAFTING_TABLE);
        add("Nether-Portal", 0xFFC23CF0, false, Blocks.NETHER_PORTAL);
        add("Endportal-Rahmen", 0xFF8EE6B0, false, Blocks.END_PORTAL_FRAME);

        List<Setting> list = new ArrayList<>();
        for (Entry e : entries) list.add(e.setting());
        sections.add(new Section("Blöcke", list, null, false));
        sections.add(new Section("Darstellung", shape, fill, lineWidth, group, tracers)
                .withNote("Gruppen als eine Form: Erzadern, Doppelkisten und Betten bekommen einen gemeinsamen Umriss "
                        + "ohne Kanten im Inneren – wie beim Meteor Client."));
        sections.add(new Section("Suche", range, max,
                new ActionSetting("Alles neu scannen", "Neu", this::rescanAll))
                .withNote("Abgebaute oder neu gesetzte Blöcke werden sofort übernommen. Nahe Chunks werden "
                        + "zusätzlich alle 2 s geprüft."));
    }

    private void add(String name, int color, boolean on, Block... blocks) {
        Set<Block> set = Set.of(blocks);
        entries.add(new Entry(new ColorToggleSetting(name, color, on), set::contains));
    }

    private void addPredicate(String name, int color, boolean on, Predicate<Block> p) {
        entries.add(new Entry(new ColorToggleSetting(name, color, on), p));
    }

    private int currentSignature() {
        int sig = 0;
        for (int i = 0; i < entries.size(); i++) if (entries.get(i).setting().enabled()) sig |= 1 << i;
        return sig;
    }

    /** Index des ersten aktiven Eintrags fuer diesen Block, sonst -1. */
    private int indexOf(Block b) {
        Integer c = indexCache.get(b);
        if (c != null) return c;
        int idx = -1;
        for (int i = 0; i < entries.size(); i++) {
            Entry e = entries.get(i);
            if (e.setting().enabled() && e.matches().test(b)) {
                idx = i;
                break;
            }
        }
        indexCache.put(b, idx);
        return idx;
    }

    @Override
    public String status() {
        if (lastTotal == 0) return loaded.isEmpty() ? "wartet auf Chunks" : "nichts in Reichweite";
        return lastTotal == 1 ? "1 Block" : lastTotal + " Blöcke";
    }

    // ---------- Chunks ----------

    public void onChunkLoad(LevelChunk chunk) {
        long key = chunk.getPos().toLong();
        loaded.add(key);
        enqueue(key);
    }

    public void onChunkUnload(LevelChunk chunk) {
        long key = chunk.getPos().toLong();
        loaded.remove(key);
        found.remove(key);
        queued.remove(key);
    }

    public void reset() {
        found.clear();
        loaded.clear();
        queue.clear();
        queued.clear();
    }

    private void enqueue(long key) {
        if (queued.add(key)) queue.add(key);
    }

    private void rescanAll() {
        found.clear();
        for (long key : loaded) enqueue(key);
        Notifications.push("Block ESP", loaded.size() + " Chunks werden neu gescannt", Theme.ACCENT);
    }

    @Override
    protected void onEnable(Minecraft mc) {
        found.clear();
        indexCache.clear();
        signature = currentSignature();
        for (long key : loaded) enqueue(key);
    }

    /** Aus WorldEvents: ein Block hat sich geaendert – Fundliste direkt anpassen. */
    public void onServerBlockChange(BlockPos pos, BlockState oldState, BlockState newState) {
        if (!isEnabled()) return;
        long chunk = ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4);
        Map<Long, Integer> map = found.get(chunk);
        if (map == null) return; // noch nicht gescannt – kommt beim Scan mit
        int idx = indexOf(newState.getBlock());
        long key = pos.asLong();
        if (idx >= 0) map.put(key, idx);
        else map.remove(key);
    }

    @Override
    public void onTick(Minecraft mc) {
        ClientLevel level = mc.level;
        if (level == null || mc.player == null) return;
        tickCounter++;

        int sig = currentSignature();
        if (sig != signature) {
            signature = sig;
            indexCache.clear();
            found.clear();
            queue.clear();
            queued.clear();
            for (long key : loaded) enqueue(key);
        }

        // Nahe Chunks alle 2 s neu (fuer eigene Aenderungen, die nicht als Server-Update kommen)
        if (tickCounter % 40 == 0) {
            ChunkPos here = mc.player.chunkPosition();
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    long key = ChunkPos.asLong(here.x + dx, here.z + dz);
                    if (loaded.contains(key)) enqueue(key);
                }
            }
        }

        // Zeitbudget statt fester Anzahl: max. ~3 ms pro Tick, damit es nie ruckelt
        long start = System.nanoTime();
        int done = 0;
        while (!queue.isEmpty() && done < 16 && System.nanoTime() - start < 3_000_000L) {
            long key = queue.poll();
            if (!queued.remove(key)) continue;
            int cx = ChunkPos.getX(key), cz = ChunkPos.getZ(key);
            if (!level.getChunkSource().hasChunk(cx, cz)) continue;
            found.put(key, scan(level.getChunk(cx, cz)));
            done++;
        }
    }

    private Map<Long, Integer> scan(LevelChunk chunk) {
        Map<Long, Integer> out = new HashMap<>();
        if (signature == 0) return out;
        Predicate<BlockState> any = s -> indexOf(s.getBlock()) >= 0;
        int baseX = chunk.getPos().getMinBlockX();
        int baseZ = chunk.getPos().getMinBlockZ();
        LevelChunkSection[] sections = chunk.getSections();
        for (int i = 0; i < sections.length; i++) {
            LevelChunkSection section = sections[i];
            if (section == null || section.hasOnlyAir() || !section.maybeHas(any)) continue;
            int by = chunk.getSectionYFromSectionIndex(i) * 16;
            for (int ly = 0; ly < 16; ly++) {
                for (int lx = 0; lx < 16; lx++) {
                    for (int lz = 0; lz < 16; lz++) {
                        int idx = indexOf(section.getBlockState(lx, ly, lz).getBlock());
                        if (idx >= 0) out.put(BlockPos.asLong(baseX + lx, by + ly, baseZ + lz), idx);
                    }
                }
            }
        }
        return out;
    }

    /** Eintrags-Index an einer Position (-1 = nichts). */
    private int at(int x, int y, int z) {
        Map<Long, Integer> map = found.get(ChunkPos.asLong(x >> 4, z >> 4));
        if (map == null) return -1;
        Integer v = map.get(BlockPos.asLong(x, y, z));
        return v == null ? -1 : v;
    }

    // ---------- Zeichnen ----------

    /** Richtungen der 6 Seiten (gleiche Reihenfolge wie Projector.WEST..SOUTH). */
    private static final int[][] SIDE = { { -1, 0, 0 }, { 1, 0, 0 }, { 0, -1, 0 }, { 0, 1, 0 }, { 0, 0, -1 }, { 0, 0, 1 } };
    /**
     * Die 12 Kanten eines Blocks: zwei angrenzende Seiten + Start-/Endpunkt (0/1 je Achse).
     * Eine Kante wird gezeichnet, wenn beide Seiten frei sind (Aussenkante) oder beide belegt
     * sind, die Diagonale aber nicht (Innenecke). Sonst liegt sie mitten in einer Flaeche.
     */
    private static final int[][] EDGES = {
            // entlang X
            { Projector.DOWN, Projector.NORTH, 0, 0, 0, 1, 0, 0 },
            { Projector.DOWN, Projector.SOUTH, 0, 0, 1, 1, 0, 1 },
            { Projector.UP, Projector.NORTH, 0, 1, 0, 1, 1, 0 },
            { Projector.UP, Projector.SOUTH, 0, 1, 1, 1, 1, 1 },
            // entlang Y
            { Projector.WEST, Projector.NORTH, 0, 0, 0, 0, 1, 0 },
            { Projector.EAST, Projector.NORTH, 1, 0, 0, 1, 1, 0 },
            { Projector.WEST, Projector.SOUTH, 0, 0, 1, 0, 1, 1 },
            { Projector.EAST, Projector.SOUTH, 1, 0, 1, 1, 1, 1 },
            // entlang Z
            { Projector.WEST, Projector.DOWN, 0, 0, 0, 0, 0, 1 },
            { Projector.EAST, Projector.DOWN, 1, 0, 0, 1, 0, 1 },
            { Projector.WEST, Projector.UP, 0, 1, 0, 0, 1, 1 },
            { Projector.EAST, Projector.UP, 1, 1, 0, 1, 1, 1 },
    };

    @Override
    public void renderWorld(Minecraft mc, GuiGraphics g, DeltaTracker delta) {
        if (mc.player == null || found.isEmpty()) {
            lastTotal = 0;
            return;
        }
        Projector proj = Projector.create(mc, delta.getGameTimeDeltaPartialTick(true));
        if (proj == null) return;
        double ex = proj.eyeX(), ey = proj.eyeY(), ez = proj.eyeZ();
        double r = range.get();
        double r2 = r * r;
        int chunkR = (int) Math.ceil(r / 16.0) + 1;
        int hx = (int) Math.floor(ex) >> 4, hz = (int) Math.floor(ez) >> 4;

        // 1. Alles in Reichweite sammeln, nach Abstand sortieren (die naechsten zuerst)
        List<long[]> cand = new ArrayList<>();
        for (int dx = -chunkR; dx <= chunkR; dx++) {
            for (int dz = -chunkR; dz <= chunkR; dz++) {
                Map<Long, Integer> map = found.get(ChunkPos.asLong(hx + dx, hz + dz));
                if (map == null || map.isEmpty()) continue;
                for (Map.Entry<Long, Integer> f : map.entrySet()) {
                    long p = f.getKey();
                    int x = BlockPos.getX(p), y = BlockPos.getY(p), z = BlockPos.getZ(p);
                    double ddx = x + 0.5 - ex, ddy = y + 0.5 - ey, ddz = z + 0.5 - ez;
                    double d2 = ddx * ddx + ddy * ddy + ddz * ddz;
                    if (d2 > r2) continue;
                    cand.add(new long[] { p, f.getValue(), Double.doubleToRawLongBits(d2) });
                }
            }
        }
        lastTotal = cand.size();
        if (cand.isEmpty()) return;
        cand.sort((a, b) -> Double.compare(Double.longBitsToDouble(a[2]), Double.longBitsToDouble(b[2])));
        int n = Math.min(cand.size(), max.get());
        lastDrawn = n;

        Projector.Shape form = Projector.Shape.values()[shape.index()];
        float fillA = fill.get() / 100f;
        int w = lineWidth.get();
        boolean merge = group.get();
        Vec3 tracerStart = proj.inFront(1.0);

        proj.begin(g);
        // Weit weg zuerst zeichnen, damit nahe Bloecke oben liegen
        for (int i = n - 1; i >= 0; i--) {
            long[] c = cand.get(i);
            int idx = (int) c[1];
            int x = BlockPos.getX(c[0]), y = BlockPos.getY(c[0]), z = BlockPos.getZ(c[0]);
            int color = entries.get(idx).setting().color;
            // In der Ferne leicht ausblenden, damit es nicht ueberlaedt
            double dist = Math.sqrt(Double.longBitsToDouble(c[2]));
            float far = (float) Math.max(0.45, 1.0 - Math.max(0, dist - r * 0.6) / (r * 0.4) * 0.55);
            int lineC = Theme.withAlpha(color, far);
            int sideC = Theme.withAlpha(color, fillA * far);

            int mask = 0;
            if (merge) {
                for (int s = 0; s < 6; s++) {
                    if (at(x + SIDE[s][0], y + SIDE[s][1], z + SIDE[s][2]) == idx) mask |= 1 << s;
                }
            }
            if (form != Projector.Shape.LINES) {
                for (int s = 0; s < 6; s++) {
                    if ((mask & (1 << s)) != 0) continue;
                    if (proj.faces(s, x, y, z, x + 1, y + 1, z + 1)) proj.face(g, s, x, y, z, x + 1, y + 1, z + 1, sideC);
                }
            }
            if (form != Projector.Shape.SIDES) {
                for (int[] e : EDGES) {
                    boolean na = (mask & (1 << e[0])) != 0, nb = (mask & (1 << e[1])) != 0;
                    boolean draw;
                    if (!na && !nb) draw = true;
                    else if (na && nb) {
                        int[] a = SIDE[e[0]], b = SIDE[e[1]];
                        draw = at(x + a[0] + b[0], y + a[1] + b[1], z + a[2] + b[2]) != idx;
                    } else draw = false;
                    if (draw) proj.line(g, x + e[2], y + e[3], z + e[4], x + e[5], y + e[6], z + e[7], lineC, w);
                }
            }
            if (tracers.get()) {
                // Pro zusammenhaengender Gruppe moeglichst nur ein Tracer: nur Bloecke ohne
                // "kleineren" Nachbarn (unten / Westen / Norden) bekommen einen.
                boolean first = !merge || ((mask & ((1 << Projector.WEST) | (1 << Projector.DOWN) | (1 << Projector.NORTH))) == 0);
                if (first) proj.line(g, tracerStart, new Vec3(x + 0.5, y + 0.5, z + 0.5), Theme.withAlpha(color, 0.7f * far), 1);
            }
        }
        proj.end(g);
    }
}
