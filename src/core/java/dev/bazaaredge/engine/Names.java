package dev.bazaaredge.engine;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Item names. Hypixel's item list doesn't name every bazaar product (shards, enchantment books, essences), so those
 * get a name built from the product ID in the same shape the game shows. Matching never relies on exact wording:
 * {@link #signature} compares the words in any order, with Roman numerals and digits treated alike, so
 * "Shard Komodo Dragon" matches "Komodo Dragon Shard" and "Enchantment Harvesting 6" matches "Harvesting VI".
 */
public final class Names {
    private Names() {}

    private static final String[] ROMAN = {"", "I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X"};
    private static final Map<String, String> ROMAN_TO_DIGIT = Map.of("i", "1", "ii", "2", "iii", "3", "iv", "4", "v", "5",
            "vi", "6", "vii", "7", "viii", "8", "ix", "9", "x", "10");
    /** Words that are often there in one wording and missing in the other. */
    private static final Set<String> FILLER = Set.of("shard", "enchantment", "book", "essence", "ultimate");
    /** Ultimate enchantments whose name keeps the word Ultimate. */
    private static final Set<String> KEEP_ULTIMATE = Set.of("WISE", "JERRY");
    /**
     * Enchantments whose in-game name the product ID doesn't spell: punctuation it can't carry, or a rename that kept
     * the old ID (the Mana enchantments became Vitality ones; the bazaar search only knows the new names).
     */
    private static final Map<String, String> SPELLED = Map.of(
            "BOBBIN_TIME", "Bobbin' Time",
            "STRONG_MANA", "Strong Vitality",
            "FEROCIOUS_MANA", "Vivacious Vitality",
            "HARDENED_MANA", "Hardened Vitality",
            "MANA_VAMPIRE", "Vampiric Vitality");

    /** Shards whose in-game name the product ID doesn't spell. Without these an order isn't recognised as that item. */
    private static final Map<String, String> SHARDS = Map.ofEntries(
            Map.entry("ABYSSAL_LANTERN", "Abyssal Lanternfish"), Map.entry("BRUISER", "Zealot Bruiser"),
            Map.entry("BURNINGSOUL", "Inferno Demonlord"), Map.entry("CINDER_BAT", "Cinderbat"),
            Map.entry("CROPEETLE", "Beetle"), Map.entry("ENDSTONE_PROTECTOR", "End Stone Protector"),
            Map.entry("FLIP_FLOPPER", "Flipflopper"), Map.entry("LOTUS_FISH", "Lotusfish"),
            Map.entry("NIGHT_SQUID", "Inkling"), Map.entry("PACKRAT_SKULL", "Packrat"),
            Map.entry("PEST", "Field Mouse"), Map.entry("SEA_ARCHER", "Bogged"),
            Map.entry("SEA_EMPEROR", "Loch Emperor"), Map.entry("SEA_SHINE", "Seashine"),
            Map.entry("STRIDER_SURFER", "Stridersurfer"), Map.entry("TERMITE", "Earthworm"),
            Map.entry("WITHER_SPECTER", "Wither Spectre"));

    /** Product ID to in-game name, seen while playing, for a name that isn't covered above. */
    private static final Map<String, String> SEEN = new java.util.concurrent.ConcurrentHashMap<>();

    public static void seen(String id, String name) { SEEN.put(id, Text.strip(name).trim()); }

    /** The name seen in game for this product, or null. */
    public static String seen(String id) { return SEEN.get(id); }

    /**
     * A shorter search for a name the bazaar search didn't find (its wording may differ from ours): the longest word
     * that isn't a level numeral or a filler word. "Bobbin Time III" -> "Bobbin". Null when there's nothing shorter.
     */
    public static String searchWord(String name) {
        String best = null;
        for (String w : Text.strip(name).split("[^A-Za-z0-9]+")) {
            String l = w.toLowerCase(Locale.ROOT);
            if (w.length() < 3 || ROMAN_TO_DIGIT.containsKey(l) || l.matches("\\d+") || FILLER.contains(l)) continue;
            if (best == null || w.length() > best.length()) best = w;
        }
        return best == null || best.equalsIgnoreCase(name.trim()) ? null : best;
    }

    /**
     * What to type into the bazaar search: the name without a trailing level, since the search finds nothing for
     * "Strong Mana V" or "Bobbin' Time III". The results still list every level, and the right one is picked from them.
     */
    public static String searchName(String name) {
        String n = name.trim();
        int cut = n.lastIndexOf(' ');
        if (cut <= 0) return n;
        String last = n.substring(cut + 1).toLowerCase(Locale.ROOT);
        return ROMAN_TO_DIGIT.containsKey(last) || last.matches("\\d+") ? n.substring(0, cut).trim() : n;
    }

    /** A display name for a product ID the item list doesn't cover. */
    public static String display(String id) {
        String known = id.startsWith("SHARD_") ? SHARDS.get(id.substring(6)) : null;
        if (known != null) return known + " Shard";
        // Hypixel marks reworked products with NEW in the ID (ENCHANTMENT_LOOTING_NEW_7 is Looting VII in game)
        id = id.replaceAll("_NEW(?=_[0-9]+$|$)", "");
        if (id.startsWith("SHARD_")) return title(id.substring(6)) + " Shard";
        if (id.startsWith("ESSENCE_")) return title(id.substring(8)) + " Essence";
        if (id.startsWith("ENCHANTMENT_")) {
            String rest = id.substring(12);
            int cut = rest.lastIndexOf('_');
            String level = "";
            if (cut > 0 && rest.substring(cut + 1).matches("\\d+")) {
                int n = Integer.parseInt(rest.substring(cut + 1));
                level = n > 0 && n < ROMAN.length ? " " + ROMAN[n] : " " + n;
                rest = rest.substring(0, cut);
            }
            if (rest.startsWith("ULTIMATE_")) {
                String inner = rest.substring(9);
                rest = KEEP_ULTIMATE.contains(inner) ? rest : inner;
            }
            // the bazaar search matches names as written, punctuation included: spell these the way the game does
            String spelled = SPELLED.get(rest);
            if (spelled != null) return spelled + level;
            if (rest.startsWith("TURBO_")) return "Turbo-" + title(rest.substring(6)).replace(' ', '-') + level; // Turbo-Wheat
            return title(rest) + level;
        }
        return title(id);
    }

    /** ENCHANTED_DIAMOND -> Enchanted Diamond. */
    public static String title(String raw) {
        StringBuilder b = new StringBuilder();
        for (String w : raw.split("[_:]")) {
            if (w.isEmpty()) continue;
            if (b.length() > 0) b.append(' ');
            b.append(w.charAt(0)).append(w.substring(1).toLowerCase(Locale.ROOT));
        }
        return b.toString();
    }

    /** Order-free comparison key: lower-case words, sorted, numerals as digits, filler words dropped. */
    public static String signature(String name) {
        String s = Text.strip(name).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9 ]", " ");
        List<String> words = new ArrayList<>();
        for (String w : s.split(" +")) {
            if (w.isEmpty() || FILLER.contains(w)) continue;
            words.add(ROMAN_TO_DIGIT.getOrDefault(w, w));
        }
        String[] a = words.toArray(new String[0]);
        Arrays.sort(a);
        return String.join(" ", a);
    }
}
