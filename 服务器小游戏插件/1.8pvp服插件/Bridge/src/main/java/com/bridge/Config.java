package com.bridge;

import com.bridge.model.Point;
import com.bridge.util.Yaml;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * config.yml 的强类型读取。修改配置后调用 {@link #load()} 即可刷新。
 */
public class Config {

    /** 地图配置模式(/bridge admin setup)里发给管理员的一个道具。 */
    public static final class SetupItem {
        public final String key;
        public final int slot;
        public final Material material;
        public final short data;
        public final String name;
        public final List<String> lore;

        public SetupItem(String key, int slot, Material material, short data, String name, List<String> lore) {
            this.key = key;
            this.slot = slot;
            this.material = material;
            this.data = data;
            this.name = name;
            this.lore = lore;
        }
    }

    private final BridgePlugin plugin;
    private org.bukkit.configuration.file.YamlConfiguration raw;

    /** 以 UTF-8 加载的原始 config.yml(其他模块读 kit.* 等用)。 */
    public org.bukkit.configuration.file.YamlConfiguration raw() {
        return raw;
    }

    public File file() {
        return new File(plugin.getDataFolder(), "config.yml");
    }

    // 大厅
    public String hubWorld;
    public Point hubSpawn;
    public boolean teleportOnJoin;
    public boolean protectLobby;
    /** 大厅内是否允许玩家互相伤害(默认 false=禁止，管理员也不豁免)。 */
    public boolean lobbyPvp;
    public int menuSlot;
    public int teamSlot;
    public int spectateSlot;
    public int leaveSlot;

    // 比赛
    public int countdown;
    public int limitSeconds;
    public int pointsToWin;
    public boolean suddenDeath;
    public boolean allowMidJoin;
    public boolean forceBalance;
    public int disconnectGrace;
    public boolean forfeitWhenAlone;
    public int respawnDelayTicks;
    public int invulnerableTicks;
    public int endingSeconds;
    public int defaultMinY;
    public boolean fireworks;

    // NPC
    public double npcViewDistance;
    public double npcLookRange;
    public boolean fetchSkins;

    // TAB
    public boolean tabEnabled;
    public String tabHeader;
    public String tabFooter;
    public boolean tabShowScores;

    // 计分板
    public boolean boardEnabled;
    public String boardTitle;

    // 地图配置道具(setup.items → 槽位 → 道具定义)
    public final Map<String, SetupItem> setupItems = new LinkedHashMap<String, SetupItem>();

    // 其它
    public int topSize;
    public boolean debug;

    public Config(BridgePlugin plugin) {
        this.plugin = plugin;
        load();
    }

    public void load() {
        // 1.8.8 默认用系统编码读取 YAML，中文会乱码，这里固定 UTF-8
        raw = Yaml.load(file());
        org.bukkit.configuration.file.FileConfiguration config = raw;

        hubWorld = config.getString("lobby.world", "world");
        ConfigurationSection spawnSection = config.getConfigurationSection("lobby.spawn");
        hubSpawn = spawnSection == null ? null : Point.read(spawnSection, hubWorld);
        teleportOnJoin = config.getBoolean("lobby.teleport-on-join", true);
        protectLobby = config.getBoolean("lobby.protect", true);
        lobbyPvp = config.getBoolean("lobby.pvp", false);
        menuSlot = clamp(config.getInt("lobby.items.menu-slot", 0), 0, 8);
        teamSlot = clamp(config.getInt("lobby.items.team-slot", 4), 0, 8);
        spectateSlot = clamp(config.getInt("lobby.items.spectate-slot", 7), 0, 8);
        leaveSlot = clamp(config.getInt("lobby.items.leave-slot", 8), 0, 8);

        countdown = Math.max(3, config.getInt("game.countdown", 30));
        limitSeconds = Math.max(30, config.getInt("game.limit-seconds", 600));
        pointsToWin = Math.max(1, config.getInt("game.points-to-win", 3));
        suddenDeath = config.getBoolean("game.sudden-death", true);
        allowMidJoin = config.getBoolean("game.allow-mid-join", true);
        forceBalance = config.getBoolean("game.force-balance", true);
        disconnectGrace = Math.max(0, config.getInt("game.disconnect-grace", 30));
        forfeitWhenAlone = config.getBoolean("game.forfeit-when-alone", true);
        respawnDelayTicks = Math.max(0, config.getInt("game.respawn-delay-ticks", 10));
        invulnerableTicks = Math.max(0, config.getInt("game.invulnerable-ticks", 60));
        endingSeconds = Math.max(1, config.getInt("game.ending-seconds", 5));
        defaultMinY = config.getInt("game.min-y", 0);
        fireworks = config.getBoolean("game.fireworks", true);

        npcViewDistance = Math.max(8.0, config.getDouble("npc.view-distance", 48.0));
        npcLookRange = Math.max(1.0, config.getDouble("npc.look-range", 8.0));
        fetchSkins = config.getBoolean("npc.fetch-skins", true);

        tabEnabled = config.getBoolean("tab.enabled", true);
        tabHeader = config.getString("tab.header", "&b&l战 桥 &7The Bridge");
        tabFooter = config.getString("tab.footer", "&7在线 &f{online} &8| &7比赛中 &f{playing} &8| &7排队 &f{queued}");
        tabShowScores = config.getBoolean("tab.show-scores", true);

        boardEnabled = config.getBoolean("scoreboard.enabled", true);
        boardTitle = config.getString("scoreboard.title", "&b&l战桥");

        topSize = Math.max(3, Math.min(15, config.getInt("stats.top-size", 10)));
        debug = config.getBoolean("debug", false);

        loadSetupItems();
    }

    /** 读取 setup.items; 配置里缺省的道具仍用内置默认，方便老配置文件升级。 */
    private void loadSetupItems() {
        setupItems.clear();
        for (SetupItem item : defaultSetupItems()) {
            setupItems.put(item.key, item);
        }
        ConfigurationSection section = raw.getConfigurationSection("setup.items");
        if (section == null) {
            return;
        }
        for (String rawKey : section.getKeys(false)) {
            ConfigurationSection node = section.getConfigurationSection(rawKey);
            String key = rawKey.toLowerCase();
            SetupItem base = setupItems.get(key);
            if (node == null || base == null) {
                // 只认内置的 5 个键，旧版本留下的其它键(team-base 等)自动忽略
                continue;
            }
            Material material = material(node.getString("material"), base.material);
            short data = (short) node.getInt("data", base.data);
            int slot = clamp(node.getInt("slot", base.slot), 0, 8);
            String name = node.getString("name", base.name);
            List<String> lore = node.isSet("lore")
                    ? new ArrayList<String>(node.getStringList("lore"))
                    : base.lore;
            setupItems.put(key, new SetupItem(key, slot, material, data, name, lore));
        }
    }

    /** 内置默认配置道具(和 config.yml 里的 setup.items 一致)。 */
    public static List<SetupItem> defaultSetupItems() {
        List<SetupItem> list = new ArrayList<SetupItem>();
        list.add(new SetupItem("waiting-spawn", 0, Material.BEACON, (short) 0, "&b等待出生点",
                lines("&7右键: 在脚下设置等待出生点", "&7也就是开局前玩家站的地方")));
        list.add(new SetupItem("team-menu", 2, Material.WOOL, (short) 14, "&e队伍设置 &7({team})",
                lines("&7右键打开菜单，可选择:", "&7出生点 / 基地保护区 / 传送门", "&7游戏场地 / 保护区", "&7也能切换红队和蓝队")));
        list.add(new SetupItem("wand", 4, Material.BLAZE_ROD, (short) 0, "&e选区工具",
                lines("&7左键 = 点1(你脚下)", "&7右键 = 点2(你脚下)", "&7选好区后在队伍设置菜单里应用")));
        list.add(new SetupItem("save", 6, Material.EMERALD_BLOCK, (short) 0, "&a保存地图",
                lines("&7右键: 保存地图配置", "&7保存后才会写进 arenas.yml")));
        list.add(new SetupItem("exit", 8, Material.BARRIER, (short) 0, "&c退出配置",
                lines("&7右键: 退出配置模式", "&7并原样恢复你的物品栏")));
        return list;
    }

    private static List<String> lines(String... value) {
        List<String> list = new ArrayList<String>();
        for (String line : value) {
            list.add(line);
        }
        return list;
    }

    private static Material material(String name, Material fallback) {
        if (name == null || name.isEmpty()) {
            return fallback;
        }
        Material material = Material.matchMaterial(name);
        return material == null ? fallback : material;
    }

    private static int clamp(int value, int min, int max) {
        return value < min ? min : (value > max ? max : value);
    }
}
