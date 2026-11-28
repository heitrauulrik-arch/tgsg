package dev.obsidian.client.mixin;

import dev.obsidian.client.WorldEvents;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Jede vom Server gemeldete Blockaenderung (einzeln oder als Sammel-Update)
 * laeuft hier durch. Am Anfang der Methode steht noch der alte Block in der Welt.
 */
@Mixin(ClientLevel.class)
public abstract class ClientLevelMixin {
    @Inject(method = "setServerVerifiedBlockState(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;I)V",
            at = @At("HEAD"), require = 0)
    private void obsidian$serverBlockChange(BlockPos pos, BlockState state, int flags, CallbackInfo ci) {
        ClientLevel self = (ClientLevel) (Object) this;
        WorldEvents.onServerBlockChange(pos, self.getBlockState(pos), state, WorldEvents.SRC_LEVEL);
    }
}
