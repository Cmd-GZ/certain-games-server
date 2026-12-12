package com.hub.room;

import com.hub.api.CombatRule;
import com.hub.api.CombatRules;
import com.hub.diagnostics.Failures;
import com.hub.diagnostics.TickWatchdog;
import com.hub.region.ArenaRegion;
import com.hub.region.RegionRegistry;
import com.hub.world.WorldNames;
import io.papermc.paper.math.Position;
import org.bukkit.Bukkit;
import org.bukkit.Difficulty;
import org.bukkit.GameRule;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * 房间引擎：模板 → 实例世界 → 回收。
 *
 * <p>设计见 {@code docs/房间与世界架构.md} 与 {@code docs/房间创建性能与模板区块裁切.md}。
 *
 * <p><b>三条实现铁律</b>（都在 AGENTS.md 里）：
 * <ol>
 *   <li>复制只允许 {@code --reflink=auto} 或 {@code --reflink=never}，<b>绝不能用 {@code always}</b>
 *       （生产机是 ext4，用 {@code always} 会直接失败）；</li>
 *   <li>复制后必须删世界身份（{@code data/paper/metadata.dat} / {@code session.lock} / {@code level.dat_old}），
 *       否则 Paper 报 {@code is a duplicate of another world}；</li>
 *   <li>{@code createWorld} / {@code unloadWorld} 只能在主线程。</li>
 * </ol>
 */
public final class RoomManager {

    /** 房间里的一个"场地槽"：属于某个子游戏的一块区域 + 它所在的世界实例。 */
    public record ArenaSlot(String arenaName, World world, GameMap.RegionPlan plan) {
    }

    /** 正在后台复制/加载中的房间预留记录（计入全服与单游戏配额，防止并发建房撞名或超配）。 */
    public record PendingRoom(String roomId, String gameKey, String mapName,
                              List<String> worldNames, long createdAt) {
        public PendingRoom {
            gameKey = gameKey == null ? "" : gameKey;
            mapName = mapName == null ? "" : mapName;
            worldNames = worldNames == null ? List.of() : List.copyOf(worldNames);
        }
    }

    /** 房间里的一个世界实例：从某个模板复制出来、按某张地图的计划初始化。 */
    public static final class WorldInstance {
        public final String templateKey;
        /** 该世界要用的区域与规则（来自 {@link GameMap.WorldPlan}）；旧路径可能为 null。 */
        public final GameMap.WorldPlan plan;
        public World world;

        public WorldInstance(String templateKey, GameMap.WorldPlan plan, World world) {
            this.templateKey = templateKey;
            this.plan = plan;
            this.world = world;
        }
    }

    /** 一个房间实例。 */
    public static final class Room {
        public final String roomId;
        public WorldTemplate template;
        private String arena = "";
        public World world;
        public final long createdAt = System.currentTimeMillis();
        public long lastActiveAt = System.currentTimeMillis();
        private boolean deleting;
        private boolean closing;
        private String game = "";
        private String map = "";
        private Map<String, String> policy = Map.of();
        private CombatRule combatRule = CombatRule.DEFAULT;
        private final List<WorldInstance> instances = new ArrayList<>();
        private Location entry;
        private volatile RoomCreateTrace createTrace;

        Room(String roomId, WorldTemplate template) {
            this.roomId = roomId;
            this.template = template;
        }

        /** 这个房间服务模板世界里的哪张地图（空串 = 整个世界算一张图）。只读。 */
        public String arena() {
            return arena;
        }

        /** 这张房间的策略（来自地图的 {@code policy:} 段），只读；读不到就返回 fallback。 */
        public String policy(String key, String fallback) {
            return policy == null ? fallback : policy.getOrDefault(key, fallback);
        }

        public CombatRule combatRule() {
            return combatRule;
        }

        void setPolicy(Map<String, String> p, CombatRule combatRule) {
            this.combatRule = combatRule;
            Map<String, String> copy = new LinkedHashMap<>();
            if (p != null) {
                copy.putAll(p);
            }
            copy.put("combat", combatRule.id());
            this.policy = Map.copyOf(copy);
        }

        void setArena(String arenaName) {
            this.arena = arenaName == null ? "" : arenaName;
        }

        public boolean acceptingPlayers() {
            return !closing && !deleting;
        }

        public String game() {
            return game;
        }

        public String map() {
            return map;
        }

        void setGameAndMap(String gameKey, String mapName) {
            this.game = gameKey == null ? "" : gameKey;
            this.map = mapName == null ? "" : mapName;
        }

        /** 世界实例列表（只读视图）。外部不得直接增删，只有框架在建房/回滚时改。 */
        public List<WorldInstance> instances() {
            return Collections.unmodifiableList(instances);
        }

        void addInstance(WorldInstance wi) {
            instances.add(wi);
        }

        void clearInstances() {
            instances.clear();
        }

        /** 入口点（只读）。可能为 null（地图没声明、也推导不出来）。 */
        public Location entry() {
            return entry;
        }

        /** 由框架在建房时写入一次；已经写过就忽略并告警（防止被"后来者"覆盖）。 */
        void setEntryOnce(Location loc) {
            if (this.entry != null && loc != null) {
                if (plugin != null) {
                    plugin.getLogger().warning("[房间] " + roomId + " 的入口点被重复设置，已忽略后一次"
                            + "（房间数据只允许地图声明写入）");
                }
                return;
            }
            this.entry = loc;
        }

        /** 本次建房（及首次进房）的全链路追踪快照；旧状态或未记录时可能为 null。 */
        public RoomCreateTrace createTrace() {
            return createTrace;
        }

        void setCreateTrace(RoomCreateTrace trace) {
            this.createTrace = trace;
        }

        /** 某个模板键对应的世界实例（多世界房间按模板键取）。 */
        public WorldInstance instanceOf(String templateKey) {
            for (WorldInstance wi : instances) {
                if (wi.templateKey.equals(templateKey)) {
                    return wi;
                }
            }
            return null;
        }

        /** 这张房间（这套地图）里，属于某个子游戏的场地清单。 */
        public List<ArenaSlot> arenasOf(String gameKey) {
            List<ArenaSlot> out = new ArrayList<>();
            for (WorldInstance wi : instances) {
                if (wi.plan == null || wi.world == null) {
                    continue;
                }
                for (GameMap.RegionPlan rp : wi.plan.regions()) {
                    if (gameKey != null && gameKey.equals(rp.gameOr(game))) {
                        out.add(new ArenaSlot(rp.name(), wi.world, rp));
                    }
                }
            }
            return out;
        }

        /** 这张地图里出现的所有子游戏（派对按它来排关卡）。 */
        public List<String> subGames() {
            LinkedHashSet<String> seen = new LinkedHashSet<>();
            for (WorldInstance wi : instances) {
                if (wi.plan == null) {
                    continue;
                }
                for (GameMap.RegionPlan rp : wi.plan.regions()) {
                    String g = rp.gameOr(game);
                    if (g != null && !g.isBlank() && !g.equalsIgnoreCase(game)) {
                        seen.add(g);
                    }
                }
            }
            return new ArrayList<>(seen);
        }

        /** 所有世界实例里的世界（含主世界）。 */
        public List<World> allWorlds() {
            List<World> out = new ArrayList<>();
            for (WorldInstance wi : instances) {
                if (wi.world != null) {
                    out.add(wi.world);
                }
            }
            if (out.isEmpty() && world != null) {
                out.add(world);
            }
            return out;
        }

        /** 世界里的人（含旁观）。 */
        public int playerCount() {
            return allWorlds().stream().mapToInt(instance -> instance.getPlayers().size()).sum();
        }

        public long ageSeconds() {
            return (System.currentTimeMillis() - createdAt) / 1000L;
        }

        public long idleSeconds() {
            return (System.currentTimeMillis() - lastActiveAt) / 1000L;
        }

        public String describe() {
            String sg = subGames().isEmpty() ? "" : " 子游戏=" + subGames();
            String tplKey = template == null ? "-" : template.key();
            return roomId + " ← " + tplKey
                    + " [" + (world == null ? "未加载" : world.getName()) + "]"
                    + (arena() == null || arena().isBlank() ? "" : " 地图=" + arena())
                    + " 人=" + playerCount() + " 年龄=" + ageSeconds() + "s 空置=" + idleSeconds() + "s"
                    + " 战斗=" + combatRule.id() + sg;
        }
    }

    /** 单个计划世界的预检上下文（主线程校验完成、传给后台复制使用）。 */
    private record PlannedWorld(
            GameMap.WorldPlan plan,
            WorldTemplate template,
            String worldName,
            File destDir,
            boolean useMca,
            Set<McaRegionFile.RegionCoord> selectedRegions
    ) {
    }

    /** 单个世界后台复制完成的产物。 */
    private record CopiedWorld(
            PlannedWorld planned,
            TemplateCropper.CopyResult copyResult,
            long copyNanos
    ) {
    }

    /** 地图建房的主线程预检 + 预留结果。 */
    private record MapReservation(
            String roomId,
            CombatRule combatRule,
            List<String> worldNames,
            List<PlannedWorld> plannedWorlds,
            List<ArenaRegion> regions,
            ExecutorService executor,
            String failureReason
    ) {
        static MapReservation error(String reason) {
            return new MapReservation(null, null, List.of(), List.of(), List.of(), null, reason);
        }

        boolean ok() {
            return failureReason == null;
        }
    }

    private static final String TEMPLATE_DIR_NAME = "dimensions/minecraft";

    private static final Map<String, WorldTemplate> TEMPLATES = new LinkedHashMap<>();
    private static final Map<String, Room> ROOMS = new LinkedHashMap<>();
    /** 世界名 -> 它所属的房间（房间名与世界名已解耦，按世界名也要能查到）。 */
    private static final Map<String, Room> WORLD_INDEX = new LinkedHashMap<>();
    /** 正在后台创建中的房间预留（计入配额）。 */
    private static final Map<String, PendingRoom> PENDING_ROOMS = new LinkedHashMap<>();
    /** 正在后台创建中的目标世界名集合（防并发撞名）。 */
    private static final Set<String> PENDING_WORLDS = new LinkedHashSet<>();
    /** 正在后台异步删除目录的世界名集合（删除未完成前禁止重用同名世界）。 */
    private static final Set<String> DELETING_WORLDS = ConcurrentHashMap.newKeySet();

    private static final AtomicInteger COPY_THREAD_SEQ = new AtomicInteger(0);
    private static final AtomicInteger DELETE_THREAD_SEQ = new AtomicInteger(0);

    private static JavaPlugin plugin;
    private static BukkitTask reaper;
    private static volatile ExecutorService copyExecutor;
    private static volatile ExecutorService deleteExecutor;

    private static int maxRooms;
    private static int maxPerGame = 8;
    private static long idleSeconds = 300;
    private static volatile int copyConcurrency = 2;
    private static volatile String copyMode = "full";
    private static volatile String reflinkMode = "auto";
    private static volatile int defaultBufferBlocks = 128;
    private static volatile String cachedFileStoreType = "unknown";
    private static volatile boolean ready;

    private RoomManager() {
    }

    // ---------- 初始化与关闭 ----------

    /** 在 MiniGameLib 的 onEnable 里调。读 templates.yml，起后台复制/删除池与回收任务。 */
    public static synchronized void init(JavaPlugin lib) {
        plugin = lib;
        TEMPLATES.clear();
        ROOMS.clear();
        WORLD_INDEX.clear();
        PENDING_ROOMS.clear();
        PENDING_WORLDS.clear();
        TemplateCropper.clearCache();
        ready = false;

        shutdownExecutorQuietly(copyExecutor, false);
        copyExecutor = null;
        shutdownExecutorQuietly(deleteExecutor, false);
        deleteExecutor = null;

        try {
            try {
                GameMaps.load(lib);
            } catch (RuntimeException ex) {
                Failures.recordAndWarn("MiniGameLib.maps.yml", ex);
            }
            File cfgFile = new File(lib.getDataFolder(), "templates.yml");
            if (!cfgFile.isFile()) {
                lib.saveResource("templates.yml", false);
            }
            YamlConfiguration cfg = YamlConfiguration.loadConfiguration(cfgFile);

            ConfigurationSection limits = cfg.getConfigurationSection("limits");
            if (limits != null) {
                maxRooms = limits.getInt("max-rooms", 0);   // <= 0 表示不限制
                maxPerGame = Math.max(1, limits.getInt("max-per-game", 8));
                idleSeconds = Math.max(60, limits.getLong("idle-seconds", 300));
            }
            parseCopySection(cfg.getConfigurationSection("copy"), lib);

            ConfigurationSection ts = cfg.getConfigurationSection("templates");
            File base = worldDimDir();
            cachedFileStoreType = detectFileStoreType(base);
            if (ts != null) {
                for (String key : ts.getKeys(false)) {
                    ConfigurationSection t = ts.getConfigurationSection(key);
                    if (t == null) {
                        continue;
                    }
                    String folder = t.getString("folder", WorldNames.TEMPLATE + WorldNames.sanitize(key));
                    File dir = new File(base, folder);
                    TEMPLATES.put(key, new WorldTemplate(key, folder, dir));
                    if (!dir.isDirectory()) {
                        lib.getLogger().warning("[房间] 模板 " + key + " 的目录不存在：" + dir.getPath());
                    }
                }
            }

            copyExecutor = newCopyExecutor(copyConcurrency);
            deleteExecutor = newDeleteExecutor();
            ready = true;

            lib.getLogger().info("[房间] 模板 " + TEMPLATES.size() + " 个，"
                    + "上限：全服 " + (maxRooms <= 0 ? "不限" : maxRooms) + " / 每游戏 " + maxPerGame
                    + "，空置 " + idleSeconds + "s 回收，"
                    + "复制：mode=" + copyMode + " reflink=" + reflinkMode
                    + " concurrency=" + copyConcurrency + " buffer=" + defaultBufferBlocks
                    + " fs=" + cachedFileStoreType
                    + "。世界目录：" + base.getPath());

            if (reaper == null || reaper.isCancelled()) {
                reaper = Bukkit.getScheduler().runTaskTimer(lib, RoomManager::reapQuietly, 20L * 60, 20L * 60);
            }
        } catch (Throwable ex) {
            Failures.recordAndWarn("RoomManager.init", ex);
        }
    }

    /** 关服：卸载所有房间的全部世界实例，停止后台复制/删除线程池。 */
    public static void shutdown() {
        ExecutorService copyExec;
        ExecutorService delExec;
        List<Room> roomsToUnload;
        synchronized (RoomManager.class) {
            ready = false;
            if (reaper != null) {
                reaper.cancel();
                reaper = null;
            }
            copyExec = copyExecutor;
            copyExecutor = null;
            delExec = deleteExecutor;
            deleteExecutor = null;
            roomsToUnload = new ArrayList<>(ROOMS.values());
            ROOMS.clear();
            WORLD_INDEX.clear();
            TEMPLATES.clear();
        }
        // 释放类锁后再等待复制线程退出：被中断的复制线程收尾会调 releasePending(...) 抢同一把类锁，
        // 若持锁 awaitTermination 会互相等待直到 3 秒超时。
        shutdownExecutorQuietly(copyExec, true);

        for (Room room : roomsToUnload) {
            for (World w : room.allWorlds()) {
                try {
                    if (w != null && Bukkit.getWorld(w.getUID()) == w) {
                        Bukkit.unloadWorld(w, false);
                    }
                } catch (RuntimeException ex) {
                    Failures.record("RoomManager.shutdown-unload/" + room.roomId, ex);
                }
            }
        }

        shutdownExecutorQuietly(delExec, false);

        synchronized (RoomManager.class) {
            PENDING_ROOMS.clear();
            PENDING_WORLDS.clear();
            TemplateCropper.clearCache();
        }
    }

    // ---------- 复制配置查询与热重载/诊断切换（只读磁盘，绝不回写 templates.yml，守 R2） ----------

    public static String copyMode() {
        return copyMode;
    }

    public static String reflinkMode() {
        return reflinkMode;
    }

    public static int copyConcurrency() {
        return copyConcurrency;
    }

    public static int defaultBufferBlocks() {
        return defaultBufferBlocks;
    }

    public static String fileStoreType() {
        String cached = cachedFileStoreType;
        if (!"unknown".equals(cached)) {
            return cached;
        }
        try {
            if (Bukkit.getServer() != null) {
                String detected = detectFileStoreType(worldDimDir());
                cachedFileStoreType = detected;
                return detected;
            }
        } catch (Throwable ignored) {
            // 离线自检无 Bukkit 运行时
        }
        return "unknown";
    }

    /** 重新读取 {@code templates.yml} 的 {@code copy:} 段并清裁切清单缓存（不写盘，守 R2）。 */
    public static synchronized void reloadCopyConfig() {
        if (plugin == null) {
            return;
        }
        File cfgFile = new File(plugin.getDataFolder(), "templates.yml");
        if (!cfgFile.isFile()) {
            return;
        }
        int prevConcurrency = copyConcurrency;
        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(cfgFile);
        parseCopySection(cfg.getConfigurationSection("copy"), plugin);
        TemplateCropper.clearCache();
        if (ready && prevConcurrency != copyConcurrency) {
            ExecutorService old = copyExecutor;
            copyExecutor = newCopyExecutor(copyConcurrency);
            if (old != null) {
                old.shutdown();
            }
        }
        log("[房间] 已重载复制配置：mode=" + copyMode + " reflink=" + reflinkMode
                + " concurrency=" + copyConcurrency + " buffer=" + defaultBufferBlocks);
    }

    /** 运行期内存切换复制模式（仅允许 {@code full} / {@code mca}，不落盘，用于基准对比与诊断）。 */
    public static synchronized boolean setCopyMode(String mode) {
        if (mode == null) {
            return false;
        }
        String norm = mode.trim().toLowerCase(Locale.ROOT);
        if (!"full".equals(norm) && !"mca".equals(norm)) {
            return false;
        }
        copyMode = norm;
        return true;
    }

    /** 运行期内存切换 reflink 模式（仅允许 {@code auto} / {@code never}，严禁 {@code always}，不落盘）。 */
    public static synchronized boolean setReflinkMode(String mode) {
        if (mode == null) {
            return false;
        }
        String norm = mode.trim().toLowerCase(Locale.ROOT);
        if (!"auto".equals(norm) && !"never".equals(norm)) {
            return false;
        }
        reflinkMode = norm;
        return true;
    }

    private static void parseCopySection(ConfigurationSection copy, JavaPlugin lib) {
        int conc = 2;
        String mode = "full";
        String reflink = "auto";
        int buf = 128;
        if (copy != null) {
            conc = Math.max(1, Math.min(8, copy.getInt("concurrency", 2)));

            String rawMode = copy.getString("mode", "full");
            String normMode = rawMode == null ? "full" : rawMode.trim().toLowerCase(Locale.ROOT);
            if ("full".equals(normMode) || "mca".equals(normMode)) {
                mode = normMode;
            } else if (lib != null) {
                lib.getLogger().warning("[房间] templates.yml 的 copy.mode=" + rawMode
                        + " 无效（仅支持 full / mca），已回退 full");
            }

            String rawReflink = copy.getString("reflink", "auto");
            String normReflink = rawReflink == null ? "auto" : rawReflink.trim().toLowerCase(Locale.ROOT);
            if ("auto".equals(normReflink) || "never".equals(normReflink)) {
                reflink = normReflink;
            } else if (lib != null) {
                lib.getLogger().warning("[房间] templates.yml 的 copy.reflink=" + rawReflink
                        + " 不允许（仅支持 auto / never，严禁 always），已回退 auto");
            }

            buf = Math.max(0, copy.getInt("default-buffer-blocks", 128));
        }
        copyConcurrency = conc;
        copyMode = mode;
        reflinkMode = reflink;
        defaultBufferBlocks = buf;
    }

    private static ExecutorService newCopyExecutor(int concurrency) {
        int threads = Math.max(1, Math.min(8, concurrency));
        return Executors.newFixedThreadPool(threads, r -> {
            Thread t = new Thread(r, "room-copy-" + COPY_THREAD_SEQ.incrementAndGet());
            t.setDaemon(true);
            return t;
        });
    }

    private static ExecutorService newDeleteExecutor() {
        return Executors.newFixedThreadPool(2, r -> {
            Thread t = new Thread(r, "room-delete-" + DELETE_THREAD_SEQ.incrementAndGet());
            t.setDaemon(true);
            return t;
        });
    }

    private static void shutdownExecutorQuietly(ExecutorService exec, boolean cancelRunning) {
        if (exec == null) {
            return;
        }
        if (cancelRunning) {
            exec.shutdownNow();
        } else {
            exec.shutdown();
        }
        try {
            if (!exec.awaitTermination(3L, TimeUnit.SECONDS)) {
                exec.shutdownNow();
            }
        } catch (InterruptedException ex) {
            exec.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    private static String detectFileStoreType(File dir) {
        if (dir == null) {
            return "unknown";
        }
        try {
            Path p = dir.toPath();
            if (!Files.exists(p) && p.getParent() != null) {
                p = p.getParent();
            }
            if (Files.exists(p)) {
                String type = Files.getFileStore(p).type();
                if (type != null && !type.isBlank()) {
                    return type;
                }
            }
        } catch (Throwable ex) {
            Failures.record("RoomManager.fileStoreType", ex);
        }
        return "unknown";
    }

    // ---------- 查询 ----------

    public static boolean isReady() {
        return ready;
    }

    public static synchronized List<WorldTemplate> templates() {
        return new ArrayList<>(TEMPLATES.values());
    }

    public static synchronized WorldTemplate template(String key) {
        return key == null ? null : TEMPLATES.get(key);
    }

    public static synchronized List<Room> rooms() {
        return new ArrayList<>(ROOMS.values());
    }

    /** 按房间名或世界名取房间。 */
    public static synchronized Room room(String roomIdOrWorld) {
        if (roomIdOrWorld == null) {
            return null;
        }
        Room r = ROOMS.get(roomIdOrWorld);
        return r != null ? r : WORLD_INDEX.get(roomIdOrWorld);
    }

    public static synchronized int roomCount() {
        return ROOMS.size();
    }

    public static synchronized int roomCountOf(String gameKey) {
        if (gameKey == null) {
            return 0;
        }
        int n = 0;
        for (Room r : ROOMS.values()) {
            if (gameKey.equals(r.game())) {
                n++;
            }
        }
        return n;
    }

    /** 当前正在后台创建中的房间总数（计入配额，供 {@code /hub doctor} 与 {@code /hub room} 展示）。 */
    public static synchronized int pendingCount() {
        return PENDING_ROOMS.size();
    }

    /** 某个游戏当前正在后台创建中的房间数（计入单游戏配额）。 */
    public static synchronized int pendingCountOf(String gameKey) {
        if (gameKey == null) {
            return 0;
        }
        int n = 0;
        for (PendingRoom pr : PENDING_ROOMS.values()) {
            if (gameKey.equals(pr.gameKey())) {
                n++;
            }
        }
        return n;
    }

    /** 当前正在后台创建中的房间预留快照列表。 */
    public static synchronized List<PendingRoom> pendingRooms() {
        return new ArrayList<>(PENDING_ROOMS.values());
    }

    /** 当前正在后台异步删除目录中的世界数（诊断用）。 */
    public static int deletingWorldCount() {
        return DELETING_WORLDS.size();
    }

    /** 某个模板当前存活房间的唯一世界（多房间时返回 null）。 */
    public static synchronized World worldOfTemplate(String templateKey) {
        if (templateKey == null) {
            return null;
        }
        World match = null;
        for (Room room : ROOMS.values()) {
            var instance = room.instanceOf(templateKey);
            World candidate = instance != null ? instance.world
                    : room.template != null && room.template.key().equals(templateKey) ? room.world : null;
            if (candidate != null) {
                if (match != null) {
                    return null;
                }
                match = candidate;
            }
        }
        return match;
    }

    /** 指定房间的世界（D22：多房间时唯一正确的解析）。没有这个房间返回 null。 */
    public static synchronized World worldOfRoom(String roomId) {
        if (roomId == null) {
            return null;
        }
        Room room = ROOMS.get(roomId);
        return room == null ? null : room.world;
    }

    /** 某个游戏当前唯一活跃的房间；0 个或多个都返回 null。 */
    public static synchronized Room activeFor(String gameKey) {
        if (gameKey == null) {
            return null;
        }
        Room only = null;
        int n = 0;
        for (Room room : ROOMS.values()) {
            if (room.world != null && gameKey.equals(room.game())) {
                only = room;
                n++;
            }
        }
        return n == 1 ? only : null;
    }

    /** 房间世界名 → 模板键；不是房间世界则返回 {@code null}。 */
    public static synchronized String templateKeyOfRoomWorld(String worldName) {
        if (worldName == null) {
            return null;
        }
        Room room = room(worldName);
        if (room == null) {
            return null;
        }
        for (WorldInstance instance : room.instances()) {
            if (instance.world != null && worldName.equals(instance.world.getName())) {
                return instance.templateKey;
            }
        }
        return room.template == null ? null : room.template.key();
    }

    /** 供 {@link RoomCreateMetrics#recordFirstJoin} 回写更新后的追踪快照。 */
    static void attachUpdatedTrace(String roomId, RoomCreateTrace trace) {
        if (roomId == null || trace == null) {
            return;
        }
        Room r;
        synchronized (RoomManager.class) {
            r = ROOMS.get(roomId);
        }
        if (r != null) {
            r.setCreateTrace(trace);
        }
    }

    private static File worldDimDir() {
        for (World w : Bukkit.getWorlds()) {
            File folder = w.getWorldFolder();
            File parent = folder == null ? null : folder.getParentFile();
            if (parent != null && "minecraft".equals(parent.getName())
                    && parent.getParentFile() != null
                    && "dimensions".equals(parent.getParentFile().getName())) {
                if (parent.isDirectory()) {
                    return parent;
                }
            }
        }
        File container = Bukkit.getWorldContainer();
        String level = Bukkit.getWorlds().isEmpty() ? "world" : Bukkit.getWorlds().get(0).getName();
        for (File candidate : new File[]{
                new File(container, level + "/" + TEMPLATE_DIR_NAME),
                new File(container, TEMPLATE_DIR_NAME)}) {
            if (candidate.isDirectory()) {
                return candidate;
            }
        }
        File fallback = new File(container, level + "/" + TEMPLATE_DIR_NAME);
        fallback.mkdirs();
        return fallback;
    }

    // ---------- 按地图异步创建（新主路径：校验预留主线程 → 有界并发后台复制 → 主线程加载与发布） ----------

    public static void createForMapAsync(GameMap map, String desiredId, Consumer<Room> done) {
        createForMapAsync(map, desiredId, "async", (room, err) -> {
            if (done != null) {
                done.accept(room);
            }
        });
    }

    public static void createForMapAsync(GameMap map, String desiredId, String source, Consumer<Room> done) {
        createForMapAsync(map, desiredId, source, (room, err) -> {
            if (done != null) {
                done.accept(room);
            }
        });
    }

    /**
     * 按地图**异步**建房：
     * <ol>
     *   <li>主线程 upfront 校验就绪、配额（含待创建房间）、模板目录、房间/世界名冲突、区域合法性与不重叠，并原子预留；</li>
     *   <li>后台有界并发线程池（{@code room-copy-<n>}）执行完整或 MCA 裁切复制，剥离世界身份文件；</li>
     *   <li>复制失败或关服时在后台直接删除已创建临时目录、释放预留、记入 {@link Failures} 与 {@link RoomCreateMetrics}；</li>
     *   <li>返回主线程加载全部世界、套用规则，任一失败立即回滚已加载世界/区域/目录并释放预留；</li>
     *   <li>全部成功后才原子发布到 {@code ROOMS} / {@code WORLD_INDEX}，附挂 {@link RoomCreateTrace} 并回调 {@code (room, null)}。</li>
     * </ol>
     */
    public static void createForMapAsync(GameMap map, String desiredId, String source,
                                         BiConsumer<Room, String> done) {
        final String requestId = RoomCreateMetrics.nextRequestId();
        final String normSource = source == null || source.isBlank() ? "async" : source;
        final long startedAtNanos = System.nanoTime();
        final String cfgCopyMode = copyMode;
        final String cfgReflink = reflinkMode;
        final int cfgBuffer = defaultBufferBlocks;
        final String fsType = fileStoreType();
        final String gameKey = map == null ? "" : map.game();
        final String mapName = map == null ? "" : map.name();

        MapReservation res = validateAndReserveForMap(map, desiredId, cfgCopyMode, cfgBuffer, true);
        if (!res.ok()) {
            recordCreateFailure(requestId, normSource, gameKey, mapName,
                    desiredId == null ? "" : desiredId, cfgCopyMode, cfgReflink, fsType,
                    startedAtNanos, 0L, 0L, 0L, 0L, List.of(), res.failureReason());
            invokeCallback(done, null, res.failureReason(), "upfront");
            return;
        }

        final long submittedAtNanos = System.nanoTime();
        final JavaPlugin pl = plugin;
        try {
            res.executor().execute(() -> {
                long workerStartNanos = System.nanoTime();
                long queueWaitNanos = Math.max(0L, workerStartNanos - submittedAtNanos);
                List<File> createdDirs = new ArrayList<>();
                List<CopiedWorld> copiedWorlds = new ArrayList<>();
                long totalCopyNanos = 0L;

                try {
                    for (PlannedWorld pw : res.plannedWorlds()) {
                        if (!ready || pl == null || !pl.isEnabled() || Thread.currentThread().isInterrupted()) {
                            throw new IllegalStateException("服务端正在关闭");
                        }
                        long wc0 = System.nanoTime();
                        TemplateCropper.CopyResult cr = pw.useMca()
                                ? TemplateCropper.copyCropped(
                                        pw.template().dir().toPath(), pw.destDir().toPath(),
                                        pw.selectedRegions(), cfgReflink)
                                : TemplateCropper.copyFull(
                                        pw.template().dir().toPath(), pw.destDir().toPath(), cfgReflink);
                        long wcNanos = System.nanoTime() - wc0;
                        createdDirs.add(pw.destDir());
                        totalCopyNanos += wcNanos;
                        copiedWorlds.add(new CopiedWorld(pw, cr, wcNanos));
                    }
                } catch (Throwable ex) {
                    String reason = ex instanceof IllegalStateException && "服务端正在关闭".equals(ex.getMessage())
                            ? "服务端正在关闭"
                            : "复制模板失败：" + (ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage());
                    if (!"服务端正在关闭".equals(reason)) {
                        Failures.recordAndWarn("RoomManager.copyAsync/" + res.roomId(), ex);
                    }
                    // 在后台线程中先彻底清理所有已创建目录（包括失败时可能半成品的目标目录），再释放预留名额
                    for (PlannedWorld pw : res.plannedWorlds()) {
                        deleteDir(pw.destDir());
                    }
                    releasePending(res.roomId(), res.worldNames());
                    recordCreateFailure(requestId, normSource, gameKey, mapName, res.roomId(),
                            aggregateCopyMode(copiedWorlds, cfgCopyMode), cfgReflink, fsType,
                            startedAtNanos, queueWaitNanos, totalCopyNanos, 0L, 0L,
                            copyOnlyTimings(copiedWorlds), reason);
                    if (pl != null && pl.isEnabled()) {
                        try {
                            Bukkit.getScheduler().runTask(pl, () -> invokeCallback(done, null, reason, res.roomId()));
                        } catch (RuntimeException schedEx) {
                            Failures.record("RoomManager.callbackSchedule/" + res.roomId(), schedEx);
                        }
                    }
                    return;
                }

                // ---- 切回主线程加载世界、套规则、登记区域、原子发布 ----
                final long finalCopyNanos = totalCopyNanos;
                if (pl == null || !pl.isEnabled()) {
                    for (File dir : createdDirs) {
                        deleteDir(dir);
                    }
                    releasePending(res.roomId(), res.worldNames());
                    recordCreateFailure(requestId, normSource, gameKey, mapName, res.roomId(),
                            aggregateCopyMode(copiedWorlds, cfgCopyMode), cfgReflink, fsType,
                            startedAtNanos, queueWaitNanos, finalCopyNanos, 0L, 0L,
                            copyOnlyTimings(copiedWorlds), "服务端正在关闭");
                    return;
                }
                try {
                    Bukkit.getScheduler().runTask(pl, () -> finishMapOnMainThread(
                            requestId, normSource, map, res, copiedWorlds, createdDirs,
                            cfgCopyMode, cfgReflink, fsType, startedAtNanos, queueWaitNanos,
                            finalCopyNanos, done));
                } catch (RuntimeException schedEx) {
                    Failures.recordAndWarn("RoomManager.scheduleFinish/" + res.roomId(), schedEx);
                    for (File dir : createdDirs) {
                        deleteDir(dir);
                    }
                    releasePending(res.roomId(), res.worldNames());
                    recordCreateFailure(requestId, normSource, gameKey, mapName, res.roomId(),
                            aggregateCopyMode(copiedWorlds, cfgCopyMode), cfgReflink, fsType,
                            startedAtNanos, queueWaitNanos, finalCopyNanos, 0L, 0L,
                            copyOnlyTimings(copiedWorlds), "主线程调度失败：" + schedEx.getMessage());
                }
            });
        } catch (RejectedExecutionException ex) {
            releasePending(res.roomId(), res.worldNames());
            String reason = "后台复制队列已关闭";
            Failures.recordAndWarn("RoomManager.submit/" + res.roomId(), ex);
            recordCreateFailure(requestId, normSource, gameKey, mapName, res.roomId(),
                    cfgCopyMode, cfgReflink, fsType, startedAtNanos, 0L, 0L, 0L, 0L, List.of(), reason);
            invokeCallback(done, null, reason, res.roomId());
        }
    }

    // ---------- 按地图同步创建（保留兼容，共享预检/预留/复制引擎/追踪指标） ----------

    /**
     * 按地图同步建房（向后兼容旧调用点；新入口请优先使用 {@link #createForMapAsync}）。
     *
     * @return 成功返回 Room；失败返回 null（原因写进日志 / Failures / RoomCreateMetrics）
     */
    public static Room createForMap(GameMap map, String desiredId) {
        final String requestId = RoomCreateMetrics.nextRequestId();
        final long startedAtNanos = System.nanoTime();
        final String cfgCopyMode = copyMode;
        final String cfgReflink = reflinkMode;
        final int cfgBuffer = defaultBufferBlocks;
        final String fsType = fileStoreType();
        final String gameKey = map == null ? "" : map.game();
        final String mapName = map == null ? "" : map.name();

        MapReservation res = validateAndReserveForMap(map, desiredId, cfgCopyMode, cfgBuffer, false);
        if (!res.ok()) {
            recordCreateFailure(requestId, "sync", gameKey, mapName,
                    desiredId == null ? "" : desiredId, cfgCopyMode, cfgReflink, fsType,
                    startedAtNanos, 0L, 0L, 0L, 0L, List.of(), res.failureReason());
            return null;
        }

        List<File> createdDirs = new ArrayList<>();
        List<CopiedWorld> copiedWorlds = new ArrayList<>();
        long totalCopyNanos = 0L;
        try {
            for (PlannedWorld pw : res.plannedWorlds()) {
                long wc0 = System.nanoTime();
                TemplateCropper.CopyResult cr = pw.useMca()
                        ? TemplateCropper.copyCropped(
                                pw.template().dir().toPath(), pw.destDir().toPath(),
                                pw.selectedRegions(), cfgReflink)
                        : TemplateCropper.copyFull(
                                pw.template().dir().toPath(), pw.destDir().toPath(), cfgReflink);
                long wcNanos = System.nanoTime() - wc0;
                createdDirs.add(pw.destDir());
                totalCopyNanos += wcNanos;
                copiedWorlds.add(new CopiedWorld(pw, cr, wcNanos));
            }
        } catch (Throwable ex) {
            Failures.recordAndWarn("RoomManager.copy/" + res.roomId(), ex);
            for (PlannedWorld pw : res.plannedWorlds()) {
                deleteDir(pw.destDir());
            }
            releasePending(res.roomId(), res.worldNames());
            String reason = "复制模板失败：" + (ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage());
            recordCreateFailure(requestId, "sync", gameKey, mapName, res.roomId(),
                    aggregateCopyMode(copiedWorlds, cfgCopyMode), cfgReflink, fsType,
                    startedAtNanos, 0L, totalCopyNanos, 0L, 0L, copyOnlyTimings(copiedWorlds), reason);
            return null;
        }

        final Room[] out = new Room[1];
        finishMapOnMainThread(requestId, "sync", map, res, copiedWorlds, createdDirs,
                cfgCopyMode, cfgReflink, fsType, startedAtNanos, 0L, totalCopyNanos,
                (room, err) -> out[0] = room);
        return out[0];
    }

    /** 主线程 upfront 校验与原子预留（供同步/异步按地图建房共用）。 */
    private static MapReservation validateAndReserveForMap(
            GameMap map, String desiredId, String cfgCopyMode, int cfgBuffer, boolean needAsyncExecutor) {
        synchronized (RoomManager.class) {
            if (!ready || (needAsyncExecutor && (plugin == null || !plugin.isEnabled()))) {
                return MapReservation.error(failReason("房间引擎未就绪"));
            }
            if (map == null || map.worlds().isEmpty()) {
                return MapReservation.error(failReason("地图没有声明任何世界"));
            }
            // 保存预检时的值。后台复制期间即使重载目录，已经接受的建房请求也不能换规则。
            CombatRule combat;
            try {
                combat = map.combatRule();
            } catch (IllegalArgumentException ex) {
                return MapReservation.error(failReason(ex.getMessage()));
            }
            if (!CombatRules.available(combat)) {
                return MapReservation.error(failReason("战斗规则 " + combat.id() + " 不可用，请检查 MiniGameCombat"));
            }
            ExecutorService exec = null;
            if (needAsyncExecutor) {
                exec = copyExecutor;
                if (exec == null || exec.isShutdown()) {
                    return MapReservation.error(failReason("后台复制线程池未就绪"));
                }
            }
            if (maxRooms > 0 && (ROOMS.size() + PENDING_ROOMS.size()) >= maxRooms) {
                reap();
                if ((ROOMS.size() + PENDING_ROOMS.size()) >= maxRooms) {
                    return MapReservation.error(failReason("全服房间数已达上限 " + maxRooms));
                }
            }
            if (map.game() != null && !map.game().isBlank()
                    && (roomCountOf(map.game()) + pendingCountOf(map.game())) >= maxPerGame) {
                reap();
                if ((roomCountOf(map.game()) + pendingCountOf(map.game())) >= maxPerGame) {
                    return MapReservation.error(failReason("游戏 " + map.game() + " 的房间数已达上限 " + maxPerGame));
                }
            }

            File dimDir = worldDimDir();
            int worldCount = map.worlds().size();
            String roomId = desiredId == null || desiredId.isBlank()
                    ? nextRoomId(map.game(), worldCount, dimDir)
                    : sanitize(desiredId);
            if (!isNameAvailable(roomId, dimDir, false)) {
                return MapReservation.error(failReason("房间名已被占用：" + roomId));
            }

            List<String> worldNames = new ArrayList<>(worldCount);
            List<PlannedWorld> plannedWorlds = new ArrayList<>(worldCount);
            List<ArenaRegion> regions = new ArrayList<>();
            int index = 0;
            for (GameMap.WorldPlan plan : map.worlds()) {
                WorldTemplate tpl = TEMPLATES.get(plan.templateKey());
                if (tpl == null || !tpl.dir().isDirectory()) {
                    return MapReservation.error(failReason(
                            "地图 " + map.name() + " 引用的模板不存在：" + plan.templateKey()));
                }
                String worldName = roomId + "_" + (index + 1);
                if (worldNames.contains(worldName) || !isNameAvailable(worldName, dimDir, true)) {
                    return MapReservation.error(failReason("房间世界名已被占用：" + worldName));
                }
                for (GameMap.RegionPlan region : plan.regions()) {
                    ArenaRegion claim;
                    try {
                        String owner = region.game() == null || region.game().isBlank() ? map.game() : region.game();
                        claim = new ArenaRegion(owner, region.name(), worldName,
                                region.x1(), region.y1(), region.z1(), region.x2(), region.y2(), region.z2());
                    } catch (RuntimeException ex) {
                        Failures.recordAndWarn("RoomManager.region/" + roomId, ex);
                        return MapReservation.error(failReason("房间区域无效：" + region.name()));
                    }
                    if (regions.stream().anyMatch(claim::intersects)) {
                        return MapReservation.error(failReason("房间区域重叠：" + claim.describe()));
                    }
                    regions.add(claim);
                }

                boolean tryMca = "mca".equals(cfgCopyMode) && plan.crop() != null && plan.crop().enabled();
                Set<McaRegionFile.RegionCoord> selected = tryMca
                        ? TemplateCropper.computeRegions(map, plan, cfgBuffer)
                        : Set.of();
                boolean useMca = tryMca && !selected.isEmpty();

                worldNames.add(worldName);
                plannedWorlds.add(new PlannedWorld(
                        plan, tpl, worldName, new File(dimDir, worldName), useMca, selected));
                index++;
            }

            PENDING_ROOMS.put(roomId, new PendingRoom(
                    roomId, map.game(), map.name(), worldNames, System.currentTimeMillis()));
            PENDING_WORLDS.addAll(worldNames);
            return new MapReservation(roomId, combat, worldNames, plannedWorlds, regions, exec, null);
        }
    }

    /** 主线程收尾：加载所有世界 → 套规则 → 设入口 → 注册区域 → 原子发布房间并释放预留。 */
    private static void finishMapOnMainThread(
            String requestId,
            String source,
            GameMap map,
            MapReservation res,
            List<CopiedWorld> copiedWorlds,
            List<File> createdDirs,
            String cfgCopyMode,
            String cfgReflink,
            String fsType,
            long startedAtNanos,
            long queueWaitNanos,
            long totalCopyNanos,
            BiConsumer<Room, String> done) {

        String gameKey = map.game();
        String mapName = map.name();
        String effectiveMode = aggregateCopyMode(copiedWorlds, cfgCopyMode);

        if (!ready || (plugin != null && !plugin.isEnabled())) {
            rollbackWorlds(new Room(res.roomId(), null), createdDirs);
            releasePending(res.roomId(), res.worldNames());
            String reason = "服务端正在关闭";
            recordCreateFailure(requestId, source, gameKey, mapName, res.roomId(),
                    effectiveMode, cfgReflink, fsType, startedAtNanos, queueWaitNanos,
                    totalCopyNanos, 0L, 0L, copyOnlyTimings(copiedWorlds), reason);
            if (plugin != null && plugin.isEnabled()) {
                invokeCallback(done, null, reason, res.roomId());
            }
            return;
        }

        Room room = new Room(res.roomId(), null);
        room.setGameAndMap(gameKey, mapName);
        room.setArena(firstArenaOf(map));
        room.setPolicy(map.policy(), res.combatRule());

        long totalLoadNanos = 0L;
        long totalRulesNanos = 0L;
        List<RoomCreateTrace.WorldTiming> timings = new ArrayList<>(copiedWorlds.size());

        int index = 0;
        for (CopiedWorld cw : copiedWorlds) {
            PlannedWorld pw = cw.planned();
            long wl0 = System.nanoTime();
            World w = null;
            try {
                WorldCreator creator = new WorldCreator(pw.worldName());
                // 虚空地图没有可供原版搜索的地表。使用已声明的入口，避免主线程随机探查远处区块。
                // 未声明 void-world 的地图（包括依赖自然生成的死亡交换）保持模板本来的生成规则。
                if (Boolean.parseBoolean(map.policy("void-world", "false"))) {
                    creator.generator(new VoidGenerator()).generateStructures(false);
                    GameMap.Entry entry = map.entry();
                    if (entry != null && pw.plan().templateKey().equals(entry.templateKey())) {
                        creator.forcedSpawnPosition(Position.fine(entry.x(), entry.y(), entry.z()),
                                entry.yaw(), entry.pitch());
                    }
                }
                w = Bukkit.createWorld(creator);
            } catch (RuntimeException ex) {
                Failures.recordAndWarn("RoomManager.load/" + pw.worldName(), ex);
            }
            long wlNanos = System.nanoTime() - wl0;
            totalLoadNanos += wlNanos;

            if (w == null) {
                timings.add(new RoomCreateTrace.WorldTiming(
                        pw.worldName(), pw.plan().templateKey(), cw.copyResult().copyMode(),
                        cw.copyResult().templateBytes(), cw.copyResult().templateFiles(),
                        cw.copyResult().copiedBytes(), cw.copyResult().copiedFiles(),
                        cw.copyNanos(), wlNanos, 0L));
                rollbackWorlds(room, createdDirs);
                releasePending(res.roomId(), res.worldNames());
                String reason = failReason("世界加载失败（已回滚）：" + pw.worldName());
                recordCreateFailure(requestId, source, gameKey, mapName, res.roomId(),
                        effectiveMode, cfgReflink, fsType, startedAtNanos, queueWaitNanos,
                        totalCopyNanos, totalLoadNanos, totalRulesNanos, timings, reason);
                invokeCallback(done, null, reason, res.roomId());
                return;
            }
            room.addInstance(new WorldInstance(pw.plan().templateKey(), pw.plan(), w));

            long wr0 = System.nanoTime();
            try {
                if (pw.plan().rules() != null) {
                    applyRules(w, pw.plan().rules());
                }
            } catch (RuntimeException ex) {
                long wrNanos = System.nanoTime() - wr0;
                totalRulesNanos += wrNanos;
                Failures.recordAndWarn("RoomManager.rules/" + pw.worldName(), ex);
                rollbackWorlds(room, createdDirs);
                releasePending(res.roomId(), res.worldNames());
                String reason = failReason("房间世界规则加载失败：" + pw.worldName());
                recordCreateFailure(requestId, source, gameKey, mapName, res.roomId(),
                        effectiveMode, cfgReflink, fsType, startedAtNanos, queueWaitNanos,
                        totalCopyNanos, totalLoadNanos, totalRulesNanos, timings, reason);
                invokeCallback(done, null, reason, res.roomId());
                return;
            }
            long wrNanos = System.nanoTime() - wr0;
            totalRulesNanos += wrNanos;

            if (index == 0) {
                room.world = w;
                room.template = pw.template();
            }
            timings.add(new RoomCreateTrace.WorldTiming(
                    pw.worldName(), pw.plan().templateKey(), cw.copyResult().copyMode(),
                    cw.copyResult().templateBytes(), cw.copyResult().templateFiles(),
                    cw.copyResult().copiedBytes(), cw.copyResult().copiedFiles(),
                    cw.copyNanos(), wlNanos, wrNanos));
            index++;
        }

        if (room.template == null) {
            rollbackWorlds(room, createdDirs);
            releasePending(res.roomId(), res.worldNames());
            String reason = failReason("地图 " + mapName + " 没有可用的世界");
            recordCreateFailure(requestId, source, gameKey, mapName, res.roomId(),
                    effectiveMode, cfgReflink, fsType, startedAtNanos, queueWaitNanos,
                    totalCopyNanos, totalLoadNanos, totalRulesNanos, timings, reason);
            invokeCallback(done, null, reason, res.roomId());
            return;
        }

        room.setEntryOnce(resolveEntry(room, map));

        long reg0 = System.nanoTime();
        res.regions().forEach(r -> RegionRegistry.registerRoom(res.roomId(), r));
        long regionNanos = System.nanoTime() - reg0;

        boolean published;
        synchronized (RoomManager.class) {
            if (!ready) {
                published = false;
            } else {
                ROOMS.put(res.roomId(), room);
                for (WorldInstance wi : room.instances()) {
                    if (wi.world != null) {
                        WORLD_INDEX.put(wi.world.getName(), room);
                    }
                }
                PENDING_ROOMS.remove(res.roomId());
                PENDING_WORLDS.removeAll(res.worldNames());
                published = true;
            }
        }
        if (!published) {
            rollbackWorlds(room, createdDirs);
            releasePending(res.roomId(), res.worldNames());
            String reason = "服务端正在关闭";
            recordCreateFailure(requestId, source, gameKey, mapName, res.roomId(),
                    effectiveMode, cfgReflink, fsType, startedAtNanos, queueWaitNanos,
                    totalCopyNanos, totalLoadNanos, totalRulesNanos, timings, reason);
            return;
        }

        long endNanos = System.nanoTime();
        long totalNanos = Math.max(0L, endNanos - startedAtNanos);
        long peakTickMs = TickWatchdog.maxTickMs(startedAtNanos, endNanos);
        RoomCreateTrace trace = new RoomCreateTrace(
                requestId, source, gameKey, mapName, res.roomId(),
                effectiveMode, cfgReflink, fsType,
                startedAtNanos, queueWaitNanos, totalCopyNanos, totalLoadNanos,
                totalRulesNanos, regionNanos, -1L, -1L, false,
                totalNanos, peakTickMs, true, null, timings);
        room.setCreateTrace(trace);
        RoomCreateMetrics.record(trace);

        log("已创建房间 " + room.describe() + "（" + room.instances().size() + " 个世界 / 地图 "
                + mapName + "，总耗时 " + totalNanos / 1_000_000L + "ms）");
        invokeCallback(done, room, null, res.roomId());
    }

    /** Bukkit 的各阶段默认不生成地形。未随模板提供的区块保持为空。 */
    private static final class VoidGenerator extends ChunkGenerator {
        @Override public boolean isParallelCapable() { return true; }
    }

    /** 把 map 的入口点解析成 Location（找不到就退回第一块区域中心）。 */
    private static Location resolveEntry(Room room, GameMap map) {
        GameMap.Entry e = map.entry();
        if (e != null) {
            WorldInstance wi = room.instanceOf(e.templateKey());
            World w = wi != null && wi.world != null ? wi.world : room.world;
            if (w != null) {
                return new Location(w, e.x(), e.y(), e.z(), e.yaw(), e.pitch());
            }
        }
        if (!room.instances().isEmpty() && room.instances().get(0).plan != null
                && !room.instances().get(0).plan.regions().isEmpty()) {
            GameMap.RegionPlan r = room.instances().get(0).plan.regions().get(0);
            World w = room.instances().get(0).world;
            if (w != null) {
                return new Location(w, r.centerX(), r.y1(), r.centerZ());
            }
        }
        return room.world != null ? room.world.getSpawnLocation() : null;
    }

    /** 建到一半失败：把已经造出来的世界、区域和临时目录都回滚掉。 */
    private static void rollbackWorlds(Room room, List<File> created) {
        for (WorldInstance wi : room.instances()) {
            if (wi.world != null) {
                String wName = wi.world.getName();
                try {
                    if (Bukkit.unloadWorld(wi.world, false)) {
                        RegionRegistry.unregisterWorld(wName);
                        synchronized (RoomManager.class) {
                            WORLD_INDEX.remove(wName);
                        }
                    } else {
                        Failures.recordAndWarn("RoomManager.rollback-unload/" + wi.templateKey,
                                new IllegalStateException("无法卸载 " + wName));
                    }
                } catch (RuntimeException ex) {
                    Failures.recordAndWarn("RoomManager.rollback-unload/" + wi.templateKey, ex);
                }
            }
        }
        room.clearInstances();
        for (File dir : created) {
            if (dir != null && Bukkit.getWorld(dir.getName()) == null) {
                scheduleDeleteDir(dir.getName(), dir);
            }
        }
    }

    // ---------- 按模板创建（同步 + 异步，共享配额/预留/有界线程池/指标） ----------

    /**
     * 从模板同步建一个房间（向后兼容旧路径）。
     *
     * @return 成功返回 Room；失败返回 null（原因已写进日志/Failures/RoomCreateMetrics）
     */
    public static Room create(String templateKey, String desiredId) {
        final String requestId = RoomCreateMetrics.nextRequestId();
        final long startedAtNanos = System.nanoTime();
        final String cfgReflink = reflinkMode;
        final String fsType = fileStoreType();

        final WorldTemplate tpl;
        final String roomId;
        final File dest;
        synchronized (RoomManager.class) {
            if (!ready) {
                String reason = failReason("房间引擎未就绪");
                recordCreateFailure(requestId, "template", "", templateKey == null ? "" : templateKey, "",
                        "full", cfgReflink, fsType, startedAtNanos, 0L, 0L, 0L, 0L, List.of(), reason);
                return null;
            }
            tpl = TEMPLATES.get(templateKey);
            if (tpl == null) {
                String reason = failReason("没有这个模板：" + templateKey);
                recordCreateFailure(requestId, "template", "", templateKey == null ? "" : templateKey, "",
                        "full", cfgReflink, fsType, startedAtNanos, 0L, 0L, 0L, 0L, List.of(), reason);
                return null;
            }
            if (!tpl.dir().isDirectory()) {
                String reason = failReason("模板目录不存在：" + tpl.dir().getPath());
                recordCreateFailure(requestId, "template", "", templateKey, "",
                        "full", cfgReflink, fsType, startedAtNanos, 0L, 0L, 0L, 0L, List.of(), reason);
                return null;
            }
            if (maxRooms > 0 && (ROOMS.size() + PENDING_ROOMS.size()) >= maxRooms) {
                reap();
                if ((ROOMS.size() + PENDING_ROOMS.size()) >= maxRooms) {
                    String reason = failReason("全服房间数已达上限 " + maxRooms + "（先 /hub room delete 或等回收）");
                    recordCreateFailure(requestId, "template", "", templateKey, "",
                            "full", cfgReflink, fsType, startedAtNanos, 0L, 0L, 0L, 0L, List.of(), reason);
                    return null;
                }
            }
            File dimDir = worldDimDir();
            roomId = desiredId == null || desiredId.isBlank()
                    ? nextRoomId("room", 0, dimDir) : sanitize(desiredId);
            if (!isNameAvailable(roomId, dimDir, true)) {
                String reason = failReason("房间名已被占用：" + roomId);
                recordCreateFailure(requestId, "template", "", templateKey, roomId,
                        "full", cfgReflink, fsType, startedAtNanos, 0L, 0L, 0L, 0L, List.of(), reason);
                return null;
            }
            dest = new File(dimDir, roomId);
            PENDING_ROOMS.put(roomId, new PendingRoom(
                    roomId, "", templateKey, List.of(roomId), System.currentTimeMillis()));
            PENDING_WORLDS.add(roomId);
        }

        long c0 = System.nanoTime();
        TemplateCropper.CopyResult cr;
        try {
            cr = TemplateCropper.copyFull(tpl.dir().toPath(), dest.toPath(), cfgReflink);
        } catch (Throwable ex) {
            Failures.recordAndWarn("RoomManager.copy/" + roomId, ex);
            deleteDir(dest);
            releasePending(roomId, List.of(roomId));
            String reason = "复制模板失败：" + (ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage());
            recordCreateFailure(requestId, "template", "", templateKey, roomId,
                    "full", cfgReflink, fsType, startedAtNanos, 0L, System.nanoTime() - c0, 0L, 0L,
                    List.of(), reason);
            return null;
        }
        long copyNanos = System.nanoTime() - c0;
        return finishTemplateOnMainThread(requestId, "template", roomId, tpl, dest, cr,
                cfgReflink, fsType, startedAtNanos, 0L, copyNanos);
    }

    /** 建房间并记下它服务的是哪张地图（arena = 模板 regions 里的 name）。 */
    public static void createAsync(String templateKey, String desiredRoomId, String arenaName,
                                   Consumer<Room> done) {
        createAsync(templateKey, desiredRoomId, room -> {
            if (room != null && arenaName != null && !arenaName.isBlank()) {
                room.setArena(arenaName);
            }
            if (done != null) {
                done.accept(room);
            }
        });
    }

    /**
     * 按模板**异步**建房：共享配额预留、有界 {@code copyExecutor} 线程池与 {@link RoomCreateMetrics}。
     *
     * @param done 创建完成（成功返回 Room，失败返回 null）后**在主线程**回调
     */
    public static void createAsync(String templateKey, String desiredRoomId, Consumer<Room> done) {
        final String requestId = RoomCreateMetrics.nextRequestId();
        final long startedAtNanos = System.nanoTime();
        final String cfgReflink = reflinkMode;
        final String fsType = fileStoreType();

        final WorldTemplate tpl;
        final String roomId;
        final File dest;
        final ExecutorService exec;
        final JavaPlugin pl;
        synchronized (RoomManager.class) {
            if (!ready || plugin == null || !plugin.isEnabled()) {
                String reason = failReason("房间引擎未就绪");
                recordCreateFailure(requestId, "template", "", templateKey == null ? "" : templateKey, "",
                        "full", cfgReflink, fsType, startedAtNanos, 0L, 0L, 0L, 0L, List.of(), reason);
                if (done != null) {
                    done.accept(null);
                }
                return;
            }
            pl = plugin;
            exec = copyExecutor;
            if (exec == null || exec.isShutdown()) {
                String reason = failReason("后台复制线程池未就绪");
                recordCreateFailure(requestId, "template", "", templateKey == null ? "" : templateKey, "",
                        "full", cfgReflink, fsType, startedAtNanos, 0L, 0L, 0L, 0L, List.of(), reason);
                if (done != null) {
                    done.accept(null);
                }
                return;
            }
            tpl = TEMPLATES.get(templateKey);
            if (tpl == null || !tpl.dir().isDirectory()) {
                String reason = failReason("模板不存在或目录缺失：" + templateKey);
                recordCreateFailure(requestId, "template", "", templateKey == null ? "" : templateKey, "",
                        "full", cfgReflink, fsType, startedAtNanos, 0L, 0L, 0L, 0L, List.of(), reason);
                if (done != null) {
                    done.accept(null);
                }
                return;
            }
            if (maxRooms > 0 && (ROOMS.size() + PENDING_ROOMS.size()) >= maxRooms) {
                reap();
                if ((ROOMS.size() + PENDING_ROOMS.size()) >= maxRooms) {
                    String reason = failReason("全服房间数已达上限 " + maxRooms);
                    recordCreateFailure(requestId, "template", "", templateKey, "",
                            "full", cfgReflink, fsType, startedAtNanos, 0L, 0L, 0L, 0L, List.of(), reason);
                    if (done != null) {
                        done.accept(null);
                    }
                    return;
                }
            }
            File dimDir = worldDimDir();
            roomId = desiredRoomId == null || desiredRoomId.isBlank()
                    ? nextRoomId("room", 0, dimDir) : sanitize(desiredRoomId);
            if (!isNameAvailable(roomId, dimDir, true)) {
                String reason = failReason("房间名已被占用：" + roomId);
                recordCreateFailure(requestId, "template", "", templateKey, roomId,
                        "full", cfgReflink, fsType, startedAtNanos, 0L, 0L, 0L, 0L, List.of(), reason);
                if (done != null) {
                    done.accept(null);
                }
                return;
            }
            dest = new File(dimDir, roomId);
            PENDING_ROOMS.put(roomId, new PendingRoom(
                    roomId, "", templateKey, List.of(roomId), System.currentTimeMillis()));
            PENDING_WORLDS.add(roomId);
        }

        final long submittedAtNanos = System.nanoTime();
        try {
            exec.execute(() -> {
                long workerStartNanos = System.nanoTime();
                long queueWaitNanos = Math.max(0L, workerStartNanos - submittedAtNanos);
                long c0 = System.nanoTime();
                TemplateCropper.CopyResult cr;
                try {
                    if (!ready || !pl.isEnabled() || Thread.currentThread().isInterrupted()) {
                        throw new IllegalStateException("服务端正在关闭");
                    }
                    cr = TemplateCropper.copyFull(tpl.dir().toPath(), dest.toPath(), cfgReflink);
                } catch (Throwable ex) {
                    long copyNanos = System.nanoTime() - c0;
                    String reason = ex instanceof IllegalStateException && "服务端正在关闭".equals(ex.getMessage())
                            ? "服务端正在关闭"
                            : "复制模板失败：" + (ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage());
                    if (!"服务端正在关闭".equals(reason)) {
                        Failures.recordAndWarn("RoomManager.copyAsync/" + roomId, ex);
                    }
                    deleteDir(dest);
                    releasePending(roomId, List.of(roomId));
                    recordCreateFailure(requestId, "template", "", templateKey, roomId,
                            "full", cfgReflink, fsType, startedAtNanos, queueWaitNanos, copyNanos, 0L, 0L,
                            List.of(), reason);
                    if (pl.isEnabled() && done != null) {
                        try {
                            Bukkit.getScheduler().runTask(pl, () -> safeAccept(done, null, roomId));
                        } catch (RuntimeException schedEx) {
                            Failures.record("RoomManager.callbackSchedule/" + roomId, schedEx);
                        }
                    }
                    return;
                }
                long copyNanos = System.nanoTime() - c0;
                if (!pl.isEnabled()) {
                    deleteDir(dest);
                    releasePending(roomId, List.of(roomId));
                    recordCreateFailure(requestId, "template", "", templateKey, roomId,
                            "full", cfgReflink, fsType, startedAtNanos, queueWaitNanos, copyNanos, 0L, 0L,
                            List.of(), "服务端正在关闭");
                    return;
                }
                try {
                    Bukkit.getScheduler().runTask(pl, () -> {
                        Room room = finishTemplateOnMainThread(requestId, "template", roomId, tpl, dest, cr,
                                cfgReflink, fsType, startedAtNanos, queueWaitNanos, copyNanos);
                        safeAccept(done, room, roomId);
                    });
                } catch (RuntimeException schedEx) {
                    Failures.recordAndWarn("RoomManager.scheduleFinish/" + roomId, schedEx);
                    deleteDir(dest);
                    releasePending(roomId, List.of(roomId));
                    recordCreateFailure(requestId, "template", "", templateKey, roomId,
                            "full", cfgReflink, fsType, startedAtNanos, queueWaitNanos, copyNanos, 0L, 0L,
                            List.of(), "主线程调度失败：" + schedEx.getMessage());
                }
            });
        } catch (RejectedExecutionException ex) {
            releasePending(roomId, List.of(roomId));
            Failures.recordAndWarn("RoomManager.submit/" + roomId, ex);
            recordCreateFailure(requestId, "template", "", templateKey, roomId,
                    "full", cfgReflink, fsType, startedAtNanos, 0L, 0L, 0L, 0L, List.of(), "后台复制队列已关闭");
            if (done != null) {
                safeAccept(done, null, roomId);
            }
        }
    }

    /** 按模板建房的主线程收尾：createWorld → 原子发布 + 释放预留 + 记追踪指标。 */
    private static Room finishTemplateOnMainThread(
            String requestId,
            String source,
            String roomId,
            WorldTemplate tpl,
            File dest,
            TemplateCropper.CopyResult cr,
            String cfgReflink,
            String fsType,
            long startedAtNanos,
            long queueWaitNanos,
            long copyNanos) {

        if (!ready || (plugin != null && !plugin.isEnabled())) {
            scheduleDeleteDir(roomId, dest);
            releasePending(roomId, List.of(roomId));
            recordCreateFailure(requestId, source, "", tpl.key(), roomId,
                    "full", cfgReflink, fsType, startedAtNanos, queueWaitNanos, copyNanos, 0L, 0L,
                    List.of(new RoomCreateTrace.WorldTiming(roomId, tpl.key(), cr.copyMode(),
                            cr.templateBytes(), cr.templateFiles(), cr.copiedBytes(), cr.copiedFiles(),
                            copyNanos, 0L, 0L)),
                    "服务端正在关闭");
            return null;
        }

        long l0 = System.nanoTime();
        Room room = new Room(roomId, tpl);
        try {
            room.world = Bukkit.createWorld(new WorldCreator(roomId));
        } catch (RuntimeException ex) {
            Failures.recordAndWarn("RoomManager.load/" + roomId, ex);
        }
        long loadNanos = System.nanoTime() - l0;
        RoomCreateTrace.WorldTiming wt = new RoomCreateTrace.WorldTiming(
                roomId, tpl.key(), cr.copyMode(),
                cr.templateBytes(), cr.templateFiles(), cr.copiedBytes(), cr.copiedFiles(),
                copyNanos, loadNanos, 0L);

        if (room.world == null) {
            scheduleDeleteDir(roomId, dest);
            releasePending(roomId, List.of(roomId));
            String reason = failReason("世界加载失败（已回滚目录）：" + roomId);
            recordCreateFailure(requestId, source, "", tpl.key(), roomId,
                    "full", cfgReflink, fsType, startedAtNanos, queueWaitNanos, copyNanos, loadNanos, 0L,
                    List.of(wt), reason);
            return null;
        }

        boolean published;
        synchronized (RoomManager.class) {
            if (!ready) {
                published = false;
            } else {
                ROOMS.put(roomId, room);
                WORLD_INDEX.put(roomId, room);
                PENDING_ROOMS.remove(roomId);
                PENDING_WORLDS.remove(roomId);
                published = true;
            }
        }
        if (!published) {
            try {
                Bukkit.unloadWorld(room.world, false);
            } catch (RuntimeException ex) {
                Failures.record("RoomManager.rollback-unload/" + roomId, ex);
            }
            scheduleDeleteDir(roomId, dest);
            releasePending(roomId, List.of(roomId));
            recordCreateFailure(requestId, source, "", tpl.key(), roomId,
                    "full", cfgReflink, fsType, startedAtNanos, queueWaitNanos, copyNanos, loadNanos, 0L,
                    List.of(wt), "服务端正在关闭");
            return null;
        }

        long endNanos = System.nanoTime();
        long totalNanos = Math.max(0L, endNanos - startedAtNanos);
        long peakTickMs = TickWatchdog.maxTickMs(startedAtNanos, endNanos);
        RoomCreateTrace trace = new RoomCreateTrace(
                requestId, source, "", tpl.key(), roomId,
                cr.copyMode(), cfgReflink, fsType,
                startedAtNanos, queueWaitNanos, copyNanos, loadNanos, 0L, 0L,
                -1L, -1L, false, totalNanos, peakTickMs, true, null, List.of(wt));
        room.setCreateTrace(trace);
        RoomCreateMetrics.record(trace);

        log("已创建房间 " + room.describe()
                + String.format("（复制 %dms / 加载 %dms / 总计 %dms）",
                copyNanos / 1_000_000L, loadNanos / 1_000_000L, totalNanos / 1_000_000L));
        return room;
    }

    // ---------- 删除与空置回收 ----------

    /** 删一个房间：结束会话 → 疏散 → 卸载 → 撤销区域 → 异步删目录。 */
    public static synchronized boolean delete(String roomId) {
        Room room = ROOMS.get(roomId);
        if (room == null || room.deleting) {
            return false;
        }
        room.deleting = true;
        try {
            // 管理员也能直接删房。只疏散世界内的在线玩家会留下正在等重连的
            // 空会话、倒计时和按房间名登记的旧对局，下一间同名房会接错人。
            // end() 会递归结束子局。正常 D25 收场时当前所有者已有 endReason。
            var attached = com.hub.session.Sessions.all().stream()
                    .filter(s -> roomId.equals(s.roomId()) && s.isActive() && s.endReason() == null)
                    .sorted(java.util.Comparator.comparing(s -> s.parent() != null))
                    .toList();
            for (var session : attached) {
                if (session.endReason() == null) {
                    session.end(com.hub.session.EndReason.ADMIN_STOP);
                }
            }
            return deleteInstances(room);
        } finally {
            room.deleting = false;
        }
    }

    private static boolean deleteInstances(Room room) {
        String roomId = room.roomId;
        List<World> worlds = new ArrayList<>(room.allWorlds());
        for (World world : worlds) {
            if (Bukkit.getWorld(world.getUID()) != world) {
                continue;
            }
            for (Player player : new ArrayList<>(world.getPlayers())) {
                try {
                    com.hub.api.HubAPI.teleportToLobby(player);
                } catch (RuntimeException ex) {
                    Failures.recordAndWarn("RoomManager.evacuate/" + roomId, ex);
                }
                if (player.getWorld() == world) {
                    player.teleport(Bukkit.getWorlds().getFirst().getSpawnLocation());
                }
            }
            if (!world.getPlayers().isEmpty()) {
                return false;
            }
        }
        for (World world : worlds) {
            try {
                if (Bukkit.getWorld(world.getUID()) == world && !Bukkit.unloadWorld(world, false)) {
                    Failures.recordAndWarn("RoomManager.unload/" + roomId,
                            new IllegalStateException("无法卸载 " + world.getName()));
                    return false;
                }
            } catch (RuntimeException ex) {
                Failures.recordAndWarn("RoomManager.unload/" + roomId, ex);
                return false;
            }
        }

        ROOMS.remove(roomId);
        RoomContext.unbind(roomId);
        com.hub.api.HubAPI.forgetRoom(roomId);
        File dimDir = worldDimDir();
        for (World world : worlds) {
            String wName = world.getName();
            WORLD_INDEX.remove(wName);
            RegionRegistry.unregisterWorld(wName);
            scheduleDeleteDir(wName, new File(dimDir, wName));
        }
        log("已删除房间 " + roomId);
        return true;
    }

    /** 空置回收。返回本次回收的房间名。 */
    public static synchronized List<String> reap() {
        List<String> reaped = new ArrayList<>();
        long now = System.currentTimeMillis();
        var activeRooms = com.hub.session.GameSession.activeSessions().stream()
                .map(com.hub.session.GameSession::roomId).filter(Objects::nonNull)
                .collect(Collectors.toSet());
        for (Room room : new ArrayList<>(ROOMS.values())) {
            if (activeRooms.contains(room.roomId)) {
                room.lastActiveAt = now;
                continue;
            }
            boolean empty = room.playerCount() == 0;
            if (!empty) {
                room.lastActiveAt = now;
                continue;
            }
            if (room.idleSeconds() >= idleSeconds) {
                if (delete(room.roomId)) {
                    reaped.add(room.roomId);
                }
            }
        }
        return reaped;
    }

    private static void reapQuietly() {
        try {
            List<String> reaped = reap();
            if (!reaped.isEmpty()) {
                log("[房间] 空置回收 " + reaped.size() + " 个：" + String.join(", ", reaped));
            }
        } catch (Throwable ex) {
            Failures.recordAndWarn("RoomManager.reap", ex);
        }
    }

    /** 对局结束时销毁房间——只销毁自己拥有的那个（D25）。 */
    public static boolean deleteOwnedBy(String roomId, String gameKey) {
        if (roomId == null || gameKey == null) {
            return false;
        }
        Room room;
        synchronized (RoomManager.class) {
            room = ROOMS.get(roomId);
        }
        if (room == null) {
            return false;
        }
        String owner = gameKey;
        if ("arcade".equalsIgnoreCase(owner)) {
            owner = "arcadeparty";
        }
        if (room.game() == null || !room.game().equalsIgnoreCase(owner)) {
            return false;
        }
        if (room.deleting) {
            return true; // 管理员删房已触发 end()，由外层继续卸载世界。
        }
        room.closing = true;
        if (Bukkit.isTickingWorlds() && plugin != null && plugin.isEnabled()) {
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (room(roomId) == room) {
                    deleteOwnedBy(roomId, gameKey);
                }
            });
            return true;
        }
        boolean ok = delete(roomId);
        Bukkit.getLogger().info("[房间] 对局结束，销毁房间 " + roomId
                + "（游戏 " + gameKey + "）" + (ok ? "" : "——失败"));
        return ok;
    }

    // ---------- 工具 ----------

    private static void releasePending(String roomId, List<String> worldNames) {
        synchronized (RoomManager.class) {
            PENDING_ROOMS.remove(roomId);
            if (worldNames != null) {
                PENDING_WORLDS.removeAll(worldNames);
            }
        }
    }

    private static boolean isNameAvailable(String name, File dimDir, boolean checkDisk) {
        if (name == null || name.isBlank()) {
            return false;
        }
        if (ROOMS.containsKey(name)
                || PENDING_ROOMS.containsKey(name)
                || WORLD_INDEX.containsKey(name)
                || PENDING_WORLDS.contains(name)
                || DELETING_WORLDS.contains(name)
                || Bukkit.getWorld(name) != null) {
            return false;
        }
        if (checkDisk && dimDir != null && new File(dimDir, name).exists()) {
            return false;
        }
        return true;
    }

    private static String nextRoomId(String gameKey, int worldCount, File dimDir) {
        for (int i = 1; i < 1000; i++) {
            String id = WorldNames.roomName(gameKey, i);
            if (!isNameAvailable(id, dimDir, worldCount == 0)) {
                continue;
            }
            boolean allFree = true;
            for (int w = 1; w <= worldCount; w++) {
                if (!isNameAvailable(id + "_" + w, dimDir, true)) {
                    allFree = false;
                    break;
                }
            }
            if (allFree) {
                return id;
            }
        }
        return WorldNames.roomName(gameKey, (int) (System.currentTimeMillis() % 100000));
    }

    private static void scheduleDeleteDir(String worldName, File dir) {
        if (dir == null || !dir.exists()) {
            return;
        }
        String key = worldName == null || worldName.isBlank() ? dir.getName() : worldName;
        DELETING_WORLDS.add(key);
        ExecutorService del = deleteExecutor;
        if (!ready || plugin == null || !plugin.isEnabled() || del == null || del.isShutdown()) {
            try {
                deleteDir(dir);
            } finally {
                DELETING_WORLDS.remove(key);
            }
            return;
        }
        try {
            del.execute(() -> {
                try {
                    deleteDir(dir);
                } catch (Throwable ex) {
                    Failures.recordAndWarn("RoomManager.deleteDirAsync/" + key, ex);
                } finally {
                    DELETING_WORLDS.remove(key);
                }
            });
        } catch (RejectedExecutionException ex) {
            try {
                deleteDir(dir);
            } finally {
                DELETING_WORLDS.remove(key);
            }
        }
    }

    private static void applyRules(World w, WorldTemplate.Rules r) {
        w.setPVP(r.pvp());
        try {
            w.setDifficulty(Difficulty.valueOf(r.difficulty().toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException ex) {
            w.setDifficulty(Difficulty.NORMAL);
        }
        w.setGameRule(GameRule.DO_MOB_SPAWNING, r.mobSpawning());
        w.setGameRule(GameRule.KEEP_INVENTORY, r.keepInventory());
        if (r.fixedTime() >= 0) {
            w.setGameRule(GameRule.DO_DAYLIGHT_CYCLE, false);
            w.setTime(r.fixedTime());
        }
    }

    private static void deleteDir(File f) {
        if (f == null || !f.exists()) {
            return;
        }
        File[] kids = f.listFiles();
        if (kids != null) {
            for (File k : kids) {
                deleteDir(k);
            }
        }
        deleteQuietly(f);
    }

    private static void deleteQuietly(File f) {
        try {
            Files.deleteIfExists(f.toPath());
        } catch (IOException ex) {
            Failures.record("RoomManager.deleteFile/" + f.getName(), ex);
        }
    }

    private static String aggregateCopyMode(List<CopiedWorld> copiedWorlds, String fallback) {
        if (copiedWorlds == null || copiedWorlds.isEmpty()) {
            return fallback;
        }
        boolean hasMca = false;
        boolean hasFull = false;
        for (CopiedWorld cw : copiedWorlds) {
            if ("mca".equals(cw.copyResult().copyMode())) {
                hasMca = true;
            } else {
                hasFull = true;
            }
        }
        if (hasMca && hasFull) {
            return "mixed";
        }
        return hasMca ? "mca" : "full";
    }

    private static List<RoomCreateTrace.WorldTiming> copyOnlyTimings(List<CopiedWorld> copiedWorlds) {
        if (copiedWorlds == null || copiedWorlds.isEmpty()) {
            return List.of();
        }
        List<RoomCreateTrace.WorldTiming> list = new ArrayList<>(copiedWorlds.size());
        for (CopiedWorld cw : copiedWorlds) {
            PlannedWorld pw = cw.planned();
            TemplateCropper.CopyResult cr = cw.copyResult();
            list.add(new RoomCreateTrace.WorldTiming(
                    pw.worldName(), pw.plan().templateKey(), cr.copyMode(),
                    cr.templateBytes(), cr.templateFiles(), cr.copiedBytes(), cr.copiedFiles(),
                    cw.copyNanos(), 0L, 0L));
        }
        return list;
    }

    private static void recordCreateFailure(
            String requestId, String source, String gameKey, String mapName, String roomId,
            String mode, String reflink, String fsType, long startedAtNanos,
            long queueWaitNanos, long copyNanos, long loadNanos, long rulesNanos,
            List<RoomCreateTrace.WorldTiming> worlds, String reason) {
        long endNanos = System.nanoTime();
        long totalNanos = Math.max(0L, endNanos - startedAtNanos);
        long peakTickMs = TickWatchdog.maxTickMs(startedAtNanos, endNanos);
        RoomCreateMetrics.record(new RoomCreateTrace(
                requestId, source, gameKey, mapName, roomId,
                mode, reflink, fsType,
                startedAtNanos, queueWaitNanos, copyNanos, loadNanos, rulesNanos, 0L,
                -1L, -1L, false, totalNanos, peakTickMs, false, reason, worlds));
    }

    private static void invokeCallback(BiConsumer<Room, String> done, Room room, String error, String roomId) {
        if (done == null) {
            return;
        }
        try {
            done.accept(room, error);
        } catch (RuntimeException ex) {
            Failures.recordAndWarn("RoomManager.callback/" + roomId, ex);
        }
    }

    private static void safeAccept(Consumer<Room> done, Room room, String roomId) {
        if (done == null) {
            return;
        }
        try {
            done.accept(room);
        } catch (RuntimeException ex) {
            Failures.recordAndWarn("RoomManager.callback/" + roomId, ex);
        }
    }

    private static String sanitize(String s) {
        String t = WorldNames.sanitize(s);
        return WorldNames.isRoom(t) ? t : WorldNames.ROOM + t;
    }

    private static String failReason(String why) {
        Failures.record("RoomManager.create", new IllegalStateException(why));
        log("[房间] 创建失败：" + why);
        return why;
    }

    private static void log(String msg) {
        try {
            if (Bukkit.getServer() != null) {
                Bukkit.getLogger().info(msg);
                return;
            }
        } catch (Throwable ignored) {
            // 离线自检
        }
        System.out.println(msg);
    }

    /** 这张地图的"代表场地名"（用于 `{arena}` 替换）。 */
    private static String firstArenaOf(GameMap map) {
        String fallback = "";
        for (GameMap.WorldPlan plan : map.worlds()) {
            for (GameMap.RegionPlan region : plan.regions()) {
                if (region.name() == null || region.name().isBlank()) {
                    continue;
                }
                if (fallback.isEmpty()) {
                    fallback = region.name();
                }
                if (region.game() != null && region.game().equalsIgnoreCase(map.game())) {
                    return region.name();
                }
            }
        }
        return fallback;
    }
}
