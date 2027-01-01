package com.disaster;

import com.disaster.disaster.ActiveDisaster;
import com.disaster.disaster.DisasterContext;
import com.disaster.modifier.GameModifier;
import com.disaster.vote.VoteSession;
import com.hub.util.Chat;
import com.hub.region.RegionRegistry;
import com.hub.room.RoomManager;
import com.hub.session.SessionState;
import com.hub.world.Worlds;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

/** 一张末日降临场地及其对局状态。 */
public final class DisasterArena {

    public record DeathTag(String disasterId, UUID killer, long untilMs) {
    }

    private final String name;
    private final String displayName;
    private final DisasterArenaSettings settings;
    private final DisasterPlugin plugin;

    private final Location pos1;
    private final Location pos2;
    private final Location lobby;
    private final Location spectator;
    private final List<Location> spawns = new ArrayList<>();

    private final LinkedHashSet<UUID> players = new LinkedHashSet<>();
    private final LinkedHashSet<UUID> alive = new LinkedHashSet<>();
    private final List<ActiveDisaster> activeDisasters = new ArrayList<>();
    private final Map<String, Integer> triggerCounts = new LinkedHashMap<>();
    private final Map<UUID, DeathTag> deathTags = new LinkedHashMap<>();
    private final Map<UUID, String> entityDisaster = new LinkedHashMap<>();
    private final Map<UUID, Integer> kills = new LinkedHashMap<>();
    private final Map<UUID, Long> diedAt = new LinkedHashMap<>();
    private final Map<String, Long> endedDisasters = new LinkedHashMap<>();
    private final List<GameModifier> modifiers = new ArrayList<>();

    private VoteSession vote;
    private final Random random = new Random();
    private int startPlayers;
    private UUID werewolf;
    private long startedAtMs;
    private long endsAtMs;
    private long nextDisasterAtMs;
    private com.disaster.disaster.DisasterDef pendingDisaster;
    private int lastWarnSecond = -1;
    private boolean pvpEnabled;

    private DisasterContext moveHookOwner;
    private DisasterContext.MoveHook moveHook;
    private DisasterContext jumpHookOwner;
    private DisasterContext.JumpHook jumpHook;
    private DisasterContext noJumpOwner;
    private boolean noJump;
    private DisasterContext sneakHookOwner;
    private DisasterContext.SneakHook sneakHook;

    private final String roomId;
    private DisasterSession session;

    // 场地范围和等待点只在地图里配置。各房在自己的世界实例解析额外的出生点。
    DisasterArena(DisasterPlugin plugin, RoomManager.Room room, RoomManager.ArenaSlot slot,
                  ConfigurationSection sec, FileConfiguration disasters) {
        this.plugin = plugin;
        this.name = slot.arenaName();
        this.roomId = room.roomId;
        this.displayName = sec.getString("display-name", name);
        this.settings = new DisasterArenaSettings(plugin.getConfig(), disasters, sec);
        var plan = slot.plan();
        World world = slot.world();
        pos1 = new Location(world, plan.x1(), plan.y1(), plan.z1());
        pos2 = new Location(world, plan.x2(), plan.y2(), plan.z2());
        lobby = room.entry();
        var claim = RegionRegistry.regionAt(pos1);
        if (room.instances().stream().noneMatch(w -> world.equals(w.world) && w.plan != null
                && w.plan.regions().size() == 1)) {
            throw new IllegalArgumentException("灾难需要独占比赛世界，等待大厅可另用世界");
        }
        if (claim == null || !DisasterManager.NAMESPACE.equals(claim.gameKey())
                || !name.equals(claim.arenaName()) || !claim.contains(pos2)
                || lobby == null || !room.allWorlds().contains(lobby.getWorld())
                || getMinY() < world.getMinHeight() || getMaxY() >= world.getMaxHeight()) {
            throw new IllegalArgumentException("场地范围或房间入口无效");
        }
        for (String raw : sec.getStringList("spawns")) {
            Location spawn = resolve(room, raw);
            if (!claim.contains(spawn)) {
                throw new IllegalArgumentException("出生点必须在本场地内");
            }
            spawns.add(spawn);
        }
        if (spawns.isEmpty()) {
            throw new IllegalArgumentException("尚未配置出生点");
        }
        spectator = sec.isString("spectator") ? resolve(room, sec.getString("spectator")) : null;
    }

    private static Location resolve(RoomManager.Room room, String raw) {
        Location loc = Worlds.parseWithResolver(raw, token -> {
            String key = Worlds.templateKey(token);
            var instance = key == null ? null : room.instanceOf(key);
            return instance == null ? null : instance.world;
        });
        if (loc == null) {
            throw new IllegalArgumentException("地点需要引用本房间的 tpl: 模板");
        }
        loc.checkFinite();
        if (loc.getY() < loc.getWorld().getMinHeight() || loc.getY() >= loc.getWorld().getMaxHeight()) {
            throw new IllegalArgumentException("地点高度超出世界范围");
        }
        return loc;
    }

    void bind(DisasterSession session) {
        this.session = session;
    }

    DisasterSession session() {
        return session;
    }

    public BukkitTask track(BukkitTask task) {
        return session.track(task);
    }

    public String getRoomId() {
        return roomId;
    }

    public boolean isLive() {
        return session != null && session.state() == SessionState.RUNNING;
    }

    public boolean isWaiting() {
        return session != null && session.state() == SessionState.WAITING;
    }

    public boolean isOpenForJoin() {
        return isWaiting() && !session.countingDown();
    }

    public boolean isHost(UUID id) {
        return !players.isEmpty() && players.getFirst().equals(id);
    }

    // ---------- 基础信息 ----------

    public String getName() {
        return name;
    }

    public String getDisplayName() {
        return displayName == null ? name : displayName;
    }

    public DisasterPlugin getPlugin() {
        return plugin;
    }

    public DisasterArenaSettings getSettings() {
        return settings;
    }

    public boolean isEmpty() {
        return players.isEmpty();
    }

    public boolean isFull() {
        return players.size() >= settings.getMaxPlayers();
    }

    public Location getPos1() {
        return pos1;
    }

    public Location getPos2() {
        return pos2;
    }

    public Location getLobby() {
        return lobby;
    }

    public Location getSpectator() {
        return spectator;
    }

    public List<Location> getSpawns() {
        return spawns;
    }

    public World getWorld() {
        return pos1.getWorld();
    }

    /** 观战点：没配就取场地上方 10 格。 */
    public Location getSpectatorSpot() {
        if (spectator != null) {
            return spectator;
        }
        if (pos1 == null || pos2 == null) {
            return null;
        }
        World world = getWorld();
        if (world == null) {
            return null;
        }
        return new Location(world,
                (getMinX() + getMaxX()) / 2.0 + 0.5,
                getMaxY() + 10.0,
                (getMinZ() + getMaxZ()) / 2.0 + 0.5);
    }

    // ---------- 边界 ----------

    public int getMinX() {
        return (int) Math.floor(Math.min(pos1.getX(), pos2.getX()));
    }

    public int getMaxX() {
        return (int) Math.floor(Math.max(pos1.getX(), pos2.getX()));
    }

    public int getMinY() {
        return (int) Math.floor(Math.min(pos1.getY(), pos2.getY()));
    }

    public int getMaxY() {
        return (int) Math.floor(Math.max(pos1.getY(), pos2.getY()));
    }

    public int getMinZ() {
        return (int) Math.floor(Math.min(pos1.getZ(), pos2.getZ()));
    }

    public int getMaxZ() {
        return (int) Math.floor(Math.max(pos1.getZ(), pos2.getZ()));
    }

    public boolean isInside(Location loc) {
        return isInside(loc, 0);
    }

    /** 只看水平范围（世界 + x/z），不管高度；用于清理掉到场地下方/外面的掉落物。 */
    public boolean containsColumn(Location loc, double margin) {
        if (loc == null || pos1 == null || pos2 == null) {
            return false;
        }
        World world = getWorld();
        if (world == null || loc.getWorld() == null || !world.equals(loc.getWorld())) {
            return false;
        }
        return loc.getX() >= getMinX() - margin && loc.getX() <= getMaxX() + 1 + margin
                && loc.getZ() >= getMinZ() - margin && loc.getZ() <= getMaxZ() + 1 + margin;
    }

    /** 场地区域内“露天”的最低地面方块 Y（每列最高非空气方块里取最小）。 */
    public int lowestExposedBlockY() {
        World world = getWorld();
        if (world == null || pos1 == null || pos2 == null) {
            return getMinY();
        }
        int lowest = Integer.MAX_VALUE;
        for (int x = getMinX(); x <= getMaxX(); x++) {
            for (int z = getMinZ(); z <= getMaxZ(); z++) {
                int top = world.getHighestBlockYAt(x, z);
                if (top < getMinY() || top > getMaxY()) {
                    continue;
                }
                if (world.getBlockAt(x, top, z).getType().isAir()) {
                    continue;
                }
                lowest = Math.min(lowest, top);
            }
        }
        return lowest == Integer.MAX_VALUE ? getMinY() : lowest;
    }

    /** 场地区域内最高的非空气方块 Y（按列扫描，不含 pos2 以上的建筑）。 */
    public int highestBlockY() {
        World world = getWorld();
        if (world == null || pos1 == null || pos2 == null) {
            return getMaxY();
        }
        int top = getMinY();
        for (int x = getMinX(); x <= getMaxX(); x++) {
            for (int z = getMinZ(); z <= getMaxZ(); z++) {
                top = Math.max(top, world.getHighestBlockYAt(x, z));
            }
        }
        return Math.min(top, getMaxY());
    }

    public boolean isInside(Location loc, double margin) {
        if (loc == null || pos1 == null || pos2 == null) {
            return false;
        }
        World world = getWorld();
        if (world == null || loc.getWorld() == null || !world.equals(loc.getWorld())) {
            return false;
        }
        return loc.getX() >= getMinX() - margin && loc.getX() <= getMaxX() + 1 + margin
                && loc.getZ() >= getMinZ() - margin && loc.getZ() <= getMaxZ() + 1 + margin
                && loc.getY() >= getMinY() - 4 && loc.getY() <= getMaxY() + 24;
    }

    public Location center() {
        World world = getWorld();
        if (world == null) {
            return null;
        }
        return new Location(world,
                (getMinX() + getMaxX()) / 2.0 + 0.5,
                getMinY() + 2.0,
                (getMinZ() + getMaxZ()) / 2.0 + 0.5);
    }

    // ---------- 玩家 ----------

    public Set<UUID> getPlayers() {
        return players;
    }

    public Set<UUID> getAlive() {
        return alive;
    }

    public boolean isInGame(UUID id) {
        return players.contains(id);
    }

    public boolean isAlive(UUID id) {
        return alive.contains(id);
    }

    public List<Player> alivePlayers() {
        List<Player> list = new ArrayList<>();
        for (UUID id : alive) {
            Player player = Bukkit.getPlayer(id);
            if (player != null && player.isOnline()) {
                list.add(player);
            }
        }
        return list;
    }

    public List<Player> onlinePlayers() {
        List<Player> list = new ArrayList<>();
        for (UUID id : players) {
            Player player = Bukkit.getPlayer(id);
            if (player != null && player.isOnline()) {
                list.add(player);
            }
        }
        return list;
    }

    public Map<UUID, Integer> getKills() {
        return kills;
    }

    public Map<UUID, Long> getDiedAt() {
        return diedAt;
    }

    public void broadcast(String message) {
        for (Player player : onlinePlayers()) {
            Chat.send(player, message);
        }
    }

    public Random getRandom() {
        return random;
    }

    /** 记录刚结束的灾难（侧边栏用灰色划掉显示，整局保留不删除）。 */
    public void addEndedDisaster(String display) {
        endedDisasters.put(display, System.currentTimeMillis());
    }

    public void removeEndedDisaster(String display) {
        endedDisasters.remove(display);
    }

    public Map<String, Long> getEndedDisasters(int ttlSeconds) {
        if (ttlSeconds > 0) {
            long cutoff = System.currentTimeMillis() - ttlSeconds * 1000L;
            endedDisasters.entrySet().removeIf(entry -> entry.getValue() < cutoff);
        }
        return endedDisasters;
    }

    // ---------- 计时 ----------

    public long getStartMillis() {
        return startedAtMs;
    }

    public void setStartMillis(long startedAtMs) {
        this.startedAtMs = startedAtMs;
    }

    public long getEndsAtMs() {
        return endsAtMs;
    }

    public void setEndsAtMs(long endsAtMs) {
        this.endsAtMs = endsAtMs;
    }

    public long getNextDisasterAtMs() {
        return nextDisasterAtMs;
    }

    public void setNextDisasterAtMs(long nextDisasterAtMs) {
        this.nextDisasterAtMs = nextDisasterAtMs;
    }

    public com.disaster.disaster.DisasterDef getPendingDisaster() {
        return pendingDisaster;
    }

    public void setPendingDisaster(com.disaster.disaster.DisasterDef pendingDisaster) {
        this.pendingDisaster = pendingDisaster;
    }

    public int getLastWarnSecond() {
        return lastWarnSecond;
    }

    public void setLastWarnSecond(int lastWarnSecond) {
        this.lastWarnSecond = lastWarnSecond;
    }

    /** 本场已经触发过多少次灾难（用于判断“第一个灾难”）。 */
    public int totalTriggers() {
        int total = 0;
        for (int value : triggerCounts.values()) {
            total += value;
        }
        return total;
    }

    public long getRemainingSeconds() {
        if (endsAtMs <= 0) {
            return 0;
        }
        return Math.max(0, (endsAtMs - System.currentTimeMillis()) / 1000L);
    }


    public long nextIntervalMs() {
        return settings.nextIntervalMs(random);
    }

    public int getStartPlayers() {
        return startPlayers;
    }

    public void setStartPlayers(int startPlayers) {
        this.startPlayers = startPlayers;
    }

    /** 本轮被选中的狼人（没有就返回 null）。 */
    public UUID getWerewolf() {
        return werewolf;
    }

    public void setWerewolf(UUID werewolf) {
        this.werewolf = werewolf;
    }

    // ---------- 灾难 ----------

    public List<ActiveDisaster> getActiveDisasters() {
        return activeDisasters;
    }

    public boolean hasActive(String id) {
        for (ActiveDisaster active : activeDisasters) {
            if (active.def().id().equals(id)) {
                return true;
            }
        }
        return false;
    }

    public int triggerCount(String id) {
        return triggerCounts.getOrDefault(id, 0);
    }

    public void addTrigger(String id) {
        triggerCounts.merge(id, 1, Integer::sum);
    }

    // ---------- 伤害归属 ----------

    public void tagPlayer(UUID id, String disasterId, long ttlMs) {
        deathTags.put(id, new DeathTag(disasterId, null, System.currentTimeMillis() + ttlMs));
    }

    public void tagPvp(UUID victim, UUID killer, long ttlMs) {
        deathTags.put(victim, new DeathTag(null, killer, System.currentTimeMillis() + ttlMs));
    }

    public DeathTag deathTag(UUID id) {
        DeathTag tag = deathTags.get(id);
        if (tag == null || tag.untilMs() < System.currentTimeMillis()) {
            return null;
        }
        return tag;
    }

    public void trackEntity(UUID entityId, String disasterId) {
        entityDisaster.put(entityId, disasterId);
    }

    public void untrackEntity(UUID entityId) {
        entityDisaster.remove(entityId);
    }

    public String disasterOfEntity(UUID entityId) {
        return entityDisaster.get(entityId);
    }

    // ---------- 移动钩子 ----------

    public void setMoveHook(DisasterContext owner, DisasterContext.MoveHook hook) {
        moveHookOwner = owner;
        moveHook = hook;
    }

    public void setJumpHook(DisasterContext owner, DisasterContext.JumpHook hook) {
        jumpHookOwner = owner;
        jumpHook = hook;
    }

    /** 禁止跳跃（禁止跳跃灾难期间为 true）。 */
    public void setNoJump(DisasterContext owner, boolean value) {
        if (value) {
            noJumpOwner = owner;
            noJump = true;
        } else if (noJumpOwner == owner) {
            noJumpOwner = null;
            noJump = false;
        }
    }

    public boolean isNoJump() {
        return noJump;
    }

    public void setSneakHook(DisasterContext owner, DisasterContext.SneakHook hook) {
        sneakHookOwner = owner;
        sneakHook = hook;
    }

    public void clearHooks(DisasterContext owner) {
        if (moveHookOwner == owner) {
            moveHookOwner = null;
            moveHook = null;
        }
        if (jumpHookOwner == owner) {
            jumpHookOwner = null;
            jumpHook = null;
        }
        if (noJumpOwner == owner) {
            noJumpOwner = null;
            noJump = false;
        }
        if (sneakHookOwner == owner) {
            sneakHookOwner = null;
            sneakHook = null;
        }
    }

    public DisasterContext.MoveHook getMoveHook() {
        return moveHook;
    }

    public DisasterContext.JumpHook getJumpHook() {
        return jumpHook;
    }

    public DisasterContext.SneakHook getSneakHook() {
        return sneakHook;
    }

    // ---------- 投票 / 修正 ----------

    public VoteSession getVote() {
        return vote;
    }

    public void setVote(VoteSession vote) {
        this.vote = vote;
    }

    public List<GameModifier> getModifiers() {
        return modifiers;
    }

    public boolean isPvpEnabled() {
        return pvpEnabled;
    }

    public void setPvpEnabled(boolean pvpEnabled) {
        this.pvpEnabled = pvpEnabled;
    }

}
