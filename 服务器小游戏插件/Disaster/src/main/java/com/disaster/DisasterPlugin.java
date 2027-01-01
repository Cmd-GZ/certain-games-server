package com.disaster;

import com.disaster.util.EntityTag;
import com.hub.api.HubAPI;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;

public final class DisasterPlugin extends JavaPlugin {

    private DisasterManager manager;

    @Override
    public void onEnable() {
        EntityTag.init(this);
        saveDefaultConfig();
        if (!new java.io.File(getDataFolder(), "disasters.yml").exists()) {
            saveResource("disasters.yml", false);
        }
        if (!new java.io.File(getDataFolder(), "arenas.yml").exists()) {
            saveResource("arenas.yml", false);
        }
        manager = new DisasterManager(this);
        manager.load();

        DisasterCommand command = new DisasterCommand(this);
        PluginCommand pluginCommand = getCommand("disaster");
        if (pluginCommand != null) {
            pluginCommand.setExecutor(command);
            pluginCommand.setTabCompleter(command);
        }
        HubAPI.registerLobbyHandler(player -> {
            if (manager != null) {
                manager.leave(player, true);
            }
        });
        getLogger().info("末日降临（Disaster）已启用。");
    }

    @Override
    public void onDisable() {
        if (manager != null) {
            manager.shutdown();
            manager = null;
        }
    }

    public DisasterManager getManager() {
        return manager;
    }
}
