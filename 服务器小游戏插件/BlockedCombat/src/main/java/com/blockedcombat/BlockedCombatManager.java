package com.blockedcombat;

import com.hub.api.ArcadeBridge;
import com.hub.api.GameState;
import com.hub.api.HubAPI;
import com.hub.data.PlayerStats;
import com.hub.util.Chat;
import com.hub.util.LiveSidebar;
import com.hub.util.StartCountdown;
import com.hub.util.WaitCountdown;
import org.bukkit.Bukkit;
import org.bukkit.Difficulty;
import org.bukkit.GameMode;
import org.bukkit.GameRule;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Barrel;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.type.Leaves;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

/**
 * 惊天矿工团核心：
 * <ul>
 *   <li>OP 框定一个长方体区域，每局开始用随机方块把它填满；</li>
 *   <li>玩家出生在区域内部的 3×3×2 小口袋里，挖矿、找木桶、合成装备；</li>
 *   <li>队伍模式（2~4 队）或单人混战；每人有可配置的生命数，用完转旁观；</li>
 *   <li>最后还有存活玩家的队伍/玩家获胜；可配置时间上限，时间到按剩余生命与击杀排名。</li>
 * </ul>
 */
public class BlockedCombatManager {

    /** 游戏注册名（HubCore 菜单 / 播报 / 战绩都用它）。 */
    public static final String GAME = "惊天矿工团";
    /** 玩家记录命名空间（players.yml 里的 games.blockedcombat）。 */
    private static final String NAMESPACE = "blockedcombat";

    /** 出生点之间的最小间距（口袋是 3×3，太小会重叠）。 */
    public static final int MIN_SPAWN_DISTANCE = 5;

    private static final String[] FALLBACK_BLOCKS = {
            "STONE", "COBBLESTONE", "OAK_PLANKS", "OAK_LOG", "COAL_ORE",
            "IRON_ORE", "COPPER_ORE", "GOLD_ORE", "DIAMOND_ORE"
    };
    private static final String[] FALLBACK_SAFE = {
            "OAK_LOG", "STONE", "COAL_ORE", "OAK_PLANKS", "DIRT"
    };

    private final BlockedCombatPlugin plugin;
    private final LiveSidebar liveSidebar;
    private final Random random = new Random();

    private final Map<String, BlockedCombatArena> arenas = new LinkedHashMap<>();
    private final Map<UUID, String> playerArena = new LinkedHashMap<>();
    private final Map<String, WaitCountdown> waits = new LinkedHashMap<>();
    private final Map<String, BukkitTask> timers = new LinkedHashMap<>();
    private final Map<String, FillJob> fills = new LinkedHashMap<>();
    private final Map<World, WorldRuleBackup> worldBackups = new LinkedHashMap<>();
    private final Map<World, Integer> worldRefs = new LinkedHashMap<>();

    private StartCountdown startCountdown;
    private YamlConfiguration data;

    private final NamespacedKey leaveBedKey = new NamespacedKey("blockedcombat", "leave-bed");
    private final NamespacedKey startPaperKey = new NamespacedKey("blockedcombat", "start-paper");

    public BlockedCombatManager(BlockedCombatPlugin plugin) {
        this.plugin = plugin;
        this.liveSidebar = new LiveSidebar(plugin);
    }

    // ---------- 加载 / 保存 ----------

    public boolean hasPlayers() {
        return !playerArena.isEmpty();
    }

    public void reload() {
        plugin.reloadConfig();
    }

    public void load() {
        startCountdown = new StartCountdown(plugin);
        ConfigurationSection sec = plugin.getConfig().getConfigurationSection("arenas");
        if (sec != null) {
            for (String name : sec.getKeys(false)) {
                BlockedCombatArena arena = BlockedCombatArena.load(name, sec.getConfigurationSection(name));
                arenas.put(name, arena);
            }
        }
        data = PlayerStats.load(NAMESPACE, new File(plugin.getDataFolder(), "data.yml"));
        plugin.getLogger().info("已载入 " + arenas.size() + " 个场。");
        warnSpawnProtection();

        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            HubAPI.registerGame(GAME, GAME, "IRON_PICKAXE", "6");
            for (BlockedCombatArena arena : arenas.values()) {
                reportArena(arena);
            }
        }, 40L);
    }

    /**
     * 原版出生点保护会让非 OP 在出生点半径内挖不动方块（BlockBreakEvent 之前就拦掉），
     * 场地如果框在主世界出生点附近，开局会全队挖不动。启动时直接提醒。
     */
    private void warnSpawnProtection() {
        int radius = Bukkit.getServer().getSpawnRadius();
        if (radius <= 0) {
            return;
        }
        World respawn = Bukkit.getServer().getRespawnWorld();
        if (respawn == null) {
            return;
        }
        Location spawn = respawn.getSpawnLocation();
        for (BlockedCombatArena arena : arenas.values()) {
            if (!arena.hasGeometry() || !respawn.equals(arena.getWorld())) {
                continue;
            }
            int dx = Math.max(Math.abs(arena.minX() - spawn.getBlockX()),
                    Math.abs(arena.maxX() - spawn.getBlockX()));
            int dz = Math.max(Math.abs(arena.minZ() - spawn.getBlockZ()),
                    Math.abs(arena.maxZ() - spawn.getBlockZ()));
            if (Math.max(dx, dz) <= radius) {
                plugin.getLogger().warning("场 " + arena.getName() + " 在 " + respawn.getName()
                        + " 出生点保护范围（" + radius + " 格）内：非 OP 玩家会挖不动方块。"
                        + "请把 server.properties 的 spawn-protection 设为 0，或把场地建到别的世界。");
            }
        }
    }

    public void shutdown() {        for (BukkitTask task : timers.values()) {
            task.cancel();
        }
        timers.clear();
        for (FillJob job : new ArrayList<>(fills.values())) {
            job.cancel();
        }
        fills.clear();
        for (WaitCountdown countdown : waits.values()) {
            countdown.cancel();
        }
        waits.clear();
        if (startCountdown != null) {
            startCountdown.cancelAll();
        }
        for (BlockedCombatArena arena : arenas.values()) {
            if (arena.getState() == BlockedCombatArena.State.RUNNING) {
                for (UUID id : new ArrayList<>(arena.getPlayers())) {
                    Player p = Bukkit.getPlayer(id);
                    if (p != null && p.isOnline()) {
                        p.setGameMode(GameMode.SURVIVAL);
                        HubAPI.clearGame(id);
                    }
                }
                releaseWorldRules(arena);
                arena.getPlayers().clear();
                arena.resetRoundState();
                arena.setState(BlockedCombatArena.State.WAITING);
            }
        }
        liveSidebar.hideAll();
        saveAll();
    }

    /** 只重写 arenas 段，面板里手改的全局配置不会被内存旧值覆盖。 */
    public void saveAll() {
        plugin.reloadConfig();
        plugin.getConfig().set("arenas", null);
        ConfigurationSection sec = plugin.getConfig().createSection("arenas");
        for (BlockedCombatArena arena : arenas.values()) {
            arena.save(sec.createSection(arena.getName()));
        }
        plugin.saveConfig();
    }

    public Map<String, BlockedCombatArena> getArenas() {
        return arenas;
    }

    public BlockedCombatArena getArena(String name) {
        return name == null ? null : arenas.get(name);
    }

    public BlockedCombatArena arenaOf(UUID id) {
        String name = playerArena.get(id);
        return name == null ? null : arenas.get(name);
    }

    /** 这个坐标属于哪个场地（按区域精确判定）。 */
    public BlockedCombatArena arenaAt(Location loc) {
        if (loc == null || loc.getWorld() == null) {
            return null;
        }
        for (BlockedCombatArena arena : arenas.values()) {
            if (arena.contains(loc, 0)) {
                return arena;
            }
        }
        return null;
    }

    // ---------- 配置 ----------

    public int lives() {
        return clamp(plugin.getConfig().getInt("lives", 3), 1, 10);
    }

    public int minPlayers() {
        return clamp(plugin.getConfig().getInt("min-players", 2), 1, 32);
    }

    public int maxPlayers() {
        return clamp(plugin.getConfig().getInt("max-players", 8), 1, 32);
    }

    public int gameSeconds() {
        return Math.max(0, plugin.getConfig().getInt("game-seconds", 600));
    }

    public int fillBatch() {
        return clamp(plugin.getConfig().getInt("fill-blocks-per-tick", 4096), 128, 65536);
    }

    public long maxVolume() {
        return Math.max(1000L, plugin.getConfig().getLong("max-volume", 300000L));
    }

    public int maxBarrels() {
        return Math.max(0, plugin.getConfig().getInt("max-barrels", 24));
    }

    public int safeRadius() {
        return clamp(plugin.getConfig().getInt("safe-radius", 3), 0, 8);
    }

    public int regionMargin() {
        return clamp(plugin.getConfig().getInt("region-margin", 3), 0, 16);
    }

    public int respawnProtectionSeconds() {
        return clamp(plugin.getConfig().getInt("respawn-protection-seconds", 2), 0, 10);
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    // ---------- 等待 / 加入 / 离开 ----------

    public void updateWaitCountdown(BlockedCombatArena arena) {
        wait(arena).update();
    }

    private WaitCountdown wait(BlockedCombatArena arena) {
        return waits.computeIfAbsent(arena.getName(), n -> new WaitCountdown(plugin, new WaitCountdown.Host() {
            @Override
            public Collection<UUID> waitingPlayers() {
                return arena.getPlayers();
            }

            @Override
            public int minPlayers() {
                return minPlayers();
            }

            @Override
            public int maxPlayers() {
                return maxPlayers();
            }

            @Override
            public boolean hasOpQueued() {
                for (UUID id : arena.getPlayers()) {
                    Player p = Bukkit.getPlayer(id);
                    if (p != null && p.isOp()) {
                        return true;
                    }
                }
                return false;
            }

            @Override
            public void onTick(long secondsLeft) {
                for (UUID id : arena.getPlayers()) {
                    Player p = Bukkit.getPlayer(id);
                    if (p != null) {
                        Chat.actionBar(p, "&6开始倒计时：&e" + secondsLeft + "s");
                    }
                }
            }

            @Override
            public void onMessage(String message) {
                broadcast(arena, message);
            }

            @Override
            public void onStart() {
                Player any = arena.getPlayers().isEmpty() ? null : Bukkit.getPlayer(arena.getPlayers().get(0));
                if (any != null) {
                    start(any, arena.getName());
                }
            }
        }));
    }

    public boolean join(Player p, String arenaName) {
        BlockedCombatArena arena = arenas.get(arenaName);
        if (arena == null) {
            msg(p, "&c场 &e" + arenaName + "&c 不存在。");
            return false;
        }
        UUID id = p.getUniqueId();
        if (playerArena.containsKey(id)) {
            msg(p, "&c你已在其他场。");
            return false;
        }
        if (arena.getState() == BlockedCombatArena.State.RUNNING || arena.isFilling()) {
            msg(p, "&c该场正在游戏中。");
            return false;
        }
        if (!arena.isReady()) {
            msg(p, "&c该场还没建好：OP 需要 /bc pos1、pos2、spawn auto、lobby、build。");
            return false;
        }
        if (lobbyInside(arena)) {
            msg(p, "&c等待点在场地区域里面，开局会被随机方块埋住。请 OP 把 /bc lobby 设到场外。");
            return false;
        }
        if (arena.getPlayers().size() >= maxPlayers()) {
            msg(p, "&c人数已满（上限 &e" + maxPlayers() + "&c）。");
            return false;
        }
        playerArena.put(id, arenaName);
        arena.getPlayers().add(id);
        arena.getNames().put(id, p.getName());

        p.getInventory().clear();
        p.setGameMode(GameMode.ADVENTURE);
        p.setHealth(maxHealth(p));
        p.setFoodLevel(20);
        p.setFireTicks(0);
        p.setFallDistance(0f);
        p.setInvulnerable(false);
        for (PotionEffect effect : p.getActivePotionEffects()) {
            p.removePotionEffect(effect.getType());
        }
        p.teleport(arena.getLobby());
        p.setVelocity(new Vector(0, 0, 0));

        HubAPI.setGame(id, GAME);
        giveLeaveBed(p);
        wait(arena).giveReadyItem(p);
        if (p.isOp()) {
            giveStartPaper(p);
        }
        msg(p, "&a你已加入 &e" + arenaName + "&a，等待开始…");
        broadcast(arena, "&e" + p.getName() + "&f 加入了（&e" + arena.getPlayers().size() + "&f 人）");
        HubAPI.announceJoin(GAME, p.getName(), arenaName);
        updateWaitCountdown(arena);
        reportArena(arena);
        return true;
    }

    public void leave(Player p) {
        leave(p, false);
    }

    public void leave(Player p, boolean silent) {
        UUID id = p.getUniqueId();
        String arenaName = playerArena.remove(id);
        if (arenaName == null) {
            if (!silent) {
                msg(p, "&c你不在任何场中。");
            }
            return;
        }
        BlockedCombatArena arena = arenas.get(arenaName);
        if (arena != null) {
            boolean wasActive = arena.getPlayers().remove(id);
            arena.getNames().remove(id);
            arena.getTeamOf().remove(id);
            arena.getSpawnOf().remove(id);
            arena.getLives().remove(id);
            arena.getKills().remove(id);
            arena.getOutOfBounds().remove(id);
            HubAPI.clearGame(id);
            HubAPI.setTabNameColor(id, null);
            if (wasActive) {
                broadcast(arena, "&e" + p.getName() + "&f 离开了（剩 &e" + arena.getPlayers().size() + "&f 人）");
            }
            if (arena.getState() == BlockedCombatArena.State.RUNNING) {
                if (arena.getPlayers().isEmpty()) {
                    endGame(arena, false);
                } else {
                    checkElimination(arena);
                    reportArena(arena);
                }
            } else {
                updateWaitCountdown(arena);
                reportArena(arena);
            }
        }
        if (!silent) {
            p.setInvulnerable(false);
            p.setGameMode(GameMode.SURVIVAL);
            HubAPI.teleportToLobby(p);
            msg(p, "&7你已离开。");
        }
    }

    public void handleQuit(Player p) {
        UUID id = p.getUniqueId();
        String arenaName = playerArena.remove(id);
        if (arenaName == null) {
            return;
        }
        BlockedCombatArena arena = arenas.get(arenaName);
        if (arena == null) {
            return;
        }
        boolean wasActive = arena.getPlayers().remove(id);
        arena.getNames().remove(id);
        arena.getTeamOf().remove(id);
        arena.getSpawnOf().remove(id);
        arena.getLives().remove(id);
        arena.getKills().remove(id);
        arena.getOutOfBounds().remove(id);
        HubAPI.clearGame(id);
        HubAPI.setTabNameColor(id, null);
        if (wasActive) {
            broadcast(arena, "&e" + p.getName() + "&f 离开了（剩 &e" + arena.getPlayers().size() + "&f 人）");
        }
        if (arena.getState() == BlockedCombatArena.State.RUNNING) {
            if (arena.getPlayers().isEmpty()) {
                endGame(arena, false);
            } else {
                checkElimination(arena);
                reportArena(arena);
            }
        } else {
            updateWaitCountdown(arena);
            reportArena(arena);
        }
    }

    // ---------- 开局 ----------

    private StartCountdown startCountdown() {
        if (startCountdown == null) {
            startCountdown = new StartCountdown(plugin);
        }
        return startCountdown;
    }

    public boolean start(Player op, String arenaName) {
        BlockedCombatArena arena = arenas.get(arenaName);
        if (arena == null) {
            msg(op, "&c场不存在。");
            return false;
        }
        if (arena.getState() == BlockedCombatArena.State.RUNNING || arena.isFilling()) {
            msg(op, "&c该场已经在游戏中了。");
            return false;
        }
        if (!arena.isReady()) {
            msg(op, "&c场地未建好：需要 /bc pos1、pos2、spawn auto、lobby、build。");
            return false;
        }
        if (lobbyInside(arena)) {
            msg(op, "&c等待点在场地区域里面，开局会把玩家埋住。请把 /bc lobby 设到场外。");
            return false;
        }
        int online = 0;
        for (UUID id : arena.getPlayers()) {
            Player p = Bukkit.getPlayer(id);
            if (p != null && p.isOnline()) {
                online++;
            }
        }
        if (online < minPlayers()) {
            msg(op, "&c人数不足（至少 &e" + minPlayers() + "&c 人）。");
            return false;
        }
        int teamsUsed = teamsUsed(arena);
        int needed = arena.getMode() == BlockedCombatArena.Mode.TEAM ? teamsUsed : online;
        if (arena.getSpawns().size() < needed) {
            msg(op, "&c出生点不够：这个玩法需要 &e" + needed + "&c 个，场地只有 &e"
                    + arena.getSpawns().size() + "&c 个。OP 用 &e/bc spawn auto " + needed + "&c 生成。");
            return false;
        }

        List<UUID> ids = new ArrayList<>(arena.getPlayers());
        if (startCountdown().begin("blockedcombat:" + arenaName, ids, () -> start(op, arenaName))) {
            return true;
        }

        arena.setState(BlockedCombatArena.State.RUNNING);
        long round = arena.nextRound();
        arena.resetRoundState();
        wait(arena).cancel();
        assignTeams(arena, teamsUsed);

        for (UUID id : arena.getPlayers()) {
            Player p = Bukkit.getPlayer(id);
            if (p == null || !p.isOnline()) {
                continue;
            }
            p.setGameMode(GameMode.ADVENTURE);
            p.setInvulnerable(true);
            p.getInventory().clear();
            p.setHealth(maxHealth(p));            p.setFoodLevel(20);
            p.setFireTicks(0);
            p.teleport(arena.getLobby());
            p.setVelocity(new Vector(0, 0, 0));
            Chat.title(p, "&6&l惊天矿工团", "&7正在生成随机竞技场…", 3);
        }

        String modeText = arena.getMode() == BlockedCombatArena.Mode.TEAM
                ? "&e" + teamsUsed + " 队对抗" : "&e单人混战";
        String timeText = gameSeconds() > 0 ? "&7时限 &f" + formatSeconds(gameSeconds()) : "&7无时限";
        broadcast(arena, "&6&l— 惊天矿工团 开始！&f " + modeText
                + " &7| 生命 &f" + lives() + " &7| " + timeText + " &6—");
        beginFill(arena, round, () -> beginLive(arena, round), false, null);
        reportArena(arena);
        return true;
    }

    /** 队伍模式下最多几队：不超过配置，也不超过人数（至少 2 队）。 */
    private int teamsUsed(BlockedCombatArena arena) {
        int online = 0;
        for (UUID id : arena.getPlayers()) {
            Player p = Bukkit.getPlayer(id);
            if (p != null && p.isOnline()) {
                online++;
            }
        }
        return Math.max(2, Math.min(arena.getTeams(), online));
    }

    private void assignTeams(BlockedCombatArena arena, int teamsUsed) {
        arena.getTeamOf().clear();
        arena.getSpawnOf().clear();
        arena.getLives().clear();
        arena.getKills().clear();
        arena.getEliminatedTeams().clear();

        List<UUID> ids = new ArrayList<>();
        for (UUID id : arena.getPlayers()) {
            Player p = Bukkit.getPlayer(id);
            if (p != null && p.isOnline()) {
                ids.add(id);
            }
        }
        Collections.shuffle(ids, random);
        List<Location> spawnPool = new ArrayList<>(arena.getSpawns());
        Collections.shuffle(spawnPool, random);

        if (arena.getMode() == BlockedCombatArena.Mode.TEAM) {
            Location[] teamSpawn = new Location[teamsUsed];
            for (int i = 0; i < teamsUsed; i++) {
                teamSpawn[i] = spawnPool.get(i);
            }
            for (int i = 0; i < ids.size(); i++) {
                UUID id = ids.get(i);
                int team = i % teamsUsed;
                arena.getTeamOf().put(id, team);
                arena.getSpawnOf().put(id, teamSpawn[team]);
                arena.getLives().put(id, lives());
                arena.getKills().put(id, 0);
            }
        } else {
            for (int i = 0; i < ids.size(); i++) {
                UUID id = ids.get(i);
                arena.getTeamOf().put(id, i);
                arena.getSpawnOf().put(id, spawnPool.get(i));
                arena.getLives().put(id, lives());
                arena.getKills().put(id, 0);
            }
        }
    }

    // ---------- 随机地图生成 ----------

    private static final class FillJob {
        final BlockedCombatArena arena;
        final long round;
        final World world;
        final int minX, minY, minZ, maxX, maxY, maxZ;
        final List<int[]> safeCenters;
        final BlockPool pool;
        final BlockPool safePool;
        final Map<Material, Integer> barrelLoot;
        final boolean preview;
        final Player requester;
        final Runnable onDone;

        int x, y, z;
        int placed;
        int barrels;
        long total;
        int ticks;
        BukkitTask task;
        boolean done;

        FillJob(BlockedCombatArena arena, long round, World world,
                int minX, int minY, int minZ, int maxX, int maxY, int maxZ,
                List<int[]> safeCenters, BlockPool pool, BlockPool safePool,
                Map<Material, Integer> barrelLoot, boolean preview, Player requester, Runnable onDone) {
            this.arena = arena;
            this.round = round;
            this.world = world;
            this.minX = minX;
            this.minY = minY;
            this.minZ = minZ;
            this.maxX = maxX;
            this.maxY = maxY;
            this.maxZ = maxZ;
            this.safeCenters = safeCenters;
            this.pool = pool;
            this.safePool = safePool;
            this.barrelLoot = barrelLoot;
            this.preview = preview;
            this.requester = requester;
            this.onDone = onDone;
            this.x = minX;
            this.y = minY;
            this.z = minZ;
            this.total = (long) (maxX - minX + 1) * (maxY - minY + 1) * (maxZ - minZ + 1);
        }

        boolean advance() {
            z++;
            if (z > maxZ) {
                z = minZ;
                x++;
                if (x > maxX) {
                    x = minX;
                    y++;
                    if (y > maxY) {
                        return false;
                    }
                }
            }
            return true;
        }

        void cancel() {
            if (task != null) {
                task.cancel();
                task = null;
            }
        }
    }

    private void beginFill(BlockedCombatArena arena, long round, Runnable onDone,
            boolean preview, Player requester) {
        if (fills.containsKey(arena.getName())) {
            msg(requester, "&c这个场正在生成地图，请稍等。");
            return;
        }
        if (!arena.hasGeometry()) {
            msg(requester, "&c场地没有框好。");
            return;
        }
        long volume = arena.volume();
        if (volume > maxVolume()) {
            msg(requester, "&c区域太大（&e" + volume + "&c 格，上限 &e" + maxVolume() + "&c）。");
            if (!preview) {
                endGame(arena, false);
            }
            return;
        }
        World world = arena.getWorld();
        if (world == null) {
            msg(requester, "&c场地世界不存在。");
            return;
        }
        List<int[]> safeCenters = new ArrayList<>();
        for (Location spawn : arena.getSpawns()) {
            if (spawn != null && spawn.getWorld() != null && spawn.getWorld().equals(world)) {
                safeCenters.add(new int[]{spawn.getBlockX(), spawn.getBlockY(), spawn.getBlockZ()});
            }
        }
        BlockPool pool = buildPool("blocks", FALLBACK_BLOCKS);
        BlockPool safePool = buildPool("safe-blocks", FALLBACK_SAFE);
        Map<Material, Integer> loot = buildBarrelLoot();

        FillJob job = new FillJob(arena, round, world,
                arena.minX(), arena.minY(), arena.minZ(), arena.maxX(), arena.maxY(), arena.maxZ(),
                safeCenters, pool, safePool, loot, preview, requester, onDone);
        fills.put(arena.getName(), job);
        arena.setFilling(true);

        // 先把区域内的非玩家实体清掉，避免旧怪/掉落物混进新地图
        int sizeX = arena.maxX() - arena.minX() + 1;
        int sizeY = arena.maxY() - arena.minY() + 1;
        int sizeZ = arena.maxZ() - arena.minZ() + 1;
        for (Entity entity : world.getNearbyEntities(
                new Location(world, arena.minX(), arena.minY(), arena.minZ()),
                sizeX, sizeY, sizeZ)) {
            if (!(entity instanceof Player)) {
                entity.remove();
            }
        }

        if (preview) {
            msg(requester, "&7开始生成 &e" + arena.getName() + "&7 的随机预览图（&e" + volume + "&7 格）…");
        } else {
            broadcast(arena, "&7正在用随机方块填满竞技场…");
        }
        job.task = Bukkit.getScheduler().runTaskTimer(plugin, () -> tickFill(job), 1L, 1L);
    }

    private void tickFill(FillJob job) {
        if (job.done) {
            return;
        }
        try {
            int batch = fillBatch();
            int placed = 0;
            World world = job.world;
            while (placed < batch) {
                Material material = pickBlock(job, job.x, job.y, job.z);
                Block block = world.getBlockAt(job.x, job.y, job.z);
                setBlock(block, material, job);
                job.placed++;
                placed++;
                if (!job.advance()) {
                    completeFill(job);
                    return;
                }
            }
            job.ticks++;
            if (job.ticks % 10 == 0) {
                int percent = (int) Math.min(100L, job.placed * 100L / Math.max(1L, job.total));
                for (UUID id : job.arena.getPlayers()) {
                    Player p = Bukkit.getPlayer(id);
                    if (p != null) {
                        Chat.actionBar(p, "&7生成地图中… &e" + percent + "%");
                    }
                }
                if (job.preview && job.requester != null && job.requester.isOnline()) {
                    Chat.actionBar(job.requester, "&7生成预览中… &e" + percent + "%");
                }
            }
        } catch (Throwable ex) {
            plugin.getLogger().warning("生成地图失败：" + ex.getMessage());
            job.done = true;
            job.cancel();
            fills.remove(job.arena.getName());
            job.arena.setFilling(false);
            if (job.preview) {
                msg(job.requester, "&c生成地图失败，详情见控制台。");
            } else {
                broadcast(job.arena, "&c地图生成失败，游戏结束。");
                endGame(job.arena, false);
            }
        }
    }

    private Material pickBlock(FillJob job, int x, int y, int z) {
        boolean safe = false;
        int safeSq = safeRadius() * safeRadius();
        if (safeSq > 0) {
            for (int[] center : job.safeCenters) {
                int dx = x - center[0];
                int dy = y - center[1];
                int dz = z - center[2];
                if (dx * dx + dy * dy + dz * dz <= safeSq) {
                    safe = true;
                    break;
                }
            }
        }
        Material material = safe ? job.safePool.pick(random) : job.pool.pick(random);
        if (material == Material.BARREL && job.barrels >= maxBarrels()) {
            material = Material.STONE;
        }
        return material;
    }

    private void setBlock(Block block, Material material, FillJob job) {
        if (material.name().endsWith("_LEAVES")) {
            Leaves leaves = (Leaves) material.createBlockData();
            leaves.setPersistent(true);
            block.setBlockData(leaves, false);
        } else {
            block.setType(material, false);
        }
        if (material == Material.BARREL) {
            job.barrels++;
            BlockState state = block.getState();
            if (state instanceof Barrel barrel) {
                for (Map.Entry<Material, Integer> entry : job.barrelLoot.entrySet()) {
                    barrel.getInventory().addItem(new ItemStack(entry.getKey(), entry.getValue()));
                }
                state.update(true, false);
            }
        }
    }

    private void completeFill(FillJob job) {
        if (job.done) {
            return;
        }
        job.done = true;
        job.cancel();
        fills.remove(job.arena.getName());
        BlockedCombatArena arena = job.arena;
        arena.setFilling(false);

        // 每个出生点掏出一个 3×3×2 的小口袋，脚下一格基岩
        for (Location spawn : arena.getSpawns()) {
            carveSpawn(job.world, spawn);
        }
        if (!arena.isBuilt()) {
            arena.setBuilt(true);
            saveAll();
        }
        reportArena(arena);

        if (job.preview) {
            msg(job.requester, "&a预览图生成完成（&e" + job.placed + "&a 格，&e" + job.barrels + "&a 个木桶）。"
                    + "满意就 /bc save，然后让玩家 /bc join " + arena.getName() + "。");
        } else {
            broadcast(arena, "&a地图生成完成！");
        }
        if (job.onDone != null) {
            job.onDone.run();
        }
    }

    /** 掏出出生口袋并把脚下换成基岩。 */
    private void carveSpawn(World world, Location spawn) {
        if (spawn == null || spawn.getWorld() == null || !spawn.getWorld().equals(world)) {
            return;
        }
        int x = spawn.getBlockX();
        int y = spawn.getBlockY();
        int z = spawn.getBlockZ();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                for (int dy = 0; dy <= 1; dy++) {
                    world.getBlockAt(x + dx, y + dy, z + dz).setType(Material.AIR, false);
                }
            }
        }
        world.getBlockAt(x, y - 1, z).setType(Material.BEDROCK, false);
    }

    private void beginLive(BlockedCombatArena arena, long round) {
        if (!running(arena, round)) {
            return;
        }
        List<UUID> online = new ArrayList<>();
        for (UUID id : arena.getPlayers()) {
            Player p = Bukkit.getPlayer(id);
            if (p != null && p.isOnline()) {
                online.add(id);
            }
        }
        if (online.isEmpty()) {
            endGame(arena, false);
            return;
        }
        applyWorldRules(arena);

        for (UUID id : online) {
            Player p = Bukkit.getPlayer(id);
            if (p == null) {
                continue;
            }
            Location spawn = arena.getSpawnOf().getOrDefault(id, arena.getLobby());
            carveSpawn(p.getWorld(), spawn);
            p.teleport(spawn);
            p.setGameMode(GameMode.SURVIVAL);
            p.setInvulnerable(false);
            p.setHealth(maxHealth(p));
            p.setFoodLevel(20);
            p.setFireTicks(0);
            p.setFallDistance(0f);
            p.getInventory().clear();
            p.setLevel(60);
            p.setExp(0f);
            for (PotionEffect effect : p.getActivePotionEffects()) {
                p.removePotionEffect(effect.getType());
            }
            p.setVelocity(new Vector(0, 0, 0));
            HubAPI.setPlaying(id, GAME);
            if (arena.getMode() == BlockedCombatArena.Mode.TEAM) {
                TeamColor color = TeamColor.byIndex(arena.getTeamOf().getOrDefault(id, 0));
                HubAPI.setTabNameColor(id, color.getColorCode());
            } else {
                HubAPI.setTabNameColor(id, null);
            }
            Chat.title(p, "&a&l开战！", "&7挖矿、发育、干掉其他队伍", 2);
        }
        broadcast(arena, "&e挖开身边的方块，找矿石和木桶，活到最后！");
        startTimer(arena, round);
        updateBoard(arena);
        reportArena(arena);
        checkElimination(arena);
    }

    private boolean running(BlockedCombatArena arena, long round) {
        return arena.getState() == BlockedCombatArena.State.RUNNING && arena.getRound() == round;
    }

    private void startTimer(BlockedCombatArena arena, long round) {
        int seconds = gameSeconds();
        long now = System.currentTimeMillis();
        arena.setRoundStartMs(now);
        arena.setGameEndMs(seconds > 0 ? now + seconds * 1000L : 0L);
        cancelTimer(arena.getName());
        final int[] counter = {0};
        BukkitTask task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!running(arena, round)) {
                cancelTimer(arena.getName());
                return;
            }
            long left = secondsLeft(arena);
            if (arena.getGameEndMs() > 0 && left <= 0) {
                endGame(arena, true);
                return;
            }
            checkBounds(arena);
            updateBoard(arena);
            counter[0]++;
            if (counter[0] % 5 == 0) {
                reportArena(arena);
            }
            for (UUID id : arena.getPlayers()) {
                Player p = Bukkit.getPlayer(id);
                if (p == null) {
                    continue;
                }
                int life = arena.getLives().getOrDefault(id, 0);
                int kill = arena.getKills().getOrDefault(id, 0);
                String time = arena.getGameEndMs() > 0 ? "&7剩余 &f" + formatSeconds(left) + " &7| " : "";
                if (life <= 0) {
                    Chat.actionBar(p, "&7你已被淘汰，正在观战");
                } else {
                    Chat.actionBar(p, time + "&c生命 &f" + life + " &7| &a击杀 &f" + kill);
                }
            }
        }, 20L, 20L);
        timers.put(arena.getName(), task);
    }

    private void cancelTimer(String arenaName) {
        BukkitTask task = timers.remove(arenaName);
        if (task != null) {
            task.cancel();
        }
    }

    public long secondsLeft(BlockedCombatArena arena) {
        if (arena.getGameEndMs() <= 0L) {
            return 0L;
        }
        return Math.max(0L, (arena.getGameEndMs() - System.currentTimeMillis() + 999L) / 1000L);
    }

    private void checkBounds(BlockedCombatArena arena) {
        int margin = regionMargin();
        for (UUID id : new ArrayList<>(arena.getPlayers())) {
            Player p = Bukkit.getPlayer(id);
            if (p == null || !p.isOnline()) {
                continue;
            }
            if (arena.getLives().getOrDefault(id, 0) <= 0) {
                continue;
            }
            Location loc = p.getLocation();
            boolean inside = loc.getWorld() != null
                    && loc.getWorld().equals(arena.getWorld())
                    && loc.getBlockX() >= arena.minX() - margin && loc.getBlockX() <= arena.maxX() + margin
                    && loc.getBlockZ() >= arena.minZ() - margin && loc.getBlockZ() <= arena.maxZ() + margin
                    && loc.getBlockY() >= arena.minY() && loc.getBlockY() <= arena.maxY()
                    && loc.getY() >= loc.getWorld().getMinHeight();
            if (!inside) {
                arena.getOutOfBounds().add(id);
                p.setHealth(0.0);
            }
        }
    }

    // ---------- 死亡 / 复活 / 淘汰 ----------

    /** @return true 表示是本场的死亡，调用方应吞掉原版死亡消息。 */
    public boolean handleDeath(Player p, Player killer) {
        UUID id = p.getUniqueId();
        BlockedCombatArena arena = arenaOf(id);
        if (arena == null || arena.getState() != BlockedCombatArena.State.RUNNING) {
            return false;
        }
        int before = arena.getLives().getOrDefault(id, 0);
        if (before <= 0) {
            return false;
        }
        int now = before - 1;
        arena.getLives().put(id, now);
        addStat("deaths", id);

        String name = coloredName(arena, id);
        boolean out = arena.getOutOfBounds().remove(id);
        String message;
        if (out) {
            message = name + " &f逃出了竞技场";
        } else if (killer != null && !killer.getUniqueId().equals(id)
                && isParticipant(arena, killer.getUniqueId())) {
            arena.getKills().merge(killer.getUniqueId(), 1, Integer::sum);
            addStat("kills", killer.getUniqueId());
            message = name + " &f被 " + coloredName(arena, killer.getUniqueId()) + " &f杀死了";
        } else {
            message = name + " &f死了";
        }
        broadcast(arena, message + " &7(剩余 " + Math.max(0, now) + " 命)");

        if (now <= 0) {
            eliminate(arena, p, false);
        }
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (p.isOnline() && p.isDead()) {
                p.spigot().respawn();
            }
        });
        checkElimination(arena);
        reportArena(arena);
        return true;
    }

    private void eliminate(BlockedCombatArena arena, Player p, boolean silent) {
        UUID id = p.getUniqueId();
        p.setFireTicks(0);
        p.setFallDistance(0f);
        HubAPI.setTabNameColor(id, "7");
        if (!silent) {
            broadcast(arena, "&8" + p.getName() + " 被淘汰了！");
        }
        if (arena.getMode() == BlockedCombatArena.Mode.TEAM) {
            int team = arena.getTeamOf().getOrDefault(id, -1);
            if (team >= 0 && !arena.getEliminatedTeams().contains(team)) {
                boolean anyAlive = false;
                for (UUID other : arena.getPlayers()) {
                    if (arena.getTeamOf().getOrDefault(other, -1) == team
                            && arena.getLives().getOrDefault(other, 0) > 0) {
                        anyAlive = true;
                        break;
                    }
                }
                if (!anyAlive) {
                    arena.getEliminatedTeams().add(team);
                    TeamColor color = TeamColor.byIndex(team);
                    broadcast(arena, color.colored(color.getDisplayName()) + " &c全员淘汰！");
                }
            }
        }
    }

    /** 死亡后的复活点；不在对局中返回 null。 */
    public Location respawnLocation(Player p) {
        BlockedCombatArena arena = arenaOf(p.getUniqueId());
        if (arena == null || arena.getState() != BlockedCombatArena.State.RUNNING) {
            return null;
        }
        Location spawn = arena.getSpawnOf().get(p.getUniqueId());
        if (arena.getLives().getOrDefault(p.getUniqueId(), 0) <= 0) {
            return spectatorSpot(arena);
        }
        if (spawn == null) {
            spawn = arena.getLobby();
        }
        if (spawn != null) {
            carveSpawn(spawn.getWorld(), spawn);
        }
        return spawn;
    }

    public void afterRespawn(Player p) {
        BlockedCombatArena arena = arenaOf(p.getUniqueId());
        if (arena == null || arena.getState() != BlockedCombatArena.State.RUNNING) {
            return;
        }
        if (arena.getLives().getOrDefault(p.getUniqueId(), 0) <= 0) {
            p.setGameMode(GameMode.SPECTATOR);
            Location spectator = spectatorSpot(arena);
            if (spectator != null) {
                p.teleport(spectator);
            }
            return;
        }
        p.setGameMode(GameMode.SURVIVAL);
        p.setInvulnerable(false);
        p.setHealth(maxHealth(p));
        p.setFoodLevel(20);
        p.setFireTicks(0);
        p.setFallDistance(0f);
        int seconds = respawnProtectionSeconds();
        if (seconds > 0) {
            p.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE,
                    seconds * 20, 4, false, false, true));
        }
    }

    public void checkElimination(BlockedCombatArena arena) {
        if (arena.getState() != BlockedCombatArena.State.RUNNING || arena.isFilling()) {
            return;
        }
        if (arena.getMode() == BlockedCombatArena.Mode.TEAM) {
            Set<Integer> active = new LinkedHashSet<>();
            for (UUID id : arena.getPlayers()) {
                if (arena.getLives().getOrDefault(id, 0) > 0) {
                    active.add(arena.getTeamOf().getOrDefault(id, -1));
                }
            }
            if (active.size() <= 1) {
                endGame(arena, false);
            }
        } else {
            int alive = 0;
            for (UUID id : arena.getPlayers()) {
                if (arena.getLives().getOrDefault(id, 0) > 0) {
                    alive++;
                }
            }
            if (alive <= 1) {
                endGame(arena, false);
            }
        }
    }

    // ---------- 画面 / 上报 ----------

    private void updateBoard(BlockedCombatArena arena) {
        List<UUID> viewers = new ArrayList<>(arena.getPlayers());
        List<LiveSidebar.Line> lines = new ArrayList<>();
        if (arena.getMode() == BlockedCombatArena.Mode.TEAM) {
            Map<Integer, List<UUID>> teams = new LinkedHashMap<>();
            for (UUID id : arena.getPlayers()) {
                teams.computeIfAbsent(arena.getTeamOf().getOrDefault(id, 0), k -> new ArrayList<>()).add(id);
            }
            for (Map.Entry<Integer, List<UUID>> entry : teams.entrySet()) {
                int team = entry.getKey();
                int totalLives = 0;
                int alive = 0;
                int kills = 0;
                for (UUID id : entry.getValue()) {
                    int life = arena.getLives().getOrDefault(id, 0);
                    totalLives += life;
                    if (life > 0) {
                        alive++;
                    }
                    kills += arena.getKills().getOrDefault(id, 0);
                }
                TeamColor color = TeamColor.byIndex(team);
                String text = color.colored(color.getDisplayName())
                        + " &7生命 &f" + totalLives + " &7人 &f" + alive + " &7击杀 &f" + kills;
                lines.add(new LiveSidebar.Line(text, totalLives * 100 + alive * 10 + Math.min(9, kills)));
            }
        } else {
            for (UUID id : arena.getPlayers()) {
                int life = arena.getLives().getOrDefault(id, 0);
                int kills = arena.getKills().getOrDefault(id, 0);
                String name = arena.getNames().getOrDefault(id, "?");
                String text = (life <= 0 ? "&8" : "&f") + name + " &7生命 &f" + life + " &7击杀 &f" + kills;
                lines.add(new LiveSidebar.Line(text, life * 100 + Math.min(99, kills)));
            }
        }
        String time = arena.getGameEndMs() > 0 ? " &7(" + formatSeconds(secondsLeft(arena)) + ")" : "";
        liveSidebar.update("blockedcombat:" + arena.getName(),
                "&6&l惊天矿工团" + time, viewers, lines);
    }

    public void reportArena(BlockedCombatArena arena) {
        boolean playing = arena.getState() == BlockedCombatArena.State.RUNNING;
        String extra = null;
        if (arena.isFilling()) {
            extra = "生成地图中";
        } else if (playing) {
            int alive = 0;
            for (UUID id : arena.getPlayers()) {
                if (arena.getLives().getOrDefault(id, 0) > 0) {
                    alive++;
                }
            }
            String time = arena.getGameEndMs() > 0 ? "剩余 " + formatSeconds(secondsLeft(arena)) + " · " : "";
            extra = time + alive + " 存活";
        }
        HubAPI.setArena(GAME, arena.getName(), playing ? GameState.PLAYING : GameState.WAITING,
                arena.getPlayers().size(), extra);
        HubAPI.setArenaSpectator(GAME, arena.getName(), spectatorSpot(arena));
    }

    public Location spectatorSpot(BlockedCombatArena arena) {
        if (arena.getSpectator() != null) {
            return arena.getSpectator();
        }
        if (!arena.hasGeometry()) {
            return null;
        }
        return new Location(arena.getWorld(),
                (arena.minX() + arena.maxX()) / 2.0 + 0.5,
                arena.maxY() + 8.0,
                (arena.minZ() + arena.maxZ()) / 2.0 + 0.5);
    }

    // ---------- 结算 ----------

    private static final class Score {
        final String label;
        final List<UUID> ids = new ArrayList<>();
        int lives;
        int alive;
        int kills;

        Score(String label) {
            this.label = label;
        }

        int score() {
            return lives * 10_000 + alive * 100 + Math.min(99, kills);
        }
    }

    private List<Score> rank(BlockedCombatArena arena) {
        List<Score> scores = new ArrayList<>();
        if (arena.getMode() == BlockedCombatArena.Mode.TEAM) {
            Map<Integer, Score> byTeam = new LinkedHashMap<>();
            for (UUID id : arena.getPlayers()) {
                int team = arena.getTeamOf().getOrDefault(id, 0);
                Score score = byTeam.computeIfAbsent(team,
                        t -> new Score(TeamColor.byIndex(t).colored(TeamColor.byIndex(t).getDisplayName())));
                score.ids.add(id);
                int life = arena.getLives().getOrDefault(id, 0);
                score.lives += life;
                if (life > 0) {
                    score.alive++;
                }
                score.kills += arena.getKills().getOrDefault(id, 0);
            }
            scores.addAll(byTeam.values());
        } else {
            for (UUID id : arena.getPlayers()) {
                Score score = new Score("&f" + arena.getNames().getOrDefault(id, "?"));
                score.ids.add(id);
                int life = arena.getLives().getOrDefault(id, 0);
                score.lives = life;
                score.alive = life > 0 ? 1 : 0;
                score.kills = arena.getKills().getOrDefault(id, 0);
                scores.add(score);
            }
        }
        scores.sort(Comparator.comparingInt(Score::score).reversed());
        return scores;
    }

    private void endGame(BlockedCombatArena arena, boolean timeUp) {
        if (arena.getState() != BlockedCombatArena.State.RUNNING) {
            return;
        }
        arena.setState(BlockedCombatArena.State.WAITING);
        cancelTimer(arena.getName());
        liveSidebar.hide("blockedcombat:" + arena.getName());

        List<Score> scores = rank(arena);
        broadcast(arena, "&b&l========== 惊天矿工团 结束 ==========");
        if (timeUp) {
            broadcast(arena, "&7时间到！按剩余生命和击杀数排名。");
        }
        if (scores.isEmpty()) {
            broadcast(arena, "&7没有玩家参与。");
        } else {
            int top = scores.get(0).score();
            List<Score> winners = new ArrayList<>();
            for (Score score : scores) {
                if (score.score() == top) {
                    winners.add(score);
                }
            }
            StringBuilder names = new StringBuilder();
            for (Score winner : winners) {
                if (names.length() > 0) {
                    names.append("&7、");
                }
                names.append(winner.label);
            }
            broadcast(arena, "&6&l获胜：" + names + " &7(生命 " + scores.get(0).lives
                    + " · 击杀 " + scores.get(0).kills + ")");

            List<UUID> firsts = new ArrayList<>();
            List<UUID> seconds = new ArrayList<>();
            List<UUID> thirds = new ArrayList<>();
            int firstScore = scores.get(0).score();
            int secondScore = Integer.MIN_VALUE;
            int thirdScore = Integer.MIN_VALUE;
            for (Score score : scores) {
                if (score.score() < firstScore) {
                    secondScore = score.score();
                    break;
                }
            }
            if (secondScore != Integer.MIN_VALUE) {
                for (Score score : scores) {
                    if (score.score() < secondScore) {
                        thirdScore = score.score();
                        break;
                    }
                }
            }
            for (Score score : scores) {
                int value = score.score();
                if (value == firstScore) {
                    firsts.addAll(score.ids);
                } else if (secondScore != Integer.MIN_VALUE && value == secondScore) {
                    seconds.addAll(score.ids);
                } else if (thirdScore != Integer.MIN_VALUE && value == thirdScore) {
                    thirds.addAll(score.ids);
                }
            }
            if (!seconds.isEmpty()) {
                broadcast(arena, "&e第二名：&f" + namesOf(arena, seconds));
            }
            if (!thirds.isEmpty()) {
                broadcast(arena, "&e第三名：&f" + namesOf(arena, thirds));
            }
            for (UUID id : firsts) {
                addStat("wins", id);
            }
            saveData();
            ArcadeBridge.report("blockedcombat", firsts, seconds, thirds);
        }
        for (UUID id : arena.getPlayers()) {
            addStat("games", id);
        }
        saveData();
        broadcast(arena, "&b===================================");

        releaseWorldRules(arena);
        Set<UUID> everyone = new LinkedHashSet<>(arena.getPlayers());
        for (UUID id : everyone) {
            playerArena.remove(id);
            HubAPI.clearGame(id);
            HubAPI.setTabNameColor(id, null);
            Player p = Bukkit.getPlayer(id);
            if (p != null && p.isOnline()) {
                if (p.isDead()) {
                    // 死亡事件里直接 respawn 不安全：下一 tick 再放出来再回大厅
                    Bukkit.getScheduler().runTask(plugin, () -> {
                        if (p.isOnline()) {
                            if (p.isDead()) {
                                p.spigot().respawn();
                            }
                            returnToLobby(p);
                        }
                    });
                } else {
                    returnToLobby(p);
                }
            }
        }
        arena.getPlayers().clear();
        arena.getNames().clear();
        arena.resetRoundState();
        arena.setFilling(false);
        reportArena(arena);
        updateWaitCountdown(arena);
    }

    /** 管理员强制结束。 */
    public boolean stop(BlockedCombatArena arena) {
        if (arena.getState() != BlockedCombatArena.State.RUNNING) {
            return false;
        }
        endGame(arena, false);
        ArcadeBridge.aborted("blockedcombat");
        return true;
    }

    private void returnToLobby(Player p) {
        p.setInvulnerable(false);
        p.setGameMode(GameMode.SURVIVAL);
        p.setHealth(maxHealth(p));
        p.setFoodLevel(20);
        p.setFireTicks(0);
        p.setFallDistance(0f);
        p.getInventory().clear();
        HubAPI.teleportToLobby(p);
    }

    // ---------- 世界规则 ----------

    private static final class WorldRuleBackup {
        final boolean pvp;
        final Difficulty difficulty;
        final Boolean fallDamage;
        final Boolean mobSpawning;
        final Boolean keepInventory;

        WorldRuleBackup(World world) {
            pvp = world.getPVP();
            difficulty = world.getDifficulty();
            fallDamage = world.getGameRuleValue(GameRule.FALL_DAMAGE);
            mobSpawning = world.getGameRuleValue(GameRule.DO_MOB_SPAWNING);
            keepInventory = world.getGameRuleValue(GameRule.KEEP_INVENTORY);
        }

        void apply(World world) {
            world.setPVP(true);
            world.setDifficulty(Difficulty.NORMAL);
            world.setGameRule(GameRule.FALL_DAMAGE, true);
            world.setGameRule(GameRule.DO_MOB_SPAWNING, false);
            world.setGameRule(GameRule.KEEP_INVENTORY, false);
        }

        void restore(World world) {
            world.setPVP(pvp);
            world.setDifficulty(difficulty);
            if (fallDamage != null) {
                world.setGameRule(GameRule.FALL_DAMAGE, fallDamage);
            }
            if (mobSpawning != null) {
                world.setGameRule(GameRule.DO_MOB_SPAWNING, mobSpawning);
            }
            if (keepInventory != null) {
                world.setGameRule(GameRule.KEEP_INVENTORY, keepInventory);
            }
        }
    }

    private void applyWorldRules(BlockedCombatArena arena) {
        World world = arena.getWorld();
        if (world == null) {
            return;
        }
        int refs = worldRefs.getOrDefault(world, 0);
        if (refs == 0) {
            WorldRuleBackup backup = new WorldRuleBackup(world);
            worldBackups.put(world, backup);
            backup.apply(world);
        }
        worldRefs.put(world, refs + 1);
    }

    private void releaseWorldRules(BlockedCombatArena arena) {
        World world = arena.getWorld();
        if (world == null) {
            return;
        }
        int refs = worldRefs.getOrDefault(world, 0);
        if (refs <= 1) {
            worldRefs.remove(world);
            WorldRuleBackup backup = worldBackups.remove(world);
            if (backup != null) {
                backup.restore(world);
            }
        } else {
            worldRefs.put(world, refs - 1);
        }
    }

    // ---------- 建场辅助 ----------

    public boolean createArena(String name) {
        if (!validName(name) || arenas.containsKey(name)) {
            return false;
        }
        BlockedCombatArena arena = new BlockedCombatArena(name);
        arenas.put(name, arena);
        saveAll();
        reportArena(arena);
        return true;
    }

    public boolean removeArena(String name) {
        BlockedCombatArena arena = arenas.get(name);
        if (arena == null || arena.getState() == BlockedCombatArena.State.RUNNING
                || arena.isFilling() || !arena.getPlayers().isEmpty()) {
            return false;
        }
        WaitCountdown countdown = waits.remove(name);
        if (countdown != null) {
            countdown.cancel();
        }
        cancelTimer(name);
        arenas.remove(name);
        HubAPI.removeArena(GAME, name);
        saveAll();
        return true;
    }

    public boolean renameArena(String oldName, String newName) {
        BlockedCombatArena arena = arenas.get(oldName);
        if (arena == null || !validName(newName) || arenas.containsKey(newName)
                || arena.getState() == BlockedCombatArena.State.RUNNING
                || arena.isFilling() || !arena.getPlayers().isEmpty()) {
            return false;
        }
        WaitCountdown countdown = waits.remove(oldName);
        if (countdown != null) {
            countdown.cancel();
        }
        cancelTimer(oldName);
        arenas.remove(oldName);
        arena.setName(newName);
        arenas.put(newName, arena);
        HubAPI.removeArena(GAME, oldName);
        saveAll();
        reportArena(arena);
        return true;
    }

    public static boolean validName(String name) {
        if (name == null || name.isEmpty() || name.length() > 20) {
            return false;
        }
        for (char c : name.toCharArray()) {
            if (!Character.isLetterOrDigit(c) && c != '_' && c != '-') {
                return false;
            }
        }
        return true;
    }

    /** @return 错误提示；null = 已添加。 */
    public String addSpawn(BlockedCombatArena arena, Location loc) {
        if (!arena.hasGeometry()) {
            return "先设置 /bc pos1 和 /bc pos2。";
        }
        if (!loc.getWorld().equals(arena.getWorld()) || !arena.contains(loc, -2)) {
            return "出生点要在场地区域内部（离边界至少 2 格）。";
        }
        if (loc.getBlockY() <= arena.minY() || loc.getBlockY() >= arena.maxY()) {
            return "出生点的 Y 要在区域内部（不能贴上下边界）。";
        }
        for (Location other : arena.getSpawns()) {
            if (BlockedCombatArena.tooClose(loc, other, MIN_SPAWN_DISTANCE)) {
                return "离已有出生点太近（至少 " + MIN_SPAWN_DISTANCE + " 格）。";
            }
        }
        arena.getSpawns().add(loc.clone());
        arena.setBuilt(false);
        saveAll();
        return null;
    }

    /** 自动生成一圈出生点，Y 取玩家脚下的高度。 */
    public List<Location> autoSpawns(BlockedCombatArena arena, int count, int y) {
        List<Location> out = new ArrayList<>();
        if (!arena.hasGeometry() || count <= 0) {
            return out;
        }
        int cx = (arena.minX() + arena.maxX()) / 2;
        int cz = (arena.minZ() + arena.maxZ()) / 2;
        int yy = Math.max(arena.minY() + 1, Math.min(arena.maxY() - 1, y));
        if (count == 1) {
            out.add(new Location(arena.getWorld(), cx + 0.5, yy, cz + 0.5));
            return out;
        }
        double rx = Math.max(2.0, (arena.maxX() - arena.minX()) / 2.0 - 2.0);
        double rz = Math.max(2.0, (arena.maxZ() - arena.minZ()) / 2.0 - 2.0);
        Set<String> used = new LinkedHashSet<>();
        for (int i = 0; i < count; i++) {
            double angle = 2 * Math.PI * i / count;
            int x = (int) Math.round(cx + rx * Math.cos(angle));
            int z = (int) Math.round(cz + rz * Math.sin(angle));
            x = Math.max(arena.minX() + 2, Math.min(arena.maxX() - 2, x));
            z = Math.max(arena.minZ() + 2, Math.min(arena.maxZ() - 2, z));
            String key = x + ":" + z;
            if (!used.add(key)) {
                x = Math.max(arena.minX() + 2, Math.min(arena.maxX() - 2, x + 1));
                key = x + ":" + z;
                used.add(key);
            }
            out.add(new Location(arena.getWorld(), x + 0.5, yy, z + 0.5));
        }
        return out;
    }

    public static boolean tooCloseToAny(Location loc, List<Location> spawns) {
        for (Location other : spawns) {
            if (BlockedCombatArena.tooClose(loc, other, MIN_SPAWN_DISTANCE)) {
                return true;
            }
        }
        return false;
    }

    /** /bc build：清空并生成一张随机预览图。 */
    public void buildPreview(Player p, BlockedCombatArena arena) {
        if (arena.getState() == BlockedCombatArena.State.RUNNING || arena.isFilling()) {
            msg(p, "&c对局进行中，不能重建场地。");
            return;
        }
        if (!arena.hasGeometry()) {
            msg(p, "&c先用 /bc pos1 和 /bc pos2 框出两个对角。");
            return;
        }
        if (arena.getSpawns().isEmpty()) {
            msg(p, "&c至少需要一个出生点：站到想要的位置输入 /bc spawn add，或 /bc spawn auto 4。");
            return;
        }
        if (lobbyInside(arena)) {
            msg(p, "&c等待点在场地区域里面，生成后会把它埋住。请先把 /bc lobby 设到场外。");
            return;
        }
        if (!arena.getPlayers().isEmpty()) {
            msg(p, "&c场上还有人，先让他们离开。");
            return;
        }
        if (arena.contains(p.getLocation(), 0)) {
            msg(p, "&c你站在场地里面，生成时会把你埋住。先走出去再 /bc build。");
            return;
        }
        beginFill(arena, arena.getRound(), () -> {
        }, true, p);
    }

    // ---------- 道具 ----------

    public void giveLeaveBed(Player p) {
        if (com.hub.room.GameDelegation.includesPlayer(p.getUniqueId())) {
            return;
        }
        ItemStack bed = new ItemStack(Material.RED_BED);
        ItemMeta meta = bed.getItemMeta();
        if (meta != null) {
            meta.displayName(Chat.noItalic(Chat.color("&c退出游戏 &7(右键)")));
            meta.getPersistentDataContainer().set(leaveBedKey, PersistentDataType.BYTE, (byte) 1);
            bed.setItemMeta(meta);
        }
        p.getInventory().setItem(8, bed);
    }

    public void giveStartPaper(Player p) {
        ItemStack paper = new ItemStack(Material.PAPER);
        ItemMeta meta = paper.getItemMeta();
        if (meta != null) {
            meta.displayName(Chat.noItalic(Chat.color("&a&l开始游戏 &7(右键)")));
            meta.getPersistentDataContainer().set(startPaperKey, PersistentDataType.BYTE, (byte) 1);
            paper.setItemMeta(meta);
        }
        p.getInventory().setItem(4, paper);
    }

    public boolean isLeaveBed(ItemStack item) {
        return marked(item, leaveBedKey);
    }

    public boolean isStartPaper(ItemStack item) {
        return marked(item, startPaperKey);
    }

    private boolean marked(ItemStack item, NamespacedKey key) {
        if (item == null || !item.hasItemMeta()) {
            return false;
        }
        ItemMeta meta = item.getItemMeta();
        return meta != null && meta.getPersistentDataContainer().has(key, PersistentDataType.BYTE);
    }

    public void handleStartPaper(Player p) {
        BlockedCombatArena arena = arenaOf(p.getUniqueId());
        if (arena == null || arena.getState() != BlockedCombatArena.State.WAITING) {
            return;
        }
        if (!p.isOp() && !p.hasPermission("bc.admin")) {
            msg(p, "&c只有管理员（OP 或 bc.admin）可以开始。");
            return;
        }
        start(p, arena.getName());
    }

    // ---------- 战绩 ----------

    public int getStat(String key, UUID id) {
        return data == null ? 0 : data.getInt(key + "." + id, 0);
    }

    private void addStat(String key, UUID id) {
        if (data == null || id == null) {
            return;
        }
        data.set(key + "." + id, getStat(key, id) + 1);
    }

    public void resetStats() {
        if (data != null) {
            data.set("wins", null);
            data.set("kills", null);
            data.set("deaths", null);
            data.set("games", null);
            saveData();
        }
    }

    private void saveData() {
        if (data == null) {
            return;
        }
        try {
            PlayerStats.save(NAMESPACE, data);
        } catch (IOException ex) {
            plugin.getLogger().warning("保存玩家记录失败：" + ex.getMessage());
        }
    }

    // ---------- 工具 ----------

    public boolean isParticipant(BlockedCombatArena arena, UUID id) {
        return arena != null && arena.getPlayers().contains(id);
    }

    private boolean lobbyInside(BlockedCombatArena arena) {
        return arena.getLobby() != null && arena.contains(arena.getLobby(), 0);
    }

    private String coloredName(BlockedCombatArena arena, UUID id) {
        String name = arena.getNames().getOrDefault(id, "?");
        if (arena.getMode() == BlockedCombatArena.Mode.TEAM) {
            int team = arena.getTeamOf().getOrDefault(id, 0);
            return TeamColor.byIndex(team).colored(name);
        }
        return "&f" + name;
    }

    private String namesOf(BlockedCombatArena arena, Collection<UUID> ids) {
        StringBuilder sb = new StringBuilder();
        for (UUID id : ids) {
            if (sb.length() > 0) {
                sb.append("&7、&f");
            }
            sb.append(coloredName(arena, id));
        }
        return sb.toString();
    }

    private double maxHealth(Player p) {
        try {
            if (p.getAttribute(Attribute.MAX_HEALTH) != null) {
                return p.getAttribute(Attribute.MAX_HEALTH).getValue();
            }
        } catch (Throwable ignored) {
            // 老版本属性名不同：退回 20
        }
        return 20.0;
    }

    public String formatSeconds(long seconds) {
        long m = seconds / 60;
        long s = seconds % 60;
        return String.format(Locale.ROOT, "%d:%02d", m, s);
    }

    // ---------- 方块池 ----------

    private static final class BlockPool {
        final Material[] materials;
        final double[] cumulative;
        final double total;

        BlockPool(Material[] materials, double[] weights) {
            this.materials = materials;
            this.cumulative = new double[weights.length];
            double sum = 0;
            for (int i = 0; i < weights.length; i++) {
                sum += weights[i];
                cumulative[i] = sum;
            }
            this.total = sum;
        }

        Material pick(Random random) {
            if (materials.length == 0 || total <= 0) {
                return Material.STONE;
            }
            double value = random.nextDouble() * total;
            for (int i = 0; i < cumulative.length; i++) {
                if (value < cumulative[i]) {
                    return materials[i];
                }
            }
            return materials[materials.length - 1];
        }
    }

    private BlockPool buildPool(String path, String[] fallback) {
        List<Material> materials = new ArrayList<>();
        List<Double> weights = new ArrayList<>();
        ConfigurationSection sec = plugin.getConfig().getConfigurationSection(path);
        if (sec != null) {
            for (String key : sec.getKeys(false)) {
                Material material = Material.matchMaterial(key.toUpperCase(Locale.ROOT));
                if (material == null || !material.isBlock() || material.isAir()
                        || material == Material.BEDROCK) {
                    continue;
                }
                double weight = sec.getDouble(key, 1.0);
                if (weight <= 0) {
                    continue;
                }
                materials.add(material);
                weights.add(weight);
            }
        }
        if (materials.isEmpty()) {
            for (String name : fallback) {
                Material material = Material.matchMaterial(name);
                if (material != null && material.isBlock() && !material.isAir()) {
                    materials.add(material);
                    weights.add(1.0);
                }
            }
        }
        double[] weightArray = new double[weights.size()];
        for (int i = 0; i < weights.size(); i++) {
            weightArray[i] = weights.get(i);
        }
        return new BlockPool(materials.toArray(new Material[0]), weightArray);
    }

    private Map<Material, Integer> buildBarrelLoot() {
        Map<Material, Integer> loot = new LinkedHashMap<>();
        ConfigurationSection sec = plugin.getConfig().getConfigurationSection("barrel-loot");
        if (sec != null) {
            for (String key : sec.getKeys(false)) {
                Material material = Material.matchMaterial(key.toUpperCase(Locale.ROOT));
                if (material == null || material.isAir()) {
                    continue;
                }
                int amount = Math.max(1, Math.min(64, sec.getInt(key, 1)));
                loot.put(material, amount);
            }
        }
        if (loot.isEmpty()) {
            loot.put(Material.NETHERITE_UPGRADE_SMITHING_TEMPLATE, 1);
            loot.put(Material.BLAZE_ROD, 2);
            loot.put(Material.NETHER_WART, 2);
        }
        return loot;
    }

    // ---------- 消息 ----------

    public void broadcast(BlockedCombatArena arena, String message) {
        for (UUID id : arena.getPlayers()) {
            Player p = Bukkit.getPlayer(id);
            if (p != null && p.isOnline()) {
                Chat.send(p, message);
            }
        }
    }

    public void msg(Player p, String message) {
        Chat.send(p, message);
    }

    public void msg(org.bukkit.command.CommandSender sender, String message) {
        Chat.send(sender, message);
    }
}
