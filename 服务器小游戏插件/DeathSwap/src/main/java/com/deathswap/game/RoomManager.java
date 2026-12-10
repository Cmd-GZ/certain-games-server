package com.deathswap.game;

import com.deathswap.DeathSwapPlugin;
import com.deathswap.Msg;
import com.hub.api.HubAPI;
import com.hub.diagnostics.Failures;
import org.bukkit.Bukkit;
import com.hub.room.GameDelegation;
import com.hub.room.GameMaps;
import com.hub.room.RoomContext;
import com.hub.room.RoomCreateMetrics;
import com.hub.session.GameSession;
import com.hub.session.PlayerSessions;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/** 所有房间的登记表。 */
public final class RoomManager {

    private final DeathSwapPlugin plugin;
    private final Map<String, Room> rooms = new LinkedHashMap<>();
    private final Map<UUID, Room> byPlayer = new HashMap<>();
    /** 登录后还留着对局席位、等待自动送回房间的玩家。 */
    private final java.util.Set<UUID> rejoiningSoon = new java.util.HashSet<>();
    /** 正在异步建房中的玩家，防连点并发开多间房。 */
    private final Set<UUID> creatingPlayers = ConcurrentHashMap.newKeySet();

    public RoomManager(DeathSwapPlugin plugin) {
        this.plugin = plugin;
    }

    public void createAsync(RoomMode mode, int teamCount, Player host,
                            Consumer<Room> onSuccess, Consumer<String> onError) {
        UUID hostId = host.getUniqueId();
        if (!creatingPlayers.add(hostId)) {
            if (onError != null) {
                onError.accept("正在为你创建房间，请稍候…");
            }
            return;
        }
        if (!PlayerSessions.isInLobby(hostId) || byPlayer.containsKey(hostId)) {
            creatingPlayers.remove(hostId);
            if (onError != null) {
                onError.accept("请先退出当前对局。");
            }
            return;
        }
        String name = mode == RoomMode.SOLO ? "单人" : "团队" + teamCount + "队";
        var map = GameMaps.get("deathswap", name);
        if (map == null) {
            creatingPlayers.remove(hostId);
            if (onError != null) {
                onError.accept("未配置死亡交换地图 " + name + "。");
            }
            return;
        }
        Msg.send(host, "&7正在创建死亡交换房间…");
        com.hub.room.RoomManager.createForMapAsync(map, null, "game:deathswap", (instance, err) -> {
            creatingPlayers.remove(hostId);
            if (instance == null) {
                if (onError != null) {
                    onError.accept(err == null || err.isBlank()
                            ? "创建死亡交换房间失败，请查看 /hub doctor。"
                            : "创建死亡交换房间失败：" + err);
                }
                return;
            }
            if (!host.isOnline()
                    || !PlayerSessions.isInLobby(hostId)
                    || byPlayer.containsKey(hostId)
                    || !instance.acceptingPlayers()
                    || com.hub.room.RoomManager.room(instance.roomId) != instance) {
                rollbackUnusedRoom(instance);
                if (host.isOnline() && onError != null) {
                    onError.accept("你当前状态已变更，无法加入新房间。");
                }
                return;
            }
            Room room = null;
            try {
                long initStart = System.nanoTime();
                room = register(instance, mode, teamCount, host, null);
                boolean joined = join(room.id(), host);
                long joinTotal = Math.max(0L, System.nanoTime() - initStart);
                if (!joined) {
                    room.abortSetup();
                    rooms.remove(room.id(), room);
                    rollbackUnusedRoom(instance);
                    if (onError != null) {
                        onError.accept("无法加入刚创建的房间，请稍后重试。");
                    }
                    return;
                }
                long tpNanos = Math.min(room.lastTeleportNanos(), joinTotal);
                long initNanos = Math.max(0L, joinTotal - tpNanos);
                RoomCreateMetrics.recordFirstJoin(instance.roomId, tpNanos, initNanos, false);
                if (onSuccess != null) {
                    onSuccess.accept(room);
                }
            } catch (RuntimeException ex) {
                Failures.recordAndWarn("DeathSwap.createAsync/" + instance.roomId, ex);
                if (room != null) {
                    room.abortSetup();
                    rooms.remove(room.id(), room);
                }
                rollbackUnusedRoom(instance);
                if (onError != null) {
                    onError.accept("初始化死亡交换房间失败，请查看 /hub doctor。");
                }
            }
        });
    }

    private void rollbackUnusedRoom(com.hub.room.RoomManager.Room instance) {
        if (instance == null || !instance.acceptingPlayers()
                || com.hub.room.RoomManager.room(instance.roomId) != instance) {
            return;
        }
        if (instance.playerCount() > 0 || rooms.containsKey(instance.roomId)) {
            return;
        }
        boolean hasActiveSession = GameSession.activeSessions().stream()
                .anyMatch(s -> instance.roomId.equals(s.roomId()));
        if (hasActiveSession) {
            return;
        }
        plugin.getLogger().info("[DeathSwap] 玩家离线、状态变更或进房失败，回滚空房 " + instance.roomId);
        com.hub.room.RoomManager.deleteOwnedBy(instance.roomId, "deathswap");
    }

    public boolean joinCurrent(Player player, boolean party) {
        String roomId = RoomContext.currentRoomId();
        var instance = com.hub.room.RoomManager.room(roomId);
        var task = GameDelegation.forPlayer(player.getUniqueId());
        boolean delegated = task != null && "deathswap".equals(task.game());
        if (instance == null || party != delegated
                || !delegated && !"deathswap".equals(instance.game())) {
            return false;
        }
        Room room = byId(roomId);
        if (room == null) {
            String configured = instance.policy("deathswap-teams", "0");
            int teams = switch (configured) {
                case "2" -> 2;
                case "3" -> 3;
                case "4" -> 4;
                default -> 0;
            };
            room = register(instance, teams == 0 ? RoomMode.SOLO : RoomMode.TEAM, teams,
                    player, delegated ? task : null);
        }
        return join(room.id(), player);
    }

    private Room register(com.hub.room.RoomManager.Room instance, RoomMode mode, int teamCount,
                          Player host, GameDelegation.Task task) {
        int maxPlayers = Math.max(2, plugin.getConfig().getInt("room.max-players", 16));
        Room room = new Room(plugin, instance.roomId, mode, teamCount, host.getUniqueId(),
                maxPlayers, task == null ? instance.world : task.world(), task != null);
        rooms.put(instance.roomId, room);
        return room;
    }

    public Room partyRoom() {
        Room room = byId(RoomContext.currentRoomId());
        return room != null && room.isParty() ? room : null;
    }

    public Room byId(String id) {
        return id == null ? null : rooms.get(id.toLowerCase(java.util.Locale.ROOT));
    }

    public Room roomOf(Player player) {
        return player == null ? null : byPlayer.get(player.getUniqueId());
    }

    public Room roomOf(UUID uuid) {
        return uuid == null ? null : byPlayer.get(uuid);
    }

    public boolean join(String roomId, Player player) {
        if (creatingPlayers.contains(player.getUniqueId())) {
            return false;
        }
        Room room = byId(roomId);
        if (room == null) {
            return false;
        }
        Room current = byPlayer.get(player.getUniqueId());
        if (current != null && current != room) {
            return false;
        }
        var instance = com.hub.room.RoomManager.room(room.id());
        if (instance == null || !room.addParticipant(player)) {
            return false;
        }
        RoomContext.bindPlayer(player.getUniqueId(), instance);
        byPlayer.put(player.getUniqueId(), room);
        return true;
    }

    public void leave(Player player, boolean toLobby) {
        Room room = byPlayer.remove(player.getUniqueId());
        if (room != null) {
            room.leave(player, toLobby);
        } else if (toLobby && player.isOnline()) {
            HubAPI.teleportToLobby(player);
        }
    }

    /** 玩家回主城（/hub 或回主城道具）时调用。 */
    public void leaveToLobby(Player player) {
        leave(player, false);
    }

    public void quit(Player player) {
        Room room = byPlayer.get(player.getUniqueId());
        if (room == null) {
            return;
        }
        room.handleQuit(player);
        if (!room.participants().containsKey(player.getUniqueId()) || room.phase() == Room.Phase.ENDED) {
            byPlayer.remove(player.getUniqueId());
        }
    }

    /** 登录时先记下：如果还留着对局席位，稍后自动送回对局。 */
    public void onLogin(Player player) {
        if (byPlayer.containsKey(player.getUniqueId())) {
            rejoiningSoon.add(player.getUniqueId());
        }
    }

    /**
     * 主城在玩家登录时会自动把玩家传回大厅（这会触发"回主城"回调）。
     * 保留席位的玩家这次不算退出对局，改为稍后送回房间。
     *
     * @return true 表示拦下了这次回主城
     */
    public boolean resumeAfterLogin(Player player) {
        if (!rejoiningSoon.remove(player.getUniqueId())) {
            return false;
        }
        Room room = byPlayer.get(player.getUniqueId());
        if (room == null) {
            return false;
        }
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!player.isOnline()) {
                return;
            }
            Room current = byPlayer.get(player.getUniqueId());
            if (current != null) {
                join(current.id(), player);
            }
        }, 5L);
        return true;
    }

    public void removeRoom(Room room) {
        if (room == null) {
            return;
        }
        rooms.remove(room.id());
        byPlayer.entrySet().removeIf(entry -> entry.getValue() == room);
        RoomContext.pushRoom(room.id());
        try {
            HubAPI.removeArena(Room.GAME_NAME, room.id());
        } finally {
            RoomContext.popRoom();
        }
    }

    public Collection<Room> all() {
        return new ArrayList<>(rooms.values());
    }

    public List<String> ids() {
        return new ArrayList<>(rooms.keySet());
    }

    public void shutdown() {
        for (Room room : new ArrayList<>(rooms.values())) {
            room.shutdown();
        }
        rooms.clear();
        byPlayer.clear();
        rejoiningSoon.clear();
        creatingPlayers.clear();
    }

}
