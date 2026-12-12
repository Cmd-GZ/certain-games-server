package com.archery;

import com.hub.api.GameTitles;
import com.hub.api.HubAPI;
import com.hub.data.PlayerStats;
import com.hub.diagnostics.Failures;
import com.hub.region.ArenaRegion;
import com.hub.region.RegionRegistry;
import com.hub.region.Regions;
import com.hub.session.EndReason;
import com.hub.session.GameSession;
import com.hub.session.SessionState;
import com.hub.util.Chat;
import com.hub.voice.VoiceChat;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.Event;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/** 箭术大师主逻辑：难度、区域编辑、开局、靶子、箭矢命中、结算、排行榜。 */
public class ArcheryManager {

    static final String NAMESPACE = "archery";
    /** 上报给 HubCore / LobbyToys 的显示名。 */
    private static final String GAME_NAME = "箭术大师";
    private static final int TICK_PERIOD = 1;
    private static final double LINE_HEIGHT = 0.25 * 1.3;
    private static final double FOOTER_GAP = 0.35;
    private static final String FOOTER_TEXT = "&e&l[ 下一页 >>> ]";

    private static final String SCORE_TITLE_ID = "archery_master";
    private static final String SCORE_TITLE_NAME = "箭术大师";
    private static final String SCORE_TITLE_COLOR = "&6";
    private static final String SCORE_TITLE_DESC =
            "&7在任意难度单局获得 &f100 &7分及以上\\n&8镀层条件：单局获得 &f175 &7分及以上";
    private static final String SCORE_TITLE_PLATED_NAME = "{FFD700>FFA000>FF6F00}箭术大师";
    private static final String SCORE_TITLE_PLATED_DESC =
            "&7在任意难度单局获得 &f100 &7分及以上\\n&6✦ 已镀层";

    private static final String DOUBLE_TITLE_ID = "archery_double";
    private static final String DOUBLE_TITLE_NAME = "一箭双雕";
    private static final String DOUBLE_TITLE_COLOR = "&a";
    private static final String DOUBLE_TITLE_DESC =
            "&7一支箭连续击中 &f2 &7个靶子\\n&8镀层条件：一支箭连续击中 &f4 &7个靶子";
    private static final String DOUBLE_TITLE_PLATED_NAME = "{00E5FF>00B0FF>7C4DFF}一箭双雕";
    private static final String DOUBLE_TITLE_PLATED_DESC =
            "&7一支箭连续击中 &f2 &7个靶子\\n&6✦ 已镀层";

    private final ArcheryPlugin plugin;
    private final Map<UUID, ArcherySession> sessions = new LinkedHashMap<>();
    private final Map<UUID, EditSession> edits = new LinkedHashMap<>();
    /** 正在聊天栏等待输入基础分的玩家；聊天事件是异步的，所以用并发集合。 */
    private final Set<UUID> awaitingScore = ConcurrentHashMap.newKeySet();
    /** 正在聊天栏等待输入区域参数（数量/权重/保底）的玩家。 */
    private final Set<UUID> awaitingParams = ConcurrentHashMap.newKeySet();
    private final List<LeaderBoard> leaderboards = new ArrayList<>();
    private final Random random = new Random();
    private final NamespacedKey bowKey;
    private final NamespacedKey arrowKey;
    private final NamespacedKey editStickKey;
    private final NamespacedKey editConfirmKey;
    private final NamespacedKey editSaveKey;
    private final NamespacedKey editExitKey;
    /** 靶子展示实体的标记（值是所属玩家 UUID），用于兜底清理残留。 */
    private final NamespacedKey targetKey;

    private ArcherySettings settings;
    private Location start;
    private YamlConfiguration data;

    private BukkitTask tickTask;
    private BukkitTask maintenanceTask;
    private long lastTickErrorLog;

    private ArcheryVenueSession venue;

    public ArcheryManager(ArcheryPlugin plugin) {
        this.plugin = plugin;
        this.bowKey = new NamespacedKey(plugin, "archery_bow");
        this.arrowKey = new NamespacedKey(plugin, "archery_arrow");
        this.editStickKey = new NamespacedKey(plugin, "edit_stick");
        this.editConfirmKey = new NamespacedKey(plugin, "edit_confirm");
        this.editSaveKey = new NamespacedKey(plugin, "edit_save");
        this.editExitKey = new NamespacedKey(plugin, "edit_exit");
        this.targetKey = new NamespacedKey(plugin, "target_display");
    }

    // ---------- 加载 / 保存 ----------

    public void load() {
        settings = ArcherySettings.load(plugin.getConfig());
        start = settings.start();

        if (data == null) {
            data = PlayerStats.load(NAMESPACE, new File(plugin.getDataFolder(), "data.yml"));
        }
        migrateLegacyRecords();
        loadLeaderboards();
        if (venue == null) {
            venue = new ArcheryVenueSession(this);
        }
        publishRegions();

        if (tickTask == null) {
            tickTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, TICK_PERIOD);
        }
        if (maintenanceTask == null) {
            maintenanceTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> prepareDisplays(false), 100L, 100L);
        }
        ArcherySettings loaded = settings;
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (settings == loaded) {
                prepareDisplays(true);
            }
        }, 20L);

        StringBuilder summary = new StringBuilder();
        for (ArcherySettings.Difficulty difficulty : settings.difficulties) {
            if (summary.length() > 0) {
                summary.append("，");
            }
            summary.append(difficulty.name).append(' ').append(difficulty.regions.size()).append(" 区");
        }
        plugin.getLogger().info("箭术大师已加载：" + summary
                + "，站位" + (start == null ? "未配置" : "已配置")
                + "，时长 " + settings.gameSeconds + " 秒，记录 " + recordCount() + " 人。");

        ensureTitles();
    }

    /** 让两个称号提前出现在头衔菜单里，不必等第一个玩家达成。 */
    private void ensureTitles() {
        GameTitles.ensure(SCORE_TITLE_ID, SCORE_TITLE_NAME, SCORE_TITLE_COLOR, SCORE_TITLE_DESC);
        GameTitles.ensure(DOUBLE_TITLE_ID, DOUBLE_TITLE_NAME, DOUBLE_TITLE_COLOR, DOUBLE_TITLE_DESC);
    }

    public void onDisable() {
        closeEdits(EndReason.ADMIN_STOP, false);
        for (ArcherySession session : new ArrayList<>(sessions.values())) {
            session.complete(Bukkit.getPlayer(session.playerId), EndReason.ADMIN_STOP, "服务器关闭", false, true);
        }
        if (venue != null) {
            venue.end(EndReason.ADMIN_STOP);
            venue = null;
        }
        purgeAll();
    }

    public void reload() {
        closeEdits(EndReason.ADMIN_STOP, true);
        for (ArcherySession session : new ArrayList<>(sessions.values())) {
            session.complete(Bukkit.getPlayer(session.playerId), EndReason.ADMIN_STOP, "重载", true, true);
        }
        plugin.reloadConfig();
        load();
    }

    private void closeEdits(EndReason reason, boolean message) {
        for (EditSession edit : new ArrayList<>(edits.values())) {
            edit.showExit = message;
            edit.end(reason);
        }
    }

    private void publishRegions() {
        // 难度可以复用同一片靶场。重叠的靶区只由公共靶场会话声明一次。
        List<ArenaRegion> bounds = new ArrayList<>();
        if (start != null) {
            bounds.add(ArenaRegion.box(NAMESPACE, "", start.getBlock().getLocation(),
                    start.getBlock().getLocation().add(0.99, 1.99, 0.99)));
        }
        for (ArcherySettings.Difficulty difficulty : settings.difficulties) {
            if (!difficulty.enabled) {
                continue;
            }
            for (TargetRegion target : difficulty.regions) {
                ArenaRegion box = new ArenaRegion(NAMESPACE, "", target.world().getName(),
                        target.minX(), target.minY(), target.minZ(), target.maxX(), target.maxY(), target.maxZ());
                for (int i = 0; i < bounds.size();) {
                    ArenaRegion other = bounds.get(i);
                    if (box.intersects(other)) {
                        box = new ArenaRegion(NAMESPACE, "", box.world(),
                                Math.min(box.x1(), other.x1()), Math.min(box.y1(), other.y1()), Math.min(box.z1(), other.z1()),
                                Math.max(box.x2(), other.x2()), Math.max(box.y2(), other.y2()), Math.max(box.z2(), other.z2()));
                        bounds.remove(i);
                        i = 0;
                    } else {
                        i++;
                    }
                }
                bounds.add(box);
            }
        }
        Regions.begin(NAMESPACE);
        for (int i = 0; i < bounds.size(); i++) {
            ArenaRegion box = bounds.get(i);
            RegionRegistry.register(new ArenaRegion(NAMESPACE, "靶场-" + (i + 1), box.world(),
                    box.x1(), box.y1(), box.z1(), box.x2(), box.y2(), box.z2()));
        }
    }

    public List<ArcherySettings.Difficulty> difficulties() {
        return settings.difficulties;
    }

    public ArcherySettings.Difficulty difficultyById(String id) {
        return settings.difficulty(id);
    }

    public ArcherySettings.Difficulty defaultDifficulty() {
        return settings.defaultDifficulty();
    }

    private String configProblem(Player p, ArcherySettings.Difficulty difficulty) {
        if (!difficulty.enabled) {
            return "&c这个难度还没有开放。";
        }
        World playWorld = start != null ? start.getWorld() : p.getWorld();
        if (playWorld == null) {
            return "&c世界不可用，请联系管理员。";
        }
        if (regionsFor(difficulty, playWorld).isEmpty()) {
            return "&c" + difficulty.name + "难度在这个世界还没有配置靶场区域，请联系管理员（/archery edit "
                    + difficulty.id + "）。";
        }
        return null;
    }

    /** 只取该难度、本局世界里的区域。 */
    private List<TargetRegion> regionsFor(ArcherySettings.Difficulty difficulty, World world) {
        List<TargetRegion> out = new ArrayList<>();
        if (difficulty == null || world == null) {
            return out;
        }
        for (TargetRegion region : difficulty.regions) {
            if (region.world().equals(world)) {
                out.add(region);
            }
        }
        return out;
    }

    private void saveRegions(ArcherySettings.Difficulty difficulty) {
        List<Map<String, Object>> list = new ArrayList<>();
        for (TargetRegion region : difficulty.regions) {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("world", region.world().getName());
            map.put("min-x", region.minX());
            map.put("min-y", region.minY());
            map.put("min-z", region.minZ());
            map.put("max-x", region.maxX());
            map.put("max-y", region.maxY());
            map.put("max-z", region.maxZ());
            map.put("base-score", region.baseScore());
            map.put("axis", region.axis().key);
            map.put("count", region.count());
            Map<String, Object> weights = new LinkedHashMap<>();
            Map<String, Object> guaranteed = new LinkedHashMap<>();
            for (RegionMetric metric : RegionMetric.values()) {
                weights.put(metric.key, region.weight(metric));
                guaranteed.put(metric.key, region.minimum(metric));
            }
            map.put("weights", weights);
            map.put("guaranteed", guaranteed);
            list.add(map);
        }
        plugin.reloadConfig();
        plugin.getConfig().set("difficulties." + difficulty.id + ".regions", list);
        plugin.saveConfig();
        publishRegions();
    }

    // ---------- 开局 / 结束 ----------

    public void openDifficultyMenu(Player p) {
        if (edits.containsKey(p.getUniqueId())) {
            Chat.send(p, "&e你正在编辑靶场，先右键屏障退出编辑模式。");
            return;
        }
        if (sessions.containsKey(p.getUniqueId())) {
            Chat.send(p, "&e你已经在射箭中，用 &f/archery leave &e退出。");
            return;
        }
        p.openInventory(new DifficultyMenu(this, p).getInventory());
    }

    public void join(Player p, ArcherySettings.Difficulty difficulty) {
        UUID id = p.getUniqueId();
        if (difficulty == null) {
            Chat.send(p, "&c未知难度。");
            return;
        }
        if (edits.containsKey(id)) {
            Chat.send(p, "&e你正在编辑靶场，先右键屏障退出编辑模式。");
            return;
        }
        if (sessions.containsKey(id)) {
            Chat.send(p, "&e你已经在射箭中，用 &f/archery leave &e退出。");
            return;
        }
        String problem = configProblem(p, difficulty);
        if (problem != null) {
            Chat.send(p, problem);
            return;
        }
        if (HubAPI.gameOf(id) != null) {
            Chat.send(p, "&c你正在其它游戏中，先退出再来。");
            return;
        }
        if (p.getGameMode() == org.bukkit.GameMode.SPECTATOR) {
            Chat.send(p, "&c旁观模式不能射箭。");
            return;
        }

        World playWorld = start != null ? start.getWorld() : p.getWorld();
        ArcherySession session = new ArcherySession(this, id, p.getName(), playWorld, difficulty,
                new SavedInventory(p), settings.gameSeconds * 20);
        if (!session.join(p)) {
            session.end(EndReason.ABORT);
            Chat.send(p, "&c你正在其它游戏中，先退出再来。");
            return;
        }
        try {
            if (p.isInsideVehicle()) {
                p.leaveVehicle();
            }
            p.removePotionEffect(PotionEffectType.LEVITATION);
            p.removePotionEffect(PotionEffectType.SLOW_FALLING);
            p.setFlying(false);
            p.setFallDistance(0f);
            p.setVelocity(new Vector(0, 0, 0));
            if (start != null && !p.teleport(start)) {
                session.end(EndReason.ABORT);
                Chat.send(p, "&c传送到射击位失败，请稍后再试。");
                return;
            }
            sessions.put(id, session);
            p.getInventory().clear();
            p.getInventory().setItem(0, createBow());
            p.getInventory().setItem(1, createArrow());
            HubAPI.setPlaying(id, GAME_NAME);
            VoiceChat.joinHub(id);
            resetScale(p);
            session.start();
            fillTargets(session);
        } catch (RuntimeException ex) {
            Failures.recordAndWarn(NAMESPACE + ".开局", ex);
            session.end(EndReason.ERROR);
            Chat.send(p, "&c箭术大师开局失败，请稍后再试。");
            return;
        }

        Chat.title(p, "&6&l箭术大师 · " + difficulty.color + difficulty.name,
                "&f" + settings.gameSeconds + " 秒内射中更多靶子！", 2);
        Chat.send(p, "&6&l箭术大师 &7· " + difficulty.color + difficulty.name
                + " &7· &f命中得分 = 区域基础分 + 移动 +" + settings.bonusMoving
                + " + 快速 +" + settings.bonusFast + " + 缩小 +" + settings.bonusSmall
                + " &7（三项独立叠加）");
        Chat.actionBar(p, bar(session));
    }

    public void leave(Player p) {
        stop(p, EndReason.PLAYER_QUIT, "主动退出");
    }

    public void exitForLobby(Player p) {
        stop(p, EndReason.PLAYER_QUIT, "回主城");
        exitEdit(p, false);
    }

    private void stop(Player p, EndReason reason, String message) {
        ArcherySession session = sessions.get(p.getUniqueId());
        if (session != null) {
            session.complete(p, reason, message, true, true);
        }
    }

    void finishRound(Player p, ArcherySession s, String reason, boolean record, boolean restoreInventory) {
        if (!sessions.remove(s.playerId, s)) {
            return;
        }
        HubAPI.clearGame(s.playerId);
        clearTargets(s);
        clearArrows(s);

        int bestBefore = bestScore(s.playerId, s.difficulty);
        boolean newBest = record && s.score > bestBefore;
        if (record) {
            recordScore(s.playerId, s.playerName, s.score, s.difficulty);
            awardScoreTitle(s, p);
        }

        if (p == null || !p.isOnline()) {
            return;
        }
        if (restoreInventory) {
            s.inventory.apply(p);
        }
        Chat.actionBar(p, "");

        StringBuilder msg = new StringBuilder("&8[&6箭术大师&8] &7").append(s.difficulty.color)
                .append(s.difficulty.name).append(" &7· &f本局 &6").append(s.score).append(" &7分");
        if (newBest) {
            msg.append(" &a· 新纪录！");
        } else {
            msg.append(" &7· 最高 &6").append(bestScore(s.playerId, s.difficulty));
        }
        msg.append(" &8(").append(reason).append(")");
        Chat.send(p, msg.toString());
        Chat.title(p, "&6&l本局结束", "&f" + s.difficulty.name + " &7得分 &6" + s.score, 2);
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.7f, 1.2f);
    }

    /** 单局分数达标发称号；175 分及以上直接发镀层版。 */
    private void awardScoreTitle(ArcherySession s, Player p) {
        if (s.score < 100) {
            return;
        }
        boolean plated = s.score >= 175;
        boolean unlocked = plated
                ? GameTitles.grantOrCreatePlated(s.playerId, SCORE_TITLE_ID, SCORE_TITLE_NAME,
                        SCORE_TITLE_COLOR, SCORE_TITLE_DESC,
                        SCORE_TITLE_PLATED_NAME, SCORE_TITLE_PLATED_DESC)
                : GameTitles.grantOrCreate(s.playerId, SCORE_TITLE_ID, SCORE_TITLE_NAME,
                        SCORE_TITLE_COLOR, SCORE_TITLE_DESC);
        if (unlocked && p != null && p.isOnline()) {
            Chat.send(p, plated
                    ? "&6你获得了镀层称号 &e[箭术大师]&6！"
                    : "&6你获得了称号 &e[箭术大师]&6！");
        }
    }

    private void clearTargets(ArcherySession s) {
        for (TargetInstance t : new ArrayList<>(s.targets)) {
            removeDisplay(s.world, t.displayId, t.x, t.y, t.z);
        }
        s.targets.clear();
        purgeOrphans(s.playerId, s.world);
    }

    /** 删除靶子实体；区块已卸载时先加载区块再删，避免客户端只留下贴图。 */
    private void removeDisplay(World world, UUID displayId, double x, double y, double z) {
        Entity entity = Bukkit.getEntity(displayId);
        if (entity == null && world != null) {
            world.getChunkAt(((int) Math.floor(x)) >> 4, ((int) Math.floor(z)) >> 4).load();
            entity = Bukkit.getEntity(displayId);
        }
        if (entity != null) {
            entity.remove();
        }
    }

    /** 兜底：清掉该玩家遗留在世界里的靶子展示实体。 */
    private void purgeOrphans(UUID owner, World world) {
        if (world == null) {
            return;
        }
        String marker = owner.toString();
        for (BlockDisplay display : world.getEntitiesByClass(BlockDisplay.class)) {
            String value = display.getPersistentDataContainer().get(targetKey, PersistentDataType.STRING);
            if (marker.equals(value)) {
                display.remove();
            }
        }
    }

    /** 同一块靶场供多个难度共用。异步预载去重，实体操作只在主线程完成。 */
    private void prepareDisplays(boolean includeTargets) {
        record VenueChunk(World world, int x, int z) {}
        ArcherySettings loaded = settings;
        Set<VenueChunk> chunks = new LinkedHashSet<>();
        for (LeaderBoard board : leaderboards) {
            if (board.loc.isWorldLoaded() && !board.loc.isChunkLoaded()) {
                chunks.add(new VenueChunk(board.loc.getWorld(), board.loc.getBlockX() >> 4, board.loc.getBlockZ() >> 4));
            }
        }
        if (includeTargets) {
            for (ArcherySettings.Difficulty difficulty : loaded.difficulties) {
                for (TargetRegion region : difficulty.regions) {
                    World world = region.world();
                    if (world == null) {
                        continue;
                    }
                    int minChunkX = ((int) Math.floor(region.minX())) >> 4;
                    int maxChunkX = ((int) Math.floor(region.maxX())) >> 4;
                    int minChunkZ = ((int) Math.floor(region.minZ())) >> 4;
                    int maxChunkZ = ((int) Math.floor(region.maxZ())) >> 4;
                    for (int cx = minChunkX; cx <= maxChunkX; cx++) {
                        for (int cz = minChunkZ; cz <= maxChunkZ; cz++) {
                            if (!world.isChunkLoaded(cx, cz)) {
                                chunks.add(new VenueChunk(world, cx, cz));
                            }
                        }
                    }
                }
            }
        }
        Runnable finish = () -> {
            if (settings != loaded) {
                return; // 旧配置的异步回调不得修改重载后的展示。
            }
            if (includeTargets) {
                purgeAll();
            }
            refreshLeaderboards();
        };
        if (chunks.isEmpty()) {
            finish.run();
            return;
        }
        CompletableFuture.allOf(chunks.stream()
                .map(c -> c.world().getChunkAtAsync(c.x(), c.z(), true))
                .toArray(CompletableFuture[]::new)).whenComplete((ignored, failure) -> {
            if (failure != null) {
                Failures.recordAndWarn("ArcheryMaster.预载靶场", failure);
            }
            if (plugin.isEnabled()) {
                Bukkit.getScheduler().runTask(plugin, finish);
            }
        });
    }

    /** 启动/关服时清理所有残留靶子实体（崩溃后持久化实体可能留在世界里）。 */
    private void purgeAll() {
        for (World world : Bukkit.getWorlds()) {
            for (BlockDisplay display : world.getEntitiesByClass(BlockDisplay.class)) {
                if (display.getPersistentDataContainer().has(targetKey, PersistentDataType.STRING)
                        && !isActiveTarget(display.getUniqueId())) {
                    display.remove();
                }
            }
        }
    }

    private boolean isActiveTarget(UUID displayId) {
        for (ArcherySession s : sessions.values()) {
            for (TargetInstance target : s.targets) {
                if (target.displayId.equals(displayId)) {
                    return true;
                }
            }
        }
        return false;
    }

    private void clearArrows(ArcherySession s) {
        for (UUID arrowId : new ArrayList<>(s.arrows.keySet())) {
            Entity entity = Bukkit.getEntity(arrowId);
            if (entity != null) {
                entity.remove();
            }
        }
        s.arrows.clear();
    }

    // ---------- tick ----------

    private void tick() {
        if (sessions.isEmpty()) {
            return;
        }
        try {
            tickSessions();
        } catch (Throwable ex) {
            long now = System.currentTimeMillis();
            if (now - lastTickErrorLog > 60_000L) {
                lastTickErrorLog = now;
                plugin.getLogger().log(java.util.logging.Level.WARNING,
                        "箭术大师 tick 异常（同分钟内不再重复打印）", ex);
            }
        }
    }

    private void tickSessions() {
        for (ArcherySession s : new ArrayList<>(sessions.values())) {
            if (s.state() != SessionState.RUNNING) {
                continue;
            }
            Player p = Bukkit.getPlayer(s.playerId);
            if (p == null || !p.isOnline()) {
                s.complete(null, EndReason.PLAYER_QUIT, "下线", true, false);
                continue;
            }
            if (!p.getWorld().equals(s.world)) {
                s.complete(p, EndReason.PLAYER_QUIT, "离开区域", true, true);
                continue;
            }
            if (p.isFlying() || p.isGliding()) {
                s.complete(p, EndReason.ABORT, "使用了飞行", true, true);
                continue;
            }

            s.ticksLeft--;
            if (s.ticksLeft <= 0) {
                s.complete(p, EndReason.ROUND_END, "时间到", true, true);
                continue;
            }
            s.tickCounter++;
            if (s.tickCounter % 20 == 0) {
                ensureItems(p);
                resetScale(p);
            }
            tickTargets(s);
            detectHits(p, s);
            if (s.tickCounter % 10 == 0) {
                Chat.actionBar(p, bar(s));
            }
        }
    }

    private String bar(ArcherySession s) {
        int seconds = Math.max(0, (s.ticksLeft + 19) / 20);
        return "&6箭术大师 &8· " + s.difficulty.color + s.difficulty.name
                + " &8· &f剩余 &e" + seconds + "s &8· &f得分 &6" + s.score
                + " &8· &f最高 &e" + bestScore(s.playerId, s.difficulty);
    }

    // ---------- 靶子 ----------

    private void fillTargets(ArcherySession s) {
        for (TargetRegion region : regionsFor(s.difficulty, s.world)) {
            int desired = region.count();
            while (countInRegion(s, region) < desired
                    && s.targets.size() < s.difficulty.gen.safetyMax) {
                if (!spawnTarget(s, region)) {
                    break;
                }
            }
        }
    }

    private int countInRegion(ArcherySession s, TargetRegion region) {
        int count = 0;
        for (TargetInstance target : s.targets) {
            if (target.region == region) {
                count++;
            }
        }
        return count;
    }

    private int countType(ArcherySession s, TargetRegion region, TargetType type) {
        int count = 0;
        for (TargetInstance target : s.targets) {
            if (target.region == region && target.type == type) {
                count++;
            }
        }
        return count;
    }

    private int countSmall(ArcherySession s, TargetRegion region) {
        int count = 0;
        for (TargetInstance target : s.targets) {
            if (target.region == region && target.small) {
                count++;
            }
        }
        return count;
    }

    private RegionMetric metricFor(TargetType type) {
        return switch (type) {
            case FIXED -> RegionMetric.FIXED;
            case MOVING -> RegionMetric.MOVING;
            case FAST -> RegionMetric.FAST;
        };
    }

    /** 先补未达保底的运动类型，再按权重随机。 */
    private TargetType chooseType(ArcherySession s, TargetRegion region) {
        List<TargetType> deficits = new ArrayList<>();
        for (TargetType type : TargetType.values()) {
            if (countType(s, region, type) < region.minimum(metricFor(type))) {
                deficits.add(type);
            }
        }
        if (!deficits.isEmpty()) {
            return deficits.get(random.nextInt(deficits.size()));
        }
        int fixed = region.weight(RegionMetric.FIXED);
        int moving = region.weight(RegionMetric.MOVING);
        int fast = region.weight(RegionMetric.FAST);
        int total = fixed + moving + fast;
        if (total <= 0) {
            return TargetType.FIXED;
        }
        int roll = random.nextInt(total);
        if (roll < fixed) {
            return TargetType.FIXED;
        }
        roll -= fixed;
        return roll < moving ? TargetType.MOVING : TargetType.FAST;
    }

    /** 先补缩小保底，再按“正常/缩小”权重随机。 */
    private boolean chooseSmall(ArcherySession s, TargetRegion region) {
        if (countSmall(s, region) < region.minimum(RegionMetric.SMALL)) {
            return true;
        }
        int normal = region.weight(RegionMetric.NORMAL);
        int small = region.weight(RegionMetric.SMALL);
        int total = normal + small;
        if (total <= 0) {
            return false;
        }
        return random.nextInt(total) >= normal;
    }

    private double speedFor(ArcherySettings.TargetGen gen, TargetType type) {
        if (type == TargetType.FIXED) {
            return 0.0;
        }
        double fastLine = Math.max(gen.minSpeed, Math.min(gen.maxSpeed, gen.fastSpeed));
        if (type == TargetType.MOVING) {
            double low = gen.minSpeed;
            double high = fastLine;
            if (high <= low) {
                return Math.max(0.25, low);
            }
            return low + random.nextDouble() * (high - low);
        }
        double low = Math.max(gen.minSpeed, gen.fastSpeed);
        double high = Math.max(low, gen.maxSpeed);
        if (high <= low) {
            return Math.max(0.25, low);
        }
        return low + random.nextDouble() * (high - low);
    }

    private boolean spawnTarget(ArcherySession s, TargetRegion region) {
        ArcherySettings.TargetGen gen = s.difficulty.gen;
        if (s.state() != SessionState.RUNNING || s.targets.size() >= gen.safetyMax) {
            return false;
        }

        boolean small = chooseSmall(s, region);
        double size = small ? gen.smallScale : 1.0;
        TargetType type = chooseType(s, region);
        double speed = speedFor(gen, type);
        boolean moving = type != TargetType.FIXED;

        Location point = region.randomPoint(random, size);
        for (int attempt = 0; attempt < 24; attempt++) {
            boolean ok = true;
            for (TargetInstance other : s.targets) {
                double dx = point.getX() - other.x;
                double dy = point.getY() - other.y;
                double dz = point.getZ() - other.z;
                if (dx * dx + dy * dy + dz * dz < 1.5 * 1.5) {
                    ok = false;
                    break;
                }
            }
            if (ok) {
                break;
            }
            point = region.randomPoint(random, size);
        }

        double vx = 0.0;
        double vz = 0.0;
        if (moving) {
            // 只在区域指定的那条轴上往返，另一轴保持不动。
            double direction = random.nextBoolean() ? 1.0 : -1.0;
            double magnitude = speed / 20.0;
            if (region.axis() == TargetAxis.X) {
                vx = direction * magnitude;
            } else {
                vz = direction * magnitude;
            }
        }

        Material material = switch (type) {
            case FIXED -> gen.fixedBlock;
            case MOVING -> gen.movingBlock;
            case FAST -> gen.fastBlock;
        };
        if (!point.getChunk().isLoaded()) {
            point.getChunk().load();
        }
        Location spawnLocation = point.clone();
        float offset = (float) (-size / 2.0);
        BlockDisplay display = s.world.spawn(spawnLocation, BlockDisplay.class, entity -> {
            entity.setBlock(material.createBlockData());
            // 持久化：区块卸载时实体不会被服务端静默丢弃，结束才能可靠地发销毁包。
            entity.setPersistent(true);
            entity.getPersistentDataContainer().set(targetKey, PersistentDataType.STRING,
                    s.playerId.toString());
            entity.setInvulnerable(true);
            entity.setGravity(false);
            entity.setShadowRadius(0f);
            entity.setShadowStrength(0f);
            entity.setTransformation(new Transformation(
                    new Vector3f(offset, offset, offset),
                    new Quaternionf(),
                    new Vector3f((float) size, (float) size, (float) size),
                    new Quaternionf()));
            if (small) {
                entity.setGlowing(true);
                entity.setGlowColorOverride(gen.smallGlowColor);
            }
        });
        for (Player other : Bukkit.getOnlinePlayers()) {
            if (!other.getUniqueId().equals(s.playerId)) {
                other.hideEntity(plugin, display);
            }
        }
        s.targets.add(new TargetInstance(display.getUniqueId(), region, type,
                point.getX(), point.getY(), point.getZ(), vx, vz, small, speed,
                System.currentTimeMillis(), size, region.baseScore()));
        return true;
    }

    private void tickTargets(ArcherySession s) {
        if (s.targets.isEmpty()) {
            return;
        }
        long now = System.currentTimeMillis();
        long lifetimeMs = s.difficulty.gen.lifetimeSeconds * 1000L;
        for (TargetInstance t : new ArrayList<>(s.targets)) {
            Entity entity = Bukkit.getEntity(t.displayId);
            if (!(entity instanceof BlockDisplay display) || !display.isValid()) {
                if (entity != null) {
                    entity.remove();
                }
                s.targets.remove(t);
                scheduleRespawn(s, t.region);
                continue;
            }
            if (lifetimeMs > 0 && now - t.spawnedAt >= lifetimeMs) {
                display.remove();
                s.targets.remove(t);
                scheduleRespawn(s, t.region);
                continue;
            }
            if (!t.moving()) {
                continue;
            }

            double half = t.size / 2.0;
            double minX = Math.min(t.region.minX() + half, t.region.maxX() - half);
            double maxX = Math.max(t.region.minX() + half, t.region.maxX() - half);
            double minZ = Math.min(t.region.minZ() + half, t.region.maxZ() - half);
            double maxZ = Math.max(t.region.minZ() + half, t.region.maxZ() - half);

            t.x += t.vx;
            t.z += t.vz;
            if (t.x <= minX) {
                t.x = minX;
                t.vx = Math.abs(t.vx);
            } else if (t.x >= maxX) {
                t.x = maxX;
                t.vx = -Math.abs(t.vx);
            }
            if (t.z <= minZ) {
                t.z = minZ;
                t.vz = Math.abs(t.vz);
            } else if (t.z >= maxZ) {
                t.z = maxZ;
                t.vz = -Math.abs(t.vz);
            }
            display.teleport(new Location(s.world, t.x, t.y, t.z));
        }
    }

    private void scheduleRespawn(ArcherySession s, TargetRegion region) {
        UUID id = s.playerId;
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            ArcherySession current = sessions.get(id);
            if (current != null && current.state() == SessionState.RUNNING
                    && countInRegion(current, region) < region.count()
                    && current.targets.size() < current.difficulty.gen.safetyMax) {
                spawnTarget(current, region);
            }
        }, Math.max(1L, (long) s.difficulty.gen.respawnDelayTicks));
    }

    // ---------- 箭矢 ----------

    public void onArrowLaunched(Player p, Arrow arrow) {
        ArcherySession s = sessions.get(p.getUniqueId());
        if (s == null || s.state() != SessionState.RUNNING) {
            return;
        }
        arrow.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
        arrow.setPersistent(false);
        s.arrows.put(arrow.getUniqueId(), new ArcherySession.ArrowTrack(arrow.getLocation().clone()));
    }

    /** 箭命中方块/实体后立刻移除；靶子命中由每 tick 的扫掠检测负责。 */
    void onArrowHit(ArcherySession session, Arrow arrow) {
        if (session.arrows.remove(arrow.getUniqueId()) != null) {
            arrow.remove();
        }
    }

    private void detectHits(Player p, ArcherySession s) {
        if (s.arrows.isEmpty() || s.targets.isEmpty()) {
            return;
        }
        var iterator = s.arrows.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<UUID, ArcherySession.ArrowTrack> entry = iterator.next();
            Entity entity = Bukkit.getEntity(entry.getKey());
            if (!(entity instanceof Arrow arrow) || !arrow.isValid() || arrow.isDead()) {
                iterator.remove();
                continue;
            }
            ArcherySession.ArrowTrack track = entry.getValue();
            Location now = arrow.getLocation();
            Location previous = track.previous;
            track.previous = now.clone();
            if (now.getWorld() == null || !now.getWorld().equals(s.world)) {
                arrow.remove();
                iterator.remove();
                continue;
            }

            Vector from = previous.toVector();
            Vector delta = now.toVector().subtract(from);
            double length = delta.length();
            if (length < 1.0e-5) {
                continue;
            }
            Vector direction = delta.clone().normalize();

            List<TargetInstance> hits = new ArrayList<>();
            List<Vector> points = new ArrayList<>();
            for (TargetInstance target : s.targets) {
                BoundingBox box = target.box();
                Vector point = null;
                if (box.contains(from)) {
                    point = from.clone();
                } else {
                    RayTraceResult result = box.rayTrace(from, direction, length + 0.05);
                    if (result != null) {
                        point = result.getHitPosition();
                    }
                }
                if (point != null) {
                    hits.add(target);
                    points.add(point);
                }
            }
            // 命中靶子后不删箭：箭会继续飞，能连续穿过多个靶子（靶子命中后立即移除，不会重复计分）。
            for (int i = 0; i < hits.size(); i++) {
                if (awardHit(p, s, hits.get(i), points.get(i))) {
                    track.targetsHit++;
                }
            }
            if (track.targetsHit >= 2) {
                awardArrowTitle(p, track.targetsHit);
            }
        }
    }

    private boolean awardHit(Player p, ArcherySession s, TargetInstance target, Vector point) {
        // 扫掠检测每 tick 只结算一次；移除成功才计分。
        if (!s.targets.remove(target)) {
            return false;
        }
        int gained = target.score(settings);
        s.score += gained;

        removeDisplay(s.world, target.displayId, target.x, target.y, target.z);
        scheduleRespawn(s, target.region);

        if (settings.sound) {
            p.playSound(p.getLocation(), Sound.ENTITY_ARROW_HIT_PLAYER, 1.0f, 1.2f);
        }
        if (settings.particle) {
            Location at = point != null
                    ? point.toLocation(s.world)
                    : new Location(s.world, target.x, target.y, target.z);
            s.world.spawnParticle(Particle.CRIT, at, 18, 0.25, 0.25, 0.25, 0.05);
            s.world.spawnParticle(Particle.HAPPY_VILLAGER, at, 8, 0.2, 0.2, 0.2, 0.01);
        }
        Chat.actionBar(p, "&a+" + gained + " &8(" + target.scoreBreakdown(settings) + ") &8· " + bar(s));
        return true;
    }

    /** 一支箭连续击中 2 个靶子发称号；4 个及以上直接发镀层版。 */
    private void awardArrowTitle(Player p, int hits) {
        if (hits < 2) {
            return;
        }
        boolean plated = hits >= 4;
        boolean unlocked = plated
                ? GameTitles.grantOrCreatePlated(p.getUniqueId(), DOUBLE_TITLE_ID, DOUBLE_TITLE_NAME,
                        DOUBLE_TITLE_COLOR, DOUBLE_TITLE_DESC,
                        DOUBLE_TITLE_PLATED_NAME, DOUBLE_TITLE_PLATED_DESC)
                : GameTitles.grantOrCreate(p.getUniqueId(), DOUBLE_TITLE_ID, DOUBLE_TITLE_NAME,
                        DOUBLE_TITLE_COLOR, DOUBLE_TITLE_DESC);
        if (unlocked) {
            Chat.send(p, plated
                    ? "&6你获得了镀层称号 &a[一箭双雕]&6！"
                    : "&6你获得了称号 &a[一箭双雕]&6！");
        }
    }

    // ---------- 弓与箭 ----------

    private ItemStack createBow() {
        ItemStack bow = new ItemStack(Material.BOW);
        ItemMeta meta = bow.getItemMeta();
        if (meta != null) {
            meta.displayName(Chat.noItalic(Chat.color("&6&l箭术大师之弓")));
            meta.setUnbreakable(true);
            meta.addEnchant(org.bukkit.enchantments.Enchantment.INFINITY, 1, true);
            meta.getPersistentDataContainer().set(bowKey, PersistentDataType.BYTE, (byte) 1);
            bow.setItemMeta(meta);
        }
        return bow;
    }

    private ItemStack createArrow() {
        ItemStack arrow = new ItemStack(Material.ARROW);
        ItemMeta meta = arrow.getItemMeta();
        if (meta != null) {
            meta.displayName(Chat.noItalic(Chat.color("&7箭术大师之箭")));
            meta.getPersistentDataContainer().set(arrowKey, PersistentDataType.BYTE, (byte) 1);
            arrow.setItemMeta(meta);
        }
        return arrow;
    }

    public boolean isBow(ItemStack item) {
        return item != null && item.getType() == Material.BOW && item.hasItemMeta()
                && item.getItemMeta().getPersistentDataContainer().has(bowKey, PersistentDataType.BYTE);
    }

    public boolean isArrow(ItemStack item) {
        return item != null && item.getType() == Material.ARROW && item.hasItemMeta()
                && item.getItemMeta().getPersistentDataContainer().has(arrowKey, PersistentDataType.BYTE);
    }

    private void ensureItems(Player p) {
        boolean hasBow = false;
        boolean hasArrow = false;
        for (ItemStack item : p.getInventory().getContents()) {
            if (isBow(item)) {
                hasBow = true;
            } else if (isArrow(item)) {
                hasArrow = true;
            }
        }
        if (!hasBow) {
            p.getInventory().setItem(0, createBow());
        }
        if (!hasArrow) {
            p.getInventory().setItem(1, createArrow());
        }
    }

    /** 局内不允许缩小：LobbyToys 的缩小药水靠 SCALE 基础值实现，进入时和局内每秒都恢复。 */
    private static void resetScale(Player p) {
        AttributeInstance scale = p.getAttribute(Attribute.SCALE);
        if (scale != null && Math.abs(scale.getBaseValue() - 1.0) > 1.0e-6) {
            scale.setBaseValue(1.0);
        }
    }

    /** 新进服的玩家看不到别人正在玩的靶子。 */
    public void hideTargetsFrom(Player p) {
        for (ArcherySession s : sessions.values()) {
            if (s.playerId.equals(p.getUniqueId())) {
                continue;
            }
            for (TargetInstance t : s.targets) {
                Entity entity = Bukkit.getEntity(t.displayId);
                if (entity != null) {
                    p.hideEntity(plugin, entity);
                }
            }
        }
    }

    // ---------- 编辑模式 ----------

    public void enterEdit(Player p, ArcherySettings.Difficulty difficulty) {
        UUID id = p.getUniqueId();
        if (difficulty == null) {
            Chat.send(p, "&c未知难度。");
            return;
        }
        if (edits.containsKey(id)) {
            Chat.send(p, "&e你已经在编辑模式。");
            return;
        }
        if (sessions.containsKey(id)) {
            Chat.send(p, "&e先退出射箭本局再编辑。");
            return;
        }
        if (HubAPI.gameOf(id) != null) {
            Chat.send(p, "&c你正在其它游戏中，先退出再来。");
            return;
        }
        EditSession edit = new EditSession(p, difficulty);
        if (!edit.join(p)) {
            edit.end(EndReason.ABORT);
            Chat.send(p, "&c你正在其它游戏中，先退出再来。");
            return;
        }
        edits.put(id, edit);
        edit.enterEditing();

        p.getInventory().clear();
        p.getInventory().setItem(0, createEditStick());
        p.getInventory().setItem(1, createEditConfirm());
        p.getInventory().setItem(2, createEditSave());
        p.getInventory().setItem(8, createEditExit());

        Chat.send(p, "&6&l箭术大师 · 编辑模式 · " + difficulty.color + difficulty.name);
        Chat.send(p, "&f1. 木棍：左键/右键点两个对角方块");
        Chat.send(p, "&f2. 下界之星：确认区域 → 聊天栏输入基础分和移动轴 → 再输入区域参数");
        Chat.send(p, "&f3. 绿宝石：保存场地（只保存当前难度）");
        Chat.send(p, "&f4. 屏障：退出（未保存的修改会丢弃）");
        Chat.send(p, "&7当前 &f" + difficulty.name + " &7难度已加载 &f" + edit.working.size() + " &7个区域。");
    }

    public void exitEdit(Player p, boolean message) {
        EditSession edit = edits.get(p.getUniqueId());
        if (edit != null) {
            edit.showExit = message;
            edit.end(EndReason.PLAYER_QUIT);
        }
    }

    public boolean isEditItem(ItemStack item) {
        return isEditStick(item) || isEditConfirm(item) || isEditSave(item) || isEditExit(item);
    }

    private boolean isEditStick(ItemStack item) {
        return marked(item, editStickKey);
    }

    private boolean isEditConfirm(ItemStack item) {
        return marked(item, editConfirmKey);
    }

    private boolean isEditSave(ItemStack item) {
        return marked(item, editSaveKey);
    }

    private boolean isEditExit(ItemStack item) {
        return marked(item, editExitKey);
    }

    private static boolean marked(ItemStack item, NamespacedKey key) {
        return item != null && item.hasItemMeta()
                && item.getItemMeta().getPersistentDataContainer().has(key, PersistentDataType.BYTE);
    }

    public void handleEditInteract(Player p, ItemStack item, Action action, Block clicked) {
        EditSession edit = edits.get(p.getUniqueId());
        if (edit == null || item == null) {
            return;
        }

        if (isEditStick(item)) {
            if (action != Action.LEFT_CLICK_BLOCK && action != Action.RIGHT_CLICK_BLOCK) {
                Chat.send(p, "&c请对着方块左键/右键设置两个对角。");
                return;
            }
            if (clicked == null) {
                Chat.send(p, "&c请对着方块点击。");
                return;
            }
            if (action == Action.LEFT_CLICK_BLOCK) {
                edit.pos1 = clicked.getLocation();
                Chat.send(p, "&a对角 1：&f" + locText(edit.pos1));
            } else {
                edit.pos2 = clicked.getLocation();
                Chat.send(p, "&a对角 2：&f" + locText(edit.pos2));
            }
            return;
        }

        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) {
            return;
        }

        if (isEditConfirm(item)) {
            if (awaitingScore.contains(p.getUniqueId()) || awaitingParams.contains(p.getUniqueId())) {
                Chat.send(p, "&e先把上一个区域的基础分和参数输入完（cancel 取消）。");
                return;
            }
            if (edit.pos1 == null || edit.pos2 == null) {
                Chat.send(p, "&c先用木棍设置两个对角方块。");
                return;
            }
            if (edit.pos1.getWorld() == null || edit.pos2.getWorld() == null
                    || !edit.pos1.getWorld().equals(edit.pos2.getWorld())) {
                Chat.send(p, "&c两个对角必须在同一个世界。");
                return;
            }
            edit.pendingPos1 = edit.pos1.clone();
            edit.pendingPos2 = edit.pos2.clone();
            edit.pos1 = null;
            edit.pos2 = null;
            awaitingScore.add(p.getUniqueId());
            Chat.send(p, "&e请输入这个区域的基础分和移动轴，例如 &f3 x &e或 &f3 z &7（只写数字默认 X 轴，cancel 取消）：");
            Chat.actionBar(p, "&e聊天栏输入：基础分 [x|z]");
            return;
        }

        if (isEditSave(item)) {
            edit.difficulty.regions.clear();
            edit.difficulty.regions.addAll(edit.working);
            saveRegions(edit.difficulty);
            edit.dirty = false;
            Chat.send(p, "&a已保存 &f" + edit.working.size() + " &a个区域到 &f"
                    + edit.difficulty.name + " &a难度的 config.yml。");
            return;
        }

        if (isEditExit(item)) {
            boolean dirty = edit.dirty;
            exitEdit(p, true);
            if (dirty) {
                Chat.send(p, "&7未保存的修改已丢弃。");
            }
        }
    }

    /** 聊天栏输入基础分 + 移动轴；返回 true 表示这条聊天已被编辑模式消费。 */
    public boolean handleScoreInput(Player p, String raw) {
        UUID id = p.getUniqueId();
        if (!awaitingScore.remove(id)) {
            return false;
        }
        EditSession edit = edits.get(id);
        if (edit == null || edit.pendingPos1 == null || edit.pendingPos2 == null) {
            return true;
        }
        String text = raw == null ? "" : raw.trim();
        if (text.equalsIgnoreCase("cancel") || text.equals("取消")) {
            edit.pendingPos1 = null;
            edit.pendingPos2 = null;
            Chat.send(p, "&7已取消本次区域。");
            return true;
        }
        int score;
        String[] parts = text.split("\\s+");
        if (parts.length > 2) {
            awaitingScore.add(id);
            Chat.send(p, "&c格式：基础分 [x|z]（输入 cancel 取消）。");
            return true;
        }
        try {
            score = Integer.parseInt(parts[0]);
        } catch (NumberFormatException ex) {
            score = -1;
        }
        if (score < 1 || score > 100000) {
            awaitingScore.add(id);
            Chat.send(p, "&c请输入 1-100000 的基础分，可带轴：3 x（输入 cancel 取消）。");
            return true;
        }
        TargetAxis axis = TargetAxis.X;
        if (parts.length == 2) {
            TargetAxis parsed = TargetAxis.fromKey(parts[1]);
            if (parsed == null) {
                awaitingScore.add(id);
                Chat.send(p, "&c移动轴只能是 &fx &c或 &fz&c（输入 cancel 取消）。");
                return true;
            }
            axis = parsed;
        }
        edit.pendingBaseScore = score;
        edit.pendingAxis = axis;
        awaitingParams.add(id);
        Chat.send(p, "&a基础分 &f" + score + "&a、移动轴 &f" + axis.label + " &a已记录。接着输入该区域参数（空格分隔）：");
        Chat.send(p, "&f<靶子总数> <固定权重> <移动权重> <快速权重> <正常权重> <缩小权重>");
        Chat.send(p, "&f<固定保底> <移动保底> <快速保底> <缩小保底>");
        Chat.send(p, "&7直接输入 &fdone &7用默认值：&f" + TargetRegion.DEFAULT_COUNT + " "
                + TargetRegion.DEFAULT_WEIGHT_FIXED + " " + TargetRegion.DEFAULT_WEIGHT_MOVING + " "
                + TargetRegion.DEFAULT_WEIGHT_FAST + " " + TargetRegion.DEFAULT_WEIGHT_NORMAL + " "
                + TargetRegion.DEFAULT_WEIGHT_SMALL + " 0 0 0 0&7；输入 cancel 取消。");
        Chat.actionBar(p, "&e聊天栏输入区域参数，或 done 用默认值");
        return true;
    }

    /** 聊天栏输入区域参数；返回 true 表示这条聊天已被编辑模式消费。 */
    public boolean handleParamsInput(Player p, String raw) {
        UUID id = p.getUniqueId();
        if (!awaitingParams.remove(id)) {
            return false;
        }
        EditSession edit = edits.get(id);
        if (edit == null || edit.pendingPos1 == null || edit.pendingPos2 == null) {
            return true;
        }
        String text = raw == null ? "" : raw.trim();
        if (text.equalsIgnoreCase("cancel") || text.equals("取消")) {
            edit.pendingPos1 = null;
            edit.pendingPos2 = null;
            Chat.send(p, "&7已取消本次区域。");
            return true;
        }

        int count = TargetRegion.DEFAULT_COUNT;
        int[] weights = {
                TargetRegion.DEFAULT_WEIGHT_FIXED,
                TargetRegion.DEFAULT_WEIGHT_MOVING,
                TargetRegion.DEFAULT_WEIGHT_FAST,
                TargetRegion.DEFAULT_WEIGHT_NORMAL,
                TargetRegion.DEFAULT_WEIGHT_SMALL
        };
        int[] minimums = new int[RegionMetric.values().length];
        boolean useDefaults = text.equalsIgnoreCase("done") || text.equals("默认")
                || text.equals("skip") || text.isEmpty();
        if (!useDefaults) {
            String[] parts = text.split("\\s+");
            if (parts.length > 10) {
                awaitingParams.add(id);
                Chat.send(p, "&c最多 10 个数字：总数、五项权重、四项保底。");
                return true;
            }
            int[] values = new int[10];
            values[0] = count;
            System.arraycopy(weights, 0, values, 1, 5);
            for (int i = 0; i < parts.length; i++) {
                try {
                    values[i] = Integer.parseInt(parts[i]);
                } catch (NumberFormatException ex) {
                    awaitingParams.add(id);
                    Chat.send(p, "&c参数必须是整数（输入 cancel 取消）。");
                    return true;
                }
                if (values[i] < 0) {
                    awaitingParams.add(id);
                    Chat.send(p, "&c参数不能是负数（输入 cancel 取消）。");
                    return true;
                }
            }
            count = values[0];
            System.arraycopy(values, 1, weights, 0, 5);
            // 第 7~10 个数字依次是固定/移动/快速/缩小保底。
            minimums[RegionMetric.FIXED.ordinal()] = values[6];
            minimums[RegionMetric.MOVING.ordinal()] = values[7];
            minimums[RegionMetric.FAST.ordinal()] = values[8];
            minimums[RegionMetric.SMALL.ordinal()] = values[9];
        }

        if (count > 64) {
            awaitingParams.add(id);
            Chat.send(p, "&c靶子总数最多 64（输入 cancel 取消）。");
            return true;
        }
        int typeWeight = weights[0] + weights[1] + weights[2];
        int sizeWeight = weights[3] + weights[4];
        if (count > 0 && typeWeight <= 0) {
            awaitingParams.add(id);
            Chat.send(p, "&c固定/移动/快速权重不能全为 0（输入 cancel 取消）。");
            return true;
        }
        if (count > 0 && sizeWeight <= 0) {
            awaitingParams.add(id);
            Chat.send(p, "&c正常/缩小权重不能全为 0（输入 cancel 取消）。");
            return true;
        }
        int minimumSum = 0;
        for (int value : minimums) {
            minimumSum += value;
        }
        if (minimumSum > count) {
            awaitingParams.add(id);
            Chat.send(p, "&c保底数量之和不能超过靶子总数（输入 cancel 取消）。");
            return true;
        }

        TargetRegion base = TargetRegion.fromCorners(edit.pendingPos1.getWorld(),
                edit.pendingPos1, edit.pendingPos2, edit.pendingBaseScore);
        TargetRegion region = base.withAxis(edit.pendingAxis).with(edit.pendingBaseScore, count,
                weights, minimums);
        edit.working.add(region);
        edit.pendingPos1 = null;
        edit.pendingPos2 = null;
        edit.dirty = true;
        Chat.send(p, "&a已添加区域 #" + edit.working.size() + "：&f" + region.describe());
        Chat.send(p, "&7" + region.settingsLine());
        Chat.send(p, "&7右键绿宝石保存场地。");
        return true;
    }

    private ItemStack createEditStick() {
        return editItem(Material.STICK, "&e区域选择棒",
                List.of("&7左键：设置对角 1", "&7右键：设置对角 2"), editStickKey);
    }

    private ItemStack createEditConfirm() {
        return editItem(Material.NETHER_STAR, "&b确认区域",
                List.of("&7两个对角都设置好后右键", "&7输入基础分、移动轴和靶子参数"), editConfirmKey);
    }

    private ItemStack createEditSave() {
        return editItem(Material.EMERALD, "&a保存场地",
                List.of("&7把当前难度的所有区域写入 config.yml"), editSaveKey);
    }

    private ItemStack createEditExit() {
        return editItem(Material.BARRIER, "&c退出编辑模式",
                List.of("&7未保存的修改会丢弃"), editExitKey);
    }

    private ItemStack editItem(Material material, String name, List<String> loreLines, NamespacedKey key) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.displayName(Chat.noItalic(Chat.color(name)));
            List<Component> lore = new ArrayList<>();
            for (String line : loreLines) {
                lore.add(Chat.noItalic(Chat.color(line)));
            }
            meta.lore(lore);
            meta.getPersistentDataContainer().set(key, PersistentDataType.BYTE, (byte) 1);
            item.setItemMeta(meta);
        }
        return item;
    }

    // ---------- 管理命令 ----------

    public List<String> listRegions(ArcherySettings.Difficulty difficulty) {
        List<String> out = new ArrayList<>();
        List<TargetRegion> regions = difficulty.regions;
        if (regions.isEmpty()) {
            out.add("&7" + difficulty.name + "难度还没有配置区域，用 /archery edit " + difficulty.id + " 添加。");
            return out;
        }
        int index = 1;
        for (TargetRegion region : regions) {
            out.add("&e#" + index + " &f" + region.describe());
            out.add("&7   " + region.settingsLine());
            index++;
        }
        return out;
    }

    public boolean removeRegion(ArcherySettings.Difficulty difficulty, int index) {
        if (index < 1 || index > difficulty.regions.size()) {
            return false;
        }
        difficulty.regions.remove(index - 1);
        saveRegions(difficulty);
        return true;
    }

    private TargetRegion regionAt(ArcherySettings.Difficulty difficulty, int index) {
        if (index < 1 || index > difficulty.regions.size()) {
            return null;
        }
        return difficulty.regions.get(index - 1);
    }

    private void replaceRegion(ArcherySettings.Difficulty difficulty, int index, TargetRegion region) {
        difficulty.regions.set(index - 1, region);
        saveRegions(difficulty);
    }

    public boolean setRegionCount(ArcherySettings.Difficulty difficulty, int index, int value) {
        TargetRegion region = regionAt(difficulty, index);
        if (region == null || value < 0 || value > 64 || region.minimumSum() > value) {
            return false;
        }
        replaceRegion(difficulty, index, region.with(-1, value, null, null));
        return true;
    }

    public boolean setRegionWeight(ArcherySettings.Difficulty difficulty, int index,
                                   RegionMetric metric, int value) {
        TargetRegion region = regionAt(difficulty, index);
        if (region == null || metric == null || value < 0 || value > 100000) {
            return false;
        }
        replaceRegion(difficulty, index, region.withWeight(metric, value));
        return true;
    }

    public boolean setRegionMinimum(ArcherySettings.Difficulty difficulty, int index,
                                    RegionMetric metric, int value) {
        TargetRegion region = regionAt(difficulty, index);
        if (region == null || metric == null || value < 0 || value > region.count()) {
            return false;
        }
        int total = region.minimumSum() - region.minimum(metric) + value;
        if (total > region.count()) {
            return false;
        }
        replaceRegion(difficulty, index, region.withMinimum(metric, value));
        return true;
    }

    public boolean setRegionScore(ArcherySettings.Difficulty difficulty, int index, int value) {
        TargetRegion region = regionAt(difficulty, index);
        if (region == null || value < 1 || value > 100000) {
            return false;
        }
        replaceRegion(difficulty, index, region.with(value, -1, null, null));
        return true;
    }

    public boolean setRegionAxis(ArcherySettings.Difficulty difficulty, int index, TargetAxis axis) {
        TargetRegion region = regionAt(difficulty, index);
        if (region == null || axis == null) {
            return false;
        }
        replaceRegion(difficulty, index, region.withAxis(axis));
        return true;
    }

    public void setStart(Player p) {
        Location loc = p.getLocation();
        settings.startWorld = loc.getWorld() == null ? "" : loc.getWorld().getName();
        settings.startX = loc.getX();
        settings.startY = loc.getY();
        settings.startZ = loc.getZ();
        settings.startYaw = loc.getYaw();
        settings.startPitch = loc.getPitch();
        start = settings.start();
        saveStart();
        Chat.send(p, "&a射击站位已设置：&f" + locText(start));
        if (start != null) {
            for (ArcherySettings.Difficulty difficulty : settings.difficulties) {
                if (regionsFor(difficulty, start.getWorld()).isEmpty()) {
                    Chat.send(p, "&e注意：" + difficulty.name + "难度在这个世界还没有配置区域（/archery edit "
                            + difficulty.id + "）。");
                }
            }
        }
    }

    private void saveStart() {
        plugin.reloadConfig();
        FileConfiguration cfg = plugin.getConfig();
        cfg.set("start.world", settings.startWorld);
        cfg.set("start.x", settings.startX);
        cfg.set("start.y", settings.startY);
        cfg.set("start.z", settings.startZ);
        cfg.set("start.yaw", (double) settings.startYaw);
        cfg.set("start.pitch", (double) settings.startPitch);
        plugin.saveConfig();
        publishRegions();
    }

    public List<String> difficultyInfo() {
        List<String> out = new ArrayList<>();
        for (ArcherySettings.Difficulty difficulty : settings.difficulties) {
            out.add("&b" + difficulty.name + " &7(" + difficulty.id + ") &f- "
                    + (difficulty.enabled ? "&a开放" : "&c关闭") + " &7· 区域 &f"
                    + difficulty.regions.size() + " 个");
        }
        out.add("&b射击站位：&f" + (start == null
                ? "&7未配置（从玩家当前位置开玩）" : locText(start)));
        out.add("&b每局时长：&f" + settings.gameSeconds + " 秒 &7· &b记录：&f" + recordCount() + " 人");
        out.add("&b加成：&f移动 +" + settings.bonusMoving + " &7· &b快速 +"
                + settings.bonusFast + " &7· &b缩小 +" + settings.bonusSmall);
        return out;
    }

    public List<String> regionInfo(ArcherySettings.Difficulty difficulty) {
        List<String> out = new ArrayList<>();
        out.add("&b难度：&f" + difficulty.name + " &7(" + difficulty.id + ") &7· "
                + (difficulty.enabled ? "&a开放" : "&c关闭"));
        out.addAll(listRegions(difficulty));
        ArcherySettings.TargetGen gen = difficulty.gen;
        out.add("&b生成：&f安全上限 " + gen.safetyMax + " &7· &b刷新 " + gen.respawnDelayTicks
                + " 刻 &7· &b存在 " + (gen.lifetimeSeconds <= 0 ? "永久" : gen.lifetimeSeconds + " 秒"));
        out.add("&b速度：&f" + gen.minSpeed + "~" + gen.maxSpeed + " 格/秒 &7· &b快速线 "
                + gen.fastSpeed + " &7· &b缩小比例 " + gen.smallScale);
        return out;
    }

    public List<String> debugInfo(UUID id) {
        ArcherySession s = sessions.get(id);
        if (s == null) {
            return List.of("&7当前不在游戏中。");
        }
        List<String> out = new ArrayList<>();
        out.add("&b难度：" + s.difficulty.color + s.difficulty.name + " &7· &b得分 " + s.score
                + " &7剩余 " + ((s.ticksLeft + 19) / 20) + "s &7靶子 " + s.targets.size()
                + " &7飞行中的箭 " + s.arrows.size());
        for (TargetInstance t : s.targets) {
            out.add("&7- &f" + t.typeName() + " &7基础 " + t.baseScore
                    + " &7本次 " + t.score(settings) + " &7(" + fmt(t.x) + ", "
                    + fmt(t.y) + ", " + fmt(t.z) + ")"
                    + (t.moving() ? " &7速度 " + fmt(t.speed) + " 格/秒" : ""));
        }
        return out;
    }

    private static String locText(Location loc) {
        if (loc == null || loc.getWorld() == null) {
            return "?";
        }
        return loc.getWorld().getName() + " (" + fmt(loc.getX()) + ", " + fmt(loc.getY())
                + ", " + fmt(loc.getZ()) + ")";
    }

    private static String fmt(double value) {
        return String.format("%.1f", value);
    }

    // ---------- 排行榜 ----------

    private void loadLeaderboards() {
        leaderboards.clear();
        for (Map<?, ?> raw : plugin.getConfig().getMapList("leaderboards")) {
            Location loc = readLbLocation(raw);
            if (loc == null) {
                continue;
            }
            Object entity = raw.get("entity");
            Object footer = raw.get("footer");
            Object interact = raw.get("interact");
            Object difficulty = raw.get("difficulty");
            String difficultyId = difficulty == null
                    ? settings.defaultDifficulty().id : String.valueOf(difficulty);
            leaderboards.add(new LeaderBoard(loc,
                    parseUuid(entity == null ? "" : String.valueOf(entity)),
                    parseUuid(footer == null ? "" : String.valueOf(footer)),
                    parseUuid(interact == null ? "" : String.valueOf(interact)),
                    difficultyId));
        }
    }

    private void saveLeaderboards() {
        List<Map<String, Object>> list = new ArrayList<>();
        for (LeaderBoard board : leaderboards) {
            if (board.loc.getWorld() == null) {
                continue;
            }
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("world", board.loc.getWorld().getName());
            map.put("x", board.loc.getX());
            map.put("y", board.loc.getY());
            map.put("z", board.loc.getZ());
            map.put("yaw", (double) board.loc.getYaw());
            map.put("pitch", (double) board.loc.getPitch());
            map.put("difficulty", board.difficultyId);
            map.put("entity", board.entityId == null ? "" : board.entityId.toString());
            map.put("footer", board.footerId == null ? "" : board.footerId.toString());
            map.put("interact", board.interactionId == null ? "" : board.interactionId.toString());
            list.add(map);
        }
        plugin.reloadConfig();
        plugin.getConfig().set("leaderboards", list);
        plugin.saveConfig();
    }

    public void placeLeaderboard(Player p, ArcherySettings.Difficulty difficulty) {
        Location loc = p.getLocation().clone().add(0, 0.5, 0);
        loc.setYaw(snapYaw(loc.getYaw()));
        loc.setPitch(0f);
        LeaderBoard board = new LeaderBoard(loc, null, null, null, difficulty.id);
        leaderboards.add(board);
        TextDisplay display = createDisplay(mainLocation(board), true, difficulty);
        board.entityId = display == null ? null : display.getUniqueId();
        board.footerId = spawnFooter(board.loc);
        board.interactionId = spawnInteraction(board.loc);
        saveLeaderboards();
        refreshLeaderboards();
        Chat.send(p, "&a已放置 &f" + difficulty.name + " &a难度排行榜；右键底部「下一页 >>>」切换难度。");
    }

    public void removeLeaderboards(CommandSender sender) {
        for (LeaderBoard board : leaderboards) {
            removeEntity(board.entityId);
            removeEntity(board.footerId);
            removeEntity(board.interactionId);
        }
        leaderboards.clear();
        saveLeaderboards();
        Chat.send(sender, "&a已移除全部箭术大师排行榜。");
    }

    private void removeEntity(UUID id) {
        Entity entity = id == null ? null : Bukkit.getEntity(id);
        if (entity != null) {
            entity.remove();
        }
    }

    public void refreshLeaderboards() {
        if (settings == null) {
            return;
        }
        boolean changed = false;
        for (LeaderBoard board : leaderboards) {
            if (!board.loc.isWorldLoaded() || !board.loc.isChunkLoaded()) {
                // 仅处理已就绪的展示区块。维护任务会异步重试已卸载的区块。
                continue;
            }
            ArcherySettings.Difficulty difficulty = settings.difficulty(board.difficultyId);
            if (difficulty == null) {
                difficulty = settings.defaultDifficulty();
                board.difficultyId = difficulty.id;
                changed = true;
            }
            Location main = mainLocation(board);
            Entity entity = board.entityId == null ? null : Bukkit.getEntity(board.entityId);
            if (!(entity instanceof TextDisplay display)) {
                TextDisplay fresh = createDisplay(main, true, difficulty);
                board.entityId = fresh == null ? null : fresh.getUniqueId();
                changed = changed || board.entityId != null;
            } else {
                display.teleport(main);
                display.setBillboard(Display.Billboard.FIXED);
                display.setRotation(snapYaw(board.loc.getYaw() + 180f), 0f);
                display.text(leaderboardText(difficulty));
                display.setDefaultBackground(false);
                display.setBackgroundColor(Color.fromARGB(130, 15, 15, 30));
            }

            Entity footer = board.footerId == null ? null : Bukkit.getEntity(board.footerId);
            if (!(footer instanceof TextDisplay)) {
                if (footer != null) {
                    footer.remove();
                }
                board.footerId = spawnFooter(board.loc);
                changed = changed || board.footerId != null;
            }
            Entity stand = board.interactionId == null ? null : Bukkit.getEntity(board.interactionId);
            if (!(stand instanceof Interaction)) {
                if (stand != null) {
                    stand.remove();
                }
                board.interactionId = spawnInteraction(board.loc);
                changed = changed || board.interactionId != null;
            }
        }
        if (changed) {
            saveLeaderboards();
        }
    }

    private Location mainLocation(LeaderBoard board) {
        Location main = board.loc.clone();
        main.add(0, (1 + settings.topSize) / 2.0 * LINE_HEIGHT + FOOTER_GAP, 0);
        return main;
    }

    /** 底部「下一页 >>>」文字。 */
    private UUID spawnFooter(Location loc) {
        World world = loc.getWorld();
        if (world == null) {
            return null;
        }
        if (!loc.isChunkLoaded()) {
            loc.getChunk().load();
        }
        Location spawnLoc = loc.clone();
        spawnLoc.setPitch(0f);
        TextDisplay display = world.spawn(spawnLoc, TextDisplay.class);
        display.setBillboard(Display.Billboard.FIXED);
        display.setRotation(snapYaw(loc.getYaw() + 180f), 0f);
        display.setSeeThrough(false);
        display.setShadowed(true);
        display.setAlignment(TextDisplay.TextAlignment.CENTER);
        display.setLineWidth(200);
        display.setViewRange(64);
        display.setPersistent(true);
        display.setInvulnerable(true);
        display.setGravity(false);
        display.setTransformation(new Transformation(new Vector3f(), new Quaternionf(),
                new Vector3f(1.1f, 1.1f, 1.1f), new Quaternionf()));
        display.text(Chat.color(FOOTER_TEXT));
        display.setDefaultBackground(false);
        display.setBackgroundColor(Color.fromARGB(130, 15, 15, 30));
        return display.getUniqueId();
    }

    /** 只覆盖「下一页」那一行的点击区。 */
    private UUID spawnInteraction(Location loc) {
        World world = loc.getWorld();
        if (world == null) {
            return null;
        }
        Interaction interaction = world.spawn(loc.clone(), Interaction.class);
        interaction.setInteractionWidth(3.2f);
        interaction.setInteractionHeight(1.1f);
        interaction.setResponsive(true);
        interaction.setPersistent(false);
        interaction.setInvulnerable(true);
        interaction.setRotation(snapYaw(loc.getYaw() + 180f), 0f);
        return interaction.getUniqueId();
    }

    public boolean isBoardInteraction(UUID id) {
        if (id == null) {
            return false;
        }
        for (LeaderBoard board : leaderboards) {
            if (id.equals(board.interactionId)) {
                return true;
            }
        }
        return false;
    }

    private List<ArcherySettings.Difficulty> enabledDifficulties() {
        List<ArcherySettings.Difficulty> out = new ArrayList<>();
        for (ArcherySettings.Difficulty difficulty : settings.difficulties) {
            if (difficulty.enabled) {
                out.add(difficulty);
            }
        }
        return out;
    }

    /** 右键「下一页 >>>」：切到下一个已开放难度。 */
    public void handleBoardClick(Player p, UUID interactionId) {
        for (LeaderBoard board : leaderboards) {
            if (!interactionId.equals(board.interactionId)) {
                continue;
            }
            List<ArcherySettings.Difficulty> pages = enabledDifficulties();
            if (pages.isEmpty()) {
                return;
            }
            int index = -1;
            for (int i = 0; i < pages.size(); i++) {
                if (pages.get(i).id.equals(board.difficultyId)) {
                    index = i;
                    break;
                }
            }
            ArcherySettings.Difficulty next = pages.get((index + 1) % pages.size());
            board.difficultyId = next.id;
            saveLeaderboards();
            refreshLeaderboards();
            Chat.actionBar(p, "&e排行榜已切到 " + next.color + next.name);
            return;
        }
    }

    private TextDisplay createDisplay(Location loc, boolean persistent) {
        return createDisplay(loc, persistent, settings.defaultDifficulty());
    }

    private TextDisplay createDisplay(Location loc, boolean persistent,
                                      ArcherySettings.Difficulty difficulty) {
        World world = loc.getWorld();
        if (world == null) {
            return null;
        }
        if (!loc.isChunkLoaded()) {
            loc.getChunk().load();
        }
        Location spawnLoc = loc.clone();
        spawnLoc.setPitch(0f);
        TextDisplay display = world.spawn(spawnLoc, TextDisplay.class);
        display.setBillboard(Display.Billboard.FIXED);
        display.setRotation(snapYaw(loc.getYaw() + 180f), 0f);
        display.setSeeThrough(false);
        display.setShadowed(true);
        display.setAlignment(TextDisplay.TextAlignment.CENTER);
        display.setLineWidth(200);
        display.setViewRange(64);
        display.setPersistent(persistent);
        display.setInvulnerable(true);
        display.setGravity(false);
        display.setTransformation(new Transformation(new Vector3f(), new Quaternionf(),
                new Vector3f(1.3f, 1.3f, 1.3f), new Quaternionf()));
        display.text(leaderboardText(difficulty));
        display.setDefaultBackground(false);
        display.setBackgroundColor(Color.fromARGB(130, 15, 15, 30));
        return display;
    }

    private Component leaderboardText(ArcherySettings.Difficulty difficulty) {
        StringBuilder sb = new StringBuilder(difficulty.color)
                .append("&l—— 箭术大师 · ").append(difficulty.name).append("榜 ——\n");
        List<TopEntry> top = topEntries(difficulty);
        for (int i = 0; i < settings.topSize; i++) {
            if (i < top.size()) {
                TopEntry entry = top.get(i);
                int rank = i + 1;
                String color = switch (i) {
                    case 0 -> "&e";
                    case 1, 2 -> "&f";
                    default -> "&7";
                };
                sb.append(color).append(rank).append("&7. &f").append(entry.name())
                        .append(" &7- &6").append(entry.score()).append("&7 分");
            } else {
                sb.append("&8").append(i + 1).append("&7. &8空位");
            }
            if (i < settings.topSize - 1) {
                sb.append('\n');
            }
        }
        return Chat.color(sb.toString());
    }

    private static Location readLbLocation(Map<?, ?> raw) {
        Object worldName = raw.get("world");
        if (worldName == null) {
            return null;
        }
        World world = Bukkit.getWorld(String.valueOf(worldName));
        if (world == null) {
            return null;
        }
        return new Location(world,
                toDouble(raw.get("x")), toDouble(raw.get("y")), toDouble(raw.get("z")),
                (float) toDouble(raw.get("yaw")), (float) toDouble(raw.get("pitch")));
    }

    private static double toDouble(Object value) {
        return value instanceof Number number ? number.doubleValue() : 0.0;
    }

    private static float snapYaw(float yaw) {
        float normalized = ((yaw % 360f) + 360f) % 360f;
        int quarter = Math.round(normalized / 90f) % 4;
        return quarter * 90f;
    }

    private static UUID parseUuid(String raw) {
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    // ---------- 记录 ----------

    public int bestScore(UUID id, ArcherySettings.Difficulty difficulty) {
        return data.getInt("best." + difficulty.id + "." + id, 0);
    }

    public int recordCount() {
        int count = 0;
        for (ArcherySettings.Difficulty difficulty : settings.difficulties) {
            ConfigurationSection best = data.getConfigurationSection("best." + difficulty.id);
            if (best != null) {
                count += best.getKeys(false).size();
            }
        }
        return count;
    }

    public record TopEntry(String id, String name, int score, long at) {
    }

    private List<TopEntry> allEntries(ArcherySettings.Difficulty difficulty) {
        List<TopEntry> list = new ArrayList<>();
        ConfigurationSection best = data.getConfigurationSection("best." + difficulty.id);
        if (best != null) {
            for (String id : best.getKeys(false)) {
                int score = best.getInt(id);
                if (score <= 0) {
                    continue;
                }
                long at = data.getLong("bestAt." + difficulty.id + "." + id, 0L);
                String name = data.getString("names." + id, "未知玩家");
                list.add(new TopEntry(id, name, score, at));
            }
        }
        list.sort(Comparator.comparingInt(TopEntry::score).reversed()
                .thenComparingLong(TopEntry::at));
        return list;
    }

    public List<TopEntry> topEntries(ArcherySettings.Difficulty difficulty) {
        List<TopEntry> all = allEntries(difficulty);
        if (all.size() > settings.topSize) {
            return new ArrayList<>(all.subList(0, settings.topSize));
        }
        return all;
    }

    public int rankOf(UUID id, ArcherySettings.Difficulty difficulty) {
        if (bestScore(id, difficulty) <= 0) {
            return 0;
        }
        List<TopEntry> all = allEntries(difficulty);
        for (int i = 0; i < all.size(); i++) {
            if (all.get(i).id().equals(id.toString())) {
                return i + 1;
            }
        }
        return 0;
    }

    private void recordScore(UUID id, String name, int score, ArcherySettings.Difficulty difficulty) {
        if (score <= 0) {
            return;
        }
        String path = "best." + difficulty.id + "." + id;
        if (score <= data.getInt(path, 0)) {
            return;
        }
        data.set(path, score);
        data.set("bestAt." + difficulty.id + "." + id, System.currentTimeMillis());
        data.set("names." + id, name);
        saveData();
        refreshLeaderboards();
    }

    public void resetRecord(UUID id) {
        for (ArcherySettings.Difficulty difficulty : settings.difficulties) {
            data.set("best." + difficulty.id + "." + id, null);
            data.set("bestAt." + difficulty.id + "." + id, null);
        }
        data.set("names." + id, null);
        saveData();
        refreshLeaderboards();
    }

    public void resetAllRecords() {
        data.set("best", null);
        data.set("bestAt", null);
        data.set("names", null);
        saveData();
        refreshLeaderboards();
    }

    /** 旧版单一分数：best.<uuid> -> best.normal.<uuid>。 */
    private void migrateLegacyRecords() {
        ConfigurationSection best = data.getConfigurationSection("best");
        if (best == null) {
            return;
        }
        boolean changed = false;
        for (String key : new ArrayList<>(best.getKeys(false))) {
            if (best.isConfigurationSection(key)) {
                continue;
            }
            int score = best.getInt(key, 0);
            if (score <= 0) {
                continue;
            }
            data.set("best.normal." + key, score);
            long at = data.getLong("bestAt." + key, 0L);
            if (at > 0) {
                data.set("bestAt.normal." + key, at);
            }
            data.set("best." + key, null);
            data.set("bestAt." + key, null);
            changed = true;
        }
        if (changed) {
            saveData();
        }
    }

    private void saveData() {
        try {
            PlayerStats.save(NAMESPACE, data);
        } catch (IOException ex) {
            plugin.getLogger().warning("保存箭术大师记录失败: " + ex.getMessage());
        }
    }

    private static final class LeaderBoard {
        final Location loc;
        UUID entityId;
        UUID footerId;
        UUID interactionId;
        String difficultyId;

        LeaderBoard(Location loc, UUID entityId, UUID footerId, UUID interactionId, String difficultyId) {
            this.loc = loc;
            this.entityId = entityId;
            this.footerId = footerId;
            this.interactionId = interactionId;
            this.difficultyId = difficultyId;
        }
    }

    private final class EditSession extends GameSession {
        final UUID playerId;
        final SavedInventory inventory;
        final ArcherySettings.Difficulty difficulty;
        final List<TargetRegion> working;
        Location pos1;
        Location pos2;
        Location pendingPos1;
        Location pendingPos2;
        int pendingBaseScore;
        TargetAxis pendingAxis = TargetAxis.X;
        boolean dirty;
        boolean showExit;

        EditSession(Player p, ArcherySettings.Difficulty difficulty) {
            super(NAMESPACE, "编辑-" + difficulty.id, null, null);
            playerId = p.getUniqueId();
            inventory = new SavedInventory(p);
            this.difficulty = difficulty;
            working = new ArrayList<>(difficulty.regions);
            enterWaiting();
        }

        void enterEditing() {
            enterRunning();
        }

        @Override
        protected boolean ownsRegion(ArenaRegion region) {
            return false;
        }

        @Override
        protected void onStart() {
        }

        @Override
        protected void onEnd(EndReason reason) {
            if (!edits.remove(playerId, this)) {
                return;
            }
            awaitingScore.remove(playerId);
            awaitingParams.remove(playerId);
            Player p = Bukkit.getPlayer(playerId);
            if (p != null && p.isOnline()) {
                inventory.apply(p);
                if (showExit) {
                    Chat.actionBar(p, "");
                    Chat.send(p, "&a已退出箭术大师编辑模式。");
                }
            }
        }

        @Override
        protected void onPlayerQuit(Player player) {
            end(EndReason.PLAYER_QUIT);
        }

        @Override
        protected void onPlayerInteract(PlayerInteractEvent event) {
            ItemStack item = event.getItem();
            if (isEditItem(item)) {
                event.setCancelled(true);
                if (event.getHand() != EquipmentSlot.OFF_HAND) {
                    handleEditInteract(event.getPlayer(), item, event.getAction(), event.getClickedBlock());
                }
            }
        }

        @Override
        protected void onPlayerDropItem(PlayerDropItemEvent event) {
            if (isEditItem(event.getItemDrop().getItemStack())) {
                event.setCancelled(true);
            }
        }

        @Override
        protected void onGameEvent(Event event) {
            if (event instanceof AsyncChatEvent chat && !chat.isCancelled()
                    && (awaitingScore.contains(playerId) || awaitingParams.contains(playerId))) {
                String text = PlainTextComponentSerializer.plainText().serialize(chat.message());
                chat.setCancelled(true);
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (edits.get(playerId) == this && !handleScoreInput(chat.getPlayer(), text)) {
                        handleParamsInput(chat.getPlayer(), text);
                    }
                });
            }
        }
    }
}
