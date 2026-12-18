package io.combatturbo.agent;

import java.awt.Color;
import java.util.concurrent.atomic.AtomicReferenceArray;

/** Bounded exact RGBA interning for the audited int-constructor sites only. */
public final class DamageColorCache {
    private static final AtomicReferenceArray<Color> DAMAGE = new AtomicReferenceArray<>(1024);
    private static final AtomicReferenceArray<Color> CONTRAIL = new AtomicReferenceArray<>(1024);

    private DamageColorCache() {}

    public static Color cachedColor(int r, int g, int b, int a) {
        if (r != 255 || !valid(r, g, b, a)) return new Color(r, g, b, a);
        // For a fixed truncated alpha, each float-derived channel can span at most
        // two consecutive ints. Parity distinguishes them; still compare full RGBA.
        return find(DAMAGE, (a << 2) | ((g & 1) << 1) | (b & 1), r, g, b, a);
    }

    public static Color cachedRgba(int r, int g, int b, int a) {
        if (!valid(r, g, b, a)) return new Color(r, g, b, a);
        int key = packed(r, g, b, a);
        key ^= key >>> 16;
        key *= 0x7feb352d;
        key ^= key >>> 15;
        int first = key & (CONTRAIL.length() - 2);
        int rgba = packed(r, g, b, a);
        Color a0 = CONTRAIL.getAcquire(first);
        if (a0 != null && a0.getRGB() == rgba) return a0;
        Color a1 = CONTRAIL.getAcquire(first + 1);
        if (a1 != null && a1.getRGB() == rgba) return a1;
        Color made = new Color(r, g, b, a);
        int replace = a0 == null ? first : a1 == null ? first + 1 : first + (key >>> 10 & 1);
        CONTRAIL.setRelease(replace, made);
        return made;
    }

    private static boolean valid(int r, int g, int b, int a) {
        return ((r | g | b | a) & ~255) == 0;
    }

    private static int packed(int r, int g, int b, int a) {
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    private static Color find(AtomicReferenceArray<Color> cache, int index, int r, int g, int b, int a) {
        Color color = cache.getAcquire(index);
        if (color != null && color.getRGB() == packed(r, g, b, a)) return color;
        color = new Color(r, g, b, a);
        cache.setRelease(index, color);
        return color;
    }
}
