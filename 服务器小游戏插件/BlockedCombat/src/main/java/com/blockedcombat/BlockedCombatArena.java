package com.blockedcombat;

import com.hub.room.RoomManager;
import com.hub.session.SessionState;
import com.hub.world.Worlds;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 一个惊天矿工团场地：一个长方体区域（每局用随机方块填满）、等待点、观战点、
 * 若干出生点，以及本局运行时数据。
 */
public class BlockedCombatArena {

    public enum Mode {
        /** 红/蓝/绿/黄队伍对抗，最后还有存活玩家的队伍获胜。 */
        TEAM,
        /** 单人混战，最后存活者获胜。 */
        FFA
    }

    private String name;
    private String pos1Token;
    private String pos2Token;
    private String lobbyToken;
    private String spectatorToken;
    private final List<String> spawnTokens = new ArrayList<>();

    // 房间坐标只在绑定时解析一次。编辑侧保留模板令牌，可在模板未加载时存盘。
    private RoomManager.Room room;
    private MineLayout.Box fillZone;
    private BlockedCombatSession session;
    private Location pos1;
    private Location pos2;
    private Location lobby;
    private Location spectator;
    private final List<Location> spawns = new ArrayList<>();
    private Mode mode = Mode.TEAM;
    /** 队伍模式最多几队（2~4）。 */
    private int teams = 4;
    /** /bc build 生成过一次随机预览图。 */
    private boolean built;

    // ---------- 运行时 ----------
    private boolean filling;
    /** 等待室 + 对局中的全部参与者（被淘汰的观战者也留在这里）。 */
    private final List<UUID> players = new ArrayList<>();
    private final Map<UUID, String> names = new LinkedHashMap<>();
    /** 本局队伍编号（0..teams-1）；FFA 时每人一个编号。 */
    private final Map<UUID, Integer> teamOf = new LinkedHashMap<>();
    /** 本局每人使用的出生点。 */
    private final Map<UUID, Location> spawnOf = new LinkedHashMap<>();
    /** 本局剩余生命。 */
    private final Map<UUID, Integer> lives = new LinkedHashMap<>();
    /** 本局击杀数。 */
    private final Map<UUID, Integer> kills = new LinkedHashMap<>();
    /** 已经被整队淘汰的队伍编号。 */
    private final Set<Integer> eliminatedTeams = new LinkedHashSet<>();
    /** 因越界被系统击杀的玩家（下一条死亡消息用“逃出了竞技场”）。 */
    private final Set<UUID> outOfBounds = new LinkedHashSet<>();
    private long gameEndMs;

    public BlockedCombatArena(String name) {
        this.name = name;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public Location getPos1() {
        return room == null ? Worlds.parseWithResolver(pos1Token, BlockedCombatArena::editingWorld) : pos1;
    }

    public void setPos1(Location pos1) {
        this.pos1Token = encode(pos1);
        this.built = false;
    }

    public Location getPos2() {
        return room == null ? Worlds.parseWithResolver(pos2Token, BlockedCombatArena::editingWorld) : pos2;
    }

    public void setPos2(Location pos2) {
        this.pos2Token = encode(pos2);
        this.built = false;
    }

    public Location getLobby() {
        return room == null ? Worlds.parseWithResolver(lobbyToken, BlockedCombatArena::editingWorld) : lobby;
    }

    public void setLobby(Location lobby) {
        this.lobbyToken = encode(lobby);
    }

    public Location getSpectator() {
        return room == null ? Worlds.parseWithResolver(spectatorToken, BlockedCombatArena::editingWorld) : spectator;
    }

    public void setSpectator(Location spectator) {
        this.spectatorToken = encode(spectator);
    }

    public List<Location> getSpawns() {
        if (room != null) {
            return spawns;
        }
        return spawnTokens.stream()
                .map(token -> Worlds.parseWithResolver(token, BlockedCombatArena::editingWorld))
                .filter(java.util.Objects::nonNull).toList();
    }

    public Mode getMode() {
        return mode;
    }

    public void setMode(Mode mode) {
        this.mode = mode == null ? Mode.TEAM : mode;
    }

    public int getTeams() {
        return teams;
    }

    public void setTeams(int teams) {
        this.teams = Math.max(2, Math.min(4, teams));
    }

    public boolean isBuilt() {
        return built;
    }

    public void setBuilt(boolean built) {
        this.built = built;
    }

    public void setSpawns(List<Location> locations) {
        spawnTokens.clear();
        for (Location location : locations) {
            addSpawn(location);
        }
        built = false;
    }

    public void addSpawn(Location location) {
        spawnTokens.add(encode(location));
        built = false;
    }

    BlockedCombatArena inRoom(RoomManager.Room target) {
        BlockedCombatArena instance = new BlockedCombatArena(name);
        instance.room = target;
        instance.pos1 = inRoom(pos1Token, target);
        instance.pos2 = inRoom(pos2Token, target);
        instance.lobby = inRoom(lobbyToken, target);
        instance.spectator = inRoom(spectatorToken, target);
        instance.mode = mode;
        instance.teams = teams;
        instance.built = built;
        if (spectatorToken != null && instance.spectator == null) {
            return null;
        }
        return instance.isReady() ? instance : null;
    }

    /** 只在房间副本上应用高度设置。蓝本、编辑预览点和持久化令牌不变。 */
    boolean prepareZone(int bottom, int height, long limit) {
        if (room == null || !isReady()) {
            return false;
        }
        World world = getWorld();
        int y = bottom > 0 ? bottom : minY();
        int h = Math.max(5, height > 0 ? height : maxY() - minY() + 1);
        if (h > world.getMaxHeight() - world.getMinHeight()) {
            return false;
        }
        y = Math.clamp(y, world.getMinHeight(), world.getMaxHeight() - h);
        fillZone = new MineLayout.Box(minX(), y, minZ(), maxX(), y + h - 1, maxZ());
        if (fillZone.width() < 8 || fillZone.depth() < 8 || fillZone.volume() > limit) {
            return false;
        }
        setBounds(fillZone);
        return true;
    }

    MineLayout.Box fillZone() {
        return fillZone;
    }

    void applyLayout(MineLayout layout) {
        setBounds(layout.play());
        spawns.clear();
        for (MineLayout.Spawn point : layout.spawns()) {
            spawns.add(new Location(getWorld(), point.x() + 0.5, point.y(), point.z() + 0.5));
        }
    }

    private void setBounds(MineLayout.Box box) {
        World world = getWorld();
        pos1 = new Location(world, box.x1(), box.y1(), box.z1());
        pos2 = new Location(world, box.x2(), box.y2(), box.z2());
    }

    boolean isHost(UUID id) {
        return !players.isEmpty() && players.getFirst().equals(id);
    }

    private static Location inRoom(String raw, RoomManager.Room room) {
        return Worlds.parseWithResolver(raw, token -> {
            String key = Worlds.templateKey(token);
            if (key != null) {
                var instance = room.instanceOf(key);
                return instance == null ? null : instance.world;
            }
            for (var instance : room.instances()) {
                var template = RoomManager.template(instance.templateKey);
                if (template != null && template.folder().equals(token)) {
                    return instance.world;
                }
            }
            return null;
        });
    }

    private static World editingWorld(String token) {
        String key = Worlds.templateKey(token);
        if (key == null) {
            return Bukkit.getWorld(token);
        }
        var template = RoomManager.template(key);
        return template == null ? null : Bukkit.getWorld(template.folder());
    }

    private static String encode(Location location) {
        if (location == null || location.getWorld() == null) {
            return null;
        }
        return Worlds.tokenOf(location.getWorld()) + "," + location.getX() + "," + location.getY() + ","
                + location.getZ() + "," + location.getYaw() + "," + location.getPitch();
    }

    RoomManager.Room room() {
        return room;
    }

    String runtimeKey() {
        return room == null ? name : room.roomId;
    }

    BlockedCombatSession session() {
        return session;
    }

    void bindSession(BlockedCombatSession value) {
        session = value;
    }

    public boolean isRunning() {
        return session != null && session.state() == SessionState.RUNNING;
    }

    public boolean isFilling() {
        return filling;
    }

    public void setFilling(boolean filling) {
        this.filling = filling;
    }

    public List<UUID> getPlayers() {
        return players;
    }

    public Map<UUID, String> getNames() {
        return names;
    }

    public Map<UUID, Integer> getTeamOf() {
        return teamOf;
    }

    public Map<UUID, Location> getSpawnOf() {
        return spawnOf;
    }

    public Map<UUID, Integer> getLives() {
        return lives;
    }

    public Map<UUID, Integer> getKills() {
        return kills;
    }

    public Set<Integer> getEliminatedTeams() {
        return eliminatedTeams;
    }

    public Set<UUID> getOutOfBounds() {
        return outOfBounds;
    }

    public long getGameEndMs() {
        return gameEndMs;
    }

    public void setGameEndMs(long gameEndMs) {
        this.gameEndMs = gameEndMs;
    }

    /** 两个角都设了、同一世界。 */
    public boolean hasGeometry() {
        Location first = getPos1();
        Location second = getPos2();
        return first != null && second != null && first.getWorld().equals(second.getWorld());
    }

    /** 蓝本只需提供区域和等待点，正式出生点按开局人数计算。 */
    public boolean isReady() {
        return hasGeometry() && getLobby() != null && getLobby().getWorld() != null;
    }

    public World getWorld() {
        Location first = getPos1();
        return first == null ? null : first.getWorld();
    }

    public int minX() {
        return Math.min(getPos1().getBlockX(), getPos2().getBlockX());
    }

    public int maxX() {
        return Math.max(getPos1().getBlockX(), getPos2().getBlockX());
    }

    public int minY() {
        return Math.min(getPos1().getBlockY(), getPos2().getBlockY());
    }

    public int maxY() {
        return Math.max(getPos1().getBlockY(), getPos2().getBlockY());
    }

    public int minZ() {
        return Math.min(getPos1().getBlockZ(), getPos2().getBlockZ());
    }

    public int maxZ() {
        return Math.max(getPos1().getBlockZ(), getPos2().getBlockZ());
    }

    public long volume() {
        if (!hasGeometry()) {
            return 0L;
        }
        return (long) (maxX() - minX() + 1) * (maxY() - minY() + 1) * (maxZ() - minZ() + 1);
    }

    /** 方块坐标是否在区域内（expand = 向外放宽的格数）。 */
    public boolean contains(Location loc, int expand) {
        if (!hasGeometry() || loc == null || loc.getWorld() == null || !loc.getWorld().equals(getWorld())) {
            return false;
        }
        int x = loc.getBlockX();
        int y = loc.getBlockY();
        int z = loc.getBlockZ();
        return x >= minX() - expand && x <= maxX() + expand
                && y >= minY() - expand && y <= maxY() + expand
                && z >= minZ() - expand && z <= maxZ() + expand;
    }

    /** 两个出生点是否太近（口袋会重叠）。 */
    public static boolean tooClose(Location a, Location b, int minDistance) {
        if (a == null || b == null || a.getWorld() == null || !a.getWorld().equals(b.getWorld())) {
            return false;
        }
        int dx = Math.abs(a.getBlockX() - b.getBlockX());
        int dy = Math.abs(a.getBlockY() - b.getBlockY());
        int dz = Math.abs(a.getBlockZ() - b.getBlockZ());
        return Math.max(dx, Math.max(dy, dz)) < minDistance;
    }

    public void save(ConfigurationSection sec) {
        sec.set("pos1", pos1Token);
        sec.set("pos2", pos2Token);
        sec.set("lobby", lobbyToken);
        sec.set("spectator", spectatorToken);
        sec.set("spawns", new ArrayList<>(spawnTokens));
        sec.set("mode", mode.name());
        sec.set("teams", teams);
        sec.set("built", built);
    }

    public static BlockedCombatArena load(String name, ConfigurationSection sec) {
        BlockedCombatArena a = new BlockedCombatArena(name);
        if (sec == null) {
            return a;
        }
        a.pos1Token = readPoint(sec.get("pos1"));
        a.pos2Token = readPoint(sec.get("pos2"));
        a.lobbyToken = readPoint(sec.get("lobby"));
        a.spectatorToken = readPoint(sec.get("spectator"));
        List<?> raw = sec.getList("spawns");
        if (raw != null) {
            for (Object o : raw) {
                String token = readPoint(o);
                if (token != null) {
                    a.spawnTokens.add(token);
                }
            }
        }
        try {
            a.mode = Mode.valueOf(String.valueOf(sec.getString("mode", "TEAM")).toUpperCase());
        } catch (IllegalArgumentException ex) {
            a.mode = Mode.TEAM;
        }
        a.teams = Math.max(2, Math.min(4, sec.getInt("teams", 4)));
        a.built = sec.getBoolean("built", false);
        return a;
    }

    private static String readPoint(Object raw) {
        if (raw instanceof String token) {
            return token;
        }
        return raw instanceof Location location ? encode(location) : null;
    }
}
