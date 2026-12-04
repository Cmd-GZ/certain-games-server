package com.football;

import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** 一个绿茵足球场：范围 + 球门 + 两队出生点 + 运行时比分/阶段。 */
public class FootballArena {

    /** 队伍。goalRed = 红队守的球门（球进红门 = 蓝队得分）。 */
    public enum Team {
        RED("&c红队"), BLUE("&9蓝队");

        private final String display;

        Team(String display) {
            this.display = display;
        }

        public String display() {
            return display;
        }

        public Team other() {
            return this == RED ? BLUE : RED;
        }
    }

    public enum State {
        WAITING, RUNNING
    }

    /** 对局内的阶段：KICKOFF=等开球方踢（球冻结在中央）、PLAY=自由比赛、GOAL_PAUSE=进球后的短暂定格。 */
    public enum Phase {
        KICKOFF, PLAY, GOAL_PAUSE
    }

    private String name;
    private Location pos1;
    private Location pos2;
    private Location center;
    private Location lobbyPoint;
    private Location spawnRed;
    private Location spawnBlue;
    private Location goalRedPos1;
    private Location goalRedPos2;
    private Location goalBluePos1;
    private Location goalBluePos2;

    // 运行时
    private State state = State.WAITING;
    private Phase phase = Phase.KICKOFF;
    private final List<UUID> players = new ArrayList<>();   // 场内所有人（等待中=排队，对局中=双方球员）
    private final List<UUID> teamRed = new ArrayList<>();   // 红队成员（等待阶段选了队 / 开赛分配后）
    private final List<UUID> teamBlue = new ArrayList<>();
    private int scoreRed;
    private int scoreBlue;
    private Team kickoffTeam = Team.RED;
    private UUID lastTouch;                                 // 最后触球者
    private Team lastTouchTeam;
    private boolean goldenGoal;
    private long matchEndMs;
    private int matchTotalSeconds;

    public FootballArena(String name) {
        this.name = name;
    }

    /** 房间键（D22）：场地名是"哪张地图"，它表示"哪个房间的那一局"。 */
    private String roomKey;

    public String roomKey() {
        return roomKey == null ? getName() : roomKey;
    }

    public void setRoomKey(String roomKey) {
        this.roomKey = roomKey;
    }

    /** 克隆配置部分（范围/中心/等待点/双方出生点/球门），运行时状态全新。 */
    public FootballArena copyConfig() {
        FootballArena c = new FootballArena(getName());
        c.pos1 = this.pos1;
        c.pos2 = this.pos2;
        c.center = this.center;
        c.lobbyPoint = this.lobbyPoint;
        c.spawnRed = this.spawnRed;
        c.spawnBlue = this.spawnBlue;
        c.goalRedPos1 = this.goalRedPos1;
        c.goalRedPos2 = this.goalRedPos2;
        c.goalBluePos1 = this.goalBluePos1;
        c.goalBluePos2 = this.goalBluePos2;
        return c;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public Location getPos1() {
        return  com.hub.room.RoomBinding.apply("football", pos1);
    }

    public void setPos1(Location pos1) {
        this.pos1 = pos1;
    }

    public Location getPos2() {
        return  com.hub.room.RoomBinding.apply("football", pos2);
    }

    public void setPos2(Location pos2) {
        this.pos2 = pos2;
    }

    public Location getCenter() {
        return  com.hub.room.RoomBinding.apply("football", center);
    }

    public void setCenter(Location center) {
        this.center = center;
    }

    public Location getLobbyPoint() {
        return  com.hub.room.RoomBinding.apply("football", lobbyPoint);
    }

    public void setLobbyPoint(Location lobbyPoint) {
        this.lobbyPoint = lobbyPoint;
    }

    public Location getSpawnRed() {
        return  com.hub.room.RoomBinding.apply("football", spawnRed);
    }

    public void setSpawnRed(Location spawnRed) {
        this.spawnRed = spawnRed;
    }

    public Location getSpawnBlue() {
        return  com.hub.room.RoomBinding.apply("football", spawnBlue);
    }

    public void setSpawnBlue(Location spawnBlue) {
        this.spawnBlue = spawnBlue;
    }

    public Location getGoalRedPos1() {
        return  com.hub.room.RoomBinding.apply("football", goalRedPos1);
    }

    public void setGoalRedPos1(Location goalRedPos1) {
        this.goalRedPos1 = goalRedPos1;
    }

    public Location getGoalRedPos2() {
        return  com.hub.room.RoomBinding.apply("football", goalRedPos2);
    }

    public void setGoalRedPos2(Location goalRedPos2) {
        this.goalRedPos2 = goalRedPos2;
    }

    public Location getGoalBluePos1() {
        return  com.hub.room.RoomBinding.apply("football", goalBluePos1);
    }

    public void setGoalBluePos1(Location goalBluePos1) {
        this.goalBluePos1 = goalBluePos1;
    }

    public Location getGoalBluePos2() {
        return  com.hub.room.RoomBinding.apply("football", goalBluePos2);
    }

    public void setGoalBluePos2(Location goalBluePos2) {
        this.goalBluePos2 = goalBluePos2;
    }

    /** 场地算"已配置"的条件：范围、开球点、两队出生点、两个球门都齐（等待点可省）。 */
    public boolean isReady() {
        return missingPoints().isEmpty();
    }

    /** 还缺哪些点（给 /fb list 与 join 的提示用）。 */
    public List<String> missingPoints() {
        List<String> missing = new ArrayList<>();
        if (pos1 == null) missing.add("范围角1");
        if (pos2 == null) missing.add("范围角2");
        if (center == null) missing.add("开球点");
        if (spawnRed == null) missing.add("红队出生点");
        if (spawnBlue == null) missing.add("蓝队出生点");
        if (goalRedPos1 == null) missing.add("红门角1");
        if (goalRedPos2 == null) missing.add("红门角2");
        if (goalBluePos1 == null) missing.add("蓝门角1");
        if (goalBluePos2 == null) missing.add("蓝门角2");
        return missing;
    }

    /** 精确坐标（double）判断是否在 pos1/pos2 围成的长方体内，用于球与人。 */
    public boolean contains(Location loc) {
        return inBox(loc, pos1, pos2);
    }

    /** 点在哪个队的球门里（RED=红队守的门）。都不在返回 null。 */
    public Team goalAt(Location loc) {
        return goalAt(loc, 0.0);
    }

    /**
     * 同上，但把球门范围在水平方向放宽 expand（垂直方向不放宽，避免球从横梁上方"进球"）。
     * 边界墙判定用：球心离门线还差一个球半径时也放行，否则球会先被隐形墙弹回、永远进不了门。
     */
    public Team goalAt(Location loc, double expand) {
        if (inBox(loc, goalRedPos1, goalRedPos2, expand)) {
            return Team.RED;
        }
        if (inBox(loc, goalBluePos1, goalBluePos2, expand)) {
            return Team.BLUE;
        }
        return null;
    }

    private static boolean inBox(Location loc, Location a, Location b) {
        return inBox(loc, a, b, 0.0);
    }

    private static boolean inBox(Location loc, Location a, Location b, double expand) {
        if (loc == null || a == null || b == null || a.getWorld() == null
                || !a.getWorld().equals(loc.getWorld())) {
            return false;
        }
        return loc.getX() >= Math.min(a.getX(), b.getX()) - expand && loc.getX() <= Math.max(a.getX(), b.getX()) + expand
                && loc.getY() >= Math.min(a.getY(), b.getY()) && loc.getY() <= Math.max(a.getY(), b.getY())
                && loc.getZ() >= Math.min(a.getZ(), b.getZ()) - expand && loc.getZ() <= Math.max(a.getZ(), b.getZ()) + expand;
    }

    public State getState() {
        return state;
    }

    public void setState(State state) {
        this.state = state;
    }

    public Phase getPhase() {
        return phase;
    }

    public void setPhase(Phase phase) {
        this.phase = phase;
    }

    /** D21：加入 tick 与同 tick 内随机名次（同时进入的几人随机决出主持人）。 */
    private final java.util.Map<UUID, Long> joinTicks = new java.util.HashMap<>();
    private final java.util.Map<UUID, Long> joinSeeds = new java.util.HashMap<>();

    public void recordJoin(UUID id) {
        joinTicks.put(id, (long) org.bukkit.Bukkit.getCurrentTick());
        joinSeeds.put(id, java.util.concurrent.ThreadLocalRandom.current().nextLong());
    }

    public long joinTickOf(UUID id) {
        return joinTicks.getOrDefault(id, 0L);
    }

    public long joinSeedOf(UUID id) {
        return joinSeeds.getOrDefault(id, 0L);
    }

    public List<UUID> getPlayers() {
        return players;
    }

    public List<UUID> getTeamRed() {
        return teamRed;
    }

    public List<UUID> getTeamBlue() {
        return teamBlue;
    }

    public List<UUID> teamOf(Team team) {
        return team == Team.RED ? teamRed : teamBlue;
    }

    public Team teamOf(UUID id) {
        if (teamRed.contains(id)) {
            return Team.RED;
        }
        if (teamBlue.contains(id)) {
            return Team.BLUE;
        }
        return null;
    }

    /** 加入某队（先从另一队移除）。 */
    public void assignTeam(UUID id, Team team) {
        teamRed.remove(id);
        teamBlue.remove(id);
        teamOf(team).add(id);
    }

    public void removeFromTeams(UUID id) {
        teamRed.remove(id);
        teamBlue.remove(id);
    }

    public int getScoreRed() {
        return scoreRed;
    }

    public int getScoreBlue() {
        return scoreBlue;
    }

    public void addScore(Team team) {
        if (team == Team.RED) {
            scoreRed++;
        } else {
            scoreBlue++;
        }
    }

    public Team leadingTeam() {
        if (scoreRed > scoreBlue) {
            return Team.RED;
        }
        if (scoreBlue > scoreRed) {
            return Team.BLUE;
        }
        return null;
    }

    public Team getKickoffTeam() {
        return kickoffTeam;
    }

    public void setKickoffTeam(Team kickoffTeam) {
        this.kickoffTeam = kickoffTeam;
    }

    public UUID getLastTouch() {
        return lastTouch;
    }

    public Team getLastTouchTeam() {
        return lastTouchTeam;
    }

    public void setLastTouch(UUID id, Team team) {
        this.lastTouch = id;
        this.lastTouchTeam = team;
    }

    public boolean isGoldenGoal() {
        return goldenGoal;
    }

    public void setGoldenGoal(boolean goldenGoal) {
        this.goldenGoal = goldenGoal;
    }

    public long getMatchEndMs() {
        return matchEndMs;
    }

    public void setMatchEndMs(long matchEndMs) {
        this.matchEndMs = matchEndMs;
    }

    public int getMatchTotalSeconds() {
        return matchTotalSeconds;
    }

    public void setMatchTotalSeconds(int matchTotalSeconds) {
        this.matchTotalSeconds = matchTotalSeconds;
    }

    /**
     * 重置对局运行时数据（开赛与结算时调用）。
     * <p>
     * 不清空 teamRed/teamBlue：等待期玩家右键选的队要保留到开赛分队（2026-11-15 修）；
     * 结算后需要清队时单独调 {@link #clearTeams()}。
     */
    public void resetMatch() {
        phase = Phase.KICKOFF;
        scoreRed = 0;
        scoreBlue = 0;
        lastTouch = null;
        lastTouchTeam = null;
        goldenGoal = false;
        matchEndMs = 0L;
        matchTotalSeconds = 0;
    }

    /** 清空两队成员（结算完、发完胜场后调用）。 */
    public void clearTeams() {
        teamRed.clear();
        teamBlue.clear();
    }

    /** 保存（Location 直接序列化，与其它游戏一致）。 */
    public void save(ConfigurationSection sec) {
        com.hub.world.Worlds.writeLocation(sec, "pos1", pos1);
        com.hub.world.Worlds.writeLocation(sec, "pos2", pos2);
        com.hub.world.Worlds.writeLocation(sec, "center", center);
        com.hub.world.Worlds.writeLocation(sec, "lobby", lobbyPoint);
        com.hub.world.Worlds.writeLocation(sec, "spawn-red", spawnRed);
        com.hub.world.Worlds.writeLocation(sec, "spawn-blue", spawnBlue);
        com.hub.world.Worlds.writeLocation(sec, "goal-red-1", goalRedPos1);
        com.hub.world.Worlds.writeLocation(sec, "goal-red-2", goalRedPos2);
        com.hub.world.Worlds.writeLocation(sec, "goal-blue-1", goalBluePos1);
        com.hub.world.Worlds.writeLocation(sec, "goal-blue-2", goalBluePos2);
    }

    public static FootballArena load(String name, ConfigurationSection sec) {
        FootballArena a = new FootballArena(name);
        a.pos1 = com.hub.world.Worlds.readLocation(sec, "pos1");
        a.pos2 = com.hub.world.Worlds.readLocation(sec, "pos2");
        a.center = com.hub.world.Worlds.readLocation(sec, "center");
        a.lobbyPoint = com.hub.world.Worlds.readLocation(sec, "lobby");
        a.spawnRed = com.hub.world.Worlds.readLocation(sec, "spawn-red");
        a.spawnBlue = com.hub.world.Worlds.readLocation(sec, "spawn-blue");
        a.goalRedPos1 = com.hub.world.Worlds.readLocation(sec, "goal-red-1");
        a.goalRedPos2 = com.hub.world.Worlds.readLocation(sec, "goal-red-2");
        a.goalBluePos1 = com.hub.world.Worlds.readLocation(sec, "goal-blue-1");
        a.goalBluePos2 = com.hub.world.Worlds.readLocation(sec, "goal-blue-2");
        return a;
    }
}
