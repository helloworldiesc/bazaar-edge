package dev.bazaaredge.game;

import dev.bazaaredge.BazaarEdge;
import dev.bazaaredge.engine.Text;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.PlayerTabOverlay;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Whether the Cookie Buff is on. It's what allows /bz, /managebazaarorders and /trades anywhere; without it the bazaar
 * only opens at its NPC in the Hub, so the guide says that and uses the menus' own buttons instead of commands.
 * Read from the tab list's footer, and from Hypixel's refusal when a command needed it.
 */
public final class Cookie {
    private Cookie() {}

    enum State { UNKNOWN, ACTIVE, NONE }

    private static State state = State.UNKNOWN;
    private static String area = "";
    private static boolean warned, logged;

    /** Known to be off: commands that need it would only be refused. */
    public static boolean missing() { return state == State.NONE; }

    private static boolean inHub() { return area.equalsIgnoreCase("Hub"); }

    private static final Pattern REFUSED = Pattern.compile("^You (?:need|must have|don't have|do not have)\\b.*\\b(?:cookie buff|booster cookie)", Pattern.CASE_INSENSITIVE);
    private static final Pattern PART = Pattern.compile("(\\d+)\\s*(days?|hours?|minutes?|seconds?|[dhms])\\b", Pattern.CASE_INSENSITIVE);

    /** A chat line, colours removed. */
    public static void chat(String line) {
        if (line.startsWith("You consumed a Booster Cookie")) set(State.ACTIVE);
        else if (REFUSED.matcher(line).find()) set(State.NONE);
    }

    private static void set(State s) {
        if (s == state) return;
        State was = state;
        state = s;
        warned = false;
        BazaarEdge.LOG.info("[cookie] {} -> {}", was, s);
        if (s == State.NONE) Fx.info("No cookie buff: the bazaar opens at its NPC in the Hub");
        else if (s == State.ACTIVE && was == State.NONE) Fx.info("Cookie buff on: /flip works anywhere again");
    }

    /** About once a second. */
    public static void tick() {
        try {
            String footer = footer();
            if (footer != null && footer.toLowerCase(Locale.ROOT).contains("cookie buff")) readFooter(footer);
            Minecraft mc = Minecraft.getInstance();
            if (mc.getConnection() != null) for (PlayerInfo i : mc.getConnection().getListedOnlinePlayers()) {
                Component c = i.getTabListDisplayName();
                if (c == null) continue;
                String s = Text.strip(c.getString()).trim();
                if (s.startsWith("Area: ") || s.startsWith("Dungeon: ")) { area = s.substring(s.indexOf(' ') + 1).trim(); break; }
            }
        } catch (Exception e) {
            if (!logged) { logged = true; BazaarEdge.LOG.info("[cookie] can't read the tab list: {}", e.toString()); }
        }
    }

    /** "Cookie Buff" and, after it, the time left or "Not active! Obtain booster cookies ...". */
    static void readFooter(String footer) {
        String low = footer.toLowerCase(Locale.ROOT);
        String after = low.substring(low.indexOf("cookie buff") + 11).trim();
        if (after.startsWith(":")) after = after.substring(1).trim();
        String line = after.lines().findFirst().orElse("").trim();
        if (line.startsWith("not active")) { set(State.NONE); return; }
        double secs = seconds(line);
        if (secs <= 0) return; // wording it doesn't know: leave it as it was
        set(State.ACTIVE);
        if (secs < 1800 && !warned) { warned = true; Fx.info("Cookie buff ends in " + Math.max(1, Math.round(secs / 60)) + " min"); }
    }

    private static double seconds(String s) {
        Matcher m = PART.matcher(s);
        double t = 0;
        while (m.find()) t += Double.parseDouble(m.group(1)) * switch (Character.toLowerCase(m.group(2).charAt(0))) {
            case 'd' -> 86400; case 'h' -> 3600; case 'm' -> 60; default -> 1;
        };
        return t;
    }

    // the tab list sits on Gui in 26.1 and on its Hud in 26.2, and its footer is private in both
    private static Field footerField;

    private static String footer() throws ReflectiveOperationException {
        PlayerTabOverlay tab = tabList();
        if (tab == null) return null;
        if (footerField == null) { footerField = PlayerTabOverlay.class.getDeclaredField("footer"); footerField.setAccessible(true); }
        Component c = (Component) footerField.get(tab);
        return c == null ? null : Text.strip(c.getString());
    }

    private static PlayerTabOverlay tabList() throws ReflectiveOperationException {
        Object gui = Minecraft.getInstance().gui;
        PlayerTabOverlay direct = tabOf(gui);
        if (direct != null) return direct;
        for (Field f : gui.getClass().getDeclaredFields()) {
            if (!f.getType().getName().startsWith("net.minecraft.client.gui.")) continue;
            f.setAccessible(true);
            Object part = f.get(gui);
            PlayerTabOverlay t = part == null ? null : tabOf(part);
            if (t != null) return t;
        }
        return null;
    }

    private static PlayerTabOverlay tabOf(Object o) throws ReflectiveOperationException {
        try {
            Method m = o.getClass().getMethod("getTabList");
            return m.invoke(o) instanceof PlayerTabOverlay t ? t : null;
        } catch (NoSuchMethodException e) { return null; }
    }

    private static boolean needsCookie(String cmd) {
        return cmd != null && (cmd.equals("/bz") || cmd.startsWith("/bz ") || cmd.startsWith("/managebazaarorders") || cmd.startsWith("/bazaar") || cmd.startsWith("/trades"));
    }

    /** The same step, without commands that would be refused. */
    static Guide.Step adapt(Guide.Step s, Menu m) {
        if (!missing() || s == null || !needsCookie(s.chatPrefill())) return s;
        boolean trades = s.chatPrefill().startsWith("/trades"), inBazaar = m != null && m.isBazaar();
        List<String> d = new ArrayList<>();
        for (String line : s.details()) {
            String low = line.toLowerCase(Locale.ROOT);
            if (low.contains("/trades")) d.add("Open any shop");
            else if (low.startsWith("then /flip")) d.add("Then" + line.substring(10));
            else if (!low.contains("/flip") && !low.contains("middle click")) d.add(line);
        }
        int slot = s.slotIndex();
        String head = s.headline();
        if (inBazaar && !trades) {
            // leaving would mean walking up to the NPC again: go back inside the menus instead
            Menu.SlotText back = m.find("go back");
            boolean leaving = slot < 0 || head.startsWith("Exit this menu");
            if (leaving && back != null && s.tone() != Guide.Tone.GOOD) {
                slot = back.index();
                if (head.startsWith("Exit")) head = "Go back";
                else d.add("Go back to the bazaar");
            }
        } else if (!trades) d.add(inHub() ? "No cookie buff: open the Bazaar at its NPC, in the Bazaar Alley" : "No cookie buff: the Bazaar's NPC is in the Hub");
        return new Guide.Step(slot, head, d, s.tone(), s.signValue(), s.signLabel(), trades || inBazaar || inHub() ? null : "/warp hub", s.marks());
    }
}
