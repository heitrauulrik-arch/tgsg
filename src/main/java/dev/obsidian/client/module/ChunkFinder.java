package dev.obsidian.client.module;

import dev.obsidian.client.render.Draw;
import dev.obsidian.client.render.Notifications;
import dev.obsidian.client.render.Projector;
import dev.obsidian.client.render.Theme;
import dev.obsidian.client.setting.ActionSetting;
import dev.obsidian.client.setting.BoolSetting;
import dev.obsidian.client.setting.HintSetting;
import dev.obsidian.client.setting.IntSetting;
import dev.obsidian.client.setting.ModeSetting;
import dev.obsidian.client.setting.Section;
import dev.obsidian.client.setting.Setting;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.AbstractBannerBlock;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.level.block.SignBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Markiert auffaellige Chunks tuerkis und meldet sie. */
public class ChunkFinder extends Module {
    // Index der Kategorien im Zaehler-Array
    private static final int DEEPSLATE = 0, MINED = 1, BASE = 2, STORAGE = 3, REDSTONE = 4,
            PORTAL = 5, SIGNS = 6, ITEMS = 7, DECOR = 8, LIVE = 9, BUILD = 10, FARM = 11, COUNT = 12;
    /** Interne Markierungen in der Block-Tabelle. */
    private static final int T_NONE = -1, T_DEEPSLATE = -2, T_BELL = -3;
    /** Mehr als so viele Funde einer Kategorie zaehlen nicht extra (sonst reicht eine Fackelreihe). */
    private static final int CAP_PER_HINT = 5;
    /** So lange zaehlt ein von anderen abgebauter Block als "Live-Abbau". */
    private static final long LIVE_MS = 15 * 60_000L;

    private final HintSetting[] hints = new HintSetting[COUNT];

    private final IntSetting threshold = new IntSetting("Leuchtet ab", 4, 1, 30, 1, "Punkt", "Punkten");
    private final BoolSetting toast = new BoolSetting("Meldung oben rechts", true);
    private final BoolSetting chat = new BoolSetting("Nachricht im Chat", false);
    private final BoolSetting sound = new BoolSetting("Ton abspielen", true);
    private final BoolSetting realert = new BoolSetting("Bei mehr Punkten erneut melden", true);

    private final IntSetting range = new IntSetting("Reichweite", 12, 2, 32, 1, "Chunk", "Chunks");
    private final ModeSetting height = new ModeSetting("Markierung", 0, "Bodennah", "Hohe Säule");
    private final BoolSetting showScore = new BoolSetting("Punkte anzeigen", true);
    private final BoolSetting list = new BoolSetting("Fundliste im HUD", false);

    private final ModeSetting form = new ModeSetting("Form", 2, "Linien", "Flächen", "Beides");
    private final BoolSetting showEvidence = new BoolSetting("Fundstellen zeigen", true);
    private final BoolSetting showTunnels = new BoolSetting("Gänge zeigen", false);
    private final BoolSetting tracers = new BoolSetting("Tracer zu Funden", false);
    private final IntSetting tunnelY = new IntSetting("Gänge suchen unter Y", 0, -48, 64, 8, "", "");

    private final BoolSetting radar = new BoolSetting("Mini-Radar", false);
    private final ModeSetting radarPos = new ModeSetting("Radar-Position", 0, "Rechts Mitte", "Links Mitte");
    private final IntSetting radarRange = new IntSetting("Radar-Radius", 7, 3, 12, 1, "Chunk", "Chunks");

    private final BoolSetting ignoreVillages = new BoolSetting("Dörfer ignorieren", true);
    private final BoolSetting rescan = new BoolSetting("Nahe Chunks neu scannen", true);

    private static final Set<Block> BASE_BLOCKS = Set.of(
            Blocks.CRAFTING_TABLE, Blocks.FURNACE, Blocks.BLAST_FURNACE, Blocks.SMOKER,
            Blocks.ENCHANTING_TABLE, Blocks.ANVIL, Blocks.CHIPPED_ANVIL, Blocks.DAMAGED_ANVIL,
            Blocks.TORCH, Blocks.WALL_TORCH, Blocks.SOUL_TORCH, Blocks.SOUL_WALL_TORCH,
            Blocks.BREWING_STAND, Blocks.SMITHING_TABLE, Blocks.GRINDSTONE, Blocks.STONECUTTER,
            Blocks.LOOM, Blocks.CARTOGRAPHY_TABLE, Blocks.RESPAWN_ANCHOR, Blocks.BEACON,
            Blocks.ENDER_CHEST, Blocks.LODESTONE);
    private static final Set<Block> STORAGE_BLOCKS = Set.of(Blocks.CHEST, Blocks.TRAPPED_CHEST, Blocks.BARREL);
    private static final Set<Block> REDSTONE_BLOCKS = Set.of(
            Blocks.REDSTONE_WIRE, Blocks.REPEATER, Blocks.COMPARATOR, Blocks.PISTON, Blocks.STICKY_PISTON,
            Blocks.OBSERVER, Blocks.HOPPER, Blocks.DISPENSER, Blocks.DROPPER, Blocks.LEVER,
            Blocks.DAYLIGHT_DETECTOR, Blocks.TARGET);
    /** Kategorie je Block, einmal berechnet (viel schneller als jedes Mal alle Listen zu pruefen). */
    private static final Map<Block, Integer> CATEGORY = new IdentityHashMap<>();

    private final Map<Long, int[]> blockCounts = new HashMap<>();
    /** Fundstellen je Chunk (gepackte BlockPos), Kategorie im zweiten Feld. */
    private final Map<Long, long[][]> evidence = new HashMap<>();
    /** Erkannte Tunnelzellen je Chunk (gepackte BlockPos). */
    private final Map<Long, long[]> tunnels = new HashMap<>();
    /** Von anderen abgebaute Bloecke je Chunk: Position → Zeitpunkt. */
    private final Map<Long, Map<Long, Long>> live = new HashMap<>();
    private static final int MAX_EVIDENCE = 48;
    private static final int MAX_TUNNELS = 128;
    private static final String[] HINT_SHORT = { "Deepslate", "Gänge", "Base", "Kisten", "Redstone", "Portal",
            "Schilder", "Items", "Deko", "Live-Abbau", "Baublöcke", "Felder" };
    private final Map<Long, int[]> entityCounts = new HashMap<>();
    private final Set<Long> villageChunks = new HashSet<>();
    private final Map<Long, Integer> flagged = new HashMap<>();
    /** Schon gemeldete Chunks (mit Punktzahl) – bleibt beim Entladen, damit es keine Doppel-Meldungen gibt. */
    private final Map<Long, Integer> alerted = new HashMap<>();
    private final ArrayDeque<Long> queue = new ArrayDeque<>();
    private final Set<Long> queued = new HashSet<>();
    private int tickCounter = 0;
    private int flaggedInRange = 0;

    public ChunkFinder() {
        super("Chunk Finder", "Auffällige Chunks leuchten türkis auf.", Icon.CHUNK, true);
        hints[DEEPSLATE] = new HintSetting("Gedrehtes Deepslate", "liegt quer statt senkrecht", true, 2);
        hints[MINED] = new HintSetting("Abgebaute Gänge", "1×2-Gänge tief im Deepslate", true, 2);
        hints[BASE] = new HintSetting("Base-Blöcke", "Werkbank, Öfen, Betten, Fackeln …", true, 1);
        hints[STORAGE] = new HintSetting("Kisten & Fässer", "gibt es auch in Strukturen", true, 1);
        hints[REDSTONE] = new HintSetting("Redstone", "Kolben, Trichter, Verstärker …", true, 2);
        hints[PORTAL] = new HintSetting("Nether-Portal", "angezündetes Portal", true, 3);
        hints[SIGNS] = new HintSetting("Schilder & Banner", "fast immer von Spielern", true, 3);
        hints[ITEMS] = new HintSetting("Items auf dem Boden", "liegengelassene Blöcke/Items", true, 1);
        hints[DECOR] = new HintSetting("Rüstungsständer & Rahmen", "platzierte Deko", true, 2);
        hints[LIVE] = new HintSetting("Live-Abbau", "gerade von anderen abgebaut", true, 2);
        hints[BUILD] = new HintSetting("Baublöcke", "Beton, Glas, Wolle, Teppich …", true, 1);
        hints[FARM] = new HintSetting("Felder & Pfade", "Ackerland, Trampelpfade", true, 1);

        sections.add(new Section("Verdachtsfälle", List.<Setting>of(hints),
                "Gewichtung = Punkte pro Fund (höchstens " + CAP_PER_HINT + " Funde je Art zählen). "
                        + "Live-Abbau zählt Blöcke, die andere Spieler in den letzten 15 min abgebaut haben, "
                        + "während du in der Nähe warst.", true));
        sections.add(new Section("Alarm", threshold, toast, chat, sound, realert,
                new ActionSetting("Meldung ausprobieren", "Testen", this::testAlert))
                .withNote("Jeder Chunk wird nur einmal gemeldet – auch wenn du weggehst und wiederkommst."));
        sections.add(new Section("Darstellung", range, height, form, showScore, list));
        sections.add(new Section("Mini-Radar", radar, radarPos, radarRange)
                .withNote("Kleine Karte der Chunks um dich: türkis = verdächtig (je heller, desto mehr Punkte), "
                        + "der Pfeil bist du, oben ist Norden."));
        sections.add(new Section("Beweise", showEvidence, showTunnels, tracers)
                .withNote("Fundstellen: kleine türkise Boxen an den verdächtigen Blöcken. Gänge: erkannte 1×2-Tunnel."));
        sections.add(new Section("Scan", ignoreVillages, rescan, tunnelY,
                new ActionSetting("Alles neu scannen", "Neu", this::rescanAll))
                .withNote("Dörfer: Chunks rund um eine Glocke zählen keine Base-Blöcke, Kisten, Schilder, "
                        + "Baublöcke und Felder."));
    }

    @Override
    public String status() {
        if (flaggedInRange == 0) return blockCounts.isEmpty() ? "wartet auf Chunks" : "nichts Auffälliges";
        return flaggedInRange == 1 ? "1 verdächtiger Chunk" : flaggedInRange + " verdächtige Chunks";
    }

    // ---------- Chunks laden / entladen ----------

    public void onChunkLoad(LevelChunk chunk) {
        enqueue(chunk.getPos().toLong());
    }

    private void enqueue(long key) {
        if (queued.add(key)) queue.add(key);
    }

    public void onChunkUnload(LevelChunk chunk) {
        long key = chunk.getPos().toLong();
        blockCounts.remove(key);
        evidence.remove(key);
        tunnels.remove(key);
        entityCounts.remove(key);
        villageChunks.remove(key);
        flagged.remove(key);
        queued.remove(key);
        // "live" und "alerted" bleiben: beim Wiederkommen sind die Infos noch da
    }

    public void reset() {
        blockCounts.clear();
        evidence.clear();
        tunnels.clear();
        live.clear();
        entityCounts.clear();
        villageChunks.clear();
        flagged.clear();
        alerted.clear();
        queue.clear();
        queued.clear();
    }

    private void rescanAll() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;
        List<Long> loaded = new ArrayList<>(blockCounts.keySet());
        flagged.clear();
        alerted.clear();
        for (long key : loaded) enqueue(key);
        Notifications.push("Chunk Finder", loaded.size() + " Chunks werden neu gescannt", Theme.CHUNK_CYAN);
    }

    private void testAlert() {
        Minecraft mc = Minecraft.getInstance();
        alert(mc, "Testmeldung · 140 m NO · 9 P · Deepslate, Base", "Testmeldung");
    }

    // ---------- Live-Abbau (aus WorldEvents) ----------

    public void onServerBlockChange(BlockPos pos, BlockState oldState, BlockState newState) {
        if (!isEnabled() || !hints[LIVE].enabled()) return;
        // Nur echte Bloecke, die zu Luft werden. Eigene Abbauten kommen hier nicht an:
        // dein Client hat den Block da schon selbst entfernt (alter Zustand = Luft).
        if (!newState.isAir() || oldState.isAir() || !oldState.getFluidState().isEmpty()) return;
        // Natuerliches ausblenden: Laub zerfaellt, Pflanzen/Schnee/Feuer, rieselnder Sand/Kies
        if (oldState.canBeReplaced() || oldState.is(BlockTags.LEAVES) || oldState.getBlock() instanceof FallingBlock) return;
        long chunk = ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4);
        Map<Long, Long> m = live.computeIfAbsent(chunk, k -> new HashMap<>());
        if (m.size() < 256) m.put(pos.asLong(), System.currentTimeMillis());
    }

    private int liveCount(long key) {
        Map<Long, Long> m = live.get(key);
        return m == null ? 0 : m.size();
    }

    private void pruneLive() {
        long limit = System.currentTimeMillis() - LIVE_MS;
        for (Iterator<Map<Long, Long>> it = live.values().iterator(); it.hasNext(); ) {
            Map<Long, Long> m = it.next();
            m.values().removeIf(t -> t < limit);
            if (m.isEmpty()) it.remove();
        }
    }

    // ---------- Tick ----------

    @Override
    public void onTick(Minecraft mc) {
        ClientLevel level = mc.level;
        if (level == null || mc.player == null) return;
        tickCounter++;

        // Zeitbudget statt fester Anzahl: max. ~3 ms pro Tick
        long start = System.nanoTime();
        int done = 0;
        while (!queue.isEmpty() && done < 6 && System.nanoTime() - start < 3_000_000L) {
            long key = queue.poll();
            if (!queued.remove(key)) continue;
            int cx = ChunkPos.getX(key), cz = ChunkPos.getZ(key);
            if (!level.getChunkSource().hasChunk(cx, cz)) continue;
            int[] counts = scan(level, level.getChunk(cx, cz));
            blockCounts.put(key, counts);
            done++;
        }

        if (rescan.get() && tickCounter % 200 == 0) {
            ChunkPos here = mc.player.chunkPosition();
            for (int dx = -2; dx <= 2; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    long key = ChunkPos.asLong(here.x + dx, here.z + dz);
                    if (blockCounts.containsKey(key)) enqueue(key);
                }
            }
        }
        if (tickCounter % 600 == 0) pruneLive();

        if (tickCounter % 20 == 0) {
            countEntities(level);
            evaluate(mc);
        }
    }

    private void countEntities(ClientLevel level) {
        entityCounts.clear();
        for (Entity e : level.entitiesForRendering()) {
            int idx = -1;
            if (e instanceof ItemEntity) idx = ITEMS;
            else if (e instanceof ArmorStand || e instanceof ItemFrame) idx = DECOR;
            if (idx < 0) continue;
            long key = ChunkPos.asLong(e.getBlockX() >> 4, e.getBlockZ() >> 4);
            entityCounts.computeIfAbsent(key, k -> new int[COUNT])[idx]++;
        }
    }

    private boolean nearVillage(long key) {
        int cx = ChunkPos.getX(key), cz = ChunkPos.getZ(key);
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                if (villageChunks.contains(ChunkPos.asLong(cx + dx, cz + dz))) return true;
            }
        }
        return false;
    }

    private static boolean villageCategory(int i) {
        return i == BASE || i == STORAGE || i == SIGNS || i == BUILD || i == FARM;
    }

    private int countOf(long key, int i) {
        int[] b = blockCounts.get(key);
        int[] e = entityCounts.get(key);
        int n = (b != null ? b[i] : 0) + (e != null ? e[i] : 0);
        if (i == LIVE) n += liveCount(key);
        return n;
    }

    private int score(long key) {
        boolean village = ignoreVillages.get() && nearVillage(key);
        int s = 0;
        for (int i = 0; i < COUNT; i++) {
            if (!hints[i].enabled()) continue;
            if (village && villageCategory(i)) continue;
            s += Math.min(countOf(key, i), CAP_PER_HINT) * hints[i].weight();
        }
        return s;
    }

    private boolean inRange(Minecraft mc, long key) {
        ChunkPos here = mc.player.chunkPosition();
        return Math.abs(ChunkPos.getX(key) - here.x) <= range.get() && Math.abs(ChunkPos.getZ(key) - here.z) <= range.get();
    }

    private void evaluate(Minecraft mc) {
        Set<Long> keys = new HashSet<>(blockCounts.keySet());
        keys.addAll(entityCounts.keySet());
        for (long k : live.keySet()) if (blockCounts.containsKey(k)) keys.add(k);
        List<long[]> fresh = new ArrayList<>();
        int inRangeCount = 0;
        for (long key : keys) {
            int s = score(key);
            if (s >= threshold.get() && inRange(mc, key)) {
                flagged.put(key, s);
                inRangeCount++;
                Integer before = alerted.get(key);
                boolean again = realert.get() && before != null && s >= before + Math.max(4, threshold.get());
                if (before == null || again) {
                    alerted.put(key, s);
                    fresh.add(new long[] { key, s });
                }
            } else {
                flagged.remove(key);
            }
        }
        flaggedInRange = inRangeCount;
        if (fresh.isEmpty()) return;
        if (fresh.size() > 3) {
            alert(mc, fresh.size() + " verdächtige Chunks in der Nähe", fresh.size() + " verdächtige Chunks in der Nähe gefunden");
        } else {
            for (long[] f : fresh) {
                int x = ChunkPos.getX(f[0]) * 16 + 8, z = ChunkPos.getZ(f[0]) * 16 + 8;
                double ddx = x - mc.player.getX(), ddz = z - mc.player.getZ();
                int dist = (int) Math.round(Math.sqrt(ddx * ddx + ddz * ddz));
                String b = breakdown(f[0]);
                String line = "X " + x + " Z " + z + " · " + dist + " m " + compass(ddx, ddz) + " · " + f[1] + " P"
                        + (b.isEmpty() ? "" : " · " + b);
                alert(mc, line, "Verdächtiger Chunk bei " + line);
            }
        }
    }

    /** Himmelsrichtung (N, NO, O, …) von dir aus gesehen. */
    static String compass(double dx, double dz) {
        if (dx * dx + dz * dz < 1) return "";
        double deg = Math.toDegrees(Math.atan2(dx, -dz));
        if (deg < 0) deg += 360;
        String[] names = { "N", "NO", "O", "SO", "S", "SW", "W", "NW" };
        return names[(int) Math.round(deg / 45.0) % 8];
    }

    private void alert(Minecraft mc, String toastLine, String chatLine) {
        if (toast.get()) Notifications.push("Verdächtiger Chunk", toastLine, Theme.CHUNK_CYAN);
        if (chat.get() && mc.player != null) {
            mc.player.displayClientMessage(Component.literal("§b[Obsidian] §f" + chatLine), false);
        }
        if (sound.get()) {
            mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.EXPERIENCE_ORB_PICKUP, 1.6f));
        }
    }

    // ---------- Scan eines Chunks ----------

    private static int tableCategory(Block block) {
        Integer c = CATEGORY.get(block);
        if (c != null) return c;
        int cat = T_NONE;
        if (block == Blocks.DEEPSLATE) cat = T_DEEPSLATE;
        else if (block == Blocks.BELL) cat = T_BELL;
        else if (BASE_BLOCKS.contains(block) || block instanceof BedBlock || block instanceof ShulkerBoxBlock) cat = BASE;
        else if (STORAGE_BLOCKS.contains(block)) cat = STORAGE;
        else if (REDSTONE_BLOCKS.contains(block)) cat = REDSTONE;
        else if (block == Blocks.NETHER_PORTAL) cat = PORTAL;
        else if (block instanceof SignBlock || block instanceof AbstractBannerBlock) cat = SIGNS;
        else if (block == Blocks.FARMLAND || block == Blocks.DIRT_PATH) cat = FARM;
        else {
            String path = BuiltInRegistries.BLOCK.getKey(block).getPath();
            if (path.endsWith("_concrete") || path.endsWith("_wool") || path.endsWith("_carpet")
                    || path.equals("glass") || path.equals("glass_pane") || path.endsWith("_stained_glass")
                    || path.endsWith("_stained_glass_pane") || path.endsWith("_glazed_terracotta")) {
                cat = BUILD;
            }
        }
        CATEGORY.put(block, cat);
        return cat;
    }

    private int[] scan(ClientLevel level, LevelChunk chunk) {
        int[] c = new int[COUNT];
        int tunnelCells = 0;
        List<long[]> ev = new ArrayList<>();
        List<Long> tun = new ArrayList<>();
        boolean bell = false;
        int baseX = chunk.getPos().getMinBlockX();
        int baseZ = chunk.getPos().getMinBlockZ();
        LevelChunkSection[] sections = chunk.getSections();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int tunnelMaxY = tunnelY.get();

        for (int i = 0; i < sections.length; i++) {
            LevelChunkSection section = sections[i];
            if (section == null || section.hasOnlyAir()) continue;
            int sectionBaseY = chunk.getSectionYFromSectionIndex(i) * 16;

            for (int ly = 0; ly < 16; ly++) {
                int y = sectionBaseY + ly;
                for (int lx = 0; lx < 16; lx++) {
                    for (int lz = 0; lz < 16; lz++) {
                        BlockState state = section.getBlockState(lx, ly, lz);
                        if (state.isAir()) {
                            if (y < tunnelMaxY && state.is(Blocks.AIR)) {
                                pos.set(baseX + lx, y, baseZ + lz);
                                if (isTunnel(level, pos)) {
                                    tunnelCells++;
                                    if (tun.size() < MAX_TUNNELS) tun.add(pos.asLong());
                                }
                            }
                            continue;
                        }
                        int cat = tableCategory(state.getBlock());
                        if (cat == T_NONE) continue;
                        if (cat == T_BELL) {
                            bell = true;
                            continue;
                        }
                        if (cat == T_DEEPSLATE) {
                            if (state.getValue(RotatedPillarBlock.AXIS) == Direction.Axis.Y) continue;
                            cat = DEEPSLATE;
                        }
                        c[cat]++;
                        if (ev.size() < MAX_EVIDENCE) ev.add(new long[] { BlockPos.asLong(baseX + lx, y, baseZ + lz), cat });
                    }
                }
            }
        }
        long key = chunk.getPos().toLong();
        evidence.put(key, ev.toArray(new long[0][]));
        long[] t = new long[tun.size()];
        for (int k = 0; k < t.length; k++) t[k] = tun.get(k);
        tunnels.put(key, t);
        if (bell) villageChunks.add(key);
        else villageChunks.remove(key);
        // Ein paar Tunnelzellen entstehen auch natuerlich, deshalb erst ab mehreren zaehlen.
        c[MINED] = tunnelCells / 6;
        // Ein Portal besteht aus vielen Bloecken, zaehlt aber als ein Fund.
        c[PORTAL] = c[PORTAL] > 0 ? 1 : 0;
        return c;
    }

    /** Die zwei staerksten Hinweise eines Chunks als kurzer Text. */
    private String breakdown(long key) {
        int best = -1, second = -1, bestV = 0, secondV = 0;
        for (int i = 0; i < COUNT; i++) {
            if (!hints[i].enabled()) continue;
            int v = Math.min(countOf(key, i), CAP_PER_HINT) * hints[i].weight();
            if (v > bestV) {
                second = best;
                secondV = bestV;
                best = i;
                bestV = v;
            } else if (v > secondV) {
                second = i;
                secondV = v;
            }
        }
        if (best < 0) return "";
        return HINT_SHORT[best] + (second >= 0 ? ", " + HINT_SHORT[second] : "");
    }

    private static boolean solid(ClientLevel level, BlockPos p) {
        BlockState s = level.getBlockState(p);
        return !s.isAir() && s.getFluidState().isEmpty();
    }

    private static boolean isTunnel(ClientLevel level, BlockPos.MutableBlockPos p) {
        BlockPos up = p.above();
        if (!level.getBlockState(up).isAir()) return false;
        if (!solid(level, p.below()) || !solid(level, up.above())) return false;
        boolean eastWest = solid(level, p.east()) && solid(level, p.west())
                && solid(level, up.east()) && solid(level, up.west());
        boolean northSouth = solid(level, p.north()) && solid(level, p.south())
                && solid(level, up.north()) && solid(level, up.south());
        return eastWest ^ northSouth;
    }

    // ---------- Zeichnen ----------

    @Override
    public void renderWorld(Minecraft mc, GuiGraphics g, DeltaTracker delta) {
        if (mc.player == null || flagged.isEmpty()) return;
        Projector proj = Projector.create(mc, delta.getGameTimeDeltaPartialTick(true));
        if (proj == null) return;
        Vec3 eye = proj.eye();
        double py = mc.player.getY();
        boolean column = height.index() == 1;
        Projector.Shape shape = Projector.Shape.values()[form.index()];
        int cyan = Theme.CHUNK_CYAN;
        List<float[]> labels = new ArrayList<>();
        List<String> labelText = new ArrayList<>();
        long now = System.currentTimeMillis();
        int minY = mc.level.getMinY();
        int maxY = mc.level.getMaxY();

        proj.begin(g);
        for (Map.Entry<Long, Integer> f : flagged.entrySet()) {
            long key = f.getKey();
            if (!inRange(mc, key)) continue;
            double x = ChunkPos.getX(key) * 16.0;
            double z = ChunkPos.getZ(key) * 16.0;
            AABB box = column
                    ? new AABB(x, minY, z, x + 16, maxY, z + 16)
                    : new AABB(x, py - 4, z, x + 16, py + 12, z + 16);
            proj.shape(g, box, shape, cyan, Theme.withAlpha(cyan, 0.10f), 2);
            if (column) {
                proj.box(g, new AABB(x, py, z, x + 16, py, z + 16), Theme.withAlpha(cyan, 0.6f), 1);
            }
            if (tracers.get()) {
                proj.line(g, proj.inFront(1.0), new Vec3(x + 8, py + 1, z + 8), Theme.withAlpha(cyan, 0.7f), 1);
            }

            // Beweise nur in der Naehe zeichnen (sonst unuebersichtlich)
            double cdx = x + 8 - eye.x, cdz = z + 8 - eye.z;
            boolean near = cdx * cdx + cdz * cdz < 96 * 96;
            if (near && showEvidence.get()) {
                long[][] ev = evidence.get(key);
                if (ev != null) {
                    for (long[] e : ev) {
                        if (!hints[(int) e[1]].enabled()) continue;
                        int bx = BlockPos.getX(e[0]), by = BlockPos.getY(e[0]), bz = BlockPos.getZ(e[0]);
                        AABB b = new AABB(bx + 0.1, by + 0.1, bz + 0.1, bx + 0.9, by + 0.9, bz + 0.9);
                        proj.shape(g, b, Projector.Shape.BOTH, cyan, Theme.withAlpha(cyan, 0.25f), 1);
                    }
                }
                Map<Long, Long> lv = live.get(key);
                if (lv != null && hints[LIVE].enabled()) {
                    for (Map.Entry<Long, Long> e : lv.entrySet()) {
                        int bx = BlockPos.getX(e.getKey()), by = BlockPos.getY(e.getKey()), bz = BlockPos.getZ(e.getKey());
                        float age = Math.min(1f, (now - e.getValue()) / (float) LIVE_MS);
                        int c = Theme.withAlpha(Theme.ACCENT, 0.9f - 0.6f * age);
                        proj.box(g, bx + 0.2, by + 0.2, bz + 0.2, bx + 0.8, by + 0.8, bz + 0.8, c, 1);
                    }
                }
            }
            if (near && showTunnels.get() && hints[MINED].enabled()) {
                long[] tun = tunnels.get(key);
                if (tun != null) {
                    for (long t : tun) {
                        int bx = BlockPos.getX(t), by = BlockPos.getY(t), bz = BlockPos.getZ(t);
                        proj.sides(g, bx, by, bz, bx + 1, by + 2, bz + 1, Theme.withAlpha(cyan, 0.18f));
                    }
                }
            }
            if (showScore.get()) {
                float[] s = proj.toGui(new Vec3(x + 8, py + 2, z + 8));
                if (proj.onScreen(s, 40)) {
                    labels.add(s);
                    String b = breakdown(key);
                    labelText.add(f.getValue() + " P" + (b.isEmpty() ? "" : " · " + b));
                }
            }
        }
        proj.end(g);

        for (int i = 0; i < labels.size(); i++) {
            float[] s = labels.get(i);
            String t = labelText.get(i);
            int w = mc.font.width(t) + 8;
            Draw.card(g, (int) s[0] - w / 2, (int) s[1] - 7, w, 13,
                    Theme.withAlpha(Theme.CARD_DARK, 0.88f), Theme.withAlpha(cyan, 0.8f));
            g.drawString(mc.font, t, (int) s[0] - w / 2 + 4, (int) s[1] - 4, cyan, false);
        }
    }

    @Override
    public void renderOverlay(Minecraft mc, GuiGraphics g, DeltaTracker delta) {
        if (mc.player == null) return;
        if (list.get()) drawList(mc, g);
        if (radar.get()) drawRadar(mc, g, delta.getGameTimeDeltaPartialTick(true));
    }

    private void drawList(Minecraft mc, GuiGraphics g) {
        Font font = mc.font;
        List<long[]> rows = new ArrayList<>();
        for (Map.Entry<Long, Integer> f : flagged.entrySet()) {
            if (!inRange(mc, f.getKey())) continue;
            int x = ChunkPos.getX(f.getKey()) * 16 + 8, z = ChunkPos.getZ(f.getKey()) * 16 + 8;
            double ddx = x - mc.player.getX(), ddz = z - mc.player.getZ();
            long d = Math.round(Math.sqrt(ddx * ddx + ddz * ddz));
            rows.add(new long[] { x, z, f.getValue(), d, f.getKey() });
        }
        if (rows.isEmpty()) return;
        rows.sort((a, b) -> Long.compare(a[3], b[3]));
        int n = Math.min(5, rows.size());
        int w = 196;
        int h = 20 + n * 20 + 2;
        int x = 8;
        int y = g.guiHeight() / 2 - h / 2;
        Draw.card(g, x, y, w, h, 6f, Theme.withAlpha(Theme.CARD_DARK, 0.85f), Theme.withAlpha(Theme.PANEL_BORDER, 0.85f));
        Draw.pill(g, x + 4, y + 5, 3, h - 10, Theme.CHUNK_CYAN);
        g.drawString(font, "FUNDE (" + rows.size() + ")", x + 12, y + 6, Theme.CHUNK_CYAN, false);
        for (int i = 0; i < n; i++) {
            long[] r = rows.get(i);
            int ry = y + 20 + i * 20;
            String l = "X " + r[0] + "  Z " + r[1];
            String rgt = r[2] + " P · " + r[3] + " m " + compass(r[0] - mc.player.getX(), r[1] - mc.player.getZ());
            g.drawString(font, l, x + 12, ry, Theme.TEXT, false);
            g.drawString(font, rgt, x + w - 8 - font.width(rgt), ry, Theme.MUTED, false);
            g.drawString(font, breakdown(r[4]), x + 12, ry + 9, Theme.FAINT, false);
        }
    }

    private void drawRadar(Minecraft mc, GuiGraphics g, float pt) {
        Font font = mc.font;
        int R = radarRange.get();
        int cells = R * 2 + 1;
        int cell = Math.max(4, Math.min(8, 105 / cells));
        int size = cells * cell;
        int pad = 7;
        int w = size + pad * 2, h = size + pad * 2 + 12;
        boolean left = radarPos.index() == 1;
        int x = left ? 8 : g.guiWidth() - w - 8;
        int y = g.guiHeight() / 2 - h / 2;
        if (left && list.get()) y = Math.max(8, g.guiHeight() / 2 - h - 60);

        Draw.card(g, x, y, w, h, 7f, Theme.withAlpha(Theme.CARD_DARK, 0.86f), Theme.withAlpha(Theme.PANEL_BORDER, 0.9f));
        g.drawString(font, "RADAR", x + pad, y + 5, Theme.CHUNK_CYAN, false);
        String cnt = flaggedInRange + " Funde";
        g.drawString(font, cnt, x + w - pad - font.width(cnt), y + 5, Theme.FAINT, false);
        int gx = x + pad, gy = y + pad + 12;
        Draw.rrect(g, gx - 1, gy - 1, size + 2, size + 2, 3f, 0xFF0A0810);

        ChunkPos here = mc.player.chunkPosition();
        int thr = Math.max(1, threshold.get());
        for (int dz = -R; dz <= R; dz++) {
            for (int dx = -R; dx <= R; dx++) {
                long key = ChunkPos.asLong(here.x + dx, here.z + dz);
                int cx = gx + (dx + R) * cell, cz = gy + (dz + R) * cell;
                Integer s = flagged.get(key);
                int col;
                if (s != null) {
                    float k = Math.min(1f, 0.35f + 0.65f * (s - thr) / (float) (thr * 2));
                    col = Theme.withAlpha(Theme.CHUNK_CYAN, 0.35f + 0.6f * k);
                } else if (blockCounts.containsKey(key)) {
                    col = (dx + dz & 1) == 0 ? 0xFF1A1526 : 0xFF17131F;
                } else {
                    col = 0xFF0F0C16;
                }
                g.fill(cx, cz, cx + cell - 1, cz + cell - 1, col);
                if (s != null && liveCount(key) > 0 && hints[LIVE].enabled()) {
                    g.fill(cx + cell / 2 - 1, cz + cell / 2 - 1, cx + cell / 2 + 1, cz + cell / 2 + 1, Theme.ACCENT);
                }
            }
        }
        // Reichweite des Finders als Rahmen
        int rr = Math.min(R, range.get());
        int rx0 = gx + (R - rr) * cell, ry0 = gy + (R - rr) * cell, rs = (rr * 2 + 1) * cell - 1;
        if (rr < R) Draw.outline(g, rx0 - 0.5f, ry0 - 0.5f, rs + 1, rs + 1, 1.5f, Theme.withAlpha(Theme.CHUNK_CYAN, 0.35f));

        // Du: Position im Chunk + Blickrichtung
        Vec3 p = mc.player.getPosition(pt);
        float fx = (float) ((p.x - here.getMinBlockX()) / 16.0);
        float fz = (float) ((p.z - here.getMinBlockZ()) / 16.0);
        float ax = gx + R * cell + fx * cell, az = gy + R * cell + fz * cell;
        Draw.arrow(g, ax, az, mc.player.getViewYRot(pt) + 180f, 4f, Theme.TEXT);
        g.drawString(font, "N", gx + size / 2 - 2, gy + 1, Theme.withAlpha(Theme.TEXT, 0.55f), false);
    }
}
