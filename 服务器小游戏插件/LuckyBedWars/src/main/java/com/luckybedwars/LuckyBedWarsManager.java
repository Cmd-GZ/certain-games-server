package com.luckybedwars;

import com.hub.api.GameState;
import com.hub.api.HubAPI;
import com.hub.diagnostics.Failures;
import com.hub.region.Regions;
import com.hub.room.GameMaps;
import com.hub.room.RoomContext;
import com.hub.room.RoomCreateMetrics;
import com.hub.room.RoomManager;
import com.hub.room.RoomManager.Room;
import com.hub.session.EndReason;
import com.hub.session.GameSession;
import com.hub.session.PlayerSessions;
import com.hub.data.PlayerStats;
import com.hub.util.Chat;
import com.hub.util.LiveSidebar;
import com.hub.util.SetupMode;
import com.hub.util.StartCountdown;
import com.hub.util.WaitCountdown;
import io.papermc.paper.scoreboard.numbers.NumberFormat;
import org.bukkit.Bukkit;
import org.bukkit.Difficulty;
import org.bukkit.GameMode;
import org.bukkit.GameRule;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.block.Action;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.util.BoundingBox;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 起床战争主流程：等待室 → 开局 → 随机掉落 → 拆床/重生/淘汰 → 结算 → 回主城。
 * <p>
 * 玩法只保留 LuckyPillar 的“每 2 秒随机掉一件物品”，加上起床战争核心：
 * 每队一张床，床在则死亡 5 秒后队伍出生点重生，床毁则死亡即淘汰；没有商店/资源点/缩圈/天灾。
 */
public final class LuckyBedWarsManager {

    public static final String GAME = "幸运起床战争";
    public static final String STATS = "luckybedwars";

    private final LuckyBedWarsPlugin plugin;
    private final Map<String, LuckyBedWarsArena> arenas = new LinkedHashMap<>();
    private final Map<String, LuckyBedWarsSession> sessions = new LinkedHashMap<>();
    private final Map<String, WaitCountdown> waits = new HashMap<>();
    private final Map<String, BossBar> bossBars = new HashMap<>();
    /** 正在被送回大厅的玩家：防止 HubAPI.teleportToLobby 回调本插件的 lobby handler 后重复传送。 */
    private final Set<UUID> returningHome = new HashSet<>();
    /** 正在异步建房中的玩家：防连点并发创建多个房间。 */
    private final Set<UUID> creatingPlayers = ConcurrentHashMap.newKeySet();
    private long lastJoinTeleportNanos;

    private final Map<UUID, Boolean> previousCollision = new HashMap<>();
    /** 每局开始前的末影箱内容；开局备份并清空，局末/离场时还原。 */
    private final Map<UUID, Map<Integer, ItemStack>> enderChestBackups = new HashMap<>();
    /** 已加载/刚采集的场地快照，避免每局都重复读盘。 */
    private final Map<String, LuckyBedWarsSnapshot> snapshots = new HashMap<>();

    private final StartCountdown startCountdown;
    private final LiveSidebar sidebar;
    private final SetupMode setup;

    private YamlConfiguration data;
    private File dataFile;

    private int respawnSeconds;
    private int lootInterval;
    private boolean pvp;
    private boolean friendlyFire;
    private boolean lootBossBar;
    private int settleSeconds;
    private int maxSnapshotBlocks;

    public LuckyBedWarsManager(LuckyBedWarsPlugin plugin) {
        this.plugin = plugin;
        this.startCountdown = new StartCountdown(plugin);
        this.sidebar = new LiveSidebar(plugin);
        this.setup = new SetupMode(plugin, "setup");
        setup.enableFrameworkDispatch();
    }

    // ---------------------------------------------------------------- 生命周期

    public void load() {
        readSettings();
        loadArenas();
        dataFile = new File(plugin.getDataFolder(), "data.yml");
        data = PlayerStats.load(STATS, dataFile);
        configureLoot();
        plugin.getLogger().info("已加载 " + arenas.size() + " 个起床战争场地；随机池 "
                + LuckyBedWarsLoot.poolSize() + " 件（" + LuckyBedWarsLoot.weightSummary() + "）");
        if (!arenas.isEmpty()) {
            plugin.getLogger().info("可用场地：" + String.join(", ", arenas.keySet()));
        }
    }

    public void shutdown() {
        closeSessions();
        creatingPlayers.clear();
        startCountdown.cancelAll();
        setup.exitAll();
        Regions.end(STATS);
        sidebar.hideAll();
    }

    public void reload() {
        closeSessions();
        snapshots.clear();
        setup.exitAll();
        plugin.reloadConfig();
        readSettings();
        loadArenas();
        configureLoot();
        plugin.getLogger().info("配置已重载，共 " + arenas.size() + " 个场地。");
    }

    private void closeSessions() {
        for (LuckyBedWarsSession session : new ArrayList<>(sessions.values())) {
            session.end(EndReason.ADMIN_STOP);
        }
    }

    private void readSettings() {
        var cfg = plugin.getConfig();
        respawnSeconds = Math.max(1, Math.min(30, cfg.getInt("respawn-seconds", 5)));
        lootInterval = Math.max(1, Math.min(30, cfg.getInt("loot-interval", 2)));
        pvp = cfg.getBoolean("pvp", true);
        friendlyFire = cfg.getBoolean("friendly-fire", false);
        lootBossBar = cfg.getBoolean("loot-bossbar", true);
        settleSeconds = Math.max(1, Math.min(30, cfg.getInt("settle-seconds", 8)));
        maxSnapshotBlocks = Math.max(0, cfg.getInt("max-snapshot-blocks", 1_000_000));
    }

    private void configureLoot() {
        var cfg = plugin.getConfig();
        LuckyBedWarsLoot.configure(
                cfg.getDouble("loot-weight-weapon", 25.0),
                cfg.getDouble("loot-weight-tool", 20.0),
                cfg.getDouble("loot-weight-armor", 10.0),
                cfg.getDouble("loot-weight-block", 25.0),
                cfg.getDouble("loot-weight-food", 10.0),
                cfg.getDouble("loot-weight-spawn-egg", 5.0),
                cfg.getDouble("loot-weight-other", 20.0),
                cfg.getDouble("loot-enchant-chance", 0.35),
                cfg.getInt("loot-enchant-max-level", 1));
        List<Material> banned = new ArrayList<>();
        for (String raw : cfg.getStringList("loot-banned-items")) {
            Material material = Material.matchMaterial(raw);
            if (material != null) {
                banned.add(material);
            }
        }
        LuckyBedWarsLoot.setBannedMaterials(banned);
    }

    private void loadArenas() {
        arenas.clear();
        ConfigurationSection section = plugin.getConfig().getConfigurationSection("arenas");
        if (section == null) {
            return;
        }
        for (String name : section.getKeys(false)) {
            ConfigurationSection arenaSection = section.getConfigurationSection(name);
            if (arenaSection == null) {
                continue;
            }
            LuckyBedWarsArena arena = new LuckyBedWarsArena(name);
            arena.load(arenaSection);
            arenas.put(name, arena);
        }
    }

    public void saveAll() {
        // 必须先清空旧 section：createSection 只会在已有 section 上补键，删掉的场地会“复活”。
        plugin.getConfig().set("arenas", null);
        ConfigurationSection root = plugin.getConfig().createSection("arenas");
        for (LuckyBedWarsArena arena : arenas.values()) {
            arena.save(root.createSection(arena.getName()));
        }
        plugin.saveConfig();
    }

    private void saveData() {
        if (data == null) {
            return;
        }
        try {
            PlayerStats.save(STATS, data);
        } catch (IOException ex) {
            Failures.recordAndWarn("LuckyBedWars.保存战绩", ex);
        }
    }

    // ---------------------------------------------------------------- 场地管理

    public Map<String, LuckyBedWarsArena> arenas() {
        return arenas;
    }

    public Collection<LuckyBedWarsArena> arenaList() {
        for (LuckyBedWarsArena arena : arenas.values()) {
            arena.attachWorld(arena.world());
        }
        return arenas.values();
    }

    public LuckyBedWarsArena arena(String name) {
        if (name == null) {
            return null;
        }
        LuckyBedWarsArena exact = arenas.get(name);
        if (exact != null) {
            exact.attachWorld(exact.world());
            return exact;
        }
        for (Map.Entry<String, LuckyBedWarsArena> entry : arenas.entrySet()) {
            if (entry.getKey().equalsIgnoreCase(name)) {
                LuckyBedWarsArena arena = entry.getValue();
                arena.attachWorld(arena.world());
                return arena;
            }
        }
        return null;
    }

    public LuckyBedWarsArena onlyArena() {
        return arenas.size() == 1 ? arena(arenas.keySet().iterator().next()) : null;
    }

    public boolean createArena(String name, String worldName, Player actor) {
        if (name == null || !name.matches("[A-Za-z0-9_\\-\\u4e00-\\u9fa5]{1,24}")) {
            if (actor != null) {
                Chat.send(actor, "&c场地名只能包含中英文、数字、下划线、短横线（1~24 字）。");
            }
            return false;
        }
        if (arena(name) != null) {
            if (actor != null) {
                Chat.send(actor, "&c场地 &f" + name + " &c已存在。");
            }
            return false;
        }
        if (worldName == null || worldName.isBlank()) {
            worldName = plugin.getConfig().getString("default-world", "world_lbw");
        }
        LuckyBedWarsArena arena = new LuckyBedWarsArena(name);
        arena.setWorldName(worldName);
        arenas.put(name, arena);
        saveAll();
        if (actor != null) {
            Chat.send(actor, "&a已创建场地 &f" + name + "&a，世界 &f" + worldName + "&a。");
            Chat.send(actor, "&7先 &f/lbw setup " + name + " &7标等待室/出生点/床，或 &f/lbw testmap " + name);
        }
        return true;
    }

    public boolean removeArena(String name, Player actor) {
        LuckyBedWarsArena arena = arena(name);
        if (arena == null) {
            if (actor != null) {
                Chat.send(actor, "&c没有这个场地。");
            }
            return false;
        }
        for (LuckyBedWarsSession session : new ArrayList<>(sessions.values())) {
            if (arena.getName().equals(session.arena().getName())) {
                session.end(EndReason.ADMIN_STOP);
            }
        }
        arenas.remove(arena.getName());
        snapshots.remove(arena.getName());
        File snapshotFile = LuckyBedWarsSnapshot.fileFor(plugin.getDataFolder(), arena.getName());
        if (snapshotFile.isFile() && !snapshotFile.delete()) {
            plugin.getLogger().warning("删除场地快照失败：" + snapshotFile.getName());
        }
        HubAPI.removeArena(GAME, arena.getName());
        saveAll();
        if (actor != null) {
            Chat.send(actor, "&a已删除场地 &f" + arena.getName() + "&a。");
        }
        return true;
    }

    private void reportArena(LuckyBedWarsArena arena) {
        GameState state = arena.getState() == LuckyBedWarsArena.State.WAITING
                ? GameState.WAITING
                : GameState.PLAYING;
        String extra = arena.getState() == LuckyBedWarsArena.State.RUNNING
                ? "第 " + arena.getMatch() + " 局"
                : null;
        withRoom(arena, () -> {
            HubAPI.setArena(GAME, arena.getName(), state, arena.getPlayers().size(), extra);
            HubAPI.setArenaSpectator(GAME, arena.getName(), arena.spectateLocation());
        });
    }

    private void withRoom(LuckyBedWarsArena arena, Runnable operation) {
        if (arena.room() == null) {
            operation.run();
            return;
        }
        RoomContext.pushRoom(arena.room().roomId);
        try {
            operation.run();
        } finally {
            RoomContext.popRoom();
        }
    }

    // ---------------------------------------------------------------- 玩家归属

    public void join(Player player, String requested) {
        UUID id = player.getUniqueId();
        if (creatingPlayers.contains(id)) {
            Chat.send(player, "&e正在为你创建房间，请稍候…");
            return;
        }
        if (PlayerSessions.sessionOf(id) != null || setup.isEditing(player)) {
            Chat.send(player, "&c请先退出当前对局或建场模式。");
            return;
        }
        String roomId = RoomContext.currentRoomId();
        if (roomId != null) {
            Room room = RoomManager.room(roomId);
            joinRoom(player, room, requested);
            return;
        }
        Room namedRoom = RoomManager.room(requested);
        if (namedRoom != null && STATS.equals(namedRoom.game())) {
            joinRoom(player, namedRoom, null);
            return;
        }
        LuckyBedWarsArena definition = requested == null ? onlyArena() : arena(requested);
        if (definition == null) {
            Chat.send(player, "&c请指定场地，或用 /hub join <房间>。");
            return;
        }
        var map = GameMaps.get(STATS, definition.getName());
        if (map == null) {
            if (definition.isTestMap() && definition.isReady()) {
                joinArena(player, definition);
            } else {
                Chat.send(player, "&c这张地图尚未登记到 MiniGameLib/maps.yml。");
            }
            return;
        }
        for (Room room : RoomManager.rooms()) {
            if (!STATS.equals(room.game()) || !definition.getName().equals(room.map()) || !room.acceptingPlayers()) {
                continue;
            }
            LuckyBedWarsSession current = sessions.get(room.roomId);
            if (current == null || hasWaitingSlot(current.arena())) {
                joinRoom(player, room, definition.getName());
                return;
            }
        }
        if (!creatingPlayers.add(id)) {
            Chat.send(player, "&e正在为你创建房间，请稍候…");
            return;
        }
        String arenaName = definition.getName();
        Chat.send(player, "&7正在创建房间…");
        RoomManager.createForMapAsync(map, null, "game:luckybedwars", (room, err) -> {
            creatingPlayers.remove(id);
            if (room == null) {
                if (player.isOnline()) {
                    Chat.send(player, err == null || err.isBlank()
                            ? "&c无法创建房间，请查看 /hub doctor。"
                            : "&c无法创建房间：" + err);
                }
                return;
            }
            if (!player.isOnline()
                    || PlayerSessions.sessionOf(id) != null
                    || setup.isEditing(player)
                    || !room.acceptingPlayers()
                    || RoomManager.room(room.roomId) != room) {
                rollbackUnusedRoom(room);
                return;
            }
            long joinStart = System.nanoTime();
            lastJoinTeleportNanos = 0L;
            joinRoom(player, room, arenaName);
            long joinTotal = Math.max(0L, System.nanoTime() - joinStart);
            if (PlayerSessions.sessionOf(id) instanceof LuckyBedWarsSession joined
                    && room.roomId.equals(joined.roomId())) {
                long tpNanos = Math.min(lastJoinTeleportNanos, joinTotal);
                long initNanos = Math.max(0L, joinTotal - tpNanos);
                RoomCreateMetrics.recordFirstJoin(room.roomId, tpNanos, initNanos, false);
            } else {
                rollbackUnusedRoom(room);
            }
        });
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
        plugin.getLogger().info("[LuckyBedWars] 玩家离线、状态变更或进房失败，回滚空房 " + room.roomId);
        RoomManager.deleteOwnedBy(room.roomId, STATS);
    }

    private boolean hasWaitingSlot(LuckyBedWarsArena arena) {
        int max = maxPlayers(arena);
        return arena.getState() == LuckyBedWarsArena.State.WAITING
                && (max == 0 || arena.getPlayers().size() < max);
    }

    private void joinRoom(Player player, Room room, String requestedArena) {
        if (room == null || !room.acceptingPlayers()) {
            Chat.send(player, "&c房间已经关闭。");
            return;
        }
        LuckyBedWarsSession current = sessions.get(room.roomId);
        if (current != null) {
            joinArena(player, current.arena());
            return;
        }
        var slots = room.arenasOf(STATS);
        for (RoomManager.ArenaSlot slot : slots) {
            if (requestedArena != null && !requestedArena.isBlank() && !requestedArena.equals(slot.arenaName())
                    && !requestedArena.equals(room.roomId)) {
                continue;
            }
            LuckyBedWarsArena definition = arena(slot.arenaName());
            if (definition != null) {
                LuckyBedWarsArena instance = definition.inRoom(room, slot.world());
                if (instance.isReady()) {
                    applyWorldRules(slot.world());
                    joinArena(player, instance);
                    return;
                }
            }
        }
        Chat.send(player, "&c房间缺少场地、队伍出生点或床位。");
    }

    private void joinArena(Player player, LuckyBedWarsArena arena) {
        if (arena.getState() != LuckyBedWarsArena.State.WAITING) {
            Chat.send(player, "&c该场地正在对局中，等结算后再加入。");
            return;
        }
        if (!arena.isReady()) {
            Chat.send(player, "&c这个场地还没配置好：需要等待室、红蓝出生点、红蓝两张床。");
            return;
        }
        int max = maxPlayers(arena);
        if (max > 0 && arena.getPlayers().size() >= max) {
            Chat.send(player, "&c该场地已满（" + max + " 人）。");
            return;
        }

        LuckyBedWarsArena occupying = arenaByWorld(arena.world());
        if (arena.room() == null && occupying != null && occupying != arena) {
            Chat.send(player, "&c测试图世界已被另一局使用。");
            return;
        }
        LuckyBedWarsSession session = sessions.computeIfAbsent(arena.runtimeKey(), key ->
                new LuckyBedWarsSession(this, arena));
        if (!session.join(player)) {
            if (session.players().isEmpty()) {
                session.end(EndReason.ABORT);
            }
            return;
        }
        long tp0 = System.nanoTime();
        boolean teleported = player.teleport(arena.getLobby());
        lastJoinTeleportNanos = Math.max(0L, System.nanoTime() - tp0);
        if (!teleported) {
            session.leave(player);
            if (session.players().isEmpty()) {
                session.end(EndReason.ABORT);
            }
            return;
        }
        if (arena.room() != null) {
            RoomContext.bindPlayer(player.getUniqueId(), arena.room());
        } else {
            publishTestRegion(arena);
        }

        UUID id = player.getUniqueId();
        arena.getPlayers().add(id);
        previousCollision.put(id, player.isCollidable());
        player.setCollidable(false);
        assignWaitingTeams(arena);
        Team team = arena.teamOf(id);

        resetPlayer(player);
        player.setGameMode(GameMode.ADVENTURE);
        giveWaitingItems(player);

        HubAPI.setGame(id, GAME);
        HubAPI.setTabNameColor(id, String.valueOf(team.colorChar()));
        HubAPI.announceJoin(plugin.getName(), player.getName(), arena.getName());

        Chat.send(player, "&a已加入 &f" + arena.getName() + "&a，你是 " + team.colored() + "&a。");
        Chat.title(player, "&6&l幸运起床战争", "&7等待其他玩家…", 2);
        wait(arena).update();
        updateBoard(arena);
        reportArena(arena);
    }

    /** /lbw leave 与 HubCore 回主城回调都走这里。 */
    public void leave(Player player, boolean toHub) {
        LuckyBedWarsArena arena = arenaOf(player);
        if (arena == null) {
            return;
        }
        LuckyBedWarsSession session = sessions.get(arena.runtimeKey());
        removeFromArena(arena, player, true);
        session.leave(player);
        RoomContext.clearPlayer(player.getUniqueId());
        HubAPI.clearGame(player.getUniqueId());
        HubAPI.setTabNameColor(player.getUniqueId(), null);
        if (toHub) {
            sendHome(player);
        }
        if (arena.getState() == LuckyBedWarsArena.State.WAITING && session.players().isEmpty()) {
            session.end(EndReason.ABORT);
        }
    }

    void disconnect(Player player) {
        leave(player, false);
    }

    private void removeFromArena(LuckyBedWarsArena arena, Player player, boolean announce) {
        UUID id = player.getUniqueId();
        // 中途退出/掉线：把进局前的末影箱内容还给他，别等到下一局。
        restoreEnderChest(player);
        cancelRespawn(arena, id);
        BossBar bar = bossBars.get(arena.runtimeKey());
        if (bar != null) {
            bar.removePlayer(player);
        }
        boolean wasPlayer = arena.getPlayers().remove(id);
        arena.getEliminated().remove(id);
        arena.getEliminationOrder().remove(id);
        arena.getRespawnAt().remove(id);
        Team previousTeam = arena.teams().remove(id);
        arena.teamPreferences().remove(id);
        restoreCollision(player);

        if (announce && wasPlayer && arena.getState() == LuckyBedWarsArena.State.RUNNING) {
            broadcast(arena, coloredName(previousTeam, player.getName()) + " &7离开了游戏。");
        }
        if (arena.getState() == LuckyBedWarsArena.State.WAITING) {
            assignWaitingTeams(arena);
            wait(arena).update();
        } else if (arena.getState() == LuckyBedWarsArena.State.RUNNING) {
            checkWin(arena);
        }
        updateBoard(arena);
        reportArena(arena);
    }

    // ---------------------------------------------------------------- 开局/结算

    private WaitCountdown wait(LuckyBedWarsArena arena) {
        return waits.computeIfAbsent(arena.runtimeKey(), key -> new WaitCountdown(plugin, new WaitCountdown.Host() {
            @Override
            public Collection<UUID> waitingPlayers() {
                return new ArrayList<>(arena.getPlayers());
            }

            @Override
            public int minPlayers() {
                // 必须显式限定外部类，否则会递归调用这个匿名类自己的 minPlayers()。
                return LuckyBedWarsManager.this.minPlayers();
            }

            @Override
            public int maxPlayers() {
                int configured = Math.max(0, plugin.getConfig().getInt("max-players", 0));
                return configured <= 0 ? 1000 : configured;
            }

            @Override
            public boolean hasOpQueued() {
                for (UUID id : arena.getPlayers()) {
                    Player p = Bukkit.getPlayer(id);
                    if (p != null && p.isOnline() && p.isOp()) {
                        return true;
                    }
                }
                return false;
            }

            @Override
            public void onTick(long secondsLeft) {
                for (UUID id : arena.getPlayers()) {
                    Player p = Bukkit.getPlayer(id);
                    if (p != null && p.isOnline()) {
                        Chat.actionBar(p, "&e" + secondsLeft + "s 后开始 &7（人数 " + arena.getPlayers().size() + "）");
                    }
                }
            }

            @Override
            public void onMessage(String message) {
                broadcast(arena, message);
            }

            @Override
            public void onStart() {
                startMatch(arena, false);
            }

            @Override
            public String startMessage(int seconds) {
                return "&6" + seconds + "s 后自动开始…";
            }
        }));
    }

    private int minPlayers() {
        return Math.max(2, plugin.getConfig().getInt("min-players", 2));
    }

    private int maxPlayers(LuckyBedWarsArena arena) {
        return Math.max(0, plugin.getConfig().getInt("max-players", 0));
    }

    /** OP 用纸或命令开始：先校验，再倒计时 3 秒，最后 beginRound 真正启动任务。 */
    public void startMatch(LuckyBedWarsArena arena, boolean byOp) {
        if (arena == null || arena.getState() != LuckyBedWarsArena.State.WAITING) {
            return;
        }
        if (!arena.isReady()) {
            broadcast(arena, "&c场地未配置完成，无法开始。");
            return;
        }
        List<UUID> online = onlinePlayers(arena.getPlayers());
        if (online.size() < minPlayers()) {
            broadcast(arena, "&c至少需要 " + minPlayers() + " 名玩家才能开始。");
            return;
        }
        if (!arena.hasPlayers(Team.RED) || !arena.hasPlayers(Team.BLUE)) {
            broadcast(arena, "&c红蓝两队都至少要有 1 名玩家。");
            return;
        }

        World world = arena.world();
        if (world == null) {
            broadcast(arena, "&c场地世界未加载。");
            return;
        }

        // 手动地图建场时不会写 center（只有 load() 会补算）；开局前必须补上，
        // 否则 arena.box() 返回 null，inBox() 恒为 false，玩家放方块会全部被判“场地外”。
        arena.ensureCenter();
        if (arena.getCenter() == null) {
            broadcast(arena, "&c场地缺少中心点：请先设置红蓝两队出生点后再开始。");
            return;
        }

        arena.nextMatch();
        arena.resetMatchRuntime();
        if (arena.isTestMap()) {
            generateTestMap(arena, world, arena.getCenter());
        } else if (arena.hasRegion()) {
            // 手动地图：有显式选区就整块还原到开局前快照（含被拆的床、箱子里的物品）。
            if (!resetArenaField(arena)) {
                return;
            }
        } else {
            // 兼容旧场地：没划选区时仍只放回床、清玩家放置的方块。
            arena.restoreBeds();
        }
        LuckyBedWarsSession session = sessions.get(arena.runtimeKey());
        if (session != null) {
            session.start();
        }
    }

    void beginMatch(LuckyBedWarsArena arena) {
        assignWaitingTeams(arena);
        List<UUID> online = onlinePlayers(arena.getPlayers());
        arena.setState(LuckyBedWarsArena.State.RUNNING);
        wait(arena).cancel();

        for (UUID id : online) {
            Player p = Bukkit.getPlayer(id);
            if (p == null || !p.isOnline()) {
                continue;
            }
            // 末影箱单局保存：进局前内容备份后清空，局内随便用；局末/离场再还回去。
            backupEnderChest(p);
            resetPlayer(p);
            p.setGameMode(GameMode.SURVIVAL);
            Location spawn = arena.getSpawn(arena.teamOf(id));
            if (spawn != null) {
                p.teleport(spawn);
            }
            HubAPI.setPlaying(id, GAME);
            HubAPI.setTabNameColor(id, String.valueOf(arena.teamOf(id).colorChar()));
            for (UUID other : online) {
                if (!other.equals(id)) {
                    Player op = Bukkit.getPlayer(other);
                    if (op != null) {
                        p.showPlayer(plugin, op);
                        op.showPlayer(plugin, p);
                    }
                }
            }
            data.set("games." + id, data.getInt("games." + id, 0) + 1);
        }
        saveData();

        for (UUID id : online) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) {
                Chat.title(p, "&6&l幸运起床战争", "&7保护你的床！", 2);
            }
        }
        broadcast(arena, "&6&l起床战争开始！&7床在则 5 秒重生，床毁则死亡淘汰。");
        broadcast(arena, "&7每 &e" + lootInterval + " 秒 &7给所有存活玩家随机掉一件物品。");
        startCountdown.begin(boardKey(arena), online, () -> beginRound(arena));
        if (!startCountdown.isRunning(boardKey(arena))) {
            beginRound(arena);
        }
        reportArena(arena);
        updateBoard(arena);
    }

    private void beginRound(LuckyBedWarsArena arena) {
        if (arena.getState() != LuckyBedWarsArena.State.RUNNING) {
            return;
        }
        List<UUID> online = onlinePlayers(arena.getPlayers());
        if (online.size() < 2 || !arena.hasPlayers(Team.RED) || !arena.hasPlayers(Team.BLUE)) {
            checkWin(arena);
            return;
        }
        startTasks(arena);
        broadcast(arena, "&a对局正式开始！");
        updateBoard(arena);
    }

    private void startTasks(LuckyBedWarsArena arena) {
        LuckyBedWarsArena.MatchTasks tasks = arena.tasks();
        tasks.cancelGameplay();
        long intervalTicks = lootInterval * 20L;
        arena.setNextLootAt(System.currentTimeMillis() + intervalTicks * 50L);
        tasks.second = Bukkit.getScheduler().runTaskTimer(plugin, () -> onSecond(arena), 20L, 20L);
        tasks.loot = Bukkit.getScheduler().runTaskTimer(plugin,
                () -> giveLoot(arena), intervalTicks, intervalTicks);
        if (lootBossBar) {
            BossBar bar = boss(arena);
            bar.removeAll();
            for (UUID id : onlinePlayers(arena.getPlayers())) {
                Player p = Bukkit.getPlayer(id);
                if (p != null) {
                    bar.addPlayer(p);
                }
            }
            tasks.boss = Bukkit.getScheduler().runTaskTimer(plugin, () -> updateBoss(arena), 5L, 5L);
        }
    }

    private void onSecond(LuckyBedWarsArena arena) {
        if (arena.getState() != LuckyBedWarsArena.State.RUNNING) {
            return;
        }
        for (UUID id : new ArrayList<>(arena.getPlayers())) {
            Player p = Bukkit.getPlayer(id);
            if (p == null || !p.isOnline() || p.isDead()) {
                continue;
            }
            if (p.getGameMode() != GameMode.SPECTATOR
                    && (!arena.inBox(p.getLocation()) || p.getLocation().getY() < arena.voidY() - 1)) {
                p.setHealth(0.0);
            }
        }
        long now = System.currentTimeMillis();
        for (Map.Entry<UUID, Long> entry : new ArrayList<>(arena.getRespawnAt().entrySet())) {
            Player p = Bukkit.getPlayer(entry.getKey());
            if (p == null || !p.isOnline()) {
                continue;
            }
            long left = Math.max(0L, (entry.getValue() - now + 999L) / 1000L);
            Chat.actionBar(p, "&c你将在 &e" + left + " 秒&c 后重生");
        }
        updateBoard(arena);
    }

    private void giveLoot(LuckyBedWarsArena arena) {
        if (arena.getState() != LuckyBedWarsArena.State.RUNNING) {
            return;
        }
        arena.setNextLootAt(System.currentTimeMillis() + lootInterval * 1000L);
        for (UUID id : new ArrayList<>(arena.getPlayers())) {
            Player p = Bukkit.getPlayer(id);
            if (p == null || !p.isOnline() || p.isDead() || p.getGameMode() == GameMode.SPECTATOR) {
                continue;
            }
            ItemStack item = LuckyBedWarsLoot.random();
            Map<Integer, ItemStack> left = p.getInventory().addItem(item);
            for (ItemStack drop : left.values()) {
                p.getWorld().dropItemNaturally(p.getLocation(), drop);
            }
        }
    }

    private void updateBoss(LuckyBedWarsArena arena) {
        BossBar bar = bossBars.get(arena.runtimeKey());
        if (bar == null) {
            return;
        }
        long now = System.currentTimeMillis();
        long interval = lootInterval * 1000L;
        long left = Math.max(0L, arena.getNextLootAt() - now);
        bar.setProgress(Math.max(0.0, Math.min(1.0, 1.0 - (double) left / interval)));
        bar.setTitle("§e下次随机掉落 " + ((left + 999L) / 1000L) + "s");
        bar.setColor(arena.getPlayers().size() > 0 ? BarColor.RED : BarColor.WHITE);
    }

    private BossBar boss(LuckyBedWarsArena arena) {
        return bossBars.computeIfAbsent(arena.runtimeKey(), key -> {
            BossBar bar = Bukkit.createBossBar("§e下次随机掉落", BarColor.RED, BarStyle.SOLID);
            bar.setVisible(true);
            return bar;
        });
    }

    private void stopBoss(LuckyBedWarsArena arena) {
        BossBar bar = bossBars.remove(arena.runtimeKey());
        if (bar != null) {
            bar.removeAll();
            bar.setVisible(false);
        }
    }

    /** 床被拆后，正在等待重生的同队玩家立即淘汰。 */
    public void handleBedBreak(Player player, LuckyBedWarsArena arena, Block block) {
        Team owner = arena.bedTeamAt(block);
        if (owner == null) {
            return;
        }
        if (arena.getState() != LuckyBedWarsArena.State.RUNNING) {
            return;
        }
        if (!arena.contains(player.getUniqueId())) {
            return;
        }
        if (arena.teamOf(player) == owner) {
            Chat.send(player, "&c不能拆自己队的床。");
            return;
        }
        if (!arena.isBedAlive(owner)) {
            return;
        }
        arena.setBedAlive(owner, false);
        arena.bedBlocks().remove(BlockPos.of(block));
        Block other = null;
        if (block.getBlockData() instanceof org.bukkit.block.data.type.Bed bed) {
            BlockFace away = bed.getPart() == org.bukkit.block.data.type.Bed.Part.FOOT
                    ? bed.getFacing() : bed.getFacing().getOppositeFace();
            other = block.getRelative(away);
        }
        if (other != null) {
            arena.bedBlocks().remove(BlockPos.of(other));
        }
        String announcement = owner.colored() + "的床 &7被 " + coloredName(arena, player) + " &7摧毁了！";
        broadcast(arena, "&c&l床已摧毁！ &r" + announcement);
        for (UUID id : arena.roster()) {
            Player viewer = Bukkit.getPlayer(id);
            if (viewer != null) {
                viewer.playSound(viewer.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, 1.0f, 1.0f);
                Chat.title(viewer, "&c&l床已摧毁！", announcement, 3);
            }
        }
        broadcast(arena, "&7" + owner.label() + " 之后死亡将直接淘汰。");
        data.set("beds." + player.getUniqueId(), data.getInt("beds." + player.getUniqueId(), 0) + 1);
        saveData();

        for (UUID id : new ArrayList<>(arena.getRespawnAt().keySet())) {
            if (arena.teamOf(id) != owner) {
                continue;
            }
            Player p = Bukkit.getPlayer(id);
            if (p != null && p.isOnline()) {
                eliminate(arena, p, "床被拆掉");
            } else {
                cancelRespawn(arena, id);
                arena.getPlayers().remove(id);
                if (!arena.getEliminated().contains(id)) {
                    arena.getEliminated().add(id);
                }
                arena.getRespawnAt().remove(id);
            }
        }
        checkWin(arena);
        updateBoard(arena);
        reportArena(arena);
    }

    public void handleDeath(Player player) {
        LuckyBedWarsArena arena = arenaOf(player);
        if (arena == null || arena.getState() != LuckyBedWarsArena.State.RUNNING) {
            return;
        }
        UUID id = player.getUniqueId();
        if (!arena.contains(id)) {
            return;
        }
        dropEverything(player);
        data.set("deaths." + id, data.getInt("deaths." + id, 0) + 1);

        Player killer = player.getKiller();
        if (killer != null && arena.contains(killer.getUniqueId())
                && arena.teamOf(killer) != arena.teamOf(player)) {
            arena.addKill(killer.getUniqueId());
            data.set("kills." + killer.getUniqueId(),
                    data.getInt("kills." + killer.getUniqueId(), 0) + 1);
        } else {
            killer = null;
        }

        Team team = arena.teamOf(id);
        boolean canRespawn = team != null && arena.isBedAlive(team);
        String death = coloredName(arena, player) + (killer == null ? " &7死亡了。" :
                " &7被 " + coloredName(arena, killer) + " &7击杀了。");
        broadcast(arena, death + (canRespawn ? "" : " &b&l最终淘汰"));
        if (canRespawn) {
            long at = System.currentTimeMillis() + respawnSeconds * 1000L;
            arena.getRespawnAt().put(id, at);
            cancelRespawn(arena, id);
            arena.getRespawnTasks().put(id, Bukkit.getScheduler().runTaskLater(plugin, () -> {
                Player p = Bukkit.getPlayer(id);
                if (p != null && p.isOnline() && p.isDead()) {
                    p.spigot().respawn();
                }
            }, respawnSeconds * 20L));
            Chat.send(player, "&e" + respawnSeconds + " 秒&7后重生。");
        } else {
            eliminate(arena, player, team == null ? "死亡" : "床已被拆掉");
        }
        updateBoard(arena);
    }

    public void handleRespawn(Player player, org.bukkit.event.player.PlayerRespawnEvent event) {
        LuckyBedWarsArena arena = arenaOf(player);
        if (arena == null) {
            return;
        }
        UUID id = player.getUniqueId();
        Team team = arena.teamOf(id);
        Location spectate = arena.spectateLocation();
        if (arena.getState() == LuckyBedWarsArena.State.WAITING) {
            Location lobby = arena.getLobby();
            if (lobby != null) {
                event.setRespawnLocation(lobby);
            }
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (player.isOnline() && arenaOf(player) == arena) {
                    resetPlayer(player);
                    player.setGameMode(GameMode.ADVENTURE);
                    if (lobby != null) {
                        player.teleport(lobby);
                    }
                    giveWaitingItems(player);
                }
            });
            return;
        }
        if (arena.getState() != LuckyBedWarsArena.State.RUNNING
                || !arena.contains(id)
                || arena.isEliminated(id)
                || team == null
                || !arena.isBedAlive(team)) {
            if (spectate != null) {
                event.setRespawnLocation(spectate);
            }
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (player.isOnline() && arenaOf(player) == arena) {
                    player.setGameMode(GameMode.SPECTATOR);
                    if (spectate != null) {
                        player.teleport(spectate);
                    }
                }
            });
            return;
        }
        Location spawn = arena.getSpawn(team);
        if (spawn == null) {
            return;
        }
        event.setRespawnLocation(spawn);
        Long at = arena.getRespawnAt().get(id);
        long now = System.currentTimeMillis();
        if (at != null && now < at - 150L) {
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (player.isOnline() && arenaOf(player) == arena) {
                    player.setGameMode(GameMode.SPECTATOR);
                    player.teleport(spawn);
                }
            });
            Bukkit.getScheduler().runTaskLater(plugin, () -> finishRespawn(arena, player),
                    Math.max(1L, (at - now) / 50L));
        } else {
            Bukkit.getScheduler().runTask(plugin, () -> finishRespawn(arena, player));
        }
    }

    private void finishRespawn(LuckyBedWarsArena arena, Player player) {
        if (player == null || !player.isOnline()) {
            return;
        }
        UUID id = player.getUniqueId();
        if (arena.getState() != LuckyBedWarsArena.State.RUNNING || !arena.contains(id)) {
            return;
        }
        Team team = arena.teamOf(id);
        if (team == null || !arena.isBedAlive(team)) {
            eliminate(arena, player, "床已被拆掉");
            return;
        }
        Location spawn = arena.getSpawn(team);
        if (spawn == null) {
            return;
        }
        arena.getRespawnAt().remove(id);
        cancelRespawn(arena, id);
        player.setGameMode(GameMode.SURVIVAL);
        player.teleport(spawn);
        resetPlayer(player);
        Chat.actionBar(player, "&a已重生，保护你的床！");
        BossBar bar = bossBars.get(arena.runtimeKey());
        if (bar != null) {
            bar.addPlayer(player);
        }
        updateBoard(arena);
    }

    public void eliminate(LuckyBedWarsArena arena, Player player, String reason) {
        UUID id = player.getUniqueId();
        if (!arena.contains(id)) {
            return;
        }
        cancelRespawn(arena, id);
        arena.getPlayers().remove(id);
        arena.getRespawnAt().remove(id);
        if (!arena.getEliminated().contains(id)) {
            arena.getEliminated().add(id);
        }
        if (!arena.getEliminationOrder().contains(id)) {
            arena.getEliminationOrder().add(id);
        }
        broadcast(arena, "&c☠ " + coloredName(arena, player) + " &7被淘汰了（" + reason + "）");
        BossBar bar = bossBars.get(arena.runtimeKey());
        if (bar != null) {
            bar.removePlayer(player);
        }
        if (player.isOnline()) {
            scheduleSpectate(arena, player);
        }
        updateBoard(arena);
        checkWin(arena);
    }

    private void scheduleSpectate(LuckyBedWarsArena arena, Player player) {
        Location spectate = arena.spectateLocation();
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!player.isOnline() || arenaOf(player) != arena) {
                return;
            }
            if (player.isDead()) {
                player.spigot().respawn();
            }
            player.setGameMode(GameMode.SPECTATOR);
            if (spectate != null) {
                player.teleport(spectate);
            }
        });
    }

    public void checkWin(LuckyBedWarsArena arena) {
        if (arena.getState() != LuckyBedWarsArena.State.RUNNING) {
            return;
        }
        boolean red = arena.hasPlayers(Team.RED);
        boolean blue = arena.hasPlayers(Team.BLUE);
        if (!red && !blue) {
            endMatch(arena, null);
        } else if (!red) {
            endMatch(arena, Team.BLUE);
        } else if (!blue) {
            endMatch(arena, Team.RED);
        }
    }

    public void endMatch(LuckyBedWarsArena arena, Team winner) {
        if (arena.getState() != LuckyBedWarsArena.State.RUNNING) {
            return;
        }
        LuckyBedWarsSession session = sessions.get(arena.runtimeKey());
        session.settle();
        arena.setState(LuckyBedWarsArena.State.ENDING);
        arena.tasks().cancelGameplay();
        startCountdown.cancel(boardKey(arena));
        stopBoss(arena);

        if (winner != null) {
            for (UUID id : arena.roster()) {
                if (arena.teamOf(id) == winner) {
                    data.set("wins." + id, data.getInt("wins." + id, 0) + 1);
                }
            }
        }
        saveData();

        if (winner == null) {
            broadcast(arena, "&6&l平局！&7两队都已淘汰。");
        } else {
            broadcast(arena, "&6&l" + winner.label() + " 获胜！&7恭喜 " + winner.colored() + "&7。");
        }
        for (UUID id : arena.roster()) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) {
                Chat.title(p, winner == null ? "&6&l平局" : "&6&l" + winner.label() + " 获胜",
                        "&7" + settleSeconds + " 秒后回到大厅", 3);
            }
        }
        arena.tasks().settle = Bukkit.getScheduler().runTaskLater(plugin,
                () -> session.end(EndReason.ROUND_END), settleSeconds * 20L);
        updateBoard(arena);
        reportArena(arena);
    }

    public void stop(LuckyBedWarsArena arena) {
        if (arena == null) {
            return;
        }
        LuckyBedWarsSession session = sessions.get(arena.runtimeKey());
        if (session != null) {
            broadcast(arena, "&c管理员结束了本局。");
            session.end(EndReason.ADMIN_STOP);
        }
    }

    void finish(LuckyBedWarsArena arena) {
        sessions.remove(arena.runtimeKey());
        WaitCountdown countdown = waits.remove(arena.runtimeKey());
        if (countdown != null) {
            countdown.cancel();
        }
        arena.tasks().cancelAll();
        startCountdown.cancel(boardKey(arena));
        stopBoss(arena);
        sidebar.hide(boardKey(arena));

        for (UUID id : arena.roster()) {
            RoomContext.clearPlayer(id);
            Player player = Bukkit.getPlayer(id);
            if (player != null) {
                restoreCollision(player);
                restoreEnderChest(player);
                sendHome(player);
            } else {
                previousCollision.remove(id);
            }
        }
        if (arena.room() == null && arena.isTestMap()) {
            Regions.end(STATS);
            clearMap(arena);
            arena.clearAllRuntime();
            arena.setState(LuckyBedWarsArena.State.WAITING);
        }
        withRoom(arena, () -> {
            HubAPI.removeArena(GAME, arena.getName());
            HubAPI.setArenaSpectator(GAME, arena.getName(), null);
        });
    }

    // ---------------------------------------------------------------- 随机掉落/侧边栏

    private void updateBoard(LuckyBedWarsArena arena) {
        List<UUID> audience = new ArrayList<>();
        for (UUID id : arena.roster()) {
            Player p = Bukkit.getPlayer(id);
            if (p != null && p.isOnline()) {
                audience.add(id);
            }
        }
        if (audience.isEmpty()) {
            sidebar.hide(boardKey(arena));
            return;
        }
        List<LiveSidebar.Line> lines = new ArrayList<>();
        String title;
        if (arena.getState() == LuckyBedWarsArena.State.WAITING) {
            lines.add(new LiveSidebar.Line("&7等待玩家加入…", 9));
            lines.add(new LiveSidebar.Line("&c红队 &f" + arena.teamCount(Team.RED)
                    + " &7| &9蓝队 &f" + arena.teamCount(Team.BLUE), 8));
            addTeamNames(lines, arena, Team.RED, 7);
            addTeamNames(lines, arena, Team.BLUE, 6);
            int max = maxPlayers(arena);
            lines.add(new LiveSidebar.Line("&7人数 &f" + arena.getPlayers().size()
                    + (max > 0 ? "&7/&f" + max : ""), 5));
            lines.add(new LiveSidebar.Line("&7地图 &f" + arena.getName(), 4));
            lines.add(new LiveSidebar.Line("&7床在 &a→ " + respawnSeconds + " 秒重生", 3));
            lines.add(new LiveSidebar.Line("&7床毁 &c→ 死亡淘汰", 2));
            title = "&6&l幸运起床战争 &7· 等待";
        } else {
            lines.add(new LiveSidebar.Line("&c红队 &f" + bedIcon(arena, Team.RED)
                    + " &7存活 &f" + arena.teamCount(Team.RED), 10));
            addTeamNames(lines, arena, Team.RED, 9);
            lines.add(new LiveSidebar.Line("&9蓝队 &f" + bedIcon(arena, Team.BLUE)
                    + " &7存活 &f" + arena.teamCount(Team.BLUE), 8));
            addTeamNames(lines, arena, Team.BLUE, 7);
            lines.add(new LiveSidebar.Line("&7地图 &f" + arena.getName(), 6));
            int kills = arena.roster().stream().mapToInt(arena::kills).sum();
            lines.add(new LiveSidebar.Line("&7本局击杀 &f" + kills + " &7| 淘汰 &f" + arena.getEliminated().size(), 4));
            lines.add(new LiveSidebar.Line("&7下次掉落 &e" + nextLootSeconds(arena) + "s", 3));
            lines.add(new LiveSidebar.Line("&7床毁 = 死亡淘汰", 2));
            lines.add(new LiveSidebar.Line("&7第 &f" + arena.getMatch() + " &7局", 1));
            title = arena.getState() == LuckyBedWarsArena.State.ENDING
                    ? "&6&l幸运起床战争 &7· 结算"
                    : "&6&l幸运起床战争 &7· 第 " + arena.getMatch() + " 局";
        }
        sidebar.update(boardKey(arena), title, audience, colorizeLines(lines));
        updateScoreboardTeams(arena, Bukkit.getPlayer(audience.getFirst()).getScoreboard(), audience);
        hideSidebarScores(audience);
    }

    private void updateScoreboardTeams(LuckyBedWarsArena arena, org.bukkit.scoreboard.Scoreboard board,
                                       List<UUID> audience) {
        for (Team color : Team.values()) {
            String key = "lbw_" + color.name().toLowerCase(java.util.Locale.ROOT);
            var team = board.getTeam(key);
            if (team == null) {
                team = board.registerNewTeam(key);
                team.color(color == Team.RED ? net.kyori.adventure.text.format.NamedTextColor.RED
                        : net.kyori.adventure.text.format.NamedTextColor.BLUE);
                team.setOption(org.bukkit.scoreboard.Team.Option.COLLISION_RULE,
                        org.bukkit.scoreboard.Team.OptionStatus.NEVER);
            }
            var names = new java.util.HashSet<String>();
            for (UUID id : audience) {
                if (arena.teamOf(id) == color) {
                    Player player = Bukkit.getPlayer(id);
                    if (player != null) {
                        names.add(player.getName());
                    }
                }
            }
            for (String name : team.getEntries()) {
                if (!names.remove(name)) {
                    team.removeEntry(name);
                }
            }
            names.forEach(team::addEntry);
        }
    }

    private static void addTeamNames(List<LiveSidebar.Line> lines, LuckyBedWarsArena arena,
                                     Team team, int score) {
        // roster() 还包含已淘汰的观众。名单只列出场上及等待复活的队员。
        List<String> names = new ArrayList<>();
        for (UUID id : arena.getPlayers()) {
            if (arena.teamOf(id) == team) {
                Player player = Bukkit.getPlayer(id);
                if (player != null && player.isOnline()) {
                    names.add(player.getName());
                }
            }
        }
        if (!names.isEmpty()) {
            String label = String.join(" ", names);
            if (label.length() > 20) {
                label = label.substring(0, 19) + "…";
            }
            lines.add(new LiveSidebar.Line(team.color() + label, score));
        }
    }

    private static String coloredName(LuckyBedWarsArena arena, Player player) {
        return coloredName(arena == null ? null : arena.teamOf(player), player.getName());
    }

    private static String coloredName(Team team, String name) {
        return (team == null ? "&f" : team.color()) + name;
    }

    private void restoreCollision(Player player) {
        Boolean collidable = previousCollision.remove(player.getUniqueId());
        if (collidable != null) {
            player.setCollidable(collidable);
        }
    }

    private String bedIcon(LuckyBedWarsArena arena, Team team) {
        return arena.isBedAlive(team) ? "&a❤" : "&c✖";
    }

    /**
     * LiveSidebar 把 Line.text 原样写成计分板条目，而它自己只给标题做了颜色转换，
     * 所以条目里的 & 代码必须在这里转成 §（和其它游戏里 {@code Chat.toLegacy(Chat.color(x))} 的写法一致），
     * 否则游戏里看到的就是字面 "&c红队"。MiniGameLib 是多游戏共用的，全局改会波及别人，只在本地处理。
     */
    private static List<LiveSidebar.Line> colorizeLines(List<LiveSidebar.Line> lines) {
        List<LiveSidebar.Line> colored = new ArrayList<>(lines.size());
        for (LiveSidebar.Line line : lines) {
            colored.add(new LiveSidebar.Line(Chat.toLegacy(Chat.color(line.text())), line.score()));
        }
        return colored;
    }

    /**
     * Paper 26.2 的计分板默认把 score 显示在条目右侧，幸运起床的侧边栏只想要文字，
     * 所以把本场地侧边栏（live_ 前缀的 objective）的分数格式设成 blank。
     */
    private void hideSidebarScores(List<UUID> audience) {
        for (UUID id : audience) {
            Player p = Bukkit.getPlayer(id);
            if (p == null || !p.isOnline()) {
                continue;
            }
            for (Objective objective : p.getScoreboard().getObjectives()) {
                if (objective.getDisplaySlot() == DisplaySlot.SIDEBAR
                        && objective.getName().startsWith("live_")) {
                    try {
                        objective.numberFormat(NumberFormat.blank());
                    } catch (LinkageError | RuntimeException ignored) {
                        // 非 Paper 服务端没有这个 API：保持默认显示，不影响其它功能
                    }
                }
            }
        }
    }

    private long nextLootSeconds(LuckyBedWarsArena arena) {
        return Math.max(0L, (arena.getNextLootAt() - System.currentTimeMillis() + 999L) / 1000L);
    }

    private String boardKey(LuckyBedWarsArena arena) {
        return STATS + ":" + arena.runtimeKey();
    }

    private void broadcast(LuckyBedWarsArena arena, String message) {
        for (UUID id : arena.roster()) {
            Player p = Bukkit.getPlayer(id);
            if (p != null && p.isOnline()) {
                Chat.send(p, message);
            }
        }
    }

    // ---------------------------------------------------------------- 事件入口

    public LuckyBedWarsArena arenaOf(Player player) {
        return player != null && PlayerSessions.sessionOf(player.getUniqueId()) instanceof LuckyBedWarsSession session
                ? session.arena() : null;
    }

    LuckyBedWarsArena runningArena(String roomOrMap) {
        if (roomOrMap != null) {
            LuckyBedWarsSession exact = sessions.get(roomOrMap.toLowerCase(Locale.ROOT));
            if (exact != null) {
                return exact.arena();
            }
        }
        LuckyBedWarsArena selected = null;
        for (LuckyBedWarsSession session : sessions.values()) {
            LuckyBedWarsArena arena = session.arena();
            if (roomOrMap == null || arena.getName().equalsIgnoreCase(roomOrMap)) {
                if (selected != null) {
                    return null;
                }
                selected = arena;
            }
        }
        return selected;
    }

    Collection<LuckyBedWarsArena> liveArenas() {
        return sessions.values().stream().map(LuckyBedWarsSession::arena).toList();
    }

    List<String> roomIds() {
        return liveArenas().stream().filter(arena -> arena.room() != null)
                .map(LuckyBedWarsArena::runtimeKey).toList();
    }

    private LuckyBedWarsArena arenaByWorld(World world) {
        if (world == null) {
            return null;
        }
        for (LuckyBedWarsSession session : sessions.values()) {
            if (world.getName().equals(session.arena().getWorldName())) {
                return session.arena();
            }
        }
        return null;
    }

    private void publishTestRegion(LuckyBedWarsArena arena) {
        Location center = arena.getCenter();
        World world = arena.world();
        Regions.box(STATS, arena.getName(), center.clone().add(-40, world.getMinHeight() - center.getY(), -42),
                center.clone().add(40, world.getMaxHeight() - center.getY(), 32));
    }

    public boolean isWaitingItem(Player player, ItemStack item, String key) {
        if (item == null || item.getType().isAir() || !item.hasItemMeta()) {
            return false;
        }
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return false;
        }
        return meta.getPersistentDataContainer().has(new NamespacedKey(plugin, key), PersistentDataType.STRING);
    }

    public void handleWaitingItem(Player player, ItemStack item) {
        if (isWaitingItem(player, item, "team-selector")) {
            LuckyBedWarsArena arena = arenaOf(player);
            if (arena == null || arena.getState() != LuckyBedWarsArena.State.WAITING) {
                return;
            }
            UUID id = player.getUniqueId();
            Team current = arena.teamPreferences().getOrDefault(id, arena.teamOf(id));
            Team choice = current == Team.RED ? Team.BLUE : Team.RED;
            arena.teamPreferences().remove(id);
            arena.teamPreferences().put(id, choice);
            assignWaitingTeams(arena);
            Team actual = arena.teamOf(id);
            player.getInventory().setItem(1, teamSelector(choice));
            Chat.send(player, actual == choice ? "&a你选择了 " + actual.colored()
                    : choice.colored() + " &7已有较多玩家，你被分到 " + actual.colored() + " &7以平衡队伍。");
            updateBoard(arena);
        } else if (isWaitingItem(player, item, "leave-bed")) {
            leave(player, true);
        } else if (isWaitingItem(player, item, "start-paper")
                && (player.isOp() || player.hasPermission("luckybedwars.admin"))) {
            LuckyBedWarsArena arena = arenaOf(player);
            if (arena != null) {
                startMatch(arena, true);
            }
        }
    }

    public void handleDamage(org.bukkit.event.entity.EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player victim)) {
            return;
        }
        LuckyBedWarsArena arena = arenaOf(victim);
        if (arena == null) {
            // 场地世界里但不在对局中（等待室/建场/观战）：不让任何人打到他们。
            if (arenaByWorld(victim.getWorld()) != null) {
                event.setCancelled(true);
            }
            return;
        }
        if (arena.getState() != LuckyBedWarsArena.State.RUNNING) {
            event.setCancelled(true);
            return;
        }
        if (!arena.contains(victim.getUniqueId()) || victim.getGameMode() == GameMode.SPECTATOR) {
            event.setCancelled(true);
            return;
        }
        Player damager = null;
        if (event.getDamager() instanceof Player p) {
            damager = p;
        } else if (event.getDamager() instanceof Projectile projectile
                && projectile.getShooter() instanceof Player p) {
            damager = p;
        }
        if (damager == null) {
            return;
        }
        if (arenaOf(damager) != arena) {
            if (arenaByWorld(damager.getWorld()) != null) {
                event.setCancelled(true);
            }
            return;
        }
        if (!arena.contains(damager.getUniqueId()) || damager.getGameMode() == GameMode.SPECTATOR) {
            event.setCancelled(true);
            return;
        }
        if (arena.teamOf(victim) == arena.teamOf(damager) && !friendlyFire) {
            event.setCancelled(true);
        } else if (!pvp) {
            event.setCancelled(true);
        }
    }

    // ---------------------------------------------------------------- 清理/世界

    /**
     * 把整块选区恢复成开局前基线。用于手动地图的开局和结束：
     * 被拆的床、玩家放的方块、箱子/末影箱里的物品、地上的掉落物都会复原。
     */
    private boolean resetArenaField(LuckyBedWarsArena arena) {
        World world = arena.world();
        if (world == null) {
            broadcast(arena, "&c场地世界未加载，无法重置场地。");
            return false;
        }
        File snapshotFile = LuckyBedWarsSnapshot.fileFor(plugin.getDataFolder(), arena.getName());
        if (arena.room() != null && !snapshotFile.isFile()) {
            arena.restoreBeds();
            return true;
        }
        LuckyBedWarsSnapshot snapshot = snapshotFor(arena);
        if (snapshot == null) {
            broadcast(arena, "&c场地快照不可用，已取消开局/重置。请用 &f/lbw save &c重新保存。");
            return false;
        }
        snapshot.restore(world);
        arena.placed().clear();
        arena.generated().clear();
        arena.bedBlocks().clear();
        // 快照里虽然也有床，但 bedBlocks 是运行时映射，必须按配置的床脚/朝向重建。
        arena.restoreBeds();
        clearDroppedLoot(arena);
        return true;
    }

    /** 优先用内存快照，其次读盘；都没有就按当前选区现场采一份并落盘。 */
    private LuckyBedWarsSnapshot snapshotFor(LuckyBedWarsArena arena) {
        LuckyBedWarsSnapshot cached = snapshots.get(arena.getName());
        if (cached != null) {
            return cached;
        }
        File file = LuckyBedWarsSnapshot.fileFor(plugin.getDataFolder(), arena.getName());
        if (file.isFile()) {
            try {
                LuckyBedWarsArena definition = arenas.get(arena.getName());
                String sourceWorld = definition == null ? arena.getWorldName() : definition.getWorldName();
                LuckyBedWarsSnapshot loaded = LuckyBedWarsSnapshot.load(file, arena, sourceWorld);
                snapshots.put(arena.getName(), loaded);
                return loaded;
            } catch (IOException | RuntimeException ex) {
                Failures.recordAndWarn("LuckyBedWars.读取快照/" + arena.getName(), ex);
                return null;
            }
        }
        try {
            LuckyBedWarsSnapshot captured = LuckyBedWarsSnapshot.capture(arena, maxSnapshotBlocks);
            captured.save(file);
            snapshots.put(arena.getName(), captured);
            plugin.getLogger().info("场地 " + arena.getName() + " 没有快照，已按当前选区生成基线："
                    + captured.boundsText() + "，" + captured.blockCount() + " 个方块");
            return captured;
        } catch (IOException ex) {
            Failures.recordAndWarn("LuckyBedWars.生成快照/" + arena.getName(), ex);
            return null;
        }
    }

    /** 建场保存/命令保存时强制重新采集快照（会覆盖旧基线）。 */
    public boolean captureSnapshot(CommandSender feedback, LuckyBedWarsArena arena) {
        if (arena == null) {
            if (feedback != null) {
                Chat.send(feedback, "&c没有这个场地。");
            }
            return false;
        }
        if (arena.isTestMap()) {
            if (feedback != null) {
                Chat.send(feedback, "&7测试图由插件每次重建，不需要快照。");
            }
            return false;
        }
        if (!arena.hasRegion()) {
            if (feedback != null) {
                Chat.send(feedback, "&c场地 &f" + arena.getName()
                        + " &c还没划选区：用 &f/lbw setup " + arena.getName()
                        + " &c里的选区工具左键/右键点两个角。");
            }
            return false;
        }
        // 对局/结算中不能重采基线，否则会把打了一半的场地当成“开局前”。
        if (arena.getState() != LuckyBedWarsArena.State.WAITING) {
            if (feedback != null) {
                Chat.send(feedback, "&c场地 &f" + arena.getName()
                        + " &c正在对局中，等结算回等待室后再保存快照。");
            }
            return false;
        }
        try {
            LuckyBedWarsSnapshot snapshot = LuckyBedWarsSnapshot.capture(arena, maxSnapshotBlocks);
            snapshot.save(LuckyBedWarsSnapshot.fileFor(plugin.getDataFolder(), arena.getName()));
            snapshots.put(arena.getName(), snapshot);
            if (feedback != null) {
                Chat.send(feedback, "&a已保存 &f" + arena.getName() + " &a的选区快照：&f"
                        + snapshot.blockCount() + " &a个方块、&f" + snapshot.containerCount()
                        + " &a个容器（" + snapshot.boundsText() + "）。");
            }
            return true;
        } catch (IOException ex) {
            if (feedback != null) {
                Chat.send(feedback, "&c保存 &f" + arena.getName() + " &c快照失败：" + ex.getMessage());
            }
            plugin.getLogger().warning("保存场地 " + arena.getName() + " 快照失败：" + ex.getMessage());
            return false;
        }
    }

    /** /lbw save：把所有已划选区的手动地图重新采集一份基线。 */
    public int saveSnapshots(CommandSender feedback) {
        int saved = 0;
        for (LuckyBedWarsArena arena : arenas.values()) {
            if (arena.isTestMap() || !arena.hasRegion()) {
                continue;
            }
            if (captureSnapshot(feedback, arena)) {
                saved++;
            }
        }
        return saved;
    }

    private void clearDroppedLoot(LuckyBedWarsArena arena) {
        World world = arena.world();
        BoundingBox box = arena.box();
        if (world == null || box == null) {
            return;
        }
        for (Entity entity : world.getNearbyEntities(box)) {
            // 除了掉落物/经验球，还要清掉对局里可能留下的投掷物、TNT、下落方块、船/矿车，
            // 以及刷怪蛋/繁殖/雪傀儡等产生的生物，否则“重置场地所有东西”会留下这些实体。
            // 玩家和盔甲架等装饰实体不碰。
            if (entity instanceof Item || entity instanceof ExperienceOrb
                    || entity instanceof Projectile
                    || entity instanceof org.bukkit.entity.TNTPrimed
                    || entity instanceof org.bukkit.entity.FallingBlock
                    || entity instanceof org.bukkit.entity.Boat
                    || entity instanceof org.bukkit.entity.Minecart
                    || entity instanceof org.bukkit.entity.Mob) {
                entity.remove();
            }
        }
    }

    /** 清掉测试图生成的所有方块/掉落物；等待室平台不在竞技盒里，保留。 */
    private void clearMap(LuckyBedWarsArena arena) {
        World world = arena.world();
        if (world == null) {
            return;
        }
        BoundingBox box = arena.box();
        if (box != null) {
            clearRegion(world, (int) Math.floor(box.getMinX()), (int) Math.floor(box.getMinY()),
                    (int) Math.floor(box.getMinZ()), (int) Math.ceil(box.getMaxX()),
                    (int) Math.ceil(box.getMaxY()), (int) Math.ceil(box.getMaxZ()));
            for (Entity entity : world.getNearbyEntities(box)) {
                if (!(entity instanceof Player)) {
                    entity.remove();
                }
            }
        }
        arena.generated().clear();
        arena.placed().clear();
        arena.bedBlocks().clear();
        arena.setDirty(false);
    }

    private void clearRegion(World world, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                for (int y = minY; y <= maxY; y++) {
                    Block block = world.getBlockAt(x, y, z);
                    if (!block.getType().isAir()) {
                        block.setType(Material.AIR, false);
                    }
                }
            }
        }
    }

    // ---------------------------------------------------------------- 测试图

    public void generateTestMap(LuckyBedWarsArena arena, World world, Location center) {
        if (arena.getState() != LuckyBedWarsArena.State.WAITING) {
            Chat.broadcast("&c场地 " + arena.getName() + " 正在对局，不能重新生成测试图。");
            return;
        }
        clearMap(arena);
        int cx = center.getBlockX();
        int cy = center.getBlockY();
        int cz = center.getBlockZ();

        arena.setCenter(new Location(world, cx + 0.5, cy, cz + 0.5, 0.0f, 0.0f));
        arena.setLobby(new Location(world, cx + 0.5, cy, cz - 30 + 0.5, 0.0f, 0.0f));
        arena.setSpawn(Team.RED, new Location(world, cx - 19 + 0.5, cy, cz + 0.5, -90.0f, 0.0f));
        arena.setSpawn(Team.BLUE, new Location(world, cx + 19 + 0.5, cy, cz + 0.5, 90.0f, 0.0f));
        arena.setTestMap(true);
        arena.setDirty(true);
        arena.setWorldName(world.getName());
        arena.resetMatchRuntime();

        // 等待室：在竞技盒外（z-30），保留到下一局
        clearRegion(world, cx - 5, cy - 2, cz - 36, cx + 5, cy + 4, cz - 24);
        for (int x = -4; x <= 4; x++) {
            for (int z = -4; z <= 4; z++) {
                setGen(arena, world, cx + x, cy - 1, cz - 30 + z, Material.SMOOTH_STONE);
            }
        }
        for (int[] corner : new int[][]{{-4, -4}, {4, -4}, {-4, 4}, {4, 4}}) {
            for (int y = 0; y < 3; y++) {
                setGen(arena, world, cx + corner[0], cy + y, cz - 30 + corner[1], Material.QUARTZ_BLOCK);
            }
        }

        // 竞技平台 65 x 45
        for (int x = -32; x <= 32; x++) {
            for (int z = -22; z <= 22; z++) {
                Material floor = (Math.abs(x) == 32 || Math.abs(z) == 22)
                        ? Material.SMOOTH_STONE : Material.STONE_BRICKS;
                setGen(arena, world, cx + x, cy - 1, cz + z, floor);
            }
        }

        // 两队基地：9x9 队色平台 + 5x5 出生台 + 四角柱
        for (Team team : Team.values()) {
            int bx = team == Team.RED ? cx - 24 : cx + 24;
            for (int dx = -4; dx <= 4; dx++) {
                for (int dz = -4; dz <= 4; dz++) {
                    setGen(arena, world, bx + dx, cy - 1, cz + dz, team.concrete());
                }
            }
            int spawnX = team == Team.RED ? cx - 19 : cx + 19;
            for (int dx = -2; dx <= 2; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    setGen(arena, world, spawnX + dx, cy - 1, cz + dz, team.concrete());
                }
            }
            for (int[] corner : new int[][]{{-4, -4}, {4, -4}, {-4, 4}, {4, 4}}) {
                for (int y = 0; y < 3; y++) {
                    setGen(arena, world, bx + corner[0], cy + y, cz + corner[1], team.wool());
                }
            }
            arena.placeBed(team, new Location(world, bx, cy, cz), BlockFace.SOUTH, true);
        }

        // 中央四根装饰柱 + 中心台
        for (int[] corner : new int[][]{{-12, -12}, {12, -12}, {-12, 12}, {12, 12}}) {
            for (int y = 0; y < 5; y++) {
                setGen(arena, world, cx + corner[0], cy + y, cz + corner[1], Material.STONE_BRICKS);
            }
        }
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                setGen(arena, world, cx + dx, cy - 1, cz + dz, Material.SMOOTH_STONE);
            }
        }

        applyWorldRules(world);
        arena.setDirty(true);
    }

    private void setGen(LuckyBedWarsArena arena, World world, int x, int y, int z, Material material) {
        Block block = world.getBlockAt(x, y, z);
        if (block.getType() != material) {
            block.setType(material, false);
        }
        arena.trackGenerated(block);
    }

    private void applyWorldRules(World world) {
        if (world == null) {
            return;
        }
        world.setGameRule(GameRule.KEEP_INVENTORY, false);
        world.setGameRule(GameRule.DO_MOB_SPAWNING, false);
        world.setGameRule(GameRule.MOB_GRIEFING, false);
        world.setGameRule(GameRule.DO_FIRE_TICK, false);
        world.setGameRule(GameRule.ANNOUNCE_ADVANCEMENTS, false);
        world.setGameRule(GameRule.DO_IMMEDIATE_RESPAWN, false);
        world.setDifficulty(Difficulty.NORMAL);
        world.setPVP(true);
        world.setTime(6000L);
        world.setStorm(false);
        world.setThundering(false);
    }

    // ---------------------------------------------------------------- 玩家状态

    /**
     * 末影箱单局保存：进局前把内容按槽位备份到内存，然后清空。
     * 已有备份时不覆盖，保证中途重进/异常流程也不会把“进局前内容”弄丢。
     */
    private void backupEnderChest(Player player) {
        if (player == null || !player.isOnline()) {
            return;
        }
        UUID id = player.getUniqueId();
        if (enderChestBackups.containsKey(id)) {
            player.getEnderChest().clear();
            return;
        }
        Inventory inventory = player.getEnderChest();
        Map<Integer, ItemStack> saved = new HashMap<>();
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            ItemStack item = inventory.getItem(slot);
            if (item != null && !item.getType().isAir()) {
                saved.put(slot, item.clone());
            }
        }
        enderChestBackups.put(id, saved);
        inventory.clear();
    }

    /**
     * 清空本局末影箱并还原进局前内容。
     * 只有确实备份过才动末影箱：等待室退出、关服时不能把没参加对局的玩家末影箱清空。
     */
    private void restoreEnderChest(Player player) {
        if (player == null) {
            return;
        }
        UUID id = player.getUniqueId();
        Map<Integer, ItemStack> saved = enderChestBackups.get(id);
        if (saved == null) {
            return;
        }
        Inventory inventory = player.getEnderChest();
        inventory.clear();
        for (Map.Entry<Integer, ItemStack> entry : saved.entrySet()) {
            int slot = entry.getKey();
            if (slot >= 0 && slot < inventory.getSize()) {
                inventory.setItem(slot, entry.getValue().clone());
            }
        }
        enderChestBackups.remove(id);
    }

    public void resetPlayer(Player player) {
        if (player == null || !player.isOnline()) {
            return;
        }
        player.getInventory().clear();
        player.getInventory().setArmorContents(null);
        player.getInventory().setItemInOffHand(null);
        player.setItemOnCursor(null);
        player.closeInventory();
        player.setGameMode(GameMode.SURVIVAL);
        if (!player.isDead()) {
            player.setHealth(20.0);
        }
        player.setFoodLevel(20);
        player.setSaturation(5.0f);
        player.setFireTicks(0);
        player.setFallDistance(0.0f);
        player.setExp(0.0f);
        player.setLevel(0);
        player.setAllowFlight(false);
        player.setFlying(false);
        player.setInvulnerable(false);
        player.setWalkSpeed(0.2f);
        for (org.bukkit.potion.PotionEffect effect : new ArrayList<>(player.getActivePotionEffects())) {
            player.removePotionEffect(effect.getType());
        }
    }

    private void dropEverything(Player player) {
        List<ItemStack> items = new ArrayList<>();
        // getContents() 在玩家背包上返回 41 格（主背包 + 护甲 + 副手），所以这里只取 0..35，
        // 护甲和副手单独取，否则会重复掉落。
        for (int slot = 0; slot < 36; slot++) {
            ItemStack item = player.getInventory().getItem(slot);
            if (item != null && !item.getType().isAir()) {
                items.add(item.clone());
            }
        }
        for (ItemStack item : player.getInventory().getArmorContents()) {
            if (item != null && !item.getType().isAir()) {
                items.add(item.clone());
            }
        }
        ItemStack offhand = player.getInventory().getItemInOffHand();
        if (offhand != null && !offhand.getType().isAir()) {
            items.add(offhand.clone());
        }
        ItemStack cursor = player.getItemOnCursor();
        if (cursor != null && !cursor.getType().isAir()) {
            items.add(cursor.clone());
            player.setItemOnCursor(null);
        }
        player.getInventory().clear();
        player.getInventory().setArmorContents(null);
        player.getInventory().setItemInOffHand(null);
        for (ItemStack item : items) {
            player.getWorld().dropItemNaturally(player.getLocation(), item);
        }
    }

    private void giveWaitingItems(Player player) {
        player.getInventory().clear();
        ItemStack leave = new ItemStack(Material.RED_BED);
        ItemMeta leaveMeta = leave.getItemMeta();
        if (leaveMeta != null) {
            leaveMeta.displayName(Chat.noItalic(Chat.color("&c离开游戏 &7(右键)")));
            leaveMeta.lore(List.of(Chat.color("&7回到主城大厅")));
            leaveMeta.getPersistentDataContainer().set(new NamespacedKey(plugin, "leave-bed"),
                    PersistentDataType.STRING, "1");
            leave.setItemMeta(leaveMeta);
        }
        player.getInventory().setItem(8, leave);
        LuckyBedWarsArena arena = arenaOf(player);
        if (arena != null) {
            player.getInventory().setItem(1, teamSelector(
                    arena.teamPreferences().getOrDefault(player.getUniqueId(), arena.teamOf(player))));
        }
        if (player.isOp() || player.hasPermission("luckybedwars.admin")) {
            ItemStack start = new ItemStack(Material.PAPER);
            ItemMeta startMeta = start.getItemMeta();
            if (startMeta != null) {
                startMeta.displayName(Chat.noItalic(Chat.color("&a开始游戏 &7(右键)")));
                startMeta.lore(List.of(Chat.color("&7OP 立即开始本局")));
                startMeta.getPersistentDataContainer().set(new NamespacedKey(plugin, "start-paper"),
                        PersistentDataType.STRING, "1");
                start.setItemMeta(startMeta);
            }
            player.getInventory().setItem(0, start);
        }
    }

    /**
     * 把玩家从对局送回主城。
     * <p>
     * 必须走 {@link HubAPI#teleportToLobby(Player)} 而不是直接 {@code teleport(getLobby())}：
     * HubCore 在这条路径里清游戏状态、给主城菜单道具（否则清完背包回大厅就是空手，用户反馈的
     * “没有主城道具”）、重置模式/血量/饱食度并清药水。死亡的玩家先 {@code respawn()} 再下一 tick
     * 传送，避免血量 0 + 死亡界面时 HubCore 的 {@code setHealth(20)} 让重生键卡死（LuckyPillar 踩过的坑）。
     */
    private void sendHome(Player player) {
        if (player == null || !player.isOnline()) {
            return;
        }
        UUID id = player.getUniqueId();
        HubAPI.clearGame(id);
        HubAPI.setTabNameColor(id, null);
        if (player.isDead() || player.getHealth() <= 0.0) {
            player.spigot().respawn();
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (player.isOnline()) {
                    finishSendHome(player);
                }
            });
            return;
        }
        finishSendHome(player);
    }

    /** 真正送回大厅：清对局残留（背包/状态/右侧计分栏/BossBar）后再交给 HubCore 发主城道具。 */
    private void finishSendHome(Player player) {
        UUID id = player.getUniqueId();
        if (!returningHome.add(id)) {
            return;
        }
        try {
            resetPlayer(player);
            restoreLobbyScoreboard(player);
            boolean hubReady = HubAPI.isReady();
            if (hubReady && HubAPI.getLobby() != null) {
                HubAPI.teleportToLobby(player);
            } else {
                teleportHome(player);
                if (hubReady) {
                    // 主城坐标没配置时 HubCore 的 teleportToLobby 不会传人，但道具仍然要发。
                    HubAPI.giveMenuItem(player);
                }
            }
        } finally {
            returningHome.remove(id);
        }
    }

    /** 退出对局时把右侧计分栏换回主城计分板，避免对局计分栏被带进大厅。 */
    private void restoreLobbyScoreboard(Player player) {
        try {
            if (Bukkit.getScoreboardManager() != null) {
                player.setScoreboard(Bukkit.getScoreboardManager().getMainScoreboard());
            }
        } catch (RuntimeException ex) {
            Failures.recordAndWarn("LuckyBedWars.还原大厅计分板", ex);
        }
    }

    private void teleportHome(Player player) {
        Location home = HubAPI.getLobby();
        if (home != null) {
            player.teleport(home);
        } else if (!Bukkit.getWorlds().isEmpty()) {
            player.teleport(Bukkit.getWorlds().get(0).getSpawnLocation());
        }
    }

    private void cancelRespawn(LuckyBedWarsArena arena, UUID id) {
        BukkitTask task = arena.getRespawnTasks().remove(id);
        if (task != null) {
            task.cancel();
        }
    }

    private List<UUID> onlinePlayers(Collection<UUID> ids) {
        List<UUID> out = new ArrayList<>();
        for (UUID id : ids) {
            Player p = Bukkit.getPlayer(id);
            if (p != null && p.isOnline()) {
                out.add(id);
            }
        }
        return out;
    }

    private ItemStack teamSelector(Team choice) {
        ItemStack item = new ItemStack(choice == null ? Material.WHITE_WOOL : choice.wool());
        ItemMeta meta = item.getItemMeta();
        meta.displayName(Chat.noItalic(Chat.color("&e选择队伍 &7(右键)")));
        meta.lore(List.of(Chat.color(choice == null ? "&7分队：自动" : "&7当前选择：" + choice.colored())));
        meta.getPersistentDataContainer().set(new NamespacedKey(plugin, "team-selector"),
                PersistentDataType.STRING, "1");
        item.setItemMeta(meta);
        return item;
    }

    private void assignWaitingTeams(LuckyBedWarsArena arena) {
        arena.teams().clear();
        int limit = (arena.getPlayers().size() + 1) / 2;
        for (var entry : arena.teamPreferences().entrySet()) {
            UUID id = entry.getKey();
            if (!arena.contains(id)) {
                continue;
            }
            Team preferred = entry.getValue();
            Team other = preferred == Team.RED ? Team.BLUE : Team.RED;
            arena.setTeam(id, arena.teamCount(preferred) < limit ? preferred : other);
        }
        for (UUID id : arena.getPlayers()) {
            if (arena.teamOf(id) == null) {
                arena.setTeam(id, balanceTeam(arena));
            }
            HubAPI.setTabNameColor(id, String.valueOf(arena.teamOf(id).colorChar()));
        }
    }

    private Team balanceTeam(LuckyBedWarsArena arena) {
        int red = arena.teamCount(Team.RED);
        int blue = arena.teamCount(Team.BLUE);
        if (red < blue) {
            return Team.RED;
        }
        if (blue < red) {
            return Team.BLUE;
        }
        return (red + blue) % 2 == 0 ? Team.RED : Team.BLUE;
    }

    // ---------------------------------------------------------------- 建场/命令辅助

    public boolean enterSetup(Player player, LuckyBedWarsArena arena) {
        if (arena == null) {
            Chat.send(player, "&c没有这个场地。");
            return false;
        }
        if (PlayerSessions.sessionOf(player.getUniqueId()) != null) {
            Chat.send(player, "&c请先退出当前对局。");
            return false;
        }
        World world = arena.world();
        if (world == null) {
            Chat.send(player, "&c场地世界 &f" + arena.getWorldName() + " &c未加载。先让 GameWorlds 加载它。");
            return false;
        }
        if (arena.getState() != LuckyBedWarsArena.State.WAITING) {
            Chat.send(player, "&c对局进行中，不能建场。");
            return false;
        }
        if (player.getWorld() != world) {
            Chat.send(player, "&e已把你传送到场地世界 &f" + world.getName() + "&e。");
            Location lobby = arena.getLobby();
            Location target = lobby != null && world.equals(lobby.getWorld())
                    ? lobby
                    : world.getSpawnLocation();
            player.teleport(target);
        }
        List<SetupMode.Tool> tools = List.of(
                SetupMode.Tool.right(Material.PAPER, "lobby", "&a等待室点", "&7站在等待室位置右键"),
                SetupMode.Tool.right(Material.RED_WOOL, "spawn-red", "&c红队出生点", "&7站好位置右键"),
                SetupMode.Tool.right(Material.BLUE_WOOL, "spawn-blue", "&9蓝队出生点", "&7站好位置右键"),
                SetupMode.Tool.right(Material.RED_BED, "bed-red", "&c红队床", "&7右键一张床（自动识别床头/床尾）"),
                SetupMode.Tool.right(Material.BLUE_BED, "bed-blue", "&9蓝队床", "&7右键一张床（自动识别床头/床尾）"),
                SetupMode.Tool.both(Material.GOLDEN_SHOVEL, "region", "&e场地选区",
                        "&7左键=第一个角，右键=对角（决定重置/保护范围）"),
                SetupMode.Tool.right(Material.EMERALD, "save", "&a保存", "&7右键保存全部场地并采集快照"),
                SetupMode.Tool.right(Material.BARRIER, "exit", "&7退出建场", "&7右键退出并还原背包")
        );
        boolean entered = setup.enter(player, arena.getName(), tools, new SetupMode.Handler() {
            @Override
            public void onTool(Player p, String arenaName, String toolId, Action action, Block clicked) {
                LuckyBedWarsArena a = arena(arenaName);
                if (a == null) {
                    return;
                }
                switch (toolId) {
                    case "lobby" -> {
                        a.setLobby(p.getLocation());
                        Chat.send(p, "&a等待室点已设置。");
                    }
                    case "spawn-red" -> {
                        a.setSpawn(Team.RED, p.getLocation());
                        Chat.send(p, "&c红队出生点已设置。");
                    }
                    case "spawn-blue" -> {
                        a.setSpawn(Team.BLUE, p.getLocation());
                        Chat.send(p, "&9蓝队出生点已设置。");
                    }
                    case "bed-red" -> {
                        if (a.captureBed(Team.RED, clicked)) {
                            Chat.send(p, "&c红队床已登记。");
                        } else {
                            Chat.send(p, "&c请右键一张完整的床。");
                        }
                    }
                    case "bed-blue" -> {
                        if (a.captureBed(Team.BLUE, clicked)) {
                            Chat.send(p, "&9蓝队床已登记。");
                        } else {
                            Chat.send(p, "&c请右键一张完整的床。");
                        }
                    }
                    case "region" -> {
                        if (clicked == null) {
                            Chat.send(p, "&c选区工具要对着方块点击。");
                            break;
                        }
                        boolean left = action == Action.LEFT_CLICK_BLOCK || action == Action.LEFT_CLICK_AIR;
                        boolean ok = left
                                ? a.setRegionPos1(clicked.getLocation())
                                : a.setRegionPos2(clicked.getLocation());
                        if (!ok) {
                            Chat.send(p, "&c选区角必须在场地世界 &f" + a.getWorldName() + "&c。");
                            break;
                        }
                        snapshots.remove(a.getName());
                        if (a.hasRegion()) {
                            long volume = a.regionVolume();
                            Chat.send(p, "&a选区：&f" + a.regionMinX() + "," + a.regionMinY() + ","
                                    + a.regionMinZ() + " &7~ &f" + a.regionMaxX() + ","
                                    + a.regionMaxY() + "," + a.regionMaxZ()
                                    + " &7（体积 &f" + volume + "&7）");
                            if (maxSnapshotBlocks > 0 && volume > maxSnapshotBlocks) {
                                Chat.send(p, "&c选区超过 max-snapshot-blocks=" + maxSnapshotBlocks
                                        + "，快照会被拒绝；请缩小范围或调高配置。");
                            }
                            Chat.send(p, "&e选区已改变：记得右键 &a保存 &e重新采集基线快照。");
                        } else {
                            Chat.send(p, "&a已记录选区角" + (left ? "1" : "2") + "，再点另一个角。");
                        }
                    }
                    default -> {
                    }
                }
                saveAll();
                reportArena(a);
                updateBoard(a);
            }

            @Override
            public void onSave(Player p, String arenaName) {
                LuckyBedWarsArena a = arena(arenaName);
                if (a != null) {
                    captureSnapshot(p, a);
                }
                saveAll();
                Chat.send(p, "&a场地 &f" + arenaName + " &a已保存。");
            }
        });
        if (!entered) {
            Chat.send(player, "&c你已经在建场模式里了。");
            return false;
        }
        Chat.send(player, "&6建场模式：&7用快捷栏工具设置等待室、红蓝出生点、红蓝床，"
                + "用 &e选区工具 &7左键/右键点两个角划场地，最后 &a保存&7。");
        return true;
    }

    public void testMap(CommandSender sender, Player player, String name) {
        String arenaName = name == null || name.isBlank() ? "test" : name;
        World world = worldForTestMap();
        if (world == null) {
            Chat.send(sender, "&c测试图世界 &f" + plugin.getConfig().getString("testmap.world", "world_lbw")
                    + " &c未加载。请先在 GameWorlds/config.yml 注册该世界并重启，见 README。");
            return;
        }
        LuckyBedWarsArena arena = arena(arenaName);
        if (arena == null) {
            if (!createArena(arenaName, world.getName(), player)) {
                return;
            }
            arena = arena(arenaName);
        }
        if (arena == null) {
            return;
        }
        if (arenaByWorld(world) != null || sessions.values().stream()
                .anyMatch(session -> session.arena().getName().equalsIgnoreCase(arenaName))) {
            Chat.send(sender, "&c这个测试图世界或场地正在使用，请先停局。");
            return;
        }
        int x = plugin.getConfig().getInt("testmap.x", 0);
        int y = plugin.getConfig().getInt("testmap.y", 80);
        int z = plugin.getConfig().getInt("testmap.z", 0);
        generateTestMap(arena, world, new Location(world, x, y, z));
        saveAll();
        for (UUID id : new ArrayList<>(arena.getPlayers())) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) {
                p.teleport(arena.getLobby());
            }
        }
        if (player != null) {
            player.teleport(arena.getLobby());
        }
        Chat.send(sender, "&a测试图已生成：&f" + arenaName + "&a（世界 " + world.getName() + "）。");
        Chat.send(sender, "&7加入：&f/lbw join " + arenaName + " &7，开始：&f/lbw start " + arenaName);
        updateBoard(arena);
    }

    private World worldForTestMap() {
        String name = plugin.getConfig().getString("testmap.world",
                plugin.getConfig().getString("default-world", "world_lbw"));
        return name == null ? null : Bukkit.getWorld(name);
    }

    public boolean setPoint(Player player, String arenaName, String what, Team team) {
        LuckyBedWarsArena arena = arena(arenaName);
        if (arena == null) {
            Chat.send(player, "&c没有这个场地。");
            return false;
        }
        String arenaWorld = arena.getWorldName();
        if (arenaWorld != null && player.getWorld() != null
                && !player.getWorld().getName().equals(arenaWorld)) {
            String label = switch (what) {
                case "lobby" -> "等待室";
                case "spawn" -> "出生点";
                case "bed" -> "床";
                default -> what;
            };
            Chat.send(player, "&c" + label + "必须设在场地世界 &f" + arenaWorld
                    + "&c，你现在在 &f" + player.getWorld().getName() + "&c。");
            return false;
        }
        switch (what) {
            case "lobby" -> arena.setLobby(player.getLocation());
            case "spawn" -> {
                if (team == null) {
                    Chat.send(player, "&c用法：/lbw setspawn <场地> <red|blue>");
                    return false;
                }
                arena.setSpawn(team, player.getLocation());
            }
            case "bed" -> {
                if (team == null) {
                    Chat.send(player, "&c用法：/lbw setbed <场地> <red|blue>");
                    return false;
                }
                Block target = player.getTargetBlockExact(6);
                if (target == null || !arena.captureBed(team, target)) {
                    Chat.send(player, "&c请对准一张完整的床。");
                    return false;
                }
            }
            default -> {
                return false;
            }
        }
        saveAll();
        reportArena(arena);
        updateBoard(arena);
        Chat.send(player, "&a已设置 " + what + (team == null ? "" : " &f" + team.label()) + "&a。");
        return true;
    }

    public String statsLine(Player player) {
        UUID id = player.getUniqueId();
        return coloredName(arenaOf(player), player) + " &7起床战争：&f胜 " + data.getInt("wins." + id, 0)
                + " &7/ &f场 " + data.getInt("games." + id, 0)
                + " &7/ &f击杀 " + data.getInt("kills." + id, 0)
                + " &7/ &f拆床 " + data.getInt("beds." + id, 0);
    }

    public List<String> arenaNames() {
        return new ArrayList<>(arenas.keySet());
    }
}
