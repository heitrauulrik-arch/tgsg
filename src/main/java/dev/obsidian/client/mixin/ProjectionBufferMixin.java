package dev.obsidian.client.mixin;

import dev.obsidian.client.render.Projector;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Greift die fertige Projektionsmatrix ab, mit der Minecraft die Welt zeichnet
 * (GameRenderer.levelProjectionMatrixBuffer). Darin stecken schon Sichtfeld,
 * Kamerawackeln, Schaden-Neigung und Uebelkeit – ESP & Co. sitzen dadurch exakt.
 * Als Text-Ziel, damit der Build auch dann klappt, falls die Klasse einmal umbenannt wird
 * (dann wird automatisch wie frueher aus dem FOV gerechnet).
 */
@Mixin(targets = "net.minecraft.client.renderer.PerspectiveProjectionMatrixBuffer")
public abstract class ProjectionBufferMixin {
    @Inject(method = "getBuffer", at = @At("HEAD"), require = 0)
    private void obsidian$capture(Matrix4f matrix, CallbackInfoReturnable<?> cir) {
        Projector.captureProjection(matrix);
    }
}
