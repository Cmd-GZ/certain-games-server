package com.superniuma.game;

import com.hub.api.GameState;
import com.hub.api.HubAPI;
import com.hub.room.RoomContext;
import com.hub.room.RoomManager.Room;
import com.hub.session.EndReason;
import com.hub.util.Chat;
import com.superniuma.Msg;
import com.superniuma.SuperNiumaPlugin;
import com.superniuma.arena.Arena;
import com.superniuma.mechanism.MechanismChoice;
import com.superniuma.mechanism.MechanismDef;
import com.superniuma.mechanism.MechanismInstance;
import com.superniuma.mechanism.MechanismManager;
import com.superniuma.mechanism.PlacementSession;
import com.superniuma.menu.SelectMechanismMenu;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.util.RayTraceResult;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

/** 一个房间：选机关 -> 摆机关 -> 跑酷 -> 记分。 */
public final class GameRoom {

    public enum Phase {
        WAITING, SELECTING, PLACING, OBSERVING, STARTING, RUNNING, SCORING, ENDED
    }

    public static final String GAME_KEY = "superniuma";
    public static final String GAME_NAME = "超级牛马";

    private final SuperNiumaPlugin plugin;
    private final String id;
    private final Room instance;
    private final SuperNiumaSession gameSession;
    private final Arena arena;
    private final GameMode mode;
    private final int teamCount;
    private final int winScore;
    private final int maxRounds;
    private final int maxPlayers;

    private final List<Participant> participants = new ArrayList<>();
    private final Map<Integer, TeamState> teams = new LinkedHashMap<>();
    private final List<MechanismInstance> mechanisms = new ArrayList<>();
    private final Map<UUID, PlacementSession> sessions = new LinkedHashMap<>();
    private final List<MechanismChoice> selectionPool = new ArrayList<>();
    private final Map<String, Integer> selectionSlots = new LinkedHashMap<>();
    private final Map<String, UUID> optionOwners = new HashMap<>();
    private final Map<String, List<ScoreNote>> scoreNotes = new LinkedHashMap<>();
    private final Map<String, Integer> roundsMissed = new HashMap<>();

    private record ScoreNote(String reason, double points) {
    }
    private final Random random = new Random();

    private final Map<UUID, ItemStack[]> savedInventory = new HashMap<>();
    private final Map<UUID, ItemStack[]> savedArmor = new HashMap<>();
    private final Map<UUID, org.bukkit.GameMode> savedModes = new HashMap<>();
    private final Map<UUID, Double> savedReach = new HashMap<>();
    private final Map<UUID, Scoreboard> savedBoards = new HashMap<>();
    private final Map<UUID, Integer> dropCounts = new HashMap<>();
    private final Map<UUID, Long> lastDropMillis = new HashMap<>();
    /** 对局中途回大厅的玩家：保留原 Participant，重新进房时沿用队伍、分数和机关选择。 */
    private final Map<UUID, Participant> awayParticipants = new HashMap<>();

    private Scoreboard scoreboard;
    private Team noCollision;
    private BossBar bossBar;
    private Phase bossBarPhase;
    private int bossBarTotalTicks = -1;
    private int bossBarLastSeconds = -1;
    /** 已经挂到 boss 血条上的主城观战者（离开场地/退出观战时摘掉）。 */
    private final Set<UUID> bossBarSpectators = new HashSet<>();

    private Phase phase = Phase.WAITING;
    private int phaseTicks;
    private int autoCloseTicks = -1;
    private int emptyTicks;
    private int runCountdownTicks;
    private int round;
    private RoundData roundData = new RoundData();
    private double lastClearRate = 1.0;
    private UUID host;
    private long lastTeleportNanos;

    GameRoom(SuperNiumaPlugin plugin, String id, Room instance, Arena arena, GameMode mode,
             int teamCount, int winScore, int maxRounds, int maxPlayers, Player host) {
        this.plugin = plugin;
        this.id = id;
        this.instance = instance;
        this.arena = arena;
        this.mode = mode;
        this.teamCount = Math.max(1, Math.min(4, teamCount));
        this.winScore = winScore;
        this.maxRounds = maxRounds;
        this.maxPlayers = maxPlayers;
        this.host = host.getUniqueId();
        if (mode == GameMode.TEAM) {
            for (TeamState team : TeamState.palette(this.teamCount)) {
                teams.put(team.id(), team);
            }
        }
        gameSession = new SuperNiumaSession(plugin, this, instance.roomId);
    }

    SuperNiumaSession gameSession() {
        return gameSession;
    }

    long lastTeleportNanos() {
        return lastTeleportNanos;
    }

    void beginTicking() {
        gameSession.beginTicking(this::tick);
    }

    // ---------- 基本信息 ----------

    public String id() {
        return id;
    }

    public Arena arena() {
        return arena;
    }

    public GameMode mode() {
        return mode;
    }

    public int winScore() {
        return winScore;
    }

    public int maxRounds() {
        return maxRounds;
    }

    public int maxPlayers() {
        return maxPlayers;
    }

    public Phase phase() {
        return phase;
    }

    public boolean isRunning() {
        return phase == Phase.RUNNING;
    }

    /** 起点保护半径（格），保护范围是以起点为中心的 (2r+1) 立方体。 */
    public int spawnProtectionRadius() {
        return Math.max(0, plugin.getConfig().getInt("protection.spawn-radius", 2));
    }

    /** 位置是否在起点保护区内：这里不能摆机关，箭矢进入会被清除。 */
    public boolean inSpawnProtection(Location loc) {
        return arena.inSpawnProtection(loc, spawnProtectionRadius());
    }

    public int round() {
        return round;
    }

    public UUID host() {
        return host;
    }

    public int size() {
        return participants.size();
    }

    public List<Participant> participants() {
        return participants;
    }

    public List<MechanismInstance> mechanisms() {
        return mechanisms;
    }

    public Map<Integer, TeamState> teams() {
        return teams;
    }

    public List<MechanismChoice> selectionPool() {
        return selectionPool;
    }

    /** 本回合所有玩家共用的机关槽位（optionId -> 箱子槽位）。 */
    public Map<String, Integer> selectionSlots() {
        return selectionSlots;
    }

    public UUID optionOwner(String optionId) {
        return optionOwners.get(optionId);
    }

    public Participant participant(Player player) {
        return participant(player.getUniqueId());
    }

    public Participant participant(UUID uuid) {
        for (Participant participant : participants) {
            if (participant.uuid().equals(uuid)) {
                return participant;
            }
        }
        return null;
    }

    public List<Player> onlinePlayers() {
        List<Player> out = new ArrayList<>();
        for (Participant participant : participants) {
            Player player = Bukkit.getPlayer(participant.uuid());
            if (player != null) {
                out.add(player);
            }
        }
        return out;
    }

    /** 还在跑酷、可以触发机关判定的玩家。 */
    public List<Player> activePlayers() {
        List<Player> out = new ArrayList<>();
        for (Participant participant : participants) {
            if (participant.finished() || participant.failed()) {
                continue;
            }
            Player player = Bukkit.getPlayer(participant.uuid());
            if (player != null && player.getGameMode() != org.bukkit.GameMode.SPECTATOR) {
                out.add(player);
            }
        }
        return out;
    }

    public Material woolFor(UUID uuid) {
        if (mode == GameMode.TEAM) {
            Participant participant = participant(uuid);
            if (participant != null) {
                TeamState team = teams.get(participant.teamId());
                if (team != null) {
                    return team.wool();
                }
            }
        }
        return Material.WHITE_WOOL;
    }

    // ---------- 加入 / 离开 ----------

    boolean addParticipant(Player player) {
        Participant existing = participant(player);
        if (phase == Phase.ENDED || (existing == null && participants.size() >= maxPlayers)) {
            return false;
        }
        if (gameSession.has(player.getUniqueId())) {
            return true;
        }
        if (!gameSession.join(player)) {
            return false;
        }
        RoomContext.bindPlayer(player.getUniqueId(), instance);
        if (existing != null) {
            return rejoin(player, existing);
        }
        Participant participant = awayParticipants.remove(player.getUniqueId());
        if (participant != null) {
            // 中途回大厅后重新进房：沿用原来的队伍和累计分数。
            participants.add(participant);
        } else {
            participant = new Participant(player.getUniqueId(), player.getName());
            participant.setTeamId(assignTeam());
            participants.add(participant);
        }
        if (mode == GameMode.TEAM) {
            TeamState team = teams.get(participant.teamId());
            if (team != null) {
                team.members().add(player.getUniqueId());
            }
        }
        saveInventory(player);
        setupCollisionBoard(player);
        HubAPI.setGame(player.getUniqueId(), GAME_NAME);
        HubAPI.announceJoin(plugin.getName(), player.getName(), arena.getName());
        updateArenaStatus();
        enterCurrentPhase(player, participant);
        broadcast(phase == Phase.WAITING
                ? "&a" + player.getName() + " 加入了房间（" + participants.size() + "/" + maxPlayers + "）。"
                : "&a" + player.getName() + " 中途加入了游戏（" + participants.size() + "/" + maxPlayers + "）。");
        return true;
    }

    /** 断线重连：沿用原来的分数和回合状态，直接回到当前环节。 */
    private boolean rejoin(Player player, Participant participant) {
        saveInventory(player);
        setupCollisionBoard(player);
        HubAPI.setGame(player.getUniqueId(), GAME_NAME);
        updateArenaStatus();
        enterCurrentPhase(player, participant);
        broadcast(phase == Phase.WAITING
                ? "&a" + player.getName() + " 回到了房间。"
                : "&a" + player.getName() + " 重新连接，回到了游戏中。");
        return true;
    }

    /** 根据当前环节把玩家放到该在的位置、换上该拿的道具。 */
    private void enterCurrentPhase(Player player, Participant participant) {
        player.setCanPickupItems(false);
        if (phase != Phase.WAITING) {
            HubAPI.setPlaying(player.getUniqueId(), GAME_NAME);
            applyTabColor(player, participant);
        }
        switch (phase) {
            case WAITING -> {
                lastTeleportNanos = 0L;
                if (arena.getSpawn() != null) {
                    long tp0 = System.nanoTime();
                    player.teleport(arena.getSpawn());
                    lastTeleportNanos = Math.max(0L, System.nanoTime() - tp0);
                }
                player.setGameMode(org.bukkit.GameMode.ADVENTURE);
                giveWaitItems(player);
            }
            case SELECTING -> {
                if (arena.getSpawn() != null) {
                    player.teleport(arena.getSpawn());
                }
                player.setGameMode(org.bukkit.GameMode.ADVENTURE);
                player.setAllowFlight(false);
                player.setFlying(false);
                clearGameInventory(player);
                if (participant.choice() == null) {
                    SelectMechanismMenu.open(plugin, this, player);
                }
            }
            case PLACING -> {
                if (arena.getSpawn() != null) {
                    player.teleport(arena.getSpawn());
                }
                PlacementSession previous = sessions.remove(player.getUniqueId());
                if (previous != null) {
                    plugin.mechanismManager().clearPreview(previous);
                }
                if (participant.choice() == null || participant.placed()) {
                    player.setGameMode(org.bukkit.GameMode.SPECTATOR);
                } else {
                    player.setGameMode(org.bukkit.GameMode.SURVIVAL);
                    player.setAllowFlight(true);
                    player.setFlying(true);
                    enableReach(player);
                    givePlacementItems(player, participant.choice());
                    int startDistance = plugin.getConfig().getInt("placement.start-distance", 3);
                    sessions.put(player.getUniqueId(),
                            new PlacementSession(player, participant.choice(), startDistance));
                }
            }
            case OBSERVING -> {
                if (arena.getStart() != null) {
                    player.teleport(arena.getStart());
                }
                player.setGameMode(org.bukkit.GameMode.SPECTATOR);
            }
            case STARTING -> {
                restoreRoundResult(player, participant);
                enterRun(player);
                if (participant.failed()) {
                    player.setGameMode(org.bukkit.GameMode.SPECTATOR);
                }
            }
            case RUNNING -> {
                restoreRoundResult(player, participant);
                enterRun(player);
                if (participant.finished() || participant.failed()) {
                    player.setGameMode(org.bukkit.GameMode.SPECTATOR);
                }
            }
            case SCORING -> {
                if (arena.getSpawn() != null) {
                    player.teleport(arena.getSpawn());
                }
                player.setGameMode(org.bukkit.GameMode.SPECTATOR);
            }
            default -> {
            }
        }
    }

    /**
     * 重新进入本回合时按回合记录恢复已过关/已失败状态，
     * 避免失败的人回大厅再进图重新跑一遍、过关的人重复计入名次。
     */
    private void restoreRoundResult(Player player, Participant participant) {
        UUID uuid = player.getUniqueId();
        if (roundData.finishOrder().contains(uuid)) {
            participant.setFinished(true);
            participant.setFinishOrder(roundData.finishOrder().indexOf(uuid) + 1);
            Long finishTime = roundData.finishTimes().get(uuid);
            participant.setFinishTime(finishTime != null ? finishTime : System.currentTimeMillis());
            Msg.send(player, "&e本回合你已经到达终点，重新进入只能观战。");
        } else if (roundData.failed().contains(uuid)) {
            participant.setFailed(true);
            Msg.send(player, "&c本回合你已经结束，重新进入只能观战。");
        }
    }

    private void enterRun(Player player) {
        if (arena.getStart() != null) {
            player.teleport(arena.getStart());
        }
        player.setGameMode(org.bukkit.GameMode.ADVENTURE);
        player.setAllowFlight(false);
        player.setFlying(false);
        restoreReach(player);
        clearGameInventory(player);
        player.setFireTicks(0);
    }

    private void applyTabColor(Player player, Participant participant) {
        if (mode != GameMode.TEAM) {
            return;
        }
        TeamState team = teams.get(participant.teamId());
        if (team != null) {
            HubAPI.setTabNameColor(player.getUniqueId(), String.valueOf(team.color().getChar()));
        }
    }

    /**
     * 玩家掉线。对局中保留席位等重连（不判失败、不扣分），等待室直接移出。
     *
     * @return 是否保留了席位
     */
    public boolean handleQuit(Player player) {
        Participant participant = participant(player);
        if (participant == null) {
            return false;
        }
        if (phase == Phase.WAITING || phase == Phase.ENDED) {
            removeParticipant(player);
            return false;
        }
        if (bossBar != null) {
            bossBar.removePlayer(player);
        }
        PlacementSession session = sessions.remove(player.getUniqueId());
        if (session != null) {
            plugin.mechanismManager().clearPreview(session);
        }
        dropCounts.remove(player.getUniqueId());
        lastDropMillis.remove(player.getUniqueId());
        if (player.isOnline()) {
            plugin.mechanismManager().clearPlayerEffects(player);
            restore(player);
        }
        HubAPI.clearGame(player.getUniqueId());
        if (host.equals(player.getUniqueId())) {
            Player next = firstOnlineParticipant(player.getUniqueId());
            if (next != null) {
                host = next.getUniqueId();
                broadcast("&e房主已转移给 " + next.getName() + "。");
            }
        }
        updateArenaStatus();
        broadcast("&e" + player.getName() + " 掉线了，重连后会回到本局游戏。");
        return true;
    }

    private Player firstOnlineParticipant(UUID departing) {
        for (Participant participant : participants) {
            Player player = Bukkit.getPlayer(participant.uuid());
            if (player != null && player.isOnline() && !departing.equals(participant.uuid())) {
                return player;
            }
        }
        return null;
    }

    public String hostName() {
        Player online = Bukkit.getPlayer(host);
        if (online != null) {
            return online.getName();
        }
        Participant participant = participant(host);
        return participant == null ? "未知" : participant.name();
    }

    public int onlineCount() {
        return onlinePlayers().size();
    }

    private int assignTeam() {
        if (mode == GameMode.SOLO) {
            return 0;
        }
        int best = 0;
        int bestSize = Integer.MAX_VALUE;
        for (TeamState team : teams.values()) {
            if (team.members().size() < bestSize) {
                bestSize = team.members().size();
                best = team.id();
            }
        }
        return best;
    }

    private void removeParticipant(Player player) {
        Participant participant = participant(player);
        if (participant == null) {
            return;
        }
        if (phase != Phase.WAITING && phase != Phase.ENDED) {
            // 对局中回大厅：先留着这名玩家的 Participant，重新进房时接着算分。
            awayParticipants.put(participant.uuid(), participant);
        }
        participants.remove(participant);
        if (bossBar != null) {
            bossBar.removePlayer(player);
        }
        PlacementSession session = sessions.remove(player.getUniqueId());
        if (session != null) {
            plugin.mechanismManager().clearPreview(session);
        }
        if (mode == GameMode.TEAM) {
            TeamState team = teams.get(participant.teamId());
            if (team != null) {
                team.members().remove(player.getUniqueId());
            }
        }
        if (player.isOnline()) {
            plugin.mechanismManager().clearPlayerEffects(player);
            restore(player);
        }
        HubAPI.clearGame(player.getUniqueId());
        if (participants.isEmpty()) {
            gameSession.end(EndReason.ABORT);
            return;
        }
        if (host.equals(player.getUniqueId())) {
            host = participants.get(0).uuid();
            broadcast("&e房主已转移给 " + participants.get(0).name() + "。");
            if (phase == Phase.WAITING) {
                refreshWaitItems();
            }
        }
        if (phase != Phase.WAITING && phase != Phase.ENDED) {
            participant.setFailed(true);
            roundData.failed().add(player.getUniqueId());
            if (participants.size() < plugin.getConfig().getInt("room.min-players", 2)) {
                abort("人数不足，对局结束。");
                return;
            }
        }
        updateArenaStatus();
        broadcast("&7" + player.getName() + " 离开了房间。");
    }

    // ---------- 开局 ----------

    public boolean startGame(org.bukkit.command.CommandSender starter) {
        if (phase != Phase.WAITING) {
            Msg.send(starter, "&c房间已经开始了。");
            return false;
        }
        if (starter instanceof Player player
                && !player.getUniqueId().equals(host) && !player.hasPermission("sn.admin")) {
            Msg.send(starter, "&c只有房主或管理员能开始游戏。");
            return false;
        }
        int min = plugin.getConfig().getInt("room.min-players", 2);
        if (participants.size() < min) {
            Msg.send(starter, "&c至少需要 " + min + " 名玩家才能开始。");
            return false;
        }
        if (!arena.isReady()) {
            Msg.send(starter, "&c这张地图还没有配置完整（出生点/起点/终点/建造范围）。");
            return false;
        }
        List<UUID> ids = new ArrayList<>();
        for (Participant participant : participants) {
            ids.add(participant.uuid());
        }
        if (!plugin.startCountdown().begin("room:" + id, ids, this::actuallyStart)) {
            actuallyStart();
        }
        return true;
    }

    /** 倒计时结束后的真正开局。 */
    private void actuallyStart() {
        if (phase != Phase.WAITING) {
            return;
        }
        int min = plugin.getConfig().getInt("room.min-players", 2);
        if (participants.size() < min) {
            broadcast("&c人数不足，已取消开局。");
            return;
        }
        gameSession.start();
    }

    void startRounds() {
        assignTeamsBalanced();
        round = 0;
        startRound();
    }

    private void assignTeamsBalanced() {
        if (mode != GameMode.TEAM) {
            return;
        }
        for (TeamState team : teams.values()) {
            team.members().clear();
            team.resetScore();
        }
        List<Participant> shuffled = new ArrayList<>(participants);
        java.util.Collections.shuffle(shuffled, random);
        for (int i = 0; i < shuffled.size(); i++) {
            int teamId = i % teams.size();
            shuffled.get(i).setTeamId(teamId);
            teams.get(teamId).members().add(shuffled.get(i).uuid());
        }
    }

    private void startRound() {
        round++;
        roundData = new RoundData();
        autoCloseTicks = -1;
        optionOwners.clear();
        selectionPool.clear();
        selectionSlots.clear();
        sessions.clear();
        for (Participant participant : participants) {
            participant.resetRound();
        }
        // 中途回大厅的人也要清掉上一回合的临时数据，只保留分数和队伍。
        for (Participant participant : awayParticipants.values()) {
            participant.resetRound();
        }
        // 上一回合被吃掉的金币重新出现；易碎/间歇机关恢复回合状态。
        plugin.mechanismManager().respawnCoins(this);
        plugin.mechanismManager().resetRound(this);
        buildSelectionPool();

        phase = Phase.SELECTING;
        phaseTicks = secondsToTicks(plugin.getConfig().getInt("selection.duration-seconds", 20));

        for (Participant participant : participants) {
            Player player = Bukkit.getPlayer(participant.uuid());
            if (player == null) {
                continue;
            }
            player.teleport(arena.getSpawn());
            player.setGameMode(org.bukkit.GameMode.ADVENTURE);
            player.setAllowFlight(false);
            player.setFlying(false);
            clearGameInventory(player);
            HubAPI.setPlaying(player.getUniqueId(), GAME_NAME);
            if (mode == GameMode.TEAM) {
                TeamState team = teams.get(participant.teamId());
                if (team != null) {
                    HubAPI.setTabNameColor(player.getUniqueId(), String.valueOf(team.color().getChar()));
                }
            }
            SelectMechanismMenu.open(plugin, this, player);
        }
        updateArenaStatus();
        broadcast("");
        broadcast("&e&l第 " + round + " 回合 &7（目标 " + winScore + " 分）");
        broadcast("&e请选择你的机关，持续 " + plugin.getConfig().getInt("selection.duration-seconds", 20) + " 秒。");
    }

    private void buildSelectionPool() {
        List<MechanismDef> enabled = plugin.mechanisms().enabled();
        if (enabled.isEmpty()) {
            return;
        }
        MechanismDef bomb = plugin.mechanisms().def("bomb");
        boolean lowClear = bomb != null && bomb.enabled() && round > 1 && lastClearRate < bomb.lowClearRate();
        int optionCount = Math.max(participants.size(),
                plugin.getConfig().getInt("selection.min-options", 4));
        optionCount = Math.min(27, optionCount);
        int forced = lowClear ? Math.min(optionCount, bomb.lowClearMinCount()) : 0;

        MechanismDef coin = plugin.mechanisms().def("coin");
        int coinAllowance = coin == null ? 0
                : Math.max(0, coin.maxOnField() - coinOnField());

        // 允许本轮重复；久未出现的机关会逐渐提高权重。
        List<MechanismDef> candidates = new ArrayList<>(enabled);
        if (coinAllowance <= 0) {
            candidates.removeIf(def -> "coin".equals(def.id()));
        }
        double bombWeight = lowClear ? bomb.lowClearWeight() : -1;

        for (int i = 0; i < optionCount; i++) {
            MechanismDef def;
            if (forced > 0) {
                def = bomb;
                forced--;
            } else {
                def = pickFrom(candidates, bombWeight);
                if (def != null && "coin".equals(def.id()) && coinAllowance > 0) {
                    coinAllowance--;
                    if (coinAllowance <= 0) {
                        candidates.removeIf(candidate -> "coin".equals(candidate.id()));
                    }
                }
            }
            if (def == null) {
                def = enabled.get(random.nextInt(enabled.size()));
            }
            MechanismDef.Variant variant = plugin.mechanisms().pickVariant(def, random);
            selectionPool.add(new MechanismChoice("opt-" + i + "-" + def.id(), def, variant));
        }

        for (MechanismDef def : enabled) {
            boolean appeared = false;
            for (MechanismChoice choice : selectionPool) {
                if (choice.def().id().equals(def.id())) {
                    appeared = true;
                    break;
                }
            }
            roundsMissed.put(def.id(), appeared ? 0
                    : roundsMissed.getOrDefault(def.id(), 0) + 1);
        }

        // 同一回合所有玩家看到同一套槽位；只在回合开始时洗一次。
        selectionSlots.clear();
        List<Integer> slots = new ArrayList<>();
        for (int i = 0; i < 27; i++) {
            slots.add(i);
        }
        Collections.shuffle(slots, random);
        for (int i = 0; i < selectionPool.size() && i < slots.size(); i++) {
            selectionSlots.put(selectionPool.get(i).optionId(), slots.get(i));
        }
    }

    private int coinOnField() {
        int count = 0;
        for (MechanismInstance instance : mechanisms) {
            if (!instance.removed() && "coin".equals(instance.def().id())) {
                count++;
            }
        }
        return count;
    }

    private MechanismDef pickFrom(List<MechanismDef> candidates, double bombWeight) {
        List<MechanismDef> pool = new ArrayList<>();
        List<Double> weights = new ArrayList<>();
        double total = 0.0;
        for (MechanismDef def : candidates) {
            if (!def.enabled()) {
                continue;
            }
            double weight = def.weight();
            if ("bomb".equals(def.id()) && bombWeight >= 0) {
                weight = bombWeight;
            }
            weight *= 1.0 + roundsMissed.getOrDefault(def.id(), 0) * 0.35;
            if (weight <= 0) {
                continue;
            }
            pool.add(def);
            weights.add(weight);
            total += weight;
        }
        if (pool.isEmpty() || total <= 0) {
            return null;
        }
        double roll = random.nextDouble() * total;
        for (int i = 0; i < pool.size(); i++) {
            roll -= weights.get(i);
            if (roll <= 0) {
                return pool.get(i);
            }
        }
        return pool.get(pool.size() - 1);
    }

    // ---------- 选择机关 ----------

    public void selectMechanism(Player player, String optionId) {
        if (phase != Phase.SELECTING) {
            return;
        }
        Participant participant = participant(player);
        if (participant == null) {
            return;
        }
        if (participant.choice() != null) {
            Msg.send(player, "&c你已经选过机关了。");
            return;
        }
        MechanismChoice option = null;
        for (MechanismChoice choice : selectionPool) {
            if (choice.optionId().equals(optionId)) {
                option = choice;
                break;
            }
        }
        if (option == null) {
            return;
        }
        UUID owner = optionOwners.get(optionId);
        if (owner != null && !owner.equals(player.getUniqueId())) {
            Msg.send(player, "&c这个机关已经被别人选了。");
            return;
        }
        participant.setChoice(option);
        participant.setChosenOptionId(optionId);
        optionOwners.put(optionId, player.getUniqueId());
        broadcast("&e" + player.getName() + " 选择了 " + ChatColor.stripColor(Msg.c(option.def().displayName())) + "。");
        refreshSelectionMenus();
    }

    public void refreshSelectionMenus() {
        for (Player player : onlinePlayers()) {
            SelectMechanismMenu.refresh(this, player);
        }
    }

    public String selectionStatus(String optionId) {
        UUID owner = optionOwners.get(optionId);
        if (owner == null) {
            return null;
        }
        Participant participant = participant(owner);
        return participant == null ? "" : participant.name();
    }

    private void finishSelection() {
        List<MechanismChoice> remaining = new ArrayList<>(selectionPool);
        if (optionOwners != null) {
            remaining.removeIf(choice -> optionOwners.containsKey(choice.optionId()));
        }
        for (Participant participant : participants) {
            if (participant.choice() != null) {
                continue;
            }
            if (remaining.isEmpty()) {
                break;
            }
            MechanismChoice choice = remaining.remove(0);
            participant.setChoice(choice);
            participant.setChosenOptionId(choice.optionId());
            optionOwners.put(choice.optionId(), participant.uuid());
        }
        for (Player player : onlinePlayers()) {
            player.closeInventory();
        }

        phase = Phase.PLACING;
        phaseTicks = secondsToTicks(plugin.getConfig().getInt("placement.duration-seconds", 90));
        int startDistance = plugin.getConfig().getInt("placement.start-distance", 3);
        for (Participant participant : participants) {
            Player player = Bukkit.getPlayer(participant.uuid());
            if (player == null || participant.choice() == null) {
                continue;
            }
            player.teleport(arena.getSpawn());
            player.setGameMode(org.bukkit.GameMode.SURVIVAL);
            player.setAllowFlight(true);
            player.setFlying(true);
            enableReach(player);
            givePlacementItems(player, participant.choice());
            PlacementSession session = new PlacementSession(player, participant.choice(), startDistance);
            sessions.put(player.getUniqueId(), session);
        }
        broadcast("&e摆放环节开始：飞到想要的位置，按左键/右键/滚轮锁定机关，Q 两次确认。");
    }

    /** 等待阶段：所有人右键退出房间；房主与管理员额外获得开始游戏道具。 */
    private void giveWaitItems(Player player) {
        clearGameInventory(player);
        if (!com.hub.room.GameDelegation.includesPlayer(player.getUniqueId())) {
            player.getInventory().setItem(8, waitItem(Material.RED_BED,
                    "&c&l退出房间 &7(右键)",
                    "&7右键退出房间并回到主城（同 /hub）", plugin.exitItemKey()));
        }
        if (player.getUniqueId().equals(host) || player.hasPermission("sn.admin")) {
            player.getInventory().setItem(4, waitItem(Material.PAPER,
                    "&a&l开始游戏 &7(右键)",
                    "&7人齐后右键开始", plugin.startItemKey()));
        }
        player.updateInventory();
    }

    private void refreshWaitItems() {
        for (Participant participant : participants) {
            Player player = Bukkit.getPlayer(participant.uuid());
            if (player != null) {
                giveWaitItems(player);
            }
        }
    }

    private ItemStack waitItem(Material material, String name, String lore, NamespacedKey key) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(Msg.c(name));
            meta.setLore(List.of(Msg.c(lore)));
            meta.getPersistentDataContainer().set(key, PersistentDataType.BYTE, (byte) 1);
            item.setItemMeta(meta);
        }
        return item;
    }

    public boolean isStartItem(ItemStack item) {
        return hasItemKey(item, plugin.startItemKey());
    }

    public boolean isExitItem(ItemStack item) {
        return hasItemKey(item, plugin.exitItemKey());
    }

    private boolean hasItemKey(ItemStack item, NamespacedKey key) {
        return item != null && item.hasItemMeta() && item.getItemMeta() != null
                && item.getItemMeta().getPersistentDataContainer()
                        .has(key, PersistentDataType.BYTE);
    }

    private void givePlacementItems(Player player, MechanismChoice choice) {
        clearGameInventory(player);
        Material icon = choice.def().icon();
        if ("platform".equals(choice.def().id())) {
            icon = woolFor(player.getUniqueId());
        }
        ItemStack tool = new ItemStack(icon);
        ItemMeta meta = tool.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(Msg.c(choice.def().displayName() + " &7（调整中）"));
            meta.setLore(Arrays.asList(
                    Msg.c("&7左键：水平旋转 90°"),
                    Msg.c("&7右键：竖直翻转 90°（尖刺类每次 180°）"),
                    Msg.c("&7滚轮：沿视线前后/上下移动"),
                    Msg.c("&7Q 两次：确认放置")));
            meta.getPersistentDataContainer().set(plugin.itemKey(), PersistentDataType.BYTE, (byte) 1);
            tool.setItemMeta(meta);
        }
        for (int slot = 0; slot < 9; slot++) {
            player.getInventory().setItem(slot, tool.clone());
        }
        player.getInventory().setHeldItemSlot(4);
        player.updateInventory();
    }

    // ---------- 摆放交互 ----------

    public PlacementSession session(Player player) {
        return sessions.get(player.getUniqueId());
    }

    public void rotateLeft(Player player) {
        PlacementSession session = session(player);
        if (phase == Phase.PLACING && session != null && !session.confirmed()) {
            plugin.mechanismManager().rotateLeft(session);
        }
    }

    public void rotateRight(Player player) {
        PlacementSession session = session(player);
        if (phase == Phase.PLACING && session != null && !session.confirmed()) {
            plugin.mechanismManager().rotateRight(session);
        }
    }

    public void scroll(Player player, boolean forward) {
        PlacementSession session = session(player);
        if (phase == Phase.PLACING && session != null && !session.confirmed()) {
            plugin.mechanismManager().scroll(session, forward);
        }
    }

    public void confirmPlacement(Player player) {
        PlacementSession session = session(player);
        if (phase != Phase.PLACING || session == null || session.confirmed()) {
            return;
        }
        MechanismManager.PlaceResult result = plugin.mechanismManager().place(this, session);
        if (result.stageAdvanced()) {
            Msg.send(player, "&d第一个传送门已记录，请放置第二个（在第一个周围的范围内）。");
            return;
        }
        if (!result.success()) {
            Msg.send(player, "&c" + result.error());
            return;
        }
        session.setConfirmed(true);
        plugin.mechanismManager().clearPreview(session);
        Participant participant = participant(player);
        if (participant != null) {
            participant.setPlaced(true);
        }
        int placed = 0;
        int total = 0;
        for (Participant other : participants) {
            if (other.choice() == null) {
                continue;
            }
            total++;
            if (other.placed()) {
                placed++;
            }
        }
        broadcast("&7" + player.getName() + " 已放置机关（" + placed + "/" + total + "）");
        Msg.send(player, "&a机关已放置！");
        player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 1.0f, 1.4f);
    }

    public void handleDrop(Player player) {
        if (phase != Phase.PLACING) {
            return;
        }
        PlacementSession session = session(player);
        if (session == null || session.confirmed()) {
            return;
        }
        long now = System.currentTimeMillis();
        long last = lastDropMillis.getOrDefault(player.getUniqueId(), 0L);
        boolean fresh = now - last > 3000L;
        int count = fresh ? 0 : dropCounts.getOrDefault(player.getUniqueId(), 0);
        count++;
        lastDropMillis.put(player.getUniqueId(), now);
        dropCounts.put(player.getUniqueId(), count);
        if (count >= 2) {
            dropCounts.remove(player.getUniqueId());
            confirmPlacement(player);
        } else {
            Msg.send(player, "&e再按一次 Q 确认放置（期间仍可调整）。");
        }
    }

    // ---------- 跑酷 ----------

    /** 摆放结束后先让所有人以观察者视角看一遍最终场景，再进入跑酷倒计时。 */
    private void beginObservation() {
        for (PlacementSession session : sessions.values()) {
            if (!session.confirmed()) {
                MechanismManager.PlaceResult result = plugin.mechanismManager().place(this, session);
                if (result.success()) {
                    session.setConfirmed(true);
                }
            }
            plugin.mechanismManager().clearPreview(session);
        }

        phase = Phase.OBSERVING;
        int seconds = Math.max(0, plugin.getConfig().getInt("observation.seconds", 10));
        phaseTicks = secondsToTicks(seconds);
        for (Player player : onlinePlayers()) {
            if (arena.getStart() != null) {
                player.teleport(arena.getStart());
            }
            player.setGameMode(org.bukkit.GameMode.SPECTATOR);
            restoreReach(player);
            player.setFireTicks(0);
        }
        if (phaseTicks <= 0) {
            beginRunning();
            return;
        }
        broadcast("&e机关已放置完毕，观察场景 &f" + seconds + "&e 秒后开始跑酷。");
    }

    private void beginRunning() {
        for (PlacementSession session : sessions.values()) {
            if (!session.confirmed()) {
                MechanismManager.PlaceResult result = plugin.mechanismManager().place(this, session);
                if (result.success()) {
                    session.setConfirmed(true);
                }
            }
            plugin.mechanismManager().clearPreview(session);
        }

        phase = Phase.STARTING;
        int countdownSeconds = Math.max(0,
                plugin.getConfig().getInt("running.countdown-seconds", 3));
        runCountdownTicks = countdownSeconds * 20;
        phaseTicks = runCountdownTicks;

        Location start = arena.getStart();
        for (Participant participant : participants) {
            Player player = Bukkit.getPlayer(participant.uuid());
            if (player == null) {
                continue;
            }
            player.teleport(start);
            player.setGameMode(org.bukkit.GameMode.ADVENTURE);
            player.setAllowFlight(false);
            player.setFlying(false);
            restoreReach(player);
            clearGameInventory(player);
            player.setFireTicks(0);
        }

        if (runCountdownTicks <= 0) {
            actuallyStartRunning();
            return;
        }
        showRunCountdownTitle(countdownSeconds);
        broadcast("&e跑酷即将开始，" + countdownSeconds + " 秒倒计时后出发。");
    }

    private void showRunCountdownTitle(int seconds) {
        String title = plugin.getConfig().getString(
                "running.countdown-title", "&e跑酷即将开始：{time}");
        String subtitle = plugin.getConfig().getString(
                "running.countdown-subtitle", "&7准备出发");
        if (title == null) {
            title = "&e跑酷即将开始：{time}";
        }
        if (subtitle == null) {
            subtitle = "";
        }
        title = title.replace("{time}", String.valueOf(seconds));
        for (Player player : onlinePlayers()) {
            Chat.title(player, title, subtitle, 1);
        }
    }

    private void actuallyStartRunning() {
        if (phase != Phase.STARTING) {
            return;
        }
        phase = Phase.RUNNING;
        phaseTicks = secondsToTicks(plugin.getConfig().getInt("running.duration-seconds", 180));
        broadcast("&a&l跑酷开始！到达终点即可过关。");
        for (Player player : onlinePlayers()) {
            player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1.0f, 1.2f);
        }
    }

    public void handleMove(Player player) {
        if (phase != Phase.RUNNING) {
            return;
        }
        Participant participant = participant(player);
        if (participant == null || participant.finished() || participant.failed()) {
            return;
        }
        Location location = player.getLocation();
        if (location.getY() < arena.getVoidY()) {
            onPlayerFailed(player, null, "掉出了地图");
            return;
        }
        if (arena.inFinish(location)) {
            finishRound(player);
        }
    }

    private void finishRound(Player player) {
        Participant participant = participant(player);
        if (participant == null || participant.finished() || participant.failed()) {
            return;
        }
        participant.setFinished(true);
        participant.setFinishOrder(roundData.finishOrder().size() + 1);
        participant.setFinishTime(System.currentTimeMillis());
        roundData.finishOrder().add(player.getUniqueId());
        roundData.finishTimes().put(player.getUniqueId(), participant.finishTime());
        player.setGameMode(org.bukkit.GameMode.SPECTATOR);
        broadcast("&a" + player.getName() + " 到达终点！（第 " + participant.finishOrder() + " 名）");
    }

    public void onPlayerFailed(Player player, UUID mechanismOwner, String reason) {
        if (phase != Phase.RUNNING) {
            return;
        }
        Participant participant = participant(player);
        if (participant == null || participant.finished() || participant.failed()) {
            return;
        }
        participant.setFailed(true);
        roundData.failed().add(player.getUniqueId());
        if (mechanismOwner != null && !mechanismOwner.equals(player.getUniqueId())) {
            roundData.addTrapFail(mechanismOwner);
            Participant owner = participant(mechanismOwner);
            if (owner != null) {
                owner.addRoundTrapFails(1);
            }
        }
        player.setGameMode(org.bukkit.GameMode.SPECTATOR);
        broadcast("&c" + player.getName() + " 失败：" + reason);
    }

    public void onCoinTouched(Player player, MechanismInstance instance) {
        Participant participant = participant(player);
        if (participant == null) {
            return;
        }
        double points = instance.def().points();
        participant.addRoundCoinPoints(points);
        roundData.addCoin(player.getUniqueId(), points);
        Msg.send(player, "&6拾取金币 +" + format(points) + " 分");
        player.playSound(player.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1.0f, 1.5f);
    }

    private boolean allDone() {
        for (Participant participant : participants) {
            if (participant.finished() || participant.failed()) {
                continue;
            }
            if (Bukkit.getPlayer(participant.uuid()) != null) {
                return false;
            }
        }
        return true;
    }

    /** 所有在线玩家都已经选好机关。 */
    private boolean allChosen() {
        for (Participant participant : participants) {
            if (Bukkit.getPlayer(participant.uuid()) == null) {
                continue;
            }
            if (participant.choice() == null) {
                return false;
            }
        }
        return true;
    }

    /** 所有有机关的玩家都确认放置（离线玩家视为已放好）。 */
    private boolean allPlaced() {
        for (Participant participant : participants) {
            if (participant.choice() == null) {
                continue;
            }
            if (Bukkit.getPlayer(participant.uuid()) == null) {
                continue;
            }
            PlacementSession session = sessions.get(participant.uuid());
            if (session == null || !session.confirmed()) {
                return false;
            }
        }
        return true;
    }

    // ---------- 记分 ----------

    private void beginScoring() {
        plugin.mechanismManager().releaseTrafficLocks();
        for (Participant participant : participants) {
            if (!participant.finished() && !participant.failed()) {
                participant.setFailed(true);
                roundData.failed().add(participant.uuid());
                Player player = Bukkit.getPlayer(participant.uuid());
                if (player != null) {
                    player.setGameMode(org.bukkit.GameMode.SPECTATOR);
                    Msg.send(player, "&c时间到，你没能到达终点。");
                }
            }
        }

        int finishers = roundData.finishOrder().size();
        lastClearRate = participants.isEmpty() ? 0.0 : (double) finishers / participants.size();

        scoreNotes.clear();
        if (mode == GameMode.TEAM) {
            scoreTeams();
        } else {
            scoreSolo();
        }

        phase = Phase.SCORING;
        phaseTicks = secondsToTicks(plugin.getConfig().getInt("scoring.display-seconds", 5));

        broadcast("");
        broadcast("&e&l第 " + round + " 回合结算");
        if (mode == GameMode.TEAM) {
            for (TeamState team : teams.values()) {
                List<ScoreNote> notes = scoreNotes.getOrDefault("team:" + team.id(), List.of());
                double roundTotal = notes.stream().mapToDouble(ScoreNote::points).sum();
                broadcast(team.coloredName() + " &f" + format(team.score()) + " 分 &7(本回合 +"
                        + format(roundTotal) + ")");
                showNotes(notes);
            }
        } else {
            List<Participant> sorted = new ArrayList<>(participants);
            sorted.sort(Comparator.comparingDouble(Participant::score).reversed());
            for (Participant participant : sorted) {
                List<ScoreNote> notes = scoreNotes.getOrDefault(
                        "player:" + participant.uuid(), List.of());
                double roundTotal = notes.stream().mapToDouble(ScoreNote::points).sum();
                broadcast("&f" + participant.name() + " &7- &e" + format(participant.score())
                        + " 分 &7(本回合 +" + format(roundTotal) + ")");
                showNotes(notes);
            }
        }
        broadcast("&7通关率 " + Math.round(lastClearRate * 100) + "%");
    }

    private void showNotes(List<ScoreNote> notes) {
        if (notes.isEmpty()) {
            broadcast("&7  本回合无加分");
            return;
        }
        for (ScoreNote note : notes) {
            broadcast("&7  +" + format(note.points()) + " &f" + note.reason());
        }
    }

    private void scoreTeams() {
        Map<Integer, Integer> finishersPerTeam = new HashMap<>();
        Map<Integer, Long> fastestPerTeam = new HashMap<>();
        for (Participant participant : participants) {
            if (!participant.finished()) {
                continue;
            }
            int teamId = participant.teamId();
            finishersPerTeam.merge(teamId, 1, Integer::sum);
            fastestPerTeam.merge(teamId, participant.finishTime(), Math::min);
        }

        Set<Integer> passed = new HashSet<>(finishersPerTeam.keySet());
        if (!passed.isEmpty()) {
            boolean only = passed.size() == 1;
            double pass = only
                    ? configDouble("scoring.team.only-pass-points", 1.5)
                    : configDouble("scoring.team.pass-points", 1.0);
            for (int teamId : passed) {
                awardTeam(teamId, pass, only ? "唯一通关队伍" : "成功通关");
            }
            int fastestTeam = passed.stream()
                    .min(Comparator.comparingLong(fastestPerTeam::get))
                    .orElse(-1);
            if (fastestTeam >= 0) {
                awardTeam(fastestTeam, configDouble("scoring.team.fastest-bonus", 0.5),
                        "最快通关队伍");
            }
            int most = passed.stream().mapToInt(finishersPerTeam::get).max().orElse(0);
            if (most > 0) {
                for (int teamId : passed) {
                    if (finishersPerTeam.get(teamId) == most) {
                        awardTeam(teamId, configDouble("scoring.team.most-finishers-bonus", 0.5),
                                "通关人数最多");
                    }
                }
            }
        }
        for (Participant participant : participants) {
            if (participant.roundCoinPoints() > 0) {
                awardTeam(participant.teamId(), participant.roundCoinPoints(),
                        "金币（" + participant.name() + "）");
            }
        }
    }

    private void scoreSolo() {
        List<Participant> finishers = new ArrayList<>();
        for (Participant participant : participants) {
            if (participant.finished()) {
                finishers.add(participant);
            }
        }
        finishers.sort(Comparator.comparingLong(Participant::finishTime));
        if (!finishers.isEmpty()) {
            boolean only = finishers.size() == 1;
            double pass = only
                    ? configDouble("scoring.solo.only-pass-points", 1.5)
                    : configDouble("scoring.solo.pass-points", 1.0);
            for (Participant participant : finishers) {
                awardPlayer(participant, pass, only ? "唯一到达终点" : "到达终点");
            }
            awardPlayer(finishers.get(0), configDouble("scoring.solo.fastest-bonus", 0.5),
                    "最快到达终点");

            int mostFails = 0;
            for (Participant participant : participants) {
                mostFails = Math.max(mostFails, participant.roundTrapFails());
            }
            if (mostFails > 0) {
                double bonus = configDouble("scoring.solo.trap-bonus", 0.5);
                for (Participant participant : participants) {
                    if (participant.roundTrapFails() == mostFails) {
                        awardPlayer(participant, bonus,
                                "机关害最多人失败（" + mostFails + " 人）");
                    }
                }
            }
        }
        for (Participant participant : participants) {
            if (participant.roundCoinPoints() > 0) {
                awardPlayer(participant, participant.roundCoinPoints(), "金币");
            }
        }
    }

    private void awardTeam(int teamId, double amount, String reason) {
        TeamState team = teams.get(teamId);
        if (team == null) {
            return;
        }
        team.addScore(amount);
        scoreNotes.computeIfAbsent("team:" + teamId, k -> new ArrayList<>())
                .add(new ScoreNote(reason, amount));
    }

    private void awardPlayer(Participant participant, double amount, String reason) {
        participant.addScore(amount);
        scoreNotes.computeIfAbsent("player:" + participant.uuid(), k -> new ArrayList<>())
                .add(new ScoreNote(reason, amount));
    }

    // ---------- 胜负 ----------

    private void afterScoring() {
        List<Participant> winners = resolveWinner();
        if (winners != null) {
            endGame(winners);
            return;
        }
        if (round >= maxRounds) {
            broadcast("&6平局！进入加赛回合。");
        }
        nextRound();
    }

    /** 返回冠军玩家；null 表示还没有唯一赢家。 */
    private List<Participant> resolveWinner() {
        if (mode == GameMode.TEAM) {
            double best = Double.NEGATIVE_INFINITY;
            for (TeamState team : teams.values()) {
                if (!team.members().isEmpty()) {
                    best = Math.max(best, team.score());
                }
            }
            if (best == Double.NEGATIVE_INFINITY) {
                return null;
            }
            List<TeamState> top = new ArrayList<>();
            for (TeamState team : teams.values()) {
                if (!team.members().isEmpty() && Math.abs(team.score() - best) < 1.0E-6) {
                    top.add(team);
                }
            }
            boolean reached = best >= winScore;
            boolean finishedAtMax = round >= maxRounds;
            boolean force = round >= maxRounds + 10;
            if (top.size() == 1 && (reached || finishedAtMax)) {
                return membersOf(top.get(0));
            }
            if (force && !top.isEmpty()) {
                return membersOf(top.get(0));
            }
            return null;
        }

        double best = Double.NEGATIVE_INFINITY;
        for (Participant participant : participants) {
            best = Math.max(best, participant.score());
        }
        if (best == Double.NEGATIVE_INFINITY) {
            return null;
        }
        List<Participant> top = new ArrayList<>();
        for (Participant participant : participants) {
            if (Math.abs(participant.score() - best) < 1.0E-6) {
                top.add(participant);
            }
        }
        boolean reached = best >= winScore;
        boolean finishedAtMax = round >= maxRounds;
        boolean force = round >= maxRounds + 10;
        if (top.size() == 1 && (reached || finishedAtMax)) {
            return top;
        }
        if (force && !top.isEmpty()) {
            return List.of(top.get(0));
        }
        return null;
    }

    private List<Participant> membersOf(TeamState team) {
        List<Participant> out = new ArrayList<>();
        for (Participant participant : participants) {
            if (participant.teamId() == team.id()) {
                out.add(participant);
            }
        }
        return out;
    }

    private void nextRound() {
        sessions.clear();
        startRound();
    }

    private void endGame(List<Participant> winners) {
        String names = winners.stream().map(Participant::name).reduce((a, b) -> a + "、" + b).orElse("?");
        broadcast("");
        broadcast("&6&l游戏结束！冠军：" + names);
        for (Player player : onlinePlayers()) {
            player.playSound(player.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1.0f, 1.0f);
        }
        gameSession.end(EndReason.ROUND_END);
    }

    private void abort(String reason) {
        broadcast("&c" + reason);
        gameSession.end(EndReason.ABORT);
    }

    void leave(Player player, boolean toLobby) {
        removeParticipant(player);
        detach(player);
        if (toLobby && player.isOnline()) {
            HubAPI.teleportToLobby(player);
        }
    }

    void detach(Player player) {
        gameSession.clearInputs(player.getUniqueId());
        RoomContext.clearPlayer(player.getUniqueId());
        gameSession.leave(player);
    }

    /** 唯一的收场回调。框架随后回收实例世界。 */
    void cleanup() {
        phase = Phase.ENDED;
        plugin.startCountdown().cancel("room:" + id);
        hideBossBar();
        for (PlacementSession session : sessions.values()) {
            plugin.mechanismManager().clearPreview(session);
        }
        sessions.clear();
        plugin.mechanismManager().removeAll(this);
        mechanisms.clear();
        awayParticipants.clear();
        for (Participant participant : new ArrayList<>(participants)) {
            Player player = Bukkit.getPlayer(participant.uuid());
            if (player != null && savedInventory.containsKey(participant.uuid())) {
                RoomContext.clearPlayer(participant.uuid());
                player.closeInventory();
                plugin.mechanismManager().clearPlayerEffects(player);
                restore(player);
                HubAPI.clearGame(player.getUniqueId());
                if (player.isOnline()) {
                    HubAPI.teleportToLobby(player);
                }
            }
        }
        participants.clear();
        RoomContext.pushRoom(instance.roomId);
        try {
            HubAPI.removeArena(GAME_NAME, arena.getName());
        } finally {
            RoomContext.popRoom();
        }
    }

    public void shutdown() {
        gameSession.end(EndReason.ADMIN_STOP);
    }

    private void restore(Player player) {
        UUID uuid = player.getUniqueId();
        ItemStack[] inventory = savedInventory.remove(uuid);
        ItemStack[] armor = savedArmor.remove(uuid);
        if (inventory != null) {
            player.getInventory().setContents(inventory);
        }
        if (armor != null) {
            player.getInventory().setArmorContents(armor);
        }
        player.setAllowFlight(false);
        player.setFlying(false);
        player.setFireTicks(0);
        player.setCanPickupItems(true);
        restoreReach(player);
        org.bukkit.GameMode savedMode = savedModes.remove(uuid);
        if (savedMode != null) {
            player.setGameMode(savedMode);
        }
        Scoreboard previous = savedBoards.remove(uuid);
        player.setScoreboard(previous != null
                ? previous
                : Bukkit.getScoreboardManager().getMainScoreboard());
    }

    private void clearGameInventory(Player player) {
        player.getInventory().clear();
        player.getInventory().setArmorContents(new ItemStack[4]);
        player.getInventory().setItemInOffHand(null);
        player.updateInventory();
    }

    private void saveInventory(Player player) {
        UUID uuid = player.getUniqueId();
        if (savedInventory.containsKey(uuid)) {
            return;
        }
        ItemStack[] contents = player.getInventory().getContents();
        ItemStack[] copy = new ItemStack[contents.length];
        for (int i = 0; i < contents.length; i++) {
            copy[i] = contents[i] == null ? null : contents[i].clone();
        }
        savedInventory.put(uuid, copy);
        ItemStack[] armor = player.getInventory().getArmorContents();
        ItemStack[] armorCopy = new ItemStack[armor.length];
        for (int i = 0; i < armor.length; i++) {
            armorCopy[i] = armor[i] == null ? null : armor[i].clone();
        }
        savedArmor.put(uuid, armorCopy);
        savedModes.putIfAbsent(uuid, player.getGameMode());
    }

    /** 摆放阶段临时扩大方块交互距离，让中键拾取准星处的方块。 */
    private void enableReach(Player player) {
        AttributeInstance attribute = player.getAttribute(Attribute.BLOCK_INTERACTION_RANGE);
        if (attribute == null) {
            return;
        }
        savedReach.putIfAbsent(player.getUniqueId(), attribute.getBaseValue());
        double reach = Math.max(attribute.getBaseValue(),
                plugin.getConfig().getDouble("placement.reach-distance", 40.0));
        attribute.setBaseValue(reach);
    }

    private void restoreReach(Player player) {
        Double previous = savedReach.remove(player.getUniqueId());
        AttributeInstance attribute = player.getAttribute(Attribute.BLOCK_INTERACTION_RANGE);
        if (attribute != null) {
            attribute.setBaseValue(previous != null ? previous : attribute.getDefaultValue());
        }
    }

    /** 中键：把机关直接移动到准星指向的位置。 */
    public void moveToCrosshair(Player player, Block picked) {
        PlacementSession session = session(player);
        if (phase != Phase.PLACING || session == null || session.confirmed()) {
            return;
        }
        Location target = crosshairTarget(player, picked);
        if (target == null) {
            Msg.actionBar(player, "&c准星没有指向可放置的位置");
            return;
        }
        plugin.mechanismManager().moveTo(session, target);
        plugin.mechanismManager().updatePreview(this, session);
        Msg.actionBar(player, "&a机关已移动到准星位置");
    }

    private Location crosshairTarget(Player player, Block picked) {
        int reach = Math.max(5, plugin.getConfig().getInt("placement.reach-distance", 40));
        RayTraceResult result = player.getWorld().rayTraceBlocks(
                player.getEyeLocation(), player.getEyeLocation().getDirection(),
                reach, FluidCollisionMode.NEVER, true);
        if (result != null && result.getHitBlock() != null) {
            Block hit = result.getHitBlock();
            BlockFace face = result.getHitBlockFace();
            if (face != null) {
                Block adjacent = hit.getRelative(face);
                if (adjacent.isEmpty()) {
                    return adjacent.getLocation();
                }
            }
            return hit.getLocation();
        }
        if (picked != null) {
            return picked.getLocation();
        }
        Location end = player.getEyeLocation().add(
                player.getEyeLocation().getDirection().multiply(reach));
        return end.getBlock().getLocation();
    }

    private void setupCollisionBoard(Player player) {
        if (scoreboard == null) {
            scoreboard = Bukkit.getScoreboardManager().getNewScoreboard();
            noCollision = scoreboard.registerNewTeam("sn_nocollision");
            noCollision.setOption(Team.Option.COLLISION_RULE, Team.OptionStatus.NEVER);
        }
        savedBoards.putIfAbsent(player.getUniqueId(), player.getScoreboard());
        noCollision.addEntry(player.getName());
        player.setScoreboard(scoreboard);
    }

    // ---------- 机关承载 ----------

    public void addMechanism(MechanismInstance instance) {
        mechanisms.add(instance);
    }

    public void removeMechanism(MechanismInstance instance) {
        mechanisms.remove(instance);
    }

    public boolean occupiedByMechanism(Location location) {
        for (MechanismInstance instance : mechanisms) {
            if (instance.occupies(location)) {
                return true;
            }
        }
        return false;
    }

    /** 机关之间的碰撞保持关闭；玩家之间的碰撞由计分板团队控制。 */
    public void applyMechanismCollision(MechanismInstance instance) {
        // 骨架阶段：机关不与玩家发生物理碰撞，尖刺/箭矢使用自定义判定。
    }

    // ---------- 状态 ----------

    public void updateArenaStatus() {
        GameState state = phase == Phase.WAITING ? GameState.WAITING : GameState.PLAYING;
        String extra = phase == Phase.WAITING
                ? null
                : "第 " + Math.max(1, round) + "/" + maxRounds + " 回合";
        RoomContext.pushRoom(instance.roomId);
        try {
            HubAPI.setArena(GAME_NAME, arena.getName(), state, participants.size(), extra);
        } finally {
            RoomContext.popRoom();
        }
    }

    public String statusText() {
        return switch (phase) {
            case WAITING -> "等待中";
            case SELECTING -> "选择机关";
            case PLACING -> "摆放机关";
            case OBSERVING -> "观察场景";
            case STARTING -> "跑酷倒计时";
            case RUNNING -> "跑酷中";
            case SCORING -> "记分中";
            case ENDED -> "已结束";
        };
    }

    public String modeText() {
        return mode == GameMode.TEAM ? "团队 " + teamCount + " 队" : "个人";
    }

    // ---------- 心跳 ----------

    private void tick() {
        if (phase == Phase.ENDED) {
            return;
        }
        if (phase != Phase.WAITING && onlinePlayers().isEmpty()) {
            // 全员掉线后留一段时间给重连，超时再关房释放副本。
            if (++emptyTicks >= secondsToTicks(
                    plugin.getConfig().getInt("room.empty-grace-seconds", 120))) {
                abort("所有玩家都已离线，房间已关闭。");
            }
            return;
        }
        emptyTicks = 0;
        tickPhase();
        updateBossBar();
    }

    private void tickPhase() {
        switch (phase) {
            case SELECTING -> {
                phaseTicks--;
                if (allChosen()) {
                    if (autoCloseTicks < 0) {
                        int seconds = Math.max(0, plugin.getConfig()
                                .getInt("selection.auto-close-seconds", 2));
                        autoCloseTicks = seconds * 20;
                        if (autoCloseTicks == 0) {
                            finishSelection();
                            return;
                        }
                        broadcast("&a所有人都选好了，" + seconds + " 秒后开始摆放机关。");
                    }
                    autoCloseTicks--;
                    if (autoCloseTicks <= 0) {
                        finishSelection();
                        return;
                    }
                } else {
                    autoCloseTicks = -1;
                }
                if (phaseTicks <= 0) {
                    finishSelection();
                }
            }
            case PLACING -> {
                for (PlacementSession session : sessions.values()) {
                    if (!session.confirmed()) {
                        plugin.mechanismManager().updatePreview(this, session);
                    }
                }
                phaseTicks--;
                if (phaseTicks % 20 == 0) {
                    for (PlacementSession session : sessions.values()) {
                        if (!session.locked() && !session.confirmed()) {
                            Msg.actionBar(session.player(),
                                    "&e飞到想要的位置，按左键/右键/滚轮锁定机关");
                        }
                    }
                }
                if (allPlaced()) {
                    broadcast("&a所有机关都已放置，提前结束摆放！");
                    beginObservation();
                } else if (phaseTicks <= 0) {
                    beginObservation();
                }
            }
            case OBSERVING -> {
                phaseTicks--;
                if (phaseTicks <= 0) {
                    beginRunning();
                }
            }
            case STARTING -> {
                runCountdownTicks--;
                if (runCountdownTicks <= 0) {
                    actuallyStartRunning();
                } else if (runCountdownTicks % 20 == 0) {
                    showRunCountdownTitle((runCountdownTicks + 19) / 20);
                }
            }
            case RUNNING -> {
                plugin.mechanismManager().tick(this);
                phaseTicks--;
                if (allDone() || phaseTicks <= 0) {
                    beginScoring();
                }
            }
            case SCORING -> {
                phaseTicks--;
                if (phaseTicks <= 0) {
                    afterScoring();
                }
            }
            default -> {
            }
        }
    }

    /** 每个进行中的阶段都在 boss 血条上显示剩余时间。 */
    private void updateBossBar() {
        Phase current = phase;
        if (current != Phase.SELECTING && current != Phase.PLACING
                && current != Phase.OBSERVING && current != Phase.STARTING
                && current != Phase.RUNNING && current != Phase.SCORING) {
            hideBossBar();
            return;
        }
        if (bossBar == null) {
            bossBar = Bukkit.createBossBar("", BarColor.WHITE, BarStyle.SOLID);
        }
        if (bossBarPhase != current) {
            bossBarPhase = current;
            bossBarTotalTicks = Math.max(1, remainingTicks());
            bossBarLastSeconds = -1;
            for (Player player : onlinePlayers()) {
                bossBar.addPlayer(player);
            }
        }
        int remaining = remainingTicks();
        int seconds = Math.max(0, (remaining + 19) / 20);
        if (seconds != bossBarLastSeconds) {
            bossBarLastSeconds = seconds;
            bossBar.setTitle(Msg.c(bossBarTitle(current, seconds)));
            syncBossBarSpectators();
        }
        bossBar.setColor(bossBarColor(current));
        bossBar.setProgress(Math.max(0.0, Math.min(1.0,
                (double) remaining / bossBarTotalTicks)));
    }

    private int remainingTicks() {
        if (phase == Phase.SELECTING && autoCloseTicks >= 0) {
            return Math.min(phaseTicks, autoCloseTicks);
        }
        if (phase == Phase.STARTING) {
            return runCountdownTicks;
        }
        return phaseTicks;
    }

    /** 把场地附近的主城观战者也挂到 boss 血条上；离开的观战者立刻摘掉。 */
    private void syncBossBarSpectators() {
        if (bossBar == null) {
            return;
        }
        Set<UUID> participants = new HashSet<>();
        for (Player p : onlinePlayers()) {
            participants.add(p.getUniqueId());
        }
        Set<UUID> near = new HashSet<>(HubAPI.spectatorsNear(participants, 96.0));
        for (UUID id : near) {
            if (bossBarSpectators.add(id)) {
                Player p = Bukkit.getPlayer(id);
                if (p != null) {
                    bossBar.addPlayer(p);
                }
            }
        }
        for (UUID id : new ArrayList<>(bossBarSpectators)) {
            if (!near.contains(id)) {
                bossBarSpectators.remove(id);
                Player p = Bukkit.getPlayer(id);
                if (p != null) {
                    bossBar.removePlayer(p);
                }
            }
        }
    }

    private String bossBarTitle(Phase current, int seconds) {
        String roundTag = round > 0 ? "第 " + round + " 回合 · " : "";
        return switch (current) {
            case SELECTING -> "&e" + roundTag + "选择机关 &f" + seconds + " 秒";
            case PLACING -> "&b" + roundTag + "摆放机关 &f" + seconds + " 秒";
            case OBSERVING -> "&d" + roundTag + "观察场景 &f" + seconds + " 秒";
            case STARTING -> "&6跑酷倒计时 &f" + seconds + " 秒";
            case RUNNING -> "&a" + roundTag + "跑酷中 &f" + seconds + " 秒";
            case SCORING -> "&d" + roundTag + "结算中 &f" + seconds + " 秒";
            default -> "";
        };
    }

    private BarColor bossBarColor(Phase current) {
        return switch (current) {
            case SELECTING -> BarColor.YELLOW;
            case PLACING -> BarColor.BLUE;
            case OBSERVING -> BarColor.PURPLE;
            case STARTING -> BarColor.RED;
            case RUNNING -> BarColor.GREEN;
            case SCORING -> BarColor.PURPLE;
            default -> BarColor.WHITE;
        };
    }

    private void hideBossBar() {
        if (bossBar != null) {
            bossBar.removeAll();
            bossBar = null;
        }
        bossBarPhase = null;
        bossBarTotalTicks = -1;
        bossBarLastSeconds = -1;
        bossBarSpectators.clear();
    }

    private int secondsToTicks(int seconds) {
        return Math.max(1, seconds) * 20;
    }

    private double configDouble(String path, double def) {
        return plugin.getConfig().getDouble(path, def);
    }

    public void broadcast(String message) {
        for (Player player : onlinePlayers()) {
            Msg.raw(player, message);
        }
    }

    public static String format(double value) {
        if (Math.abs(value - Math.rint(value)) < 1.0E-6) {
            return String.valueOf((long) Math.rint(value));
        }
        return String.format(java.util.Locale.ROOT, "%.1f", value);
    }
}
