package dev.obsidian.client.mixin;

import dev.obsidian.client.ObsidianClient;
import net.minecraft.client.renderer.LevelRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * Freecam "Alles sehen": Minecraft entscheidet in cullTerrain, welche Abschnitte sichtbar sind.
 * Im Zuschauermodus (letzter Parameter) wird nichts weggelassen, wenn die Kamera in Bloecken steckt –
 * genau das wollen wir in der Freecam auch (wie bei Meteor).
 */
@Mixin(LevelRenderer.class)
public abstract class LevelRendererMixin {
    @ModifyVariable(method = "cullTerrain", at = @At("HEAD"), argsOnly = true, ordinal = 0, require = 0)
    private boolean obsidian$freecamSpectator(boolean spectator) {
        return spectator || ObsidianClient.freecam().seesEverything();
    }
}
