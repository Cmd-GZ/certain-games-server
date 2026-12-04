package com.npcmenu;

import com.npcmenu.data.SkinCache;
import com.npcmenu.data.Storage;
import com.npcmenu.menu.GuiListener;
import com.npcmenu.menu.MenuService;
import com.npcmenu.npc.NpcManager;
import com.npcmenu.npc.NpcRenderer;
import com.npcmenu.npc.SkinFetcher;
import com.npcmenu.npc.ClickInterceptor;
import com.npcmenu.command.MenuCommand;
import com.npcmenu.command.NpcCommand;
import com.npcmenu.util.ChatInput;
import com.npcmenu.util.Msg;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * NpcMenu 主类：发包 NPC + 可编辑菜单。
 */
public final class NpcMenuPlugin extends JavaPlugin {

    private FileConfiguration config;
    private Msg msg;
    private ChatInput chatInput;
    private Storage storage;
    private SkinCache skins;
    private SkinFetcher skinFetcher;
    private NpcRenderer npcRenderer;
    private NpcManager npcManager;
    private MenuService menuService;

    @Override
    public void onEnable() {
        saveDefaultConfig();

        // Velocity / BungeeCord 转服：走插件消息通道（后端没有 /server 这个代理指令）
        try {
            getServer().getMessenger().registerOutgoingPluginChannel(this, com.npcmenu.npc.ActionRunner.PROXY_CHANNEL);
        } catch (Throwable e) {
            getLogger().warning("注册 BungeeCord 插件消息通道失败，转服动作将不可用: " + e.getMessage());
        }

        this.msg = new Msg(this);
        this.storage = new Storage(this);
        this.skins = new SkinCache(this);
        this.chatInput = new ChatInput(this);
        this.skinFetcher = new SkinFetcher(this);
        this.npcRenderer = new NpcRenderer(this);
        this.npcManager = new NpcManager(this);
        this.menuService = new MenuService(this);

        this.storage.loadSkins();
        this.npcManager.load();
        this.menuService.load();

        NpcCommand npcCommand = new NpcCommand(this);
        getCommand("npc").setExecutor(npcCommand);
        getCommand("npc").setTabCompleter(npcCommand);
        MenuCommand menuCommand = new MenuCommand(this);
        getCommand("menu").setExecutor(menuCommand);
        getCommand("menu").setTabCompleter(menuCommand);

        getServer().getPluginManager().registerEvents(chatInput, this);
        getServer().getPluginManager().registerEvents(menuService, this);
        getServer().getPluginManager().registerEvents(new GuiListener(), this);
        getServer().getPluginManager().registerEvents(new PlayerListener(this), this);

        // 可见性与视线跟随
        getServer().getScheduler().runTaskTimer(this, new Runnable() {
            @Override
            public void run() {
                npcRenderer.tick();
            }
        }, 20L, 20L);
        getServer().getScheduler().runTaskTimer(this, new Runnable() {
            @Override
            public void run() {
                npcRenderer.tickLook();
            }
        }, 20L, 2L);

        // 已经在线（reload 场景）的玩家
        for (Player player : Bukkit.getOnlinePlayers()) {
            final Player target = player;
            Bukkit.getScheduler().runTaskLater(this, new Runnable() {
                @Override
                public void run() {
                    ClickInterceptor.inject(NpcMenuPlugin.this, target);
                    npcRenderer.refresh(target);
                }
            }, 20L);
        }

        getLogger().info("NpcMenu 已启用（MC 1.8.8），NPC: " + npcManager.all().size()
                + "，菜单: " + menuService.all().size());
    }

    @Override
    public void onDisable() {
        try {
            getServer().getMessenger().unregisterOutgoingPluginChannel(this);
        } catch (Throwable ignored) {
            // 关服时忽略
        }
        if (npcRenderer != null) {
            for (Player player : Bukkit.getOnlinePlayers()) {
                try {
                    ClickInterceptor.uninject(player);
                } catch (Throwable ignored) {
                    // 关服时忽略
                }
            }
            npcRenderer.clearAll();
        }
        if (storage != null) {
            storage.saveAll();
        }
        getLogger().info("NpcMenu 已关闭。");
    }

    // ------------------------------------------------------------ 数据/重载

    /**
     * 1.8.8 自带的 getConfig() 用 JVM 默认字符集读 config.yml，中文 Windows 上会把中文读成乱码，
     * 因此这里覆盖掉，统一按 UTF-8 读取。
     */
    @Override
    public FileConfiguration getConfig() {
        if (config == null) {
            reloadConfig();
        }
        return config;
    }

    @Override
    public void reloadConfig() {
        config = loadConfigUtf8();
    }

    private FileConfiguration loadConfigUtf8() {
        YamlConfiguration result = new YamlConfiguration();
        File file = new File(getDataFolder(), "config.yml");
        try {
            if (file.exists()) {
                result.loadFromString(Storage.readUtf8(file));
            }
        } catch (Exception e) {
            getLogger().warning("读取 config.yml 失败: " + e.getMessage());
        }
        try {
            InputStream in = getResource("config.yml");
            if (in != null) {
                YamlConfiguration defaults = new YamlConfiguration();
                defaults.loadFromString(streamUtf8(in));
                result.setDefaults(defaults);
            }
        } catch (Exception e) {
            getLogger().warning("读取内置 config.yml 失败: " + e.getMessage());
        }
        return result;
    }

    private static String streamUtf8(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int read;
        while ((read = in.read(buffer)) != -1) {
            out.write(buffer, 0, read);
        }
        in.close();
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    public void loadData() {
        npcManager.load();
        menuService.load();
        skins.load();
    }

    public void reloadAll() {
        reloadConfig();
        msg.reload();
        skinFetcher = new SkinFetcher(this);
        npcManager.load();
        menuService.load();
        skins.load();
        npcRenderer.clearAll();
        npcManager.refreshAll();
        for (Player player : Bukkit.getOnlinePlayers()) {
            ClickInterceptor.inject(this, player);
        }
    }

    public void debug(String message) {
        if (getConfig().getBoolean("settings.debug", false)) {
            getLogger().info("[debug] " + message);
        }
    }

    // ---------------------------------------------------------------- Getters

    public Msg getMsg() {
        return msg;
    }

    public ChatInput getChatInput() {
        return chatInput;
    }

    public Storage getStorage() {
        return storage;
    }

    public SkinCache getSkins() {
        return skins;
    }

    public SkinFetcher getSkinFetcher() {
        return skinFetcher;
    }

    public NpcRenderer getNpcRenderer() {
        return npcRenderer;
    }

    public NpcManager getNpcManager() {
        return npcManager;
    }

    public MenuService getMenuService() {
        return menuService;
    }
}
