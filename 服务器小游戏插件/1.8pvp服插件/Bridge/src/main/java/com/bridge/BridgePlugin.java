package com.bridge;

import com.bridge.arena.ArenaManager;
import com.bridge.command.BridgeCommand;
import com.bridge.command.SetupService;
import com.bridge.game.GameManager;
import com.bridge.game.Kit;
import com.bridge.game.KitLayouts;
import com.bridge.listener.GameListener;
import com.bridge.listener.LobbyListener;
import com.bridge.listener.PlayerListener;
import com.bridge.listener.WaitingListener;
import com.bridge.lobby.LobbyService;
import com.bridge.npc.NpcManager;
import com.bridge.npc.SkinFetcher;
import com.bridge.stats.StatsStore;
import com.bridge.ui.HubMenu;
import com.bridge.ui.KitEditor;
import com.bridge.ui.MenuListener;
import com.bridge.ui.NameTagService;
import com.bridge.ui.ScoreboardService;
import com.bridge.ui.SpectateMenu;
import com.bridge.ui.TabService;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.util.List;

/**
 * 战桥主类。所有模块都在这里装配。
 */
public class BridgePlugin extends JavaPlugin {

    private Config config;
    private Lang lang;
    private ArenaManager arenas;
    private Kit kit;
    private KitLayouts layouts;
    private LobbyService lobby;
    private GameManager games;
    private StatsStore stats;
    private NpcManager npcs;
    private SkinFetcher skins;
    private ScoreboardService score;
    private TabService tab;
    private NameTagService names;
    private HubMenu menu;
    private SpectateMenu spectate;
    private KitEditor kitEditor;
    private SetupService setup;
    private com.bridge.hook.BedWarsHook bedwars;

    private final java.util.List<BukkitTask> tasks = new java.util.ArrayList<BukkitTask>();

    @Override
    public void onEnable() {
        long start = System.currentTimeMillis();
        copyDefaultConfig();

        config = new Config(this);
        config.load();

        lang = new Lang(this);
        lang.load();

        kit = new Kit(this);
        kit.load();
        getLogger().info("配置检查: 大厅世界=" + config.hubWorld + " | 计分板标题=" + config.boardTitle
                + " | TAB页眉=" + config.tabHeader + " | 搭桥方块=" + kit.blocksDescription()
                + " | 额外方块组=2 | 箭冷却=" + kit.arrowRefillSeconds() + "s | 观战道具槽=" + config.spectateSlot
                + " | 配置道具=" + config.setupItems.size());

        arenas = new ArenaManager(this);
        arenas.load();

        stats = new StatsStore(this);
        stats.load();

        layouts = new KitLayouts(this);
        layouts.load();

        menu = new HubMenu(this);
        spectate = new SpectateMenu(this);
        kitEditor = new KitEditor(this);

        lobby = new LobbyService(this);
        games = new GameManager(this);
        setup = new SetupService(this);
        bedwars = new com.bridge.hook.BedWarsHook(this);
        warnBedWarsCommandWhitelist();

        score = new ScoreboardService(this);
        tab = new TabService(this);
        names = new NameTagService(this);

        skins = new SkinFetcher(this);
        skins.load();

        npcs = new NpcManager(this);
        npcs.load();
        npcs.spawnAll();

        Bukkit.getPluginManager().registerEvents(new LobbyListener(this), this);
        Bukkit.getPluginManager().registerEvents(new WaitingListener(this), this);
        Bukkit.getPluginManager().registerEvents(new GameListener(this), this);
        Bukkit.getPluginManager().registerEvents(new PlayerListener(this), this);
        Bukkit.getPluginManager().registerEvents(new MenuListener(this), this);
        // 放在 LobbyListener 之后注册：同一优先级里后注册的后执行，配置道具能盖住大厅保护
        Bukkit.getPluginManager().registerEvents(setup, this);

        BridgeCommand command = new BridgeCommand(this);
        getCommand("bridge").setExecutor(command);
        getCommand("bridge").setTabCompleter(command);
        if (getCommand("hub") != null) {
            getCommand("hub").setExecutor(command);
            getCommand("hub").setTabCompleter(command);
        }

        startTasks();

        getLogger().info("战桥已启用，耗时 " + (System.currentTimeMillis() - start) + "ms");
        if (!lobby.enabled()) {
            String bedwarsLobby = bedwars.available() ? bedwars.lobbyWorld() : null;
            if (bedwarsLobby != null && bedwarsLobby.equalsIgnoreCase(config.hubWorld)) {
                getLogger().severe("战桥大厅世界 " + config.hubWorld + " 和起床大厅是同一个世界！"
                        + "双大厅必须分世界，请用 /bridge admin setlobby 把战桥大厅设到另一个世界。");
            } else {
                getLogger().warning("大厅世界 " + config.hubWorld + " 未加载，大厅功能不可用"
                        + "（可用 /bridge admin setlobby 设置）。");
            }
        }
    }

    private void startTasks() {
        tasks.add(Bukkit.getScheduler().runTaskTimer(this, new Runnable() {
            @Override
            public void run() {
                try {
                    npcs.tickLook();
                } catch (Throwable t) {
                    debug("NPC 注视任务异常: " + t);
                }
            }
        }, 20L, 2L));

        tasks.add(Bukkit.getScheduler().runTaskTimer(this, new Runnable() {
            @Override
            public void run() {
                try {
                    npcs.tick();
                } catch (Throwable t) {
                    debug("NPC 显示任务异常: " + t);
                }
            }
        }, 20L, 20L));

        tasks.add(Bukkit.getScheduler().runTaskTimer(this, new Runnable() {
            @Override
            public void run() {
                try {
                    games.tick();
                    kit.tickArrows();
                } catch (Throwable t) {
                    debug("比赛任务异常: " + t);
                }
            }
        }, 5L, 5L));

        tasks.add(Bukkit.getScheduler().runTaskTimer(this, new Runnable() {
            @Override
            public void run() {
                try {
                    score.updateAll();
                    tab.updateAll();
                    if (names != null) {
                        names.refresh();
                    }
                } catch (Throwable t) {
                    debug("记分板任务异常: " + t);
                }
            }
        }, 20L, 20L));

        tasks.add(Bukkit.getScheduler().runTaskTimer(this, new Runnable() {
            @Override
            public void run() {
                try {
                    stats.saveIfDirty();
                } catch (Throwable t) {
                    debug("统计保存异常: " + t);
                }
            }
        }, 1200L, 1200L));
    }

    @Override
    public void onDisable() {
        for (BukkitTask task : tasks) {
            task.cancel();
        }
        tasks.clear();
        if (games != null) {
            games.stopAll();
        }
        if (setup != null) {
            setup.shutdown();
        }
        if (npcs != null) {
            npcs.close();
        }
        if (score != null) {
            score.clear();
        }
        if (names != null) {
            names.clearAll();
        }
        if (stats != null) {
            stats.save();
        }
        getLogger().info("战桥已关闭。");
    }

    /** 重载所有可配置模块。 */
    public void reloadAll() {
        config.load();
        lang.load();
        kit.load();
        layouts.load();
        arenas.load();
        stats.load();
        skins.load();
        npcs.load();
        npcs.spawnAll();
        for (org.bukkit.entity.Player player : Bukkit.getOnlinePlayers()) {
            if (games.matchOf(player) == null) {
                if (lobby.isInLobbyWorld(player)) {
                    lobby.giveItems(player);
                    score.apply(player);
                    tab.update(player);
                } else {
                    score.remove(player);
                    tab.reset(player);
                }
            }
        }
        if (names != null) {
            names.refresh();
        }
        getLogger().info("配置已重载。");
    }

    /**
     * 自己复制 config.yml：Bukkit 的 saveDefaultConfig 按系统默认编码(GBK)读 jar 内资源，
     * 会把中文注释读成乱码。这里按字节原样复制，保证 UTF-8 正确。
     */
    private void copyDefaultConfig() {
        java.io.File file = new java.io.File(getDataFolder(), "config.yml");
        if (file.exists()) {
            return;
        }
        if (!getDataFolder().exists() && !getDataFolder().mkdirs()) {
            return;
        }
        java.io.InputStream in = null;
        java.io.OutputStream out = null;
        try {
            in = getResource("config.yml");
            if (in == null) {
                return;
            }
            out = new java.io.FileOutputStream(file);
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) > 0) {
                out.write(buffer, 0, read);
            }
        } catch (java.io.IOException ex) {
            getLogger().warning("释放默认 config.yml 失败: " + ex.getMessage());
        } finally {
            closeQuietly(in);
            closeQuietly(out);
        }
    }

    private void closeQuietly(java.io.Closeable closeable) {
        if (closeable == null) {
            return;
        }
        try {
            closeable.close();
        } catch (java.io.IOException ignored) {
        }
    }

    public void debug(String message) {
        if (config != null && config.debug) {
            getLogger().info("[debug] " + message);
        }
    }

    public Config config() {
        return config;
    }

    public Lang lang() {
        return lang;
    }

    public ArenaManager arenas() {
        return arenas;
    }

    public Kit kit() {
        return kit;
    }

    public KitLayouts layouts() {
        return layouts;
    }

    public KitEditor kitEditor() {
        return kitEditor;
    }

    public LobbyService lobby() {
        return lobby;
    }

    public GameManager games() {
        return games;
    }

    public StatsStore stats() {
        return stats;
    }

    public NpcManager npcs() {
        return npcs;
    }

    public SkinFetcher skins() {
        return skins;
    }

    public ScoreboardService score() {
        return score;
    }

    public TabService tab() {
        return tab;
    }

    public NameTagService names() {
        return names;
    }

    public HubMenu menu() {
        return menu;
    }

    public SpectateMenu spectateMenu() {
        return spectate;
    }

    public SetupService setup() {
        return setup;
    }

    public com.bridge.hook.BedWarsHook bedwars() {
        return bedwars;
    }

    /**
     * BedWars 对局内只允许 allowed-commands 里的命令，否则 /bridge lobby 和 /hub 会被它拦下。
     * 这里只提示，不擅自改别人的配置。
     */
    private void warnBedWarsCommandWhitelist() {
        org.bukkit.plugin.Plugin bedWars = getServer().getPluginManager().getPlugin("BedWars1058");
        if (bedWars == null) {
            return;
        }
        File file = new File(bedWars.getDataFolder(), "config.yml");
        if (!file.isFile()) {
            return;
        }
        try {
            List<String> allowed = YamlConfiguration.loadConfiguration(file).getStringList("allowed-commands");
            if (!allowed.contains("bridge") || !allowed.contains("hub")) {
                getLogger().warning("BedWars1058 的 allowed-commands 缺少 bridge/hub，"
                        + "对局中 /bridge lobby 与 /hub 会被拦截。请把 bridge 和 hub 加入 "
                        + "plugins/BedWars1058/config.yml 的 allowed-commands。");
            }
        } catch (Throwable t) {
            debug("读取 BedWars1058 allowed-commands 失败: " + t);
        }
    }
}
