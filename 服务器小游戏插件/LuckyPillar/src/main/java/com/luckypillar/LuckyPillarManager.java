package com.luckypillar;

import com.hub.session.EndReason;

import com.hub.api.GameState;
import com.hub.api.HubAPI;
import com.hub.data.PlayerStats;
import com.hub.util.Chat;
import com.hub.util.LiveSidebar;
import com.hub.util.Top3;
import com.hub.util.StartCountdown;
import com.hub.util.SetupMode;
import com.hub.util.WaitCountdown;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Difficulty;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Creeper;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wither;
import org.bukkit.event.block.Action;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.io.File;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

/**
 * 幸运之柱核心：状态机、开局生成柱阵、世界边境缩圈、天灾调度、结算、播报文案（设计稿 §1、§3、§4、§6）。
 * <p>
 * 一局：等待（公共库 WaitCountdown）→ 开局（清场、按人数生成柱阵、传送、空背包）→ 缩圈期
 * → 终局刷一只凋零 → 结算 8 秒 → 回主城。
 */
public class LuckyPillarManager {

    /** D22：每个场地一个会话（多图游戏）。 */
    private final java.util.Map<String, LuckyPillarSession> sessions = new java.util.LinkedHashMap<>();
    private java.util.UUID pendingWinner;
    private boolean pendingHasWinner;
    private boolean pendingDraw;

    /** 玩家 → 房间键；房间键 → 场地名；每房间一份运行时场地实例（D22）。 */
    private final java.util.Map<UUID, String> playerKey = new java.util.LinkedHashMap<>();
    private final java.util.Map<String, String> keyArena = new java.util.LinkedHashMap<>();
    private final java.util.Map<String, LuckyPillarArena> liveArenas = new java.util.LinkedHashMap<>();

    public String keyOf(UUID id) {
        String k = playerKey.get(id);
        if (k != null) {
            return k;
        }
        String name = playerArena.get(id);
        return name == null ? null : name;
    }

    public String arenaNameOfKey(String key) {
        return keyArena.getOrDefault(key, key);
    }

    /** 该房间的运行时场地实例；首次使用时从配置模板克隆（只抄坐标，不带本局状态）。 */
    public LuckyPillarArena liveArena(String key) {
 if (key == null) {
     // **静默 null 是最难查的 bug**：join() 里 key 还没算出来就调 liveArena
     // 会得到 null → 上层"场不存在"→ 命令返回 true、控制台无日志。
     throw new IllegalStateException("LuckyPillar: liveArena(null) —— 调用点没有先算房间键");
 }
        LuckyPillarArena live = liveArenas.get(key);
        if (live != null) {
            return live;
        }
        LuckyPillarArena tpl = arenas.get(arenaNameOfKey(key));
        if (tpl == null) {
            return null;
        }
        LuckyPillarArena copy;
        var section = plugin.getConfig().getConfigurationSection("arenas." + tpl.getName());
        if (section != null && com.hub.room.RoomManager.room(key) != null) {
            com.hub.room.RoomContext.pushRoom(key);
            try {
                copy = LuckyPillarArena.load(tpl.getName(), section);
            } finally {
                com.hub.room.RoomContext.popRoom();
            }
        } else {
            copy = tpl.copyConfig();
        }
        copy.setRoomKey(key);
        liveArenas.put(key, copy);
        return copy;
    }

    /** 只按场地名找（手上没有玩家的只读路径用；多房间时是模糊的）。 */
    private LuckyPillarArena arenaByName(String arenaName) {
        for (LuckyPillarArena live : liveArenas.values()) {
            if (arenaName.equals(live.getName())) {
                return live;
            }
        }
        return arenas.get(arenaName);
    }

    private LuckyPillarSession ensureSession(String key) {
        LuckyPillarSession s = sessions.get(key);
        if (s == null || s.state().isFinal()) {
            s = new LuckyPillarSession(this, arenaNameOfKey(key));
            sessions.put(key, s);
        }
        return s;
    }


    /** HubCore 里登记的游戏显示名（必须与 plugin.yml 的 minigame.name / HubCore games.name 一致）。 */
    public static final String GAME = "幸运之柱";

    /** 箭雨伤害（设计稿 §11-3：写死在常量里，方便后续调）。 */
    private static final double ARROW_RAIN_DAMAGE = 4.0;
    /** 箭矢在场内存活多少 tick 后强制清理（"命中/落地后消失"的兜底）。 */
    private static final int ARROW_LIFE_TICKS = 200;
    /** 苦力怕雨：从玩家头顶多少格落下（比原来的 8 格高，看得见下落过程）。 */
    private static final int CREEPER_SPAWN_HEIGHT = 20;
    /** 苦力怕落地后离玩家多少格内才点火激活（3D 距离，约 2~3 格）。 */
    private static final double CREEPER_ACTIVATE_RANGE = 4.0;
    /** 苦力怕被激活后的引信（tick）：约 2 秒，够玩家听到「嘶——」再跑开。 */
    private static final int CREEPER_FUSE_TICKS = 40;
    /** 苦力怕从落地算起最多活多久（tick）；一直贴不到玩家就到点清掉，免得圈里越积越多。 */
    private static final int CREEPER_MAX_LIFE_TICKS = 20 * 15;
    /** 分批清场每 tick 检查多少方块（约 9000 → 12 人场 0.5 秒内清完）。 */
    private static final int CLEAR_BUDGET_PER_TICK = 9000;
    /** 结算展示秒数（设计稿 §1）。 */
    private static final int SETTLE_SECONDS = 8;
    /** 等待室道具槽位：8 = 退出床，4 = OP 开始纸（与其它游戏一致）。 */
    private static final int LEAVE_BED_SLOT = 8;
    private static final int START_SLOT = 4;

    private static final Random RANDOM = new Random();

    /** 箭雨开场白（每次随机一句，别太长）。 */
    private static final String[] ARROW_LINES = {
            "&c🏹 箭雨来袭！&7 抬头看天，低头看命——箭可不认人。",
            "&c🏹 天上掉箭了！&7 再站着发呆，你就成刺猬了。",
            "&c🏹 箭雨！&7 这一波免费，运费由你身上的洞来付。",
            "&c🏹 箭雨来了！&7 跑起来——命中率是 100% 的随机。",
    };

    /** 苦力怕雨开场白（每次随机一句）。 */
    private static final String[] CREEPER_LINES = {
            "&c💥 苦力怕雨！&7 它们摔不死，还专挑你脚边炸。",
            "&c💥 天降苦力怕！&7 听见「嘶——」的时候，你只剩两秒。",
            "&c💥 苦力怕雨！&7 一群不请自来的绿色房客，炸完还不赔方块。",
            "&c💥 苦力怕雨来了！&7 它们连方块一起拆，别站在柱顶发呆。",
    };

    private final LuckyPillarPlugin plugin;
    private final LiveSidebar liveSidebar;
    private final Map<String, LuckyPillarArena> arenas = new LinkedHashMap<>();
    private final Map<UUID, String> playerArena = new LinkedHashMap<>();
    private final Map<String, WaitCountdown> waits = new LinkedHashMap<>();
    private final Map<String, MatchTasks> tasks = new LinkedHashMap<>();
    /** 世界名 -> 开赛前的世界边境设置（局末/关服还原）。 */
    private final Map<String, BorderSnapshot> borders = new LinkedHashMap<>();
    /** 世界名 -> 开赛前的难度（局末/关服还原；服务器默认 peaceful 时苦力怕会被直接清掉）。 */
    private final Map<String, Difficulty> difficulties = new LinkedHashMap<>();
    /** 命令/配置模式层"正在编辑的场"（命令里的 center/lobby/save/start/stop 用得上）。 */
    private final Map<UUID, String> editing = new LinkedHashMap<>();

    /** 公共库：OP 建场模式（备份背包/工具/还原）。 */
    private final SetupMode setup;
    /** 等待室"开始游戏"纸的标记（只认本插件发的纸，不误判玩家自己的纸）。 */
    private final NamespacedKey startPaperKey = new NamespacedKey("luckypillar", "start-paper");
    private final Map<UUID, LuckyPillarArena> setupTargets = new LinkedHashMap<>();

    private YamlConfiguration data;
    private BukkitTask voidTask;

    public LuckyPillarManager(LuckyPillarPlugin plugin) {
        this.plugin = plugin;
        this.liveSidebar = new LiveSidebar(plugin);
        this.setup = new SetupMode(plugin, "lp-setup-tool");
    }

    // ---------- 生命周期 ----------

    /** reload：重读 config.yml 的数值项；场地 / 告示牌等结构仍以启动时载入的为准。 */
    public void reload() {
        plugin.reloadConfig();
        configureLoot();
    }

    /** 从 config.yml 读入物品类别权重 + 附魔参数 + 禁用物品（load / reload 共用）。 */
    private void configureLoot() {
        Set<Material> banned = new LinkedHashSet<>();
        for (String raw : plugin.getConfig().getStringList("loot-banned-items")) {
            Material material = raw == null ? null : Material.matchMaterial(raw.trim());
            if (material == null || material.isAir() || !material.isItem()) {
                plugin.getLogger().warning("config.yml 的 loot-banned-items 里有无效物品：" + raw);
                continue;
            }
            banned.add(material);
        }
        LuckyPillarLoot.setBannedMaterials(banned);
        LuckyPillarLoot.configure(
                plugin.getConfig().getDouble("loot-weight-weapon", 25),
                plugin.getConfig().getDouble("loot-weight-tool", 20),
                plugin.getConfig().getDouble("loot-weight-armor", 10),
                plugin.getConfig().getDouble("loot-weight-block", 25),
                plugin.getConfig().getDouble("loot-weight-food", 10),
                plugin.getConfig().getDouble("loot-weight-spawn-egg", 5),
                plugin.getConfig().getDouble("loot-weight-other", 20),
                plugin.getConfig().getDouble("loot-enchant-chance", 0.35),
                plugin.getConfig().getInt("loot-enchant-max-level", 1));
    }

    public void load() {
        startCountdown();
        ConfigurationSection sec = plugin.getConfig().getConfigurationSection("arenas");
        if (sec != null) {
            for (String name : sec.getKeys(false)) {
                LuckyPillarArena a = LuckyPillarArena.load(name, sec.getConfigurationSection(name));
                arenas.put(name, a);
                if (!a.isReady()) {
                    plugin.getLogger().warning("场地 " + name + " 还没配好（缺 center / lobby 或世界未加载）。");
                }
            }
        }
        // 玩家记录（唯一文件 players.yml，命名空间 luckypillar）
        data = PlayerStats.load("luckypillar", new File(plugin.getDataFolder(), "data.yml"));
        configureLoot();
        plugin.getLogger().info("幸运之柱已加载：场地 " + arenas.size() + " 个，物品池 " + LuckyPillarLoot.poolSize()
                + " 件（其中低价值 " + LuckyPillarLoot.lowValueCount() + " 件，权重 1/4；"
                + "武器/工具/装备 " + LuckyPillarLoot.gearCount() + " 件；类别权重 "
                + LuckyPillarLoot.weightSummary()
                + "；附魔率 " + Math.round(LuckyPillarLoot.enchantChance() * 100) + "%，附魔上限 "
                + LuckyPillarLoot.enchantMaxLevel() + " 级；已禁用 "
                + LuckyPillarLoot.bannedMaterials().size() + " 种物品）。");

        // 启动后把已有场地上报给 HubCore 中央菜单（延迟等 HubCore 就绪）
        Bukkit.getScheduler().runTaskLater(plugin, this::reportAllArenas, 40L);
        startVoidTask();
    }

    /** 关服：取消所有任务、还原边境、清场、落盘。 */
    public void shutdown() {
        liveSidebar.hideAll();
        if (startCountdown != null) {
            startCountdown.cancelAll();
        }
        if (voidTask != null) {
            voidTask.cancel();
            voidTask = null;
        }
        for (LuckyPillarArena a : arenas.values()) {
            if (a.getState() == LuckyPillarArena.State.WAITING) {
                continue;
            }
            stopLootBar(a);
            a.setPendingDisasterCreeper(null);
            a.setDisasterCountdownLeft(0);
            MatchTasks t = tasks.get(a.getName());
            if (t != null) {
                t.cancelAll();
            }
            broadcast(a, "&c服务器关闭，本局终止。");
            // 关服等不到分批清场，直接同步清完（不留残留方块）
            a.clearAllNow();
            a.setClean(true);
            restoreBorder(a);
            restoreDifficulty(a);
        }
        for (UUID id : new ArrayList<>(playerArena.keySet())) {
            Player p = Bukkit.getPlayer(id);
            if (p != null && p.isOnline()) {
                p.setGameMode(GameMode.SURVIVAL);
            }
            HubAPI.clearGame(id);
        }
        playerArena.clear();
        editing.clear();
        for (LuckyPillarArena a : arenas.values()) {
            a.getPlayers().clear();
            a.getEliminated().clear();
            a.getElimOrder().clear();
            a.getOutSince().clear();
            a.setState(LuckyPillarArena.State.WAITING);
        }
        saveAll();
    }

    /**
     * 声明地盘（{@code docs/框架不变量.md} 的 I2）：圆形场地转成外接 AABB。
     * 只在内存里读字段，不碰配置；还没建场的场地会被 {@code Regions} 静默跳过。
     */
    public void publishRegions() {
        com.hub.region.Regions.begin("luckypillar");
        arenas.forEach((name, a) -> {
            // 幸运之柱的场地半径是「按人数动态算」的（ring-radius: 0 = 自动，clamp 5~32），
            // 静态配置里没有固定值。地盘声明要保守：拿不到就按上限 32 声明（宁可偏大）。
            double r = a.getRadius() > 0 ? a.getRadius() : 32;
            com.hub.region.Regions.disc("luckypillar", name, a.getCenter(), r,
                    com.hub.region.Regions.DEFAULT_DISC_HEIGHT);
        });
    }

    public void saveAll() {
        publishRegions();   // 场地可能刚被改过，重新声明（I2）
        ConfigurationSection sec = com.hub.world.Worlds.getOrCreate(plugin.getConfig(), "arenas");
        for (Map.Entry<String, LuckyPillarArena> e : arenas.entrySet()) {
            e.getValue().save(com.hub.world.Worlds.getOrCreate(sec, e.getKey()));
        }
        plugin.saveConfig();
        saveData();
        reportAllArenas();
    }

    /**
     * 把当前所有场地上报给 HubCore 中央菜单。
     * <p>必须跟着"配置落盘"一起做（create / setup 保存 / remove / rename），
     * 否则运行中新建的场在中央菜单里根本不存在（点进去一块羊毛都没有）。
     */
    private void reportAllArenas() {
        if (!plugin.isEnabled()) {
            return;
        }
        for (LuckyPillarArena a : arenas.values()) {
            reportArena(a);
        }
    }

    private void reportArena(LuckyPillarArena a) {
        boolean playing = a.getState() != LuckyPillarArena.State.WAITING;
        String extra = null;
        if (playing) {
            extra = a.isFinalPhase() ? "终局 · " + a.getPlayers().size() + " 人" : "缩圈中 · " + a.getPlayers().size() + " 人";
        }
        HubAPI.setArena(GAME, a.getName(),
                playing ? GameState.PLAYING : GameState.WAITING, a.getPlayers().size(), extra);
        HubAPI.setArenaSpectator(GAME, a.getName(), a.getCenter());
    }

    // ---------- 场地增删改 ----------

    public LuckyPillarArena getArena(String name) {
        return arenas.get(name);
    }

    public Map<String, LuckyPillarArena> getArenas() {
        return arenas;
    }

    public boolean createArena(String name) {
        if (!validName(name) || arenas.containsKey(name)) {
            return false;
        }
        arenas.put(name, new LuckyPillarArena(name));
        saveAll();
        return true;
    }

    public boolean removeArena(String name) {
        LuckyPillarArena a = arenas.get(name);
        if (a == null) {
            return false;
        }
        if (a.getState() != LuckyPillarArena.State.WAITING || !a.getPlayers().isEmpty() || !a.getEliminated().isEmpty()) {
            return false;
        }
        arenas.remove(name);
        WaitCountdown w = waits.remove(name);
        if (w != null) {
            w.cancel();
        }
        plugin.getConfig().set("arenas." + name, null);
        plugin.saveConfig();
        HubAPI.removeArena(GAME, name);
        return true;
    }

    public boolean renameArena(String oldName, String newName) {
        if (oldName == null || oldName.equals(newName) || !validName(newName) || arenas.containsKey(newName)) {
            return false;
        }
        LuckyPillarArena a = arenas.get(oldName);
        if (a == null || a.getState() != LuckyPillarArena.State.WAITING) {
            return false;
        }
        arenas.remove(oldName);
        a.setName(newName);
        arenas.put(newName, a);
        for (Map.Entry<UUID, String> e : playerArena.entrySet()) {
            if (e.getValue().equals(oldName)) {
                e.setValue(newName);
            }
        }
        for (Map.Entry<UUID, String> e : editing.entrySet()) {
            if (e.getValue().equals(oldName)) {
                e.setValue(newName);
            }
        }
        WaitCountdown wt = waits.remove(oldName);
        if (wt != null) {
            waits.put(newName, wt);
        }
        MatchTasks t = tasks.remove(oldName);
        if (t != null) {
            t.cancelAll();
        }
        saveAll();
        HubAPI.removeArena(GAME, oldName);
        reportArena(a);
        return true;
    }

    /** 场地名校验：1~20 字符，仅中英文/数字/下划线/短横线（与其它插件一致）。 */
    public static boolean validName(String name) {
        if (name == null || name.isEmpty() || name.length() > 20) {
            return false;
        }
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (!Character.isLetterOrDigit(c) && c != '_' && c != '-') {
                return false;
            }
        }
        return true;
    }

    // ---------- 玩家会话 ----------

    public String arenaOf(UUID id) {
        return playerArena.get(id);
    }

    public LuckyPillarArena activeArenaOf(UUID id) {
        String name = playerArena.get(id);
        return name == null ? null : arenas.get(name);
    }

    public void setEditing(Player p, String arenaName) {
        if (arenaName == null) {
            editing.remove(p.getUniqueId());
        } else {
            editing.put(p.getUniqueId(), arenaName);
        }
    }

    public String editingArena(Player p) {
        return editing.get(p.getUniqueId());
    }

    public boolean join(Player p, String arenaName) {
        LuckyPillarArena a = arenas.get(arenaName);   // 模板：坐标来自配置
        if (a == null) {
            msg(p, "&c场 &e" + arenaName + "&c 不存在。");
            return false;
        }
        UUID id = p.getUniqueId();
        if (playerArena.containsKey(id)) {
            msg(p, "&c你已在其他场。");
            return false;
        }
        String key = com.hub.room.RoomContext.roomKeyFor(p, "luckypillar", arenaName);
        keyArena.put(key, arenaName);
        a = liveArena(key);
        if (a.getState() != LuckyPillarArena.State.WAITING) {
            msg(p, "&c该场正在游戏中，等下一局吧。");
            return false;
        }
        if (!a.isReady()) {
            msg(p, "&c该场未配置完成（需要 center 与 lobby 两个点）。");
            return false;
        }
        int max = plugin.getConfig().getInt("max-players", 12);
        if (a.getPlayers().size() >= max) {
            msg(p, "&c人数已满（&e" + max + "&c）。");
            return false;
        }
        LuckyPillarSession sess = ensureSession(key);
        if (!sess.join(p)) {
            if (sess.players().isEmpty()) {
                sessions.remove(key);
            }
            playerKey.remove(id);
            return false;
        }
        playerArena.put(id, arenaName);
        playerKey.put(id, key);
        a.getPlayers().add(id);
        a.recordJoin(id);   // D21：记加入 tick + 随机名次
        resetPlayer(p);
        Location lobby = a.getLobby() != null ? a.getLobby() : a.getCenter();
        p.teleport(lobby);
        HubAPI.setGame(id, GAME);
        giveLeaveBed(p);
        wait(a).giveReadyItem(p);
        if (canAdmin(p)) {
            giveStartPaper(p);
        }
        msg(p, "&a你已加入 &e" + arenaName + "&a，等待开局…");
        broadcast(a, "&e" + p.getName() + "&f 加入了（&e" + a.getPlayers().size() + "&f 人）");
        HubAPI.announceJoin(plugin.getName(), p.getName(), a.getName());
        wait(a).update();
        reportArena(a);
        return true;
    }

    public void leave(Player p) {
        leave(p, false);
    }

    /**
     * 离开场地。{@code silent=true} 用于主城"复原大厅状态"的回调：玩家本来就不在场中时
     * 直接返回，不打任何提示（否则每个注册 lobby handler 的游戏插件都会各喊一句）。
     */
    public void leave(Player p, boolean silent) {
        UUID id = p.getUniqueId();
        String name = playerArena.remove(id);
        // I1：从该场地的会话上摘掉自己（漏了会让玩家卡在"已在等待中"）
        if (name != null) {
            LuckyPillarSession sess = sessions.get(name);
            if (sess != null && !sess.state().isFinal()) {
                sess.leave(p);
            }
        }
        if (name == null) {
            if (!silent) {
                msg(p, "&c你不在任何场中。");
            }
            return;
        }
        LuckyPillarArena a = arenas.get(name);
        if (a != null) {
            hideLootBar(a, p);
            boolean wasAlive = a.getPlayers().remove(id);
            a.getEliminated().remove(id);
            a.getElimOrder().remove(id);
            a.getOutSince().remove(id);
            HubAPI.clearGame(id);
            if (a.getState() == LuckyPillarArena.State.RUNNING) {
                broadcast(a, "&e" + p.getName() + "&f 离开了（剩 &e" + a.getPlayers().size() + "&f 人）");
                if (wasAlive) {
                    afterEliminate(a);
                }
            }
            reportArena(a);
        }
        sendHome(p);
        if (!silent) {
            msg(p, "&7你已离开。");
        }
        if (a != null && a.getState() == LuckyPillarArena.State.WAITING) {
            wait(a).update();
        }
    }

    /** 掉线：视为淘汰（设计稿 §6）。 */
    public void handleQuit(Player p) {
        UUID id = p.getUniqueId();
        String name = playerArena.remove(id);
        if (name == null) {
            return;
        }
        LuckyPillarArena a = arenas.get(name);
        if (a == null) {
            return;
        }
        hideLootBar(a, p);
        boolean wasAlive = a.getPlayers().contains(id);
        a.getPlayers().remove(id);
        a.getEliminated().remove(id);
        a.getOutSince().remove(id);
        HubAPI.clearGame(id);
        if (a.getState() == LuckyPillarArena.State.RUNNING) {
            if (wasAlive) {
                a.getElimOrder().add(id); // 掉线算一次淘汰（排在最后），保证冠亚季军名次不乱
                broadcast(a, "&c" + p.getName() + " &f掉线，视为淘汰。");
                afterEliminate(a);
            }
        }
        reportArena(a);
    }

    /** 重连/进服：不在场里却还留在对局世界 → 送回主城（设计稿 §6）。 */
    public void handleJoin(Player p) {
        if (p == null || !p.isOnline()) {
            return;
        }
        if (playerArena.containsKey(p.getUniqueId())) {
            return;
        }
        if (p.getGameMode() == GameMode.SPECTATOR) {
            p.setGameMode(GameMode.SURVIVAL);
        }
        World w = p.getWorld();
        if (w != null && isArenaWorld(w)) {
            HubAPI.teleportToLobby(p);
            plugin.getLogger().info("玩家 " + p.getName() + " 不在对局中但位于幸运之柱世界，已送回主城。");
        }
    }

    /** 该世界是否被某个场地占用（用于事件拦截的"本世界"判定）。 */
    public boolean isArenaWorld(World w) {
        if (w == null) {
            return false;
        }
        for (LuckyPillarArena a : arenas.values()) {
            if (w.equals(a.getWorld())) {
                return true;
            }
        }
        return false;
    }

    /** 该世界里正在进行的对局（爆炸拦截用；没有则 null）。 */
    public LuckyPillarArena runningArenaIn(World w) {
        if (w == null) {
            return null;
        }
        for (LuckyPillarArena a : arenas.values()) {
            if (a.getState() == LuckyPillarArena.State.RUNNING && w.equals(a.getWorld())) {
                return a;
            }
        }
        return null;
    }

    // ---------- 开局 ----------

    public boolean start(Player op, String arenaName) {
        // **房间实例优先**（D22）：控制台开局时 op==null，不能靠 keyOf，
        // 而且玩家是记在 liveArena 那份上的；用模板那份会"永远 0 人"。
        LuckyPillarArena a = liveArenaInRoom(arenaName);
        if (a == null) {
            msg(op, "&c场不存在。");
            return false;
        }
        if (a.getState() != LuckyPillarArena.State.WAITING) {
            msg(op, "&c该场正在游戏中。");
            return false;
        }
        int min = plugin.getConfig().getInt("min-players", 2);
        List<Player> online = onlinePlayers(a);
        if (online.size() < min) {
            msg(op, "&c人数不足（至少 &e" + min + "&c 人，当前 &e" + online.size() + "&c）。");
            return false;
        }
        if (startMatch(a, online)) {
            if (op != null) {
                msg(op, "&a已开局 &e" + a.getName() + "&a（&e" + online.size() + "&a 人）。");
            }
            return true;
        }
        return false;
    }

    /** 无权限校验的开局（等待倒计时 / 命令 / 开始道具都走这里）。 */
    private StartCountdown startCountdown;

    private StartCountdown startCountdown() {
        if (startCountdown == null) {
            startCountdown = new StartCountdown(plugin);
        }
        return startCountdown;
    }

    public boolean startMatch(LuckyPillarArena a, List<Player> online) {
        if (!a.isReady()) {
            plugin.getLogger().warning("无法开局：" + a.getName() + " 缺 center / lobby 或世界未加载。");
            return false;
        }
        if (a.getState() != LuckyPillarArena.State.WAITING) {
            plugin.getLogger().info("忽略开局请求：" + a.getName() + " 状态是 " + a.getState() + "。");
            return false;
        }
        MatchTasks t = tasksFor(a);
        t.cancelAll();
        cancelWait(a);

        // 上一局残留（崩溃/异常退出）兜底：状态不是"已清空"就同步清一遍
        if (!a.isClean()) {
            a.clearAllNow();
            a.setClean(true);
        }

        long gen = a.nextMatch();
        a.getPlayers().clear();
        a.getEliminated().clear();
        a.getElimOrder().clear();
        a.getOutSince().clear();
        for (Player p : online) {
            a.getPlayers().add(p.getUniqueId());
        }

        int n = online.size();
        int depth = plugin.getConfig().getInt("pillar-depth", 10);
        double spacing = plugin.getConfig().getDouble("pillar-spacing", 16);
        double fixed = plugin.getConfig().getDouble("ring-radius", 0);
        double startGap = Math.max(0.0, plugin.getConfig().getDouble("shrink-start-gap", 8));
        int pillars = a.generate(n, depth, spacing, fixed, startGap);
        a.setClean(false);

        double seconds = plugin.getConfig().getDouble("shrink-total-seconds", 0);
        if (seconds <= 0) {
            seconds = 45 + 10.0 * n;
        }
        final double totalSeconds = seconds;
        int delaySeconds = Math.max(0, plugin.getConfig().getInt("shrink-delay-seconds", 15));
        double targetRadius = plugin.getConfig().getDouble("shrink-target-radius", 2);
        a.setState(LuckyPillarArena.State.RUNNING);
        // I5：场地进入 RUNNING 时**把会话也推进到 RUNNING**。
        // 以前没人调 session.start() → 会话永远停在 WAITING，end() 会跳过 ENDING 阶段，
        // doctor 里也一直显示 [WAITING]（2026-11-05 审计发现，7 个游戏都有这个问题）。
        {
            var sess = sessions.get(a.roomKey());
            if (sess != null && sess.state() == com.hub.session.SessionState.WAITING) {
                sess.start();
            }
        }

        // 传送：一人一根柱顶（柱数 = 开局人数，不多不少）
        List<Location> tops = a.getPillarTops();
        for (int i = 0; i < online.size(); i++) {
            Player p = online.get(i);
            resetPlayer(p);
            if (!tops.isEmpty()) {
                // 传送时就先把朝向摆向圆心，倒计时里的锁视角是逐 tick 保持这个方向
                Location top = tops.get(Math.min(i, tops.size() - 1)).clone();
                aimLocation(top, a.getCenter());
                p.teleport(top);
            }
            HubAPI.setPlaying(p.getUniqueId(), GAME);
        }

        applyBorder(a);
        applyCombatDifficulty(a);
        reportArena(a);

        plugin.getLogger().info("开局：" + a.getName() + "（" + n + " 人，" + pillars + " 根柱，环半径 "
                + String.format("%.1f", a.getStartRadius() - startGap) + "，圈半径 "
                + String.format("%.1f", a.getStartRadius()) + "，" + delaySeconds + "s 后缩圈 "
                + (int) seconds + "s）");

        broadcast(a, "&6&l========== 幸运之柱 ==========");
        broadcast(a, "&e" + n + "&f 人，&e" + pillars + "&f 根哭泣黑曜石柱，间距 &e"
                + (int) spacing + "&f 格——跳不过去。");
        broadcast(a, "&f本局地板：&e" + a.getFloorType().label + "&f（铺在柱底、一直盖到每根柱子底）。");
        broadcast(a, "&f空手开局：每 &e" + plugin.getConfig().getInt("loot-interval", 2)
                + "&f 秒每人一件随机物品，类别概率 &b" + LuckyPillarLoot.weightSummary()
                + "&f（武器/工具/装备可能带低阶附魔）。");
        if (delaySeconds > 0) {
            broadcast(a, "&c世界边境将在 &e" + delaySeconds + "&c 秒后开始收缩，&f圈外会持续扣血，掉下去即淘汰。");
        } else {
            broadcast(a, "&c世界边境开始收缩，&f圈外会持续扣血，掉下去即淘汰。");
        }
        // 柱顶就位后才开始倒计时：倒计时期间锁视角看圆心，倒计时结束才真正开跑（出物品/缩圈/天灾）
        startLookLock(a, gen);
        List<UUID> ids = online.stream().map(Player::getUniqueId).toList();
        if (!startCountdown().begin(a.getName(), ids,
                () -> beginRound(a, gen, delaySeconds, totalSeconds, targetRadius))) {
            beginRound(a, gen, delaySeconds, totalSeconds, targetRadius);
        }
        return true;
    }

    /**
     * 倒计时结束（或未启用倒计时）：放开视角，开始缩圈计时与局内任务。
     * <p>倒计时期间玩家已站在柱顶、视角被锁向圆心；这里只负责"真正开跑"。
     */
    private void beginRound(LuckyPillarArena a, long gen, int delaySeconds, double seconds, double targetRadius) {
        if (a.getMatch() != gen || a.getState() != LuckyPillarArena.State.RUNNING) {
            return;
        }
        cancelLook(a);
        a.beginShrink(System.currentTimeMillis(), delaySeconds * 1000L, (long) (seconds * 1000L), targetRadius);
        startTasks(a, gen);
        titleToAll(onlinePlayers(a), "&5&l幸运之柱", "&7空手开局 · 每 2 秒一件幸运物品", 2);
    }

    /** 开局倒计时期间：每 tick 把在场玩家的视角掰向圆心（柱子围成的中心）。 */
    private void startLookLock(LuckyPillarArena a, long gen) {
        MatchTasks t = tasksFor(a);
        cancelLook(t);
        Location target = a.getCenter();
        if (target == null) {
            return;
        }
        t.look = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (a.getMatch() != gen || a.getState() != LuckyPillarArena.State.RUNNING) {
                cancelLook(t);
                return;
            }
            for (UUID id : new ArrayList<>(a.getPlayers())) {
                Player p = Bukkit.getPlayer(id);
                if (p != null && p.isOnline()) {
                    lookAtCenter(p, target);
                }
            }
        }, 1L, 1L);
    }

    private void cancelLook(LuckyPillarArena a) {
        MatchTasks t = tasks.get(a.getName());
        if (t != null) {
            cancelLook(t);
        }
    }

    private void cancelLook(MatchTasks t) {
        if (t.look != null) {
            t.look.cancel();
            t.look = null;
        }
    }

    /** 把坐标点的 yaw/pitch 摆向 target（按站立时眼睛高度 ≈ 脚 + 1.62 格算）。 */
    private void aimLocation(Location from, Location target) {
        if (from == null || target == null || target.getWorld() == null) {
            return;
        }
        double eyeY = from.getY() + 1.62;
        double dx = target.getX() - from.getX();
        double dy = target.getY() - eyeY;
        double dz = target.getZ() - from.getZ();
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        if (horizontal < 0.01 && Math.abs(dy) < 0.01) {
            return;
        }
        from.setYaw((float) Math.toDegrees(Math.atan2(-dx, dz)));
        from.setPitch((float) Math.toDegrees(-Math.atan2(dy, horizontal)));
    }

    /** 把玩家视线转向 target（用眼睛位置到目标的方向算 yaw/pitch）。 */
    private void lookAtCenter(Player p, Location target) {
        if (target == null || target.getWorld() == null || !p.getWorld().equals(target.getWorld())) {
            return;
        }
        Location eye = p.getEyeLocation();
        double dx = target.getX() - eye.getX();
        double dy = target.getY() - eye.getY();
        double dz = target.getZ() - eye.getZ();
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        if (horizontal < 0.01 && Math.abs(dy) < 0.01) {
            return;
        }
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        float pitch = (float) Math.toDegrees(-Math.atan2(dy, horizontal));
        p.setRotation(yaw, pitch);
    }

    /** OP 强制停止（不结算冠军）。 */
    public boolean stop(Player op, String arenaName) {
        LuckyPillarArena a = arenas.get(arenaName);
        if (a == null) {
            msg(op, "&c场不存在。");
            return false;
        }
        if (a.getState() == LuckyPillarArena.State.WAITING) {
            msg(op, "&c该场没有正在进行的对局。");
            return false;
        }
        MatchTasks t = tasksFor(a);
        stopLootBar(a);
        a.setPendingDisasterCreeper(null);
        a.setDisasterCountdownLeft(0);
        t.cancelAll();
        if (startCountdown != null) {
            startCountdown.cancel(a.getName());
        }
        broadcast(a, "&c本局已被管理员终止。");
        restoreBorder(a);
        restoreDifficulty(a);
        finish(a, a.getMatch());
        // finish() 里会起分批清场；管理员停止要立刻清完，先把那个任务撤掉
        if (t.clear != null) {
            t.clear.cancel();
            t.clear = null;
        }
        a.clearAllNow();
        a.setClean(true);
        plugin.getLogger().info("管理员 " + (op == null ? "控制台" : op.getName())
                + " 终止了 " + a.getName() + " 的对局。");
        return true;
    }

    // ---------- 各种任务 ----------

    private void startTasks(LuckyPillarArena a, long gen) {
        MatchTasks t = tasksFor(a);
        int loot = Math.max(1, plugin.getConfig().getInt("loot-interval", 2));
        a.setNextLootMs(System.currentTimeMillis() + loot * 1000L);
        t.loot = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!guarded(a, gen)) {
                t.cancelGameplay();
                return;
            }
            // 先重置计时再发物品：Boss 条从满格重新开始，和下一次物品对齐
            a.setNextLootMs(System.currentTimeMillis() + loot * 1000L);
            for (UUID id : new ArrayList<>(a.getPlayers())) {
                Player p = Bukkit.getPlayer(id);
                if (p != null && p.isOnline()) {
                    giveLoot(p);
                }
            }
        }, loot * 20L, loot * 20L);

        if (plugin.getConfig().getBoolean("loot-bossbar", true)) {
            startLootBar(a, gen, loot);
        } else {
            stopLootBar(a);
        }

        int disaster = Math.max(5, plugin.getConfig().getInt("disaster-interval", 22));
        int countdown = Math.max(0, plugin.getConfig().getInt("disaster-countdown-seconds", 5));
        // 倒计时必须比事件间隔短，否则第一波会在开局瞬间就报警
        final int warnSeconds = Math.min(countdown, disaster - 1);
        long firstWarn = Math.max(0, disaster - warnSeconds) * 20L;
        t.disaster = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!guarded(a, gen)) {
                t.cancelGameplay();
                return;
            }
            beginDisasterCountdown(a, gen, warnSeconds);
        }, firstWarn, disaster * 20L);

        t.second = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!guarded(a, gen)) {
                t.cancelGameplay();
                return;
            }
            onSecond(a, gen);
        }, 20L, 20L);

        startVoidTask();
    }

    /** 创建并显示「下次物品」Boss 条；进度条从 1（刚计时）走到 0（马上发物品）。 */
    private void startLootBar(LuckyPillarArena a, long gen, int lootSeconds) {
        stopLootBar(a); // 清掉上一局可能残留的条
        MatchTasks t = tasksFor(a);
        t.lootBar = BossBar.bossBar(Chat.color("&e🎁 下次物品 &f" + lootSeconds + ".0s"),
                1.0f, BossBar.Color.GREEN, BossBar.Overlay.PROGRESS);
        t.lootBarTitle = null;
        showLootBar(a);
        t.bossBar = Bukkit.getScheduler().runTaskTimer(plugin,
                () -> updateLootBar(a, gen, lootSeconds), 1L, 1L);
    }

    private void updateLootBar(LuckyPillarArena a, long gen, int lootSeconds) {
        if (!guarded(a, gen)) {
            return; // endMatch / finish 会负责取消任务并隐藏
        }
        MatchTasks t = tasks.get(a.getName());
        if (t == null || t.lootBar == null) {
            return;
        }
        long intervalMs = Math.max(1L, lootSeconds * 1000L);
        long remaining = Math.max(0L, a.getNextLootMs() - System.currentTimeMillis());
        float progress = (float) Math.max(0.0, Math.min(1.0, remaining / (double) intervalMs));
        t.lootBar.progress(progress);
        BossBar.Color color = progress > 0.5f ? BossBar.Color.GREEN
                : progress > 0.2f ? BossBar.Color.YELLOW : BossBar.Color.RED;
        if (t.lootBar.color() != color) {
            t.lootBar.color(color);
        }
        String title = lootBarTitle(a, remaining);
        if (!title.equals(t.lootBarTitle)) {
            t.lootBar.name(Chat.color(title));
            t.lootBarTitle = title;
        }
    }

    /** Boss 条文案：平时只显示下次物品；天灾倒计时期间把天灾剩余秒数也塞进去（不改进度条含义）。 */
    private String lootBarTitle(LuckyPillarArena a, long remainingMs) {
        String seconds = String.format(Locale.ROOT, "%.1fs", remainingMs / 1000.0);
        int eventLeft = a.getDisasterCountdownLeft();
        if (eventLeft <= 0) {
            return "&e🎁 下次物品 &f" + seconds;
        }
        // 倒计时期间标题会变长，缩短成「⚠ 苦力怕雨 5s | 🎁 1.2s」，避免后半截被裁掉
        String type = Boolean.TRUE.equals(a.getPendingDisasterCreeper()) ? "苦力怕雨" : "箭雨";
        return "&c⚠ " + type + " &f" + eventLeft + "s &8| &e🎁 &f" + seconds;
    }

    /** 把 Boss 条显示给存活玩家（已淘汰的旁观者隐藏）。 */
    private void showLootBar(LuckyPillarArena a) {
        MatchTasks t = tasks.get(a.getName());
        if (t == null || t.lootBar == null) {
            return;
        }
        for (UUID id : new ArrayList<>(a.getPlayers())) {
            Player p = Bukkit.getPlayer(id);
            if (p != null && p.isOnline()) {
                p.showBossBar(t.lootBar);
            }
        }
        for (UUID id : new ArrayList<>(a.getEliminated())) {
            Player p = Bukkit.getPlayer(id);
            if (p != null && p.isOnline()) {
                p.hideBossBar(t.lootBar);
            }
        }
    }

    private void hideLootBar(LuckyPillarArena a, Player p) {
        MatchTasks t = tasks.get(a.getName());
        if (t != null && t.lootBar != null && p != null) {
            p.hideBossBar(t.lootBar);
        }
    }

    /** 停掉并隐藏本场的 Boss 条（结算 / 停止 / 关服）。 */
    private void stopLootBar(LuckyPillarArena a) {
        MatchTasks t = tasks.get(a.getName());
        if (t == null) {
            return;
        }
        if (t.bossBar != null) {
            t.bossBar.cancel();
            t.bossBar = null;
        }
        if (t.lootBar != null) {
            for (UUID id : new ArrayList<>(a.getPlayers())) {
                Player p = Bukkit.getPlayer(id);
                if (p != null && p.isOnline()) {
                    p.hideBossBar(t.lootBar);
                }
            }
            for (UUID id : new ArrayList<>(a.getEliminated())) {
                Player p = Bukkit.getPlayer(id);
                if (p != null && p.isOnline()) {
                    p.hideBossBar(t.lootBar);
                }
            }
            t.lootBar = null;
            t.lootBarTitle = null;
        }
    }

    /**
     * 天灾倒计时：先公屏警告，再每秒动作栏 + Boss 条倒计时，时间到才真正落箭 / 落苦力怕。
     * <p>倒计时 0 秒时直接开打（老行为）。
     */
    private void beginDisasterCountdown(LuckyPillarArena a, long gen, int seconds) {
        if (!guarded(a, gen)) {
            return;
        }
        MatchTasks t = tasksFor(a);
        cancelDisasterTasks(t);
        if (seconds <= 0) {
            fireDisaster(a, gen, RANDOM.nextBoolean());
            return;
        }
        boolean creeper = RANDOM.nextBoolean();
        a.setPendingDisasterCreeper(creeper);
        a.setDisasterCountdownLeft(seconds);
        String type = creeper ? "苦力怕雨" : "箭雨";
        broadcast(a, "&e&l⚠ &c" + type + " &f将在 &e" + seconds + "&f 秒后降临，注意头顶！");
        World w = a.getWorld();
        if (w != null) {
            w.playSound(a.getCenter(), Sound.BLOCK_NOTE_BLOCK_PLING, 1.0f, 0.7f);
        }
        t.disasterWarn = Bukkit.getScheduler().runTaskTimer(plugin, new Runnable() {
            private int left = seconds;

            @Override
            public void run() {
                if (!guarded(a, gen)) {
                    cancelDisasterTasks(t);
                    return;
                }
                if (left <= 0) {
                    // 只取消自己；同一 tick 的 disasterFire 还要执行
                    if (t.disasterWarn != null) {
                        t.disasterWarn.cancel();
                        t.disasterWarn = null;
                    }
                    return;
                }
                a.setDisasterCountdownLeft(left);
                for (UUID id : arenaAudience(a)) {
                    Player p = Bukkit.getPlayer(id);
                    if (p != null && p.isOnline()) {
                        Chat.actionBar(p, "&c⚠ " + type + " &f" + left + "s");
                        if (left <= 3) {
                            p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 0.6f, 1.4f);
                        }
                    }
                }
                left--;
            }
        }, 0L, 20L);
        t.disasterFire = Bukkit.getScheduler().runTaskLater(plugin,
                () -> fireDisaster(a, gen, creeper), seconds * 20L);
    }

    private void fireDisaster(LuckyPillarArena a, long gen, boolean creeper) {
        if (!guarded(a, gen)) {
            return;
        }
        a.setPendingDisasterCreeper(null);
        a.setDisasterCountdownLeft(0);
        cancelDisasterTasks(tasksFor(a));
        int alive = Math.max(1, a.getPlayers().size());
        if (creeper) {
            creeperRain(a, alive);
        } else {
            arrowRain(a, alive);
        }
    }

    private void cancelDisasterTasks(MatchTasks t) {
        if (t.disasterWarn != null) {
            t.disasterWarn.cancel();
            t.disasterWarn = null;
        }
        if (t.disasterFire != null) {
            t.disasterFire.cancel();
            t.disasterFire = null;
        }
    }

    /** 本场所有还连着的玩家（存活 + 已淘汰旁观），用于动作栏倒计时。 */
    private List<UUID> arenaAudience(LuckyPillarArena a) {
        List<UUID> ids = new ArrayList<>(a.getPlayers());
        ids.addAll(a.getEliminated());
        return ids;
    }

    /** 每秒：同步边境墙 + 圈外侵蚀（设计稿 §3）。 */
    private void onSecond(LuckyPillarArena a, long gen) {
        long now = System.currentTimeMillis();
        if (!a.isFinalPhase()) {
            double r = a.radiusAt(now);
            a.setRadius(r);
            World w = a.getWorld();
            if (w != null) {
                WorldBorder border = w.getWorldBorder();
                border.setSize(Math.max(1.0, r * 2.0), 1);
            }
            if (r <= a.getTargetRadius() + 0.01) {
                enterFinal(a, gen);
            }
        }
        // 圈外惩罚：出圈超过 grace 秒后每秒掉血
        int damage = Math.max(1, plugin.getConfig().getInt("out-of-zone-damage", 1));
        long grace = Math.max(0, plugin.getConfig().getInt("out-of-zone-grace-seconds", 3)) * 1000L;
        for (UUID id : new ArrayList<>(a.getPlayers())) {
            Player p = Bukkit.getPlayer(id);
            if (p == null || !p.isOnline() || p.isDead()) {
                continue;
            }
            if (a.horizDist(p.getLocation()) > a.getRadius() + 0.5) {
                Long since = a.getOutSince().get(id);
                if (since == null) {
                    since = now;
                    a.getOutSince().put(id, since);
                }
                if (now - since >= grace) {
                    Chat.actionBar(p, "&c你在圈外，正在被侵蚀！");
                    p.damage(damage);
                }
            } else {
                a.getOutSince().remove(id);
            }
        }
        updateLiveBoard(a);
    }

    private void updateLiveBoard(LuckyPillarArena a) {
        List<UUID> online = new ArrayList<>(a.getPlayers());
        online.sort(Comparator.comparing(this::nameOf, String.CASE_INSENSITIVE_ORDER));
        List<LiveSidebar.Line> lines = new ArrayList<>();
        lines.add(new LiveSidebar.Line("§7存活 §f" + online.size(), 1));
        for (UUID id : online) {
            lines.add(new LiveSidebar.Line("§e" + nameOf(id), 0));
        }
        liveSidebar.update("luckypillar:" + a.getName(), "&6&l幸运之柱 · 存活", online, lines);
    }

    /**
     * 天灾落点：75% 落在随机存活玩家头顶附近，25% 落在圈内随机点。
     * <p>原来全部随机撒在整圈里——圈半径 20+ 时玩家站的那点面积占比极小，实战里几乎永远砸不到人。
     *
     * @param spread 玩家头顶落点的水平偏移半径（箭雨 1.5 格；苦力怕用 0.0，直接落在玩家正上方，
     *               否则偏出去会从 1×1 柱顶掉到柱子底下、在地上炸，看着就像"没落下来"）
     */
    private Location disasterSpawn(LuckyPillarArena a, List<Player> targets, int abovePlayer,
                                   int fallbackAboveCenter, double spread) {
        if (!targets.isEmpty() && RANDOM.nextDouble() < 0.75) {
            Player t = targets.get(RANDOM.nextInt(targets.size()));
            Location base = t.getLocation();
            return new Location(base.getWorld(),
                    base.getX() + RANDOM.nextDouble() * spread * 2.0 - spread,
                    base.getY() + abovePlayer,
                    base.getZ() + RANDOM.nextDouble() * spread * 2.0 - spread);
        }
        return randomInCircle(a, fallbackAboveCenter);
    }

    private void arrowRain(LuckyPillarArena a, int alive) {
        World w = a.getWorld();
        if (w == null) {
            return;
        }
        broadcast(a, ARROW_LINES[RANDOM.nextInt(ARROW_LINES.length)]);
        // 每波箭数在基础值 75%~100% 之间随机（不再是固定值）
        int base = Math.min(48, 18 + 12 * alive);
        int min = Math.max(8, base * 3 / 4);
        int count = min + RANDOM.nextInt(base - min + 1);
        for (int i = 0; i < count; i++) {
            // 箭雨完全随机撒在圈内：不再对准玩家头顶；高度也随机 12~22 格
            Location loc = randomInCircle(a, 12 + RANDOM.nextInt(11));
            if (loc == null) {
                continue;
            }
            AbstractArrow arrow = w.spawnArrow(loc, new Vector(0, -1, 0), 1.2f, 0.0f);
            arrow.setDamage(ARROW_RAIN_DAMAGE);
            arrow.setCritical(false);
            arrow.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
            a.trackEntity(arrow);
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (arrow.isValid()) {
                    arrow.remove();
                }
            }, ARROW_LIFE_TICKS);
        }
        w.playSound(a.getCenter(), Sound.ENTITY_ARROW_SHOOT, 0.9f, 1.0f);
    }

    private void creeperRain(LuckyPillarArena a, int alive) {
        World w = a.getWorld();
        if (w == null) {
            return;
        }
        // 服务器/世界若是和平难度，生成出来的怪下一 tick 就会被服务端清掉（玩家只听到播报、
        // 看不到苦力怕落地）。每次雨前再确认一次难度，不依赖开局那一次设置。
        ensureCombatDifficulty(w);
        broadcast(a, CREEPER_LINES[RANDOM.nextInt(CREEPER_LINES.length)]);
        List<Player> targets = onlinePlayers(a);
        // 每波苦力怕数量在基础值 ±1 之间随机（2~8 只）
        int base = Math.min(8, 3 + alive / 3);
        int count = Math.max(2, Math.min(8, base - 1 + RANDOM.nextInt(3)));
        List<Creeper> spawned = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            // 0.0 偏移 = 正对玩家头顶：1×1 柱顶只有正上方才落得上去
            Location loc = disasterSpawn(a, targets, CREEPER_SPAWN_HEIGHT,
                    LuckyPillarArena.BOX_ABOVE, 0.0);
            if (loc == null) {
                continue;
            }
            // 提前加载落点区块，避免 spawn 在未加载区块里静默失败
            w.getChunkAt(loc);
            Creeper creeper = w.spawn(loc, Creeper.class);
            if (creeper == null) {
                plugin.getLogger().warning("苦力怕雨：世界 " + w.getName()
                        + " 生成苦力怕失败（可能被别的插件拦截了 CreatureSpawnEvent）。");
                continue;
            }
            creeper.setPowered(false);
            creeper.setPersistent(true);
            creeper.setRemoveWhenFarAway(false);
            creeper.setGravity(true);
            // 给一个向下的初速度：即使 AI 在落地前没接管，也一定会往下掉
            creeper.setVelocity(new Vector(0, -0.4, 0));
            // 引信上限先抬到 2 秒（默认 30 tick），真正点火在落地靠近玩家时（见 watchCreeperActivation）。
            creeper.setMaxFuseTicks(CREEPER_FUSE_TICKS);
            // 关键：**生成时不点火**。原来生成当 tick 就 setIgnited(true)，引信在半空/落地瞬间
            // 就走完了，表现就是「掉到玩家脚边立刻爆」，没有「嘶——」的预警。
            // 也**不能 setAI(false) 让它「安静下落」**：26.2 的 LivingEntity#aiStep 在
            // isEffectiveAi() 为 false 时连 travel() 都不调，noAI 的苦力怕会挂在半空不掉。
            // 真正「落地 + 身边有人」的判定和点引信交给 watchCreeperActivation。
            a.trackEntity(creeper);
            spawned.add(creeper);
        }
        if (!spawned.isEmpty()) {
            watchCreeperActivation(a, a.getMatch(), spawned);
        }
        w.playSound(a.getCenter(), Sound.ENTITY_CREEPER_PRIMED, 0.8f, 1.0f);
    }

    /**
     * 苦力怕雨的「靠近玩家才激活」：每 2 tick 检查一遍本波还活着的苦力怕。
     * <ul>
     *   <li>还在半空：不点火，等落地再判断（不会在半空中就把引信走完）；</li>
     *   <li>落地 + {@link #CREEPER_ACTIVATE_RANGE} 格内有存活玩家：点火，引信从 0 走到
     *       {@link #CREEPER_FUSE_TICKS}，玩家能听见「嘶——」并有约 2 秒跑开；</li>
     *   <li>落地但附近没人：保持原版 AI 让它自己追人；{@link #CREEPER_MAX_LIFE_TICKS}
     *       内还没贴到玩家就移走，避免圈里堆一地不炸的苦力怕。</li>
     * </ul>
     * 本波苦力怕全部炸掉/清掉后任务自己取消，不会常驻。
     */
    private void watchCreeperActivation(LuckyPillarArena a, long gen, List<Creeper> creepers) {
        MatchTasks t = tasksFor(a);
        BukkitTask[] self = new BukkitTask[1];
        Runnable tick = () -> {
            if (!guarded(a, gen)) {
                cancelCreeperWatcher(t, self[0]);
                return;
            }
            List<Player> alive = onlinePlayers(a);
            int pending = 0;
            for (Creeper creeper : creepers) {
                if (creeper == null || !creeper.isValid() || creeper.isDead() || creeper.isIgnited()) {
                    continue; // 已炸 / 已经点着：引信交给原版自己走
                }
                if (creeper.getTicksLived() > CREEPER_MAX_LIFE_TICKS) {
                    creeper.remove();
                    continue;
                }
                pending++;
                if (!creeper.isOnGround()) {
                    continue; // 还在下落，等落地再判断
                }
                Player near = nearestPlayer(alive, creeper.getLocation(), CREEPER_ACTIVATE_RANGE);
                if (near != null) {
                    igniteCreeper(creeper);
                }
            }
            if (pending == 0) {
                cancelCreeperWatcher(t, self[0]);
            }
        };
        self[0] = Bukkit.getScheduler().runTaskTimer(plugin, tick, 2L, 2L);
        t.creeperWatchers.add(self[0]);
    }

    /**
     * 给苦力怕点引信。Paper 的 {@code setFuseTicks} 写的是**当前膨胀值 swell**，不是「剩余引信」；
     * 所以先抬 {@code maxSwell} 上限，再把当前值归 0，让它自己从 0 数到上限（2026-11-13 实测根因）。
     */
    private void igniteCreeper(Creeper creeper) {
        creeper.setMaxFuseTicks(CREEPER_FUSE_TICKS);
        creeper.setFuseTicks(0);
        creeper.setIgnited(true);
    }

    private void cancelCreeperWatcher(MatchTasks t, BukkitTask task) {
        if (task != null) {
            task.cancel();
            t.creeperWatchers.remove(task);
        }
    }

    /** 离 loc 最近的存活玩家（3D 距离在 range 内才算）。 */
    private Player nearestPlayer(List<Player> players, Location loc, double range) {
        Player best = null;
        double bestSq = range * range;
        for (Player p : players) {
            if (p == null || !p.isOnline() || p.isDead() || !p.getWorld().equals(loc.getWorld())) {
                continue;
            }
            double d = p.getLocation().distanceSquared(loc);
            if (d <= bestSq) {
                bestSq = d;
                best = p;
            }
        }
        return best;
    }

    /** 终局：边境冻结 + 刷新一只凋零（不再下 TNT 雨）。 */
    private void enterFinal(LuckyPillarArena a, long gen) {
        long now = System.currentTimeMillis();
        a.enterFinal(now, a.getPlayers().size());
        World w = a.getWorld();
        if (w != null) {
            w.getWorldBorder().setSize(Math.max(1.0, a.getTargetRadius() * 2.0), 0);
        }
        MatchTasks t = tasksFor(a);
        if (t.disaster != null) {
            t.disaster.cancel();
            t.disaster = null;
        }
        cancelDisasterTasks(t);
        a.setPendingDisasterCreeper(null);
        a.setDisasterCountdownLeft(0);
        broadcast(a, "&c&l终局！&f 边境已冻结，&5&l凋零&f 降临——它会拆方块，也会追着你炸，自己找地方躲。");
        titleToAll(onlinePlayers(a), "&c&l终局", "&5凋零降临 · 小心它拆台", 3);
        spawnWither(a);
        // 没有 TNT 雨了，只保留终局封顶计时：到点按剩余人数 / 血量结算
        t.finalTimer = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!guarded(a, gen)) {
                t.cancelGameplay();
                return;
            }
            long limit = Math.max(10, plugin.getConfig().getInt("final-max-seconds", 120)) * 1000L;
            if (System.currentTimeMillis() - a.getFinalStartMs() > limit) {
                settleByRank(a);
            }
        }, 20L, 20L);
        reportArena(a);
    }

    /** 终局刷一只凋零：中心上方，锁定最近的存活玩家。 */
    private void spawnWither(LuckyPillarArena a) {
        World w = a.getWorld();
        if (w == null || a.getCenter() == null) {
            return;
        }
        ensureCombatDifficulty(w);
        // 刷在柱子中间：x/z 取圆心（z 轴中间），y 取柱子半高，而不是悬在柱顶上方
        int midY = a.getCenter().getBlockY() - Math.max(1, a.getPillarDepth()) / 2;
        Location loc = new Location(w, a.circleX(), midY, a.circleZ());
        Wither wither = w.spawn(loc, Wither.class);
        if (wither == null) {
            plugin.getLogger().warning("终局：世界 " + w.getName()
                    + " 生成凋零失败（可能被别的插件拦截了 CreatureSpawnEvent）。");
            return;
        }
        wither.customName(Chat.color("&5&l凋零"));
        wither.setCustomNameVisible(true);
        wither.setPersistent(true);
        wither.setRemoveWhenFarAway(false);
        wither.setAI(true);
        // 一开始就锁定最近的存活玩家，避免它在圈里乱飞
        Player nearest = null;
        double best = Double.MAX_VALUE;
        for (UUID id : new ArrayList<>(a.getPlayers())) {
            Player p = Bukkit.getPlayer(id);
            if (p == null || !p.isOnline() || !p.getWorld().equals(w)) {
                continue;
            }
            double dist = p.getLocation().distanceSquared(loc);
            if (dist < best) {
                best = dist;
                nearest = p;
            }
        }
        if (nearest != null) {
            wither.setTarget(nearest);
        }
        a.trackEntity(wither);
        w.playSound(a.getCenter(), Sound.ENTITY_WITHER_SPAWN, 1.0f, 0.8f);
    }

    /** 终局封顶：按剩余人数 / 血量排名结算（设计稿 §13）。 */
    private void settleByRank(LuckyPillarArena a) {
        List<UUID> alive = new ArrayList<>(a.getPlayers());
        alive.sort((x, y) -> {
            Player px = Bukkit.getPlayer(x);
            Player py = Bukkit.getPlayer(y);
            double hx = px == null ? 0 : px.getHealth();
            double hy = py == null ? 0 : py.getHealth();
            return Double.compare(hy, hx);
        });
        UUID winner = alive.isEmpty() ? null : alive.get(0);
        broadcast(a, "&7终局时间到，按剩余人数 / 血量排名结算。");
        endMatch(a, winner, winner == null);
    }

    // ---------- 淘汰 / 结算 ----------

    public void handleDeath(Player p) {
        LuckyPillarArena a = activeArenaOf(p.getUniqueId());
        if (a == null) {
            return;
        }
        if (a.getState() == LuckyPillarArena.State.RUNNING) {
            if (!a.getPlayers().contains(p.getUniqueId())) {
                return;
            }
            eliminate(a, p, "&c☠ " + p.getName() + " &f被淘汰了！");
            msg(p, "&7你已被淘汰，转为旁观模式（物品已掉在原地）；比赛结束后自动回主城。");
        }
        // 没血之后立刻变旁观：RUNNING 和 ENDING（结算展示期）都一样 —— 下一 tick 走服务端重生
        // （不用 setHealth，避开 README §「重生键变黑」那个坑），PlayerRespawnEvent 里落到旁观点 + SPECTATOR。
        // **最后一个死的人也是旁观**（他这一死会立刻结算进 ENDING），8 秒展示期到点由 finish() 统一回主城，
        // 不会像以前那样被单独提前踢回主城。
        scheduleSpectate(p);
    }

    /** 下一 tick 让死者重生成旁观：跳过死亡界面，位置/模式在 PlayerRespawnEvent 里给。 */
    private void scheduleSpectate(Player p) {
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!p.isOnline()) {
                return;
            }
            if (p.getHealth() <= 0.0) {
                p.spigot().respawn();
            }
            if (p.isOnline() && p.getHealth() > 0.0) {
                p.setGameMode(GameMode.SPECTATOR);
            }
        });
    }

    /**
     * 死亡重生：落到中心上方旁观点 + 旁观模式。
     * <p>
     * RUNNING（被打死，继续看别人打完）和 ENDING（最后一死 / 展示期里摔死，看这 8 秒的结算画面）
     * 都走这条路；WAITING 里的意外重生不插手，交给主城兜底。
     */
    public void handleRespawn(Player p, org.bukkit.event.player.PlayerRespawnEvent event) {
        LuckyPillarArena a = activeArenaOf(p.getUniqueId());
        if (a == null) {
            return;
        }
        boolean eliminated = a.getEliminated().contains(p.getUniqueId());
        if (!eliminated && a.getState() != LuckyPillarArena.State.ENDING) {
            return;
        }
        Location spec = a.spectateLocation();
        if (spec != null) {
            event.setRespawnLocation(spec);
        }
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (p.isOnline()) {
                p.setGameMode(GameMode.SPECTATOR);
            }
        });
    }

    /** 把一名存活玩家淘汰为旁观（不推进胜负判定，由调用方统一 afterEliminate）。 */
    public void eliminate(LuckyPillarArena a, Player p, String message) {
        UUID id = p.getUniqueId();
        if (!a.getPlayers().remove(id)) {
            return;
        }
        a.getEliminated().add(id);
        a.getElimOrder().add(id);
        a.getOutSince().remove(id);
        hideLootBar(a, p);
        // **不要在这里 HubAPI.clearGame**：清掉游戏状态后 HubCore 会认为他"已在大厅"，
        // 他死的下一 tick 再走 PlayerRespawnEvent 时 HubCore 直接 teleportToLobby →
        // 人被拉回主城（旁观就没了）。淘汰的人继续挂在游戏里（tab 仍显示在场），
        // 由 finish()/leave()/掉线 统一 clearGame。
        if (message != null) {
            broadcast(a, message);
        }
        reportArena(a);
        afterEliminate(a);
    }

    /** 淘汰后的统一收尾：判定胜负。 */
    private void afterEliminate(LuckyPillarArena a) {
        if (a.getState() != LuckyPillarArena.State.RUNNING) {
            return;
        }
        if (a.getPlayers().isEmpty()) {
            endMatch(a, null, true);
        } else if (a.getPlayers().size() == 1) {
            endMatch(a, a.getPlayers().get(0), false);
        }
    }

    /** 结算：广播冠/亚/季军 → 冠军 +1 → 结算展示 8 秒（场地保留）→ 回主城 → 清场。 */
    /** 收场入口（I4）：先让会话 end()，再由 onEnd 回到 doEndMatch。 */
    private void endMatch(LuckyPillarArena a, UUID winner, boolean draw) {
        pendingWinner = winner;
        pendingHasWinner = winner != null;
        pendingDraw = draw;
        LuckyPillarSession sess = sessionOf(a);
        if (sess == null || sess.state().isFinal()) {
            doEndMatch(a.getName());
            return;
        }
        sess.end(EndReason.ROUND_END);
    }

    /** 真正的收场逻辑（由 session.onEnd 回调）。结算参数透传，玩家看到的结果不变。 */
    void doEndMatch(String arenaName) {
        LuckyPillarArena a = arenas.get(arenaName);
        if (a == null) {
            return;
        }
        UUID winner = pendingHasWinner ? pendingWinner : null;
        boolean draw = pendingDraw;
        pendingWinner = null;
        pendingHasWinner = false;
        pendingDraw = false;
        if (a.getState() != LuckyPillarArena.State.RUNNING) {
            return;
        }
        liveSidebar.hide("luckypillar:" + a.getName());
        stopLootBar(a);
        long gen = a.getMatch();
        a.setState(LuckyPillarArena.State.ENDING);
        a.removeBoss();
        a.setPendingDisasterCreeper(null);
        a.setDisasterCountdownLeft(0);
        MatchTasks t = tasksFor(a);
        t.cancelGameplay();
        restoreBorder(a);
        restoreDifficulty(a);

        broadcast(a, "&6&l========== 游戏结束 ==========");
        if (draw || winner == null) {
            broadcast(a, "&c本局全员阵亡，平局，没有冠军。");
        } else {
            List<UUID> firsts = new ArrayList<>();
            List<UUID> seconds = new ArrayList<>();
            List<UUID> thirds = new ArrayList<>();
            firsts.add(winner);
            List<UUID> order = a.getElimOrder();
            if (!order.isEmpty()) {
                seconds.add(order.get(order.size() - 1));
            }
            if (order.size() >= 2) {
                thirds.add(order.get(order.size() - 2));
            }
            Top3.broadcast(msg -> broadcast(a, msg), this::nameOf, firsts, seconds, thirds);
            Top3.award(data, firsts, seconds, thirds);
            saveData();
        }
        broadcast(a, "&6===============================");
        titleToAll(onlinePlayers(a), draw ? "&c平局" : "&6&l冠军 &e" + nameOf(winner), "", 3);

        // 结算展示这 8 秒里场地保持原样（柱子/圈还在，冠军能在原地看到结果），
        // 清场推迟到 finish() 里"全体已回主城"之后再开始。
        t.settle = Bukkit.getScheduler().runTaskLater(plugin, () -> finish(a, gen), SETTLE_SECONDS * 20L);
        reportArena(a);
    }

    /**
     * 送回主城 —— 但**死亡界面还没点"重生"的玩家不能走这条路**。
     * <p>
     * 原因（2026-10-18 实测踩过，重生键变黑按不动）：{@code HubAPI.teleportToLobby} 最后会
     * {@code p.setHealth(20)}。对一个血量还是 0、死亡界面还开着的玩家这么做，等于在服务端把"尸体"
     * 复活了，但客户端仍然停在死亡界面；玩家点"重生"发来的
     * {@code ServerboundClientCommandPacket(PERFORM_RESPAWN)} 会被
     * {@code ServerGamePacketListenerImpl#handleClientCommand} 里的
     * {@code if (player.getHealth() > 0.0F) return;} 直接丢掉（javap 核对过 26.2 的字节码），
     * 于是重生键<b>永远按不动，只能重连</b>。
     * <p>
     * 所以这种人只清状态、不传送：让他自己点"重生"（服务端血量是 0，重生包正常处理），重生后由主城的
     * {@code PlayerRespawnEvent} 兜底送回大厅。
     */
    private void sendHome(Player p) {
        if (p.getHealth() <= 0.0) {
            HubAPI.clearGame(p.getUniqueId());
            return;
        }
        p.setGameMode(GameMode.SURVIVAL);
        HubAPI.teleportToLobby(p);
    }

    /** 结算展示结束：全体回主城，之后才开始清场（先送人、再拆场地）。 */
    private void finish(LuckyPillarArena a, long gen) {
        if (a.getMatch() != gen) {
            return;
        }
        liveSidebar.hide("luckypillar:" + a.getName());
        stopLootBar(a);
        a.setPendingDisasterCreeper(null);
        a.setDisasterCountdownLeft(0);
        List<UUID> all = new ArrayList<>(a.getPlayers());
        all.addAll(a.getEliminated());
        for (UUID id : all) {
            Player p = Bukkit.getPlayer(id);
            if (p != null && p.isOnline()) {
                sendHome(p);
            } else {
                HubAPI.clearGame(id);
            }
            playerArena.remove(id);
        }
        a.getPlayers().clear();
        a.getEliminated().clear();
        a.getElimOrder().clear();
        a.getOutSince().clear();
        a.setState(LuckyPillarArena.State.WAITING);
        MatchTasks t = tasksFor(a);
        if (t.settle != null) {
            t.settle = null;
        }
        // 顺序要求：先把所有人送回主城，再拆场地方块（见 endMatch 的注释）
        startClear(a);
        reportArena(a);
        wait(a).update();
    }

    /** 分批清场（局末 / /lp stop；不卡服）。 */
    private void startClear(LuckyPillarArena a) {
        MatchTasks t = tasksFor(a);
        if (t.clear != null) {
            t.clear.cancel();
        }
        a.beginClear();
        t.clear = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (a.clearStep(CLEAR_BUDGET_PER_TICK)) {
                a.setClean(true);
                if (t.clear != null) {
                    t.clear.cancel();
                    t.clear = null;
                }
                plugin.getLogger().info("场地 " + a.getName() + " 已清空（清掉 " + a.getClearBlocksChanged() + " 个方块）。");
            }
        }, 1L, 1L);
    }

    /** 兜底淘汰：每 10 tick 检查有对局的世界，掉到 柱底-3 以下即淘汰（设计稿 §6）。 */
    private void startVoidTask() {
        if (voidTask != null) {
            return;
        }
        voidTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            for (LuckyPillarArena a : arenas.values()) {
                if (a.getState() != LuckyPillarArena.State.RUNNING) {
                    continue;
                }
                for (UUID id : new ArrayList<>(a.getPlayers())) {
                    Player p = Bukkit.getPlayer(id);
                    if (p == null || !p.isOnline()) {
                        continue;
                    }
                    if (p.getLocation().getY() >= a.getVoidY()) {
                        continue;
                    }
                    // 掉出场地也是「死亡」：先把背包全部掉在掉下去的位置，再转旁观。
                    // 这条路径不走 PlayerDeathEvent，不手动掉的话东西会跟着玩家进旁观、凭空消失。
                    dropInventory(p, p.getLocation());
                    Location spec = a.spectateLocation();
                    if (spec != null) {
                        p.teleport(spec);
                    }
                    p.setGameMode(GameMode.SPECTATOR);
                    eliminate(a, p, "&c☠ " + p.getName() + " &f掉下去了！");
                }
            }
        }, 10L, 10L);
    }

    /** 把玩家背包里所有东西（含盔甲、副手）掉在指定位置，然后清空背包。 */
    private void dropInventory(Player p, Location at) {
        for (ItemStack item : p.getInventory().getContents()) {
            if (item != null && !item.getType().isAir() && item.getAmount() > 0) {
                p.getWorld().dropItemNaturally(at, item.clone());
            }
        }
        p.getInventory().clear();
        p.updateInventory();
    }

    // ---------- 幸运物品 ----------

    /** 每 2 秒一件：入包 → 动作栏；背包满 → 静默掉脚下（设计稿 §5.1）。 */
    private void giveLoot(Player p) {
        ItemStack item = LuckyPillarLoot.random();
        Map<Integer, ItemStack> leftover = p.getInventory().addItem(item);
        if (leftover.isEmpty()) {
            p.sendActionBar(Component.text("🎁 ").append(Component.translatable(item.getType().translationKey())));
            return;
        }
        for (ItemStack rest : leftover.values()) {
            p.getWorld().dropItemNaturally(p.getLocation(), rest);
        }
    }

    // ---------- 物品黑名单（/lp ban） ----------

    /** 禁用一种物品并立刻写回 config.yml；返回是否真的新禁用了。 */
    public boolean banItem(Material material) {
        if (!LuckyPillarLoot.ban(material)) {
            return false;
        }
        saveBannedItems();
        plugin.getLogger().info("已禁用物品 " + material.name() + "（物品池剩 " + LuckyPillarLoot.poolSize()
                + " 件，黑名单 " + LuckyPillarLoot.bannedMaterials().size() + " 种）。");
        return true;
    }

    /** 解除禁用并写回 config.yml；返回是否真的从黑名单里移除了。 */
    public boolean unbanItem(Material material) {
        if (!LuckyPillarLoot.unban(material)) {
            return false;
        }
        saveBannedItems();
        plugin.getLogger().info("已解除禁用物品 " + material.name() + "（物品池 " + LuckyPillarLoot.poolSize()
                + " 件，黑名单 " + LuckyPillarLoot.bannedMaterials().size() + " 种）。");
        return true;
    }

    /** 当前黑名单（/lp banlist 用）。 */
    public List<Material> bannedItems() {
        return LuckyPillarLoot.bannedMaterials();
    }

    /**
     * 把某种物品从「本插件场内的玩家」背包里清掉（含护甲/副手/光标），
     * 让 /lp ban 不只是影响以后的掉落。返回清掉的物品个数。
     */
    public int purgeBannedFromMatches(Material material) {
        if (material == null) {
            return 0;
        }
        int removed = 0;
        for (UUID id : new ArrayList<>(playerArena.keySet())) {
            Player p = Bukkit.getPlayer(id);
            if (p == null || !p.isOnline()) {
                continue;
            }
            var inventory = p.getInventory();
            for (int slot = 0; slot < inventory.getSize(); slot++) {
                ItemStack stack = inventory.getItem(slot);
                if (stack != null && stack.getType() == material) {
                    removed += stack.getAmount();
                    inventory.setItem(slot, null);
                }
            }
            ItemStack offhand = inventory.getItemInOffHand();
            if (offhand != null && offhand.getType() == material) {
                removed += offhand.getAmount();
                inventory.setItemInOffHand(null);
            }
            ItemStack[] armor = inventory.getArmorContents();
            boolean armorChanged = false;
            for (int i = 0; i < armor.length; i++) {
                if (armor[i] != null && armor[i].getType() == material) {
                    removed += armor[i].getAmount();
                    armor[i] = null;
                    armorChanged = true;
                }
            }
            if (armorChanged) {
                inventory.setArmorContents(armor);
            }
            ItemStack cursor = p.getItemOnCursor();
            if (cursor != null && cursor.getType() == material) {
                removed += cursor.getAmount();
                p.setItemOnCursor(null);
            }
        }
        return removed;
    }

    /** 把当前黑名单写回 config.yml（显式写注释，删空也保留 loot-banned-items: []）。 */
    private void saveBannedItems() {
        List<String> names = LuckyPillarLoot.bannedMaterials().stream().map(Material::name).toList();
        var config = plugin.getConfig();
        config.set("loot-banned-items", names);
        config.setComments("loot-banned-items", List.of(
                "物品黑名单：/lp ban 禁用手上物品（或 /lp ban <材料名>），/lp unban 解除。",
                "被禁物品不会再进随机池；命令会立即把这份名单写回本文件。"));
        plugin.saveConfig();
    }

    // ---------- 世界边境 ----------

    private void applyBorder(LuckyPillarArena a) {
        World w = a.getWorld();
        if (w == null) {
            return;
        }
        WorldBorder border = w.getWorldBorder();
        String key = w.getName();
        if (!borders.containsKey(key)) {
            borders.put(key, new BorderSnapshot(border.getCenter(), border.getSize(),
                    border.getDamageAmount(), border.getWarningDistance(), border.getWarningTimeTicks()));
        }
        border.setCenter(a.circleX(), a.circleZ());
        border.setDamageAmount(0);
        border.setWarningDistance(4);
        border.setWarningTime(10);
        border.setSize(Math.max(1.0, a.getStartRadius() * 2.0), 0);
    }

    private void restoreBorder(LuckyPillarArena a) {
        World w = a.getWorld();
        if (w == null) {
            return;
        }
        BorderSnapshot snap = borders.remove(w.getName());
        if (snap == null) {
            return;
        }
        WorldBorder border = w.getWorldBorder();
        border.setSize(snap.size());
        border.setCenter(snap.center());
        border.setDamageAmount(snap.damage());
        border.setWarningDistance(snap.warningDistance());
        border.setWarningTimeTicks(snap.warningTicks());
    }

    private record BorderSnapshot(Location center, double size, double damage, int warningDistance, int warningTicks) {
    }

    /**
     * 开局把对局世界难度抬到非和平（默认 NORMAL，config 的 {@code arena-difficulty}）。
     * <p>
     * 服务器默认 {@code difficulty=peaceful} 时，插件生成的苦力怕会在下一 tick 被服务端直接清掉，
     * 玩家只听到开场白、看不到怪也炸不到人；箭雨/苦力怕雨因此「没生效」。局末还原开赛前难度。
     */
    private Difficulty combatDifficulty() {
        Difficulty target;
        String diff = plugin.getConfig().getString("arena-difficulty", "NORMAL");
        try {
            target = Difficulty.valueOf(diff == null ? "NORMAL" : diff.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            target = Difficulty.NORMAL;
        }
        return target == Difficulty.PEACEFUL ? Difficulty.NORMAL : target; // 和平难度会直接清掉苦力怕
    }

    /** 把世界难度抬到对局难度；每次苦力怕雨前都会再确认一次。 */
    private void ensureCombatDifficulty(World w) {
        if (w == null) {
            return;
        }
        Difficulty target = combatDifficulty();
        if (w.getDifficulty() != target) {
            w.setDifficulty(target);
            plugin.getLogger().info("幸运之柱：世界 " + w.getName() + " 难度临时设为 " + target
                    + "（和平难度会把苦力怕直接清掉）。");
        }
    }

    private void applyCombatDifficulty(LuckyPillarArena a) {
        World w = a.getWorld();
        if (w == null) {
            return;
        }
        difficulties.putIfAbsent(w.getName(), w.getDifficulty());
        ensureCombatDifficulty(w);
    }

    private void restoreDifficulty(LuckyPillarArena a) {
        World w = a.getWorld();
        if (w == null) {
            return;
        }
        Difficulty old = difficulties.remove(w.getName());
        if (old != null && w.getDifficulty() != old) {
            w.setDifficulty(old);
        }
    }

    // ---------- 等待倒计时 ----------

    public int waitingCountOf(String arenaName) {
        LuckyPillarArena a = arenas.get(arenaName);
        return a == null ? 0 : a.getPlayers().size();
    }

    public int minPlayersOf(String arenaName) {
        return plugin.getConfig().getInt("min-players", 2);
    }

    public boolean isHostOf(Player p, String arenaName) {
        if (!"host".equalsIgnoreCase(plugin.getConfig().getString("flow", "upstream"))) {
            return false;
        }
        LuckyPillarArena a = arenas.get(arenaName);
        if (a == null || p == null) {
            return false;
        }
        UUID host = wait(a).currentHost();
        return host != null && host.equals(p.getUniqueId());
    }

    private WaitCountdown wait(LuckyPillarArena a) {
        return waits.computeIfAbsent(a.getName(), n -> new WaitCountdown(plugin, new WaitCountdown.Host() {
            @Override
            public Collection<UUID> waitingPlayers() {
                return a.getPlayers();
            }

            @Override
            public int minPlayers() {
                return plugin.getConfig().getInt("min-players", 2);
            }

            @Override
            public int maxPlayers() {
                return plugin.getConfig().getInt("max-players", 12);
            }

            @Override
            public boolean hasOpQueued() {
                for (UUID id : a.getPlayers()) {
                    Player p = Bukkit.getPlayer(id);
                    if (p != null && p.isOp()) {
                        return true;
                    }
                }
                return false;
            }

            @Override
            public void onTick(long secondsLeft) {
                for (UUID id : a.getPlayers()) {
                    Player p = Bukkit.getPlayer(id);
                    if (p != null && p.isOnline()) {
                        Chat.actionBar(p, "&6开局倒计时：&e" + secondsLeft + "s");
                    }
                }
            }

            @Override
            public void onMessage(String message) {
                broadcast(a, message);
            }

            // ---------- D21 主持人流程（配置 flow: host 才启用，默认走上游） ----------

            @Override

            public boolean hostFlow() {

                return "host".equalsIgnoreCase(plugin.getConfig().getString("flow", "upstream"));

            }

            @Override

            public int waitSeconds() {

                return Math.max(5, plugin.getConfig().getInt("wait-seconds", 300));

            }

            @Override

            public java.util.List<UUID> waitingOrder() {

                java.util.List<UUID> order = new ArrayList<>(a.getPlayers());

                order.sort(java.util.Comparator

                        .comparingLong((UUID id) -> a.joinTickOf(id))

                        .thenComparingLong(id -> a.joinSeedOf(id)));

                return order;

            }

            @Override

            public void onHostTimeout(UUID host) {

                Player hp = Bukkit.getPlayer(host);

                String hname = hp == null ? host.toString() : hp.getName();

                a.getPlayers().remove(host);

                playerArena.remove(host);

                LuckyPillarSession s2 = sessionOf(a);

                if (s2 != null && hp != null && !s2.state().isFinal()) {

                    s2.leave(hp);

                }

                if (hp != null && hp.isOnline()) {

                    msg(hp, "&c倒计时结束还没开始，你被移出本局（主持人超时）。");

                    com.hub.api.HubAPI.teleportToLobby(hp);

                }

                plugin.getLogger().info("[LuckyPillar] 场 " + a.getName() + "：主持人 " + hname

                        + " 超时未开始，已移出（剩余 " + a.getPlayers().size() + " 人）");

                broadcast(a, "&e主持人 &f" + hname + " &e超时未开始，已移出本局。");

                LuckyPillarManager.this.wait(a).update();

            }


            @Override
            public void onStart() {
                List<Player> online = onlinePlayers(a);
                if (online.isEmpty()) {
                    return;
                }
                startMatch(a, online);
            }
        }));
    }

    private void cancelWait(LuckyPillarArena a) {
        WaitCountdown w = waits.get(a.getName());
        if (w != null) {
            w.cancel();
        }
    }

    // ---------- 配置模式（只有两个点） ----------

    private final SetupMode.Handler setupHandler = new SetupMode.Handler() {

        @Override
        public void onTool(Player p, String arenaName, String toolId, Action action, Block clicked) {
            LuckyPillarArena a = setupTargets.get(p.getUniqueId());
            if (a == null) {
                a = arenas.get(arenaName);
            }
            if (a == null) {
                exitSetup(p);
                return;
            }
            switch (toolId) {
                case "center" -> {
                    Location loc = p.getLocation();
                    a.setCenter(loc);
                    msg(p, "&a已设置 &e" + a.getName() + "&a 中心点：&f" + shortLoc(loc));
                    msg(p, "&7柱顶高度 = 这个 Y，柱阵按人数围着它自动生成。");
                    saveAll();
                }
                case "lobby" -> {
                    Location loc = p.getLocation();
                    a.setLobby(loc);
                    ensurePlatform(loc);
                    msg(p, "&a已设置 &e" + a.getName() + "&a 等待点：&f" + shortLoc(loc));
                    saveAll();
                }
                case "preview" -> preview(p, a);
                default -> {
                    // save / exit 由公共库自己处理
                }
            }
        }

        @Override
        public void onSave(Player p, String arenaName) {
            LuckyPillarArena a = setupTargets.get(p.getUniqueId());
            saveAll();
            msg(p, "&a已保存场 &e" + (a != null ? a.getName() : arenaName) + "&a（"
                    + (a != null && a.isReady() ? "两个点齐全，可以 /lp start" : "还缺点，用金锄头/纸补上") + "）。");
        }
    };

    private List<SetupMode.Tool> setupTools() {
        return List.of(
                SetupMode.Tool.right(Material.GOLDEN_HOE, "center", "&e中心点工具", "&7点一下就设中心点（圆心 + 柱顶高度）"),
                SetupMode.Tool.right(Material.PAPER, "lobby", "&f等待点工具", "&7点一下设等待点（脚下没方块会自动铺 5×5）"),
                SetupMode.Tool.right(Material.CLOCK, "preview", "&b预览柱阵", "&7按当前在线人数预览柱阵（只粒子）"),
                SetupMode.Tool.right(Material.EMERALD, "save", "&6保存场", "&7保存当前配置"),
                SetupMode.Tool.right(Material.BARRIER, "exit", "&c退出配置模式", "&7结束配置并恢复背包"));
    }

    public boolean enterSetup(Player p, String arenaName) {
        LuckyPillarArena a = arenas.get(arenaName);
        if (a == null) {
            msg(p, "&c场 &e" + arenaName + "&c 不存在。");
            return false;
        }
        if (setup.isEditing(p)) {
            msg(p, "&c你已在配置模式中，先用屏障工具退出。");
            return false;
        }
        setupTargets.put(p.getUniqueId(), a);
        setup.enter(p, arenaName, setupTools(), setupHandler);
        msg(p, "&a已进入 &e" + arenaName + "&a 的配置模式：");
        msg(p, "&e金锄头&7 = 中心点（圆心 + 柱顶高度）  &f纸&7 = 等待点");
        msg(p, "&b时钟&7 = 预览柱阵  &6绿宝石&7 = 保存  &c屏障&7 = 退出");
        return true;
    }

    public void exitSetup(Player p) {
        setupTargets.remove(p.getUniqueId());
        setup.exit(p);
        msg(p, "&7已退出配置模式，背包已恢复。");
    }

    public boolean isInSetup(UUID id) {
        Player p = Bukkit.getPlayer(id);
        if (p != null && !setup.isEditing(p)) {
            setupTargets.remove(id); // 玩家用屏障工具退出（公共库内部处理），清理镜像表
        }
        return setupTargets.containsKey(id);
    }

    public boolean handleSetupTool(Player p, Action action, Block clicked) {
        return setup.handleInteract(p, action, null, clicked);
    }

    /** 等待点脚下没方块时自动铺 5×5 平台（设计稿 §2）。 */
    public void ensurePlatform(Location loc) {
        World w = loc.getWorld();
        if (w == null) {
            return;
        }
        Block below = w.getBlockAt(loc.getBlockX(), loc.getBlockY() - 1, loc.getBlockZ());
        if (!below.getType().isAir()) {
            return;
        }
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                w.getBlockAt(loc.getBlockX() + dx, loc.getBlockY() - 1, loc.getBlockZ() + dz)
                        .setType(LuckyPillarArena.LOBBY_PLATFORM_MATERIAL, false);
            }
        }
    }

    // ---------- 预览 ----------

    public void preview(Player p, LuckyPillarArena a) {
        if (!a.isReady()) {
            msg(p, "&c场未配置完成（缺 center 或 lobby），先点两个点。");
            return;
        }
        int n = Math.max(1, Bukkit.getOnlinePlayers().size());
        int depth = plugin.getConfig().getInt("pillar-depth", 10);
        double spacing = plugin.getConfig().getDouble("pillar-spacing", 16);
        double fixed = plugin.getConfig().getDouble("ring-radius", 0);
        double r0 = LuckyPillarArena.ringRadius(n, spacing, fixed);
        World w = a.getWorld();
        if (w == null) {
            msg(p, "&c场地的世界没加载。");
            return;
        }
        int topY = a.getCenter().getBlockY();
        int bx = a.getCenter().getBlockX();
        int bz = a.getCenter().getBlockZ();
        for (int i = 0; i < n; i++) {
            double angle = Math.PI * 2 * i / n;
            int x = (int) Math.round(bx + r0 * Math.cos(angle));
            int z = (int) Math.round(bz + r0 * Math.sin(angle));
            for (double y = topY; y > topY - depth; y -= 0.5) {
                w.spawnParticle(Particle.END_ROD, x + 0.5, y + 0.5, z + 0.5, 1, 0, 0, 0, 0);
            }
        }
        for (double ang = 0; ang < Math.PI * 2; ang += 0.04) {
            w.spawnParticle(Particle.END_ROD, bx + 0.5 + r0 * Math.cos(ang), topY + 0.5,
                    bz + 0.5 + r0 * Math.sin(ang), 1, 0, 0, 0, 0);
        }
        msg(p, "&a预览：&e" + n + "&a 根柱，环半径 &e" + String.format("%.1f", r0)
                + "&a，柱顶 Y = &e" + topY + "&a（只是粒子，没改方块）。");
    }

    // ---------- 战绩 ----------

    public void recordFirst(UUID id) {
        if (data == null) {
            return;
        }
        data.set("firsts." + id, getFirsts(id) + 1);
        saveData();
    }

    public int getFirsts(UUID id) {
        return data == null ? 0 : data.getInt("firsts." + id, 0);
    }

    public void resetFirsts() {
        if (data != null) {
            data.set("firsts", null);
            saveData();
        }
    }

    private void saveData() {
        if (data == null) {
            return;
        }
        try {
            PlayerStats.save("luckypillar", data);
        } catch (java.io.IOException ex) {
            plugin.getLogger().warning("保存战绩失败：" + ex.getMessage());
        }
    }

    // ---------- 道具 ----------

    public void giveLeaveBed(Player p) {
        ItemStack bed = new ItemStack(Material.RED_BED);
        var meta = bed.getItemMeta();
        if (meta != null) {
            meta.displayName(Chat.noItalic(Chat.color("&c退出游戏 &7(右键)")));
            bed.setItemMeta(meta);
        }
        p.getInventory().setItem(LEAVE_BED_SLOT, bed);
    }

    public void handleLeaveBed(Player p) {
        leave(p);
    }

    /** 等待期间的 OP 开始纸（开局时 `resetPlayer` 会连同背包一起清掉）。 */
    public void giveStartPaper(Player p) {
        ItemStack paper = new ItemStack(Material.PAPER);
        ItemMeta meta = paper.getItemMeta();
        if (meta != null) {
            meta.displayName(Chat.noItalic(Chat.color("&a&l开始游戏 &7(右键)")));
            meta.lore(List.of(Chat.color("&7人数够了再右键开局")));
            meta.getPersistentDataContainer().set(startPaperKey, PersistentDataType.BYTE, (byte) 1);
            paper.setItemMeta(meta);
        }
        p.getInventory().setItem(START_SLOT, paper);
    }

    /** 是不是本插件发的开始纸（玩家自己的纸 / 局中抽到的纸都不算）。 */
    public boolean isStartPaper(ItemStack item) {
        if (item == null || item.getType() != Material.PAPER) {
            return false;
        }
        ItemMeta meta = item.getItemMeta();
        return meta != null && meta.getPersistentDataContainer().has(startPaperKey, PersistentDataType.BYTE);
    }

    /** 等待室右键开始纸：只有管理员、且人数够了才开（校验都在 {@link #start} 里）。 */
    public void handleStartPaper(Player p) {
        LuckyPillarArena a = activeArenaOf(p.getUniqueId());
        if (a == null) {
            return;
        }
        if (a.getState() != LuckyPillarArena.State.WAITING) {
            msg(p, "&c该场正在游戏中。");
            return;
        }
        if (!canAdmin(p)) {
            msg(p, "&c只有管理员（OP 或 lp.admin）可以开始。");
            return;
        }
        start(p, a.getName());
    }

    private boolean canAdmin(Player p) {
        return p.isOp() || p.hasPermission("lp.admin");
    }

    // ---------- 事件回调（由 Listener 调） ----------

    /** 玩家放置/流体蔓延出的方块记进本局方块集合（缩圈 + 清场都靠它）。 */
    public void trackBlock(Block block) {
        if (block == null) {
            return;
        }
        LuckyPillarArena a = runningArenaIn(block.getWorld());
        if (a == null) {
            return;
        }
        a.trackBlock(block);
    }

    /** 本局实体（箭/苦力怕/凋零）判定，用于取消苦力怕摔落伤害。 */
    public boolean isTrackedEntity(org.bukkit.entity.Entity entity) {
        if (entity == null) {
            return false;
        }
        LuckyPillarArena a = runningArenaIn(entity.getWorld());
        return a != null && a.isTrackedEntity(entity);
    }

    // ---------- 辅助 ----------

    private boolean guarded(LuckyPillarArena a, long gen) {
        return a.getMatch() == gen && a.getState() == LuckyPillarArena.State.RUNNING;
    }

    private MatchTasks tasksFor(LuckyPillarArena a) {
        return tasks.computeIfAbsent(a.getName(), n -> new MatchTasks());
    }

    private List<Player> onlinePlayers(LuckyPillarArena a) {
        List<Player> list = new ArrayList<>();
        for (UUID id : new ArrayList<>(a.getPlayers())) {
            Player p = Bukkit.getPlayer(id);
            if (p != null && p.isOnline()) {
                list.add(p);
            }
        }
        return list;
    }

    /** 恢复/清空玩家状态（开局与进场共用）。 */
    public void resetPlayer(Player p) {
        if (p == null || !p.isOnline()) {
            return;
        }
        p.getInventory().clear();
        p.getInventory().setArmorContents(new ItemStack[4]);
        p.setGameMode(GameMode.SURVIVAL);
        p.setHealth(20);
        p.setFoodLevel(20);
        p.setSaturation(5);
        p.setFireTicks(0);
        p.setFallDistance(0);
        p.getActivePotionEffects().forEach(e -> p.removePotionEffect(e.getType()));
    }

    private Location randomInCircle(LuckyPillarArena a, int yOffset) {
        World w = a.getWorld();
        if (w == null || a.getCenter() == null) {
            return null;
        }
        double r = Math.max(0.5, a.getRadius());
        double ang = RANDOM.nextDouble() * Math.PI * 2;
        double dist = Math.sqrt(RANDOM.nextDouble()) * r;
        double x = a.circleX() + Math.cos(ang) * dist;
        double z = a.circleZ() + Math.sin(ang) * dist;
        return new Location(w, x, a.getCenter().getBlockY() + yOffset, z);
    }

    private void broadcast(LuckyPillarArena a, String message) {
        for (UUID id : new ArrayList<>(a.getPlayers())) {
            Player p = Bukkit.getPlayer(id);
            if (p != null && p.isOnline()) {
                msg(p, message);
            }
        }
        for (UUID id : new ArrayList<>(a.getEliminated())) {
            Player p = Bukkit.getPlayer(id);
            if (p != null && p.isOnline()) {
                msg(p, message);
            }
        }
    }

    private void msg(Player p, String message) {
        Chat.sendTitled(p, message);
    }

    private void titleToAll(List<Player> players, String title, String subtitle, int seconds) {
        for (Player p : players) {
            Chat.title(p, title, subtitle, seconds);
        }
    }

    private String nameOf(UUID id) {
        if (id == null) {
            return "—";
        }
        Player p = Bukkit.getPlayer(id);
        return p == null ? id.toString().substring(0, 6) : p.getName();
    }

    private String shortLoc(Location loc) {
        return loc.getWorld().getName() + " " + loc.getBlockX() + " " + loc.getBlockY() + " " + loc.getBlockZ();
    }

    /** 一个场的对局任务集合（开局创建，结束/关服全取消）。 */
    private static final class MatchTasks {
        BukkitTask loot;
        BukkitTask second;
        BukkitTask disaster;
        BukkitTask finalTimer;
        BukkitTask settle;
        BukkitTask clear;
        BukkitTask look;
        /** 天灾倒计时的每秒提示 / 到点开打。 */
        BukkitTask disasterWarn;
        BukkitTask disasterFire;
        /** 苦力怕「落地靠近玩家才点火」的观察任务（每波一个，清完自己取消）。 */
        final List<BukkitTask> creeperWatchers = new ArrayList<>();
        /** 下次物品 Boss 条（每 tick 刷新进度）。 */
        BukkitTask bossBar;
        BossBar lootBar;
        String lootBarTitle;

        /** 只取消"对局玩法"任务，保留结算与清场任务。 */
        void cancelGameplay() {
            for (BukkitTask t : new BukkitTask[]{loot, second, disaster, finalTimer,
                    disasterWarn, disasterFire, bossBar}) {
                if (t != null) {
                    t.cancel();
                }
            }
            for (BukkitTask t : creeperWatchers) {
                if (t != null) {
                    t.cancel();
                }
            }
            creeperWatchers.clear();
            loot = null;
            second = null;
            disaster = null;
            finalTimer = null;
            disasterWarn = null;
            disasterFire = null;
            bossBar = null;
            // lootBar 故意不清：由 LuckyPillarManager#stopLootBar 统一 hide 后再置空
        }

        void cancelAll() {
            cancelGameplay();
            if (settle != null) {
                settle.cancel();
                settle = null;
            }
            if (clear != null) {
                clear.cancel();
                clear = null;
            }
            if (look != null) {
                look.cancel();
                look = null;
            }
        }
    }

    /**
     * 取某个场地的会话：**先按房间键、再退回场地名**。
     *
     * <p>为什么需要：D22 之后会话键是**房间 id**，但不少地方仍写 `sessions.get(a.getName())` ——
     * 于是拿到 null，`session.start()` / `end()` / `leave()` 全被静默跳过（实测：BuildRun 的会话
     * 永远停在 WAITING，doctor 里看不到 RUNNING）。这里两种键都试，迁移期最稳。
     */
    private LuckyPillarSession sessionOf(LuckyPillarArena a) {
        if (a == null) {
            return null;
        }
        LuckyPillarSession s = sessions.get(a.roomKey());
        return s != null ? s : sessions.get(a.getName());
    }

    /** 场地对应的会话键（房间键优先，没有就退回场地名）。 */
    private String sessionKeyOf(LuckyPillarArena a) {
        return a == null ? null : a.roomKey();
    }
    /** 房间上下文优先 → 等待中且有人 → 按场地名 → 任意一份。 */
    private LuckyPillarArena liveArenaInRoom(String arenaName) {
        String ctx = com.hub.room.RoomContext.currentRoomId();
        if (ctx != null) {
            LuckyPillarArena live = liveArenas.get(ctx);
            if (live != null) {
                return live;
            }
        }
        for (LuckyPillarArena live : liveArenas.values()) {
            if (!live.getPlayers().isEmpty()) {
                return live;
            }
        }
        if (arenaName != null) {
            for (LuckyPillarArena live : liveArenas.values()) {
                if (arenaName.equals(live.getName())) {
                    return live;
                }
            }
        }
        return liveArenas.isEmpty() ? arenas.get(arenaName) : liveArenas.values().iterator().next();
    }

}
