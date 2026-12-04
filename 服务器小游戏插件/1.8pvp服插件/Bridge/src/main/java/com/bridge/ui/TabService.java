package com.bridge.ui;

import com.bridge.BridgePlugin;
import com.bridge.game.Match;
import com.bridge.model.Format;
import com.bridge.model.GameTeam;
import com.bridge.util.Packets;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * TAB 列表页眉页脚。
 * <p>
 * 战桥的每个状态（大厅、排队、场地等待、准备、倒计时、比赛、结算）都在这里同步：
 * 大厅显示在线/比赛中/排队与排队模式；进入比赛后显示地图、模式、比分、队伍、准备人数与时间。
 */
public class TabService {

    private final BridgePlugin plugin;
    private final Set<UUID> applied = new HashSet<UUID>();

    public TabService(BridgePlugin plugin) {
        this.plugin = plugin;
    }

    public void update(Player player) {
        if (!plugin.config().tabEnabled) {
            return;
        }
        Match match = plugin.games() == null ? null : plugin.games().matchOf(player);
        if (match != null) {
            set(player, matchHeader(match), matchFooter(match, player));
            applied.add(player.getUniqueId());
            return;
        }
        Match watching = plugin.games() == null ? null : plugin.games().spectatingOf(player);
        if (watching != null) {
            set(player, matchHeader(watching), matchFooter(watching, player));
            applied.add(player.getUniqueId());
            return;
        }
        if (!plugin.lobby().isInLobbyWorld(player)) {
            // 只在离开战桥大厅的那一次清空，避免和起床的 TAB 页眉页脚打架
            if (applied.remove(player.getUniqueId())) {
                Packets.tab(player, "", "");
            }
            return;
        }
        Format queued = plugin.games() == null ? null : plugin.games().queuedFormat(player);
        String footer = fill(plugin.config().tabFooter)
                + "\n&7状态: " + (queued == null ? "&a大厅待命" : "&e排队中 &7(" + queued.display() + ")");
        set(player, fill(plugin.config().tabHeader), footer);
        applied.add(player.getUniqueId());
    }

    private String matchHeader(Match match) {
        return fill(plugin.config().tabHeader)
                + "\n&7" + match.arena().display() + " &8| &f" + match.format().display();
    }

    private String matchFooter(Match match, Player player) {
        GameTeam team = match.teamOf(player);
        String teamText = team == null ? "&7观战" : team.colored();
        StringBuilder footer = new StringBuilder();
        footer.append("&f状态: &e").append(match.state().display())
                .append(" &8| &f比分 &c").append(match.score(GameTeam.RED))
                .append(" &7- &9").append(match.score(GameTeam.BLUE));
        footer.append("\n&f队伍: ").append(teamText);
        if (match.state() == Match.State.WAITING || match.state() == Match.State.COUNTDOWN) {
            footer.append(" &8| &f准备 &a").append(match.readyCount())
                    .append("&7/&f").append(match.totalPlayers());
        }
        footer.append(" &8| &f时间 &a").append(match.timeText());
        footer.append("\n&f在线 &a").append(Bukkit.getOnlinePlayers().size())
                .append(" &8| &f比赛中 &e").append(playingPlayers())
                .append(" &8| &f排队 &e").append(queuedPlayers());
        return footer.toString();
    }

    private int playingPlayers() {
        if (plugin.games() == null) {
            return 0;
        }
        int count = 0;
        for (Match match : plugin.games().matches()) {
            count += match.totalPlayers();
        }
        return count;
    }

    private int queuedPlayers() {
        return plugin.games() == null ? 0 : plugin.games().queuedFormats().size();
    }

    private String fill(String text) {
        String online = String.valueOf(Bukkit.getOnlinePlayers().size());
        String playing = String.valueOf(playingPlayers());
        String queued = String.valueOf(queuedPlayers());
        return text.replace("{online}", online).replace("{playing}", playing).replace("{queued}", queued);
    }

    /** 清空页眉页脚（离开战桥大厅时调用一次）。 */
    public void reset(Player player) {
        applied.remove(player.getUniqueId());
        if (plugin.config().tabEnabled) {
            Packets.tab(player, "", "");
        }
    }

    public void set(Player player, String header, String footer) {
        if (!plugin.config().tabEnabled) {
            return;
        }
        Packets.tab(player, header, footer);
    }

    public void updateAll() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            update(player);
        }
    }
}
