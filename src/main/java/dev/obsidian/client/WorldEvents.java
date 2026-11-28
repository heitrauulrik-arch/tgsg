package dev.obsidian.client;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Zentrale Stelle fuer Blockaenderungen vom Server (aus den Mixins).
 * Verteilt sie an Chunk Finder (Live-Abbau) und Block ESP (sofortige Aktualisierung statt Neu-Scan).
 *
 * Achtung: Dieselbe Aenderung kann ueber mehrere Wege doppelt ankommen – alle Empfaenger
 * speichern nur Positionen und sind dadurch unempfindlich gegen Doppelte.
 * Die BlockPos kann veraenderlich sein (Sammel-Updates) – nie das Objekt speichern.
 */
public final class WorldEvents {
    public static final int SRC_LEVEL = 0, SRC_PACKET = 1, SRC_SECTION = 2;

    private WorldEvents() {}

    public static void onServerBlockChange(BlockPos pos, BlockState oldState, BlockState newState, int source) {
        if (pos == null || oldState == null || newState == null) return;
        if (oldState == newState) return;
        try {
            ObsidianClient.chunkFinder().onServerBlockChange(pos, oldState, newState);
        } catch (RuntimeException ignored) {
            // Ein Fehler hier darf nie das Paket-Handling stoeren
        }
        try {
            ObsidianClient.blockEsp().onServerBlockChange(pos, oldState, newState);
        } catch (RuntimeException ignored) {
        }
    }
}
