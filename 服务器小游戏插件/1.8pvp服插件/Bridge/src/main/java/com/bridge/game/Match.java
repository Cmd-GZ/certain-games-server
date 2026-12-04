package com.bridge.game;

import com.bridge.BridgePlugin;
import com.bridge.arena.BlockJournal;
import com.bridge.model.Arena;
import com.bridge.model.Format;
import com.bridge.model.GameTeam;
import com.bridge.model.Point;
import com.bridge.ui.Board;
import com.bridge.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FireworkEffect;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Firework;
import org.bukkit.entity.Player;
import org.bukkit.inventory.meta.FireworkMeta;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 一场战桥比赛：负责等待、倒计时、比赛、进球、重置、结算。
 */
public class Match {

    public enum State {
        WAITING("等待玩家"),
        COUNTDOWN("准备中"),
        PLAYING("进行中"),
        ENDING("结算中"),
        CLOSED("已关闭");

        private final String display;

        State(String display) {
            this.display = display;
        }

        public String display() {
            return display;
        }
    }

    private final BridgePlugin plugin;
    private final Arena arena;
    private final Format format;
    private final Map<UUID, MatchPlayer> players = new LinkedHashMap<UUID, MatchPlayer>();
    private final Set<UUID> ready = new HashSet<UUID>();
    private final Map<UUID, Board> boards = new HashMap<UUID, Board>();
    /** 观战者(不在 players 里，不影响比赛数据)。 */
    private final Map<UUID, String> spectators = new LinkedHashMap<UUID, String>();
    private final Map<UUID, Board> spectatorBoards = new HashMap<UUID, Board>();
    private final Map<UUID, Long> graceDeadline = new HashMap<UUID, Long>();
    private final Map<UUID, Long> invulEnd = new HashMap<UUID, Long>();
    private final Map<UUID, Location> invulAnchor = new HashMap<UUID, Location>();
    private final Map<UUID, String> lastPortalBlock = new HashMap<UUID, String>();
    /** 最近一次被谁打过，用来把「被打下虚空」算成对方的击杀。 */
    private final Map<UUID, CombatTag> combatTags = new HashMap<UUID, CombatTag>();
    private final Map<UUID, Long> goalCooldown = new HashMap<UUID, Long>();
    private final Map<GameTeam, Integer> spawnCursor = new HashMap<GameTeam, Integer>();
    private final int[] scores = new int[2];
    private final int[] roundScores = new int[2];

    private State state = State.WAITING;
    private long matchTick;
    private long playingTicks;
    private int countdownTicks;
    private int endTicks;
    private boolean suddenDeathActive;
    private GameTeam winner;
    private String winReason;
    private BlockJournal journal;
    private int round;
    private boolean forced;

    /** 掉进虚空时，「最后一次被某玩家打中」的有效窗口（8 秒，够从桥面被击退一路坠落）。 */
    private static final long VOID_KILL_TICKS = 160L;

    public Match(BridgePlugin plugin, Arena arena, Format format) {
        this.plugin = plugin;
        this.arena = arena;
        this.format = format;
        this.countdownTicks = plugin.config().countdown * 20;
    }

    // ------------------------------------------------------------------ 基础信息

    public Arena arena() {
        return arena;
    }

    public Format format() {
        return format;
    }

    public State state() {
        return state;
    }

    public int maxPlayers() {
        return format.maxPlayers();
    }

    public int score(GameTeam team) {
        return scores[team.index()];
    }

    public int totalPlayers() {
        return players.size();
    }

    public int playersIn(GameTeam team) {
        int count = 0;
        for (MatchPlayer player : players.values()) {
            if (player.getTeam() == team) {
                count++;
            }
        }
        return count;
    }

    public MatchPlayer player(UUID uuid) {
        return players.get(uuid);
    }

    public GameTeam teamOf(Player player) {
        MatchPlayer mp = players.get(player.getUniqueId());
        return mp == null ? null : mp.getTeam();
    }

    public boolean isParticipant(Player player) {
        return players.containsKey(player.getUniqueId());
    }

    public boolean playing() {
        return state == State.PLAYING;
    }

    /** 管理员强制开局：允许不满人数直接倒计时。 */
    public void setForced(boolean forced) {
        this.forced = forced;
    }

    /** 管理员强制让正在等待的比赛开始倒计时(玩家已经在场地里)。 */
    public boolean forceBegin() {
        if (state != State.WAITING) {
            return false;
        }
        forced = true;
        beginCountdown();
        return true;
    }

    public boolean isJoinable() {
        if (state == State.WAITING || state == State.COUNTDOWN) {
            return players.size() < maxPlayers();
        }
        return state == State.PLAYING && plugin.config().allowMidJoin && players.size() < maxPlayers();
    }

    public List<UUID> uuids() {
        return new ArrayList<UUID>(players.keySet());
    }

    // ------------------------------------------------------------------ 观战

    /** 加入观战：旁观模式 + 观战点，不进入 players。 */
    public boolean addSpectator(Player player) {
        if (player == null || state == State.CLOSED || players.containsKey(player.getUniqueId())) {
            return false;
        }
        if (arena.world() == null) {
            plugin.lang().send(player, "spectate.world-missing");
            return false;
        }
        Location target = spectatorLocation();
        if (target == null) {
            plugin.lang().send(player, "spectate.no-spawn");
            return false;
        }
        spectators.put(player.getUniqueId(), player.getName());
        player.setGameMode(GameMode.SPECTATOR);
        player.getInventory().clear();
        player.getInventory().setArmorContents(null);
        player.setHealth(player.getMaxHealth());
        player.setFoodLevel(20);
        player.setSaturation(20.0F);
        player.setFireTicks(0);
        player.setFallDistance(0.0F);
        player.teleport(target);
        giveSpectatorBoard(player);
        plugin.lang().send(player, "spectate.joined", "arena", arena.display());
        updateSpectatorBoards();
        updateTabAll();
        return true;
    }

    public void removeSpectator(Player player) {
        if (player != null) {
            removeSpectator(player.getUniqueId());
        }
    }

    public void removeSpectator(UUID uuid) {
        spectators.remove(uuid);
        Board board = spectatorBoards.remove(uuid);
        if (board != null) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null && player.getScoreboard() == board.scoreboard()) {
                player.setScoreboard(Bukkit.getScoreboardManager().getMainScoreboard());
            }
            board.remove();
        }
    }

    public boolean isSpectating(Player player) {
        return player != null && spectators.containsKey(player.getUniqueId());
    }

    public int spectatorCount() {
        return spectators.size();
    }

    /** 观战点：优先地图观战点，其次等待点、场地中心、世界出生点。 */
    private Location spectatorLocation() {
        Point spawn = arena.spectatorSpawn();
        if (spawn == null) {
            spawn = arena.waitingSpawn();
        }
        Location location = spawn == null ? null : spawn.toLocation();
        if (location != null) {
            return location;
        }
        World world = arena.world();
        if (world == null) {
            return null;
        }
        if (arena.field() != null) {
            return arena.field().center(world);
        }
        return world.getSpawnLocation();
    }

    /** 观战者掉出世界时传回观战点。 */
    public void teleportSpectator(Player player) {
        if (!isSpectating(player)) {
            return;
        }
        Location target = spectatorLocation();
        if (target != null) {
            player.teleport(target);
        }
    }

    private void giveSpectatorBoard(Player player) {
        if (!plugin.config().boardEnabled) {
            return;
        }
        Board board = new Board(player, plugin.config().boardTitle);
        spectatorBoards.put(player.getUniqueId(), board);
        updateSpectatorBoard(player, board);
    }

    private void updateSpectatorBoard(Player player, Board board) {
        String time = suddenDeathActive ? "&c加时"
                : Text.mmss((int) ((plugin.config().limitSeconds * 20L - playingTicks) / 20));
        int line = 0;
        board.setLine(line++, "&7&m                        ");
        board.setLine(line++, "&c红队 &f" + scores[0] + " &7- &f" + scores[1] + " &9蓝队");
        board.setLine(line++, "&7&m                        ");
        board.setLine(line++, "&f地图: &e" + arena.display());
        board.setLine(line++, "&f模式: &e" + format.display());
        board.setLine(line++, "&f状态: &e" + state.display());
        board.setLine(line++, "&f时间: &a" + time);
        board.setLine(line++, "&7&m                        ");
        board.setLine(line++, "&f身份: &7观战者");
        board.setLine(line++, "&f目标: &e" + plugin.config().pointsToWin + " 分");
        board.setLine(line++, "&7&m                        ");
        board.setLine(line++, "&e/bridge leave 退出观战");
        for (int i = line; i < 15; i++) {
            board.removeLine(i);
        }
    }

    private void updateSpectatorBoards() {
        for (Map.Entry<UUID, Board> entry : spectatorBoards.entrySet()) {
            Player player = Bukkit.getPlayer(entry.getKey());
            if (player != null && player.isOnline()) {
                updateSpectatorBoard(player, entry.getValue());
            }
        }
    }

    // ------------------------------------------------------------------ 加入 / 退出

    /** 等待阶段加入比赛。 */
    public boolean add(Player player, GameTeam preferred) {
        if (players.size() >= maxPlayers()) {
            return false;
        }
        GameTeam team = pickTeam(preferred);
        MatchPlayer mp = new MatchPlayer(player, team);
        players.put(player.getUniqueId(), mp);
        ready.remove(player.getUniqueId());
        player.getInventory().clear();
        player.getInventory().setArmorContents(null);
        if (state == State.PLAYING) {
            player.setGameMode(GameMode.SURVIVAL);
            sendToSpawn(player, true);
            plugin.kit().give(player, team);
            broadcast(plugin.lang().get("game.join-mid", "player", player.getName(), "team", team.colored()));
        } else {
            player.setGameMode(GameMode.ADVENTURE);
            sendToWaiting(player);
            if (state == State.WAITING) {
                giveWaitingItems(player);
            }
            plugin.lang().send(player, "queue.joined", "format", format.display(),
                    "count", players.size(), "max", maxPlayers());
            plugin.lang().send(player, "game.waiting-arena", "arena", arena.display());
        }
        giveBoard(player);
        if (state != State.WAITING) {
            plugin.names().setTeamColor(player, team);
        }
        updateBoards();
        updateTabAll();
        sound(player, Sound.CLICK, 1.0F, 1.2F);
        return true;
    }

    /** 等待阶段换队：目标队伍未满才允许，开局后不再换队。 */
    public boolean chooseTeam(Player player, GameTeam team) {
        if (state != State.WAITING) {
            return false;
        }
        MatchPlayer mp = players.get(player.getUniqueId());
        if (mp == null) {
            return false;
        }
        if (mp.getTeam() == team) {
            return true;
        }
        if (playersIn(team) >= format.teamSize()) {
            return false;
        }
        mp.setTeam(team);
        sendToWaiting(player);
        giveWaitingItems(player);
        updateBoards();
        updateTabAll();
        sound(player, Sound.CLICK, 1.0F, 1.2F);
        return true;
    }

    // ------------------------------------------------------------------ 准备

    public boolean isReady(Player player) {
        return ready.contains(player.getUniqueId());
    }

    public int readyCount() {
        int count = 0;
        for (UUID uuid : players.keySet()) {
            if (ready.contains(uuid)) {
                count++;
            }
        }
        return count;
    }

    /** 队伍里所有人都点了准备（含离线等待重连的）。 */
    public boolean allReady() {
        if (players.isEmpty()) {
            return false;
        }
        for (UUID uuid : players.keySet()) {
            if (!ready.contains(uuid)) {
                return false;
            }
        }
        return true;
    }

    /** 点击准备道具：切换准备/取消准备，全员准备后开始倒计时。 */
    public boolean toggleReady(Player player) {
        if (state != State.WAITING || !players.containsKey(player.getUniqueId())) {
            return false;
        }
        UUID uuid = player.getUniqueId();
        boolean nowReady;
        if (ready.contains(uuid)) {
            ready.remove(uuid);
            nowReady = false;
        } else {
            ready.add(uuid);
            nowReady = true;
        }
        giveWaitingItems(player);
        sound(player, Sound.CLICK, 1.0F, nowReady ? 1.4F : 0.8F);
        updateBoards();
        updateTabAll();
        if (allReady() && canStart()) {
            beginCountdown();
        }
        return true;
    }

    /** 给玩家发一套等待厅道具(准备/选边/快速开始/退出床)。 */
    public void giveWaitingItems(Player player) {
        WaitingItems.give(plugin, player, ready.contains(player.getUniqueId()));
    }

    /** TAB 上显示的倒计时/剩余时间。 */
    public String timeText() {
        if (state == State.PLAYING) {
            if (suddenDeathActive) {
                return "&c加时赛";
            }
            return Text.mmss((int) Math.max(0, (plugin.config().limitSeconds * 20L - playingTicks) / 20));
        }
        if (state == State.COUNTDOWN) {
            return ((countdownTicks + 19) / 20) + " 秒";
        }
        return "-";
    }


    public boolean onRejoin(Player player) {
        MatchPlayer mp = players.get(player.getUniqueId());
        if (mp == null) {
            return false;
        }
        mp.setOnline(true);
        graceDeadline.remove(player.getUniqueId());
        giveBoard(player);
        Board entry = boards.get(player.getUniqueId());
        if (entry != null) {
            player.setScoreboard(entry.scoreboard());
        }
        if (state == State.PLAYING) {
            player.setGameMode(GameMode.SURVIVAL);
            sendToSpawn(player, false);
            plugin.kit().give(player, mp.getTeam());
        } else {
            player.setGameMode(GameMode.ADVENTURE);
            sendToWaiting(player);
            if (state == State.WAITING) {
                giveWaitingItems(player);
            }
        }
        if (state != State.WAITING) {
            plugin.names().setTeamColor(player, mp.getTeam());
        }
        plugin.lang().title(player, "&a&l欢迎回来", "&f你已重新加入比赛");
        updateBoards();
        updateTabAll();
        return true;
    }

    /** 玩家掉线（不是主动退出）。 */
    public void onDisconnect(Player player) {
        MatchPlayer mp = players.get(player.getUniqueId());
        if (mp == null) {
            return;
        }
        if (state != State.PLAYING) {
            quit(player, false);
            return;
        }
        mp.setOnline(false);
        int grace = plugin.config().disconnectGrace;
        if (grace <= 0) {
            quit(player, false);
            return;
        }
        graceDeadline.put(player.getUniqueId(), matchTick + grace * 20L);
        broadcast(plugin.lang().get("game.offline-grace", "player", player.getName(), "seconds", grace));
    }

    /** 主动退出（/bridge leave、退到大堂等）。 */
    public void quit(Player player, boolean deliberate) {
        UUID uuid = player.getUniqueId();
        MatchPlayer mp = players.remove(uuid);
        if (mp == null) {
            return;
        }
        graceDeadline.remove(uuid);
        combatTags.remove(uuid);
        ready.remove(uuid);
        plugin.names().remove(player);
        // 先摘掉比赛关系，后面的计分板/TAB 刷新才会按“已离开”处理
        plugin.games().forget(uuid);
        removeBoard(player);
        plugin.score().apply(player);
        plugin.tab().update(player);
        if (state == State.PLAYING) {
            broadcast(plugin.lang().get("game.leave"));
            if (plugin.config().forfeitWhenAlone && players.isEmpty()) {
                close();
                return;
            }
            GameTeam empty = emptyTeam();
            if (empty != null && !players.isEmpty()) {
                end(empty.other(), "对手全部离开");
                return;
            }
        } else if (state == State.WAITING || state == State.COUNTDOWN) {
            if (players.isEmpty()) {
                close();
                return;
            }
            if (emptyTeam() != null && state == State.COUNTDOWN) {
                cancelCountdown("&e对方队伍人数不足，倒计时取消。");
            }
        }
        updateBoards();
        updateTabAll();
    }

    private GameTeam emptyTeam() {
        for (GameTeam team : GameTeam.values()) {
            if (playersIn(team) == 0) {
                return team;
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ 倒计时 / 开始

    public boolean canStart() {
        int red = playersIn(GameTeam.RED);
        int blue = playersIn(GameTeam.BLUE);
        if (red < 1 || blue < 1) {
            return false;
        }
        if (forced) {
            return true;
        }
        // 差一两个人也可以开(倒计时期间还能补人)，但不允许 4v4 只来 2 个人就开
        int need = Math.max(2, maxPlayers() - 1);
        return red + blue >= need;
    }

    private void beginCountdown() {
        state = State.COUNTDOWN;
        ready.clear();
        countdownTicks = plugin.config().countdown * 20;
        broadcast(plugin.lang().get("game.started-sub", "points", plugin.config().pointsToWin));
        for (MatchPlayer mp : players.values()) {
            Player player = mp.onlinePlayer();
            if (player == null) {
                continue;
            }
            // 收回等待厅道具，同时先把 id 与皮革染成队伍颜色，倒计时期间就能看到红蓝
            player.getInventory().clear();
            player.getInventory().setArmorContents(null);
            player.updateInventory();
            plugin.names().setTeamColor(player, mp.getTeam());
            plugin.lang().title(player, "&e&l战斗即将开始", "&f" + format.display() + " &7| &f先得 "
                    + plugin.config().pointsToWin + " 分");
        }
        updateBoards();
        updateTabAll();
    }

    /** 倒计时回退到等待：收回装备与队伍颜色，重新发等待厅道具。 */
    private void cancelCountdown(String message) {
        state = State.WAITING;
        countdownTicks = plugin.config().countdown * 20;
        ready.clear();
        broadcast(message);
        for (MatchPlayer mp : players.values()) {
            Player player = mp.onlinePlayer();
            if (player == null) {
                continue;
            }
            plugin.names().remove(player);
            giveWaitingItems(player);
        }
        updateBoards();
        updateTabAll();
    }

    private void start() {
        state = State.PLAYING;
        playingTicks = 0;
        roundScores[0] = 0;
        roundScores[1] = 0;
        journal = new BlockJournal(plugin, arena.id() + "-r" + (++round));
        for (MatchPlayer mp : players.values()) {
            Player player = mp.onlinePlayer();
            if (player == null) {
                continue;
            }
            player.setGameMode(GameMode.SURVIVAL);
            sendToSpawn(player, true);
            plugin.kit().give(player, mp.getTeam());
            player.setHealth(player.getMaxHealth());
            player.setFoodLevel(20);
            player.setSaturation(20.0F);
            plugin.lang().title(player, plugin.lang().get("game.started"),
                    plugin.lang().get("game.started-sub", "points", plugin.config().pointsToWin));
            sound(player, Sound.ENDERDRAGON_GROWL, 1.0F, 1.0F);
        }
        updateBoards();
        updateTabAll();
    }

    // ------------------------------------------------------------------ 每 tick

    public void tick(int delta) {
        if (state == State.CLOSED) {
            return;
        }
        matchTick += delta;
        switch (state) {
            case WAITING: {
                if (canStart() && allReady()) {
                    beginCountdown();
                }
                break;
            }
            case COUNTDOWN: {
                if (!canStart()) {
                    cancelCountdown("&e对方队伍人数不足，倒计时取消。");
                    break;
                }
                countdownTicks -= delta;
                int seconds = (countdownTicks + 19) / 20;
                if (countdownTicks % 20 == 0 || seconds <= 5) {
                    for (MatchPlayer mp : players.values()) {
                        Player player = mp.onlinePlayer();
                        if (player != null) {
                            plugin.lang().title(player,
                                    plugin.lang().get("game.countdown", "seconds", Math.max(seconds, 0)),
                                    plugin.lang().get("game.countdown-sub"));
                            sound(player, Sound.NOTE_PLING, 1.0F, seconds <= 5 ? 1.5F : 1.0F);
                        }
                    }
                }
                if (countdownTicks <= 0) {
                    start();
                }
                updateBoards();
                break;
            }
            case PLAYING: {
                playingTicks += delta;
                checkGrace();
                if (!suddenDeathActive && playingTicks >= plugin.config().limitSeconds * 20L) {
                    timeUp();
                }
                if (matchTick % 20 == 0) {
                    updateBoards();
                }
                break;
            }
            case ENDING: {
                endTicks -= delta;
                if (endTicks <= 0) {
                    finish();
                }
                break;
            }
            default:
                break;
        }
    }

    private void checkGrace() {
        if (graceDeadline.isEmpty()) {
            return;
        }
        for (UUID uuid : new ArrayList<UUID>(graceDeadline.keySet())) {
            long deadline = graceDeadline.get(uuid);
            if (matchTick < deadline) {
                continue;
            }
            graceDeadline.remove(uuid);
            MatchPlayer mp = players.get(uuid);
            if (mp == null) {
                continue;
            }
            Player player = mp.player();
            if (player != null && player.isOnline()) {
                continue;
            }
            broadcast(plugin.lang().get("game.forfeit", "player", mp.getName()));
            if (player != null && player.isOnline()) {
                quit(player, false);
            } else {
                players.remove(uuid);
                removeOffline(uuid);
                plugin.games().forget(uuid);
                GameTeam empty = emptyTeam();
                if (empty != null && !players.isEmpty()) {
                    end(empty.other(), "对手掉线");
                } else if (players.isEmpty()) {
                    close();
                }
            }
        }
    }

    private void removeOffline(UUID uuid) {
        graceDeadline.remove(uuid);
        invulEnd.remove(uuid);
        invulAnchor.remove(uuid);
        lastPortalBlock.remove(uuid);
        goalCooldown.remove(uuid);
        combatTags.remove(uuid);
    }

    // ------------------------------------------------------------------ 计分

    /** 在移动时调用，判断是否进入对面传送门。 */
    public void onMove(Player player) {
        if (state != State.PLAYING) {
            return;
        }
        MatchPlayer mp = players.get(player.getUniqueId());
        if (mp == null) {
            return;
        }
        if (isInvulnerable(player)) {
            Location anchor = invulAnchor.get(player.getUniqueId());
            if (anchor == null || !anchor.getWorld().equals(player.getWorld())
                    || anchor.distanceSquared(player.getLocation()) > 0.7D * 0.7D) {
                clearInvulnerable(player);
            }
        }
        if (player.getLocation().getY() < minY()) {
            handleVoidDeath(player);
            return;
        }
        Location location = player.getLocation();
        // 走进自家传送门：直接回到己方出生点（不得分，也不能在里面卡位）
        if (arena.inPortal(mp.getTeam(), location)) {
            returnToOwnSpawn(player);
            return;
        }
        String key = location.getWorld().getName() + ":" + location.getBlockX() + ":" + location.getBlockY() + ":"
                + location.getBlockZ();
        String last = lastPortalBlock.get(player.getUniqueId());
        if (key.equals(last)) {
            return;
        }
        lastPortalBlock.put(player.getUniqueId(), key);
        tryScore(player);
    }

    public void tryScore(Player player) {
        if (state != State.PLAYING) {
            return;
        }
        MatchPlayer mp = players.get(player.getUniqueId());
        if (mp == null) {
            return;
        }
        GameTeam defending = mp.getTeam().other();
        if (!arena.inPortal(defending, player.getLocation())) {
            return;
        }
        long now = matchTick;
        Long last = goalCooldown.get(player.getUniqueId());
        if (last != null && now - last < 60L) {
            return;
        }
        goalCooldown.put(player.getUniqueId(), now);
        score(mp.getTeam(), player);
    }

    private void score(GameTeam team, Player scorer) {
        scores[team.index()]++;
        roundScores[team.index()]++;
        plugin.stats().addGoal(scorer);
        for (MatchPlayer mp : players.values()) {
            Player player = mp.onlinePlayer();
            if (player == null) {
                continue;
            }
            plugin.lang().title(player, plugin.lang().get("game.goal"),
                    plugin.lang().get("game.goal-sub", "scorer", scorer.getName(),
                            "red", scores[0], "blue", scores[1]));
            sound(player, Sound.LEVEL_UP, 1.0F, 1.0F);
        }
        for (Player spectator : onlineSpectators()) {
            plugin.lang().title(spectator, plugin.lang().get("game.goal"),
                    plugin.lang().get("game.goal-sub", "scorer", scorer.getName(),
                            "red", scores[0], "blue", scores[1]));
            sound(spectator, Sound.LEVEL_UP, 1.0F, 1.0F);
        }
        broadcast(plugin.lang().get("game.goal-sub", "scorer", scorer.getName(),
                "red", scores[0], "blue", scores[1]));
        if (scores[team.index()] >= plugin.config().pointsToWin) {
            end(team, "率先达到 " + plugin.config().pointsToWin + " 分");
            return;
        }
        if (suddenDeathActive) {
            end(team, "加时赛绝杀");
            return;
        }
        resetRound();
    }

    /** 一分结束后重置地图与站位，比分保留。 */
    private void resetRound() {
        for (MatchPlayer mp : players.values()) {
            Player player = mp.onlinePlayer();
            if (player == null) {
                continue;
            }
            sendToSpawn(player, true);
            plugin.kit().give(player, mp.getTeam());
            player.setHealth(player.getMaxHealth());
            player.setFoodLevel(20);
            player.setSaturation(20.0F);
        }
        if (journal != null) {
            journal.restore();
        }
        combatTags.clear();
        journal = new BlockJournal(plugin, arena.id() + "-r" + (++round));
        updateBoards();
        updateTabAll();
    }

    private void timeUp() {
        if (scores[0] == scores[1]) {
            suddenDeathActive = true;
            for (MatchPlayer mp : players.values()) {
                Player player = mp.onlinePlayer();
                if (player == null) {
                    continue;
                }
                plugin.lang().title(player, plugin.lang().get("game.sudden-death"), "");
                sound(player, Sound.WITHER_SPAWN, 1.0F, 0.8F);
            }
            broadcast(plugin.lang().get("game.sudden-death"));
        } else {
            GameTeam leader = scores[0] > scores[1] ? GameTeam.RED : GameTeam.BLUE;
            end(leader, "时间到，比分领先");
        }
        updateBoards();
    }

    // ------------------------------------------------------------------ 结束

    public void end(GameTeam winning, String reason) {
        if (state == State.ENDING || state == State.CLOSED) {
            return;
        }
        this.winner = winning;
        this.winReason = reason;
        state = State.ENDING;
        endTicks = Math.max(20, plugin.config().endingSeconds * 20);

        Set<UUID> winners = new HashSet<UUID>();
        Set<UUID> losers = new HashSet<UUID>();
        Map<UUID, String> names = new HashMap<UUID, String>();
        for (MatchPlayer mp : players.values()) {
            names.put(mp.getUuid(), mp.getName());
            if (mp.getTeam() == winning) {
                winners.add(mp.getUuid());
            } else {
                losers.add(mp.getUuid());
            }
        }
        plugin.stats().addWin(winners, losers, names);

        String red = String.valueOf(scores[0]);
        String blue = String.valueOf(scores[1]);
        for (MatchPlayer mp : players.values()) {
            Player player = mp.onlinePlayer();
            if (player == null) {
                continue;
            }
            plugin.lang().title(player, plugin.lang().get("game.win", "team", winning.colored(), "reason", reason),
                    plugin.lang().get("game.win-sub", "red", red, "blue", blue));
            if (mp.getTeam() == winning) {
                sound(player, Sound.ENDERDRAGON_GROWL, 1.0F, 1.2F);
                if (plugin.config().fireworks) {
                    firework(player.getLocation());
                }
            } else {
                sound(player, Sound.GHAST_MOAN, 0.6F, 1.0F);
            }
        }
        broadcast(plugin.lang().get("game.win", "team", winning.colored(), "reason", reason));
        broadcast(plugin.lang().get("game.ending", "seconds", plugin.config().endingSeconds));
        updateBoards();
        updateTabAll();
    }

    private void finish() {
        state = State.CLOSED;
        if (journal != null) {
            journal.restore();
            journal = null;
        }
        dismissAll();
        plugin.games().onClosed(this);
    }

    /**
     * 把所有人送出比赛。
     * <p>
     * 先把玩家从比赛里摘掉，再传送：传送会同步触发 PlayerChangedWorldEvent，
     * 那时 matchOf 已经查不到这场比赛，不会在遍历中回头再改 players。
     */
    private void dismissAll() {
        List<MatchPlayer> leaving = new ArrayList<MatchPlayer>(players.values());
        ready.clear();
        players.clear();
        combatTags.clear();
        for (MatchPlayer mp : leaving) {
            plugin.games().forget(mp.getUuid());
            Player player = mp.onlinePlayer();
            if (player == null) {
                continue;
            }
            removeBoard(player);
            plugin.names().remove(player);
            player.getInventory().clear();
            player.getInventory().setArmorContents(null);
            plugin.lobby().teleport(player);
        }
        // 观战者单独送回大厅：他们不在 players 里，不能混进上面的离开列表
        List<UUID> watching = new ArrayList<UUID>(spectators.keySet());
        spectators.clear();
        for (UUID uuid : watching) {
            Player player = Bukkit.getPlayer(uuid);
            removeSpectator(uuid);
            plugin.games().forget(uuid);
            if (player == null || !player.isOnline()) {
                continue;
            }
            plugin.lang().send(player, "spectate.ended");
            plugin.lobby().teleport(player);
        }
    }

    /** 立即结束并清理（服务器关闭、管理命令、所有人退出）。 */
    public void close() {
        if (state == State.CLOSED) {
            return;
        }
        state = State.CLOSED;
        if (journal != null) {
            journal.restore();
            journal = null;
        }
        dismissAll();
        plugin.games().onClosed(this);
    }

    // ------------------------------------------------------------------ 伤害 / 建造

    public boolean canPvP(Player attacker, Player victim) {
        if (state != State.PLAYING) {
            return false;
        }
        MatchPlayer a = players.get(attacker.getUniqueId());
        MatchPlayer b = players.get(victim.getUniqueId());
        return a != null && b != null && a.getTeam() != b.getTeam();
    }

    /**
     * 玩家被击杀：全场只广播一条击杀提示，并计入击杀/死亡。
     * 只统计同一场比赛里、真正能 PvP 的双方。
     */
    public void onKill(Player killer, Player victim) {
        if (killer == null || victim == null) {
            return;
        }
        MatchPlayer killerEntry = players.get(killer.getUniqueId());
        MatchPlayer victimEntry = players.get(victim.getUniqueId());
        if (killerEntry == null || victimEntry == null || killerEntry.getTeam() == victimEntry.getTeam()) {
            return;
        }
        plugin.stats().addKill(killer);
        plugin.stats().addDeath(victim);
        broadcast(plugin.lang().get("game.kill",
                "killer", killer.getName(),
                "victim", victim.getName(),
                "killer_team", killerEntry.getTeam().colored(),
                "victim_team", victimEntry.getTeam().colored()));
    }

    /** 记录一次「A 打中 B」，用于之后 B 掉进虚空时把击杀判给 A。 */
    public void recordCombatHit(Player killer, Player victim) {
        if (killer == null || victim == null || state != State.PLAYING) {
            return;
        }
        if (!canPvP(killer, victim)) {
            return;
        }
        combatTags.put(victim.getUniqueId(), new CombatTag(killer.getUniqueId(), matchTick));
    }

    /**
     * 掉进虚空：刚被对手打过就广播「A 把 B 打下了虚空」，否则广播「B 掉进了虚空」。
     * 虚空死亡同样计入击杀/死亡，然后正常复活。
     */
    private void handleVoidDeath(Player player) {
        MatchPlayer victimEntry = players.get(player.getUniqueId());
        if (victimEntry == null) {
            return;
        }
        MatchPlayer killerEntry = null;
        CombatTag tag = combatTags.remove(player.getUniqueId());
        if (tag != null && matchTick - tag.tick <= VOID_KILL_TICKS) {
            killerEntry = players.get(tag.killer);
            if (killerEntry == null || killerEntry.getTeam() == victimEntry.getTeam()
                    || killerEntry.onlinePlayer() == null) {
                killerEntry = null;
            }
        }
        plugin.stats().addDeath(player);
        if (killerEntry != null) {
            plugin.stats().addKill(killerEntry.onlinePlayer());
            broadcast(plugin.lang().get("game.void-kill",
                    "killer", killerEntry.getName(),
                    "victim", victimEntry.getName(),
                    "killer_team", killerEntry.getTeam().colored(),
                    "victim_team", victimEntry.getTeam().colored()));
        } else {
            broadcast(plugin.lang().get("game.void",
                    "victim", victimEntry.getName(),
                    "victim_team", victimEntry.getTeam().colored()));
        }
        respawn(player);
    }

    public boolean isInvulnerable(Player player) {
        Long end = invulEnd.get(player.getUniqueId());
        return end != null && matchTick < end;
    }

    public void makeInvulnerable(Player player, int ticks) {
        invulEnd.put(player.getUniqueId(), matchTick + ticks);
        invulAnchor.put(player.getUniqueId(), player.getLocation().clone());
    }

    public void clearInvulnerable(Player player) {
        invulEnd.remove(player.getUniqueId());
        invulAnchor.remove(player.getUniqueId());
    }

    public boolean canBuild(Player player, Block block) {
        if (state != State.PLAYING) {
            return false;
        }
        MatchPlayer mp = players.get(player.getUniqueId());
        return mp != null && arena.canBuild(mp.getTeam(), block);
    }

    public boolean canBreak(Player player, Block block) {
        if (state != State.PLAYING) {
            return false;
        }
        if (players.get(player.getUniqueId()) == null) {
            return false;
        }
        return journal != null && journal.contains(block);
    }

    /** 记录放置前的原方块(由 GameListener 传入 BlockPlaceEvent 的 replaced state)。 */
    public void recordBlock(Block block, int typeId, byte data) {
        if (journal != null) {
            journal.record(block, typeId, data);
        }
    }

    /** 死亡 / 掉虚空：立刻回到己方出生点（无死亡界面）。 */
    public void respawn(Player player) {
        MatchPlayer mp = players.get(player.getUniqueId());
        if (mp == null) {
            return;
        }
        combatTags.remove(player.getUniqueId());
        sendToSpawn(player, false);
        plugin.kit().give(player, mp.getTeam());
        player.setHealth(player.getMaxHealth());
        player.setFoodLevel(20);
        player.setSaturation(20.0F);
        player.setFireTicks(0);
        player.setFallDistance(0.0F);
        makeInvulnerable(player, plugin.config().invulnerableTicks);
        plugin.lang().send(player, "game.respawn");
        sound(player, Sound.CLICK, 1.0F, 1.4F);
        updateBoards();
    }

    /** 进入自家传送门：回到己方出生点。 */
    private void returnToOwnSpawn(Player player) {
        sendToSpawn(player, false);
        plugin.lang().send(player, "game.own-portal");
        sound(player, Sound.ENDERMAN_TELEPORT, 0.6F, 1.2F);
    }

    /** 玩家所在队伍的出生点（用于原版重生事件）。 */
    public Location teamSpawnLocation(Player player) {
        MatchPlayer mp = players.get(player.getUniqueId());
        if (mp == null) {
            return null;
        }
        Point spawn = arena.spawn(mp.getTeam(), 0);
        return spawn == null ? null : spawn.toLocation();
    }

    public int minY() {
        int min = arena.minY();
        return min > 0 ? min : plugin.config().defaultMinY;
    }

    // ------------------------------------------------------------------ 传送 / 面板

    private void sendToSpawn(Player player, boolean resetHealth) {
        MatchPlayer mp = players.get(player.getUniqueId());
        if (mp == null) {
            return;
        }
        GameTeam team = mp.getTeam();
        int cursor = spawnCursor.containsKey(team) ? spawnCursor.get(team) : 0;
        Point spawn = arena.spawn(team, cursor);
        spawnCursor.put(team, cursor + 1);
        if (spawn != null) {
            spawn.teleport(player);
        }
        player.setFireTicks(0);
        player.setFallDistance(0.0F);
        if (resetHealth) {
            player.setHealth(player.getMaxHealth());
        }
        makeInvulnerable(player, plugin.config().invulnerableTicks);
    }

    private void sendToWaiting(Player player) {
        Point spawn = arena.waitingSpawn();
        if (spawn == null) {
            spawn = arena.spectatorSpawn();
        }
        if (spawn != null) {
            spawn.teleport(player);
        }
        player.setHealth(player.getMaxHealth());
        player.setFoodLevel(20);
    }

    private void giveBoard(Player player) {
        if (!plugin.config().boardEnabled) {
            return;
        }
        Board board = new Board(player, plugin.config().boardTitle);
        boards.put(player.getUniqueId(), board);
        updateBoard(player, board);
    }

    private void removeBoard(Player player) {
        Board board = boards.remove(player.getUniqueId());
        if (board != null) {
            board.remove();
        }
    }

    private void updateBoard(Player player, Board board) {
        MatchPlayer mp = players.get(player.getUniqueId());
        if (mp == null) {
            return;
        }
        String time = suddenDeathActive ? "&c加时" : Text.mmss((int) ((plugin.config().limitSeconds * 20L - playingTicks) / 20));
        int line = 0;
        board.setLine(line++, "&7&m                        ");
        board.setLine(line++, "&c红队 &f" + scores[0] + " &7- &f" + scores[1] + " &9蓝队");
        board.setLine(line++, "&7&m                        ");
        board.setLine(line++, "&f地图: &e" + arena.display());
        board.setLine(line++, "&f模式: &e" + format.display());
        board.setLine(line++, "&f状态: &e" + state.display());
        board.setLine(line++, "&f时间: &a" + time);
        board.setLine(line++, "&7&m                        ");
        board.setLine(line++, "&f你的队伍: " + mp.getTeam().colored());
        board.setLine(line++, "&f目标: &e" + plugin.config().pointsToWin + " 分");
        board.setLine(line++, "&7&m                        ");
        board.setLine(line++, "&e/bridge leave 退出");
        for (int i = line; i < 15; i++) {
            board.removeLine(i);
        }
    }

    public void updateBoards() {
        for (Map.Entry<UUID, Board> entry : boards.entrySet()) {
            Player player = Bukkit.getPlayer(entry.getKey());
            if (player != null && player.isOnline()) {
                updateBoard(player, entry.getValue());
            }
        }
        updateSpectatorBoards();
    }

    /** TAB 的页眉页脚统一交给 TabService 生成（它知道大厅/排队/等待/准备/比赛/结算全部状态）。 */
    public void updateTabAll() {
        for (MatchPlayer mp : players.values()) {
            Player player = mp.onlinePlayer();
            if (player != null) {
                plugin.tab().update(player);
            }
        }
        for (Player spectator : onlineSpectators()) {
            plugin.tab().update(spectator);
        }
    }

    private List<Player> onlineSpectators() {
        List<Player> list = new ArrayList<Player>();
        for (UUID uuid : spectators.keySet()) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null && player.isOnline()) {
                list.add(player);
            }
        }
        return list;
    }

    // ------------------------------------------------------------------ 工具

    public void broadcast(String message) {
        for (MatchPlayer mp : players.values()) {
            Player player = mp.onlinePlayer();
            if (player != null) {
                player.sendMessage(plugin.lang().prefix() + Text.color(message));
            }
        }
        for (Player spectator : onlineSpectators()) {
            spectator.sendMessage(plugin.lang().prefix() + Text.color(message));
        }
    }

    private void sound(Player player, Sound sound, float volume, float pitch) {
        try {
            player.playSound(player.getLocation(), sound, volume, pitch);
        } catch (Throwable ignored) {
        }
    }

    private void firework(Location location) {
        try {
            Firework firework = location.getWorld().spawn(location, Firework.class);
            FireworkMeta meta = firework.getFireworkMeta();
            meta.addEffect(FireworkEffect.builder().withColor(Color.RED, Color.BLUE).with(FireworkEffect.Type.BALL)
                    .trail(true).build());
            meta.setPower(1);
            firework.setFireworkMeta(meta);
        } catch (Throwable ignored) {
        }
    }

    private GameTeam pickTeam(GameTeam preferred) {
        int red = playersIn(GameTeam.RED);
        int blue = playersIn(GameTeam.BLUE);
        if (preferred != null && playersIn(preferred) < format.teamSize()) {
            return preferred;
        }
        if (red <= blue) {
            return GameTeam.RED;
        }
        return GameTeam.BLUE;
    }

    /** 让队伍人数尽量平衡（开局前调用）。 */
    public void balance() {
        if (!plugin.config().forceBalance) {
            return;
        }
        while (playersIn(GameTeam.RED) - playersIn(GameTeam.BLUE) > 1) {
            if (!moveOne(GameTeam.RED, GameTeam.BLUE)) {
                break;
            }
        }
        while (playersIn(GameTeam.BLUE) - playersIn(GameTeam.RED) > 1) {
            if (!moveOne(GameTeam.BLUE, GameTeam.RED)) {
                break;
            }
        }
    }

    private boolean moveOne(GameTeam from, GameTeam to) {
        for (MatchPlayer mp : players.values()) {
            if (mp.getTeam() == from && playersIn(to) < format.teamSize()) {
                mp.setTeam(to);
                Player player = mp.onlinePlayer();
                if (player != null) {
                    sendToWaiting(player);
                    giveWaitingItems(player);
                }
                return true;
            }
        }
        return false;
    }

    /** 一次命中的记录：谁打的、什么时候打的。 */
    private static final class CombatTag {
        private final UUID killer;
        private final long tick;

        private CombatTag(UUID killer, long tick) {
            this.killer = killer;
            this.tick = tick;
        }
    }
}
