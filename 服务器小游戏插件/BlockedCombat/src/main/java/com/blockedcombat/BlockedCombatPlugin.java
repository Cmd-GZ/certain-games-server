package com.blockedcombat;

import com.hub.api.HubAPI;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;

/** 惊天矿工团主插件。 */
public class BlockedCombatPlugin extends JavaPlugin {

    private BlockedCombatManager manager;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        manager = new BlockedCombatManager(this);
        manager.load();

        BlockedCombatCommand command = new BlockedCombatCommand(this);
        PluginCommand bc = getCommand("blockedcombat");
        if (bc != null) {
            bc.setExecutor(command);
            bc.setTabCompleter(command);
        }
        getServer().getPluginManager().registerEvents(new BlockedCombatListener(this), this);
        HubAPI.registerLobbyHandler(player -> manager.leave(player, true));

        getLogger().info("惊天矿工团（BlockedCombat）已启用。");
    }

    @Override
    public void onDisable() {
        if (manager != null) {
            manager.shutdown();
        }
    }

    public BlockedCombatManager getManager() {
        return manager;
    }
}
