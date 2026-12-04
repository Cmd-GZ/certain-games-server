package com.deathswap;

import com.deathswap.command.DeathSwapCommand;
import com.deathswap.game.RoomManager;
import com.deathswap.listener.GameListener;
import com.deathswap.map.IslandGenerator;
import com.deathswap.menu.MenuListener;
import com.deathswap.stats.Stats;
import com.hub.api.HubAPI;
import com.hub.util.LiveSidebar;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;

/** 死亡交换：生存模式定时随机交换位置的小游戏。 */
public final class DeathSwapPlugin extends JavaPlugin {

    private RoomManager rooms;
    private LiveSidebar sidebar;
    private Stats stats;
    private IslandGenerator islandGenerator;
    private NamespacedKey itemKey;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        itemKey = new NamespacedKey(this, "menu-item");
        sidebar = new LiveSidebar(this);
        stats = new Stats(this);
        rooms = new RoomManager(this);
        islandGenerator = new IslandGenerator(this);

        Bukkit.getPluginManager().registerEvents(new GameListener(this), this);
        Bukkit.getPluginManager().registerEvents(new MenuListener(this), this);

        PluginCommand command = getCommand("deathswap");
        if (command != null) {
            DeathSwapCommand executor = new DeathSwapCommand(this);
            command.setExecutor(executor);
            command.setTabCompleter(executor);
        }

        HubAPI.registerLobbyHandler(player -> {
            // 掉线重连的玩家登录时主城也会发一次“回主城”：保留席位的那次交给重连流程。
            if (!rooms.resumeAfterLogin(player)) {
                rooms.leaveToLobby(player);
            }
        });

        World world = gameWorld();
        if (world == null) {
            getLogger().warning("找不到游戏世界 " + getConfig().getString("world", "world_ds")
                    + "，房间开局时会失败。请确认 GameWorlds 已托管该世界。");
        } else {
            getLogger().info("死亡交换已启用，游戏世界：" + world.getName());
        }
    }

    @Override
    public void onDisable() {
        if (rooms != null) {
            rooms.shutdown();
        }
        if (stats != null) {
            stats.save();
        }
        if (sidebar != null) {
            sidebar.hideAll();
        }
    }

    public RoomManager rooms() {
        return rooms;
    }

    public LiveSidebar sidebar() {
        return sidebar;
    }

    public Stats stats() {
        return stats;
    }

    public IslandGenerator islandGenerator() {
        return islandGenerator;
    }

    public NamespacedKey itemKey() {
        return itemKey;
    }

    public World gameWorld() {
        String name = getConfig().getString("world", "world_ds");
        return name == null ? null : Bukkit.getWorld(name);
    }

    public void reloadAll() {
        reloadConfig();
        islandGenerator = new IslandGenerator(this);
    }
}
