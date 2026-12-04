package com.bridge.ui;

import com.bridge.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;

/**
 * 无闪烁侧边栏：每行用一个队伍的前缀承载文字，更新时只改前缀。
 */
public class Board {

    private static final String[] ENTRIES = new String[15];

    static {
        String hex = "0123456789abcdef";
        for (int i = 0; i < ENTRIES.length; i++) {
            ENTRIES[i] = "\u00a7" + hex.charAt(i) + "\u00a7r";
        }
    }

    private final Scoreboard scoreboard;
    private final Objective objective;
    private final Team[] teams = new Team[15];

    public Board(Player player, String title) {
        this.scoreboard = Bukkit.getScoreboardManager().getNewScoreboard();
        this.objective = scoreboard.registerNewObjective("bridge", "dummy");
        this.objective.setDisplaySlot(DisplaySlot.SIDEBAR);
        this.objective.setDisplayName(Text.color(title));
        for (int i = 0; i < teams.length; i++) {
            Team team = scoreboard.registerNewTeam("line" + i);
            team.addEntry(ENTRIES[i]);
            team.setPrefix("");
            teams[i] = team;
            objective.getScore(ENTRIES[i]).setScore(teams.length - i);
        }
        player.setScoreboard(scoreboard);
    }

    public void setTitle(String title) {
        String value = Text.color(title);
        if (value.length() > 32) {
            value = value.substring(0, 32);
        }
        if (!value.equals(objective.getDisplayName())) {
            objective.setDisplayName(value);
        }
    }

    public void setLine(int index, String text) {
        if (index < 0 || index >= teams.length) {
            return;
        }
        String line = text == null ? "" : Text.color(text);
        String prefix;
        String suffix = null;
        if (line.length() > 16) {
            int cut = 16;
            // 不要把一个颜色符号拆开
            if (line.charAt(cut - 1) == '\u00a7') {
                cut--;
            }
            prefix = line.substring(0, cut);
            suffix = line.substring(cut);
            if (suffix.length() > 16) {
                suffix = suffix.substring(0, 16);
            }
        } else {
            prefix = line;
        }
        Team team = teams[index];
        if (!prefix.equals(team.getPrefix())) {
            team.setPrefix(prefix);
        }
        String oldSuffix = team.getSuffix();
        if (suffix == null) {
            if (oldSuffix != null && !oldSuffix.isEmpty()) {
                team.setSuffix("");
            }
        } else if (!suffix.equals(oldSuffix)) {
            team.setSuffix(suffix);
        }
    }

    public void clearLine(int index) {
        setLine(index, "");
    }

    /** 隐藏指定行（把分数去掉）。 */
    public void removeLine(int index) {
        if (index < 0 || index >= teams.length) {
            return;
        }
        scoreboard.resetScores(ENTRIES[index]);
        teams[index].setPrefix("");
        teams[index].setSuffix("");
    }

    public void remove() {
        try {
            objective.unregister();
        } catch (Throwable ignored) {
        }
    }

    public Scoreboard scoreboard() {
        return scoreboard;
    }
}
