package com.hub.room;

import org.bukkit.World;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * **父级委派**：编排器（派对）把"这一关在哪个世界、哪块场地、哪些玩家"交给子小游戏。
 *
 * <p>为什么要这个机制（用户的模型）：**子小游戏永远附属于父小游戏**，它不自己去"找房间"，
 * 而是**接收父级的任务**——顺序、开局信号、场地信息都从父级来。
 *
 * <p>用法：
 * <pre>
 *   // 父级（派对）开一关时
 *   GameDelegation.begin("hillking", world, "高台之王", participants);
 *   ...跑这一关（子游戏在这期间读到的世界就是委托的世界）...
 *   GameDelegation.end();
 * </pre>
 *
 * <p>{@link RoomBinding} 会优先读这里；没有委派时才退回"按游戏找自己房间"的旧路径，
 * 所以单开普通游戏的流程完全不受影响。
 */
public final class GameDelegation {

    /** 一次委派。 */
    public record Task(String game, World world, String arenaName, List<UUID> players,
                       com.hub.session.GameSession parentSession) {
    }

    /** 一个派对房间同一时刻只委派一个子游戏。 */
    private static final java.util.Map<String, Task> BY_ROOM = new java.util.HashMap<>();
    private static Task legacy;

    private GameDelegation() {
    }

    /** 开始一次委派（覆盖上一个）。 */
    public static void begin(String game, World world, String arenaName, List<UUID> players) {
        begin(game, world, arenaName, players, null);
    }

    /** 带父会话的委派：子游戏会话会挂到它下面（I1 的嵌套形态）。 */
    public static void begin(String game, World world, String arenaName, List<UUID> players,
                             com.hub.session.GameSession parentSession) {
        Task task = new Task(game, world, arenaName,
                players == null ? List.of() : List.copyOf(players), parentSession);
        String roomId = RoomContext.currentRoomId();
        if (roomId == null) {
            legacy = task;
        } else {
            BY_ROOM.put(roomId, task);
        }
    }

    public static void end() {
        clear(RoomContext.currentRoomId());
    }

    public static void end(String game, String roomId) {
        Task task = taskAt(roomId);
        if (task != null && task.game().equals(game)) {
            clear(roomId);
        }
    }

    static void clear(String roomId) {
        if (roomId == null) {
            legacy = null;
        } else {
            BY_ROOM.remove(roomId);
        }
    }

    private static Task taskAt(String roomId) {
        return roomId == null ? legacy : BY_ROOM.get(roomId);
    }

    public static Task current() {
        return taskAt(RoomContext.currentRoomId());
    }

    public static Task forPlayer(UUID player) {
        Task task = taskAt(RoomContext.roomIdOfPlayer(player));
        return task != null && task.players().contains(player) ? task : null;
    }

    /** 仅派对当前关卡的参赛者跳过子游戏自己的等待流程。 */
    public static boolean includesPlayer(UUID player) {
        return forPlayer(player) != null;
    }

    public static boolean includesPlayers(Collection<UUID> players) {
        if (players.isEmpty()) {
            return false;
        }
        Task task = forPlayer(players.iterator().next());
        return task != null && task.players().containsAll(players);
    }

    public static World worldFor(String gameKey) {
        Task task = current();
        return task != null && task.game().equals(gameKey) ? task.world() : null;
    }

    public static boolean isDelegated(String gameKey) {
        return worldFor(gameKey) != null;
    }
}
