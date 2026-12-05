package com.seatgrab;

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

/** 抢位占座主插件。 */
public final class SeatGrabPlugin extends JavaPlugin {

    private SeatGrabManager manager;
    private final RoomScoped<SeatGrabManager> rooms = new RoomScoped<>(SeatGrabManager.ARCADE_KEY);
    private YamlConfiguration stats;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        stats = PlayerStats.load(SeatGrabManager.ARCADE_KEY, new File(getDataFolder(), "data.yml"));
        manager = new SeatGrabManager(this, null);
        manager.load();

        SeatGrabCommand command = new SeatGrabCommand(this, manager);
        PluginCommand seatgrab = getCommand("seatgrab");
        if (seatgrab != null) {
            seatgrab.setExecutor(command);
            seatgrab.setTabCompleter(command);
        }
        HubAPI.registerLobbyHandler(player -> forPlayer(player, false).leave(player, true));

        getLogger().info("抢位占座（SeatGrab）已启用。");
    }

    @Override
    public void onDisable() {
        if (manager != null) {
            for (SeatGrabManager room : new ArrayList<>(rooms.all().values())) {
                room.shutdown();
            }
            manager.shutdown();
        }
    }

    public SeatGrabManager manager() {
        return manager;
    }

    YamlConfiguration stats() {
        return stats;
    }

    SeatGrabManager forPlayer(Player player, boolean create) {
        String id = RoomContext.roomIdOfPlayer(player.getUniqueId());
        id = id == null ? RoomContext.currentRoomId() : id;
        if (create && id != null) {
            RoomManager.Room room = RoomManager.room(id);
            var task = GameDelegation.forPlayer(player.getUniqueId());
            if (room != null && !SeatGrabManager.ARCADE_KEY.equals(room.game())
                    && (task == null || !SeatGrabManager.ARCADE_KEY.equals(task.game()))) {
                return manager;
            }
        }
        return forRoom(id, create);
    }

    SeatGrabManager forCommand(CommandSender sender) {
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

    private SeatGrabManager forRoom(String id, boolean create) {
        if (id != null) {
            if (create && RoomManager.room(id) != null) {
                return rooms.ofKey(id, key -> {
                    SeatGrabManager room = new SeatGrabManager(this, key);
                    room.reload();
                    return room;
                });
            }
            SeatGrabManager room = rooms.peek(id);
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
