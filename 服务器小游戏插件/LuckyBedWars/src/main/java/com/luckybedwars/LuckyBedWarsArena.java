package com.luckybedwars;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.type.Bed;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.BoundingBox;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 一个起床战争场地：只存“点”（等待室、两队出生点、两张床）和本局运行时状态。
 * <p>
 * 地图本身由 {@code /lbw testmap} 现生成（不落盘），或由 OP 用建场模式在一张现成地图上标点。
 * 方块清理只清本插件生成/玩家放置的方块，绝不整图硬删。
 */
public final class LuckyBedWarsArena {

    public enum State {
        WAITING, RUNNING, ENDING
    }

    private final String name;
    private com.hub.room.RoomManager.Room room;
    private String worldName;
    private Location center;
    private Location lobby;
    /** 显式划定的场地范围（两个对角方块）；手动地图用它决定重置/保护/放方块的边界。 */
    private Location regionPos1;
    private Location regionPos2;
    private boolean testMap;
    private boolean dirty;

    private final Map<Team, Location> spawns = new EnumMap<>(Team.class);
    private final Map<Team, Location> bedFeet = new EnumMap<>(Team.class);
    private final Map<Team, BlockFace> bedFacing = new EnumMap<>(Team.class);
    private final Map<Team, Boolean> bedAlive = new EnumMap<>(Team.class);

    /** 两半床方块 → 所属队伍（拆床时靠它判断是哪队的床）。 */
    private final Map<BlockPos, Team> bedBlocks = new HashMap<>();

    private State state = State.WAITING;
    private int match;
    private long nextLootAt;

    /** 还在对局里的玩家（含正在等待重生的），淘汰后从这里移除。 */
    private final List<UUID> players = new ArrayList<>();
    private final List<UUID> eliminated = new ArrayList<>();
    private final Map<UUID, Team> teams = new HashMap<>();
    private final Map<UUID, Team> teamPreferences = new java.util.LinkedHashMap<>();
    private final Map<UUID, Long> respawnAt = new HashMap<>();
    private final Map<UUID, BukkitTask> respawnTasks = new HashMap<>();
    private final Map<UUID, Integer> kills = new HashMap<>();
    private final List<UUID> eliminationOrder = new ArrayList<>();

    /** 本插件生成的地图方块（用于保护/清理）。 */
    private final Set<BlockPos> generated = new HashSet<>();
    /** 玩家在本局放置的方块（允许拆、局末清理）。 */
    private final Set<BlockPos> placed = new LinkedHashSet<>();

    private final MatchTasks tasks = new MatchTasks();

    public LuckyBedWarsArena(String name) {
        this.name = name;
    }

    LuckyBedWarsArena inRoom(com.hub.room.RoomManager.Room instance, World world) {
        LuckyBedWarsArena live = new LuckyBedWarsArena(name);
        live.room = instance;
        live.worldName = world.getName();
        live.testMap = testMap;
        live.center = copyIfSet(center, world);
        live.lobby = copyIfSet(lobby, world);
        live.regionPos1 = copyIfSet(regionPos1, world);
        live.regionPos2 = copyIfSet(regionPos2, world);
        for (Team team : Team.values()) {
            if (spawns.containsKey(team)) {
                live.spawns.put(team, copyTo(spawns.get(team), world));
            }
            if (bedFeet.containsKey(team)) {
                live.bedFeet.put(team, copyTo(bedFeet.get(team), world));
                live.bedFacing.put(team, bedFacing.get(team));
                live.bedAlive.put(team, true);
            }
        }
        live.ensureCenter();
        return live;
    }

    private static Location copyIfSet(Location point, World world) {
        return point == null ? null : copyTo(point, world);
    }

    com.hub.room.RoomManager.Room room() {
        return room;
    }

    String runtimeKey() {
        return room == null ? name : room.roomId;
    }

    // ---------------------------------------------------------------- 基本字段

    public String getName() {
        return name;
    }

    public String getWorldName() {
        return worldName;
    }

    public void setWorldName(String worldName) {
        this.worldName = worldName;
    }

    public World world() {
        return worldName == null ? null : Bukkit.getWorld(worldName);
    }

    public Location getCenter() {
        return center == null ? null : center.clone();
    }

    public void setCenter(Location center) {
        this.center = center == null ? null : center.clone();
    }

    public Location getLobby() {
        return lobby == null ? null : lobby.clone();
    }

    /**
     * 只记录等待室坐标。场地世界由 /lbw create 决定，不跟着等待室走——
     * 否则跨世界设点会把整个世界认成场地世界（setSpawn 同样处理）。
     */
    public void setLobby(Location lobby) {
        this.lobby = lobby == null ? null : lobby.clone();
    }

    /**
     * 只记录选区角点；角点必须在场地世界，否则返回 false。
     * 选区只对手动地图生效，测试图仍用自动生成的 65x45 范围。
     */
    public boolean setRegionPos1(Location loc) {
        if (loc == null || loc.getWorld() == null
                || (worldName != null && !worldName.equals(loc.getWorld().getName()))) {
            return false;
        }
        regionPos1 = loc.clone();
        return true;
    }

    public boolean setRegionPos2(Location loc) {
        if (loc == null || loc.getWorld() == null
                || (worldName != null && !worldName.equals(loc.getWorld().getName()))) {
            return false;
        }
        regionPos2 = loc.clone();
        return true;
    }

    public Location getRegionPos1() {
        return regionPos1 == null ? null : regionPos1.clone();
    }

    public Location getRegionPos2() {
        return regionPos2 == null ? null : regionPos2.clone();
    }

    public boolean hasRegion() {
        return regionPos1 != null && regionPos2 != null;
    }

    public int regionMinX() {
        return Math.min(regionPos1.getBlockX(), regionPos2.getBlockX());
    }

    public int regionMinY() {
        return Math.min(regionPos1.getBlockY(), regionPos2.getBlockY());
    }

    public int regionMinZ() {
        return Math.min(regionPos1.getBlockZ(), regionPos2.getBlockZ());
    }

    public int regionMaxX() {
        return Math.max(regionPos1.getBlockX(), regionPos2.getBlockX());
    }

    public int regionMaxY() {
        return Math.max(regionPos1.getBlockY(), regionPos2.getBlockY());
    }

    public int regionMaxZ() {
        return Math.max(regionPos1.getBlockZ(), regionPos2.getBlockZ());
    }

    /** 选区体积（方块数），用于上限校验/提示。 */
    public long regionVolume() {
        if (!hasRegion()) {
            return 0;
        }
        long width = (long) regionMaxX() - regionMinX() + 1;
        long height = (long) regionMaxY() - regionMinY() + 1;
        long depth = (long) regionMaxZ() - regionMinZ() + 1;
        return width * height * depth;
    }

    public BoundingBox regionBox() {
        if (!hasRegion()) {
            return null;
        }
        // BoundingBox 最大值排他：最大方块坐标 +1 才能把最外圈方块包进去。
        return new BoundingBox(regionMinX(), regionMinY(), regionMinZ(),
                regionMaxX() + 1, regionMaxY() + 1, regionMaxZ() + 1);
    }

    public boolean isTestMap() {
        return testMap;
    }

    public void setTestMap(boolean testMap) {
        this.testMap = testMap;
    }

    public boolean isDirty() {
        return dirty;
    }

    public void setDirty(boolean dirty) {
        this.dirty = dirty;
    }

    public State getState() {
        return state;
    }

    public void setState(State state) {
        this.state = state;
    }

    public int getMatch() {
        return match;
    }

    public int nextMatch() {
        return ++match;
    }

    public long getNextLootAt() {
        return nextLootAt;
    }

    public void setNextLootAt(long nextLootAt) {
        this.nextLootAt = nextLootAt;
    }

    public MatchTasks tasks() {
        return tasks;
    }

    public Location getSpawn(Team team) {
        Location loc = spawns.get(team);
        return loc == null ? null : loc.clone();
    }

    /** 只记录出生点坐标，不改场地世界（世界由 create/testmap 决定）。 */
    public void setSpawn(Team team, Location loc) {
        if (loc == null) {
            return;
        }
        spawns.put(team, loc.clone());
    }

    public Location getBedFoot(Team team) {
        Location loc = bedFeet.get(team);
        return loc == null ? null : loc.clone();
    }

    public BlockFace getBedFacing(Team team) {
        return bedFacing.get(team);
    }

    public boolean isBedAlive(Team team) {
        Boolean alive = bedAlive.get(team);
        return alive != null && alive;
    }

    public void setBedAlive(Team team, boolean alive) {
        bedAlive.put(team, alive);
    }

    public Map<BlockPos, Team> bedBlocks() {
        return bedBlocks;
    }

    /** 这个方块是不是某队的床；不是床/不是本场地的床返回 null。 */
    public Team bedTeamAt(Block block) {
        if (block == null || !Tag.BEDS.isTagged(block.getType())) {
            return null;
        }
        return bedBlocks.get(BlockPos.of(block));
    }

    public boolean isReady() {
        World w = world();
        if (w == null || lobby == null || lobby.getWorld() != w) {
            return false;
        }
        for (Team team : Team.values()) {
            Location spawn = spawns.get(team);
            Location foot = bedFeet.get(team);
            if (spawn == null || spawn.getWorld() != w
                    || foot == null || foot.getWorld() != w
                    || bedFacing.get(team) == null) {
                return false;
            }
        }
        return true;
    }

    // ---------------------------------------------------------------- 床

    /**
     * 在指定位置放一张完整的床（脚 + 头），并记录归属。
     *
     * @param track 是否把床方块记进 generated（测试图生成时 true；手动地图 false）
     */
    public void placeBed(Team team, Location foot, BlockFace facing, boolean track) {
        if (team == null || foot == null || facing == null) {
            return;
        }
        World w = foot.getWorld();
        if (w == null) {
            return;
        }
        Block f = w.getBlockAt(foot.getBlockX(), foot.getBlockY(), foot.getBlockZ());
        Block h = f.getRelative(facing);
        setBedBlock(f, team, facing, Bed.Part.FOOT, track);
        setBedBlock(h, team, facing, Bed.Part.HEAD, track);

        bedFeet.put(team, new Location(w, f.getX(), f.getY(), f.getZ()));
        bedFacing.put(team, facing);
        bedAlive.put(team, true);
        bedBlocks.put(BlockPos.of(f), team);
        bedBlocks.put(BlockPos.of(h), team);
    }

    private void setBedBlock(Block block, Team team, BlockFace facing, Bed.Part part, boolean track) {
        Bed data = (Bed) team.bed().createBlockData();
        data.setFacing(facing);
        data.setPart(part);
        data.setOccupied(false);
        block.setBlockData(data, false);
        if (track) {
            generated.add(BlockPos.of(block));
        }
    }

    /**
     * 把玩家右键点到的床登记为某队的床（自动识别床头/床尾）。
     *
     * @return false = 点到的不是床
     */
    public boolean captureBed(Team team, Block clicked) {
        if (clicked == null || !(clicked.getBlockData() instanceof Bed data)) {
            return false;
        }
        BlockFace facing = data.getFacing();
        Block foot = data.getPart() == Bed.Part.FOOT
                ? clicked
                : clicked.getRelative(facing.getOppositeFace());
        Block head = foot.getRelative(facing);

        bedFeet.put(team, new Location(foot.getWorld(), foot.getX(), foot.getY(), foot.getZ()));
        bedFacing.put(team, facing);
        bedAlive.put(team, true);
        bedBlocks.put(BlockPos.of(foot), team);
        bedBlocks.put(BlockPos.of(head), team);
        return true;
    }

    /** 把两张床按记录的点重新放回去（手动地图局末复原用）。 */
    public void restoreBeds() {
        World w = world();
        if (w == null) {
            return;
        }
        for (Team team : Team.values()) {
            Location foot = bedFeet.get(team);
            BlockFace facing = bedFacing.get(team);
            if (foot == null || facing == null) {
                continue;
            }
            Location at = new Location(w, foot.getBlockX(), foot.getBlockY(), foot.getBlockZ());
            placeBed(team, at, facing, false);
        }
    }

    // ---------------------------------------------------------------- 玩家/队伍

    public List<UUID> getPlayers() {
        return players;
    }

    public List<UUID> getEliminated() {
        return eliminated;
    }

    public List<UUID> getEliminationOrder() {
        return eliminationOrder;
    }

    Map<UUID, Team> teamPreferences() {
        return teamPreferences;
    }

    public Map<UUID, Team> teams() {
        return teams;
    }

    public Team teamOf(UUID id) {
        return teams.get(id);
    }

    public Team teamOf(org.bukkit.entity.Player player) {
        return player == null ? null : teams.get(player.getUniqueId());
    }

    public void setTeam(UUID id, Team team) {
        teams.put(id, team);
    }

    public int teamCount(Team team) {
        int n = 0;
        for (UUID id : players) {
            if (teams.get(id) == team) {
                n++;
            }
        }
        return n;
    }

    public boolean hasPlayers(Team team) {
        return teamCount(team) > 0;
    }

    public boolean contains(UUID id) {
        return players.contains(id);
    }

    public boolean isEliminated(UUID id) {
        return eliminated.contains(id);
    }

    public List<UUID> roster() {
        List<UUID> all = new ArrayList<>(players);
        for (UUID id : eliminated) {
            if (!all.contains(id)) {
                all.add(id);
            }
        }
        return all;
    }

    public void addKill(UUID id) {
        kills.put(id, kills.getOrDefault(id, 0) + 1);
    }

    public int kills(UUID id) {
        return kills.getOrDefault(id, 0);
    }

    public Map<UUID, Long> respawnAt() {
        return respawnAt;
    }

    public Map<UUID, BukkitTask> respawnTasks() {
        return respawnTasks;
    }

    public Map<UUID, Long> getRespawnAt() {
        return respawnAt;
    }

    public Map<UUID, BukkitTask> getRespawnTasks() {
        return respawnTasks;
    }

    /** 开局时保留队伍分配，清掉上一局的淘汰/重生/击杀。 */
    public void resetMatchRuntime() {
        eliminated.clear();
        eliminationOrder.clear();
        respawnAt.clear();
        for (BukkitTask task : respawnTasks.values()) {
            if (task != null) {
                task.cancel();
            }
        }
        respawnTasks.clear();
        kills.clear();
        bedBlocks.clear();
        bedAlive.put(Team.RED, true);
        bedAlive.put(Team.BLUE, true);
    }

    /**
     * 局末清运行时状态。注意保留 bedFeet / bedFacing：
     * 手动地图下一局还要靠它们把被拆的床放回去。
     */
    public void clearAllRuntime() {
        resetMatchRuntime();
        players.clear();
        teams.clear();
        teamPreferences.clear();
        generated.clear();
        placed.clear();
        respawnAt.clear();
        respawnTasks.clear();
        bedAlive.put(Team.RED, true);
        bedAlive.put(Team.BLUE, true);
    }

    // ---------------------------------------------------------------- 范围

    public BoundingBox box() {
        if (!testMap && hasRegion()) {
            // 手动地图显式选区优先：边界就是 OP 划的范围，不再按中心点/出生点扩圈。
            return regionBox();
        }
        if (center == null) {
            return null;
        }
        // 用方块坐标而不是 +0.5 的 Location 坐标：BoundingBox 的最大值是排他的，
        // 直接拿 center.getX() 会把西/北边缘的方块漏掉。
        int cx = center.getBlockX();
        int cy = center.getBlockY();
        int cz = center.getBlockZ();
        int minX = cx - 32;
        int maxX = cx + 33;
        int minY = cy - 8;
        int maxY = cy + 31;
        int minZ = cz - 22;
        int maxZ = cz + 23;
        if (!testMap) {
            // 手动地图大小不固定，65×45 只是测试图约定；按两张床/两队出生点再加一圈边距，
            // 避免基地离中心超过 32/22 格时玩家在自家岛上放不了方块。
            List<Location> anchors = new ArrayList<>(bedFeet.values());
            anchors.addAll(spawns.values());
            for (Location anchor : anchors) {
                if (anchor == null || anchor.getWorld() == null || center.getWorld() == null
                        || !anchor.getWorld().equals(center.getWorld())) {
                    continue;
                }
                minX = Math.min(minX, anchor.getBlockX() - 24);
                maxX = Math.max(maxX, anchor.getBlockX() + 24);
                minY = Math.min(minY, anchor.getBlockY() - 8);
                maxY = Math.max(maxY, anchor.getBlockY() + 24);
                minZ = Math.min(minZ, anchor.getBlockZ() - 24);
                maxZ = Math.max(maxZ, anchor.getBlockZ() + 24);
            }
        }
        return new BoundingBox(minX, minY, minZ, maxX, maxY, maxZ);
    }

    public boolean inBox(Location loc) {
        BoundingBox box = box();
        return box != null && loc != null && loc.getWorld() != null
                && loc.getWorld().getName().equals(worldName)
                && box.contains(loc.getX(), loc.getY(), loc.getZ());
    }

    public int voidY() {
        if (!testMap && hasRegion()) {
            return regionMinY() - 8;
        }
        return center == null ? 0 : center.getBlockY() - 8;
    }

    public Location spectateLocation() {
        if (center == null) {
            return lobby == null ? null : lobby.clone().add(0, 14, 0);
        }
        return new Location(center.getWorld(), center.getX(), center.getY() + 14.0, center.getZ(),
                center.getYaw(), 45.0f);
    }

    // ---------------------------------------------------------------- 方块记录

    public Set<BlockPos> generated() {
        return generated;
    }

    public Set<BlockPos> placed() {
        return placed;
    }

    public void trackGenerated(Block block) {
        generated.add(BlockPos.of(block));
    }

    public void trackPlaced(Block block) {
        placed.add(BlockPos.of(block));
    }

    public boolean isGenerated(Block block) {
        return generated.contains(BlockPos.of(block));
    }

    public boolean isPlaced(Block block) {
        return placed.contains(BlockPos.of(block));
    }

    public void untrackPlaced(Block block) {
        placed.remove(BlockPos.of(block));
    }

    // ---------------------------------------------------------------- 存盘

    public void save(ConfigurationSection section) {
        section.set("world", worldName);
        section.set("testmap", testMap);
        saveLocation(section, "center", center);
        saveLocation(section, "lobby", lobby);
        saveLocation(section, "region.pos1", regionPos1);
        saveLocation(section, "region.pos2", regionPos2);
        for (Team team : Team.values()) {
            saveLocation(section, "spawns." + team.name().toLowerCase(), spawns.get(team));
            Location foot = bedFeet.get(team);
            BlockFace facing = bedFacing.get(team);
            if (foot != null && facing != null) {
                saveLocation(section, "beds." + team.name().toLowerCase() + ".foot", foot);
                section.set("beds." + team.name().toLowerCase() + ".facing", facing.name());
            }
        }
    }

    public void load(ConfigurationSection section) {
        if (section == null) {
            return;
        }
        String w = section.getString("world");
        if (w != null && !w.isBlank()) {
            worldName = w;
        }
        testMap = section.getBoolean("testmap", false);
        center = readLocation(section, "center");
        lobby = readLocation(section, "lobby");
        regionPos1 = readLocation(section, "region.pos1");
        regionPos2 = readLocation(section, "region.pos2");
        for (Team team : Team.values()) {
            String key = team.name().toLowerCase();
            Location spawn = readLocation(section, "spawns." + key);
            if (spawn != null) {
                spawns.put(team, spawn);
            }
            Location foot = readLocation(section, "beds." + key + ".foot");
            String facingName = section.getString("beds." + key + ".facing");
            if (foot != null && facingName != null) {
                try {
                    BlockFace facing = BlockFace.valueOf(facingName);
                    bedFeet.put(team, foot);
                    bedFacing.put(team, facing);
                    bedAlive.put(team, true);
                    if (world() != null) {
                        Block f = world().getBlockAt(foot.getBlockX(), foot.getBlockY(), foot.getBlockZ());
                        bedBlocks.put(BlockPos.of(f), team);
                        bedBlocks.put(BlockPos.of(f.getRelative(facing)), team);
                    }
                } catch (IllegalArgumentException ignored) {
                    // 旧配置里的朝向写坏了：当作没配床，OP 重新 setbed 即可
                }
            }
        }
        ensureCenter();
    }

    /**
     * 世界比插件晚加载时（GameWorlds 后台建图），把配置里读出来的 Location 重新挂到真实世界上。
     * 配置里的坐标不变，只替换 Location 的 world 引用；床方块映射也重建。
     *
     * @return true = 确实补挂了世界（调用方需要重新上报/刷新等待室）
     */
    public boolean attachWorld(World world) {
        if (world == null || worldName == null || !worldName.equals(world.getName())) {
            return false;
        }
        boolean changed = false;
        if (center != null && center.getWorld() == null) {
            center = copyTo(center, world);
            changed = true;
        }
        if (lobby != null && lobby.getWorld() == null) {
            lobby = copyTo(lobby, world);
            changed = true;
        }
        if (regionPos1 != null && regionPos1.getWorld() == null) {
            regionPos1 = copyTo(regionPos1, world);
            changed = true;
        }
        if (regionPos2 != null && regionPos2.getWorld() == null) {
            regionPos2 = copyTo(regionPos2, world);
            changed = true;
        }
        for (Team team : Team.values()) {
            Location spawn = spawns.get(team);
            if (spawn != null && spawn.getWorld() == null) {
                spawns.put(team, copyTo(spawn, world));
                changed = true;
            }
        }
        boolean rebuiltBeds = false;
        for (Team team : Team.values()) {
            Location foot = bedFeet.get(team);
            BlockFace facing = bedFacing.get(team);
            if (foot != null && foot.getWorld() == null) {
                bedFeet.put(team, copyTo(foot, world));
                changed = true;
                rebuiltBeds = true;
            }
            if (facing != null) {
                Location f = bedFeet.get(team);
                if (f != null) {
                    Block at = world.getBlockAt(f.getBlockX(), f.getBlockY(), f.getBlockZ());
                    bedBlocks.put(BlockPos.of(at), team);
                    bedBlocks.put(BlockPos.of(at.getRelative(facing)), team);
                }
            }
        }
        if (rebuiltBeds) {
            bedAlive.put(Team.RED, true);
            bedAlive.put(Team.BLUE, true);
        }
        return changed;
    }

    private static Location copyTo(Location from, World world) {
        return new Location(world, from.getX(), from.getY(), from.getZ(), from.getYaw(), from.getPitch());
    }

    /**
     * 手动地图没有显式中心点时，用红蓝出生点的中点补算。
     * 幂等：center 已有值就什么都不做；两队出生点/世界不齐时也直接返回。
     */
    public void ensureCenter() {
        if (center != null) {
            return;
        }
        if (!testMap && hasRegion()) {
            // 有显式选区但没设 center（例如只划了范围 + 出生点/床）：用选区中点补一个，
            // 供观战点和 startMatch 的“必须有中心点”检查使用；实际边界仍走 regionBox()。
            double x = (regionMinX() + regionMaxX()) / 2.0;
            double y = regionMaxY();
            double z = (regionMinZ() + regionMaxZ()) / 2.0;
            center = new Location(regionPos1.getWorld(), x, y, z, 0.0f, 0.0f);
            return;
        }
        Location red = spawns.get(Team.RED);
        Location blue = spawns.get(Team.BLUE);
        if (red == null || blue == null) {
            return;
        }
        World w = red.getWorld() != null ? red.getWorld() : blue.getWorld();
        if (w == null) {
            return;
        }
        double x = (red.getX() + blue.getX()) / 2.0;
        double y = Math.max(red.getY(), blue.getY());
        double z = (red.getZ() + blue.getZ()) / 2.0;
        center = new Location(w, x, y, z, 0.0f, 0.0f);
    }

    private static void saveLocation(ConfigurationSection section, String path, Location loc) {
        if (loc == null) {
            return;
        }
        section.set(path + ".x", loc.getX());
        section.set(path + ".y", loc.getY());
        section.set(path + ".z", loc.getZ());
        section.set(path + ".yaw", (double) loc.getYaw());
        section.set(path + ".pitch", (double) loc.getPitch());
    }

    private Location readLocation(ConfigurationSection section, String path) {
        ConfigurationSection sub = section.getConfigurationSection(path);
        if (sub == null) {
            return null;
        }
        World w = world();
        return new Location(w, sub.getDouble("x"), sub.getDouble("y"), sub.getDouble("z"),
                (float) sub.getDouble("yaw"), (float) sub.getDouble("pitch"));
    }

    /** 每个场地自己的任务句柄，取消时不会误伤别的场地。 */
    public static final class MatchTasks {
        public BukkitTask loot;
        public BukkitTask second;
        public BukkitTask boss;
        public BukkitTask settle;

        public void cancelGameplay() {
            cancel(loot);
            cancel(second);
            cancel(boss);
            loot = null;
            second = null;
            boss = null;
        }

        public void cancelAll() {
            cancelGameplay();
            cancel(settle);
            settle = null;
        }

        private static void cancel(BukkitTask task) {
            if (task != null) {
                task.cancel();
            }
        }
    }
}
