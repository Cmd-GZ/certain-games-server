package com.bridge.game;

import com.bridge.BridgePlugin;
import com.bridge.model.Arena;
import com.bridge.model.Format;
import com.bridge.model.GameTeam;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 队列与比赛调度：把排队玩家组进空闲地图。
 */
public class GameManager {

    private static final class QueueEntry {
        final UUID uuid;
        final String name;
        final Format format;
        final GameTeam preferred;

        QueueEntry(Player player, Format format, GameTeam preferred) {
            this.uuid = player.getUniqueId();
            this.name = player.getName();
            this.format = format;
            this.preferred = preferred;
        }
    }

    private final BridgePlugin plugin;
    private final Map<String, Match> matches = new LinkedHashMap<String, Match>();
    private final Map<UUID, Match> playerMatch = new LinkedHashMap<UUID, Match>();
    /** 观战中的玩家 -> 比赛。观战者不在 Match.players 里，不影响比分/人数/胜负。 */
    private final Map<UUID, Match> spectating = new LinkedHashMap<UUID, Match>();
    private final Map<Format, Map<UUID, QueueEntry>> queues = new EnumMap<Format, Map<UUID, QueueEntry>>(Format.class);
    private final Map<UUID, GameTeam> preferences = new LinkedHashMap<UUID, GameTeam>();
    private final Map<UUID, Format> queuedFormat = new LinkedHashMap<UUID, Format>();
    private long tickCounter;

    public GameManager(BridgePlugin plugin) {
        this.plugin = plugin;
        for (Format format : Format.values()) {
            queues.put(format, new LinkedHashMap<UUID, QueueEntry>());
        }
    }

    // ------------------------------------------------------------------ 查询

    public Match matchOf(Player player) {
        Match match = playerMatch.get(player.getUniqueId());
        if (match != null && match.state() == Match.State.CLOSED) {
            playerMatch.remove(player.getUniqueId());
            return null;
        }
        return match;
    }

    public boolean inMatch(Player player) {
        return matchOf(player) != null;
    }

    public boolean inQueue(Player player) {
        return queuedFormat.containsKey(player.getUniqueId());
    }

    public Format queuedFormat(Player player) {
        return queuedFormat.get(player.getUniqueId());
    }

    public int queueCount(Format format) {
        Map<UUID, QueueEntry> queue = queues.get(format);
        return queue == null ? 0 : queue.size();
    }

    /** 已经在场地里等待开局的人数(含所有该模式的地图)。 */
    public int waitingCount(Format format) {
        int count = 0;
        for (Match match : matches.values()) {
            if (match.format() == format && match.state() == Match.State.WAITING) {
                count += match.totalPlayers();
            }
        }
        return count;
    }

    public GameTeam preferredTeam(Player player) {
        return preferences.get(player.getUniqueId());
    }

    public void setPreferredTeam(Player player, GameTeam team) {
        Match match = matchOf(player);
        if (match != null) {
            if (match.state() != Match.State.WAITING) {
                plugin.lang().send(player, "queue.in-game");
                return;
            }
            if (!match.chooseTeam(player, team)) {
                plugin.lang().send(player, "queue.team-full");
                return;
            }
        }
        preferences.put(player.getUniqueId(), team);
        player.sendMessage(plugin.lang().prefix() + plugin.lang().get("queue.team-set", "team", team.colored()));
        if (inQueue(player)) {
            Format format = queuedFormat(player);
            QueueEntry entry = queues.get(format).get(player.getUniqueId());
            if (entry != null) {
                queues.get(format).put(player.getUniqueId(), new QueueEntry(player, format, team));
            }
        }
        plugin.score().apply(player);
    }

    public List<Match> matches() {
        return new ArrayList<Match>(matches.values());
    }

    // ------------------------------------------------------------------ 观战

    public Match spectatingOf(Player player) {
        Match match = spectating.get(player.getUniqueId());
        if (match != null && match.state() == Match.State.CLOSED) {
            spectating.remove(player.getUniqueId());
            return null;
        }
        return match;
    }

    public boolean isSpectating(Player player) {
        return spectatingOf(player) != null;
    }

    /** 进入某场比赛观战。已经在比赛里则拒绝，排队中会先退出队列。 */
    public boolean spectate(Player player, Match match) {
        if (player == null || !player.isOnline() || match == null) {
            return false;
        }
        if (matchOf(player) != null) {
            plugin.lang().send(player, "spectate.self");
            return false;
        }
        if (spectatingOf(player) == match) {
            plugin.lang().send(player, "spectate.already");
            return false;
        }
        if (inQueue(player)) {
            leaveQueueQuiet(player);
        }
        Match previous = spectating.remove(player.getUniqueId());
        if (previous != null) {
            previous.removeSpectator(player);
        }
        if (match.state() == Match.State.CLOSED) {
            plugin.lang().send(player, "spectate.closed");
            if (previous != null) {
                plugin.lobby().teleport(player);
            }
            return false;
        }
        // 先登记再进：传送会触发 PlayerChangedWorldEvent，监听器和 TAB 需要立刻看到观战归属
        spectating.put(player.getUniqueId(), match);
        if (!match.addSpectator(player)) {
            spectating.remove(player.getUniqueId());
            if (previous != null) {
                plugin.lobby().teleport(player);
            }
            return false;
        }
        plugin.tab().update(player);
        return true;
    }

    /** 主动退出观战并回大厅。 */
    public void stopSpectating(Player player) {
        if (player == null) {
            return;
        }
        Match match = spectating.remove(player.getUniqueId());
        if (match != null) {
            match.removeSpectator(player);
            plugin.lang().send(player, "spectate.left");
        }
        plugin.lobby().teleport(player);
    }

    /** 只清理观战状态（换世界/掉线/比赛结束时用），不负责传送。 */
    public void stopSpectatingQuiet(UUID uuid) {
        if (uuid == null) {
            return;
        }
        Match match = spectating.remove(uuid);
        if (match != null) {
            match.removeSpectator(uuid);
        }
    }

    // ------------------------------------------------------------------ 队列

    public void joinQueue(Player player, Format format) {
        if (spectatingOf(player) != null) {
            // 观战中想排队：先退出观战回大厅，再正常排队
            stopSpectating(player);
        }
        Match currentMatch = matchOf(player);
        if (currentMatch != null) {
            if (currentMatch.state() == Match.State.WAITING && currentMatch.format() == format) {
                // 已经在场地里等待，再点一次只是刷新提示
                plugin.lang().send(player, "queue.joined", "format", format.display(),
                        "count", currentMatch.totalPlayers(), "max", currentMatch.maxPlayers());
                plugin.lang().send(player, "game.waiting-arena", "arena", currentMatch.arena().display());
                return;
            }
            plugin.lang().send(player, "queue.in-game");
            return;
        }
        Format current = queuedFormat(player);
        if (current == format) {
            plugin.lang().send(player, "queue.joined", "format", format.display(),
                    "count", queueCount(format), "max", format.maxPlayers());
            return;
        }
        if (current != null) {
            leaveQueue(player, false);
        }
        queues.get(format).put(player.getUniqueId(), new QueueEntry(player, format, preferences.get(player.getUniqueId())));
        queuedFormat.put(player.getUniqueId(), format);
        plugin.lang().send(player, "queue.joined", "format", format.display(),
                "count", queueCount(format), "max", format.maxPlayers());
        plugin.score().apply(player);
        plugin.tab().update(player);
        tryForm();
        // 没有空闲地图时只能先留在队列里
        if (!inMatch(player) && queuedFormat(player) != null) {
            plugin.lang().send(player, "queue.no-arena");
        }
    }

    public void leaveQueue(Player player) {
        leaveQueue(player, true);
    }

    /** 离开队列但不发提示（退出服务器时用）。 */
    public void leaveQueueQuiet(Player player) {
        leaveQueue(player, false);
    }

    private void leaveQueue(Player player, boolean message) {
        Format format = queuedFormat.remove(player.getUniqueId());
        if (format == null) {
            return;
        }
        Map<UUID, QueueEntry> queue = queues.get(format);
        if (queue != null) {
            queue.remove(player.getUniqueId());
        }
        if (message) {
            plugin.lang().send(player, "queue.left");
        }
        plugin.score().apply(player);
        plugin.tab().update(player);
    }

    /** 玩家主动离开：队列、比赛或观战。 */
    public void leave(Player player) {
        if (spectatingOf(player) != null) {
            stopSpectating(player);
            return;
        }
        Match match = matchOf(player);
        if (match != null) {
            match.quit(player, true);
            playerMatch.remove(player.getUniqueId());
            plugin.lobby().teleport(player);
        } else if (queuedFormat(player) != null) {
            leaveQueue(player, false);
            plugin.lang().send(player, "game.leave");
        }
    }

    // ------------------------------------------------------------------ 组队

    private void tryForm() {
        for (Format format : Format.values()) {
            Map<UUID, QueueEntry> queue = queues.get(format);
            if (queue.isEmpty()) {
                continue;
            }
            // 1) 先填已有比赛的空位（等待中或允许中途加入的比赛）
            for (Match match : new ArrayList<Match>(matches.values())) {
                if (match.format() != format || !match.isJoinable()) {
                    continue;
                }
                for (QueueEntry entry : new ArrayList<QueueEntry>(queue.values())) {
                    if (match.totalPlayers() >= match.maxPlayers()) {
                        break;
                    }
                    Player player = Bukkit.getPlayer(entry.uuid);
                    if (player == null || !player.isOnline()) {
                        queue.remove(entry.uuid);
                        queuedFormat.remove(entry.uuid);
                        continue;
                    }
                    // 先登记比赛关系再进场：进场会触发换世界事件，那时要能查到自己在这场比赛里
                    playerMatch.put(entry.uuid, match);
                    if (match.add(player, entry.preferred)) {
                        queue.remove(entry.uuid);
                        queuedFormat.remove(entry.uuid);
                        plugin.score().apply(player);
                        plugin.tab().update(player);
                    } else {
                        playerMatch.remove(entry.uuid);
                    }
                }
            }
            // 2) 还排着队的人：立刻占用一张空地图进场地等待（不再等够 2 人）
            for (QueueEntry entry : new ArrayList<QueueEntry>(queue.values())) {
                Player player = Bukkit.getPlayer(entry.uuid);
                if (player == null || !player.isOnline()) {
                    queue.remove(entry.uuid);
                    queuedFormat.remove(entry.uuid);
                    continue;
                }
                if (matchOf(player) != null) {
                    queue.remove(entry.uuid);
                    queuedFormat.remove(entry.uuid);
                    continue;
                }
                Arena arena = freeArena();
                if (arena == null) {
                    break;
                }
                Match match = createMatch(arena, format);
                playerMatch.put(entry.uuid, match);
                if (!match.add(player, entry.preferred)) {
                    playerMatch.remove(entry.uuid);
                    match.close();
                    break;
                }
                queue.remove(entry.uuid);
                queuedFormat.remove(entry.uuid);
                plugin.score().apply(player);
                plugin.tab().update(player);
            }
            // 3) 等待中的比赛按队伍人数平衡一下
            for (Match match : matches.values()) {
                if (match.format() == format && match.state() == Match.State.WAITING) {
                    match.balance();
                }
            }
        }
    }

    private Match createMatch(Arena arena, Format format) {
        Match match = new Match(plugin, arena, format);
        matches.put(arena.id(), match);
        plugin.debug("在 " + arena.id() + " 上创建了 " + format.id() + " 比赛。");
        return match;
    }

    private Arena freeArena() {
        for (Arena arena : plugin.arenas().all()) {
            if (!arena.isReady()) {
                continue;
            }
            if (matches.containsKey(arena.id())) {
                continue;
            }
            return arena;
        }
        return null;
    }

    /** 忘记某个玩家的比赛记录（掉线超时被清理时用）。 */
    public void forget(UUID uuid) {
        if (uuid != null) {
            playerMatch.remove(uuid);
            queuedFormat.remove(uuid);
            stopSpectatingQuiet(uuid);
        }
    }

    public void onClosed(Match match) {
        matches.remove(match.arena().id());
        for (UUID uuid : new ArrayList<UUID>(spectating.keySet())) {
            if (spectating.get(uuid) == match) {
                spectating.remove(uuid);
            }
        }
        for (UUID uuid : new ArrayList<UUID>(playerMatch.keySet())) {
            if (playerMatch.get(uuid) == match) {
                playerMatch.remove(uuid);
                Player player = Bukkit.getPlayer(uuid);
                if (player != null && player.isOnline()) {
                    plugin.lobby().teleport(player);
                    plugin.score().apply(player);
                    plugin.tab().update(player);
                }
            }
        }
        // 地图空出来后，让还在队列里等空闲地图的玩家下一 tick 重新尝试进场（避免死排队）
        if (plugin.isEnabled()) {
            try {
                plugin.getServer().getScheduler().runTask(plugin, new Runnable() {
                    @Override
                    public void run() {
                        tryForm();
                    }
                });
            } catch (Throwable ignored) {
                // 服务器关服时调度器可能已关闭，忽略即可
            }
        }
    }

    /** 找到某个格式正在等待开局的比赛(可限定地图)。 */
    public Match waitingMatch(Format format, Arena arena) {
        for (Match match : matches.values()) {
            if (match.format() != format || match.state() != Match.State.WAITING) {
                continue;
            }
            if (arena != null && match.arena() != arena) {
                continue;
            }
            return match;
        }
        return null;
    }

    public Match forceStart(Format format, Arena arena) {
        if (arena == null || !arena.isReady()) {
            return null;
        }
        if (matches.containsKey(arena.id())) {
            return null;
        }
        Match match = createMatch(arena, format);
        match.setForced(true);
        int added = 0;
        Map<UUID, QueueEntry> queue = queues.get(format);
        for (QueueEntry entry : new ArrayList<QueueEntry>(queue.values())) {
            Player player = Bukkit.getPlayer(entry.uuid);
            if (player == null || !player.isOnline() || !match.isJoinable()) {
                continue;
            }
            if (match.add(player, entry.preferred)) {
                queue.remove(entry.uuid);
                queuedFormat.remove(entry.uuid);
                playerMatch.put(entry.uuid, match);
                plugin.lang().send(player, "queue.left");
                added++;
            }
        }
        if (added > 0) {
            match.balance();
        }
        if (added == 0) {
            match.close();
            return null;
        }
        plugin.debug("因管理命令创建 " + format.id() + " 比赛于 " + arena.id() + "，加入 " + added + " 人。");
        return match;
    }

    public void stopAll() {
        for (Match match : new ArrayList<Match>(matches.values())) {
            match.close();
        }
        matches.clear();
        playerMatch.clear();
        spectating.clear();
        queuedFormat.clear();
        for (Map<UUID, QueueEntry> queue : queues.values()) {
            queue.clear();
        }
    }

    // ------------------------------------------------------------------ tick

    public void tick() {
        tickCounter++;
        int delta = 5;
        for (Match match : new ArrayList<Match>(matches.values())) {
            match.tick(delta);
        }
        tryForm();
        if (tickCounter % 20 == 0) {
            for (Match match : new ArrayList<Match>(matches.values())) {
                match.updateBoards();
            }
        }
    }

    public Map<UUID, Format> queuedFormats() {
        return queuedFormat;
    }
}
