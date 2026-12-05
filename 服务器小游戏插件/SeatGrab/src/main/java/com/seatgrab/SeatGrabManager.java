package com.seatgrab;

import com.hub.api.ArcadeBridge;
import com.hub.api.GameState;
import com.hub.api.HubAPI;
import com.hub.data.PlayerStats;
import com.hub.diagnostics.Failures;
import com.hub.room.RoomContext;
import com.hub.session.EndReason;
import com.hub.util.Chat;
import com.hub.util.LiveSidebar;
import com.hub.util.StartCountdown;
import com.hub.util.Top3;
import com.hub.util.WaitCountdown;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.DyeColor;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;
import org.bukkit.util.Vector;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

/**
 * 抢位占座：把背包放进展示框抢座位，座位离讲台越近分数越高；
 * 固定回合数结束后按总积分排名。可以用击退笔击退别人、空手偷走别人框里的背包，
 * 被偷的背包可以按住右键蓄力扔远（被击退笔打中则原地掉落）。
 *
 * <p>本轮没把背包放进展示框的玩家不会淘汰，只会在回合结束时吃一个纯视觉爆炸效果、本回合 0 分。
 */
public final class SeatGrabManager {

    public static final String GAME = "抢位占座";
    public static final String ARENA = "主场地";
    public static final String ARCADE_KEY = "seatgrab";

    private static final String GLOW_PREFIX = "sg_";

    private static final List<DyeColor> BAG_COLORS = List.of(
            DyeColor.RED, DyeColor.ORANGE, DyeColor.YELLOW, DyeColor.LIME,
            DyeColor.GREEN, DyeColor.CYAN, DyeColor.LIGHT_BLUE, DyeColor.BLUE,
            DyeColor.PURPLE, DyeColor.MAGENTA, DyeColor.PINK, DyeColor.WHITE,
            DyeColor.LIGHT_GRAY, DyeColor.GRAY, DyeColor.BROWN, DyeColor.BLACK);

    private static final List<String> DEFAULT_ROUND_NAMES = List.of("大一", "大二", "大三", "大四", "大五", "大六");

    public enum State {
        WAITING, RUNNING, ENDING
    }

    /** 一排的配置：离讲台的最大水平距离、本回合可用座位数、该排每个座位的分数。 */
    private static final class ScoreRow {
        final double maxDistance;
        final int seats;
        final int score;

        ScoreRow(double maxDistance, int seats, int score) {
            this.maxDistance = maxDistance;
            this.seats = Math.max(0, seats);
            this.score = Math.max(0, score);
        }
    }

    /** 非座位展示框里随机摆放的物品（material + 显示名 + 权重 + 最少出现个数）。 */
    private static final class PlaceholderItem {
        final Material material;
        final String name;
        final int weight;
        final int minCount;

        PlaceholderItem(Material material, String name, int weight, int minCount) {
            this.material = material;
            this.name = name;
            this.weight = Math.max(0, weight);
            this.minCount = Math.max(0, minCount);
        }
    }

    private final SeatGrabPlugin plugin;
    private final String roomId;
    private final SeatGrabArena arena;
    private final LiveSidebar liveSidebar;
    private final WaitCountdown countdown;
    private final Random random = new Random();

    private final NamespacedKey bagKey;
    private final NamespacedKey bagOwnerKey;
    private final NamespacedKey bagColorKey;
    private final NamespacedKey penKey;
    private final NamespacedKey returnKey;
    private final NamespacedKey startKey;

    private final Set<UUID> waiting = new LinkedHashSet<>();
    private final Set<UUID> playing = new LinkedHashSet<>();
    /** 死亡/主动退出的旁观者；积分制下不会再因为没抢到座位而进入这里。 */
    private final Set<UUID> eliminated = new LinkedHashSet<>();

    private final Map<UUID, DyeColor> colors = new HashMap<>();
    /** 所有参与者的总积分（含已死亡的旁观者；主动退出会移除）。 */
    private final Map<UUID, Integer> scores = new LinkedHashMap<>();
    /** 本回合每个可用座位对应的排与分数。 */
    private final Map<ItemFrame, Integer> seatRows = new LinkedHashMap<>();
    private final Map<ItemFrame, Integer> seatPoints = new LinkedHashMap<>();

    /** 手里拿着别人背包的玩家 → 背包所属玩家。 */
    private final Map<UUID, UUID> carrying = new LinkedHashMap<>();
    /** 正在按住右键蓄力的玩家 → 开始蓄力的 tick。 */
    private final Map<UUID, Long> charging = new HashMap<>();
    private final Set<UUID> chargeConfirmed = new LinkedHashSet<>();
    /** 掉在地上的背包（可被失主捡回）。 */
    private final Map<UUID, Item> droppedBags = new LinkedHashMap<>();
    private final Map<UUID, Long> lastPenHit = new HashMap<>();

    private final List<ItemFrame> frames = new ArrayList<>();
    private final List<ItemFrame> seatFrames = new ArrayList<>();

    private final Map<UUID, Team> glowing = new HashMap<>();
    private SeatGrabSession session;
    private boolean roundActive;
    private boolean soloTest;
    private int round;
    private int seatsThisRound;
    private int secondsLeft;
    private int roundTicks;

    private StartCountdown startCountdown;
    private BukkitTask gameTask;
    private BukkitTask roundTask;
    private BukkitTask endTask;
    private Runnable reportResult;
    private boolean shuttingDown;

    private World pvpWorld;
    private boolean savedPvp;
    private boolean hasSavedPvp;

    SeatGrabManager(SeatGrabPlugin plugin, String roomId) {
        this.plugin = plugin;
        this.roomId = roomId;
        this.arena = new SeatGrabArena(plugin);
        this.liveSidebar = new LiveSidebar(plugin);
        this.bagKey = new NamespacedKey(plugin, "bag");
        this.bagOwnerKey = new NamespacedKey(plugin, "bag-owner");
        this.bagColorKey = new NamespacedKey(plugin, "bag-color");
        this.penKey = new NamespacedKey(plugin, "pen");
        this.returnKey = new NamespacedKey(plugin, "return_item");
        this.startKey = new NamespacedKey(plugin, "start_item");
        this.countdown = new WaitCountdown(plugin, new WaitCountdown.Host() {
            @Override
            public Collection<UUID> waitingPlayers() {
                return new ArrayList<>(waiting);
            }

            @Override
            public int minPlayers() {
                return SeatGrabManager.this.minPlayers();
            }

            @Override
            public int maxPlayers() {
                return SeatGrabManager.this.maxPlayers();
            }

            @Override
            public boolean hasOpQueued() {
                for (UUID id : waiting) {
                    Player p = Bukkit.getPlayer(id);
                    if (p != null && p.hasPermission("seatgrab.admin")) {
                        return true;
                    }
                }
                return false;
            }

            @Override
            public void onTick(long secondsLeft) {
                for (UUID id : waiting) {
                    Player p = Bukkit.getPlayer(id);
                    if (p != null) {
                        Chat.actionBar(p, "&7等待中 &7| &f开始倒计时 &e" + secondsLeft + "s");
                    }
                }
            }

            @Override
            public void onMessage(String message) {
                for (UUID id : waiting) {
                    Player p = Bukkit.getPlayer(id);
                    if (p != null) {
                        Chat.send(p, message);
                    }
                }
            }

            @Override
            public void onStart() {
                startGame(false);
            }
        });
    }

    // ---------- 配置 ----------

    private int cfgInt(String key, int def) {
        return plugin.getConfig().getInt(key, def);
    }

    private double cfgDouble(String key, double def) {
        return plugin.getConfig().getDouble(key, def);
    }

    private String cfgString(String key, String def) {
        String value = plugin.getConfig().getString(key, def);
        return value == null ? def : value;
    }

    public int minPlayers() {
        return Math.max(2, cfgInt("min-players", 2));
    }

    public int maxPlayers() {
        return Math.max(minPlayers(), Math.min(16, cfgInt("max-players", 16)));
    }

    private int roundSeconds() {
        return Math.max(10, cfgInt("round-seconds", 45));
    }

    private int roundEndDelayTicks() {
        return Math.max(1, cfgInt("round-end-delay-seconds", 4)) * 20;
    }

    private int endDelayTicks() {
        return Math.max(1, cfgInt("end-delay-seconds", 5)) * 20;
    }

    /** 固定回合数，1~6（对应大一~大六）。 */
    public int totalRounds() {
        return Math.max(1, Math.min(6, cfgInt("rounds.total", 4)));
    }

    private List<String> roundNames() {
        List<String> names = plugin.getConfig().getStringList("rounds.names");
        return names.isEmpty() ? DEFAULT_ROUND_NAMES : names;
    }

    public String roundName(int index) {
        List<String> names = roundNames();
        if (index >= 1 && index <= names.size()) {
            return names.get(index - 1);
        }
        if (index >= 1 && index <= 6) {
            return "大" + chineseNumber(index);
        }
        return "第" + index + "回合";
    }

    private String roundSubtitle(int index) {
        List<String> subtitles = plugin.getConfig().getStringList("rounds.subtitles");
        if (index >= 1 && index <= subtitles.size()) {
            String text = subtitles.get(index - 1);
            if (text != null && !text.isBlank()) {
                return text;
            }
        }
        return cfgString("messages.round-subtitle", "&f把背包放进离讲台更近的展示框");
    }

    private String chineseNumber(int number) {
        return switch (number) {
            case 1 -> "一";
            case 2 -> "二";
            case 3 -> "三";
            case 4 -> "四";
            case 5 -> "五";
            case 6 -> "六";
            default -> String.valueOf(number);
        };
    }

    /** 排配置：按 max-distance 从小到大；每个排配置本回合可用座位数与分数。 */
    private List<ScoreRow> scoreRows() {
        List<ScoreRow> rows = new ArrayList<>();
        for (Map<?, ?> map : plugin.getConfig().getMapList("score.rows")) {
            double maxDistance = number(map.get("max-distance"), 9999.0);
            int seats = (int) Math.round(number(map.get("seats"), 0));
            int score = (int) Math.round(number(map.get("score"), 0));
            rows.add(new ScoreRow(maxDistance <= 0 ? 9999.0 : maxDistance, seats, score));
        }
        if (rows.isEmpty()) {
            rows.add(new ScoreRow(6.0, 1, 5));
            rows.add(new ScoreRow(12.0, 3, 3));
            rows.add(new ScoreRow(9999.0, 5, 1));
        }
        rows.sort(Comparator.comparingDouble(row -> row.maxDistance));
        return rows;
    }

    private double number(Object value, double def) {
        if (value instanceof Number number) {
            return number.doubleValue();
        }
        if (value instanceof String text) {
            try {
                return Double.parseDouble(text.trim());
            } catch (NumberFormatException ignored) {
                return def;
            }
        }
        return def;
    }

    private int rowIndexFor(List<ScoreRow> rows, double distance) {
        for (int i = 0; i < rows.size(); i++) {
            if (distance <= rows.get(i).maxDistance) {
                return i;
            }
        }
        return rows.size() - 1;
    }

    private String rowLabel(int index, int rowCount) {
        String base = "第" + (index + 1) + "排";
        return index >= rowCount - 1 ? base + "及以后" : base;
    }

    private int maxChargeTicks() {
        return (int) Math.round(Math.max(0.5, cfgDouble("charge.max-seconds", 2.0)) * 20.0);
    }

    private double chargeMinSpeed() {
        return Math.max(0.1, cfgDouble("charge.min-speed", 0.6));
    }

    private double chargeMaxSpeed() {
        return Math.max(chargeMinSpeed(), cfgDouble("charge.max-speed", 1.9));
    }

    private double chargeUp() {
        return Math.max(0.0, cfgDouble("charge.up", 0.25));
    }

    private double penHorizontal() {
        return Math.max(0.1, cfgDouble("pen.knockback-horizontal", 1.05));
    }

    private double penVertical() {
        return Math.max(0.0, cfgDouble("pen.knockback-vertical", 0.42));
    }

    private int penCooldownTicks() {
        return Math.max(0, cfgInt("pen.cooldown-ticks", 10));
    }

    /** 自己背包已放进展示框时是否禁止偷别人的背包（默认关闭）。 */
    private boolean blockStealWhenSeated() {
        return plugin.getConfig().getBoolean("steal.block-when-seated", false);
    }

    // ---------- 生命周期 ----------

    public void load() {
        ensureDefaults();
        arena.load();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            HubAPI.registerGame(GAME, GAME, "BUNDLE", "e");
            reportArena();
        }, 40L);
        plugin.getLogger().info("场地" + (arena.ready() ? "已配置" : "未配置（缺 " + arena.missing() + "）")
                + "：" + arena.sizeText() + "。");
    }

    private void ensureDefaults() {
        boolean changed = false;
        changed |= setDefault("min-players", 2);
        changed |= setDefault("max-players", 16);
        changed |= setDefault("round-seconds", 45);
        changed |= setDefault("round-end-delay-seconds", 4);
        changed |= setDefault("end-delay-seconds", 5);
        changed |= setDefault("rounds.total", 4);
        changed |= setDefault("rounds.names", new ArrayList<>(DEFAULT_ROUND_NAMES));
        changed |= setDefault("rounds.subtitles", new ArrayList<>(List.of(
                "&f第一回合：把背包放进离讲台最近的展示框",
                "&f第二回合：靠近讲台的座位分数更高",
                "&f第三回合：可以用击退笔抢走别人的背包",
                "&f第四回合：最后一回合，冲刺最高分",
                "&f第五回合：加时赛，把背包放稳",
                "&f第六回合：最终回合，别被击退")));
        if (!plugin.getConfig().isSet("score.rows")) {
            List<Map<String, Object>> rows = new ArrayList<>();
            rows.add(rowDefaults(6.0, 1, 5));
            rows.add(rowDefaults(12.0, 3, 3));
            rows.add(rowDefaults(9999.0, 5, 1));
            plugin.getConfig().set("score.rows", rows);
            changed = true;
        }
        if (!plugin.getConfig().isSet("placeholder-items")) {
            List<Map<String, Object>> items = new ArrayList<>();
            items.add(placeholderDefaults("BUNDLE", "&f被黏在桌子上的书包", 3, 1));
            items.add(placeholderDefaults("POTION", "&b水壶", 2, 1));
            items.add(placeholderDefaults("LEATHER_CHESTPLATE", "&6衣服", 2, 1));
            items.add(placeholderDefaults("WRITABLE_BOOK", "&e课本", 2, 1));
            items.add(placeholderDefaults("PAPER", "&f食品包装袋", 3, 1));
            plugin.getConfig().set("placeholder-items", items);
            changed = true;
        }
        // 老配置补齐 weight / min-count 字段（缺省行为保持原来的均匀随机）
        List<Map<?, ?>> configuredPlaceholders = plugin.getConfig().getMapList("placeholder-items");
        if (!configuredPlaceholders.isEmpty()) {
            boolean migratedPlaceholders = false;
            List<Map<String, Object>> updated = new ArrayList<>();
            for (Map<?, ?> raw : configuredPlaceholders) {
                Map<String, Object> map = new LinkedHashMap<>();
                for (Map.Entry<?, ?> entry : raw.entrySet()) {
                    map.put(String.valueOf(entry.getKey()), entry.getValue());
                }
                if (!map.containsKey("weight")) {
                    map.put("weight", 1);
                    migratedPlaceholders = true;
                }
                if (!map.containsKey("min-count")) {
                    map.put("min-count", 0);
                    migratedPlaceholders = true;
                }
                updated.add(map);
            }
            if (migratedPlaceholders) {
                plugin.getConfig().set("placeholder-items", updated);
                changed = true;
            }
        }
        changed |= setDefault("pen.knockback-horizontal", 1.05);
        changed |= setDefault("pen.knockback-vertical", 0.42);
        changed |= setDefault("pen.cooldown-ticks", 10);
        changed |= setDefault("steal.block-when-seated", false);
        changed |= setDefault("charge.max-seconds", 2.0);
        changed |= setDefault("charge.min-speed", 0.6);
        changed |= setDefault("charge.max-speed", 1.9);
        changed |= setDefault("charge.up", 0.25);
        changed |= setDefault("arena.scan-height", 10);
        changed |= setDefault("arena.podium-axis", "z");
        changed |= setDefault("messages.round-title", "&6&l{name}");
        changed |= setDefault("messages.round-subtitle", "&f把背包放进离讲台更近的展示框");
        changed |= setDefault("messages.round-end-title", "&e&l{name} 结束");
        changed |= setDefault("messages.round-end-subtitle", "&f本回合得分已结算，准备下一回合");
        changed |= setDefault("sidebar.enabled", true);
        changed |= setDefault("sidebar.title", "&e&l抢位占座");
        if (changed) {
            plugin.saveConfig();
        }
    }

    private Map<String, Object> rowDefaults(double maxDistance, int seats, int score) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("max-distance", maxDistance);
        map.put("seats", seats);
        map.put("score", score);
        return map;
    }

    private Map<String, Object> placeholderDefaults(String material, String name, int weight, int minCount) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("material", material);
        map.put("name", name);
        map.put("weight", weight);
        map.put("min-count", minCount);
        return map;
    }

    private boolean setDefault(String path, Object value) {
        if (plugin.getConfig().isSet(path)) {
            return false;
        }
        plugin.getConfig().set(path, value);
        return true;
    }

    public void reload() {
        if (state() == State.WAITING) {
            inRoom(arena::load);
            reportArena();
        }
    }

    private void inRoom(Runnable action) {
        if (roomId == null) {
            action.run();
            return;
        }
        RoomContext.pushRoom(roomId);
        try {
            action.run();
        } finally {
            RoomContext.popRoom();
        }
    }

    public void shutdown() {
        shuttingDown = true;
        if (session != null) {
            session.end(EndReason.ADMIN_STOP);
        } else {
            liveSidebar.dispose();
            plugin.forgetRoom(roomId);
        }
    }

    private StartCountdown startCountdown() {
        if (startCountdown == null) {
            startCountdown = new StartCountdown(plugin);
        }
        return startCountdown;
    }

    // ---------- 加入 / 离开 ----------

    public void join(Player player) {
        UUID id = player.getUniqueId();
        if (state() != State.WAITING) {
            Chat.send(player, "&c对局正在进行中，请等这一局结束后再加入。");
            return;
        }
        if (waiting.contains(id)) {
            Chat.send(player, "&e你已经在等待队列中。");
            return;
        }
        if (waiting.size() >= maxPlayers()) {
            Chat.send(player, "&c等待队列已满（" + maxPlayers() + " 人）。");
            return;
        }
        if (!arena.ready()) {
            Chat.send(player, "&c场地还没配置完整（缺 " + arena.missing() + "），请联系管理员。");
            return;
        }
        if (session == null) {
            session = new SeatGrabSession(plugin, this, roomId);
        }
        if (!session.join(player)) {
            Chat.send(player, "&c请先退出正在参与的对局。");
            return;
        }
        waiting.add(id);
        clearPlayer(player);
        player.setGameMode(GameMode.ADVENTURE);
        player.teleport(arena.lobby());
        giveWaitItems(player);
        HubAPI.setGame(id, GAME);
        HubAPI.announceJoin(plugin.getName(), player.getName());
        Chat.send(player, "&a已加入" + GAME + "等待队列 &7(" + waiting.size() + "/" + maxPlayers() + ")");
        Chat.send(player, "&7人数达到 &f" + minPlayers() + " &7后自动倒计时开始。");
        countdown.update();
        reportArena();
    }

    public void leave(Player player, boolean silent) {
        UUID id = player.getUniqueId();
        boolean wasWaiting = waiting.remove(id);
        boolean wasPlaying = playing.remove(id);
        boolean wasEliminated = eliminated.remove(id);
        if (!wasWaiting && !wasPlaying && !wasEliminated) {
            if (!silent) {
                Chat.send(player, "&e你不在此游戏中。");
            }
            return;
        }
        if (wasPlaying && (carrying.containsKey(id) || charging.containsKey(id))) {
            dropCarriedBag(player);
        }
        freeFrameOf(id);
        carrying.remove(id);
        charging.remove(id);
        chargeConfirmed.remove(id);
        colors.remove(id);
        scores.remove(id);
        lastPenHit.remove(id);
        clearPlayer(player);
        HubAPI.clearGame(id);
        player.setGameMode(GameMode.SURVIVAL);
        removeFromSession(player);
        if (!silent) {
            HubAPI.teleportToLobby(player);
            Chat.send(player, "&e你已离开" + GAME + "。");
        }
    }

    public void handleQuit(Player player) {
        UUID id = player.getUniqueId();
        boolean wasWaiting = waiting.remove(id);
        boolean wasPlaying = playing.remove(id);
        boolean wasEliminated = eliminated.remove(id);
        if (!wasWaiting && !wasPlaying && !wasEliminated) {
            return;
        }
        if (wasPlaying && (carrying.containsKey(id) || charging.containsKey(id))) {
            dropCarriedBag(player);
        }
        freeFrameOf(id);
        carrying.remove(id);
        charging.remove(id);
        chargeConfirmed.remove(id);
        colors.remove(id);
        scores.remove(id);
        lastPenHit.remove(id);
        // 退出时清掉局内道具，避免背包/击退笔被写进玩家存档
        player.getInventory().clear();
        player.getInventory().setArmorContents(new ItemStack[4]);
        clearExpBar(player);
        removeFromSession(player);
    }

    private void removeFromSession(Player player) {
        if (session == null) {
            return;
        }
        session.leave(player);
        if (session == null) {
            return;
        }
        if (state() == State.RUNNING && playing.isEmpty()) {
            abortMatch("没有玩家了");
        } else if (state() == State.WAITING) {
            countdown.update();
        }
        updateSidebar();
        reportArena();
    }

    // ---------- 开局 ----------

    public void startGame(boolean force) {
        if (state() != State.WAITING) {
            return;
        }
        if (!arena.ready()) {
            broadcastWaiting("&c场地未配置完整（缺 " + arena.missing() + "），无法开始。");
            return;
        }
        int need = force ? 1 : minPlayers();
        if (waiting.size() < need) {
            broadcastWaiting("&c至少需要 " + need + " 名玩家才能开始。");
            return;
        }
        if (startCountdown().begin("main", new ArrayList<>(waiting), () -> startGame(force))) {
            return;
        }
        beginMatch(force);
    }

    private void beginMatch(boolean force) {
        countdown.cancel();
        playing.clear();
        eliminated.clear();
        colors.clear();
        scores.clear();
        seatRows.clear();
        seatPoints.clear();
        carrying.clear();
        charging.clear();
        chargeConfirmed.clear();
        lastPenHit.clear();
        round = 0;
        roundActive = false;
        soloTest = false;
        for (UUID id : new ArrayList<>(waiting)) {
            Player player = Bukkit.getPlayer(id);
            if (player != null && player.isOnline()) {
                playing.add(id);
            }
        }
        waiting.clear();
        if (playing.isEmpty()) {
            countdown.update();
            reportArena();
            return;
        }
        soloTest = force && playing.size() == 1 && session.parent() == null;
        assignColors();
        for (UUID id : playing) {
            scores.put(id, 0);
        }
        scanFrames();
        if (frames.isEmpty()) {
            String message = "&c场地里没有检测到展示框，无法开始。请管理员在 pos1/pos2 范围内放好展示框。";
            for (UUID id : playing) {
                Player player = Bukkit.getPlayer(id);
                if (player != null) {
                    Chat.send(player, message);
                }
            }
            waiting.addAll(playing);
            playing.clear();
            reportArena();
            countdown.update();
            return;
        }
        lockChunks();
        enableWorldPvp();
        session.start();
        beginRound();
    }

    private void assignColors() {
        List<DyeColor> pool = new ArrayList<>(BAG_COLORS);
        Collections.shuffle(pool, random);
        int index = 0;
        for (UUID id : playing) {
            colors.put(id, pool.get(index++ % pool.size()));
        }
    }

    private void beginRound() {
        if (state() != State.RUNNING) {
            return;
        }
        round++;
        if (round > totalRounds()) {
            settleByScore();
            return;
        }
        if (playing.isEmpty()) {
            settleByScore();
            return;
        }
        lastPenHit.clear();
        clearCarries();
        clearDroppedBags();
        resetFrames();
        if (seatFrames.isEmpty()) {
            abortMatch("没有可用座位，请检查讲台位置和 score.rows 配置");
            return;
        }
        seatsThisRound = seatFrames.size();
        secondsLeft = roundSeconds();
        roundTicks = 0;
        roundActive = true;

        List<Location> spawns = new ArrayList<>(arena.spawns());
        Collections.shuffle(spawns, random);
        int index = 0;
        for (UUID id : new ArrayList<>(playing)) {
            Player player = Bukkit.getPlayer(id);
            if (player == null || !player.isOnline()) {
                playing.remove(id);
                scores.remove(id);
                continue;
            }
            Location spawn = spawns.isEmpty() ? arena.randomSpawn(random) : spawns.get(index++ % spawns.size());
            clearPlayer(player);
            player.setGameMode(GameMode.ADVENTURE);
            player.setHealth(20.0);
            player.setFoodLevel(20);
            player.setSaturation(20.0f);
            player.setWalkSpeed(0.2f);
            player.setFireTicks(0);
            player.setFallDistance(0f);
            if (spawn != null) {
                player.teleport(spawn);
            }
            player.getInventory().setItem(0, bagItem(id));
            player.getInventory().setItem(1, penItem());
            player.getInventory().setHeldItemSlot(0);
            HubAPI.setPlaying(id, GAME);
        }
        if (playing.isEmpty()) {
            settleByScore();
            return;
        }

        String name = roundName(round);
        String title = cfgString("messages.round-title", "&6&l{name}").replace("{name}", name);
        String subtitle = roundSubtitle(round);
        for (UUID id : allPlayers()) {
            Player player = Bukkit.getPlayer(id);
            if (player != null) {
                Chat.title(player, title, subtitle, 2);
                player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BELL, 1.0f, 1.2f);
            }
        }
        broadcastGame("&e" + name + " 开始：&f座位 &e" + seatsThisRound
                + " &f个，共 &e" + playing.size() + " &f人，离讲台越近分越高。");
        updateSidebar();
        updateActionBar();
        reportArena();
        if (gameTask == null) {
            gameTask = session.track(Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L));
        }
    }

    // ---------- 主循环 ----------

    private void tick() {
        if (state() != State.RUNNING || !roundActive) {
            return;
        }
        roundTicks++;
        tickCharging();
        if (roundTicks % 20 == 0) {
            secondsLeft--;
            keepPlayersInside();
            updateSidebar();
            updateActionBar();
            if (secondsLeft <= 0) {
                secondsLeft = 0;
                endRound();
                return;
            }
        } else if (roundTicks % 10 == 0) {
            updateActionBar();
        }
    }

    /** 跑出场地 / 掉下去的人拉回场地内，避免整局在场地外躲着。 */
    private void keepPlayersInside() {
        for (UUID id : new ArrayList<>(playing)) {
            Player player = Bukkit.getPlayer(id);
            if (player == null || !player.isOnline()) {
                continue;
            }
            Location location = player.getLocation();
            boolean outside = !arena.contains(location)
                    || location.getY() < arena.groundY() - 20
                    || location.getWorld() == null
                    || !location.getWorld().getName().equals(arena.worldName());
            if (!outside) {
                continue;
            }
            Location back = arena.randomSpawn(random);
            if (back != null) {
                player.teleport(back);
                player.setFallDistance(0f);
                player.setVelocity(new Vector(0, 0, 0));
                Chat.actionBar(player, "&c已把你拉回场地内");
            }
        }
    }

    private void endRound() {
        if (state() != State.RUNNING || !roundActive) {
            return;
        }
        roundActive = false;
        cancelGameTask();
        clearCarries();

        Map<UUID, Integer> gains = new LinkedHashMap<>();
        Map<UUID, Integer> rows = new LinkedHashMap<>();
        for (ItemFrame frame : seatFrames) {
            UUID owner = bagOwner(frame.getItem());
            if (owner == null || !playing.contains(owner) || !scores.containsKey(owner)) {
                continue;
            }
            int points = seatPoints.getOrDefault(frame, 0);
            gains.merge(owner, points, Integer::sum);
            rows.put(owner, seatRows.getOrDefault(frame, 0));
        }
        int rowCount = scoreRows().size();
        for (UUID id : new ArrayList<>(playing)) {
            Player player = Bukkit.getPlayer(id);
            if (player == null || !player.isOnline()) {
                continue;
            }
            int gain = gains.getOrDefault(id, 0);
            scores.merge(id, gain, Integer::sum);
            if (gain > 0) {
                Chat.sendTitled(player, "&a本回合 +" + gain + " 分 &7("
                        + rowLabel(rows.getOrDefault(id, 0), rowCount) + ") &7总分 &e" + scores.get(id));
            } else {
                explosionEffect(player);
                Chat.sendTitled(player, "&c本回合 0 分 &7(背包没放进展示框)");
            }
        }
        broadcastGains(gains);

        String name = roundName(round);
        String endTitle = cfgString("messages.round-end-title", "&e&l{name} 结束").replace("{name}", name);
        String endSubtitle = round >= totalRounds()
                ? "&f全部回合结束，正在统计最终积分…"
                : cfgString("messages.round-end-subtitle", "&f本回合得分已结算，准备下一回合");
        for (UUID id : allPlayers()) {
            Player player = Bukkit.getPlayer(id);
            if (player != null) {
                Chat.title(player, endTitle, endSubtitle, 2);
            }
        }

        clearRoundField();
        updateSidebar();
        updateActionBar();
        reportArena();

        if (round >= totalRounds()) {
            settleByScore();
            return;
        }
        roundTask = session.track(Bukkit.getScheduler().runTaskLater(plugin, () -> {
            roundTask = null;
            if (state() == State.RUNNING) {
                beginRound();
            }
        }, roundEndDelayTicks()));
    }

    private void broadcastGains(Map<UUID, Integer> gains) {
        StringBuilder text = new StringBuilder();
        for (UUID id : playing) {
            if (text.length() > 0) {
                text.append(" &7| ");
            }
            int gain = gains.getOrDefault(id, 0);
            text.append(gain > 0 ? "&a" : "&c").append(nameOf(id)).append(" +").append(gain);
        }
        if (text.length() > 0) {
            broadcastGame("&e本回合得分：&f" + text);
        }
    }

    /** 纯视觉效果：不破坏方块、不造成伤害、不影响积分。 */
    private void explosionEffect(Player player) {
        Location location = player.getLocation().add(0, 1.0, 0);
        player.getWorld().spawnParticle(Particle.EXPLOSION_EMITTER, location, 1, 0, 0, 0, 0);
        player.getWorld().playSound(location, Sound.ENTITY_GENERIC_EXPLODE, 1.0f, 1.0f);
    }

    /** 死亡（正常对局不会掉血，只有 /kill 等）转旁观；没抢到座位不会走到这里。 */
    public void eliminate(Player player, String reason) {
        UUID id = player.getUniqueId();
        if (!playing.remove(id)) {
            return;
        }
        eliminated.add(id);
        dropCarriedBag(player);
        freeFrameOf(id);
        player.clearActiveItem();
        player.getInventory().clear();
        clearExpBar(player);
        player.setFireTicks(0);
        player.setFallDistance(0f);
        player.setGameMode(GameMode.SPECTATOR);
        Location spot = arena.spectatorSpot();
        if (spot != null) {
            player.teleport(spot);
        }
        Chat.title(player, "&c你被淘汰了", "&7" + reason, 2);
        broadcastGame("&c" + player.getName() + " &7被淘汰（" + reason + "）");
        updateSidebar();
        updateActionBar();
        reportArena();
        if (playing.isEmpty()) {
            settleByScore();
        }
    }

    // ---------- 结算 ----------

    /** 按总积分排名；同分并列共享名次。 */
    private void settleByScore() {
        if (state() != State.RUNNING) {
            return;
        }
        List<UUID> ranked = new ArrayList<>(scores.keySet());
        ranked.sort(Comparator
                .comparingInt((UUID id) -> scores.getOrDefault(id, 0)).reversed()
                .thenComparing(this::nameOf, String.CASE_INSENSITIVE_ORDER));

        List<List<UUID>> groups = new ArrayList<>();
        Integer lastScore = null;
        for (UUID id : ranked) {
            int score = scores.getOrDefault(id, 0);
            if (lastScore == null || score != lastScore) {
                groups.add(new ArrayList<>());
                lastScore = score;
            }
            groups.get(groups.size() - 1).add(id);
        }
        // 竞技排名：两人并列第一时，下一组从第 3 名开始（不是第 2 名）
        List<UUID> firsts = new ArrayList<>();
        List<UUID> seconds = new ArrayList<>();
        List<UUID> thirds = new ArrayList<>();
        int groupRank = 1;
        for (List<UUID> group : groups) {
            if (groupRank > 3) {
                break;
            }
            if (groupRank == 1) {
                firsts.addAll(group);
            } else if (groupRank == 2) {
                seconds.addAll(group);
            } else {
                thirds.addAll(group);
            }
            groupRank += group.size();
        }

        broadcastGame("&6&l最终积分");
        int rank = 1;
        for (List<UUID> group : groups) {
            for (UUID id : group) {
                broadcastGame("&e" + rank + ". &f" + nameOf(id) + " &7- &e"
                        + scores.getOrDefault(id, 0) + " 分");
            }
            rank += group.size();
        }
        for (UUID id : new ArrayList<>(playing)) {
            Player player = Bukkit.getPlayer(id);
            if (player != null) {
                player.getInventory().clear();
                player.setGameMode(GameMode.SPECTATOR);
            }
        }
        settle(false, firsts, seconds, thirds);
    }

    private void settle(boolean aborted, List<UUID> firsts, List<UUID> seconds, List<UUID> thirds) {
        if (state() != State.RUNNING) {
            return;
        }
        session.settling();
        roundActive = false;
        cancelTasks();
        clearCarries();
        clearDroppedBags();
        clearFrames();
        restoreWorldPvp();

        if (aborted) {
            broadcastGame("&e本局已被管理员结束。");
        } else {
            Top3.header(this::broadcastGame, GAME);
            if (firsts.isEmpty() && seconds.isEmpty() && thirds.isEmpty()) {
                broadcastGame("&7本局无人完成。");
            } else {
                Top3.broadcast(this::broadcastGame, this::nameOf, firsts, seconds, thirds);
            }
            if (soloTest) {
                broadcastGame("&e单人测试结束（不记录成绩）。");
            } else {
                Top3.award(plugin.stats(), firsts, seconds, thirds);
                saveStats();
                reportResult = () -> ArcadeBridge.report(ARCADE_KEY, firsts, seconds, thirds);
            }
        }
        updateSidebar();
        reportArena();
        SeatGrabSession ending = session;
        endTask = ending.track(Bukkit.getScheduler().runTaskLater(plugin,
                () -> ending.end(aborted ? EndReason.ADMIN_STOP : EndReason.ROUND_END), endDelayTicks()));
    }

    public void abortGame() {
        if (state() == State.RUNNING) {
            settle(true, new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
        }
    }

    private void abortMatch(String reason) {
        for (UUID id : allPlayers()) {
            Player player = Bukkit.getPlayer(id);
            if (player != null) {
                Chat.send(player, "&c本局中止：" + reason + "。");
            }
        }
        settle(true, new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
    }

    void finish(EndReason reason, boolean delegated) {
        cancelTasks();
        countdown.cancel();
        clearCarries();
        clearDroppedBags();
        if (hasSavedPvp) {
            clearFrames();
        }
        restoreWorldPvp();
        for (UUID id : new ArrayList<>(allPlayers())) {
            Player player = Bukkit.getPlayer(id);
            if (player != null && player.isOnline()) {
                clearPlayer(player);
                player.setGameMode(GameMode.SURVIVAL);
                if (!delegated && !shuttingDown) {
                    HubAPI.teleportToLobby(player);
                }
            }
            if (!delegated) {
                HubAPI.clearGame(id);
            }
        }
        unlockChunks();
        clearAllGlows();
        waiting.clear();
        playing.clear();
        eliminated.clear();
        colors.clear();
        scores.clear();
        seatRows.clear();
        seatPoints.clear();
        carrying.clear();
        charging.clear();
        chargeConfirmed.clear();
        droppedBags.clear();
        lastPenHit.clear();
        frames.clear();
        seatFrames.clear();
        soloTest = false;
        roundActive = false;
        round = 0;
        session = null;
        liveSidebar.hide(ARCADE_KEY);
        if (roomId != null || shuttingDown) {
            liveSidebar.dispose();
        }
        reportArena();
        plugin.forgetRoom(roomId);
        if (delegated) {
            if (reason.recordsScore() && reportResult != null) {
                inRoom(reportResult);
            } else {
                inRoom(() -> ArcadeBridge.aborted(ARCADE_KEY));
            }
        }
        reportResult = null;
    }

    private void saveStats() {
        try {
            PlayerStats.save(ARCADE_KEY, plugin.stats());
        } catch (IOException exception) {
            Failures.recordAndWarn(ARCADE_KEY + ".保存成绩", exception);
        }
    }

    // ---------- 展示框 / 座位 / 发光 ----------

    /** 重新扫描场地里的展示框（只读场地内的，含发光展示框）。 */
    public List<ItemFrame> scanFrames() {
        frames.clear();
        World world = arena.world();
        if (world == null || !arena.regionConfigured()) {
            return new ArrayList<>();
        }
        int minChunkX = arena.minX() >> 4;
        int maxChunkX = arena.maxX() >> 4;
        int minChunkZ = arena.minZ() >> 4;
        int maxChunkZ = arena.maxZ() >> 4;
        for (int cx = minChunkX; cx <= maxChunkX; cx++) {
            for (int cz = minChunkZ; cz <= maxChunkZ; cz++) {
                world.getChunkAt(cx, cz).load();
            }
        }
        List<ItemFrame> found = new ArrayList<>();
        for (Entity entity : world.getNearbyEntities(arena.frameBox())) {
            if (!(entity instanceof ItemFrame frame)) {
                continue;
            }
            if (!arena.contains(frame.getLocation())) {
                continue;
            }
            frame.setFixed(true);
            found.add(frame);
        }
        found.sort(Comparator
                .comparingDouble((ItemFrame frame) -> frame.getLocation().getX())
                .thenComparingDouble(frame -> frame.getLocation().getZ())
                .thenComparingDouble(frame -> frame.getLocation().getY()));
        frames.addAll(found);
        return new ArrayList<>(found);
    }

    /** 当前扫描到的展示框数量（管理员调试用）。 */
    public int frameCountNow() {
        return scanFrames().size();
    }

    /** 每回合按排随机挑座位：每排只在配置的数量内随机选，其余展示框放占位背包。 */
    private void resetFrames() {
        clearAllGlows();
        seatFrames.clear();
        seatRows.clear();
        seatPoints.clear();
        List<ScoreRow> rows = scoreRows();
        List<List<ItemFrame>> buckets = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            buckets.add(new ArrayList<>());
        }
        for (ItemFrame frame : frames) {
            double distance = distanceToPodium(frame);
            int row = rowIndexFor(rows, distance);
            buckets.get(row).add(frame);
        }
        List<ItemFrame> nonSeat = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            List<ItemFrame> bucket = buckets.get(i);
            Collections.shuffle(bucket, random);
            int seats = Math.min(rows.get(i).seats, bucket.size());
            for (int j = 0; j < bucket.size(); j++) {
                ItemFrame frame = bucket.get(j);
                if (j < seats) {
                    makeSeat(frame);
                    seatFrames.add(frame);
                    seatRows.put(frame, i);
                    seatPoints.put(frame, rows.get(i).score);
                } else {
                    nonSeat.add(frame);
                }
            }
        }
        List<PlaceholderItem> plan = placeholderPlan(nonSeat.size());
        for (int i = 0; i < nonSeat.size(); i++) {
            setPlaceholder(nonSeat.get(i), plan.get(i));
        }
    }

    /** 把所有展示框恢复成占位物品并清空座位信息。 */
    private void clearFrames() {
        clearAllGlows();
        seatFrames.clear();
        seatRows.clear();
        seatPoints.clear();
        List<PlaceholderItem> plan = placeholderPlan(frames.size());
        for (int i = 0; i < frames.size(); i++) {
            setPlaceholder(frames.get(i), plan.get(i));
        }
    }

    /**
     * 讲台是一条沿 X 或 Z 轴的“正面线”，距离取展示框到这条线的垂直距离，
     * 不是到讲台点的半径。podium-axis 表示排向沿哪条轴推进。
     */
    private double distanceToPodium(ItemFrame frame) {
        Location podium = arena.podium();
        if (podium == null) {
            return Double.MAX_VALUE;
        }
        if ("x".equals(arena.podiumAxis())) {
            return Math.abs(frame.getLocation().getX() + 0.5 - podium.getX());
        }
        return Math.abs(frame.getLocation().getZ() + 0.5 - podium.getZ());
    }

    private void makeSeat(ItemFrame frame) {
        frame.setItem(new ItemStack(Material.AIR), false);
        glowSeat(frame);
    }

    private void setPlaceholder(ItemFrame frame, PlaceholderItem placeholder) {
        frame.setItem(placeholderStack(placeholder), false);
        clearGlow(frame);
    }

    /** 非座位展示框随机摆放的物品，来自配置 placeholder-items（material + name + weight + min-count）。 */
    private List<PlaceholderItem> placeholderItems() {
        List<PlaceholderItem> items = new ArrayList<>();
        for (Map<?, ?> map : plugin.getConfig().getMapList("placeholder-items")) {
            String rawMaterial = map.get("material") == null ? "" : String.valueOf(map.get("material"));
            Material material = Material.matchMaterial(rawMaterial);
            if (material == null || material.isAir()) {
                continue;
            }
            String name = map.get("name") == null ? "" : String.valueOf(map.get("name"));
            int weight = (int) Math.round(number(map.get("weight"), 1));
            int minCount = (int) Math.round(number(map.get("min-count"), 0));
            items.add(new PlaceholderItem(material, name, weight, minCount));
        }
        if (items.isEmpty()) {
            items.add(new PlaceholderItem(Material.BUNDLE, "&f被黏在桌子上的书包", 3, 1));
            items.add(new PlaceholderItem(Material.POTION, "&b水壶", 2, 1));
            items.add(new PlaceholderItem(Material.LEATHER_CHESTPLATE, "&6衣服", 2, 1));
            items.add(new PlaceholderItem(Material.WRITABLE_BOOK, "&e课本", 2, 1));
            items.add(new PlaceholderItem(Material.PAPER, "&f食品包装袋", 3, 1));
        }
        return items;
    }

    /**
     * 为一组非座位框生成占位物品：先按列表顺序满足每项的 min-count，
     * 剩下的槽位按 weight 加权随机；weight 全为 0 时退化为均匀随机。
     */
    private List<PlaceholderItem> placeholderPlan(int slots) {
        List<PlaceholderItem> plan = new ArrayList<>();
        if (slots <= 0) {
            return plan;
        }
        List<PlaceholderItem> pool = placeholderItems();
        for (PlaceholderItem item : pool) {
            for (int i = 0; i < item.minCount && plan.size() < slots; i++) {
                plan.add(item);
            }
        }
        List<PlaceholderItem> weighted = new ArrayList<>();
        for (PlaceholderItem item : pool) {
            for (int i = 0; i < item.weight; i++) {
                weighted.add(item);
            }
        }
        while (plan.size() < slots) {
            if (weighted.isEmpty()) {
                plan.add(pool.get(random.nextInt(pool.size())));
            } else {
                plan.add(weighted.get(random.nextInt(weighted.size())));
            }
        }
        Collections.shuffle(plan, random);
        return plan;
    }

    private ItemStack placeholderStack(PlaceholderItem placeholder) {
        ItemStack item = new ItemStack(placeholder.material);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            String name = placeholder.name == null || placeholder.name.isBlank() ? "&f占位物品" : placeholder.name;
            meta.displayName(Chat.noItalic(Chat.color(name)));
            if (meta instanceof PotionMeta potion) {
                potion.setBasePotionType(PotionType.WATER);
            }
            item.setItemMeta(meta);
        }
        return item;
    }

    public boolean isArenaFrame(Entity entity) {
        if (!(entity instanceof ItemFrame frame)) {
            return false;
        }
        for (ItemFrame known : frames) {
            if (known.getUniqueId().equals(frame.getUniqueId())) {
                return true;
            }
        }
        return false;
    }

    public boolean isSeatFrame(ItemFrame frame) {
        for (ItemFrame seat : seatFrames) {
            if (seat.getUniqueId().equals(frame.getUniqueId())) {
                return true;
            }
        }
        return false;
    }

    private int filledSeats() {
        int filled = 0;
        for (ItemFrame frame : seatFrames) {
            if (bagOwner(frame.getItem()) != null) {
                filled++;
            }
        }
        return filled;
    }

    /** 该玩家的背包是否已经放进某个座位（坐下后不能再偷别人的背包）。 */
    private boolean ownBagSeated(UUID owner) {
        for (ItemFrame frame : seatFrames) {
            UUID itemOwner = bagOwner(frame.getItem());
            if (owner.equals(itemOwner)) {
                return true;
            }
        }
        return false;
    }

    private Team glowTeam(String teamKey, NamedTextColor color) {
        Scoreboard scoreboard = Bukkit.getScoreboardManager().getMainScoreboard();
        String name = GLOW_PREFIX + teamKey;
        if (name.length() > 16) {
            name = name.substring(0, 16);
        }
        Team team = scoreboard.getTeam(name);
        if (team == null) {
            team = scoreboard.registerNewTeam(name);
        }
        team.color(color);
        return team;
    }

    /** 空座位：白色发光。 */
    private void glowSeat(Entity entity) {
        glow(entity, "seat", NamedTextColor.WHITE);
    }

    /** 已放置 / 掉落的背包：发光颜色取最近的背包颜色。 */
    private void glowBag(Entity entity, DyeColor dye) {
        DyeColor color = dye == null ? DyeColor.WHITE : dye;
        glow(entity, color.name().toLowerCase(Locale.ROOT), glowColor(color));
    }

    private void glow(Entity entity, String teamKey, NamedTextColor color) {
        clearGlow(entity);
        entity.setGlowing(true);
        Team team = glowTeam(teamKey, color);
        UUID id = entity.getUniqueId();
        team.addEntry(id.toString());
        glowing.put(id, team);
    }

    private void clearGlow(Entity entity) {
        entity.setGlowing(false);
        UUID id = entity.getUniqueId();
        Team team = glowing.remove(id);
        if (team != null) {
            team.removeEntry(id.toString());
        }
    }

    private void clearAllGlows() {
        for (var entry : glowing.entrySet()) {
            Entity entity = Bukkit.getEntity(entry.getKey());
            if (entity != null) {
                entity.setGlowing(false);
            }
            entry.getValue().removeEntry(entry.getKey().toString());
        }
        glowing.clear();
    }

    /** 把某个玩家放在框里的背包取下来、框恢复成空座位（玩家死亡/退出时用）。 */
    private void freeFrameOf(UUID owner) {
        if (owner == null) {
            return;
        }
        for (ItemFrame frame : seatFrames) {
            UUID itemOwner = bagOwner(frame.getItem());
            if (owner.equals(itemOwner)) {
                frame.setItem(new ItemStack(Material.AIR), false);
                glowSeat(frame);
            }
        }
    }

    /** 队伍发光颜色只能是 16 种原版文字颜色，取最接近的背包颜色。 */
    private NamedTextColor glowColor(DyeColor dye) {
        if (dye == null) {
            return NamedTextColor.WHITE;
        }
        return switch (dye) {
            case WHITE -> NamedTextColor.WHITE;
            case ORANGE -> NamedTextColor.GOLD;
            case MAGENTA -> NamedTextColor.LIGHT_PURPLE;
            case LIGHT_BLUE -> NamedTextColor.AQUA;
            case YELLOW -> NamedTextColor.YELLOW;
            case LIME -> NamedTextColor.GREEN;
            case PINK -> NamedTextColor.LIGHT_PURPLE;
            case GRAY -> NamedTextColor.GRAY;
            case LIGHT_GRAY -> NamedTextColor.GRAY;
            case CYAN -> NamedTextColor.DARK_AQUA;
            case PURPLE -> NamedTextColor.DARK_PURPLE;
            case BLUE -> NamedTextColor.BLUE;
            case BROWN -> NamedTextColor.GOLD;
            case GREEN -> NamedTextColor.DARK_GREEN;
            case RED -> NamedTextColor.RED;
            case BLACK -> NamedTextColor.BLACK;
        };
    }

    private void lockChunks() {
        World world = arena.world();
        if (world == null || !arena.regionConfigured()) {
            return;
        }
        for (int cx = arena.minX() >> 4; cx <= arena.maxX() >> 4; cx++) {
            for (int cz = arena.minZ() >> 4; cz <= arena.maxZ() >> 4; cz++) {
                world.addPluginChunkTicket(cx, cz, plugin);
            }
        }
    }

    private void unlockChunks() {
        World world = arena.world();
        if (world != null) {
            world.removePluginChunkTickets(plugin);
        }
    }

    private void enableWorldPvp() {
        World world = arena.world();
        if (world == null) {
            return;
        }
        if (!hasSavedPvp) {
            pvpWorld = world;
            savedPvp = world.getPVP();
            hasSavedPvp = true;
        }
        world.setPVP(true);
    }

    private void restoreWorldPvp() {
        if (hasSavedPvp && pvpWorld != null) {
            pvpWorld.setPVP(savedPvp);
        }
        pvpWorld = null;
        hasSavedPvp = false;
    }

    // ---------- 背包 / 击退笔 ----------

    private Material bagMaterial(DyeColor color) {
        if (color == null) {
            return Material.BUNDLE;
        }
        Material material = Material.matchMaterial(color.name() + "_BUNDLE");
        return material == null ? Material.BUNDLE : material;
    }

    private ItemStack bagItem(UUID owner) {
        DyeColor color = colors.getOrDefault(owner, DyeColor.WHITE);
        ItemStack item = new ItemStack(bagMaterial(color));
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            Color dyeColor = color.getColor();
            TextColor nameColor = dyeColor == null
                    ? glowColor(color)
                    : TextColor.color(dyeColor.getRed(), dyeColor.getGreen(), dyeColor.getBlue());
            meta.displayName(Chat.noItalic(Chat.color("&l背包").color(nameColor)));
            List<net.kyori.adventure.text.Component> lore = new ArrayList<>();
            lore.add(Chat.color("&7这是 &e" + nameOf(owner) + " &7的背包"));
            lore.add(Chat.color("&7拿着它右键空展示框坐下"));
            meta.lore(lore);
            meta.getPersistentDataContainer().set(bagKey, PersistentDataType.BYTE, (byte) 1);
            meta.getPersistentDataContainer().set(bagOwnerKey, PersistentDataType.STRING, owner.toString());
            meta.getPersistentDataContainer().set(bagColorKey, PersistentDataType.STRING, color.name());
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack penItem() {
        ItemStack item = new ItemStack(Material.END_ROD);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.displayName(Chat.noItalic(Chat.color("&b&l击退笔")));
            List<net.kyori.adventure.text.Component> lore = new ArrayList<>();
            lore.add(Chat.color("&7左键或右键玩家：击退对手"));
            lore.add(Chat.color("&7不会造成伤害，但会把对手打红"));
            meta.lore(lore);
            meta.addEnchant(Enchantment.KNOCKBACK, 2, true);
            meta.setUnbreakable(true);
            meta.getPersistentDataContainer().set(penKey, PersistentDataType.BYTE, (byte) 1);
            item.setItemMeta(meta);
        }
        return item;
    }

    public boolean isBagItem(ItemStack item) {
        return tagged(item, bagKey);
    }

    public boolean isPen(ItemStack item) {
        return tagged(item, penKey);
    }

    public UUID bagOwner(ItemStack item) {
        if (!isBagItem(item) || item == null || !item.hasItemMeta()) {
            return null;
        }
        String raw = item.getItemMeta().getPersistentDataContainer()
                .get(bagOwnerKey, PersistentDataType.STRING);
        if (raw == null) {
            return null;
        }
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    public DyeColor bagColor(ItemStack item) {
        if (!isBagItem(item) || item == null || !item.hasItemMeta()) {
            return null;
        }
        String raw = item.getItemMeta().getPersistentDataContainer()
                .get(bagColorKey, PersistentDataType.STRING);
        if (raw == null) {
            return null;
        }
        try {
            return DyeColor.valueOf(raw);
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    public boolean isOwnBag(ItemStack item, Player player) {
        UUID owner = bagOwner(item);
        return owner != null && player != null && owner.equals(player.getUniqueId());
    }

    public boolean isCarrying(Player player) {
        return player != null && carrying.containsKey(player.getUniqueId());
    }

    private boolean tagged(ItemStack item, NamespacedKey key) {
        return item != null && !item.isEmpty() && item.hasItemMeta()
                && item.getItemMeta().getPersistentDataContainer().has(key, PersistentDataType.BYTE);
    }

    // ---------- 展示框交互 ----------

    /** 玩家右键展示框：手里是自己背包 → 放入；空手 → 偷别人的。 */
    public void handleFrameInteract(Player player, ItemFrame frame) {
        if (!roundActive || state() != State.RUNNING || !playing.contains(player.getUniqueId())) {
            return;
        }
        if (!isSeatFrame(frame)) {
            Chat.actionBar(player, "&7这个展示框不是本回合的座位");
            return;
        }
        ItemStack hand = player.getInventory().getItemInMainHand();
        UUID handOwner = bagOwner(hand);
        if (handOwner != null && handOwner.equals(player.getUniqueId())) {
            if (bagOwner(frame.getItem()) != null) {
                Chat.actionBar(player, "&c这个座位已经有人了");
                return;
            }
            frame.setItem(hand.clone(), false);
            player.getInventory().setItemInMainHand(null);
            glowBag(frame, colors.getOrDefault(player.getUniqueId(), DyeColor.WHITE));
            player.playSound(player.getLocation(), Sound.ENTITY_ITEM_PICKUP, 0.8f, 1.4f);
            int points = seatPoints.getOrDefault(frame, 0);
            int row = seatRows.getOrDefault(frame, 0);
            Chat.actionBar(player, "&a坐下了！&7" + rowLabel(row, scoreRows().size())
                    + " &e回合结束 +" + points + " 分");
            broadcastGame("&e" + player.getName() + " &f坐上了座位 &7(" + filledSeats() + "/" + seatsThisRound + ")");
            updateSidebar();
            updateActionBar();
            return;
        }
        if (hand.isEmpty()) {
            UUID owner = bagOwner(frame.getItem());
            if (owner == null) {
                Chat.actionBar(player, "&7这个展示框里只是占位物品，拿不走");
                return;
            }
            if (owner.equals(player.getUniqueId())) {
                Chat.actionBar(player, "&7这是你自己的背包，不用拿");
                return;
            }
            if (blockStealWhenSeated() && ownBagSeated(player.getUniqueId())) {
                Chat.actionBar(player, "&c你的背包已经放进展示框了，不能再拿别人的背包");
                return;
            }
            ItemStack taken = frame.getItem().clone();
            frame.setItem(new ItemStack(Material.AIR), false);
            glowSeat(frame);
            player.getInventory().setItemInMainHand(taken);
            carrying.put(player.getUniqueId(), owner);
            charging.remove(player.getUniqueId());
            chargeConfirmed.remove(player.getUniqueId());
            player.playSound(player.getLocation(), Sound.ENTITY_ITEM_PICKUP, 1.0f, 0.8f);
            Chat.title(player, "&c你抢到了背包", "&7按住右键蓄力，松开右键扔出", 2);
            broadcastGame("&e" + player.getName() + " &f抢走了 &e" + nameOf(owner) + " &f的背包！");
            updateSidebar();
            updateActionBar();
            return;
        }
        if (isPen(hand)) {
            Chat.actionBar(player, "&7空手才能取下别人的背包");
        } else {
            Chat.actionBar(player, "&7手里拿着别人的背包，先按住右键扔出去");
        }
    }

    /** 玩家右键空展示框外的空气/方块，且手里拿着偷来的背包 → 开始蓄力。 */
    public void startCharge(Player player) {
        UUID id = player.getUniqueId();
        if (!roundActive || state() != State.RUNNING || !playing.contains(id)) {
            return;
        }
        UUID owner = carrying.get(id);
        if (owner == null) {
            return;
        }
        ItemStack hand = player.getInventory().getItemInMainHand();
        if (bagOwner(hand) == null || !owner.equals(bagOwner(hand))) {
            carrying.remove(id);
            return;
        }
        if (charging.containsKey(id)) {
            return;
        }
        charging.put(id, (long) roundTicks);
        chargeConfirmed.remove(id);
        setExpBar(player, 0L);
        Chat.actionBar(player, "&e蓄力中… &7看经验条，松开右键扔出");
        player.playSound(player.getLocation(), Sound.ITEM_TRIDENT_RETURN, 0.6f, 1.6f);
    }

    private void tickCharging() {
        for (UUID id : new ArrayList<>(charging.keySet())) {
            Player player = Bukkit.getPlayer(id);
            if (player == null || !player.isOnline() || !playing.contains(id)) {
                charging.remove(id);
                chargeConfirmed.remove(id);
                clearExpBar(player);
                continue;
            }
            UUID owner = carrying.get(id);
            ItemStack hand = player.getInventory().getItemInMainHand();
            UUID handOwner = bagOwner(hand);
            if (owner == null || handOwner == null || !owner.equals(handOwner)) {
                charging.remove(id);
                chargeConfirmed.remove(id);
                clearExpBar(player);
                continue;
            }
            long elapsed = roundTicks - charging.get(id);
            if (player.isHandRaised()) {
                chargeConfirmed.add(id);
                setExpBar(player, elapsed);
                continue;
            }
            if (chargeConfirmed.contains(id) || elapsed >= 20) {
                throwBag(player, elapsed);
            }
        }
    }

    /** 松开右键：按按住时长决定投掷力度。 */
    public void finishCharge(Player player, int ticksHeld) {
        UUID id = player.getUniqueId();
        if (!charging.containsKey(id)) {
            return;
        }
        throwBag(player, ticksHeld);
    }

    private void throwBag(Player player, long ticksHeld) {
        UUID id = player.getUniqueId();
        if (charging.remove(id) == null) {
            return;
        }
        chargeConfirmed.remove(id);
        UUID owner = carrying.remove(id);
        if (owner == null) {
            clearExpBar(player);
            return;
        }
        ItemStack hand = player.getInventory().getItemInMainHand();
        if (bagOwner(hand) == null || !owner.equals(bagOwner(hand))) {
            clearStolenItemFromInventory(player, owner);
        } else {
            player.getInventory().setItemInMainHand(null);
        }
        ItemStack bag = bagItem(owner);
        double power = Math.max(0.0, Math.min(1.0, ticksHeld / (double) Math.max(1, maxChargeTicks())));
        double speed = chargeMinSpeed() + (chargeMaxSpeed() - chargeMinSpeed()) * power;
        Vector direction = player.getLocation().getDirection();
        if (direction.lengthSquared() < 0.001) {
            direction = new Vector(0, 0, 1);
        }
        direction = direction.normalize();
        Vector velocity = direction.multiply(speed);
        velocity.setY(direction.getY() * speed * 0.6 + chargeUp());
        spawnDroppedBag(player.getWorld(), player.getEyeLocation().subtract(0, 0.3, 0), bag, owner, velocity);
        clearExpBar(player);
        player.playSound(player.getLocation(), Sound.ENTITY_SNOWBALL_THROW, 1.0f, 1.0f);
        Chat.actionBar(player, "&c你把背包扔出去了！&7（力度 " + Math.round(power * 100) + "%）");
        updateActionBar();
    }

    /** 蓄力时被击退笔打中：背包原地掉落，不会被扔出去。 */
    private void dropCarriedBag(Player player) {
        UUID id = player.getUniqueId();
        UUID owner = carrying.remove(id);
        charging.remove(id);
        chargeConfirmed.remove(id);
        if (player != null) {
            player.clearActiveItem();
            clearExpBar(player);
        }
        if (owner == null) {
            return;
        }
        clearStolenItemFromInventory(player, owner);
        ItemStack bag = bagItem(owner);
        spawnDroppedBag(player.getWorld(), player.getLocation().add(0, 0.3, 0), bag, owner, new Vector(0, 0, 0));
        Chat.actionBar(player, "&c你被击退，背包掉在原地了！");
    }

    private void clearStolenItemFromInventory(Player player, UUID owner) {
        if (player == null) {
            return;
        }
        for (int slot = 0; slot < player.getInventory().getSize(); slot++) {
            ItemStack stack = player.getInventory().getItem(slot);
            UUID itemOwner = bagOwner(stack);
            if (itemOwner != null && itemOwner.equals(owner)) {
                player.getInventory().setItem(slot, null);
                return;
            }
        }
    }

    private void spawnDroppedBag(World world, Location location, ItemStack bag, UUID owner, Vector velocity) {
        Item item = world.dropItem(location, bag);
        item.setPickupDelay(0);
        item.setCanMobPickup(false);
        item.setVelocity(velocity);
        glowBag(item, colors.getOrDefault(owner, bagColor(bag)));
        droppedBags.put(item.getUniqueId(), item);
    }

    /** 只有失主能捡回自己的背包。 */
    public void handlePickup(org.bukkit.event.entity.EntityPickupItemEvent event) {
        ItemStack stack = event.getItem().getItemStack();
        if (!isBagItem(stack)) {
            return;
        }
        UUID owner = bagOwner(stack);
        if (!(event.getEntity() instanceof Player picker)
                || state() != State.RUNNING
                || owner == null
                || !picker.getUniqueId().equals(owner)
                || !playing.contains(owner)) {
            event.setCancelled(true);
            return;
        }
        droppedBags.remove(event.getItem().getUniqueId());
        clearGlow(event.getItem());
        Chat.actionBar(picker, "&a你捡回了自己的背包！");
        picker.playSound(picker.getLocation(), Sound.ENTITY_ITEM_PICKUP, 1.0f, 1.2f);
    }

    // ---------- 击退笔 ----------

    /** 击退笔命中：0 伤害，但对方有原版受击动画 + 击退；蓄力中的背包原地掉落。 */
    public boolean penHit(Player attacker, Player victim) {
        if (!roundActive || state() != State.RUNNING) {
            return false;
        }
        if (!playing.contains(attacker.getUniqueId()) || !playing.contains(victim.getUniqueId())) {
            return false;
        }
        if (!isPen(attacker.getInventory().getItemInMainHand())) {
            return false;
        }
        long now = roundTicks;
        Long last = lastPenHit.get(attacker.getUniqueId());
        if (last != null && penCooldownTicks() > 0 && now - last < penCooldownTicks()) {
            return false;
        }
        lastPenHit.put(attacker.getUniqueId(), now);

        Vector direction = victim.getLocation().toVector().subtract(attacker.getLocation().toVector());
        direction.setY(0);
        if (direction.lengthSquared() < 0.001) {
            direction = attacker.getLocation().getDirection().setY(0);
        }
        if (direction.lengthSquared() < 0.001) {
            direction = new Vector(1, 0, 0);
        }
        direction.normalize().multiply(penHorizontal());
        direction.setY(penVertical());
        victim.setVelocity(direction);
        victim.playHurtAnimation(0);
        victim.getWorld().playSound(victim.getLocation(), Sound.ENTITY_PLAYER_HURT, 0.8f, 1.0f);
        victim.getWorld().playSound(victim.getLocation(), Sound.ENTITY_PLAYER_ATTACK_KNOCKBACK, 1.0f, 1.0f);
        attacker.getWorld().playSound(attacker.getLocation(), Sound.ENTITY_PLAYER_ATTACK_STRONG, 0.7f, 1.2f);
        if (charging.containsKey(victim.getUniqueId())) {
            dropCarriedBag(victim);
        }
        return true;
    }

    // ---------- 回合清理 ----------

    private void clearRoundField() {
        clearCarries();
        clearDroppedBags();
        clearFrames();
        for (UUID id : playing) {
            Player player = Bukkit.getPlayer(id);
            if (player != null) {
                player.getInventory().clear();
                player.clearActiveItem();
            }
        }
    }

    private void clearCarries() {
        for (UUID id : new ArrayList<>(carrying.keySet())) {
            Player player = Bukkit.getPlayer(id);
            if (player != null) {
                player.clearActiveItem();
                clearExpBar(player);
            }
        }
        carrying.clear();
        charging.clear();
        chargeConfirmed.clear();
    }

    private void clearDroppedBags() {
        for (Item item : new ArrayList<>(droppedBags.values())) {
            if (item != null && !item.isDead()) {
                clearGlow(item);
                item.remove();
            }
        }
        droppedBags.clear();
    }

    private void cancelGameTask() {
        if (gameTask != null) {
            gameTask.cancel();
            gameTask = null;
        }
    }

    private void cancelTasks() {
        cancelGameTask();
        if (roundTask != null) {
            roundTask.cancel();
            roundTask = null;
        }
        if (endTask != null) {
            endTask.cancel();
            endTask = null;
        }
        if (startCountdown != null) {
            startCountdown.cancelAll();
        }
    }

    // ---------- 玩家状态 ----------

    private void clearPlayer(Player player) {
        player.getInventory().clear();
        player.getInventory().setArmorContents(new ItemStack[4]);
        player.getActivePotionEffects().forEach(effect -> player.removePotionEffect(effect.getType()));
        player.setGlowing(false);
        player.setFireTicks(0);
        player.setFallDistance(0f);
        player.setHealth(20.0);
        player.setFoodLevel(20);
        player.setSaturation(20.0f);
        player.setExp(0f);
        player.setLevel(0);
        player.setAllowFlight(false);
        player.setFlying(false);
        player.clearActiveItem();
    }

    private void giveWaitItems(Player player) {
        if (!com.hub.room.GameDelegation.includesPlayer(player.getUniqueId())) {
            player.getInventory().setItem(waitSlot("return", 8), waitItem(returnKey, "return", Material.RED_BED));
        }
        countdown.giveReadyItem(player);
        if (player.hasPermission("seatgrab.admin")) {
            player.getInventory().setItem(waitSlot("start", 4), waitItem(startKey, "start", Material.PAPER));
        }
    }

    private int waitSlot(String key, int def) {
        int slot = cfgInt("wait-items." + key + ".slot", def);
        return slot >= 0 && slot <= 35 ? slot : def;
    }

    private ItemStack waitItem(NamespacedKey key, String section, Material fallback) {
        String raw = plugin.getConfig().getString("wait-items." + section + ".material", fallback.name());
        Material material = Material.matchMaterial(raw == null ? "" : raw);
        ItemStack item = new ItemStack(material == null || material.isAir() ? fallback : material);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            String name = plugin.getConfig().getString("wait-items." + section + ".name", null);
            if (name != null) {
                meta.displayName(Chat.noItalic(Chat.color(name)));
            }
            List<String> lore = plugin.getConfig().getStringList("wait-items." + section + ".lore");
            if (!lore.isEmpty()) {
                List<net.kyori.adventure.text.Component> lines = new ArrayList<>();
                for (String line : lore) {
                    lines.add(Chat.color(line));
                }
                meta.lore(lines);
            }
            meta.getPersistentDataContainer().set(key, PersistentDataType.BYTE, (byte) 1);
            item.setItemMeta(meta);
        }
        return item;
    }

    public boolean isReturnItem(ItemStack item) {
        return tagged(item, returnKey);
    }

    public boolean isStartItem(ItemStack item) {
        return tagged(item, startKey);
    }

    // ---------- 查询 / 播报 ----------

    public SeatGrabArena arena() {
        return arena;
    }

    public State state() {
        if (session == null) {
            return State.WAITING;
        }
        return switch (session.state()) {
            case CREATED, WAITING, ENDED -> State.WAITING;
            case RUNNING -> State.RUNNING;
            case ENDING -> State.ENDING;
        };
    }

    public boolean isWaiting(Player player) {
        return player != null && waiting.contains(player.getUniqueId());
    }

    public boolean isPlaying(Player player) {
        return player != null && playing.contains(player.getUniqueId());
    }

    public boolean isInGame(Player player) {
        if (player == null) {
            return false;
        }
        UUID id = player.getUniqueId();
        return waiting.contains(id) || playing.contains(id) || eliminated.contains(id);
    }

    public int aliveCount() {
        return playing.size();
    }

    public int roundNumber() {
        return round;
    }

    public boolean isSoloTest() {
        return soloTest;
    }

    public int seatsThisRound() {
        return seatsThisRound;
    }

    private Set<UUID> allPlayers() {
        Set<UUID> all = new LinkedHashSet<>();
        all.addAll(waiting);
        all.addAll(playing);
        all.addAll(eliminated);
        return all;
    }

    private void broadcastWaiting(String message) {
        for (UUID id : waiting) {
            Player player = Bukkit.getPlayer(id);
            if (player != null) {
                Chat.send(player, message);
            }
        }
    }

    private void broadcastGame(String message) {
        for (UUID id : allPlayers()) {
            Player player = Bukkit.getPlayer(id);
            if (player != null) {
                Chat.sendTitled(player, message);
            }
        }
    }

    private String nameOf(UUID id) {
        Player player = Bukkit.getPlayer(id);
        if (player != null) {
            return player.getName();
        }
        String name = Bukkit.getOfflinePlayer(id).getName();
        return name != null ? name : id.toString().substring(0, 8);
    }

    /** 蓄力进度显示在经验条上（0~1）。 */
    private void setExpBar(Player player, long ticks) {
        if (player == null) {
            return;
        }
        float progress = Math.max(0f, Math.min(1f, ticks / (float) Math.max(1, maxChargeTicks())));
        player.setLevel(0);
        player.setExp(progress);
    }

    private void clearExpBar(Player player) {
        if (player != null) {
            player.setLevel(0);
            player.setExp(0f);
        }
    }

    public void updateActionBar() {
        if (state() == State.WAITING) {
            return;
        }
        for (UUID id : allPlayers()) {
            Player player = Bukkit.getPlayer(id);
            if (player == null) {
                continue;
            }
            if (!playing.contains(id)) {
                Chat.actionBar(player, "&7观战中 &7| &f你的分数 &e" + scores.getOrDefault(id, 0));
                continue;
            }
            StringBuilder bar = new StringBuilder();
            bar.append("&e").append(roundName(Math.max(1, round)))
                    .append(" &7| &f剩余 &e").append(Math.max(0, secondsLeft)).append("s")
                    .append(" &7| &f你的分数 &e").append(scores.getOrDefault(id, 0))
                    .append(" &7| &a座位 &f").append(filledSeats()).append("&7/&f").append(seatsThisRound);
            Long chargeStart = charging.get(id);
            if (chargeStart != null) {
                bar.append(" &7| &c蓄力中 &7(看经验条)");
            } else if (carrying.containsKey(id)) {
                bar.append(" &7| &c按住右键蓄力扔背包");
            }
            Chat.actionBar(player, bar.toString());
        }
    }

    public void updateSidebar() {
        if (state() == State.WAITING) {
            liveSidebar.hide(ARCADE_KEY);
            return;
        }
        if (!plugin.getConfig().getBoolean("sidebar.enabled", true)) {
            return;
        }
        Set<UUID> viewers = allPlayers();
        if (viewers.isEmpty()) {
            liveSidebar.hide(ARCADE_KEY);
            return;
        }
        List<LiveSidebar.Line> lines = new ArrayList<>();
        lines.add(new LiveSidebar.Line("§6剩余 §e" + Math.max(0, secondsLeft) + "s", 30));
        lines.add(new LiveSidebar.Line("§e" + roundName(Math.max(1, round)), 29));
        lines.add(new LiveSidebar.Line("§f座位 §e" + filledSeats() + "§7/§e" + seatsThisRound, 28));
        lines.add(new LiveSidebar.Line("§7— 总积分 —", 27));
        List<UUID> ranked = new ArrayList<>(scores.keySet());
        ranked.sort(Comparator
                .comparingInt((UUID id) -> scores.getOrDefault(id, 0)).reversed()
                .thenComparing(this::nameOf, String.CASE_INSENSITIVE_ORDER));
        int lineScore = 26;
        for (int i = 0; i < Math.min(5, ranked.size()); i++) {
            UUID id = ranked.get(i);
            lines.add(new LiveSidebar.Line("§e" + (i + 1) + ". §f" + nameOf(id)
                    + " §7- §e" + scores.getOrDefault(id, 0), lineScore--));
        }
        liveSidebar.update(ARCADE_KEY,
                plugin.getConfig().getString("sidebar.title", "&e&l抢位占座"),
                new ArrayList<>(viewers), lines);
    }

    private void reportArena() {
        boolean running = state() != State.WAITING;
        String extra = running
                ? roundName(Math.max(1, round)) + " · 座位 " + seatsThisRound
                + " · 参与 " + playing.size()
                : null;
        inRoom(() -> {
            HubAPI.setArena(GAME, ARENA, running ? GameState.PLAYING : GameState.WAITING,
                    waiting.size() + playing.size() + eliminated.size(), extra);
            HubAPI.setArenaSpectator(GAME, ARENA, arena.spectatorSpot());
        });
    }

    public List<String> debugLines() {
        List<String> out = new ArrayList<>();
        out.add("状态 " + state() + "，回合 " + roundName(Math.max(1, round)) + "/" + totalRounds()
                + "，剩余 " + secondsLeft + "s，参与 " + playing.size() + "，旁观 " + eliminated.size());
        out.add("世界 " + arena.worldName() + "，区域 " + arena.sizeText()
                + "，等待点 " + (arena.lobby() == null ? "未设置" : "已设置")
                + "，讲台 " + (arena.podium() == null ? "未设置"
                : arena.podium().getBlockX() + "," + arena.podium().getBlockZ()
                + "（排向沿 " + arena.podiumAxis().toUpperCase() + " 轴）"));
        List<String> rowText = new ArrayList<>();
        List<ScoreRow> rows = scoreRows();
        for (int i = 0; i < rows.size(); i++) {
            ScoreRow row = rows.get(i);
            rowText.add(rowLabel(i, rows.size()) + " 距离<=" + trim(row.maxDistance)
                    + "格，座位" + row.seats + "，分数" + row.score);
        }
        out.add("排配置：" + String.join("；", rowText));
        out.add("展示框 " + frames.size() + " 个，本回合座位 " + seatFrames.size()
                + "，已坐 " + filledSeats() + "，拿起背包 " + carrying.size()
                + "，蓄力中 " + charging.size() + "，地上背包 " + droppedBags.size());
        List<UUID> ranked = new ArrayList<>(scores.keySet());
        ranked.sort(Comparator.comparingInt((UUID id) -> scores.getOrDefault(id, 0)).reversed());
        List<String> scoreText = new ArrayList<>();
        for (UUID id : ranked) {
            scoreText.add(nameOf(id) + "=" + scores.getOrDefault(id, 0));
        }
        out.add("总积分：" + (scoreText.isEmpty() ? "无" : String.join("，", scoreText)));
        return out;
    }

    private String trim(double value) {
        if (value >= 9999) {
            return "∞";
        }
        if (value == Math.floor(value)) {
            return String.valueOf((int) value);
        }
        return String.format(Locale.ROOT, "%.1f", value);
    }

    public String statusText() {
        if (state() == State.WAITING) {
            return "等待中 " + waiting.size() + "/" + maxPlayers() + " 人";
        }
        return roundName(Math.max(1, round)) + " · 座位 " + filledSeats() + "/" + seatsThisRound
                + " · 剩余 " + Math.max(0, secondsLeft) + "s";
    }

    public String framesText() {
        int count = frameCountNow();
        return "场地内检测到 " + count + " 个展示框（自动扫描到 Y "
                + (arena.maxY() + plugin.getConfig().getInt("arena.scan-height", 10)) + "）。";
    }
}
