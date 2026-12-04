package com.deathswap.game;

import com.deathswap.DeathSwapPlugin;
import com.hub.api.HubAPI;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** 所有房间的登记表。 */
public final class RoomManager {

    private final DeathSwapPlugin plugin;
    private final Map<String, Room> rooms = new LinkedHashMap<>();
    private final Map<UUID, Room> byPlayer = new HashMap<>();
    /** 登录后还留着对局席位、等待自动送回房间的玩家。 */
    private final java.util.Set<UUID> rejoiningSoon = new java.util.HashSet<>();
    private final File regionsFile;
    private final YamlConfiguration regions;

    public RoomManager(DeathSwapPlugin plugin) {
        this.plugin = plugin;
        this.regionsFile = new File(plugin.getDataFolder(), "regions.yml");
        this.regions = regionsFile.isFile()
                ? YamlConfiguration.loadConfiguration(regionsFile)
                : new YamlConfiguration();
    }

    public Room create(RoomMode mode, int teamCount, Player host) {
        return create(mode, teamCount, host, false);
    }

    public Room create(RoomMode mode, int teamCount, Player host, boolean party) {
        int maxRooms = Math.max(1, plugin.getConfig().getInt("room.max-rooms", 8));
        if (rooms.size() >= maxRooms) {
            throw new IllegalStateException("房间数已达上限（" + maxRooms + "）。");
        }
        if (byPlayer.containsKey(host.getUniqueId())) {
            throw new IllegalStateException("你已经在其他房间里了。");
        }
        String id = newId();
        int maxPlayers = Math.max(2, plugin.getConfig().getInt("room.max-players", 16));
        Room room = new Room(plugin, id, mode, teamCount, host.getUniqueId(), maxPlayers,
                allocateRegion(), party);
        rooms.put(id, room);
        byPlayer.put(host.getUniqueId(), room);
        return room;
    }

    /** 正在等待开局的街机派对房间（没有返回 null）。 */
    public Room partyRoom() {
        for (Room room : rooms.values()) {
            if (room.isParty() && room.phase() == Room.Phase.WAITING) {
                return room;
            }
        }
        return null;
    }

    public Room byId(String id) {
        return id == null ? null : rooms.get(id.toUpperCase(Locale.ROOT));
    }

    public Room roomOf(Player player) {
        return player == null ? null : byPlayer.get(player.getUniqueId());
    }

    public Room roomOf(UUID uuid) {
        return uuid == null ? null : byPlayer.get(uuid);
    }

    public boolean join(String roomId, Player player) {
        Room room = byId(roomId);
        if (room == null) {
            return false;
        }
        Room current = byPlayer.get(player.getUniqueId());
        if (current != null && current != room) {
            return false;
        }
        if (!room.addParticipant(player)) {
            return false;
        }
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
        leave(player, true);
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
                current.addParticipant(player);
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
        HubAPI.removeArena(Room.GAME_NAME, room.id());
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
    }

    private String newId() {
        String alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
        for (int attempt = 0; attempt < 200; attempt++) {
            StringBuilder builder = new StringBuilder(4);
            for (int i = 0; i < 4; i++) {
                builder.append(alphabet.charAt(java.util.concurrent.ThreadLocalRandom.current()
                        .nextInt(alphabet.length())));
            }
            String id = builder.toString();
            if (!rooms.containsKey(id)) {
                return id;
            }
        }
        return "R" + (System.currentTimeMillis() % 1000);
    }

    /** 每个房间使用一块全新的远端区域，避免清理旧地图的开销。编号持久化到 regions.yml。 */
    private int allocateRegion() {
        int next = regions.getInt("next-region", 0);
        regions.set("next-region", next + 1);
        try {
            regions.save(regionsFile);
        } catch (IOException ex) {
            plugin.getLogger().warning("保存 regions.yml 失败：" + ex.getMessage());
        }
        return next;
    }
}
