package com.deathswap;

import com.deathswap.command.DeathSwapCommand;
import com.deathswap.game.RoomManager;
import com.deathswap.map.IslandGenerator;
import com.deathswap.menu.MenuListener;
import com.deathswap.stats.Stats;
import com.hub.api.HubAPI;
import com.hub.util.LiveSidebar;
import org.bukkit.NamespacedKey;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;

/** 死亡交换：生存模式定时随机交换位置的小游戏。 */
public final class DeathSwapPlugin extends JavaPlugin {

    private RoomManager rooms;
    private MenuListener menus;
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

        menus = new MenuListener(this);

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

        getLogger().info("死亡交换已启用，世界由房间地图提供。");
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

    public MenuListener menus() {
        return menus;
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

    public void reloadAll() {
        reloadConfig();
        islandGenerator = new IslandGenerator(this);
    }
}
