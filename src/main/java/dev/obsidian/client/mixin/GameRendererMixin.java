package dev.obsidian.client.mixin;

import dev.obsidian.client.ObsidianClient;
import dev.obsidian.client.render.Projector;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 1. Merkt sich das echte Sichtfeld der Welt-Kamera (inkl. Sprint-/Trank-Effekt),
 *    falls die volle Projektionsmatrix einmal nicht abgegriffen werden kann.
 * 2. Freecam: die eigene Hand wird ausgeblendet (wie bei Meteor).
 */
@Mixin(GameRenderer.class)
public abstract class GameRendererMixin {
    @Inject(method = "getFov", at = @At("RETURN"), require = 0)
    private void obsidian$fov(Camera camera, float partialTick, boolean useFovSetting, CallbackInfoReturnable<Float> cir) {
        if (useFovSetting) Projector.captureFov(cir.getReturnValueF());
    }

    @Inject(method = "renderItemInHand", at = @At("HEAD"), cancellable = true, require = 0)
    private void obsidian$hideHand(CallbackInfo ci) {
        if (ObsidianClient.freecam().hidesHand()) ci.cancel();
    }
}
