package com.bombardmentzone;

import com.hub.api.HubAPI;
import com.hub.data.PlayerStats;
import com.hub.room.GameDelegation;
import com.hub.room.RoomContext;
import com.hub.room.RoomManager;
import com.hub.room.RoomScoped;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.util.ArrayList;

/** 轰炸区主插件。 */
public final class BombardmentZonePlugin extends JavaPlugin {

    private BombardmentZoneManager manager;
    private final RoomScoped<BombardmentZoneManager> rooms = new RoomScoped<>(BombardmentZoneManager.ARCADE_KEY);
    private YamlConfiguration stats;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        stats = PlayerStats.load(BombardmentZoneManager.ARCADE_KEY, new File(getDataFolder(), "data.yml"));
        manager = new BombardmentZoneManager(this, null);
        manager.load();

        BombardmentZoneCommand command = new BombardmentZoneCommand(this, manager);
        PluginCommand bombard = getCommand("bombard");
        if (bombard != null) {
            bombard.setExecutor(command);
            bombard.setTabCompleter(command);
        }
        HubAPI.registerLobbyHandler(player -> forPlayer(player, false).leave(player, true));

        getLogger().info("轰炸区（BombardmentZone）已启用。");
    }

    @Override
    public void onDisable() {
        if (manager != null) {
            for (BombardmentZoneManager room : new ArrayList<>(rooms.all().values())) {
                room.shutdown();
            }
            manager.shutdown();
        }
    }

    public BombardmentZoneManager manager() {
        return manager;
    }

    YamlConfiguration stats() {
        return stats;
    }

    BombardmentZoneManager forPlayer(Player player, boolean create) {
        String id = RoomContext.roomIdOfPlayer(player.getUniqueId());
        id = id == null ? RoomContext.currentRoomId() : id;
        if (create && id != null) {
            RoomManager.Room room = RoomManager.room(id);
            var task = GameDelegation.forPlayer(player.getUniqueId());
            if (room != null && !BombardmentZoneManager.ARCADE_KEY.equals(room.game())
                    && (task == null || !BombardmentZoneManager.ARCADE_KEY.equals(task.game()))) {
                return manager;
            }
        }
        return forRoom(id, create);
    }

    BombardmentZoneManager forCommand(CommandSender sender) {
        String context = RoomContext.currentRoomId();
        if (context != null) {
            return forRoom(context, true);
        }
        if (sender instanceof Player player) {
            return forPlayer(player, false);
        }
        if (rooms.size() == 1) {
            return rooms.all().values().iterator().next();
        }
        return manager;
    }

    private BombardmentZoneManager forRoom(String id, boolean create) {
        if (id != null) {
            if (create && RoomManager.room(id) != null) {
                return rooms.ofKey(id, key -> {
                    BombardmentZoneManager room = new BombardmentZoneManager(this, key);
                    room.reload();
                    return room;
                });
            }
            BombardmentZoneManager room = rooms.peek(id);
            if (room != null) {
                return room;
            }
        }
        return manager;
    }

    void forgetRoom(String id) {
        if (id != null) {
            rooms.remove(id);
        }
    }
}
