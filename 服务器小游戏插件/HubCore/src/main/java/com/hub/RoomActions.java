package com.hub;

import com.hub.room.RoomCreateMetrics;
import com.hub.room.RoomManager;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 房间的两个"高层动作"：**加入** 与 **创建**。
 *
 * <p>存在的理由（D24）：`/hub join`（命令）、房间 GUI 的"进入并加入"、动作页的按钮，
 * 做的是**同一件事**。如果各写一份，迟早出现"命令能用、GUI 不行"这类只有玩家才发现的不一致。
 * 所以收敛到这里 —— **一条实现，多个入口**。
 */
public final class RoomActions {

    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacyAmpersand();
    private static Plugin plugin;

    /** 已经因"进房"而重载过配置的房间（每个房间只重载一次，避免把已在队列里的玩家清掉）。 */
    // 只在主线程使用。再次创建同名房间也必须重新绑定新版世界。
    private static final Set<RoomManager.Room> RELOADED_ROOMS =
            java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());
    /** 进房请求递增令牌：/hub 回城、断线或新操作可取消在途的异步区块预加载。 */
    private static final AtomicLong JOIN_TOKEN_SEQ = new AtomicLong();
    /** 正在异步预加载入口区块准备进房的玩家 -> 当前有效令牌（防并发冲入两个房间，守 I1）。 */
    private static final Map<UUID, Long> PENDING_JOIN_TOKENS = new ConcurrentHashMap<>();

    public static void init(Plugin pl) {
        plugin = pl;
        PENDING_JOIN_TOKENS.clear();
        RELOADED_ROOMS.clear();
    }

    /** 玩家是否正处于异步进房流程中。 */
    public static boolean isJoining(UUID playerId) {
        return playerId != null && PENDING_JOIN_TOKENS.containsKey(playerId);
    }

    /** 取消该玩家尚未完成的异步进房请求（如执行 /hub 回城或断线），防止区块就绪后把人拉回房间。 */
    public static void cancelPendingJoin(UUID playerId) {
        if (playerId != null) {
            PENDING_JOIN_TOKENS.remove(playerId);
        }
    }

    private RoomActions() {
    }

    /** 读 plugins/HubCore/games.yml（join/start/stop 命令映射）。 */
    /** 取 HubCore 的管理器（`plugin` 字段是 Bukkit 的 Plugin，拿不到业务方法）。 */
    private static com.hub.HubManager manager() {
        if (plugin instanceof com.hub.HubCorePlugin hub) {
            return hub.getManager();
        }
        var core = org.bukkit.Bukkit.getPluginManager().getPlugin("HubCore");
        return core instanceof com.hub.HubCorePlugin hub ? hub.getManager() : null;
    }

    /**
     * 这个房间现在是不是"对局进行中"。
     *
     * <p>先看当前房间所属会话，必要时再查询本实例上报的场地状态。
     */
    public static boolean roomRunning(String gameKey, RoomManager.Room room) {
        com.hub.HubManager manager = manager();
        if (manager == null) {
            return false;
        }
        java.util.Set<String> games = new java.util.LinkedHashSet<>();
        if (gameKey != null && !gameKey.isBlank()) {
            games.add(gameKey);
        }
        if ("arcadeparty".equals(room.game())) {
            games.add("arcade");
        }
        if (room.subGames() != null) {
            games.addAll(room.subGames());
        }
        // ① **会话状态**最可靠：房间世界里有一个 RUNNING 的会话，就说明这局已经开打了。
        //    （游戏侧上报的场地状态不是每个游戏都会及时写，TNT 大战就是漏的）
        for (com.hub.session.GameSession session : com.hub.session.GameSession.activeSessions()) {
            if (!session.isActive() || session.state() != com.hub.session.SessionState.RUNNING) {
                continue;
            }
            if (!games.isEmpty() && games.stream().noneMatch(g -> g.equalsIgnoreCase(session.gameKey()))) {
                continue;
            }
            if (room.roomId.equals(session.roomId())) {
                return true;
            }
        }
        // ② 兜底：游戏上报的场地状态
        for (String g : games) {
            for (var info : manager.arenasInRoom(g, room.roomId).values()) {
                if (info != null && info.state() == com.hub.api.GameState.PLAYING) {
                    return true;
                }
            }
        }
        return false;
    }

    private static FileConfiguration games() {
        if (plugin == null) {
            return new YamlConfiguration();
        }
        return YamlConfiguration.loadConfiguration(new File(plugin.getDataFolder(), "games.yml"));
    }

    /**
     * 加入房间：异步加载入口区块并传送到房间世界 + 让游戏把人收进队列，同时登记首次进房全链路指标。
     *
     * @return true = 已接受进房（异步传送已发起或玩家已在目标房）；false = 房间不存在 / 未加载 / 归属冲突 / 正在进房
     */
    public static boolean join(Player p, String roomId) {
        if (p == null || !p.isOnline()) {
            return false;
        }
        RoomManager.Room room = RoomManager.room(roomId);
        if (room == null || room.world == null || !room.acceptingPlayers()) {
            // R3：失败要可见 —— 以前这里静默 return false，只有发起的玩家看到提示，
            // 控制台完全没线索（排查"为什么某人没进房间"时抓瞎）。
            if (plugin != null) {
                plugin.getLogger().warning("[/hub join] 失败：" + p.getName() + " -> " + roomId
                        + "（房间" + (room == null ? "不存在"
                        : room.world == null ? "存在但世界未加载" : "正在关闭或删除") + "）");
            }
            return false;
        }
        final String canonicalRoomId = room.roomId;
        final UUID playerId = p.getUniqueId();
        if (com.hub.api.HubAPI.isSpectating(playerId)) {
            p.sendMessage(LEGACY.deserialize("&e请先使用 /hub 退出观战。"));
            return false;
        }
        var currentSession = com.hub.session.PlayerSessions.sessionOf(playerId);
        if (currentSession != null) {
            if (canonicalRoomId.equals(currentSession.roomId())) {
                return true;
            }
            p.sendMessage(LEGACY.deserialize("&c你正在另一局游戏里，请先退出。"));
            return false;
        }
        final long joinToken = JOIN_TOKEN_SEQ.incrementAndGet();
        if (PENDING_JOIN_TOKENS.putIfAbsent(playerId, joinToken) != null) {
            p.sendMessage(LEGACY.deserialize("&e正在进入房间，请稍候…"));
            return false;
        }
        p.closeInventory();
        // 传送到**房间的入口点**（不是世界默认出生点）：多世界房间只有一个入口，
        // 由地图数据决定；游戏侧 init 还可以再按玩家调整具体出生点。
        org.bukkit.Location entry = room.entry() != null ? room.entry() : room.world.getSpawnLocation();
        final long tpStartNanos = System.nanoTime();
        if (entry == null || entry.getWorld() == null) {
            try {
                finishJoinOnMainThread(p, room, 0L, false);
            } finally {
                PENDING_JOIN_TOKENS.remove(playerId, joinToken);
            }
            return true;
        }
        // 两阶段异步进房：先用 Paper getChunkAtAsyncUrgently 只预加载入口区块；
        // 区块就绪回主线程后、在实际 p.teleport(entry) 之前重查令牌（/hub 回城可随时取消）、
        // 玩家在线、会话归属与房间状态，避免 teleportAsync 先传人再回调覆盖玩家后续操作。
        final org.bukkit.World targetWorld = entry.getWorld();
        try {
            targetWorld.getChunkAtAsyncUrgently(entry).whenComplete((chunk, ex) -> {
                Runnable finish = () -> {
                    try {
                        if (!Long.valueOf(joinToken).equals(PENDING_JOIN_TOKENS.get(playerId))) {
                            if (plugin != null) {
                                plugin.getLogger().info("[/hub join] 玩家 " + p.getName()
                                        + " 的异步进房请求已被后续操作取消（如 /hub 回城或断线），未传送至 " + canonicalRoomId);
                            }
                            return;
                        }
                        if (ex != null) {
                            com.hub.diagnostics.Failures.recordAndWarn(
                                    "RoomActions.preloadChunk/" + canonicalRoomId, ex);
                            if (p.isOnline() && Bukkit.getPlayer(playerId) == p) {
                                p.sendMessage(LEGACY.deserialize(
                                        "&c传送进入房间 &f" + canonicalRoomId + " &c失败，请稍后重试。"));
                            }
                            return;
                        }
                        if (chunk == null) {
                            if (plugin != null) {
                                plugin.getLogger().warning("[/hub join] 异步预加载入口区块失败："
                                        + p.getName() + " -> " + canonicalRoomId);
                            }
                            if (p.isOnline() && Bukkit.getPlayer(playerId) == p) {
                                p.sendMessage(LEGACY.deserialize(
                                        "&c无法传送进入房间 &f" + canonicalRoomId + " &c，请重试。"));
                            }
                            return;
                        }
                        if (!p.isOnline() || Bukkit.getPlayer(playerId) != p) {
                            if (plugin != null) {
                                plugin.getLogger().info("[/hub join] 玩家 " + p.getName()
                                        + " 在入口区块预加载完成前断线，已中止进入房间 " + canonicalRoomId);
                            }
                            return;
                        }
                        var latestSession = com.hub.session.PlayerSessions.sessionOf(playerId);
                        if (com.hub.api.HubAPI.isSpectating(playerId)) {
                            return;
                        }
                        if (RoomManager.room(canonicalRoomId) != room
                                || room.world == null || !room.acceptingPlayers()
                                || Bukkit.getWorld(targetWorld.getUID()) != targetWorld) {
                            if (plugin != null) {
                                plugin.getLogger().warning("[/hub join] 入口区块就绪时房间已关闭或失效："
                                        + p.getName() + " -> " + canonicalRoomId);
                            }
                            p.sendMessage(LEGACY.deserialize("&c房间 &f" + canonicalRoomId + " &c已关闭或不可加入。"));
                            return;
                        }
                        if (latestSession != null) {
                            if (canonicalRoomId.equals(latestSession.roomId())) {
                                return; // 重连已经就位，不能再把玩家传回等待室。
                            }
                            if (plugin != null) {
                                plugin.getLogger().info("[/hub join] 玩家 " + p.getName()
                                        + " 在等待入口区块期间已加入其它对局 " + latestSession.gameKey()
                                        + "，已中止进入房间 " + canonicalRoomId);
                            }
                            p.sendMessage(LEGACY.deserialize("&c你正在另一局游戏里，请先退出。"));
                            return;
                        }
                        // 所有前置状态有效后才实际传送（目标区块已 FULL 驻留内存，避免同步磁盘加载卡顿）
                        if (!p.teleport(entry)) {
                            if (plugin != null) {
                                plugin.getLogger().warning("[/hub join] 传送失败或被取消："
                                        + p.getName() + " -> " + canonicalRoomId);
                            }
                            p.sendMessage(LEGACY.deserialize(
                                    "&c无法传送进入房间 &f" + canonicalRoomId + " &c，请重试。"));
                            return;
                        }
                        long teleportNanos = Math.max(0L, System.nanoTime() - tpStartNanos);
                        finishJoinOnMainThread(p, room, teleportNanos, true);
                    } catch (Throwable t) {
                        com.hub.diagnostics.Failures.recordAndWarn(
                                "RoomActions.completeJoin/" + canonicalRoomId, t);
                    } finally {
                        PENDING_JOIN_TOKENS.remove(playerId, joinToken);
                    }
                };
                if (Bukkit.isPrimaryThread()) {
                    finish.run();
                } else {
                    Plugin hub = plugin != null ? plugin : Bukkit.getPluginManager().getPlugin("HubCore");
                    if (hub != null && hub.isEnabled()) {
                        try {
                            Bukkit.getScheduler().runTask(hub, finish);
                        } catch (RuntimeException schedEx) {
                            PENDING_JOIN_TOKENS.remove(playerId, joinToken);
                            com.hub.diagnostics.Failures.recordAndWarn(
                                    "RoomActions.scheduleComplete/" + canonicalRoomId, schedEx);
                        }
                    } else {
                        PENDING_JOIN_TOKENS.remove(playerId, joinToken);
                    }
                }
            });
        } catch (RuntimeException ex) {
            PENDING_JOIN_TOKENS.remove(playerId, joinToken);
            com.hub.diagnostics.Failures.recordAndWarn("RoomActions.preloadChunk/" + canonicalRoomId, ex);
            return false;
        }
        return true;
    }

    /** 传送完成后在主线程执行：观战判定 / 首次场地懒加载 / 派发 join 命令 / 盖章 / 登记首次进房全链路指标。 */
    private static void finishJoinOnMainThread(Player p, RoomManager.Room room,
                                               long teleportNanos, boolean asyncTeleport) {
        final String roomId = room.roomId;
        String tplKey = room.template == null ? "-" : room.template.key();
        String gameKey = room.game() != null && !room.game().isBlank()
                ? room.game() : tplKey;
        if (plugin != null) {
            plugin.getLogger().info("[/hub join] " + p.getName() + " -> " + roomId + "（" + gameKey + "）");
        }
        long initStartNanos = System.nanoTime();
        // 对局中默认观战，由允许补位的会话判断这个玩家是否还有席位。
        com.hub.HubManager manager = manager();
        if (manager != null && roomRunning(gameKey, room) && !acceptsRunningJoin(p, room)) {
            if (manager.spectateRoom(p, roomId)) {
                if (plugin != null) {
                    plugin.getLogger().info("[/hub join] " + p.getName() + " -> " + roomId
                            + "（对局进行中，改为观战）");
                }
                long gameInitNanos = Math.max(0L, System.nanoTime() - initStartNanos);
                RoomCreateMetrics.recordFirstJoin(roomId, teleportNanos, gameInitNanos, asyncTeleport);
            } else {
                p.sendMessage(LEGACY.deserialize("&c无法进入观战，已返回大厅。"));
                manager.teleportToLobby(p);
            }
            return;
        }
        String join = games().getString("games." + gameKey + ".join-command");
        if (join != null && !join.isBlank()) {
            // {arena} 用房间记住的场地名（一个模板世界多张地图时，这决定进哪块）
            join = join.replace("{arena}", room.arena() == null ? "" : room.arena())
                    // **房间 id 也要能传进游戏**（D22）：地图名不唯一，房间 id 才唯一。
                    // 游戏的 join 命令可以多接一个参数；不想改命令的，用
                    // `RoomContext.roomKeyFor(player, arenaName)` 从上下文里取即可。
                    .replace("{room}", roomId)
                    .trim();
            // **告诉游戏它在哪个房间**：派对/子游戏据此取场地与委派，不用自己去搜
            //（activeFor 在多房间时返回 null，靠搜是搜不到的）。
            com.hub.room.RoomContext.bind(gameKey, room);
            // 同时按**玩家**记一份（同一游戏多房间时，这份不会互相覆盖 —— D22 后半的入口）
            com.hub.room.RoomContext.bindPlayer(p.getUniqueId(), room);

            // **场地懒加载**：游戏在插件启用时解析 `tpl:<模板键>` 会失败（那时还没有房间），
            // 之后就一直报"场地未配置完整"。框架在这里让游戏**重载一次配置**——
            // 此时房间已在、令牌能解析了。纯数据驱动（games.yml 的 reload-command），
            // 不需要每个游戏改代码。
            //
            // 只在"该游戏当前没有进行中的对局"时重载：否则会打断另一个房间里的比赛。
            // 套壳房间（子小游戏 → 派对）的**拥有者**是 arcadeparty，真正要用场地的却是子游戏，
            // 所以房间里的每个子游戏都要各自重载一次（否则子游戏仍停在"场地未配置"）。
            // **每个房间只重载一次**：重载会触发游戏的 load()，很多游戏的 load() 会清空等待队列
            // （真实事故：第二个玩家进房时又重载了一次，把第一个玩家从派对队列里挤掉，
            //   于是 waiting 永远是 1，30 秒倒计时永远不满足 min-players）。
            // **压入"当前房间"**：让 `tpl:<模板>` 解析到**这个房间**的世界（多房间时不能靠"该游戏唯一房间"去猜）
            com.hub.room.RoomContext.pushRoom(roomId);
            try {
                if (RELOADED_ROOMS.add(room)) {
                    reloadIfIdle(gameKey);
                    for (String sub : room.subGames()) {
                        if (!sub.equalsIgnoreCase(gameKey)) {
                            reloadIfIdle(sub);
                        }
                    }
                }
            } finally {
                com.hub.room.RoomContext.popRoom();
            }
            if (plugin != null) {
                plugin.getLogger().info("[/hub join] " + p.getName() + " 执行 " + join
                        + "（房间上下文已绑定 " + gameKey + " -> " + roomId + "）");
            }
            com.hub.room.RoomContext.pushRoom(roomId);
            try {
                com.hub.room.RoomContext.dispatch(p, join);
            } finally {
                com.hub.room.RoomContext.popRoom();
            }

            // **精确盖章**：房间上下文是"按游戏"存的一个槽，同一游戏开两个房间时会互相覆盖。
            // 所以这里以"玩家实际进的那个房间"为准，把房间 id 记到他的会话上——
            // 对局结束时框架靠它决定销毁哪个房间（同游戏多房间时不会删错）。
            stampRoomLater(p, room, 0);

            long gameInitNanos = Math.max(0L, System.nanoTime() - initStartNanos);
            RoomCreateMetrics.recordFirstJoin(roomId, teleportNanos, gameInitNanos, asyncTeleport);

            // **入房后自检**（R3 失败可见）：2 秒后若这个玩家还没挂上任何会话，
            // 说明游戏侧的 join 被静默拒绝了 —— 这是最难查的一类问题
            //（真实事故：`liveArena(keyOf(player))` 被误改到 join 第一行 → 永远"场不存在"，
            //  控制台一行日志都没有）。这里统一留一条可查的警告。
            final String joinCmd = join;
            Plugin hub = plugin != null ? plugin : Bukkit.getPluginManager().getPlugin("HubCore");
            if (hub != null && hub.isEnabled()) {
                Bukkit.getScheduler().runTaskLater(
                        hub,
                        () -> {
                            Player online = Bukkit.getPlayer(p.getUniqueId());
                            if (online != p || !online.isOnline() || !room.acceptingPlayers()
                                    || RoomManager.room(roomId) != room
                                    || com.hub.room.RoomContext.roomOfPlayer(online.getUniqueId()) != room
                                    || isJoining(online.getUniqueId()) || com.hub.api.HubAPI.isSpectating(online.getUniqueId())) {
                                return;
                            }
                            if (com.hub.session.PlayerSessions.sessionOf(online.getUniqueId()) == null) {
                                log(plugin, "[/hub join] ⚠ " + online.getName() + " 进房后**没有会话**："
                                        + "房间 " + roomId + "，执行的命令 /" + joinCmd
                                        + " —— 游戏侧的 join 很可能被静默拒绝了（查该游戏的控制台输出）");
                                // 传送成功但游戏拒绝入队时，不能留下一个能自由走动的局外人。
                                online.sendMessage(LEGACY.deserialize("&c未能加入对局，已返回大厅。"));
                                com.hub.api.HubAPI.teleportToLobby(online);
                            }
                        }, 40L);
            }
            if (com.hub.session.PlayerSessions.sessionOf(p.getUniqueId()) != null) {
                p.sendMessage(LEGACY.deserialize("&a已进入房间 &f" + roomId
                        + " &7并加入 &f/" + join + "&7（模板 &f" + tplKey + "&7）"));
            }
        } else {
            long gameInitNanos = Math.max(0L, System.nanoTime() - initStartNanos);
            RoomCreateMetrics.recordFirstJoin(roomId, teleportNanos, gameInitNanos, asyncTeleport);
            p.sendMessage(LEGACY.deserialize("&a已进入房间 &f" + roomId
                    + "&7（游戏 &f" + gameKey + "&7 没配 join-command）"));
        }
    }

    private static boolean acceptsRunningJoin(Player player, RoomManager.Room room) {
        return com.hub.session.GameSession.activeSessions().stream()
                .filter(session -> room.roomId.equals(session.roomId()) && room.game().equals(session.gameKey()))
                .anyMatch(session -> session.state() == com.hub.session.SessionState.RUNNING
                        && session.acceptsLateJoin(player));
    }

    /**
     * 让游戏重载一次配置（场地懒加载用），**仅当它当前没有玩家在局内**。
     *
     * <p>命令来自 `games.yml` 的 `reload-command`，缺省用 `join-command` 的首词 + ` reload`
     * （绝大多数游戏的命令都是 `/<前缀> reload`）。
     */
    private static void reloadIfIdle(String gameKey) {
        try {
            org.bukkit.plugin.Plugin hub = org.bukkit.Bukkit.getPluginManager().getPlugin("HubCore");
            if (com.hub.session.PlayerSessions.countInGame(gameKey) > 0) {
                log(hub, "[/hub join] " + gameKey + " 有人在局内，跳过配置重载（不打断对局）");
                return;
            }
            String cmd = games().getString("games." + gameKey + ".reload-command");
            if (cmd == null || cmd.isBlank()) {
                String join = games().getString("games." + gameKey + ".join-command", "");
                if (join.isBlank()) {
                    return;
                }
                cmd = join.split("\\s+")[0] + " reload";
            }
            // 以**控制台身份**执行：不依赖玩家权限，也不产生"玩家执行了命令"的噪音
            boolean ok = com.hub.room.RoomContext.dispatch(
                    org.bukkit.Bukkit.getConsoleSender(), cmd);
            log(hub, "[/hub join] 让 " + gameKey + " 重载配置：/" + cmd
                    + (ok ? "" : "（命令是否被识别？）"));
        } catch (Exception ex) {
            com.hub.diagnostics.Failures.recordAndWarn("HubCore.进房前重载场地", ex);
        }
    }

    private static void log(org.bukkit.plugin.Plugin hub, String msg) {
        if (hub != null) {
            hub.getLogger().info(msg);
        }
    }


    /**
     * 把"玩家实际进的房间"盖到他的会话上（**同一游戏开两个房间时不会盖错**）。
     *
     * <p>为什么要延迟：很多游戏的 session 是在 join 之后（甚至下一 tick）才创建的，
     * 立刻查会拿到 null。这里最多重试 3 次（1 tick / 5 tick / 20 tick）。
     */
    private static void stampRoomLater(Player p, RoomManager.Room room, int attempt) {
        if (p == null || !p.isOnline() || !room.acceptingPlayers()
                || com.hub.room.RoomContext.roomOfPlayer(p.getUniqueId()) != room) {
            return;
        }
        String roomId = room.roomId;
        com.hub.session.GameSession session =
                com.hub.session.PlayerSessions.sessionOf(p.getUniqueId());
        if (session != null) {
            if (session.roomId() != null && !roomId.equals(session.roomId())) {
                return;
            }
            session.bindRoom(roomId);
            if (plugin != null) {
                plugin.getLogger().info("[/hub join] " + p.getName() + " 的会话已绑定房间 "
                        + roomId + "（" + session.gameKey() + "）");
            }
            return;
        }
        if (attempt >= 3) {
            return;   // 这个游戏可能压根没有会话（例如公共设施型），放弃
        }
        long[] delays = {1L, 5L, 20L};
        if (plugin != null && plugin.isEnabled()) {
            Bukkit.getScheduler().runTaskLater(plugin,
                    () -> stampRoomLater(p, room, attempt + 1), delays[Math.min(attempt, 2)]);
        }
    }
}
