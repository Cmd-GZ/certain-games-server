package com.blockedcombat;

import com.hub.api.ArcadeBridge;
import com.hub.api.GameState;
import com.hub.api.HubAPI;
import com.hub.data.PlayerStats;
import com.hub.diagnostics.Failures;
import com.hub.region.RegionRegistry;
import com.hub.room.GameDelegation;
import com.hub.room.GameMap;
import com.hub.room.GameMaps;
import com.hub.room.RoomContext;
import com.hub.room.RoomCreateMetrics;
import com.hub.room.RoomManager;
import com.hub.room.RoomManager.Room;
import com.hub.session.EndReason;
import com.hub.session.GameSession;
import com.hub.session.PlayerSessions;
import com.hub.util.Chat;
import com.hub.util.LiveSidebar;
import com.hub.util.ReadyItems;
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
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.event.player.PlayerRespawnEvent;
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
import java.util.concurrent.ConcurrentHashMap;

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
    static final String NAMESPACE = "blockedcombat";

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
    private final Map<String, BlockedCombatSession> sessions = new LinkedHashMap<>();
    private final Map<String, WaitCountdown> waits = new LinkedHashMap<>();
    private final Map<BlockedCombatArena, FillJob> fills = new LinkedHashMap<>();
    private final Map<World, WorldRuleBackup> worldBackups = new LinkedHashMap<>();
    private final Set<UUID> creatingPlayers = ConcurrentHashMap.newKeySet();
    private long lastJoinTeleportNanos;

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
        return sessions.values().stream().anyMatch(session -> !session.players().isEmpty());
    }

    public void reload() {
        plugin.reloadConfig();
        loadArenas();
    }

    public void load() {
        startCountdown = new StartCountdown(plugin);
        data = PlayerStats.load(NAMESPACE, new File(plugin.getDataFolder(), "data.yml"));
        loadArenas();
    }

    private void loadArenas() {
        arenas.clear();
        ConfigurationSection sec = plugin.getConfig().getConfigurationSection("arenas");
        if (sec != null) {
            for (String name : sec.getKeys(false)) {
                BlockedCombatArena arena = BlockedCombatArena.load(name, sec.getConfigurationSection(name));
                arenas.put(name, arena);
            }
        }
        plugin.getLogger().info("已载入 " + arenas.size() + " 个场。");
        warnSpawnProtection();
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

    public void shutdown() {
        for (BlockedCombatSession session : new ArrayList<>(sessions.values())) {
            session.end(EndReason.ADMIN_STOP);
        }
        for (FillJob job : fills.values()) {
            job.cancel();
        }
        fills.clear();
        creatingPlayers.clear();
        startCountdown.cancelAll();
        liveSidebar.hideAll();
    }

    /** 建场命令只改目标场地，保留配置里的其他地图和全局规则。 */
    public void saveArena(BlockedCombatArena arena) {
        saveArena(arena, null);
    }

    private void saveArena(BlockedCombatArena arena, String removed) {
        plugin.reloadConfig();
        var config = plugin.getConfig();
        if (removed != null) {
            config.set("arenas." + removed, null);
        }
        if (arena != null) {
            arena.save(com.hub.world.Worlds.getOrCreate(config, "arenas." + arena.getName()));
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
        return PlayerSessions.sessionOf(id) instanceof BlockedCombatSession session ? session.arena() : null;
    }

    BlockedCombatArena liveArena(CommandSender sender, String requested) {
        BlockedCombatSession exact = sessions.get(requested);
        if (exact != null) {
            return exact.arena();
        }
        BlockedCombatArena own = sender instanceof Player player ? arenaOf(player.getUniqueId()) : null;
        if (own != null && (requested == null || own.getName().equals(requested))) {
            return own;
        }
        BlockedCombatArena match = null;
        for (BlockedCombatSession session : sessions.values()) {
            if (requested != null && !session.arena().getName().equals(requested)) {
                continue;
            }
            if (match != null) {
                msg(sender, "&c有多个房间符合，请指定房间 ID。");
                return null;
            }
            match = session.arena();
        }
        if (match == null) {
            msg(sender, "&c没有符合的房间。");
        }
        return match;
    }

    Collection<BlockedCombatSession> liveSessions() {
        return List.copyOf(sessions.values());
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
        return waits.computeIfAbsent(arena.runtimeKey(), n -> new WaitCountdown(plugin, new WaitCountdown.Host() {
            @Override
            public Collection<UUID> waitingPlayers() {
                return arena.getPlayers();
            }

            @Override
            public int minPlayers() {
                return BlockedCombatManager.this.minPlayers();
            }

            @Override
            public int maxPlayers() {
                return BlockedCombatManager.this.maxPlayers();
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
                    start(any, arena);
                }
            }
        }));
    }

    public boolean join(Player p, String requested) {
        UUID id = p.getUniqueId();
        if (creatingPlayers.contains(id)) {
            msg(p, "&e正在为你创建房间，请稍候…");
            return false;
        }
        var delegation = GameDelegation.forPlayer(id);
        boolean delegated = delegation != null && NAMESPACE.equals(delegation.game()) && arenaOf(id) == null;
        if (PlayerSessions.sessionOf(id) != null && !delegated) {
            msg(p, "&c你正在另一局游戏里，请先退出。");
            return false;
        }
        String context = RoomContext.currentRoomId();
        if (context != null) {
            return joinRoom(p, RoomManager.room(context), requested);
        }
        Room namedRoom = RoomManager.room(requested);
        if (namedRoom != null) {
            return joinRoom(p, namedRoom, null);
        }
        GameMap map = GameMaps.get(NAMESPACE, requested);
        if (map == null) {
            msg(p, "&c这张地图尚未在 maps.yml 登记。");
            return false;
        }
        for (Room room : RoomManager.rooms()) {
            if (!NAMESPACE.equals(room.game()) || !requested.equals(room.map()) || !room.acceptingPlayers()) {
                continue;
            }
            BlockedCombatSession session = sessions.get(room.roomId);
            if (session == null || !session.arena().isRunning() && session.players().size() < maxPlayers()) {
                return joinRoom(p, room, null);
            }
        }
        if (!creatingPlayers.add(id)) {
            msg(p, "&e正在为你创建房间，请稍候…");
            return false;
        }
        msg(p, "&7正在创建房间…");
        RoomManager.createForMapAsync(map, null, "game:blockedcombat", (room, err) -> {
            creatingPlayers.remove(id);
            if (room == null) {
                if (p.isOnline()) {
                    msg(p, err == null || err.isBlank()
                            ? "&c创建房间失败，请查看 /hub doctor。"
                            : "&c创建房间失败：" + err);
                }
                return;
            }
            if (!p.isOnline() || !room.acceptingPlayers() || RoomManager.room(room.roomId) != room) {
                rollbackUnusedRoom(room);
                return;
            }
            var cbDelegation = GameDelegation.forPlayer(id);
            boolean cbDelegated = cbDelegation != null
                    && NAMESPACE.equals(cbDelegation.game()) && arenaOf(id) == null;
            if ((PlayerSessions.sessionOf(id) != null && !cbDelegated) || arenaOf(id) != null) {
                rollbackUnusedRoom(room);
                return;
            }
            long joinStart = System.nanoTime();
            lastJoinTeleportNanos = 0L;
            boolean joined = joinRoom(p, room, null);
            long joinTotal = Math.max(0L, System.nanoTime() - joinStart);
            if (joined) {
                long tpNanos = Math.min(lastJoinTeleportNanos, joinTotal);
                long initNanos = Math.max(0L, joinTotal - tpNanos);
                RoomCreateMetrics.recordFirstJoin(room.roomId, tpNanos, initNanos, false);
            } else {
                rollbackUnusedRoom(room);
            }
        });
        return true;
    }

    private void rollbackUnusedRoom(Room room) {
        if (room == null || !room.acceptingPlayers() || RoomManager.room(room.roomId) != room) {
            return;
        }
        if (room.playerCount() > 0 || sessions.containsKey(room.roomId)) {
            return;
        }
        boolean hasActiveSession = GameSession.activeSessions().stream()
                .anyMatch(s -> room.roomId.equals(s.roomId()));
        if (hasActiveSession) {
            return;
        }
        plugin.getLogger().info("[BlockedCombat] 玩家状态变更或进房失败，回滚空房 " + room.roomId);
        RoomManager.deleteOwnedBy(room.roomId, NAMESPACE);
    }

    private boolean joinRoom(Player player, Room room, String requested) {
        if (room == null || !room.acceptingPlayers()) {
            msg(player, "&c房间已经关闭。");
            return false;
        }
        BlockedCombatSession current = sessions.get(room.roomId);
        if (current != null) {
            return joinArena(player, current.arena());
        }
        for (RoomManager.ArenaSlot slot : room.arenasOf(NAMESPACE)) {
            if (requested != null && !requested.equals(slot.arenaName()) && !requested.equals(room.roomId)) {
                continue;
            }
            BlockedCombatArena definition = getArena(slot.arenaName());
            BlockedCombatArena arena = definition == null ? null : definition.inRoom(room);
            if (arena != null && arena.prepareZone(plugin.getConfig().getInt("rooms.y", 0),
                    plugin.getConfig().getInt("rooms.height", 0), maxVolume()) && fitsSlot(arena, slot)) {
                return joinArena(player, arena);
            }
        }
        msg(player, "&c蓝本不可用，请检查模板、等待点和填充范围（至少 8×5×8 格，须在登记区域内且不超过体积上限）。");
        return false;
    }

    private boolean fitsSlot(BlockedCombatArena arena, RoomManager.ArenaSlot slot) {
        if (!slot.world().equals(arena.getWorld())) {
            return false;
        }
        Location min = new Location(slot.world(), arena.minX(), arena.minY(), arena.minZ());
        Location max = new Location(slot.world(), arena.maxX(), arena.maxY(), arena.maxZ());
        var claim = RegionRegistry.regionAt(min);
        return claim != null && NAMESPACE.equals(claim.gameKey()) && slot.arenaName().equals(claim.arenaName())
                && claim.contains(max);
    }

    private boolean joinArena(Player p, BlockedCombatArena arena) {
        if (arena.isRunning()) {
            msg(p, "&c该场正在游戏中。");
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

        BlockedCombatSession session = sessions.computeIfAbsent(arena.runtimeKey(),
                key -> new BlockedCombatSession(this, arena));
        if (!session.join(p)) {
            endIfEmpty(arena);
            return false;
        }
        long tp0 = System.nanoTime();
        boolean teleported;
        try {
            teleported = p.teleport(arena.getLobby());
        } catch (RuntimeException ex) {
            Failures.recordAndWarn("BlockedCombat.enter/" + arena.runtimeKey(), ex);
            teleported = false;
        }
        lastJoinTeleportNanos = Math.max(0L, System.nanoTime() - tp0);
        if (!teleported) {
            session.leave(p);
            endIfEmpty(arena);
            return false;
        }

        UUID id = p.getUniqueId();
        RoomContext.bindPlayer(id, arena.room());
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
        p.setVelocity(new Vector(0, 0, 0));

        HubAPI.setGame(id, GAME);
        giveLeaveBed(p);
        wait(arena).giveReadyItem(p);
        if (p.isOp() || p.hasPermission("bc.admin") || arena.isHost(id)) {
            giveStartPaper(p);
        }
        msg(p, "&a你已加入房间 &e" + arena.runtimeKey() + " &7· " + arena.getName() + "&a，等待开始…");
        broadcast(arena, "&e" + p.getName() + "&f 加入了（&e" + arena.getPlayers().size() + "&f 人）");
        HubAPI.announceJoin(GAME, p.getName(), arena.runtimeKey());
        updateWaitCountdown(arena);
        reportArena(arena);
        return true;
    }

    public void leave(Player p) {
        leave(p, false);
    }

    public void leave(Player p, boolean silent) {
        BlockedCombatArena arena = arenaOf(p.getUniqueId());
        if (arena == null) {
            if (!silent) {
                msg(p, "&c你不在任何场中。");
            }
            return;
        }
        UUID id = p.getUniqueId();
        boolean host = arena.isHost(id);
        arena.getPlayers().remove(id);
        WaitCountdown countdown = waits.get(arena.runtimeKey());
        if (countdown != null) {
            countdown.removeReady(id);
        }
        if (!arena.isRunning()) {
            startCountdown.cancel(boardKey(arena));
        }
        arena.getNames().remove(id);
        arena.getTeamOf().remove(id);
        arena.getSpawnOf().remove(id);
        arena.getLives().remove(id);
        arena.getKills().remove(id);
        arena.getOutOfBounds().remove(id);
        arena.session().leave(p);
        RoomContext.clearPlayer(id);
        HubAPI.clearGame(id);
        HubAPI.setTabNameColor(id, null);
        clearWaitingItems(p);
        if (host && !arena.isRunning()) {
            for (UUID nextId : arena.getPlayers()) {
                Player next = Bukkit.getPlayer(nextId);
                if (next != null && next.isOnline()) {
                    giveStartPaper(next);
                    msg(next, "&e你已成为房主，可以右键纸张开始游戏。");
                    break;
                }
            }
        }
        broadcast(arena, "&e" + p.getName() + "&f 离开了（剩 &e" + arena.getPlayers().size() + "&f 人）");
        if (!silent) {
            returnToLobby(p);
            msg(p, "&7你已离开。");
        }
        // 回城回调和掉线事件返回后，玩家才离开实例世界。
        if (silent) {
            arena.session().track(Bukkit.getScheduler().runTask(plugin, () -> afterLeave(arena)));
        } else {
            afterLeave(arena);
        }
    }

    private void afterLeave(BlockedCombatArena arena) {
        if (arena.session().endReason() != null || endIfEmpty(arena)) {
            return;
        }
        if (arena.isRunning()) {
            checkElimination(arena);
        } else {
            updateWaitCountdown(arena);
        }
        reportArena(arena);
    }

    private boolean endIfEmpty(BlockedCombatArena arena) {
        if (!arena.session().players().isEmpty()) {
            return false;
        }
        arena.session().end(EndReason.ABORT);
        return true;
    }

    // ---------- 开局 ----------

    public boolean start(CommandSender op, BlockedCombatArena arena) {
        if (arena.isRunning() || arena.isFilling()) {
            msg(op, "&c该场已经在游戏中了。");
            return false;
        }
        if (!arena.isReady()) {
            msg(op, "&c蓝本未建好，请设置 /bc pos1、pos2 和 lobby。");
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
        MineLayout layout;
        var cfg = plugin.getConfig();
        try {
            layout = MineLayout.layout(arena.fillZone(), online, needed,
                    cfg.getInt("rooms.base-size", 24), cfg.getInt("rooms.per-player", 4),
                    cfg.getInt("rooms.max-size", 64), cfg.getInt("rooms.spawn-inset", 5),
                    cfg.getDouble("rooms.spawn-y-percent", 0.5));
        } catch (IllegalArgumentException invalid) {
            msg(op, "&c无法开局，" + invalid.getMessage());
            return false;
        }

        List<UUID> ids = new ArrayList<>(arena.getPlayers());
        if (startCountdown.begin(boardKey(arena), ids, () -> start(op, arena))) {
            return true;
        }

        // 倒计时回调会重新点名。直到真正开局才改变房间实例的场地和出生点。
        arena.applyLayout(layout);
        arena.session().start();
        return true;
    }

    void beginRound(BlockedCombatArena arena) {
        int teamsUsed = teamsUsed(arena);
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
            p.setHealth(maxHealth(p));
            p.setFoodLevel(20);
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
        broadcast(arena, "&7本局场地 &e" + (arena.maxX() - arena.minX() + 1) + "×"
                + (arena.maxY() - arena.minY() + 1) + "×" + (arena.maxZ() - arena.minZ() + 1));
        beginFill(arena, null);
        reportArena(arena);
    }

    /** 不多建空队。管理员配置单人调试时也只需要一个出生口袋。 */
    private int teamsUsed(BlockedCombatArena arena) {
        int online = 0;
        for (UUID id : arena.getPlayers()) {
            Player p = Bukkit.getPlayer(id);
            if (p != null && p.isOnline()) {
                online++;
            }
        }
        return Math.min(arena.getTeams(), online);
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
        final World world;
        final int minX, minY, minZ, maxX, maxY, maxZ;
        final List<int[]> safeCenters;
        final BlockPool pool;
        final BlockPool safePool;
        final Map<Material, Integer> barrelLoot;
        final boolean preview;
        final Player requester;

        int x, y, z;
        int placed;
        int barrels;
        long total;
        int ticks;
        BukkitTask task;
        boolean done;

        FillJob(BlockedCombatArena arena, World world,
                int minX, int minY, int minZ, int maxX, int maxY, int maxZ,
                List<int[]> safeCenters, BlockPool pool, BlockPool safePool,
                Map<Material, Integer> barrelLoot, boolean preview, Player requester) {
            this.arena = arena;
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

    private void beginFill(BlockedCombatArena arena, Player requester) {
        boolean preview = requester != null;
        if (fills.containsKey(arena)) {
            msg(requester, "&c这个场正在生成地图，请稍等。");
            return;
        }
        if (!arena.hasGeometry()) {
            msg(requester, "&c场地没有框好。");
            return;
        }
        MineLayout.Box fill = preview ? new MineLayout.Box(arena.minX(), arena.minY(), arena.minZ(),
                arena.maxX(), arena.maxY(), arena.maxZ()) : arena.fillZone();
        long volume = fill.volume();
        if (volume > maxVolume()) {
            msg(requester, "&c区域太大（&e" + volume + "&c 格，上限 &e" + maxVolume() + "&c）。");
            if (!preview) {
                arena.session().end(EndReason.ABORT);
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

        FillJob job = new FillJob(arena, world,
                fill.x1(), fill.y1(), fill.z1(), fill.x2(), fill.y2(), fill.z2(),
                safeCenters, pool, safePool, loot, preview, requester);
        fills.put(arena, job);
        arena.setFilling(true);

        // 先把区域内的非玩家实体清掉，避免旧怪/掉落物混进新地图
        int sizeX = arena.maxX() - arena.minX() + 1;
        int sizeY = arena.maxY() - arena.minY() + 1;
        int sizeZ = arena.maxZ() - arena.minZ() + 1;
        for (Entity entity : world.getNearbyEntities(
                new Location(world, arena.minX(), arena.minY(), arena.minZ()),
                sizeX, sizeY, sizeZ)) {
            if (!(entity instanceof Player) && arena.contains(entity.getLocation(), 0)) {
                entity.remove();
            }
        }

        if (preview) {
            msg(requester, "&7开始生成 &e" + arena.getName() + "&7 的随机预览图（&e" + volume + "&7 格）…");
        } else {
            broadcast(arena, "&7正在用随机方块填满竞技场…");
        }
        job.task = Bukkit.getScheduler().runTaskTimer(plugin, () -> tickFill(job), 1L, 1L);
        if (!preview) {
            arena.session().track(job.task);
        }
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
        } catch (RuntimeException ex) {
            Failures.recordAndWarn("BlockedCombat.fill/" + job.arena.runtimeKey(), ex);
            job.done = true;
            job.cancel();
            fills.remove(job.arena);
            job.arena.setFilling(false);
            if (job.preview) {
                msg(job.requester, "&c生成地图失败，详情见控制台。");
            } else {
                broadcast(job.arena, "&c地图生成失败，游戏结束。");
                job.arena.session().end(EndReason.ERROR);
            }
        }
    }

    private Material pickBlock(FillJob job, int x, int y, int z) {
        BlockedCombatArena arena = job.arena;
        if (!job.preview) {
            if (x < arena.minX() || x > arena.maxX() || z < arena.minZ() || z > arena.maxZ()) {
                return Material.BEDROCK;
            }
            if (y == arena.maxY()) {
                return Material.GLASS;
            }
            if (y == arena.minY() || x == arena.minX() || x == arena.maxX()
                    || z == arena.minZ() || z == arena.maxZ()) {
                return Material.BEDROCK;
            }
        }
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
        fills.remove(job.arena);
        BlockedCombatArena arena = job.arena;
        arena.setFilling(false);

        // 每个出生点掏出一个 3×3×2 的小口袋，脚下一格基岩
        for (Location spawn : arena.getSpawns()) {
            carveSpawn(job.world, spawn);
        }
        if (job.preview) {
            arena.setBuilt(true);
            saveArena(arena);
            msg(job.requester, "&a预览图生成完成（&e" + job.placed + "&a 格，&e" + job.barrels + "&a 个木桶）。"
                    + "满意就 /bc save，然后让玩家 /bc join " + arena.getName() + "。");
        } else {
            broadcast(arena, "&a地图生成完成！");
            beginLive(arena);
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

    private void beginLive(BlockedCombatArena arena) {
        if (!arena.isRunning()) {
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
            arena.session().end(EndReason.ABORT);
            return;
        }
        applyWorldRules(arena);

        for (UUID id : online) {
            Player p = Bukkit.getPlayer(id);
            if (p == null) {
                continue;
            }
            Location spawn = arena.getSpawnOf().getOrDefault(id, arena.getLobby());
            carveSpawn(arena.getWorld(), spawn);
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
        startTimer(arena);
        updateBoard(arena);
        reportArena(arena);
        checkElimination(arena);
    }

    private void startTimer(BlockedCombatArena arena) {
        int seconds = gameSeconds();
        arena.setGameEndMs(seconds > 0 ? System.currentTimeMillis() + seconds * 1000L : 0L);
        final int[] counter = {0};
        arena.session().track(Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            long left = secondsLeft(arena);
            if (arena.getGameEndMs() > 0 && left <= 0) {
                arena.session().complete(true);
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
        }, 20L, 20L));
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
        if (arena == null || !arena.isRunning()) {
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
        // 先让死亡事件走完再复活和结算，避免房间卸载时玩家仍在死亡界面。
        arena.session().track(Bukkit.getScheduler().runTask(plugin, () -> {
            if (p.isOnline() && p.isDead()) {
                p.spigot().respawn();
            }
            checkElimination(arena);
            reportArena(arena);
        }));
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
        if (arena == null) {
            return null;
        }
        if (!arena.isRunning() || arena.isFilling()) {
            return arena.getLobby();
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

    void onRespawn(BlockedCombatSession session, PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        Location spot = respawnLocation(player);
        if (spot != null) {
            event.setRespawnLocation(spot);
            session.track(Bukkit.getScheduler().runTask(plugin, () -> {
                if (session.has(player.getUniqueId())) {
                    afterRespawn(player);
                }
            }));
        }
    }

    private void afterRespawn(Player p) {
        BlockedCombatArena arena = arenaOf(p.getUniqueId());
        if (arena == null || !arena.isRunning() || arena.isFilling()) {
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
        if (!arena.isRunning() || arena.isFilling()) {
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
                arena.session().complete(false);
            }
        } else {
            int alive = 0;
            for (UUID id : arena.getPlayers()) {
                if (arena.getLives().getOrDefault(id, 0) > 0) {
                    alive++;
                }
            }
            if (alive <= 1) {
                arena.session().complete(false);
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
        liveSidebar.update(boardKey(arena),
                "&6&l惊天矿工团" + time, viewers, lines);
    }

    private String boardKey(BlockedCombatArena arena) {
        return NAMESPACE + ":" + arena.runtimeKey();
    }

    private void reportArena(BlockedCombatArena arena) {
        if (arena.session().endReason() != null) {
            return;
        }
        boolean playing = arena.isRunning();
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
        RoomContext.pushRoom(arena.runtimeKey());
        try {
            HubAPI.setArena(GAME, arena.getName(), playing ? GameState.PLAYING : GameState.WAITING,
                    arena.getPlayers().size(), extra);
            HubAPI.setArenaSpectator(GAME, arena.getName(), spectatorSpot(arena));
        } finally {
            RoomContext.popRoom();
        }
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

    void finish(BlockedCombatArena arena, EndReason reason, boolean timeUp) {
        sessions.remove(arena.runtimeKey());
        WaitCountdown countdown = waits.remove(arena.runtimeKey());
        if (countdown != null) {
            countdown.cancel();
        }
        FillJob fill = fills.remove(arena);
        if (fill != null) {
            fill.cancel();
        }
        arena.setFilling(false);
        startCountdown.cancel(boardKey(arena));
        liveSidebar.hide(boardKey(arena));
        releaseWorldRules(arena);

        try {
            if (reason.recordsScore()) {
                settleScores(arena, timeUp);
            } else {
                ArcadeBridge.aborted(NAMESPACE);
            }
        } finally {
            clearPlayers(arena);
            saveData();
        }
    }

    private void settleScores(BlockedCombatArena arena, boolean timeUp) {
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
            ArcadeBridge.report(NAMESPACE, firsts, seconds, thirds);
        }
        for (UUID id : arena.getPlayers()) {
            addStat("games", id);
        }
        broadcast(arena, "&b===================================");
    }

    private void clearPlayers(BlockedCombatArena arena) {
        RoomContext.pushRoom(arena.runtimeKey());
        try {
            HubAPI.removeArena(GAME, arena.getName());
            HubAPI.setArenaSpectator(GAME, arena.getName(), null);
        } finally {
            RoomContext.popRoom();
        }
        for (UUID id : arena.getPlayers()) {
            RoomContext.clearPlayer(id);
            HubAPI.clearGame(id);
            HubAPI.setTabNameColor(id, null);
            Player p = Bukkit.getPlayer(id);
            if (p != null) {
                if (p.isDead()) {
                    p.spigot().respawn();
                }
                returnToLobby(p);
            }
        }
        arena.getPlayers().clear();
        arena.getNames().clear();
    }

    /** 管理员强制结束，也可关闭尚在等待的房间。 */
    public void stop(BlockedCombatArena arena) {
        arena.session().end(EndReason.ADMIN_STOP);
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
        WorldRuleBackup backup = new WorldRuleBackup(world);
        worldBackups.put(world, backup);
        backup.apply(world);
    }

    private void releaseWorldRules(BlockedCombatArena arena) {
        World world = arena.getWorld();
        WorldRuleBackup backup = worldBackups.remove(world);
        if (backup != null) {
            backup.restore(world);
        }
    }

    // ---------- 建场辅助 ----------

    public boolean createArena(String name) {
        if (!validName(name) || arenas.containsKey(name)) {
            return false;
        }
        BlockedCombatArena arena = new BlockedCombatArena(name);
        arenas.put(name, arena);
        saveArena(arena);
        return true;
    }

    public boolean removeArena(String name) {
        BlockedCombatArena arena = arenas.get(name);
        if (arena == null || arena.isFilling() || isMapActive(name)) {
            return false;
        }
        arenas.remove(name);
        saveArena(null, name);
        return true;
    }

    public boolean renameArena(String oldName, String newName) {
        BlockedCombatArena arena = arenas.get(oldName);
        if (arena == null || !validName(newName) || arenas.containsKey(newName)
                || arena.isRunning()
                || arena.isFilling() || !arena.getPlayers().isEmpty()) {
            return false;
        }
        arenas.remove(oldName);
        arena.setName(newName);
        arenas.put(newName, arena);
        saveArena(arena, oldName);
        return true;
    }

    private boolean isMapActive(String name) {
        return sessions.values().stream().anyMatch(session -> session.arenaName().equals(name));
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
        arena.addSpawn(loc);
        saveArena(arena);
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
        if (arena.isRunning() || arena.isFilling()) {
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
        beginFill(arena, p);
    }

    // ---------- 道具 ----------

    public void giveLeaveBed(Player p) {
        if (GameDelegation.includesPlayer(p.getUniqueId())) {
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

    private void clearWaitingItems(Player p) {
        ItemStack[] contents = p.getInventory().getContents();
        for (int i = 0; i < contents.length; i++) {
            ItemStack item = contents[i];
            if (item != null && (ReadyItems.isReadyItem(item) || isLeaveBed(item) || isStartPaper(item))) {
                p.getInventory().setItem(i, null);
            }
        }
    }

    public void handleStartPaper(Player p) {
        BlockedCombatArena arena = arenaOf(p.getUniqueId());
        if (arena == null || arena.isRunning()) {
            return;
        }
        if (!p.isOp() && !p.hasPermission("bc.admin") && !arena.isHost(p.getUniqueId())) {
            msg(p, "&c只有房主或管理员可以开始。");
            return;
        }
        start(p, arena);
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
            Failures.recordAndWarn("BlockedCombat.stats", ex);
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
