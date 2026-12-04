package com.bridge.ui;

import com.bridge.BridgePlugin;
import com.bridge.game.Match;
import com.bridge.game.MatchPlayer;
import com.bridge.model.GameTeam;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 比赛中的 id 染色：
 * <p>
 * 1) 给每个在线玩家的计分板注册 bridge_red / bridge_blue 两个队伍，把选手加进队伍，
 * 这样所有人头顶上的名字都会变成红/蓝（1.8 里队伍前缀就是 nametag 前缀）；
 * 2) 同时把 TAB 列表里的名字也染成队伍颜色。
 * <p>
 * 每 20 tick 对一次账，玩家退出、换队、结算后自动还原，不需要到处手动清理。
 */
public class NameTagService {

    private static final String TEAM_RED = "bridge_red";
    private static final String TEAM_BLUE = "bridge_blue";
    /** Board 里侧边栏 objective 的名字。 */
    private static final String BOARD_OBJECTIVE = "bridge";
    /** 1.8 的 TAB 名字最多 16 字符，留两位给颜色代码。 */
    private static final int MAX_TAB_NAME = 14;

    private final BridgePlugin plugin;
    private final Map<UUID, GameTeam> colors = new HashMap<UUID, GameTeam>();
    private String signature = "";

    public NameTagService(BridgePlugin plugin) {
        this.plugin = plugin;
    }

    /** 把玩家染成队伍颜色（倒计时开始、比赛中重连时调用）。 */
    public void setTeamColor(Player player, GameTeam team) {
        if (player == null || team == null) {
            return;
        }
        colors.put(player.getUniqueId(), team);
        applyListName(player, team);
        signature = "";
        refresh();
        // 本人屏幕上的计分板可能是刚建的（重连/刚开赛），单独补一次
        apply(player.getScoreboard());
    }

    /** 还原单个玩家（主动退出比赛时调用）。 */
    public void remove(Player player) {
        if (player == null) {
            return;
        }
        if (colors.remove(player.getUniqueId()) != null) {
            applyListName(player, null);
            signature = "";
            refresh();
        }
    }

    /** 与比赛状态对账：比赛里的人在队伍里、不在比赛里的人还原。 */
    public void refresh() {
        Map<UUID, GameTeam> desired = desiredColors();
        String desiredSignature = buildSignature(desired);
        if (desired.equals(colors) && desiredSignature.equals(signature)) {
            return; // 没有变化就不重发计分板数据包
        }
        colors.clear();
        colors.putAll(desired);
        for (Player player : Bukkit.getOnlinePlayers()) {
            applyListName(player, colors.get(player.getUniqueId()));
        }
        for (Player viewer : Bukkit.getOnlinePlayers()) {
            // 只改我们自己创建的计分板(有 bridge 侧边栏)，别去动起床等插件的计分板
            Scoreboard board = viewer.getScoreboard();
            if (board != null && board.getObjective(BOARD_OBJECTIVE) != null) {
                apply(board);
            }
        }
        signature = desiredSignature;
    }

    /** 关服/重载时清空。 */
    public void clearAll() {
        colors.clear();
        signature = "";
        for (Player player : Bukkit.getOnlinePlayers()) {
            applyListName(player, null);
        }
    }

    private Map<UUID, GameTeam> desiredColors() {
        Map<UUID, GameTeam> desired = new HashMap<UUID, GameTeam>();
        if (plugin.games() == null) {
            return desired;
        }
        for (Match match : plugin.games().matches()) {
            Match.State state = match.state();
            if (state != Match.State.COUNTDOWN && state != Match.State.PLAYING && state != Match.State.ENDING) {
                continue;
            }
            for (UUID uuid : match.uuids()) {
                MatchPlayer player = match.player(uuid);
                if (player != null && player.getTeam() != null) {
                    desired.put(uuid, player.getTeam());
                }
            }
        }
        return desired;
    }

    private String buildSignature(Map<UUID, GameTeam> desired) {
        List<String> keys = new ArrayList<String>();
        for (Map.Entry<UUID, GameTeam> entry : desired.entrySet()) {
            keys.add(entry.getKey() + ":" + entry.getValue().name());
        }
        Collections.sort(keys);
        return keys.toString();
    }

    private void applyListName(Player player, GameTeam team) {
        try {
            player.setPlayerListName(team == null ? player.getName() : tabName(team, player.getName()));
        } catch (Throwable ignored) {
            // 名字超长等极端情况直接放弃染色，不影响游戏
        }
    }

    private String tabName(GameTeam team, String name) {
        String visible = name.length() > MAX_TAB_NAME ? name.substring(0, MAX_TAB_NAME) : name;
        return team.color() + visible;
    }

    /** 在单个计分板上重建两个队伍。 */
    private void apply(Scoreboard board) {
        if (board == null) {
            return;
        }
        unregister(board, TEAM_RED);
        unregister(board, TEAM_BLUE);
        Team red = board.registerNewTeam(TEAM_RED);
        red.setPrefix(GameTeam.RED.color());
        Team blue = board.registerNewTeam(TEAM_BLUE);
        blue.setPrefix(GameTeam.BLUE.color());
        for (Map.Entry<UUID, GameTeam> entry : colors.entrySet()) {
            Player player = Bukkit.getPlayer(entry.getKey());
            if (player == null) {
                continue;
            }
            Team team = entry.getValue() == GameTeam.RED ? red : blue;
            team.addEntry(player.getName());
        }
    }

    private void unregister(Scoreboard board, String name) {
        Team team = board.getTeam(name);
        if (team != null) {
            team.unregister();
        }
    }
}
