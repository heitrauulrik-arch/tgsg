package dev.obsidian.client.mixin;

import dev.obsidian.client.module.Nametags;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Nametags: Minecrafts eigenes Namensschild bei Spielern ausblenden, damit es nicht doppelt steht. */
@Mixin(LivingEntityRenderer.class)
public abstract class LivingEntityRendererMixin {
    @Inject(method = "shouldShowName", at = @At("HEAD"), cancellable = true, require = 0)
    private void obsidian$hideVanillaName(LivingEntity entity, double distanceSq, CallbackInfoReturnable<Boolean> cir) {
        if (Nametags.hideVanilla(entity)) cir.setReturnValue(false);
    }
}
