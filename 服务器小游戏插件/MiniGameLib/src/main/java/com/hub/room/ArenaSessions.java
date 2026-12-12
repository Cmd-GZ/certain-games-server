package com.hub.room;

import com.hub.session.EndReason;
import com.hub.session.GameSession;
import org.bukkit.entity.Player;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * 多场地游戏的运行时索引。配置只描述哪张地图，实例和会话由房间键共同标识。
 * 所有操作在主线程完成。准备场地不登记，只有通过人数、配置和归属检查后才能发布。
 */
public final class ArenaSessions<A extends ArenaSessions.Arena, S extends GameSession> {
    public interface Arena {
        String getName();
        String roomKey();
        void setRoomKey(String key);
    }

    private final Map<String, A> arenas = new LinkedHashMap<>();
    private final Map<String, S> sessions = new LinkedHashMap<>();
    private final Map<UUID, A> members = new LinkedHashMap<>();

    public A prepare(String key, String name, Supplier<A> factory) {
        A live = arenas.get(key);
        if (live != null) {
            return live.getName().equals(name) ? live : null;
        }
        A created = RoomContext.callIn(key, factory);
        if (created != null) {
            created.setRoomKey(key);
        }
        return created;
    }

    public boolean join(Player player, A arena, Supplier<S> factory) {
        String key = arena.roomKey();
        UUID id = player.getUniqueId();
        A live = arenas.get(key);
        if (members.containsKey(id) || (live != null && live != arena)) {
            return false;
        }
        S session = live == null ? factory.get() : sessions.get(key);
        if (!session.join(player)) {
            if (live == null) {
                session.end(EndReason.ABORT);
            }
            return false;
        }
        sessions.put(key, session);
        arenas.put(key, arena);
        members.put(id, arena);
        return true;
    }

    public A ofPlayer(UUID id) {
        return members.get(id);
    }

    public boolean hasPlayers() {
        return !members.isEmpty();
    }

    public List<A> active() {
        return List.copyOf(arenas.values());
    }

    public boolean inUse(String name) {
        return arenas.values().stream().anyMatch(a -> a.getName().equals(name));
    }

    /** 控制台没有房间上下文时只允许场名唯一的实例。 */
    public A find(String name) {
        String key = RoomContext.currentRoomId();
        if (key != null) {
            A arena = arenas.get(key);
            return arena != null && arena.getName().equals(name) ? arena : null;
        }
        A found = null;
        for (A arena : arenas.values()) {
            if (arena.getName().equals(name)) {
                if (found != null) {
                    return null;
                }
                found = arena;
            }
        }
        return found;
    }

    /** 延迟任务和收场都要校验对象身份，同名重建不能让旧回调操作新实例。 */
    public S session(A arena) {
        return arena != null && arenas.get(arena.roomKey()) == arena ? sessions.get(arena.roomKey()) : null;
    }

    public boolean detach(UUID player, A arena) {
        return members.remove(player, arena);
    }

    public boolean finish(A arena, S session) {
        if (!sessions.remove(arena.roomKey(), session)) {
            return false;
        }
        arenas.remove(arena.roomKey(), arena);
        members.values().removeIf(a -> a == arena);
        return true;
    }

    public void shutdown() {
        for (S session : List.copyOf(sessions.values())) {
            session.end(EndReason.ADMIN_STOP);
        }
    }
}
