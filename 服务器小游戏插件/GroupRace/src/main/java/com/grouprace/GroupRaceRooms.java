package com.grouprace;

import com.hub.room.RoomContext;
import com.hub.room.RoomManager;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * **每个房间一份运行时状态**（D22）——这个游戏的"状态"就是 {@link GroupRaceManager} 本身
 * （等待/比赛/飞猪/圆环/计时任务全在它的字段里），所以这里按房间各建一个实例。
 *
 * <p>为什么不把 manager 的字段拆成 {@code Game} 对象：它是"manager 即状态"型（和 GTB/TNTBattle 一样），
 * 拆字段要动 1000+ 行、每漏一个字段就是一条难查的串房 bug。按房间各用一个实例，**所有字段天然隔离**。
 *
 * <p>键的规则与框架一致：**有房间用房间 id，没有房间退回场地名**（{@link RoomContext#roomKeyFor}）。
 */
public final class GroupRaceRooms {

    /** 与 {@code GameSession} 的 gameKey 一致（小写，派对委派用这个）。 */
    public static final String GAME_KEY = "grouprace";

    private final GroupRacePlugin plugin;
    /** 玩家 → 房间键（进房时记，离开时摘）。 */
    private final Map<UUID, String> playerKey = new LinkedHashMap<>();
    /** 房间键 → 场地名（单图游戏：场地名就是我们自己）。 */
    private final Map<String, String> keyArena = new LinkedHashMap<>();
    /** 房间键 → 那一份运行时状态。 */
    private final Map<String, GroupRaceManager> liveArenas = new LinkedHashMap<>();
    /** 默认（没有房间上下文时）那一份。 */
    private final GroupRaceManager defaultManager;
    /** 最近一次有人 join 的房间键：控制台执行 {@code /race start} 时靠它找对房间。 */
    private String lastJoinedKey;

    public GroupRaceRooms(GroupRacePlugin plugin) {
        this.plugin = plugin;
        this.defaultManager = new GroupRaceManager(plugin);
    }

    public GroupRaceManager defaultManager() {
        return defaultManager;
    }

    public String keyOf(UUID id) {
        return id == null ? null : playerKey.get(id);
    }

    public String arenaNameOfKey(String key) {
        return keyArena.getOrDefault(key, GroupRaceManager.ARENA);
    }

    /**
     * 该房间的运行时状态；首次使用时**现场建一个**（load 时压着房间上下文，
     * 所以 {@code tpl:} 坐标与圆环都解析到这个房间的世界）。
     */
    public GroupRaceManager liveArena(String key) {
        if (key == null) {
            // **静默 null 是最难查的 bug**：让它立刻炸出来，而不是上层"场不存在"没有任何日志。
            throw new IllegalStateException("GroupRace: liveArena(null) —— 调用点没有先算房间键");
        }
        GroupRaceManager live = liveArenas.get(key);
        if (live != null) {
            return live;
        }
        GroupRaceManager created = new GroupRaceManager(plugin, key);
        RoomManager.Room room = RoomManager.room(key);
        World roomWorld = room == null ? null : room.arenasOf(GAME_KEY).stream()
                .map(RoomManager.ArenaSlot::world).findFirst().orElse(room.world);
        if (roomWorld != null) {
            // 钉住房间世界：RoomBinding 是"按游戏一个槽"，两房间同时跑会互相覆盖
            created.arena().bindWorld(roomWorld);
        }
        liveArenas.put(key, created);
        if (room != null) {
            RoomContext.pushRoom(room.roomId);
        }
        try {
            created.load();
        } finally {
            if (room != null) {
                RoomContext.popRoom();
            }
        }
        created.publishRegions();
        plugin.getLogger().info("[GroupRace] 房间 " + key + " 的运行时状态已就绪"
                + (roomWorld == null ? "（无房间世界，按场地名兜底）" : "，世界 " + roomWorld.getName()));
        return created;
    }

    /** 只按场地名找（无玩家上下文的只读路径）。 */
    public GroupRaceManager arenaByName(String arenaName) {
        for (GroupRaceManager live : liveArenas.values()) {
            if (arenaName != null && arenaName.equals(live.arenaLabel())) {
                return live;
            }
        }
        return defaultManager;
    }

    /** 这个玩家所在房间的那一份状态；没有房间记录时就是默认那一份。 */
    public GroupRaceManager forPlayer(Player p) {
        String key = p == null ? null : playerKey.get(p.getUniqueId());
        return key == null ? defaultManager : liveArena(key);
    }

    /** 控制台/无玩家上下文：最近一个有人加入的房间；都没有时是默认实例。 */
    public GroupRaceManager lastJoined() {
        return lastJoinedKey == null ? defaultManager : liveArena(lastJoinedKey);
    }

    /** 玩家加入：先按房间算出键、拿到那一份状态，再让它自己走原逻辑。 */
    public boolean join(Player p) {
        String key = RoomContext.roomKeyFor(p, GAME_KEY, GroupRaceManager.ARENA);
        keyArena.put(key, GroupRaceManager.ARENA);
        GroupRaceManager manager = liveArena(key);
        boolean ok = manager.join(p);
        if (ok || manager.isInGame(p)) {
            playerKey.put(p.getUniqueId(), key);
            lastJoinedKey = key;
        }
        return ok;
    }

    /** 玩家离开：按玩家记录路由到正确的那一份，然后摘掉记录。 */
    public void leave(Player p, boolean silent) {
        String key = playerKey.get(p.getUniqueId());
        GroupRaceManager manager = key == null ? defaultManager : liveArena(key);
        manager.leave(p, silent);
        if (key != null) {
            playerKey.remove(p.getUniqueId(), key);
            if (manager.idle()) {
                release(manager);
            }
        }
    }

    /** 只释放这一次会话的实例，同名重建后不能碰新房间。 */
    void release(GroupRaceManager manager) {
        String key = manager.roomKey();
        if (key.equals(GroupRaceManager.ARENA) || !liveArenas.remove(key, manager)) {
            return;
        }
        keyArena.remove(key);
        playerKey.values().removeIf(key::equals);
        if (key.equals(lastJoinedKey)) {
            lastJoinedKey = null;
        }
        manager.shutdown();
    }

    public void shutdownAll() {
        for (GroupRaceManager manager : liveArenas.values()) {
            manager.shutdown();
        }
        liveArenas.clear();
        keyArena.clear();
        playerKey.clear();
        defaultManager.shutdown();
    }

    public Map<String, GroupRaceManager> live() {
        return java.util.Collections.unmodifiableMap(liveArenas);
    }

    /**
     * 控制台（没有玩家、可能也没有房间上下文）该操作哪一份状态：
     * **有房间上下文就取那一份**（派对开局时框架会压），否则退回最近有人加入的那一份。
     *
     * <p>为什么必须看上下文：派对用 `dispatchCommand(控制台, "<game> start")` 开局，
     * 只认"最近加入"会让两场派对都去开同一间，另一间永远 WAITING。
     */
    public GroupRaceManager current() {
        String ctx = com.hub.room.RoomContext.currentRoomId();
        if (ctx != null) {
            GroupRaceManager live = liveArenas.get(ctx);
            if (live != null) {
                return live;
            }
        }
        return lastJoined();
    }
}
