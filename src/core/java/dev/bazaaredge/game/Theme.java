package dev.bazaaredge.game;

import dev.bazaaredge.Store;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;

/**
 * Looks for the panel, prompt, popups and sign helper. A theme is a palette plus a default font; the font can also be
 * picked on its own in settings. The two extra fonts are shipped with the mod (both under the SIL Open Font License,
 * see licenses/), each at four sharpness levels so thin strokes stay crisp at every GUI scale.
 */
public record Theme(String id, String name, String font,
                    int bgTop, int bgBottom, int edge, int shine, int inset, int focus,
                    int white, int grey, int dim, int accent, int good, int warn, int bad,
                    int radius, boolean nextFirst, int graphH, boolean flat) {

    /** The original themes: standard layout (radius 4, numbers first, 34-tall graph, with glow). */
    public Theme(String id, String name, String font, int bgTop, int bgBottom, int edge, int shine, int inset, int focus,
                 int white, int grey, int dim, int accent, int good, int warn, int bad) {
        this(id, name, font, bgTop, bgBottom, edge, shine, inset, focus, white, grey, dim, accent, good, warn, bad, 4, false, 34, false);
    }

    /** Light backgrounds need darker money colours. */
    public boolean light() { return ((white >> 16) & 255) < 100; }

    public static final Theme[] ALL = {
            new Theme("classic", "Classic", "minecraft",
                    0xF01C1C26, 0xF00E0E14, 0x40FFFFFF, 0x1CFFFFFF, 0x14FFFFFF, 0x1E8FB8FF,
                    0xFFF2F2F5, 0xFFA9A9B8, 0xFF6E6E80, 0xFF8FB8FF, 0xFF7CE38B, 0xFFFFC66D, 0xFFFF6B6B),
            new Theme("clean", "Clean", "clean",
                    0xF4222228, 0xF417171B, 0x2EFFFFFF, 0x14FFFFFF, 0x12FFFFFF, 0x1A6EA8FE,
                    0xFFF7F7FA, 0xFFB9B9C4, 0xFF80808C, 0xFF6EA8FE, 0xFF6FDC8C, 0xFFF5C46A, 0xFFFF7A7A),
            new Theme("pastel", "Pastel", "clean",
                    0xF0261D31, 0xF0181222, 0x50C9A7FF, 0x18FFFFFF, 0x16FFFFFF, 0x24C9A7FF,
                    0xFFFBF7FF, 0xFFCBC2DA, 0xFF8E859E, 0xFFC9A7FF, 0xFF9FE6C3, 0xFFFFD6A5, 0xFFFF9AA2),
            new Theme("terminal", "Terminal", "mono",
                    0xF20A0D0B, 0xF2060807, 0x4054E08A, 0x1054E08A, 0x1054E08A, 0x2054E08A,
                    0xFFE6FFE9, 0xFF9CC7A4, 0xFF5E7D64, 0xFF54E08A, 0xFF54E08A, 0xFFE8D36A, 0xFFFF6B6B,
                    1, false, 34, false), // near-square corners, like a console window
            // new layouts: the next step leads (Glass, Paper), a big graph and sharp corners (Neon), no glow (Paper)
            new Theme("glass", "Glass", "inter",
                    0x5A141C2C, 0x48101622, 0x80FFFFFF, 0x70FFFFFF, 0x1CFFFFFF, 0x30FFFFFF,
                    0xFFFFFFFF, 0xFFE2E8F2, 0xFFB4BED0, 0xFF8CC0FF, 0xFF6CF2A8, 0xFFFFD36A, 0xFFFF7A8A,
                    7, true, 30, false),
            new Theme("neon", "Neon", "montserrat",
                    0xF00A0A14, 0xF005050B, 0x80FF3EA5, 0x30FF3EA5, 0x14FF3EA5, 0x30FF3EA5,
                    0xFFF5F0FF, 0xFFC0B0D8, 0xFF7A6A96, 0xFFFF3EA5, 0xFF3EFFB0, 0xFFFFE03E, 0xFFFF4D6A,
                    2, false, 44, false),
            new Theme("paper", "Paper", "nunito",
                    0xF2F6F1E6, 0xF2ECE3CF, 0x50806040, 0x50FFFFFF, 0x10503A20, 0x18B5523B,
                    0xFF2B2620, 0xFF5C5246, 0xFF8C8070, 0xFFB5523B, 0xFF3E8E4A, 0xFFB8862A, 0xFFC0392B,
                    3, true, 30, true),
            // rich looks: green felt and gold, a steel vault, royal purple, and a light banknote
            new Theme("oldmoney", "Old Money", "montserrat",
                    0xF0123524, 0xF00B2217, 0x80D4AF37, 0x30F5E6B0, 0x14F5E6B0, 0x30D4AF37,
                    0xFFF6EBD2, 0xFFCDBF99, 0xFF8F8466, 0xFFD4AF37, 0xFF8FE39B, 0xFFF0C674, 0xFFFF7B72,
                    3, false, 34, false),
            new Theme("vault", "Vault", "inter",
                    0xF2202328, 0xF2131518, 0x70C9A227, 0x24FFFFFF, 0x12FFFFFF, 0x28E0B84A,
                    0xFFF2F2F2, 0xFFB3B6BC, 0xFF767A82, 0xFFE0B84A, 0xFF7CE38B, 0xFFFFC66D, 0xFFFF6B6B,
                    2, false, 34, false),
            new Theme("royal", "Royal", "montserrat",
                    0xF0241336, 0xF0170B26, 0x80F2C14E, 0x26FFFFFF, 0x16FFFFFF, 0x30F2C14E,
                    0xFFFBF3FF, 0xFFD2C2E6, 0xFF9584AE, 0xFFF2C14E, 0xFF8DEBB0, 0xFFFFD27A, 0xFFFF8A8A,
                    5, true, 30, false),
            new Theme("banknote", "Banknote", "nunito",
                    0xF2EEF4E6, 0xF2DCE9D2, 0x704E8A55, 0x60FFFFFF, 0x123E6B44, 0x204E8A55,
                    0xFF1E3322, 0xFF3F5A44, 0xFF6F8A73, 0xFF2F7D3A, 0xFF2E8B45, 0xFFB07A1A, 0xFFC0392B,
                    3, false, 30, true),
    };

    public static final String[] FONTS = {"theme", "minecraft", "clean", "inter", "montserrat", "nunito", "mono"};
    public static final String[] FONT_NAMES = {"Theme's own", "Minecraft", "Clean sans", "Inter", "Montserrat", "Nunito", "Mono"};

    public static Theme current() {
        for (Theme t : ALL) if (t.id.equals(Store.prefs.theme)) return t;
        return ALL[0];
    }

    /** The font in use: the theme's unless settings override it. */
    public static String fontId() {
        String f = Store.prefs.font;
        return f == null || f.equals("theme") ? current().font : f;
    }

    /** Sharpness levels shipped with the loader (oversample = pixels per font pixel). */
    private static final int[] LEVELS = {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 12};
    private static final java.util.Map<String, Boolean> available = new java.util.HashMap<>();

    /**
     * The font for text drawn {@code scale} times bigger than normal. Scaled-up text needs a sharper copy of the font
     * (rasterised at GUI scale x text scale), or it's a small rendering stretched and looks soft.
     */
    private static FontDescription description(float scale) {
        String f = fontId();
        if (f.equals("minecraft")) return null; // pixel font: integer scaling stays crisp
        int want = (int) Math.ceil(Math.max(1, Minecraft.getInstance().getWindow().getGuiScale()) * Math.max(1f, scale) - 0.01);
        int pick = -1;
        for (int l : LEVELS) if (l <= Math.max(want, 1) && exists(f + "_" + l)) pick = l;
        for (int l : LEVELS) if (l >= want && exists(f + "_" + l)) { pick = l; break; }
        if (pick < 0) return null; // this loader doesn't ship that font yet: use Minecraft's rather than show boxes
        return new FontDescription.Resource(Identifier.fromNamespaceAndPath("bazaaredge", f + "_" + pick));
    }

    /** Whether the loader ships this font file (older loaders have fewer sharpness levels). */
    private static boolean exists(String name) {
        return available.computeIfAbsent(name, n -> Minecraft.getInstance().getResourceManager()
                .getResource(Identifier.fromNamespaceAndPath("bazaaredge", "font/" + n + ".json")).isPresent());
    }

    // ------------------------------------------------------------------ text in the theme's font

    public static MutableComponent c(String s) { return c(s, 1f); }

    public static MutableComponent c(String s, float scale) {
        FontDescription d = description(scale);
        MutableComponent m = Component.literal(s);
        return d == null ? m : m.withStyle(st -> st.withFont(d));
    }

    /** Text drawn {@code scale} times bigger, from a font copy sharp enough for that size. */
    public static void txtScaled(GuiGraphicsExtractor g, Font font, String s, float x, float y, int color, boolean shadow, float scale) {
        g.pose().pushMatrix();
        g.pose().translate(x, y);
        g.pose().scale(scale, scale);
        if (Hd.fade < 1f && Hd.f(color) >>> 24 < 6) { g.pose().popMatrix(); return; }
        g.text(font, c(s, scale), 0, 0, Hd.f(color), shadow);
        g.pose().popMatrix();
    }

    // ------------------------------------------------------------------ subtle effects

    /** "off", "subtle" or "full". */
    public static String effects() {
        String e = Store.prefs.textEffects;
        return e == null ? "subtle" : e;
    }

    /**
     * Text with a soft glow behind it and, now and then, a light shimmer sweeping across. Glow: the text drawn faintly
     * around itself in the glow colour. Shimmer: letters brighten as a band passes over them.
     */
    public static void fancy(GuiGraphicsExtractor g, Font font, String s, float x, float y, int color, int glow, float scale) {
        grad(g, font, s, x, y, new int[]{color, mix(color, glow, 0.45f), mix(color, 0xFFFFFFFF, 0.25f)}, 4200, scale, true, 0);
    }

    // ------------------------------------------------------------------ flowing colour (like a chat-title gradient)

    /** Realised profit: confident, per theme. */
    public static int[] realised() {
        return switch (current().id()) {
            case "clean" -> new int[]{0xFF5EE3A1, 0xFF6EC8FE, 0xFF8FF0C0};
            case "pastel" -> new int[]{0xFF9FE6C3, 0xFFB8E0FF, 0xFFC9F2A7};
            case "terminal" -> new int[]{0xFF54E08A, 0xFFB6FF6A, 0xFF2FD6A0};
            case "glass" -> new int[]{0xFF7CF5B0, 0xFF6FD8FF, 0xFFB4F59A};
            case "neon" -> new int[]{0xFF3EFFB0, 0xFF3EE8FF, 0xFFB6FF3E};
            case "paper" -> new int[]{0xFF3E8E4A, 0xFF2E7D6E, 0xFF5A9A3A};
            default -> new int[]{0xFF62F28E, 0xFF35DCC6, 0xFF9AF27A};
        };
    }

    /** Pending profit: its own quieter warm shade, per theme. */
    public static int[] pending() {
        return switch (current().id()) {
            case "clean" -> new int[]{0xFFE0B070, 0xFFF5D9A8, 0xFFD9A05A};
            case "pastel" -> new int[]{0xFFFFC8A2, 0xFFFFB3C7, 0xFFFFD6A5};
            case "terminal" -> new int[]{0xFFE8D36A, 0xFFFFB347, 0xFFF0E68C};
            case "glass" -> new int[]{0xFFFFC98A, 0xFFFFB0C8, 0xFFFFD9A0};
            case "neon" -> new int[]{0xFFFFE03E, 0xFFFFA63E, 0xFFFFF08A};
            case "paper" -> new int[]{0xFFB8662A, 0xFFC98A3A, 0xFFA85A20};
            default -> new int[]{0xFFD98E4A, 0xFFF2C48A, 0xFFE0A060};
        };
    }

    /** Losses, per theme. */
    public static int[] loss() {
        return switch (current().id()) {
            case "pastel" -> new int[]{0xFFFF9AA2, 0xFFFFB8C8, 0xFFF58AA8};
            case "terminal" -> new int[]{0xFFFF6B6B, 0xFFFF8F5A, 0xFFE84A5F};
            default -> new int[]{0xFFFF6B6B, 0xFFFF9C8A, 0xFFF25C7A};
        };
    }

    /** Titles, per theme. */
    public static int[] titleStops() {
        int a = current().accent();
        return switch (current().id()) {
            case "clean" -> new int[]{a, mix(a, 0xFF9EE7FF, 0.6f), mix(a, 0xFFFFFFFF, 0.4f)};
            case "pastel" -> new int[]{0xFFC9A7FF, 0xFFFFB3E6, 0xFFA7E8FF};
            case "terminal" -> new int[]{0xFF54E08A, 0xFFB6FF6A, 0xFF2FD6A0};
            case "glass" -> new int[]{a, 0xFFC9A7FF, 0xFFFFFFFF};
            case "neon" -> new int[]{a, 0xFF3EE8FF, 0xFFB46BFF};
            case "paper" -> new int[]{a, mix(a, 0xFF7A3A2A, 0.5f), mix(a, 0xFFB8862A, 0.5f)};
            default -> new int[]{a, mix(a, 0xFFFF8AD8, 0.6f), mix(a, 0xFFFFFFFF, 0.3f)};
        };
    }

    /** Colour at {@code t} (any number; wraps) along a looping gradient through {@code stops}. */
    public static int sample(int[] stops, double t) {
        t = t - Math.floor(t);
        double f = t * stops.length;
        int i = (int) Math.floor(f) % stops.length, j = (i + 1) % stops.length;
        double k = f - Math.floor(f);
        k = k * k * (3 - 2 * k); // ease between stops
        return mix(stops[i], stops[j], (float) k);
    }

    /** How far the colours have drifted: 0..1 over {@code periodMs}. */
    public static double phase(long periodMs) {
        if (!Glow.animations()) return 0;
        return (System.currentTimeMillis() % periodMs) / (double) periodMs;
    }

    /**
     * Text whose colour flows through {@code stops}, letter by letter, drifting slowly. {@code periodMs}: how long one
     * full drift takes (slower = calmer). {@code glow}: soft halo in the gradient's middle colour. {@code brighten}
     * pushes towards white (0..1, for flashes). Returns the width drawn. Plain colour when effects are off.
     */
    public static int grad(GuiGraphicsExtractor g, Font font, String s, float x, float y, int[] stops, long periodMs,
                           float scale, boolean glow, float brighten) {
        boolean off = effects().equals("off");
        int n = Math.max(1, s.length());
        int[] cols = new int[s.length()];
        double ph = phase(periodMs);
        for (int i = 0; i < s.length(); i++)
            cols[i] = mix(off ? stops[0] : sample(stops, (i + 0.5) / n * 0.55 - ph), 0xFFFFFFFF, brighten);
        // one piece of text with a colour per letter: the font lays it out properly (no gaps from drawing letters apart)
        MutableComponent comp = colored(s, cols, scale);
        int wGui = Math.round(font.width(comp) * scale);
        if (glow && !off && s.length() > 0) {
            // a soft haze of the text's colour behind it, breathing; the letters themselves stay crisp
            boolean full = effects().equals("full");
            float breathe = 0.7f + 0.3f * Glow.pulse(2800);
            float hgt = font.lineHeight * scale;
            int gc = cols[s.length() / 2];
            // two layers: a tight glow hugging the letters, and a faint wide bloom
            Hd.haze(g, x + hgt * 0.1, y + hgt * 0.25, Math.max(1, wGui - hgt * 0.2), hgt * 0.5, 1.5 + scale,
                    gc, (int) ((full ? 0x46 : 0x2C) * breathe));
            Hd.haze(g, x + hgt * 0.2, y + hgt * 0.3, Math.max(1, wGui - hgt * 0.4), hgt * 0.4, 5 + 3 * scale,
                    gc, (int) ((full ? 0x26 : 0x16) * breathe));
        }
        g.pose().pushMatrix();
        g.pose().translate(x, y);
        g.pose().scale(scale, scale);
        if (Hd.fade >= 1f || Hd.f(0xFF000000) >>> 24 >= 6) g.text(font, comp, 0, 0, Hd.f(0xFFFFFFFF), false);
        g.pose().popMatrix();
        return wGui;
    }

    /** Text with its own colour per letter, in the theme's font at a sharpness suited to {@code scale}. */
    public static MutableComponent colored(String s, int[] cols, float scale) {
        FontDescription d = description(scale);
        MutableComponent out = Component.empty();
        for (int i = 0; i < s.length(); i++) {
            final int rgb = cols[i] & 0xFFFFFF;
            out.append(Component.literal(String.valueOf(s.charAt(i))).withStyle(st -> {
                net.minecraft.network.chat.Style x = st.withColor(net.minecraft.network.chat.TextColor.fromRgb(rgb));
                return d == null ? x : x.withFont(d);
            }));
        }
        return out;
    }

    /** The same fine glow, drawn as one copy of the whole word per ring direction (much cheaper than per letter). */
    private static void glowWord(GuiGraphicsExtractor g, Font font, MutableComponent word, int color, float scale, boolean full) {
        int gs = Math.max(1, Minecraft.getInstance().getWindow().getGuiScale());
        float px = 1f / (gs * scale);
        float breathe = 0.72f + 0.28f * Glow.pulse(2600);
        int rings = full ? 4 : 3;
        float base = (full ? 0x40 : 0x2A) * breathe;
        float[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {0.7f, 0.7f}, {-0.7f, 0.7f}, {0.7f, -0.7f}, {-0.7f, -0.7f}};
        int rgb = color & 0xFFFFFF;
        for (int r = rings; r >= 1; r--) {
            float k = 1 - (r - 1) / (float) rings;
            int a = Hd.f255(Math.round(base * k * k));
            if (a < (Hd.fade < 1f ? 6 : 3)) continue; // (very faint text would draw at full strength)
            float d = r * px * 1.15f;
            for (float[] dir : dirs) {
                g.pose().pushMatrix();
                g.pose().translate(dir[0] * d, dir[1] * d);
                g.text(font, word, 0, 0, (a << 24) | rgb, false);
                g.pose().popMatrix();
            }
        }
    }

    /**
     * A fine glow behind letters, at the screen's real pixels: thin rings of copies, 1, 2 and 3 pixels out in eight
     * directions, each tinted with its own letter's colour and fading outwards; the whole glow breathes slowly.
     */
    private static void glowLetters(GuiGraphicsExtractor g, Font font, MutableComponent[] chs, int[] xs, int[] cols,
                                    float scale, boolean full) {
        int gs = Math.max(1, Minecraft.getInstance().getWindow().getGuiScale());
        float px = 1f / (gs * scale); // one screen pixel, in the current (scaled) units
        float breathe = 0.72f + 0.28f * Glow.pulse(2600);
        int rings = full ? 4 : 3;
        float base = (full ? 0x40 : 0x2A) * breathe;
        float[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {0.7f, 0.7f}, {-0.7f, 0.7f}, {0.7f, -0.7f}, {-0.7f, -0.7f}};
        for (int r = rings; r >= 1; r--) {
            float k = 1 - (r - 1) / (float) rings;
            int a = Hd.f255(Math.round(base * k * k));
            if (a < (Hd.fade < 1f ? 6 : 3)) continue; // (very faint text would draw at full strength)
            float d = r * px * 1.15f;
            for (float[] dir : dirs) {
                g.pose().pushMatrix();
                g.pose().translate(dir[0] * d, dir[1] * d);
                for (int i = 0; i < chs.length; i++) g.text(font, chs[i], xs[i], 0, (a << 24) | (cols[i] & 0xFFFFFF), false);
                g.pose().popMatrix();
            }
        }
    }

    private static int mix(int a, int b, float k) {
        int ar = (a >> 16) & 255, ag = (a >> 8) & 255, ab = a & 255, aa = (a >>> 24);
        int br = (b >> 16) & 255, bg = (b >> 8) & 255, bb = b & 255;
        return (aa << 24) | ((int) (ar + (br - ar) * k) << 16) | ((int) (ag + (bg - ag) * k) << 8) | (int) (ab + (bb - ab) * k);
    }

    public static int w(Font font, String s) { return font.width(c(s)); }
    public static int w(Font font, FormattedCharSequence s) { return font.width(s); }

    /** Whether text at this colour is too faded to draw (very low alpha would show at full strength). */
    private static boolean hidden(int color) { return Hd.fade < 1f && Hd.f(color) >>> 24 < 6; }

    public static void txt(GuiGraphicsExtractor g, Font font, String s, int x, int y, int color, boolean shadow) {
        if (hidden(color)) return;
        g.text(font, c(s), x, y, Hd.f(color), current().id().equals("glass")); // dark panels: no shadow (it muddies); clear glass: shadow for contrast
    }

    public static void txt(GuiGraphicsExtractor g, Font font, FormattedCharSequence s, int x, int y, int color, boolean shadow) {
        if (hidden(color)) return;
        g.text(font, s, x, y, Hd.f(color), current().id().equals("glass"));
    }

    public static void ctxt(GuiGraphicsExtractor g, Font font, String s, int cx, int y, int color) {
        if (hidden(color)) return;
        g.text(font, c(s), cx - w(font, s) / 2, y, Hd.f(color), false);
    }

    /** The longest start of {@code s} that fits in {@code width}. */
    public static String fit(Font font, String s, int width) {
        if (w(font, s) <= width) return s;
        int n = s.length();
        while (n > 0 && w(font, s.substring(0, n)) > width) n--;
        return s.substring(0, n);
    }
}
