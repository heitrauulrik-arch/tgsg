package dev.obsidian.client.render;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

import java.util.HashMap;
import java.util.Map;

/**
 * Kleine weisse Masken-Texturen (Kreis bzw. Kreisring mit Kantenglaettung).
 * Draw schneidet daraus die vier Ecken einer abgerundeten Form und faerbt sie beim Zeichnen ein.
 * Pro Radius/Randstaerke wird die Textur nur einmal erzeugt.
 */
final class RoundTex {
    private static final Map<Long, Identifier> CACHE = new HashMap<>();

    private RoundTex() {}

    /** Textur der Groesse 2r x 2r: voller Kreis (border = 0) oder Ring mit dieser Dicke. */
    static Identifier get(int r, int border) {
        long key = ((long) r << 20) | (border & 0xFFFFF);
        Identifier id = CACHE.get(key);
        if (id != null) return id;

        int size = r * 2;
        int[] alpha = RoundRaster.alphaMask(size, size, r, border);
        NativeImage img = new NativeImage(size, size, true);
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                img.setPixel(x, y, (alpha[y * size + x] << 24) | 0x00FFFFFF);
            }
        }
        final String label = "obsidianclient round " + r + "/" + border;
        DynamicTexture tex = new DynamicTexture(() -> label, img);
        id = Identifier.fromNamespaceAndPath("obsidianclient", "dynamic/round_" + r + "_" + border);
        Minecraft.getInstance().getTextureManager().register(id, tex);
        CACHE.put(key, id);
        return id;
    }
}
