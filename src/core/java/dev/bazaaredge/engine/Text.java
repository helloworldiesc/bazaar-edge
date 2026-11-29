package dev.bazaaredge.engine;

import java.util.Locale;

/** Small text helpers shared by the engine and the mod. */
public final class Text {
    private Text() {}

    /** Removes Minecraft colour codes (the section sign and the character after it). */
    public static String strip(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '§' && i + 1 < s.length()) { i++; continue; }
            b.append(c);
        }
        return b.toString().trim();
    }

    /** "12,345.6" or "1.2m" or "500k" to a number; NaN when it isn't one. */
    public static double parseNumber(String s) {
        if (s == null) return Double.NaN;
        String t = s.trim().toLowerCase(Locale.ROOT).replace(",", "");
        double mult = 1;
        if (t.endsWith("b")) { mult = 1e9; t = t.substring(0, t.length() - 1); }
        else if (t.endsWith("m")) { mult = 1e6; t = t.substring(0, t.length() - 1); }
        else if (t.endsWith("k")) { mult = 1e3; t = t.substring(0, t.length() - 1); }
        try { return Double.parseDouble(t) * mult; } catch (NumberFormatException e) { return Double.NaN; }
    }

    /** Short coin amounts: 950, 12.3k, 4.56m, 1.2b. */
    public static String coins(double v) {
        double a = Math.abs(v);
        String sign = v < 0 ? "-" : "";
        if (a >= 1e9) return sign + trim(a / 1e9, 2) + "b";
        if (a >= 1e6) return sign + trim(a / 1e6, 2) + "m";
        if (a >= 1e4) return sign + trim(a / 1e3, 1) + "k";
        return sign + trim(a, a < 100 ? 1 : 0);
    }

    /** A price as Hypixel wants it typed: one decimal at most, no grouping. */
    public static String price(double v) {
        double r = Math.round(v * 10) / 10.0;
        return r == Math.floor(r) ? String.valueOf((long) r) : String.format(Locale.ROOT, "%.1f", r);
    }

    public static String minutes(double hours) {
        if (Double.isNaN(hours) || Double.isInfinite(hours)) return "?";
        double m = hours * 60;
        if (m < 1) return "<1 min";
        if (m < 90) return Math.round(m) + " min";
        return trim(hours, 1) + " h";
    }

    private static String trim(double v, int decimals) {
        String s = String.format(Locale.ROOT, "%." + decimals + "f", v);
        if (s.contains(".")) s = s.replaceAll("0+$", "").replaceAll("\\.$", "");
        return s;
    }

    /** Lower-case, colour-free, single-spaced: for matching item names against menu text. */
    public static String key(String s) {
        return strip(s).toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").trim();
    }
}
