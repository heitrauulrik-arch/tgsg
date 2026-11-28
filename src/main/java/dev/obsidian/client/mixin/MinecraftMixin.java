package dev.obsidian.client.mixin;

import dev.obsidian.client.module.Esp;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** ESP "Leuchten": laesst ausgewaehlte Entities mit Umriss durch Waende leuchten. */
@Mixin(Minecraft.class)
public class MinecraftMixin {
    @Inject(method = "shouldEntityAppearGlowing", at = @At("HEAD"), cancellable = true, require = 0)
    private void obsidian$glow(Entity entity, CallbackInfoReturnable<Boolean> cir) {
        if (Esp.shouldGlow(entity)) cir.setReturnValue(true);
    }
}
