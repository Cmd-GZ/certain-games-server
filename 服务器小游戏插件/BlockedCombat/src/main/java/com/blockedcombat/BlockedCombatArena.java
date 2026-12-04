package com.blockedcombat;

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

    public enum State {
        WAITING, RUNNING
    }

    private String name;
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
    private State state = State.WAITING;
    private boolean filling;
    private long round;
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
    private long roundStartMs;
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
        return pos1;
    }

    public void setPos1(Location pos1) {
        this.pos1 = pos1 == null ? null : pos1.clone();
        this.built = false;
    }

    public Location getPos2() {
        return pos2;
    }

    public void setPos2(Location pos2) {
        this.pos2 = pos2 == null ? null : pos2.clone();
        this.built = false;
    }

    public Location getLobby() {
        return lobby;
    }

    public void setLobby(Location lobby) {
        this.lobby = lobby == null ? null : lobby.clone();
    }

    public Location getSpectator() {
        return spectator;
    }

    public void setSpectator(Location spectator) {
        this.spectator = spectator == null ? null : spectator.clone();
    }

    public List<Location> getSpawns() {
        return spawns;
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

    public State getState() {
        return state;
    }

    public void setState(State state) {
        this.state = state;
    }

    public boolean isFilling() {
        return filling;
    }

    public void setFilling(boolean filling) {
        this.filling = filling;
    }

    public long getRound() {
        return round;
    }

    public long nextRound() {
        return ++round;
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

    public long getRoundStartMs() {
        return roundStartMs;
    }

    public void setRoundStartMs(long roundStartMs) {
        this.roundStartMs = roundStartMs;
    }

    public long getGameEndMs() {
        return gameEndMs;
    }

    public void setGameEndMs(long gameEndMs) {
        this.gameEndMs = gameEndMs;
    }

    /** 两个角都设了、同一世界。 */
    public boolean hasGeometry() {
        return pos1 != null && pos2 != null && pos1.getWorld() != null && pos2.getWorld() != null
                && pos1.getWorld().equals(pos2.getWorld());
    }

    /** 可以等待/开局：区域 + 等待点 + 至少一个出生点 + 已生成预览。 */
    public boolean isReady() {
        return hasGeometry() && lobby != null && !spawns.isEmpty() && built;
    }

    public World getWorld() {
        return pos1 == null ? null : pos1.getWorld();
    }

    public int minX() {
        return Math.min(pos1.getBlockX(), pos2.getBlockX());
    }

    public int maxX() {
        return Math.max(pos1.getBlockX(), pos2.getBlockX());
    }

    public int minY() {
        return Math.min(pos1.getBlockY(), pos2.getBlockY());
    }

    public int maxY() {
        return Math.max(pos1.getBlockY(), pos2.getBlockY());
    }

    public int minZ() {
        return Math.min(pos1.getBlockZ(), pos2.getBlockZ());
    }

    public int maxZ() {
        return Math.max(pos1.getBlockZ(), pos2.getBlockZ());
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

    /** 清空本局运行时数据（不动等待中的 players / names）。 */
    public void resetRoundState() {
        teamOf.clear();
        spawnOf.clear();
        lives.clear();
        kills.clear();
        eliminatedTeams.clear();
        outOfBounds.clear();
        roundStartMs = 0L;
        gameEndMs = 0L;
    }

    public void save(ConfigurationSection sec) {
        sec.set("pos1", pos1);
        sec.set("pos2", pos2);
        sec.set("lobby", lobby);
        sec.set("spectator", spectator);
        sec.set("spawns", new ArrayList<>(spawns));
        sec.set("mode", mode.name());
        sec.set("teams", teams);
        sec.set("built", built);
    }

    @SuppressWarnings("unchecked")
    public static BlockedCombatArena load(String name, ConfigurationSection sec) {
        BlockedCombatArena a = new BlockedCombatArena(name);
        if (sec == null) {
            return a;
        }
        a.pos1 = (Location) sec.get("pos1");
        a.pos2 = (Location) sec.get("pos2");
        a.lobby = (Location) sec.get("lobby");
        a.spectator = (Location) sec.get("spectator");
        List<?> raw = sec.getList("spawns");
        if (raw != null) {
            for (Object o : raw) {
                if (o instanceof Location loc) {
                    a.spawns.add(loc);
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
}
