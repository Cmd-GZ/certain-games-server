package com.bridge.ui;

import com.bridge.BridgePlugin;
import com.bridge.model.Format;
import com.bridge.stats.PlayerStats;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 侧边栏管理：大厅显示大厅面板，比赛中的面板由 {@link com.bridge.game.Match} 自己维护。
 */
public class ScoreboardService {

    private final BridgePlugin plugin;
    private final Map<UUID, Board> boards = new HashMap<UUID, Board>();

    public ScoreboardService(BridgePlugin plugin) {
        this.plugin = plugin;
    }

    public void apply(Player player) {
        if (!plugin.config().boardEnabled) {
            return;
        }
        if (plugin.games() != null && plugin.games().matchOf(player) != null) {
            return; // 比赛面板由 Match 处理
        }
        if (plugin.games() != null && plugin.games().spectatingOf(player) != null) {
            return; // 观战面板同样由 Match 处理
        }
        if (!plugin.lobby().isInLobbyWorld(player)) {
            remove(player); // 起床大厅 / 其他世界不显示战桥面板
            return;
        }
        Board board = boards.get(player.getUniqueId());
        if (board == null) {
            board = new Board(player, plugin.config().boardTitle);
            boards.put(player.getUniqueId(), board);
        }
        if (player.getScoreboard() != board.scoreboard()) {
            player.setScoreboard(board.scoreboard());
        }
        update(player, board, false);
    }

    public void update(Player player, Board board, boolean tick) {
        board.setTitle(plugin.config().boardTitle);
        PlayerStats stats = plugin.stats() == null ? null : plugin.stats().get(player.getUniqueId());
        int wins = stats == null ? 0 : stats.getWins();
        int goals = stats == null ? 0 : stats.getGoals();
        Format queued = plugin.games() == null ? null : plugin.games().queuedFormat(player);
        int line = 0;
        board.setLine(line++, "&7&m                        ");
        board.setLine(line++, "&f在线玩家: &a" + Bukkit.getOnlinePlayers().size());
        board.setLine(line++, "&f你的胜场: &a" + wins);
        board.setLine(line++, "&f你的进球: &e" + goals);
        board.setLine(line++, "&7&m                        ");
        if (queued != null) {
            board.setLine(line++, "&e队列: &f" + queued.display());
            board.setLine(line++, "&f人数: &a" + plugin.games().queueCount(queued) + "&7/&f" + queued.maxPlayers());
        } else {
            board.setLine(line++, "&b&l玩法");
            board.setLine(line++, "&f1v1 &7| &f2v2 &7| &f4v4");
        }
        board.setLine(line++, "&7&m                        ");
        board.setLine(line++, "&e右键 NPC 选择模式");
        board.setLine(line++, "&7/bridge join 1v1");
        for (int i = line; i < 15; i++) {
            board.removeLine(i);
        }
    }

    public void updateAll() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            apply(player);
        }
    }

    public void remove(Player player) {
        Board board = boards.remove(player.getUniqueId());
        if (board != null) {
            if (player.isOnline() && player.getScoreboard() == board.scoreboard()) {
                player.setScoreboard(Bukkit.getScoreboardManager().getMainScoreboard());
            }
            board.remove();
        }
    }

    public void clear() {
        for (Board board : boards.values()) {
            board.remove();
        }
        boards.clear();
    }
}
