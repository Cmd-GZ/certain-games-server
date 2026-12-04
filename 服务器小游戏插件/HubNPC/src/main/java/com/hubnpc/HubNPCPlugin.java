package com.hubnpc;

import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;

/** HubNPC：主城可生成、可设皮肤、右键执行指令的 NPC。 */
public final class HubNPCPlugin extends JavaPlugin {

    private NpcManager manager;
    private SkinService skins;

    @Override
    public void onEnable() {
        saveDefaultConfig();

        try {
            skins = new SkinService(this);
        } catch (Throwable t) {
            skins = null;
            getLogger().warning("未加载 SkinsRestorer 皮肤接口：" + t.getMessage());
        }

        manager = new NpcManager(this);
        manager.load();

        // 代理端命令（server 等）走插件消息，发往 Velocity/BungeeCord 的 BungeeCord 通道。
        getServer().getMessenger().registerOutgoingPluginChannel(this, "BungeeCord");

        NpcCommand command = new NpcCommand(this, manager);
        PluginCommand pluginCommand = getCommand("npc");
        if (pluginCommand != null) {
            pluginCommand.setExecutor(command);
            pluginCommand.setTabCompleter(command);
        }

        getServer().getPluginManager().registerEvents(new NpcListener(manager), this);
        manager.reapplyLoaded();
        applyGazeSettings();

        getLogger().info("HubNPC 已启用，共 " + manager.size() + " 个 NPC"
                + (skins != null && skins.available() ? "，已连接 SkinsRestorer。" : "。"));
    }

    /** /npc reload：重读 config.yml 并重新应用朝向设置（不碰 npcs.yml）。 */
    void reloadSettings() {
        reloadConfig();
        applyGazeSettings();
    }

    private void applyGazeSettings() {
        boolean gaze = getConfig().getBoolean("look-at-player.enabled", true);
        double gazeRange = gaze ? getConfig().getDouble("look-at-player.range", 8.0) : 0.0;
        int gazeInterval = getConfig().getInt("look-at-player.interval", 10);
        manager.startGaze(gazeRange, gazeInterval);
    }

    @Override
    public void onDisable() {
        if (manager != null) {
            manager.save();
        }
        getServer().getMessenger().unregisterOutgoingPluginChannel(this, "BungeeCord");
    }

    SkinService skins() {
        return skins;
    }
}
