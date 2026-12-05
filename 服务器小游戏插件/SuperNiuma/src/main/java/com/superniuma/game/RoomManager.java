package com.superniuma.game;

import com.hub.diagnostics.Failures;
import com.hub.room.GameMaps;
import com.hub.room.RoomContext;
import com.hub.session.EndReason;
import com.hub.session.PlayerSessions;
import com.superniuma.Msg;
import com.superniuma.SuperNiumaPlugin;
import com.superniuma.arena.Arena;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import com.hub.room.RoomManager.Room;

/** 登记框架房间与游戏状态，保留短房间号和离线席位。 */
public final class RoomManager {

    private final SuperNiumaPlugin plugin;
    private final Map<String, GameRoom> rooms = new LinkedHashMap<>();
    private final Map<UUID, GameRoom> reserved = new HashMap<>();
    private final Set<UUID> rejoiningSoon = new HashSet<>();

    public RoomManager(SuperNiumaPlugin plugin) {
        this.plugin = plugin;
    }

    public GameRoom create(Arena arena, GameMode mode, int teamCount, int winScore,
                           int maxRounds, Player host) throws CreateException {
        if (PlayerSessions.sessionOf(host.getUniqueId()) != null || reserved.containsKey(host.getUniqueId())) {
            throw new CreateException("请先退出当前对局");
        }
        var map = GameMaps.get(GameRoom.GAME_KEY, arena.getName());
        if (map == null) {
            throw new CreateException("地图尚未登记到 MiniGameLib/maps.yml");
        }
        String code = newCode();
        Room instance = com.hub.room.RoomManager.createForMap(map, "room_sn_" + code.toLowerCase(Locale.ROOT));
        if (instance == null) {
            throw new CreateException("框架房间创建失败，请查看控制台");
        }
        try {
            return open(instance, arena, code, mode, teamCount, winScore, maxRounds, host);
        } catch (CreateException ex) {
            com.hub.room.RoomManager.deleteOwnedBy(instance.roomId, GameRoom.GAME_KEY);
            throw ex;
        }
    }

    private GameRoom open(Room instance, Arena arena, String code, GameMode mode,
                          int teamCount, int winScore, int maxRounds, Player host) throws CreateException {
        GameRoom room = null;
        try {
            var slot = instance.arenasOf(GameRoom.GAME_KEY).stream()
                    .filter(candidate -> arena.getName().equals(candidate.arenaName()))
                    .findFirst().orElseThrow(() -> new CreateException("房间缺少地图区域 " + arena.getName()));
            int maxPlayers = Math.max(1, plugin.getConfig().getInt("room.default-max-players", 8));
            room = new GameRoom(plugin, code, instance, arena.inWorld(slot.world()), mode,
                    teamCount, winScore, maxRounds, maxPlayers, host);
            rooms.put(instance.roomId, room);
            if (!add(room, host)) {
                throw new CreateException("房主未能加入对局");
            }
            room.beginTicking();
            return room;
        } catch (RuntimeException | CreateException ex) {
            if (room != null) {
                room.gameSession().end(EndReason.ERROR);
            }
            if (ex instanceof CreateException problem) {
                throw problem;
            }
            Failures.recordAndWarn("SuperNiuma.创建/" + instance.roomId, ex);
            throw new CreateException("房间初始化失败，请查看 /hub doctor");
        }
    }

    private String newCode() {
        String alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
        var random = ThreadLocalRandom.current();
        while (true) {
            StringBuilder code = new StringBuilder(4);
            for (int i = 0; i < 4; i++) {
                code.append(alphabet.charAt(random.nextInt(alphabet.length())));
            }
            String id = code.toString();
            if (byId(id) == null && com.hub.room.RoomManager.room("room_sn_" + id.toLowerCase(Locale.ROOT)) == null) {
                return id;
            }
        }
    }

    public GameRoom byId(String id) {
        if (id == null) {
            return null;
        }
        GameRoom room = rooms.get(id.toLowerCase(Locale.ROOT));
        if (room != null) {
            return room;
        }
        return rooms.values().stream().filter(candidate -> candidate.id().equalsIgnoreCase(id))
                .findFirst().orElse(null);
    }

    public GameRoom roomOf(Player player) {
        return player != null && PlayerSessions.sessionOf(player.getUniqueId()) instanceof SuperNiumaSession session
                ? session.room() : null;
    }

    public boolean join(String id, Player player) {
        GameRoom room = byId(id);
        if (room != null) {
            return add(room, player);
        }
        String roomId = RoomContext.currentRoomId();
        if (roomId == null || !roomId.equalsIgnoreCase(id) || PlayerSessions.sessionOf(player.getUniqueId()) != null
                || reserved.containsKey(player.getUniqueId())) {
            return false;
        }
        Room instance = com.hub.room.RoomManager.room(roomId);
        if (instance == null || !GameRoom.GAME_KEY.equals(instance.game())) {
            return false;
        }
        Arena arena = plugin.arenas().get(instance.arena());
        if (arena == null || !arena.isReady()) {
            Msg.send(player, "&c这张地图还没有配置完整。");
            return false;
        }
        var config = plugin.getConfig();
        try {
            open(instance, arena, newCode(), GameMode.SOLO, config.getInt("room.default-team-count", 2),
                    config.getInt("room.default-win-score", 10), config.getInt("room.default-max-rounds", 8), player);
            return true;
        } catch (CreateException ex) {
            Msg.send(player, "&c无法加入房间：" + ex.getMessage());
            return false;
        }
    }

    private boolean add(GameRoom room, Player player) {
        GameRoom held = reserved.get(player.getUniqueId());
        if (held != null && held != room) {
            return false;
        }
        if (!room.addParticipant(player)) {
            return false;
        }
        reserved.remove(player.getUniqueId(), room);
        return true;
    }

    public void leave(Player player, boolean toLobby) {
        GameRoom room = roomOf(player);
        if (room != null) {
            room.leave(player, toLobby);
        }
    }

    void disconnect(GameRoom room, Player player) {
        if (room.handleQuit(player)) {
            reserved.put(player.getUniqueId(), room);
        }
        room.detach(player);
    }

    void onLogin(GameRoom room, Player player) {
        if (reserved.get(player.getUniqueId()) == room) {
            rejoiningSoon.add(player.getUniqueId());
        }
    }

    /** 等 Hub 恢复大厅背包后，再恢复玩家当时所处的游戏阶段。 */
    public boolean resumeAfterLogin(Player player) {
        UUID id = player.getUniqueId();
        if (!rejoiningSoon.remove(id)) {
            return false;
        }
        GameRoom room = reserved.get(id);
        if (room == null) {
            return false;
        }
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (player.isOnline() && reserved.get(id) == room && add(room, player)) {
                Msg.send(player, "&a已送回房间 &e" + room.id() + "&a。");
            }
        }, 5L);
        return true;
    }

    void removeRoom(GameRoom room) {
        rooms.remove(room.gameSession().roomId(), room);
        reserved.entrySet().removeIf(entry -> {
            if (entry.getValue() != room) {
                return false;
            }
            rejoiningSoon.remove(entry.getKey());
            return true;
        });
    }

    public long activeCount(String arenaName) {
        return rooms.values().stream().filter(room -> room.arena().getName().equals(arenaName)).count();
    }

    public Collection<GameRoom> all() {
        return new ArrayList<>(rooms.values());
    }

    public List<String> ids() {
        return rooms.values().stream().map(GameRoom::id).toList();
    }

    public void shutdown() {
        for (GameRoom room : new ArrayList<>(rooms.values())) {
            room.shutdown();
        }
    }

    public static final class CreateException extends Exception {
        CreateException(String message) {
            super(message);
        }
    }
}
