package dev.bazaaredge.game;

import dev.bazaaredge.Store;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * Looks for the "click here" highlight on a slot. Every style is drawn at the screen's real resolution and animates
 * when Animations is on (otherwise it holds still).
 */
public final class SlotStyle {
    private SlotStyle() {}

    public static final String[] IDS = {"classic", "brackets", "ring", "spotlight", "ripple", "neon"};
    public static final String[] NAMES = {"Classic", "Brackets", "Ring", "Spotlight", "Ripple", "Neon"};

    public static String current() {
        String s = Store.prefs.highlightStyle;
        for (String id : IDS) if (id.equals(s)) return s;
        return "classic";
    }

    public static String name(String id) {
        for (int i = 0; i < IDS.length; i++) if (IDS[i].equals(id)) return NAMES[i];
        return NAMES[0];
    }

    /** The highlight colour: your pick, or the theme's accent (keeping your fill strength). */
    public static int color() {
        int c = Store.prefs.highlight;
        if (Store.prefs.highlightRainbow) {
            float h = (System.currentTimeMillis() % 6000) / 6000f;
            return (c & 0xFF000000) | (java.awt.Color.HSBtoRGB(h, 0.6f, 1f) & 0xFFFFFF);
        }
        if (Store.prefs.highlightFromTheme) return (c & 0xFF000000) | (Theme.current().accent() & 0xFFFFFF);
        return c;
    }

    /**
     * Draws the highlight on the 16x16 slot whose top-left is (x, y), in GUI units.
     * {@code areaX..areaH} is the menu's area (Spotlight dims everything in it except the slot).
     */
    public static void draw(GuiGraphicsExtractor g, String style, double x, double y, int color,
                            double areaX, double areaY, double areaW, double areaH) {
        long now = System.currentTimeMillis();
        boolean anim = Glow.animations();
        int rgb = color & 0xFFFFFF, solid = 0xFF000000 | rgb;
        int fillA = color >>> 24;
        float breathe = Store.prefs.pulse && anim ? (float) (0.5 + 0.5 * Math.sin(now / 320.0)) : 0.6f;

        switch (style) {
            case "brackets" -> {
                Hd.roundRect(g, x, y, 16, 16, 2, ((int) (fillA * 0.45) << 24) | rgb);
                double out = anim ? 1 + 1.5 * breathe : 1.5, len = 5, t = 1.5;
                double l = x - out, r = x + 16 + out, tp = y - out, b = y + 16 + out;
                // top-left, top-right, bottom-left, bottom-right
                Hd.roundRect(g, l, tp, len, t, 0.7, solid); Hd.roundRect(g, l, tp, t, len, 0.7, solid);
                Hd.roundRect(g, r - len, tp, len, t, 0.7, solid); Hd.roundRect(g, r - t, tp, t, len, 0.7, solid);
                Hd.roundRect(g, l, b - t, len, t, 0.7, solid); Hd.roundRect(g, l, b - len, t, len, 0.7, solid);
                Hd.roundRect(g, r - len, b - t, len, t, 0.7, solid); Hd.roundRect(g, r - t, b - len, t, len, 0.7, solid);
                Glow.aura(g, x - 1, y - 1, 18, 18, color, 2, 3);
            }
            case "ring" -> {
                Hd.roundBorder(g, x - 1, y - 1, 18, 18, 3, solid);
                Hd.roundBorder(g, x - 1.5, y - 1.5, 19, 19, 3.5, ((int) (0xA0) << 24) | rgb);
                Hd.roundRect(g, x, y, 16, 16, 2, ((int) (fillA * 0.3) << 24) | rgb);
                // a bright spark running round the ring, with a fading tail
                double per = 4 * 19;
                double head = anim ? (now % 1500) / 1500.0 * per : 0;
                for (int i = 0; i < 14; i++) {
                    double d = head - i * 1.1;
                    if (d < 0) d += per;
                    double[] p = onRing(x - 1.5, y - 1.5, 19, d);
                    int a = (int) (255 * (1 - i / 14.0));
                    double sz = 2.2 - i * 0.1;
                    Hd.roundRect(g, p[0] - sz / 2, p[1] - sz / 2, sz, sz, sz / 2, (a << 24) | (i < 2 ? 0xFFFFFF : rgb));
                }
                Glow.aura(g, x - 1.5, y - 1.5, 19, 19, color, 2, 3.5);
            }
            case "spotlight" -> {
                int dim = (int) (0x70 + 0x18 * breathe) << 24;
                // everything in the menu darkens except a hole shaped exactly like the selection box (radius 3)
                Hd.dimAround(g, areaX, areaY, areaW, areaH, x - 1, y - 1, 18, 18, 3, dim);
                Hd.roundBorder(g, x - 1, y - 1, 18, 18, 3, solid);
                Glow.aura(g, x - 1, y - 1, 18, 18, color, 4, 3);
            }
            case "ripple" -> {
                Hd.roundRect(g, x, y, 16, 16, 2, ((int) (fillA * (0.5 + 0.3 * breathe)) << 24) | rgb);
                Hd.roundBorder(g, x - 1, y - 1, 18, 18, 3, solid);
                if (anim) for (int k = 0; k < 2; k++) {
                    double t = ((now + k * 650) % 1300) / 1300.0;
                    double grow = 1 + t * 9;
                    int a = (int) (0xC0 * (1 - t) * (1 - t));
                    if (a > 4) Hd.roundBorder(g, x - 1 - grow, y - 1 - grow, 18 + grow * 2, 18 + grow * 2, 3 + grow, (a << 24) | rgb);
                }
            }
            case "neon" -> {
                float flicker = anim ? (float) (0.85 + 0.15 * Math.sin(now / 47.0) * Math.sin(now / 113.0)) : 1f;
                Hd.roundRect(g, x, y, 16, 16, 2, ((int) (fillA * 0.35 * flicker) << 24) | rgb);
                Hd.glow(g, x - 2, y - 2, 20, 20, 6, 4, color, (int) (0x70 * flicker));
                Hd.roundBorder(g, x - 1, y - 1, 18, 18, 3, ((int) (255 * flicker) << 24) | rgb);
                Hd.roundBorder(g, x - 0.5, y - 0.5, 17, 17, 2.5, ((int) (200 * flicker) << 24) | Glow.mix(solid, 0xFFFFFFFF, 0.7f) & 0xFFFFFF);
                Hd.roundBorder(g, x - 2, y - 2, 20, 20, 4, ((int) (150 * flicker) << 24) | rgb);
            }
            default -> { // classic
                int a = (int) (fillA * (0.6 + 0.4 * breathe));
                Hd.roundRect(g, x, y, 16, 16, 2, (a << 24) | rgb);
                Hd.roundBorder(g, x - 1, y - 1, 18, 18, 3, solid);
                Hd.roundBorder(g, x - 2, y - 2, 20, 20, 4, 0x40000000 | rgb);
                Glow.aura(g, x - 2, y - 2, 20, 20, color, 3, 4);
            }
        }
    }

    /** A point {@code d} along the perimeter of a square starting at the top-left corner, clockwise. */
    private static double[] onRing(double x, double y, double size, double d) {
        if (d < size) return new double[]{x + d, y};
        d -= size;
        if (d < size) return new double[]{x + size, y + d};
        d -= size;
        if (d < size) return new double[]{x + size - d, y + size};
        d -= size;
        return new double[]{x, y + size - Math.min(d, size)};
    }
}
