package dev.obsidian.client.mixin;

import dev.obsidian.client.ObsidianClient;
import dev.obsidian.client.WorldEvents;
import dev.obsidian.client.module.PlayerMemory;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockDestructionPacket;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.network.protocol.game.ClientboundLevelEventPacket;
import net.minecraft.network.protocol.game.ClientboundLightUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.sounds.SoundSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Zweiter Weg fuer Blockaenderungen: direkt an den Paketen vom Server.
 * Die Handler laufen erst auf dem Netzwerk-Thread an und werden dann auf dem
 * Spiel-Thread nochmal ausgefuehrt - wir reagieren nur auf dem Spiel-Thread,
 * dort steht am Anfang noch der alte Block in der Welt.
 */
@Mixin(ClientPacketListener.class)
public abstract class ClientPacketListenerMixin {
    @Inject(method = "handleBlockUpdate(Lnet/minecraft/network/protocol/game/ClientboundBlockUpdatePacket;)V",
            at = @At("HEAD"), require = 0)
    private void obsidian$blockUpdate(ClientboundBlockUpdatePacket packet, CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null || !mc.isSameThread()) return;
        WorldEvents.onServerBlockChange(packet.getPos(), level.getBlockState(packet.getPos()),
                packet.getBlockState(), WorldEvents.SRC_PACKET);
    }

    @Inject(method = "handleChunkBlocksUpdate(Lnet/minecraft/network/protocol/game/ClientboundSectionBlocksUpdatePacket;)V",
            at = @At("HEAD"), require = 0)
    private void obsidian$sectionUpdate(ClientboundSectionBlocksUpdatePacket packet, CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null || !mc.isSameThread()) return;
        packet.runUpdates((pos, state) -> WorldEvents.onServerBlockChange(pos, level.getBlockState(pos),
                state, WorldEvents.SRC_SECTION));
    }

    /**
     * Activity Inspector: Chunk mit Lichtdaten. Am Anfang des Handlers (Spiel-Thread) – die Daten sind
     * noch genau so, wie der Server sie geschickt hat.
     */
    @Inject(method = "handleLevelChunkWithLight(Lnet/minecraft/network/protocol/game/ClientboundLevelChunkWithLightPacket;)V",
            at = @At("HEAD"), require = 0)
    private void obsidian$chunkWithLight(ClientboundLevelChunkWithLightPacket packet, CallbackInfo ci) {
        if (!Minecraft.getInstance().isSameThread()) return;
        ObsidianClient.inspector().onLightData(packet.getX(), packet.getZ(), packet.getLightData());
    }

    /** Activity Inspector: Licht-Update fuer einen Chunk. */
    @Inject(method = "handleLightUpdatePacket(Lnet/minecraft/network/protocol/game/ClientboundLightUpdatePacket;)V",
            at = @At("HEAD"), require = 0)
    private void obsidian$lightUpdate(ClientboundLightUpdatePacket packet, CallbackInfo ci) {
        if (!Minecraft.getInstance().isSameThread()) return;
        ObsidianClient.inspector().onLightData(packet.getX(), packet.getZ(), packet.getLightData());
    }

    // ---------- Geraeusch-Ortung (fuer Spieler, die der Server versteckt) ----------

    @Inject(method = "handleSoundEvent(Lnet/minecraft/network/protocol/game/ClientboundSoundPacket;)V",
            at = @At("HEAD"), require = 0)
    private void obsidian$sound(ClientboundSoundPacket packet, CallbackInfo ci) {
        if (!Minecraft.getInstance().isSameThread()) return;
        SoundSource src = packet.getSource();
        boolean player = src == SoundSource.PLAYERS, block = src == SoundSource.BLOCKS;
        if (!player && !block) return;
        String name = packet.getSound().getRegisteredName();
        PlayerMemory.PingKind kind = PlayerMemory.kindForSound(name, player, block);
        if (kind != null) PlayerMemory.ping(kind, packet.getX(), packet.getY(), packet.getZ());
    }

    /** Level-Event 2001 = Block zerstoert (Partikel + Geraeusch fuer Zuschauer). */
    @Inject(method = "handleLevelEvent(Lnet/minecraft/network/protocol/game/ClientboundLevelEventPacket;)V",
            at = @At("HEAD"), require = 0)
    private void obsidian$levelEvent(ClientboundLevelEventPacket packet, CallbackInfo ci) {
        if (!Minecraft.getInstance().isSameThread() || packet.getType() != 2001) return;
        PlayerMemory.ping(PlayerMemory.PingKind.BREAK,
                packet.getPos().getX() + 0.5, packet.getPos().getY() + 0.5, packet.getPos().getZ() + 0.5);
    }

    /** Risse beim Abbauen eines Blocks: wer baut gerade was ab? */
    @Inject(method = "handleBlockDestruction(Lnet/minecraft/network/protocol/game/ClientboundBlockDestructionPacket;)V",
            at = @At("HEAD"), require = 0)
    private void obsidian$blockDestruction(ClientboundBlockDestructionPacket packet, CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        if (!mc.isSameThread() || mc.player == null || packet.getId() == mc.player.getId()) return;
        PlayerMemory.onBlockDestruction(packet.getId(), packet.getPos(), packet.getProgress());
        if (packet.getProgress() < 0 || packet.getProgress() > 9) return;
        PlayerMemory.ping(PlayerMemory.PingKind.BREAK,
                packet.getPos().getX() + 0.5, packet.getPos().getY() + 0.5, packet.getPos().getZ() + 0.5);
    }
}
