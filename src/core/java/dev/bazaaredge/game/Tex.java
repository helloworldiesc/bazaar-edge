package dev.bazaaredge.game;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Images drawn once and reused every frame. Soft glows and the graph used to be built from thousands of tiny
 * rectangles each frame; drawn into an image instead, they cost one draw and look the same or smoother (true
 * per-pixel falloff and anti-aliased lines). Everything is at the screen's real pixel size, so nothing is stretched.
 */
public final class Tex {
    private Tex() {}

    /** One image: its texture and size in pixels. */
    public static final class Img {
        public final Identifier id;
        final DynamicTexture tex;
        public final int w, h;

        Img(Identifier id, DynamicTexture tex, int w, int h) { this.id = id; this.tex = tex; this.w = w; this.h = h; }

        public NativeImage pixels() { return tex.getPixels(); }
        public void upload() { tex.upload(); }

        void release() {
            try { Minecraft.getInstance().getTextureManager().release(id); } catch (Exception ignored) {}
        }
    }

    private static int next = 0;

    public static Img create(int w, int h) {
        Identifier id = Identifier.fromNamespaceAndPath("bazaaredge", "dyn/" + (next++));
        DynamicTexture t = new DynamicTexture(() -> "bazaaredge " + id, w, h, true);
        Minecraft.getInstance().getTextureManager().register(id, t);
        return new Img(id, t, w, h);
    }

    // ------------------------------------------------------------------ soft glows

    private static final Map<String, Img> GLOWS = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Img> e) {
            if (size() > 24) { e.getValue().release(); return true; }
            return false;
        }
    };

    private static final Map<String, Img> HAZES = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Img> e) {
            if (size() > 32) { e.getValue().release(); return true; }
            return false;
        }
    };

    /** Like {@link #glow} but solid inside: a soft pill of light, for a haze behind text. */
    public static Img haze(int W, int H, int R, int N) {
        String key = W + "x" + H + "r" + R + "n" + N;
        Img img = HAZES.get(key);
        if (img != null) return img;
        int tw = W + 2 * N, th = H + 2 * N;
        img = create(tw, th);
        NativeImage px = img.pixels();
        double hx = W / 2.0, hy = H / 2.0, r = Math.min(R, Math.min(hx, hy));
        for (int yy = 0; yy < th; yy++) {
            for (int xx = 0; xx < tw; xx++) {
                double ppx = xx + 0.5 - N - hx, ppy = yy + 0.5 - N - hy;
                double qx = Math.abs(ppx) - (hx - r), qy = Math.abs(ppy) - (hy - r);
                double outside = Math.hypot(Math.max(qx, 0), Math.max(qy, 0)) + Math.min(Math.max(qx, qy), 0) - r;
                double k = outside <= 0 ? 1 : Math.max(0, 1 - outside / N);
                int a = (int) Math.round(255 * k * k);
                px.setPixel(xx, yy, (a << 24) | 0xFFFFFF);
            }
        }
        img.upload();
        HAZES.put(key, img);
        return img;
    }

    /**
     * A white glow image around a rounded box of W x H pixels with corner radius R, reaching N pixels out. Alpha falls
     * off smoothly (squared) with the true distance from the rounded edge. Cached by size.
     */
    public static Img glow(int W, int H, int R, int N) {
        String key = W + "x" + H + "r" + R + "n" + N;
        Img img = GLOWS.get(key);
        if (img != null) return img;
        int tw = W + 2 * N, th = H + 2 * N;
        img = create(tw, th);
        NativeImage px = img.pixels();
        double hx = W / 2.0, hy = H / 2.0, r = Math.min(R, Math.min(hx, hy));
        for (int yy = 0; yy < th; yy++) {
            for (int xx = 0; xx < tw; xx++) {
                double ppx = xx + 0.5 - N - hx, ppy = yy + 0.5 - N - hy;
                double qx = Math.abs(ppx) - (hx - r), qy = Math.abs(ppy) - (hy - r);
                double outside = Math.hypot(Math.max(qx, 0), Math.max(qy, 0)) + Math.min(Math.max(qx, qy), 0) - r;
                int a = 0;
                // strictly outside the box's edge (so it never brightens the box's own border pixels), fading out
                if (outside > 0 && outside < N) {
                    double k = 1 - outside / N;
                    a = (int) Math.round(255 * k * k * Math.min(1, outside * 1.5));
                }
                px.setPixel(xx, yy, (a << 24) | 0xFFFFFF);
            }
        }
        img.upload();
        GLOWS.put(key, img);
        return img;
    }
}
