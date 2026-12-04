package com.bridge.model;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * 一张战桥地图。
 * <p>
 * 每张地图两个基地(红/蓝)，每边配置：
 * <ul>
 *     <li>spawns: 出生点列表(最多 4 个，按人数取前 N 个)</li>
 *     <li>base: 基地保护区(任何玩家都不能在里面放方块)</li>
 *     <li>portal: 目标传送门范围(对手进入即得分，自己进入回己方出生点)</li>
 *     <li>protect: 额外保护区</li>
 * </ul>
 * 整张地图还有一个 field(游戏场地)：只有场地内可以自由建造，一局结束会清空场地。
 */
public final class Arena {

    private final String id;
    private String display;
    private String worldName;
    private int minY;
    private Point waitingSpawn;
    private Point spectatorSpawn;
    private Cuboid field;
    private final Map<GameTeam, TeamData> teams = new EnumMap<GameTeam, TeamData>(GameTeam.class);

    public Arena(String id) {
        this.id = id;
        this.display = "&b" + id;
        this.worldName = id;
        this.minY = 0;
        for (GameTeam team : GameTeam.values()) {
            teams.put(team, new TeamData());
        }
    }

    public String id() {
        return id;
    }

    public String display() {
        return display;
    }

    public void display(String display) {
        this.display = display;
    }

    public String worldName() {
        return worldName;
    }

    public void worldName(String worldName) {
        this.worldName = worldName;
    }

    public int minY() {
        return minY;
    }

    public void minY(int minY) {
        this.minY = minY;
    }

    public World world() {
        return worldName == null ? null : Bukkit.getWorld(worldName);
    }

    public Point waitingSpawn() {
        return waitingSpawn;
    }

    public void waitingSpawn(Point waitingSpawn) {
        this.waitingSpawn = waitingSpawn;
    }

    public Point spectatorSpawn() {
        return spectatorSpawn;
    }

    public void spectatorSpawn(Point spectatorSpawn) {
        this.spectatorSpawn = spectatorSpawn;
    }

    /** 整张地图的游戏场地：只有在这个范围内才允许建造。 */
    public Cuboid field() {
        return field;
    }

    public void field(Cuboid field) {
        this.field = field;
    }

    public TeamData team(GameTeam team) {
        return teams.get(team);
    }

    /** 检查地图是否配置完整，可以开局。 */
    public boolean isReady() {
        if (world() == null || waitingSpawn == null || field == null) {
            return false;
        }
        for (GameTeam team : GameTeam.values()) {
            TeamData data = teams.get(team);
            if (data.spawns.isEmpty() || data.base == null || data.portal == null) {
                return false;
            }
        }
        return true;
    }

    /** 是否是该地图所在世界。 */
    public boolean isWorld(World world) {
        return world != null && worldName != null && worldName.equals(world.getName());
    }

    /** 取队伍的第 index 个出生点(不够时循环)。 */
    public Point spawn(GameTeam team, int index) {
        List<Point> spawns = teams.get(team).spawns;
        if (spawns.isEmpty()) {
            return null;
        }
        return spawns.get(Math.abs(index) % spawns.size());
    }

    /** 该方块是否允许该队伍放置：整张地图只有游戏场地内可以建造，基地/传送门/保护区任何玩家都不能放。 */
    public boolean canBuild(GameTeam team, Block block) {
        if (team == null || block == null || !isWorld(block.getWorld())) {
            return false;
        }
        if (block.getY() < minY) {
            return false;
        }
        // 只能在自己选中的游戏场地里建造
        if (field == null || !field.contains(block)) {
            return false;
        }
        // 原始地图结构（双方基地、传送门、保护区）任何玩家都不能放方块
        return !isProtected(block);
    }

    /** 该方块是否属于“原始地图”(禁止破坏)：基地/传送门/保护区。 */
    public boolean isProtected(Block block) {
        for (GameTeam team : GameTeam.values()) {
            TeamData data = teams.get(team);
            if (data.base != null && data.base.contains(block)) {
                return true;
            }
            if (data.portal != null && data.portal.contains(block)) {
                return true;
            }
            for (Cuboid cuboid : data.protect) {
                if (cuboid.contains(block)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** 玩家是否站在该队的目标传送门里。 */
    public boolean inPortal(GameTeam team, Location location) {
        Cuboid portal = teams.get(team).portal;
        return portal != null && portal.contains(location);
    }

    /** 地图是否包含这个位置(用于大厅世界判断)。 */
    public boolean contains(Location location) {
        return location != null && isWorld(location.getWorld());
    }

    public void write(ConfigurationSection section) {
        section.set("display", display);
        section.set("world", worldName);
        section.set("min-y", minY);
        if (waitingSpawn != null) {
            waitingSpawn.write(section.createSection("waiting-spawn"));
        }
        if (spectatorSpawn != null) {
            spectatorSpawn.write(section.createSection("spectator-spawn"));
        }
        if (field != null) {
            field.write(section.createSection("field"));
        }
        ConfigurationSection teamSection = section.createSection("teams");
        for (GameTeam team : GameTeam.values()) {
            TeamData data = teams.get(team);
            ConfigurationSection target = teamSection.createSection(team.name());
            int index = 0;
            for (Point spawn : data.spawns) {
                spawn.write(target.createSection("spawns." + index));
                index++;
            }
            if (data.base != null) {
                data.base.write(target.createSection("base"));
            }
            if (data.portal != null) {
                data.portal.write(target.createSection("portal"));
            }
            int i = 0;
            for (Cuboid cuboid : data.protect) {
                cuboid.write(target.createSection("protect." + i));
                i++;
            }
        }
    }

    public static Arena read(String id, ConfigurationSection section) {
        Arena arena = new Arena(id);
        arena.display = section.getString("display", "&b" + id);
        arena.worldName = section.getString("world", id);
        arena.minY = section.getInt("min-y", 0);
        arena.waitingSpawn = Point.read(section.getConfigurationSection("waiting-spawn"), arena.worldName);
        arena.spectatorSpawn = Point.read(section.getConfigurationSection("spectator-spawn"), arena.worldName);
        arena.field = Cuboid.read(section.getConfigurationSection("field"), arena.worldName);
        ConfigurationSection teamSection = section.getConfigurationSection("teams");
        if (teamSection != null) {
            for (GameTeam team : GameTeam.values()) {
                TeamData data = arena.teams.get(team);
                ConfigurationSection target = teamSection.getConfigurationSection(team.name());
                if (target == null) {
                    continue;
                }
                ConfigurationSection spawns = target.getConfigurationSection("spawns");
                if (spawns != null) {
                    for (String key : spawns.getKeys(false)) {
                        Point point = Point.read(spawns.getConfigurationSection(key), arena.worldName);
                        if (point != null) {
                            data.spawns.add(point);
                        }
                    }
                }
                data.base = Cuboid.read(target.getConfigurationSection("base"), arena.worldName);
                data.portal = Cuboid.read(target.getConfigurationSection("portal"), arena.worldName);
                readCuboids(target.getConfigurationSection("protect"), arena.worldName, data.protect);
            }
        }
        return arena;
    }

    private static void readCuboids(ConfigurationSection section, String worldName, List<Cuboid> target) {
        if (section == null) {
            return;
        }
        List<String> keys = new ArrayList<String>(section.getKeys(false));
        java.util.Collections.sort(keys);
        for (String key : keys) {
            Cuboid cuboid = Cuboid.read(section.getConfigurationSection(key), worldName);
            if (cuboid != null) {
                target.add(cuboid);
            }
        }
    }

    /** 单支队伍的地图数据。 */
    public static final class TeamData {
        public final List<Point> spawns = new ArrayList<Point>();
        public Cuboid base;
        public Cuboid portal;
        public final List<Cuboid> protect = new ArrayList<Cuboid>();
    }
}
