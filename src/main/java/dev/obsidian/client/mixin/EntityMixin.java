package dev.obsidian.client.mixin;

import dev.obsidian.client.module.Esp;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** ESP "Leuchten": Farbe des Umrisses (Spieler orange usw.). */
@Mixin(Entity.class)
public class EntityMixin {
    @Inject(method = "getTeamColor", at = @At("HEAD"), cancellable = true, require = 0)
    private void obsidian$glowColor(CallbackInfoReturnable<Integer> cir) {
        int c = Esp.glowColor((Entity) (Object) this);
        if (c >= 0) cir.setReturnValue(c);
    }
}
