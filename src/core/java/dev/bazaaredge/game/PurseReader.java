package dev.bazaaredge.game;

import dev.bazaaredge.engine.Text;
import net.minecraft.client.Minecraft;
import net.minecraft.world.scores.DisplaySlot;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.PlayerScoreEntry;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads "Purse: 12,345,678" (or "Piggy: ...") from the SkyBlock sidebar. */
public final class PurseReader {
    private static final Pattern PURSE = Pattern.compile("(?:Purse|Piggy): ([\\d,]+(?:\\.\\d+)?)");

    /** Coins in your purse, or NaN when the sidebar doesn't show it (not in SkyBlock, or hidden). */
    public static double read() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return Double.NaN;
        Scoreboard board = mc.level.getScoreboard();
        Objective side = board.getDisplayObjective(DisplaySlot.SIDEBAR);
        if (side == null) return Double.NaN;
        for (PlayerScoreEntry e : board.listPlayerScores(side)) {
            PlayerTeam team = board.getPlayersTeam(e.owner());
            String line = Text.strip(PlayerTeam.formatNameForTeam(team, e.ownerName()).getString());
            Matcher m = PURSE.matcher(line);
            if (m.find()) return Text.parseNumber(m.group(1));
        }
        return Double.NaN;
    }
}
