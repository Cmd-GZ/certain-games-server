package com.hub;

import com.hub.room.RoomManager;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.io.File;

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
    private static final java.util.Set<String> RELOADED_ROOMS =
            java.util.concurrent.ConcurrentHashMap.newKeySet();

    public static void init(Plugin pl) {
        plugin = pl;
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
     * <p>判据：房间的**任意**子游戏/父游戏在 HubCore 上报的状态是 PLAYING。
     * 用上报状态而不是会话状态，是因为"对局进行中"的权威定义在游戏侧（它才知道什么时候开打）。
     */
    static boolean roomRunning(String gameKey, RoomManager.Room room) {
        com.hub.HubManager manager = manager();
        if (manager == null) {
            return false;
        }
        java.util.Set<String> games = new java.util.LinkedHashSet<>();
        if (gameKey != null && !gameKey.isBlank()) {
            games.add(gameKey);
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
     * 加入房间：传送到房间世界 + 让游戏把人收进队列。
     *
     * @return true = 已加入；false = 房间不存在 / 未加载（调用方负责提示）
     */
    public static boolean join(Player p, String roomId) {
        RoomManager.Room room = RoomManager.room(roomId);
        if (room == null || room.world == null || !room.acceptingPlayers()) {
            // R3：失败要可见 —— 以前这里静默 return false，只有发起的玩家看到提示，
            // 控制台完全没线索（排查"为什么某人没进房间"时抓瞎）。
            if (plugin != null) {
                plugin.getLogger().warning("[/hub join] 失败：" + p.getName() + " -> " + roomId
                        + "（房间" + (room == null ? "不存在" : "存在但世界未加载") + "）");
            }
            return false;
        }
        var currentSession = com.hub.session.PlayerSessions.sessionOf(p.getUniqueId());
        if (currentSession != null) {
            if (room.roomId.equals(currentSession.roomId())) {
                return true;
            }
            p.sendMessage(LEGACY.deserialize("&c你正在另一局游戏里，请先退出。"));
            return false;
        }
        p.closeInventory();
        // 传送到**房间的入口点**（不是世界默认出生点）：多世界房间只有一个入口，
        // 由地图数据决定；游戏侧 init 还可以再按玩家调整具体出生点。
        org.bukkit.Location entry = room.entry() != null ? room.entry() : room.world.getSpawnLocation();
        if (entry != null && !p.teleport(entry)) {
            return false;
        }
        String gameKey = room.game() != null && !room.game().isBlank()
                ? room.game() : room.template.key();
        if (plugin != null) {
            plugin.getLogger().info("[/hub join] " + p.getName() + " -> " + roomId + "（" + gameKey + "）");
        }
        // **对局中进房 = 观战**（框架统一规则，取代"各游戏自己判断"）
        com.hub.HubManager manager = manager();
        if (manager != null && roomRunning(gameKey, room)) {
            if (manager.spectateRoom(p, room.roomId)) {
                plugin.getLogger().info("[/hub join] " + p.getName() + " -> " + roomId
                        + "（对局进行中，改为观战）");
                return true;
            }
        }
        String join = games().getString("games." + gameKey + ".join-command");
        if (join != null && !join.isBlank()) {
            // {arena} 用房间记住的场地名（一个模板世界多张地图时，这决定进哪块）
            join = join.replace("{arena}", room.arena() == null ? "" : room.arena())
                    // **房间 id 也要能传进游戏**（D22）：地图名不唯一，房间 id 才唯一。
                    // 游戏的 join 命令可以多接一个参数；不想改命令的，用
                    // `RoomContext.roomKeyFor(player, arenaName)` 从上下文里取即可。
                    .replace("{room}", room.roomId)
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
            com.hub.room.RoomContext.pushRoom(room.roomId);
            try {
                if (RELOADED_ROOMS.add(room.roomId)) {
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
                        + "（房间上下文已绑定 " + gameKey + " -> " + room.roomId + "）");
            }
            com.hub.room.RoomContext.pushRoom(room.roomId);
            try {
                com.hub.room.RoomContext.dispatch(p, join);
            } finally {
                com.hub.room.RoomContext.popRoom();
            }

            // **精确盖章**：房间上下文是"按游戏"存的一个槽，同一游戏开两个房间时会互相覆盖。
            // 所以这里以"玩家实际进的那个房间"为准，把房间 id 记到他的会话上——
            // 对局结束时框架靠它决定销毁哪个房间（同游戏多房间时不会删错）。
            stampRoomLater(p, room.roomId, 0);

            // **入房后自检**（R3 失败可见）：2 秒后若这个玩家还没挂上任何会话，
            // 说明游戏侧的 join 被静默拒绝了 —— 这是最难查的一类问题
            //（真实事故：`liveArena(keyOf(player))` 被误改到 join 第一行 → 永远"场不存在"，
            //  控制台一行日志都没有）。这里统一留一条可查的警告。
            final String joinCmd = join;
            org.bukkit.Bukkit.getScheduler().runTaskLater(
                    org.bukkit.Bukkit.getPluginManager().getPlugin("HubCore"),
                    () -> {
                        Player online = org.bukkit.Bukkit.getPlayer(p.getUniqueId());
                        if (online == null || !online.isOnline()
                                || !roomId.equals(com.hub.room.RoomContext.roomIdOfPlayer(online.getUniqueId()))) {
                            return;
                        }
                        if (com.hub.session.PlayerSessions.sessionOf(online.getUniqueId()) == null) {
                            log(plugin, "[/hub join] ⚠ " + online.getName() + " 进房后**没有会话**："
                                    + "房间 " + roomId + "，执行的命令 /" + joinCmd
                                    + " —— 游戏侧的 join 很可能被静默拒绝了（查该游戏的控制台输出）");
                        }
                    }, 40L);
            p.sendMessage(LEGACY.deserialize("&a已进入房间 &f" + roomId
                    + " &7并加入 &f/" + join + "&7（模板 &f" + room.template.key() + "&7）"));
        } else {
            p.sendMessage(LEGACY.deserialize("&a已进入房间 &f" + roomId
                    + "&7（游戏 &f" + gameKey + "&7 没配 join-command）"));
        }
        return true;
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
    private static void stampRoomLater(Player p, String roomId, int attempt) {
        if (p == null || !p.isOnline() || roomId == null
                || !roomId.equals(com.hub.room.RoomContext.roomIdOfPlayer(p.getUniqueId()))) {
            return;
        }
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
        org.bukkit.Bukkit.getScheduler().runTaskLater(plugin,
                () -> stampRoomLater(p, roomId, attempt + 1), delays[Math.min(attempt, 2)]);
    }
}
