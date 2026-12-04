package com.luckybedwars;

import com.hub.api.HubAPI;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * 幸运起床战争：参照 LuckyPillar 的最小骨架（Plugin / Manager / Arena / Listener / Command）。
 */
public final class LuckyBedWarsPlugin extends JavaPlugin {

    private LuckyBedWarsManager manager;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        manager = new LuckyBedWarsManager(this);
        manager.load();

        PluginCommand command = getCommand("luckybedwars");
        if (command == null) {
            getLogger().severe("plugin.yml 里没有 luckybedwars 命令，插件无法正常工作。");
        } else {
            LuckyBedWarsCommand executor = new LuckyBedWarsCommand(this, manager);
            command.setExecutor(executor);
            command.setTabCompleter(executor);
        }

        getServer().getPluginManager().registerEvents(new LuckyBedWarsListener(manager), this);
        HubAPI.registerGame(getName(), LuckyBedWarsManager.GAME, "RED_BED", "c");
        HubAPI.registerLobbyHandler(player -> manager.leave(player, true));
        getLogger().info("LuckyBedWars 已启用（" + LuckyBedWarsManager.GAME + "）。");
    }

    @Override
    public void onDisable() {
        if (manager != null) {
            manager.shutdown();
        }
    }

    public LuckyBedWarsManager manager() {
        return manager;
    }
}
