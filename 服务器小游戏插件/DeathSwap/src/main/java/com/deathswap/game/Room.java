package com.deathswap.game;

import com.deathswap.DeathSwapPlugin;
import com.deathswap.Msg;
import com.deathswap.map.Island;
import com.deathswap.map.IslandGenerator;
import com.deathswap.map.StagedEditor;
import com.deathswap.map.StagedEditor.Edit;
import com.hub.api.GameState;
import com.hub.api.HubAPI;
import com.hub.api.ArcadeBridge;
import com.hub.util.Chat;
import com.hub.util.LiveSidebar;
import com.hub.util.WaitCountdown;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Difficulty;
import org.bukkit.GameMode;
import org.bukkit.GameRule;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.CreatureSpawner;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Monster;
import org.bukkit.entity.PiglinAbstract;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.scoreboard.Scoreboard;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

/**
 * 一个死亡交换房间：等待 → 生成地图 → 倒计时 → 对局（定时交换 + 定制刷怪）→ 结算。
 */
public final class Room implements WaitCountdown.Host {

    public enum Phase {
        WAITING, PREPARING, STARTING, RUNNING, ENDED
    }

    public static final String GAME_NAME = "死亡交换";

    private static final int SLOT_START = 4;
    private static final int SLOT_TEAM = 6;
    private static final int SLOT_LEAVE = 8;

    private record SavedState(ItemStack[] inventory, ItemStack[] armor, ItemStack offhand,
                              GameMode mode, Scoreboard board, int level, float exp) {
    }

    private record Snapshot(Location location, Island island) {
    }

    private final DeathSwapPlugin plugin;
    private final String id;
    private final RoomMode mode;
    private final int teamCount;
    private UUID host;
    private final int maxPlayers;
    private final int regionId;
    private final boolean party;
    private final int centerX;
    private final int centerZ;
    private final long createdAt = System.currentTimeMillis();
    private final WaitCountdown countdown;

    private final Map<UUID, Participant> participants = new LinkedHashMap<>();
    private final Map<UUID, SavedState> saved = new HashMap<>();
    private final List<Island> islands = new ArrayList<>();
    private final Set<UUID> spawnedEntities = new HashSet<>();
    private final Map<Integer, Island> teamIslands = new HashMap<>();
    private final Map<UUID, Long> offlineSince = new HashMap<>();
    private final List<UUID> eliminationOrder = new ArrayList<>();
    private final Random random = new Random();

    private Phase phase = Phase.WAITING;
    private StagedEditor editor;
    private BukkitTask tickTask;
    private boolean ending;
    private boolean reportedToArcade;

    private int swapSecondsLeft;
    private int mobSecondsLeft;
    private int secondsElapsed;
    private int emptySeconds;
    private int swapsDone;
    private long startMillis;
    private Location waitingSpawn;
    private boolean waitingBuilt;

    public Room(DeathSwapPlugin plugin, String id, RoomMode mode, int teamCount,
                UUID host, int maxPlayers, int regionId, boolean party) {
        this.plugin = plugin;
        this.id = id;
        this.mode = mode;
        this.teamCount = mode == RoomMode.TEAM ? Math.max(2, Math.min(4, teamCount)) : 0;
        this.host = host;
        this.maxPlayers = maxPlayers;
        this.regionId = regionId;
        this.party = party;
        int spacing = plugin.getConfig().getInt("room.region-spacing", 2000);
        this.centerX = regionId * spacing;
        this.centerZ = 0;
        this.countdown = new WaitCountdown(plugin, this);
    }

    // ---------- 基本信息 ----------

    public String id() {
        return id;
    }

    public RoomMode mode() {
        return mode;
    }

    public int teamCount() {
        return teamCount;
    }

    public UUID host() {
        return host;
    }

    public Phase phase() {
        return phase;
    }

    public boolean isParty() {
        return party;
    }

    public long createdAt() {
        return createdAt;
    }

    public Map<UUID, Participant> participants() {
        return participants;
    }

    public List<Island> islands() {
        return islands;
    }

    public int swapSecondsLeft() {
        return swapSecondsLeft;
    }

    public Participant participant(Player player) {
        return player == null ? null : participants.get(player.getUniqueId());
    }

    public Participant participant(UUID uuid) {
        return uuid == null ? null : participants.get(uuid);
    }

    public boolean isTeammate(Player a, Player b) {
        if (mode != RoomMode.TEAM || a == null || b == null) {
            return false;
        }
        Participant pa = participant(a);
        Participant pb = participant(b);
        return pa != null && pb != null && pa.teamId() == pb.teamId();
    }

    public List<TeamColor> teams() {
        List<TeamColor> out = new ArrayList<>();
        for (int i = 0; i < teamCount; i++) {
            out.add(TeamColor.forIndex(i));
        }
        return out;
    }

    public int teamSize(int teamId) {
        int count = 0;
        for (Participant p : participants.values()) {
            if (p.teamId() == teamId) {
                count++;
            }
        }
        return count;
    }

    public List<Participant> aliveParticipants() {
        List<Participant> out = new ArrayList<>();
        for (Participant p : participants.values()) {
            if (p.alive()) {
                out.add(p);
            }
        }
        return out;
    }

    public List<Player> onlinePlayers() {
        List<Player> out = new ArrayList<>();
        for (Participant p : participants.values()) {
            Player player = Bukkit.getPlayer(p.uuid());
            if (player != null && player.isOnline()) {
                out.add(player);
            }
        }
        return out;
    }

    public void broadcast(String msg) {
        for (Player player : onlinePlayers()) {
            Chat.send(player, Msg.PREFIX + msg);
        }
    }

    public void message(Player player, String msg) {
        Chat.send(player, Msg.PREFIX + msg);
    }

    // ---------- 加入 / 离开 ----------

    public boolean addParticipant(Player player) {
        if (ending || phase == Phase.ENDED) {
            return false;
        }
        Participant existing = participants.get(player.getUniqueId());
        if (existing != null) {
            return rejoin(player, existing);
        }
        if (phase != Phase.WAITING) {
            message(player, "&c这一局已经开始，不能中途加入。");
            return false;
        }
        if (participants.size() >= maxPlayers) {
            message(player, "&c房间已满。");
            return false;
        }
        int team = mode == RoomMode.TEAM ? smallestTeam() : 0;
        Participant participant = new Participant(player.getUniqueId(), player.getName(), team);
        participants.put(participant.uuid(), participant);
        saveState(player);
        prepareWaitingPlayer(player);
        Location wait = waitingSpawn();
        if (wait != null) {
            player.teleport(wait);
        }
        HubAPI.setGame(player.getUniqueId(), GAME_NAME);
        if (!party) {
            HubAPI.announceJoin(plugin.getName(), player.getName(), id);
        }
        broadcast("&a" + player.getName() + " 加入了房间 &e" + id + " &7(" + participants.size() + "/" + maxPlayers + ")");
        updateArena();
        countdown.update();
        updateSidebar();
        return true;
    }

    private boolean rejoin(Player player, Participant participant) {
        if (ending || phase == Phase.ENDED) {
            return false;
        }
        participant.setOnline(true);
        if (participant.lastLocation() == null) {
            participant.setLastLocation(player.getLocation());
        }
        offlineSince.remove(player.getUniqueId());
        HubAPI.setGame(player.getUniqueId(), GAME_NAME);
        if (phase == Phase.RUNNING) {
            HubAPI.setPlaying(player.getUniqueId(), GAME_NAME);
            if (participant.alive()) {
                Location target = participant.lastLocation() != null
                        ? participant.lastLocation() : spawnOf(participant);
                restoreGameInventory(participant, player);
                player.teleport(target);
                player.setGameMode(GameMode.SURVIVAL);
            } else {
                player.setGameMode(GameMode.SPECTATOR);
                player.teleport(spectatorPoint());
            }
            applyPlayerTime(player);
        } else if (phase == Phase.WAITING || phase == Phase.PREPARING || phase == Phase.STARTING) {
            prepareWaitingPlayer(player);
            Location wait = waitingSpawn();
            if (wait != null) {
                player.teleport(wait);
            }
        } else {
            player.setGameMode(GameMode.SPECTATOR);
            player.teleport(spectatorPoint());
        }
        broadcast("&a" + player.getName() + " 重新连接，回到了房间。");
        updateSidebar();
        return true;
    }

    /** 退出房间（主动离开/回主城）。 */
    public void leave(Player player, boolean toLobby) {
        Participant participant = participants.get(player.getUniqueId());
        if (participant == null) {
            return;
        }
        if (phase == Phase.ENDED) {
            participants.remove(player.getUniqueId());
            if (player.isOnline()) {
                respawnIfDead(player);
                restore(player);
            }
            HubAPI.clearGame(player.getUniqueId());
            if (toLobby && player.isOnline()) {
                HubAPI.teleportToLobby(player);
            }
            return;
        }
        boolean running = phase == Phase.RUNNING || phase == Phase.PREPARING || phase == Phase.STARTING;
        if (running && participant.alive()) {
            // 对局中主动离开视为淘汰，避免房间被离线席位拖住。
            participant.setAlive(false);
            participant.setOnline(false);
            noteElimination(player.getUniqueId());
            broadcast("&e" + player.getName() + " 离开了游戏。");
        } else {
            participants.remove(player.getUniqueId());
            broadcast("&7" + player.getName() + " 离开了房间。");
        }
        countdown.removeReady(player.getUniqueId());
        if (player.isOnline()) {
            respawnIfDead(player);
            restore(player);
        }
        HubAPI.clearGame(player.getUniqueId());
        if (toLobby && player.isOnline()) {
            HubAPI.teleportToLobby(player);
        }
        if (participants.isEmpty()) {
            destroy();
            return;
        }
        if (host.equals(player.getUniqueId())) {
            transferHost();
        }
        if (phase == Phase.WAITING) {
            refreshWaitItems();
            countdown.update();
        }
        updateArena();
        updateSidebar();
        if (running) {
            checkWin();
        }
    }

    /** 掉线。等待室直接退出；对局中保留席位。 */
    public void handleQuit(Player player) {
        Participant participant = participants.get(player.getUniqueId());
        if (participant == null) {
            return;
        }
        if (phase == Phase.RUNNING || phase == Phase.PREPARING || phase == Phase.STARTING) {
            participant.setOnline(false);
            participant.setLastLocation(player.getLocation());
            captureGameInventory(participant, player);
            offlineSince.put(player.getUniqueId(), System.currentTimeMillis());
            HubAPI.clearGame(player.getUniqueId());
            broadcast("&e" + player.getName() + " 掉线了，重连后会回到本局。");
            updateSidebar();
            return;
        }
        participants.remove(player.getUniqueId());
        countdown.removeReady(player.getUniqueId());
        restore(player);
        HubAPI.clearGame(player.getUniqueId());
        broadcast("&7" + player.getName() + " 离开了房间。");
        if (participants.isEmpty()) {
            destroy();
            return;
        }
        if (host.equals(player.getUniqueId())) {
            transferHost();
        }
        refreshWaitItems();
        countdown.update();
        updateArena();
        updateSidebar();
    }

    private void transferHost() {
        Player next = onlinePlayers().stream().findFirst().orElse(null);
        if (next != null) {
            host = next.getUniqueId();
            broadcast("&e房主已转移给 " + next.getName() + "。");
            refreshWaitItems();
        }
    }

    private boolean isHostOrAdmin(Player player) {
        if (player == null) {
            return false;
        }
        if (player.getUniqueId().equals(host)) {
            return true;
        }
        return player.hasPermission("deathswap.admin");
    }

    // ---------- 等待室道具 ----------

    private void prepareWaitingPlayer(Player player) {
        player.setGameMode(GameMode.ADVENTURE);
        player.setAllowFlight(false);
        player.setFlying(false);
        player.resetPlayerTime();
        player.getInventory().clear();
        player.getInventory().setArmorContents(new ItemStack[4]);
        player.getInventory().setItemInOffHand(null);
        countdown.giveReadyItem(player);
        refreshWaitItems(player);
        player.updateInventory();
    }

    public void refreshWaitItems() {
        for (Player player : onlinePlayers()) {
            refreshWaitItems(player);
        }
    }

    public void refreshWaitItems(Player player) {
        if (com.hub.room.GameDelegation.includesPlayer(player.getUniqueId())) {
            // 街机派对接管期间不发开始/选队/退出道具，由派对统一调度
            player.getInventory().setItem(SLOT_START, null);
            player.getInventory().setItem(SLOT_TEAM, null);
            player.getInventory().setItem(SLOT_LEAVE, null);
            player.updateInventory();
            return;
        }
        player.getInventory().setItem(SLOT_START, isHostOrAdmin(player) ? startItem() : null);
        player.getInventory().setItem(SLOT_TEAM, mode == RoomMode.TEAM ? teamItem() : null);
        player.getInventory().setItem(SLOT_LEAVE, leaveItem());
        player.updateInventory();
    }

    public ItemStack startItem() {
        return menuItem(Material.PAPER, "&a开始游戏", "start",
                List.of("&7房主或管理员右键开始对局"));
    }

    public ItemStack teamItem() {
        return menuItem(Material.WHITE_WOOL, "&b选择队伍", "team",
                List.of("&7右键打开队伍菜单"));
    }

    public ItemStack leaveItem() {
        return menuItem(Material.RED_BED, "&c离开房间", "leave",
                List.of("&7右键退出并回到主城"));
    }

    private ItemStack menuItem(Material material, String name, String action, List<String> lore) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return item;
        }
        meta.displayName(Chat.color(name));
        List<Component> loreComponents = new ArrayList<>();
        for (String line : lore) {
            loreComponents.add(Chat.color(line));
        }
        meta.lore(loreComponents);
        meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
        meta.getPersistentDataContainer().set(plugin.itemKey(), PersistentDataType.STRING, action);
        item.setItemMeta(meta);
        return item;
    }

    // ---------- 队伍 ----------

    private int smallestTeam() {
        int best = 0;
        int bestSize = Integer.MAX_VALUE;
        for (int i = 0; i < teamCount; i++) {
            int size = teamSize(i);
            if (size < bestSize) {
                bestSize = size;
                best = i;
            }
        }
        return best;
    }

    public void setTeam(Player player, int teamId) {
        if (mode != RoomMode.TEAM || phase != Phase.WAITING) {
            return;
        }
        Participant participant = participants.get(player.getUniqueId());
        if (participant == null || teamId < 0 || teamId >= teamCount) {
            return;
        }
        participant.setTeamId(teamId);
        refreshWaitItems(player);
        message(player, "&a你加入了 " + TeamColor.forIndex(teamId).colored() + "&a。");
        updateSidebar();
    }

    public List<Participant> teamMembers(int teamId) {
        List<Participant> out = new ArrayList<>();
        for (Participant participant : participants.values()) {
            if (participant.teamId() == teamId) {
                out.add(participant);
            }
        }
        return out;
    }

    // ---------- 开局 ----------

    public boolean startGame(Player starter) {
        if (phase != Phase.WAITING) {
            message(starter, "&c房间已经开始了。");
            return false;
        }
        if (!isHostOrAdmin(starter)) {
            message(starter, "&c只有房主或管理员能开始游戏。");
            return false;
        }
        if (!canStart()) {
            message(starter, "&c人数不足：" + (mode == RoomMode.SOLO
                    ? "至少需要 " + minPlayers() + " 名玩家。" : "至少需要 2 个非空队伍。"));
            return false;
        }
        countdown.cancel();
        actuallyStart();
        return true;
    }

    /** 街机派对从控制台开局：不需要房主权限。 */
    public void partyStart() {
        if (!party || phase != Phase.WAITING) {
            return;
        }
        if (!canStart()) {
            broadcast("&c人数不足，无法开始。");
            ArcadeBridge.aborted("deathswap");
            reportedToArcade = true;
            return;
        }
        countdown.cancel();
        actuallyStart();
    }

    public boolean canStart() {
        if (mode == RoomMode.SOLO) {
            return onlinePlayers().size() >= minPlayers();
        }
        int nonEmpty = 0;
        for (int i = 0; i < teamCount; i++) {
            if (teamSize(i) > 0) {
                nonEmpty++;
            }
        }
        return nonEmpty >= 2 && onlinePlayers().size() >= 2;
    }

    private void actuallyStart() {
        if (phase != Phase.WAITING) {
            return;
        }
        if (!canStart()) {
            broadcast("&c人数不足，已取消开局。");
            return;
        }
        phase = Phase.PREPARING;
        updateArena();
        World world = plugin.gameWorld();
        if (world == null) {
            abort("&c找不到游戏世界 " + plugin.getConfig().getString("world", "world_ds")
                    + "，请检查 GameWorlds 配置。");
            return;
        }
        world.setDifficulty(Difficulty.HARD);
        world.setPVP(true);
        world.setGameRule(GameRule.KEEP_INVENTORY, true);
        // 关闭自然刷怪；怪物只由插件的定制刷怪和刷怪笼产生
        world.setGameRule(GameRule.DO_MOB_SPAWNING, false);
        world.setGameRule(GameRule.DO_MOB_LOOT, true);
        // 开局固定白天，不再自然流逝；第 N 次交换时由玩家时间切到夜晚
        world.setGameRule(GameRule.DO_DAYLIGHT_CYCLE, false);
        world.setTime(startTime());

        int islandCount = mode == RoomMode.SOLO
                ? Math.max(2, participants.size())
                : Math.max(2, nonEmptyTeams().size());
        List<Integer> membersPerIsland = new ArrayList<>();
        if (mode == RoomMode.TEAM) {
            for (int teamId : nonEmptyTeams()) {
                membersPerIsland.add(Math.max(1, teamSize(teamId)));
            }
        } else {
            for (int i = 0; i < participants.size(); i++) {
                membersPerIsland.add(1);
            }
        }
        while (membersPerIsland.size() < islandCount) {
            membersPerIsland.add(1);
        }
        islands.clear();
        islands.addAll(plugin.islandGenerator().plan(world, regionId, membersPerIsland,
                participants.size(), centerX, centerZ));
        broadcast("&7正在生成 " + islandCount + " 座浮空岛…");
        editor = new StagedEditor(plugin, world, plugin.getConfig().getInt("map.blocks-per-tick", 12000));
        generateIsland(0);
    }

    private List<Integer> nonEmptyTeams() {
        List<Integer> out = new ArrayList<>();
        for (int i = 0; i < teamCount; i++) {
            if (teamSize(i) > 0) {
                out.add(i);
            }
        }
        return out;
    }

    private void generateIsland(int index) {
        if (phase != Phase.PREPARING) {
            return;
        }
        if (index >= islands.size()) {
            afterGeneration();
            return;
        }
        Island island = islands.get(index);
        List<Edit> edits = new ArrayList<>();
        List<IslandGenerator.SpawnerSpec> spawners = new ArrayList<>();
        try {
            plugin.islandGenerator().build(island, edits, spawners);
        } catch (RuntimeException ex) {
            plugin.getLogger().severe("生成岛屿失败：" + ex);
            abort("&c地图生成失败，已取消开局。");
            return;
        }
        for (Player player : onlinePlayers()) {
            Msg.actionBar(player, "&e正在生成地图 &f" + (index + 1) + "/" + islands.size()
                    + " &7(" + island.theme().display() + ")");
        }
        editor.apply(edits, () -> {
            plugin.islandGenerator().applyBiome(island);
            plugin.islandGenerator().finalizeSpawn(island);
            applySpawners(island, spawners);
            spawnPassiveMobs(island);
            generateIsland(index + 1);
        });
    }

    private void applySpawners(Island island, List<IslandGenerator.SpawnerSpec> spawners) {
        World world = island.world();
        for (IslandGenerator.SpawnerSpec spec : spawners) {
            Block block = world.getBlockAt(spec.x(), spec.y(), spec.z());
            BlockState state = block.getState();
            if (state instanceof CreatureSpawner spawner) {
                spawner.setSpawnedType(spec.type());
                spawner.setDelay(20);
                spawner.update(true, false);
            }
        }
    }

    private void spawnPassiveMobs(Island island) {
        List<EntityType> types = new ArrayList<>(island.theme().passives());
        types.removeIf(Room::isAquatic);
        if (types.isEmpty()) {
            types.add(EntityType.CHICKEN);
        }
        for (int i = 0; i < 3; i++) {
            Location location = randomSurface(island);
            if (location == null) {
                continue;
            }
            Entity entity = island.world().spawnEntity(location, types.get(random.nextInt(types.size())));
            entity.setPersistent(true);
            spawnedEntities.add(entity.getUniqueId());
        }
    }

    private static boolean isAquatic(EntityType type) {
        return type == EntityType.AXOLOTL || type == EntityType.GLOW_SQUID
                || type == EntityType.SQUID || type == EntityType.TROPICAL_FISH;
    }

    private Location randomSurface(Island island) {
        World world = island.world();
        for (int attempt = 0; attempt < 20; attempt++) {
            double angle = random.nextDouble() * Math.PI * 2;
            double dist = Math.sqrt(random.nextDouble()) * (island.radius() - 3);
            int x = island.centerX() + (int) Math.round(Math.cos(angle) * dist);
            int z = island.centerZ() + (int) Math.round(Math.sin(angle) * dist);
            int y = world.getHighestBlockYAt(x, z);
            Material ground = world.getBlockAt(x, y, z).getType();
            if (ground == Material.WATER || ground == Material.LAVA || ground == Material.AIR
                    || ground == Material.BARRIER) {
                continue;
            }
            return new Location(world, x + 0.5, y + 1.1, z + 0.5);
        }
        return null;
    }

    private void afterGeneration() {
        if (phase != Phase.PREPARING) {
            return;
        }
        if (!canStart()) {
            abort("&c人数不足，已取消开局。");
            return;
        }
        phase = Phase.STARTING;
        startCountdown();
    }

    private void startCountdown() {
        int seconds = Math.max(1, plugin.getConfig().getInt("room.start-countdown-seconds", 3));
        new BukkitRunnable() {
            int left = seconds;

            @Override
            public void run() {
                if (phase != Phase.STARTING) {
                    cancel();
                    return;
                }
                if (left <= 0) {
                    cancel();
                    beginRunning();
                    return;
                }
                for (Player player : onlinePlayers()) {
                    Chat.title(player, "&e&l" + left, "&7即将进行死亡交换比赛");
                    player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 1f, 1.2f);
                }
                left--;
            }
        }.runTaskTimer(plugin, 0L, 20L);
    }

    private void beginRunning() {
        if (phase != Phase.STARTING) {
            return;
        }
        if (!canStart()) {
            abort("&c人数不足，已取消开局。");
            return;
        }
        World world = plugin.gameWorld();
        if (world == null) {
            abort("&c游戏世界不存在。");
            return;
        }
        if (islands.isEmpty()) {
            abort("&c地图生成失败，已取消开局。");
            return;
        }
        phase = Phase.RUNNING;
        startMillis = System.currentTimeMillis();
        secondsElapsed = 0;
        emptySeconds = 0;
        swapsDone = 0;
        swapSecondsLeft = Math.max(5, plugin.getConfig().getInt("swap.interval-seconds", 30));
        mobSecondsLeft = Math.max(5, plugin.getConfig().getInt("mobs.interval-seconds", 30));
        teamIslands.clear();

        List<Integer> teams = nonEmptyTeams();
        for (int i = 0; i < teams.size() && i < islands.size(); i++) {
            teamIslands.put(teams.get(i), islands.get(i));
        }

        int soloIndex = 0;
        for (Participant participant : participants.values()) {
            Player player = Bukkit.getPlayer(participant.uuid());
            if (mode == RoomMode.SOLO) {
                participant.setIsland(islands.get(soloIndex % islands.size()));
                soloIndex++;
            } else {
                participant.setIsland(teamIslands.get(participant.teamId()));
            }
            if (player != null && player.isOnline()) {
                participant.setOnline(true);
                prepareFightingPlayer(player);
                applyPlayerTime(player);
                HubAPI.setPlaying(player.getUniqueId(), GAME_NAME);
                if (participant.island() != null) {
                    player.teleport(spawnOf(participant));
                }
            }
        }
        broadcast("&6&l死亡交换开始！&r 每 &e" + swapSecondsLeft + "&r 秒全员交换一次位置，活到最后获胜。");
        for (Player player : onlinePlayers()) {
            player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1f, 1f);
        }
        updateArena();
        tickTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, 20L);
        updateSidebar();
    }

    private void prepareFightingPlayer(Player player) {
        player.closeInventory();
        player.setGameMode(GameMode.SURVIVAL);
        player.setAllowFlight(false);
        player.setFlying(false);
        player.getInventory().clear();
        player.getInventory().setArmorContents(new ItemStack[4]);
        player.getInventory().setItemInOffHand(null);
        // 开局一套石质工具
        player.getInventory().setItem(0, new ItemStack(Material.STONE_SWORD));
        player.getInventory().setItem(1, new ItemStack(Material.STONE_PICKAXE));
        player.getInventory().setItem(2, new ItemStack(Material.STONE_AXE));
        player.getInventory().setItem(3, new ItemStack(Material.STONE_SHOVEL));
        player.getInventory().setItem(4, new ItemStack(Material.STONE_HOE));
        // 一组牛排放在快捷栏最后一格（槽位 8）
        player.getInventory().setItem(8, new ItemStack(Material.COOKED_BEEF, 64));
        player.setHealth(player.getMaxHealth());
        player.setFoodLevel(20);
        player.setSaturation(5f);
        player.setFireTicks(0);
        player.setFallDistance(0f);
        player.setVelocity(new org.bukkit.util.Vector(0, 0, 0));
        player.setCanPickupItems(true);
        for (PotionEffect effect : new ArrayList<>(player.getActivePotionEffects())) {
            player.removePotionEffect(effect.getType());
        }
        player.updateInventory();
    }

    private Location spawnOf(Participant participant) {
        Island island = participant.island();
        if (island != null) {
            return island.spawn();
        }
        World world = plugin.gameWorld();
        return world == null ? null : new Location(world, centerX + 0.5, plugin.getConfig().getInt("map.surface-y", 96) + 1, centerZ + 0.5);
    }

    private Location spectatorPoint() {
        World world = plugin.gameWorld();
        int y = plugin.getConfig().getInt("map.surface-y", 96) + 45;
        return world == null ? null : new Location(world, centerX + 0.5, y, centerZ + 0.5);
    }

    public Location spectatorLocation() {
        return spectatorPoint();
    }

    /** 房间的等待区：在区域中心高处的一块封闭平台。 */
    public Location waitingSpawn() {
        ensureWaitingArea();
        return waitingSpawn == null ? null : waitingSpawn.clone();
    }

    private void ensureWaitingArea() {
        if (waitingBuilt) {
            return;
        }
        World world = plugin.gameWorld();
        if (world == null) {
            return;
        }
        int surface = plugin.getConfig().getInt("map.surface-y", 96);
        int y = plugin.getConfig().getInt("map.waiting-y", surface + 50);
        int half = 6;
        for (int dx = -half; dx <= half; dx++) {
            for (int dz = -half; dz <= half; dz++) {
                world.getBlockAt(centerX + dx, y, centerZ + dz).setType(Material.SMOOTH_STONE, false);
                world.getBlockAt(centerX + dx, y - 1, centerZ + dz).setType(Material.STONE_BRICKS, false);
            }
        }
        for (int dx = -half; dx <= half; dx++) {
            for (int dz = -half; dz <= half; dz++) {
                if (Math.abs(dx) == half || Math.abs(dz) == half) {
                    for (int h = 1; h <= 3; h++) {
                        world.getBlockAt(centerX + dx, y + h, centerZ + dz).setType(Material.BARRIER, false);
                    }
                }
            }
        }
        waitingSpawn = new Location(world, centerX + 0.5, y + 1.0, centerZ + 0.5, 0f, 0f);
        waitingBuilt = true;
    }

    // ---------- 每秒逻辑 ----------

    private void tick() {
        if (phase != Phase.RUNNING) {
            return;
        }
        if (party) {
            String display = ArcadeBridge.currentGameDisplay();
            if (display == null || !display.equals(GAME_NAME)) {
                abandonForParty();
                return;
            }
        }
        secondsElapsed++;
        if (onlinePlayers().isEmpty()) {
            emptySeconds++;
            if (emptySeconds >= Math.max(10, plugin.getConfig().getInt("room.empty-grace-seconds", 90))) {
                abort("&7全员掉线，房间已关闭。");
                return;
            }
        } else {
            emptySeconds = 0;
        }

        // 掉线太久仍未回来：直接淘汰，避免一个离线席位把对局无限拖住。
        long now = System.currentTimeMillis();
        long offlineLimit = Math.max(30, plugin.getConfig().getInt("room.offline-eliminate-seconds", 120)) * 1000L;
        boolean eliminatedOffline = false;
        java.util.Iterator<Map.Entry<UUID, Long>> offlineIterator = offlineSince.entrySet().iterator();
        while (offlineIterator.hasNext()) {
            Map.Entry<UUID, Long> entry = offlineIterator.next();
            Participant participant = participants.get(entry.getKey());
            if (participant == null || participant.online()) {
                offlineIterator.remove();
                continue;
            }
            if (participant.alive() && now - entry.getValue() >= offlineLimit) {
                participant.setAlive(false);
                noteElimination(participant.uuid());
                broadcast("&7" + participant.name() + " 掉线太久，已被淘汰。");
                eliminatedOffline = true;
                offlineIterator.remove();
            }
        }
        if (eliminatedOffline) {
            updateSidebar();
            checkWin();
            if (phase != Phase.RUNNING) {
                return;
            }
        }

        swapSecondsLeft--;
        if (warnAt(swapSecondsLeft)) {
            for (Player player : onlinePlayers()) {
                Msg.actionBar(player, "&e交换倒计时 &c&l" + swapSecondsLeft + "s");
                player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 1f,
                        1.5f - swapSecondsLeft * 0.05f);
            }
        }
        if (swapSecondsLeft <= 0) {
            swapSecondsLeft = Math.max(5, plugin.getConfig().getInt("swap.interval-seconds", 30));
            swap();
            updateSidebar();
        }

        if (mobsEnabled() && swapsDone >= mobStartAfterSwaps()) {
            mobSecondsLeft--;
            if (mobSecondsLeft <= 0) {
                mobSecondsLeft = Math.max(5, plugin.getConfig().getInt("mobs.interval-seconds", 30));
                spawnMobs();
            }
        }
        updateSidebar();
    }

    private int mobStartAfterSwaps() {
        return Math.max(0, plugin.getConfig().getInt("mobs.start-after-swaps", 5));
    }

    private boolean mobsEnabled() {
        return plugin.getConfig().getBoolean("mobs.enabled", true);
    }

    private long startTime() {
        return plugin.getConfig().getLong("map.start-time", 1000L);
    }

    private int nightAtSwaps() {
        return Math.max(0, plugin.getConfig().getInt("map.night-at-swaps", 5));
    }

    private long nightTime() {
        return plugin.getConfig().getLong("map.night-time", 18000L);
    }

    /** 用客户端时间给每个玩家显示白天/夜晚（同一世界里多个房间互不影响）。 */
    private void applyPlayerTime(Player player) {
        if (player == null) {
            return;
        }
        long time = (nightAtSwaps() > 0 && swapsDone >= nightAtSwaps()) ? nightTime() : startTime();
        player.setPlayerTime(time, false);
    }

    private boolean warnAt(int seconds) {
        for (Integer value : plugin.getConfig().getIntegerList("swap.warnings")) {
            if (value != null && value == seconds) {
                return true;
            }
        }
        return false;
    }

    // ---------- 交换 ----------

    private void swap() {
        if (phase != Phase.RUNNING) {
            return;
        }
        // 有人已经在主城/别的世界（例如回大厅的瞬间、重连窗口）：先按离场处理，
        // 绝不能把主城坐标当成交换目标，否则其他人会被一起传回大厅。
        World gameWorld = plugin.gameWorld();
        for (Participant participant : new ArrayList<>(participants.values())) {
            Player player = Bukkit.getPlayer(participant.uuid());
            if (participant.alive() && participant.online() && player != null && player.isOnline()
                    && gameWorld != null && player.getWorld() != gameWorld) {
                participant.setAlive(false);
                participant.addDeath();
                noteElimination(participant.uuid());
                broadcast("&7" + participant.name() + " 离开了对局。");
            }
        }
        checkWin();
        if (phase != Phase.RUNNING) {
            return;
        }

        List<Participant> aliveOnline = new ArrayList<>();
        for (Participant participant : participants.values()) {
            Player player = Bukkit.getPlayer(participant.uuid());
            if (participant.alive() && participant.online() && player != null && player.isOnline()
                    && gameWorld != null && player.getWorld() == gameWorld) {
                aliveOnline.add(participant);
            }
        }
        if (aliveOnline.size() < 2) {
            return;
        }
        if (mode == RoomMode.SOLO) {
            swapSolo(aliveOnline);
        } else {
            swapTeams(aliveOnline);
        }
        for (Participant participant : aliveOnline) {
            Player player = Bukkit.getPlayer(participant.uuid());
            if (player != null) {
                player.setFallDistance(0f);
                player.setVelocity(new org.bukkit.util.Vector(0, 0, 0));
                player.playSound(player.getLocation(), Sound.ENTITY_ENDERMAN_TELEPORT, 1f, 1f);
                Chat.title(player, "&d&l交换！", "&7你已经来到了别人的位置");
            }
        }
        swapsDone++;
        int startAfter = mobStartAfterSwaps();
        if (startAfter > 0 && swapsDone == startAfter) {
            broadcast("&c怪物开始刷新了，小心！");
            mobSecondsLeft = Math.max(5, plugin.getConfig().getInt("mobs.interval-seconds", 30));
        }
        if (nightAtSwaps() > 0 && swapsDone == nightAtSwaps()) {
            for (Player player : onlinePlayers()) {
                applyPlayerTime(player);
                player.playSound(player.getLocation(), Sound.AMBIENT_CAVE, 1f, 0.8f);
            }
            broadcast("&9天色暗了下来……");
        }
    }

    /** 只在游戏世界内传送；防止把主城坐标当成交换目标。 */
    private void teleportWithinGame(Player player, Location location) {
        if (player == null || location == null) {
            return;
        }
        World world = plugin.gameWorld();
        if (world == null || location.getWorld() != world) {
            return;
        }
        player.teleport(location);
    }

    private void swapSolo(List<Participant> aliveOnline) {        Map<UUID, Snapshot> snapshots = new HashMap<>();
        for (Participant participant : aliveOnline) {
            Player player = Bukkit.getPlayer(participant.uuid());
            if (player != null) {
                snapshots.put(participant.uuid(),
                        new Snapshot(player.getLocation().clone(), participant.island()));
            }
        }
        List<Participant> order = new ArrayList<>(aliveOnline);
        Collections.shuffle(order, random);
        int n = order.size();
        for (int i = 0; i < n; i++) {
            Participant source = order.get(i);
            Participant target = order.get((i + 1) % n);
            Snapshot snapshot = snapshots.get(target.uuid());
            if (snapshot == null) {
                continue;
            }
            Player player = Bukkit.getPlayer(source.uuid());
            if (player == null) {
                continue;
            }
            teleportWithinGame(player, snapshot.location());
            source.setIsland(snapshot.island());
        }
    }

    private void swapTeams(List<Participant> aliveOnline) {
        Map<UUID, Snapshot> snapshots = new HashMap<>();
        Map<Integer, List<Participant>> byTeam = new LinkedHashMap<>();
        for (Participant participant : aliveOnline) {
            Player player = Bukkit.getPlayer(participant.uuid());
            if (player != null) {
                snapshots.put(participant.uuid(),
                        new Snapshot(player.getLocation().clone(), participant.island()));
                byTeam.computeIfAbsent(participant.teamId(), k -> new ArrayList<>()).add(participant);
            }
        }
        List<Integer> teams = new ArrayList<>(byTeam.keySet());
        if (teams.size() < 2) {
            return;
        }
        Collections.shuffle(teams, random);
        for (int i = 0; i < teams.size(); i++) {
            int sourceTeam = teams.get(i);
            int targetTeam = teams.get((i + 1) % teams.size());
            List<Participant> sourceMembers = new ArrayList<>(byTeam.get(sourceTeam));
            List<Participant> targetMembers = new ArrayList<>(byTeam.get(targetTeam));
            sourceMembers.sort(Comparator.comparing(Participant::name));
            targetMembers.sort(Comparator.comparing(Participant::name));
            Island targetIsland = null;
            if (!targetMembers.isEmpty()) {
                Snapshot first = snapshots.get(targetMembers.get(0).uuid());
                targetIsland = first == null ? null : first.island();
            }
            for (int j = 0; j < sourceMembers.size(); j++) {
                Participant source = sourceMembers.get(j);
                Player player = Bukkit.getPlayer(source.uuid());
                if (player == null) {
                    continue;
                }
                if (j < targetMembers.size()) {
                    Snapshot snapshot = snapshots.get(targetMembers.get(j).uuid());
                    if (snapshot != null) {
                        teleportWithinGame(player, snapshot.location());
                        source.setIsland(snapshot.island());
                    }
                } else if (targetIsland != null) {
                    Location spawn = targetIsland.spawn();
                    teleportWithinGame(player, spawn.clone().add(
                            random.nextDouble() * 4 - 2, 0, random.nextDouble() * 4 - 2));
                    source.setIsland(targetIsland);
                }
            }
        }
    }

    // ---------- 定制刷怪 ----------

    private void spawnMobs() {
        if (phase != Phase.RUNNING || !mobsEnabled()) {
            return;
        }
        int min = Math.max(0, plugin.getConfig().getInt("mobs.min-per-island", 1));
        int max = Math.max(min, plugin.getConfig().getInt("mobs.max-per-island", 2));
        int cap = Math.max(1, plugin.getConfig().getInt("mobs.max-per-island-alive", 16));
        int tier = (int) Math.min(4, secondsElapsed / 180);
        for (Island island : islands) {
            int nearby = countMonsters(island);
            if (nearby >= cap) {
                continue;
            }
            int count = min + (max > min ? random.nextInt(max - min + 1) : 0);
            for (int i = 0; i < count; i++) {
                Location location = randomSurface(island);
                if (location == null) {
                    continue;
                }
                List<EntityType> types = island.theme().hostiles();
                EntityType type = types.get(random.nextInt(types.size()));
                Entity entity = island.world().spawnEntity(location, type);
                entity.setPersistent(true);
                spawnedEntities.add(entity.getUniqueId());
                if (entity instanceof PiglinAbstract piglin) {
                    piglin.setImmuneToZombification(true);
                    piglin.setConversionTime(-1);
                }
                if (entity instanceof LivingEntity living) {
                    equip(living, tier);
                }
            }
        }
    }

    private int countMonsters(Island island) {
        Location center = new Location(island.world(), island.centerX() + 0.5,
                island.surfaceY(), island.centerZ() + 0.5);
        int count = 0;
        for (Entity entity : island.world().getNearbyEntities(center, island.wallRadius(),
                plugin.getConfig().getInt("map.depth", 48) + 260, island.wallRadius())) {
            if (entity instanceof Monster) {
                count++;
            }
        }
        return count;
    }

    private void equip(LivingEntity living, int tier) {
        EntityEquipment equipment = living.getEquipment();
        if (equipment == null) {
            return;
        }
        Material[] helmets = {Material.LEATHER_HELMET, Material.CHAINMAIL_HELMET,
                Material.IRON_HELMET, Material.DIAMOND_HELMET, Material.NETHERITE_HELMET};
        int maxIndex = Math.min(tier, helmets.length - 1);
        equipment.setHelmet(enchanted(helmets[random.nextInt(maxIndex + 1)], tier));
        equipment.setHelmetDropChance(0f);
        if (random.nextDouble() < 0.6) {
            Material[] chests = {Material.LEATHER_CHESTPLATE, Material.CHAINMAIL_CHESTPLATE,
                    Material.IRON_CHESTPLATE, Material.DIAMOND_CHESTPLATE, Material.NETHERITE_CHESTPLATE};
            equipment.setChestplate(enchanted(chests[random.nextInt(maxIndex + 1)], tier));
            equipment.setChestplateDropChance(0f);
        }
        if (random.nextDouble() < 0.5) {
            Material[] legs = {Material.LEATHER_LEGGINGS, Material.CHAINMAIL_LEGGINGS,
                    Material.IRON_LEGGINGS, Material.DIAMOND_LEGGINGS, Material.NETHERITE_LEGGINGS};
            equipment.setLeggings(enchanted(legs[random.nextInt(maxIndex + 1)], tier));
            equipment.setLeggingsDropChance(0f);
        }
        if (random.nextDouble() < 0.5) {
            Material[] boots = {Material.LEATHER_BOOTS, Material.CHAINMAIL_BOOTS,
                    Material.IRON_BOOTS, Material.DIAMOND_BOOTS, Material.NETHERITE_BOOTS};
            equipment.setBoots(enchanted(boots[random.nextInt(maxIndex + 1)], tier));
            equipment.setBootsDropChance(0f);
        }
        if (random.nextDouble() < 0.7) {
            Material[] weapons = {Material.WOODEN_SWORD, Material.STONE_SWORD, Material.IRON_SWORD,
                    Material.DIAMOND_SWORD, Material.NETHERITE_SWORD};
            equipment.setItemInMainHand(enchanted(weapons[random.nextInt(maxIndex + 1)], tier));
            equipment.setItemInMainHandDropChance(0f);
        }
    }

    private ItemStack enchanted(Material material, int tier) {
        ItemStack item = new ItemStack(material);
        int level = 1 + Math.min(2, tier);
        if (material.name().endsWith("_SWORD")) {
            item.addUnsafeEnchantment(Enchantment.SHARPNESS, level);
        } else {
            item.addUnsafeEnchantment(Enchantment.PROTECTION, level);
        }
        return item;
    }

    // ---------- 死亡 / 胜负 ----------

    /** 对局中血量将归零：取消死亡，直接切成旁观者。 */
    public void eliminate(Player player, Player killer) {
        if (phase != Phase.RUNNING) {
            return;
        }
        Participant participant = participants.get(player.getUniqueId());
        if (participant == null || !participant.alive()) {
            return;
        }
        participant.setAlive(false);
        participant.addDeath();
        participant.setLastLocation(player.getLocation());
        noteElimination(player.getUniqueId());

        // 不进入死亡界面：回满血、清状态，然后直接切旁观
        player.setHealth(player.getMaxHealth());
        player.setFoodLevel(20);
        player.setSaturation(5f);
        player.setFireTicks(0);
        player.setFallDistance(0f);
        for (PotionEffect effect : new ArrayList<>(player.getActivePotionEffects())) {
            player.removePotionEffect(effect.getType());
        }
        player.setGameMode(GameMode.SPECTATOR);
        player.setAllowFlight(true);
        player.setFlying(true);
        Location point = spectatorPoint();
        if (point != null) {
            player.teleport(point);
        }
        Chat.title(player, "&c&l你被淘汰了", "&7继续观战");

        if (killer != null && !killer.getUniqueId().equals(player.getUniqueId())) {
            Participant killerParticipant = participants.get(killer.getUniqueId());
            if (killerParticipant != null && killerParticipant.alive()) {
                killerParticipant.addKill();
                plugin.stats().addKill(killerParticipant.uuid(), killerParticipant.name());
                broadcast("&e" + killer.getName() + " &7淘汰了 &f" + player.getName());
            } else {
                broadcast("&7" + player.getName() + " 阵亡了");
            }
        } else {
            broadcast("&7" + player.getName() + " 阵亡了");
        }
        updateSidebar();
        Bukkit.getScheduler().runTaskLater(plugin, this::checkWin, 1L);
    }

    public void handleDeath(Player player, Player killer, org.bukkit.event.entity.PlayerDeathEvent event) {
        // 正常对局的致命伤害已经在 onFatalDamage 里拦截，不会真的死亡；
        // 这里兜底 /kill、其他插件击杀等路径：不掉落、立即淘汰并结束死亡界面。
        event.setKeepInventory(true);
        event.setDroppedExp(0);
        event.getDrops().clear();
        event.setDeathMessage(null);
        eliminate(player, killer);
        // 兜底路径确实已经触发过死亡：下一 tick 无条件补一次重生包，关掉死亡界面。
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (player.isOnline()) {
                try {
                    player.spigot().respawn();
                } catch (IllegalStateException ignored) {
                }
            }
        }, 1L);
    }

    /** 若玩家还停在死亡界面，先补发重生包，否则回城后客户端会一直卡住。 */
    private void respawnIfDead(Player player) {
        if (player != null && player.isOnline() && player.isDead()) {
            try {
                player.spigot().respawn();
            } catch (IllegalStateException ignored) {
                // 极少数情况下服务端已经在处理重生，忽略即可
            }
        }
    }

    public void handleRespawn(Player player) {
        Participant participant = participants.get(player.getUniqueId());
        if (participant == null) {
            return;
        }
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!player.isOnline() || phase == Phase.ENDED) {
                return;
            }
            if (participant.alive()) {
                player.setGameMode(GameMode.SURVIVAL);
            } else if (phase == Phase.RUNNING) {
                player.setGameMode(GameMode.SPECTATOR);
                Location point = spectatorPoint();
                if (point != null) {
                    player.teleport(point);
                }
            }
        }, 1L);
    }

    private void checkWin() {
        if (phase != Phase.RUNNING) {
            return;
        }
        if (mode == RoomMode.SOLO) {
            long alive = participants.values().stream().filter(Participant::alive).count();
            if (alive <= 1) {
                endGame();
            }
        } else {
            Set<Integer> aliveTeams = new LinkedHashSet<>();
            for (Participant participant : participants.values()) {
                if (participant.alive()) {
                    aliveTeams.add(participant.teamId());
                }
            }
            if (aliveTeams.size() <= 1) {
                endGame();
            }
        }
    }

    private void endGame() {
        if (ending) {
            return;
        }
        phase = Phase.ENDED;
        List<Participant> winners = new ArrayList<>();
        if (mode == RoomMode.SOLO) {
            for (Participant participant : participants.values()) {
                if (participant.alive()) {
                    winners.add(participant);
                }
            }
        } else {
            Set<Integer> aliveTeams = new LinkedHashSet<>();
            for (Participant participant : participants.values()) {
                if (participant.alive()) {
                    aliveTeams.add(participant.teamId());
                }
            }
            if (aliveTeams.size() == 1) {
                int teamId = aliveTeams.iterator().next();
                for (Participant participant : participants.values()) {
                    if (participant.teamId() == teamId && participant.alive()) {
                        winners.add(participant);
                    }
                }
            }
        }
        String winnerNames = winners.stream().map(Participant::name).reduce((a, b) -> a + "、" + b).orElse("");
        if (winners.isEmpty()) {
            broadcast("&6&l游戏结束！&r 双方同归于尽，平局。");
        } else if (mode == RoomMode.TEAM) {
            TeamColor color = TeamColor.forIndex(winners.get(0).teamId());
            broadcast("&6&l游戏结束！&r 获胜队伍：" + color.colored() + " &f(" + winnerNames + ")");
        } else {
            broadcast("&6&l游戏结束！&r 最后的幸存者：&e" + winnerNames);
        }
        for (Participant participant : participants.values()) {
            plugin.stats().addGame(participant.uuid(), participant.name());
            if (winners.contains(participant)) {
                plugin.stats().addWin(participant.uuid(), participant.name());
            }
            Player player = Bukkit.getPlayer(participant.uuid());
            if (player != null) {
                Chat.title(player, winners.contains(participant) ? "&6&l胜利！" : "&7游戏结束",
                        winners.isEmpty() ? "&e平局" : "&e" + winnerNames);
                player.playSound(player.getLocation(), winners.contains(participant)
                        ? Sound.UI_TOAST_CHALLENGE_COMPLETE : Sound.ENTITY_WITHER_DEATH, 1f, 1f);
            }
        }
        plugin.stats().save();
        reportToArcade(winners);
        cleanup();
        plugin.rooms().removeRoom(this);
    }

    /** 记录淘汰顺序，用于街机派对的名次（第二/第三名）。 */
    private void noteElimination(UUID id) {
        if (id != null && !eliminationOrder.contains(id)) {
            eliminationOrder.add(id);
        }
    }

    /** 派对对局结算时把前三名报给街机派对。 */
    private void reportToArcade(List<Participant> winners) {
        if (!party || reportedToArcade) {
            return;
        }
        reportedToArcade = true;
        List<UUID> firsts = new ArrayList<>();
        for (Participant winner : winners) {
            firsts.add(winner.uuid());
        }
        List<UUID> seconds = new ArrayList<>();
        List<UUID> thirds = new ArrayList<>();
        List<UUID> reversed = new ArrayList<>(eliminationOrder);
        Collections.reverse(reversed);
        if (mode == RoomMode.SOLO) {
            if (!reversed.isEmpty()) {
                seconds.add(reversed.get(0));
            }
            if (reversed.size() > 1) {
                thirds.add(reversed.get(1));
            }
        } else {
            Set<Integer> winnerTeams = new HashSet<>();
            for (Participant winner : winners) {
                winnerTeams.add(winner.teamId());
            }
            List<Integer> teamOrder = new ArrayList<>();
            for (UUID id : reversed) {
                Participant participant = participants.get(id);
                if (participant == null || winnerTeams.contains(participant.teamId())
                        || teamOrder.contains(participant.teamId())) {
                    continue;
                }
                teamOrder.add(participant.teamId());
            }
            if (!teamOrder.isEmpty()) {
                collectTeam(teamOrder.get(0), seconds);
            }
            if (teamOrder.size() > 1) {
                collectTeam(teamOrder.get(1), thirds);
            }
        }
        ArcadeBridge.report("deathswap", firsts, seconds, thirds);
    }

    private void collectTeam(int teamId, List<UUID> out) {
        for (Participant participant : participants.values()) {
            if (participant.teamId() == teamId) {
                out.add(participant.uuid());
            }
        }
    }

    private void abort(String reason) {
        if (ending) {
            return;
        }
        if (party && !reportedToArcade) {
            reportedToArcade = true;
            ArcadeBridge.aborted("deathswap");
        }
        broadcast(reason);
        cleanup();
        plugin.rooms().removeRoom(this);
    }

    public void forceStop(String reason) {
        abort(reason);
    }

    /**
     * 街机派对已经切到下一局：安静地释放房间，不还原背包、不传送玩家，
     * 避免把已经被派对拉进下一局的人又传回主城。
     */
    private void abandonForParty() {
        if (ending) {
            return;
        }
        ending = true;
        countdown.cancel();
        if (tickTask != null) {
            tickTask.cancel();
            tickTask = null;
        }
        if (editor != null) {
            editor.cancel();
            editor = null;
        }
        plugin.sidebar().hide(key());
        removeSpawnedEntities();
        for (Player player : onlinePlayers()) {
            player.resetPlayerTime();
        }
        saved.clear();
        participants.clear();
        plugin.rooms().removeRoom(this);
    }

    /** 由 RoomManager 清理过期的派对房间时调用。 */
    public void abandonQuietly() {
        abandonForParty();
    }

    // ---------- 结算清理 ----------

    private void cleanup() {
        if (ending) {
            return;
        }
        ending = true;
        countdown.cancel();
        if (tickTask != null) {
            tickTask.cancel();
            tickTask = null;
        }
        if (editor != null) {
            editor.cancel();
            editor = null;
        }
        plugin.sidebar().hide(key());
        removeSpawnedEntities();
        offlineSince.clear();
        for (Player player : onlinePlayers()) {
            player.closeInventory();
            respawnIfDead(player);
            restore(player);
            HubAPI.clearGame(player.getUniqueId());
            HubAPI.teleportToLobby(player);
        }
        updateArena();
        HubAPI.removeArena(GAME_NAME, id);
    }

    private void removeSpawnedEntities() {
        for (UUID uuid : spawnedEntities) {
            Entity entity = Bukkit.getEntity(uuid);
            if (entity != null) {
                entity.remove();
            }
        }
        spawnedEntities.clear();
        for (Island island : islands) {
            Location center = new Location(island.world(), island.centerX() + 0.5,
                    island.surfaceY(), island.centerZ() + 0.5);
            for (Entity entity : island.world().getNearbyEntities(center, island.wallRadius(),
                    plugin.getConfig().getInt("map.depth", 48) + 260, island.wallRadius())) {
                if (entity instanceof Player) {
                    continue;
                }
                if (entity instanceof Monster || entity instanceof org.bukkit.entity.Item
                        || entity instanceof org.bukkit.entity.Projectile) {
                    entity.remove();
                }
            }
        }
    }

    /** 插件关闭时调用：不传送玩家，只还原状态。 */
    public void shutdown() {
        if (ending) {
            return;
        }
        ending = true;
        countdown.cancel();
        if (tickTask != null) {
            tickTask.cancel();
            tickTask = null;
        }
        if (editor != null) {
            editor.cancel();
            editor = null;
        }
        plugin.sidebar().hide(key());
        for (Player player : onlinePlayers()) {
            respawnIfDead(player);
            restore(player);
            HubAPI.clearGame(player.getUniqueId());
        }
    }

    private void destroy() {
        cleanup();
        plugin.rooms().removeRoom(this);
    }

    public void restoreAll() {
        for (Player player : onlinePlayers()) {
            restore(player);
        }
    }

    private void captureGameInventory(Participant participant, Player player) {
        ItemStack[] contents = player.getInventory().getContents();
        ItemStack[] copy = new ItemStack[contents.length];
        for (int i = 0; i < contents.length; i++) {
            copy[i] = contents[i] == null ? null : contents[i].clone();
        }
        ItemStack[] armor = player.getInventory().getArmorContents();
        ItemStack[] armorCopy = new ItemStack[armor.length];
        for (int i = 0; i < armor.length; i++) {
            armorCopy[i] = armor[i] == null ? null : armor[i].clone();
        }
        participant.setGameInventory(copy);
        participant.setGameArmor(armorCopy);
        participant.setGameOffhand(player.getInventory().getItemInOffHand().clone());
    }

    private void restoreGameInventory(Participant participant, Player player) {
        if (participant.gameInventory() == null) {
            return;
        }
        player.getInventory().setContents(participant.gameInventory());
        player.getInventory().setArmorContents(participant.gameArmor());
        player.getInventory().setItemInOffHand(participant.gameOffhand());
        player.updateInventory();
    }

    private void saveState(Player player) {
        UUID uuid = player.getUniqueId();
        if (saved.containsKey(uuid)) {
            return;
        }
        ItemStack[] contents = player.getInventory().getContents();
        ItemStack[] copy = new ItemStack[contents.length];
        for (int i = 0; i < contents.length; i++) {
            copy[i] = contents[i] == null ? null : contents[i].clone();
        }
        ItemStack[] armor = player.getInventory().getArmorContents();
        ItemStack[] armorCopy = new ItemStack[armor.length];
        for (int i = 0; i < armor.length; i++) {
            armorCopy[i] = armor[i] == null ? null : armor[i].clone();
        }
        saved.put(uuid, new SavedState(copy, armorCopy,
                player.getInventory().getItemInOffHand().clone(),
                player.getGameMode(), player.getScoreboard(),
                player.getLevel(), player.getExp()));
    }

    private void restore(Player player) {
        UUID uuid = player.getUniqueId();
        SavedState state = saved.remove(uuid);
        if (state != null) {
            player.getInventory().setContents(state.inventory());
            player.getInventory().setArmorContents(state.armor());
            player.getInventory().setItemInOffHand(state.offhand());
            player.setGameMode(state.mode());
            player.setLevel(state.level());
            player.setExp(state.exp());
            player.setScoreboard(state.board());
        }
        player.setHealth(player.getMaxHealth());
        player.setFoodLevel(20);
        player.setSaturation(5f);
        player.setFireTicks(0);
        player.setFallDistance(0f);
        player.setAllowFlight(false);
        player.setFlying(false);
        player.setCanPickupItems(true);
        player.resetPlayerTime();
        for (PotionEffect effect : new ArrayList<>(player.getActivePotionEffects())) {
            player.removePotionEffect(effect.getType());
        }
        player.updateInventory();
    }

    // ---------- 侧边栏 / 主城状态 ----------

    private String key() {
        return "deathswap:" + id;
    }

    private void updateSidebar() {
        List<UUID> viewers = new ArrayList<>();
        for (Player player : onlinePlayers()) {
            viewers.add(player.getUniqueId());
        }
        List<LiveSidebar.Line> lines = new ArrayList<>();
        int score = 100;
        if (phase == Phase.WAITING) {
            lines.add(new LiveSidebar.Line("&e等待开局", score--));
            lines.add(new LiveSidebar.Line("&f玩家 &e" + participants.size(), score--));
            if (mode == RoomMode.TEAM) {
                for (int i = 0; i < teamCount; i++) {
                    TeamColor color = TeamColor.forIndex(i);
                    lines.add(new LiveSidebar.Line(color.colored() + " &f" + teamSize(i), score--));
                }
            }
        } else {
            lines.add(new LiveSidebar.Line("&e下次交换 &f" + Math.max(0, swapSecondsLeft) + "s", score--));
            lines.add(new LiveSidebar.Line("&e存活 &f" + aliveParticipants().size(), score--));
            if (mode == RoomMode.TEAM) {
                for (int i = 0; i < teamCount; i++) {
                    TeamColor color = TeamColor.forIndex(i);
                    long alive = teamMembers(i).stream().filter(Participant::alive).count();
                    lines.add(new LiveSidebar.Line(color.colored() + " &f" + alive + "/" + teamSize(i), score--));
                }
            } else {
                List<Participant> sorted = new ArrayList<>(participants.values());
                sorted.sort(Comparator.comparing(Participant::name));
                for (Participant participant : sorted) {
                    lines.add(new LiveSidebar.Line(
                            (participant.alive() ? "&a✔ &f" : "&7✖ &8") + participant.name(), score--));
                }
            }
        }
        List<LiveSidebar.Line> colored = new ArrayList<>(lines.size());
        for (LiveSidebar.Line line : lines) {
            colored.add(new LiveSidebar.Line(legacy(line.text()), line.score()));
        }
        plugin.sidebar().update(key(), "&6&l死亡交换", viewers, colored);
    }

    /** LiveSidebar 的条目不会自动转换 & 颜色，这里转成 § 代码。 */
    private static String legacy(String text) {
        return Chat.toLegacy(Chat.color(text));
    }

    private void updateArena() {
        // 生成地图/开局倒计时期间也对外显示“游戏中”，否则街机派对的空闲守卫会把这一局判成没开始。
        GameState state = (phase == Phase.RUNNING || phase == Phase.PREPARING || phase == Phase.STARTING)
                ? GameState.PLAYING : GameState.WAITING;
        HubAPI.setArena(GAME_NAME, id, state, participants.size(),
                phase == Phase.RUNNING ? "第 " + (secondsElapsed / 60 + 1) + " 分钟" : null);
    }

    // ---------- WaitCountdown.Host ----------

    @Override
    public java.util.Collection<UUID> waitingPlayers() {
        List<UUID> out = new ArrayList<>();
        for (Participant participant : participants.values()) {
            Player player = Bukkit.getPlayer(participant.uuid());
            if (player != null && player.isOnline()) {
                out.add(participant.uuid());
            }
        }
        return out;
    }

    @Override
    public int minPlayers() {
        return Math.max(2, plugin.getConfig().getInt("room.min-players", 2));
    }

    @Override
    public int maxPlayers() {
        return maxPlayers;
    }

    @Override
    public boolean hasOpQueued() {
        for (Player player : onlinePlayers()) {
            if (player.isOp()) {
                return true;
            }
        }
        return false;
    }

    @Override
    public void onTick(long secondsLeft) {
        for (Player player : onlinePlayers()) {
            Msg.actionBar(player, "&e" + secondsLeft + " 秒后自动开始 &7（全员准备可提前）");
        }
    }

    @Override
    public void onMessage(String message) {
        for (Player player : onlinePlayers()) {
            Msg.actionBar(player, message);
        }
    }

    @Override
    public void onStart() {
        if (!canStart()) {
            broadcast("&c人数或队伍不足，无法自动开局。请调整队伍后重新准备，或由房主手动开始。");
            return;
        }
        actuallyStart();
    }
}
