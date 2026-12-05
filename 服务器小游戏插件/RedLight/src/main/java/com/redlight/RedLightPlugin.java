package com.redlight;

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

/** 一二三木头人主插件。 */
public final class RedLightPlugin extends JavaPlugin {

    private RedLightManager manager;
    private final RoomScoped<RedLightManager> rooms = new RoomScoped<>(RedLightManager.ARCADE_KEY);
    private YamlConfiguration stats;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        stats = PlayerStats.load(RedLightManager.ARCADE_KEY, new File(getDataFolder(), "data.yml"));
        manager = new RedLightManager(this, null);
        manager.load();

        RedLightCommand command = new RedLightCommand(this, manager);
        PluginCommand redlight = getCommand("redlight");
        if (redlight != null) {
            redlight.setExecutor(command);
            redlight.setTabCompleter(command);
        }
        HubAPI.registerLobbyHandler(player -> forPlayer(player, false).leave(player, true));

        getLogger().info("一二三木头人（RedLight）已启用。");
    }

    @Override
    public void onDisable() {
        if (manager != null) {
            for (RedLightManager room : new ArrayList<>(rooms.all().values())) {
                room.shutdown();
            }
            manager.shutdown();
        }
    }

    public RedLightManager manager() {
        return manager;
    }

    YamlConfiguration stats() {
        return stats;
    }

    RedLightManager forPlayer(Player player, boolean create) {
        String id = RoomContext.roomIdOfPlayer(player.getUniqueId());
        id = id == null ? RoomContext.currentRoomId() : id;
        if (create && id != null) {
            RoomManager.Room room = RoomManager.room(id);
            var task = GameDelegation.forPlayer(player.getUniqueId());
            if (room != null && !RedLightManager.ARCADE_KEY.equals(room.game())
                    && (task == null || !RedLightManager.ARCADE_KEY.equals(task.game()))) {
                return manager;
            }
        }
        return forRoom(id, create);
    }

    RedLightManager forCommand(CommandSender sender) {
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

    private RedLightManager forRoom(String id, boolean create) {
        if (id != null) {
            if (create && RoomManager.room(id) != null) {
                return rooms.ofKey(id, key -> {
                    RedLightManager room = new RedLightManager(this, key);
                    room.reload();
                    return room;
                });
            }
            RedLightManager room = rooms.peek(id);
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
