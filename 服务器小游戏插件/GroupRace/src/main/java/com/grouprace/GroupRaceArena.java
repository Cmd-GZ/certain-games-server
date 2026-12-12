package com.grouprace;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Vector;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/** 群友竞速赛的赛道：等待点、起跑点、出界方框、按顺序排列的圆环。 */
public final class GroupRaceArena {

    private final JavaPlugin plugin;

    /**
     * D22：这个赛道实例**钉死**的房间世界（每个房间一份实例）。
     *
     * <p>{@link com.hub.room.RoomBinding} 是"按游戏一个槽"，两房间同时跑时后一个覆盖前一个 ——
     * 甲房的实例会读到乙房的世界（人被传错房间）。钉死之后读取只认自己的世界。
     */
    private org.bukkit.World roomWorld;

    public void bindWorld(org.bukkit.World world) {
        this.roomWorld = world;
    }

    public org.bukkit.World boundWorld() {
        return roomWorld;
    }

    /**
     * 读坐标时的世界解析：**钉死了就只认自己的房间世界**，没钉才退回按上下文的换绑。
     *
     * <p>钉死之后**不能**再回落 {@link com.hub.room.RoomBinding}：它先看"派对委派"、再看
     * "该游戏唯一的房间"，两者都是**按游戏一个槽**；两个房间同时跑时它会给出**另一个房间**
     * 的世界，于是同一份代码里"世界"和"坐标"对不上（AnimalSlaughter 1.5.0 实测会抛
     * {@code Location cannot be in a different world}）。
     */
    private Location apply(Location loc) {
        if (loc == null) {
            return null;
        }
        if (roomWorld != null) {
            if (roomWorld.equals(loc.getWorld())) {
                return loc;
            }
            return new Location(roomWorld, loc.getX(), loc.getY(), loc.getZ(), loc.getYaw(), loc.getPitch());
        }
        return com.hub.room.RoomBinding.apply("grouprace", loc);
    }

    /**
     * **把解析出来的坐标重新钉回自己的房间世界**（{@code load()} 用）。
     *
     * <p>{@code tpl:} 的解析看"当前房间上下文"，而 {@code /hub join} 会让 HubCore 给所有子游戏
     * 发一次 reload；如果那次上下文指向**别的**房间，解析结果就会落到别人的世界里
     * （圆环还会被铺到别人的房间去）。钉回去之后，房间实例无论如何重载都只认自己的世界。
     */
    private Location pin(Location loc) {
        if (loc == null) {
            return null;
        }
        if (roomWorld == null || roomWorld.equals(loc.getWorld())) {
            return loc;
        }
        return new Location(roomWorld, loc.getX(), loc.getY(), loc.getZ(), loc.getYaw(), loc.getPitch());
    }

    /** 圆环里的坐标是自己解析世界的（见 {@link GroupRaceRing}），这里照样钉回自己的房间世界。 */
    private GroupRaceRing pin(GroupRaceRing ring) {
        if (ring == null || roomWorld == null) {
            return ring;
        }
        Location center = pin(ring.center());
        if (center == null) {
            return ring;
        }
        return new GroupRaceRing(ring.index(), center, ring.normal(), ring.radius(), ring.finish());
    }

    private Location lobby;
    private Location start;
    private Location pos1;
    private Location pos2;
    private final List<GroupRaceRing> rings = new ArrayList<>();
    /** 本局自动生成的随机赛道（不写回配置）；为空时用配置里的 rings。 */
    private final List<GroupRaceRing> runtime = new ArrayList<>();
    /** 上一次自动生成失败的原因（供开局处打印到控制台）。 */
    private String lastAutoError = "";

    public GroupRaceArena(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    public void load() {
        // 先清掉上一次自动生成的随机环（正常关服会清；这里兜住崩服遗留）
        clearPersistedRuntime();
        FileConfiguration cfg = plugin.getConfig();
        // 解析完一律 pin 回**自己钉死的房间世界**（没钉世界的默认实例行为不变）
        lobby = pin(readLocation(cfg, "arena.lobby"));
        start = pin(readLocation(cfg, "arena.start"));
        pos1 = pin(readLocation(cfg, "arena.pos1"));
        pos2 = pin(readLocation(cfg, "arena.pos2"));
        rings.clear();
        int index = 0;
        for (Map<?, ?> map : cfg.getMapList("rings")) {
            GroupRaceRing ring = pin(GroupRaceRing.fromMap(index, map, roomWorld));
            if (ring != null) {
                rings.add(ring);
                index++;
            }
        }
        runtime.clear();
    }

    public void save() {
        // 先重读，避免把内存里的旧配置写回去
        plugin.reloadConfig();
        FileConfiguration cfg = plugin.getConfig();
        // **一律写字符串**（`tpl:模板,x,y,z`）：房间世界里编辑场地时，写 Location 对象会把
        // `room_xxx_1` 这种房间名钉进配置，房间一销毁这份配置就永远"未配置"（真实事故同款）。
        // 反查不到模板的房间世界（encode 返回 null）**什么都不写**，保留磁盘原值。
        String lobbyToken = com.hub.world.Worlds.encode(lobby);
        if (lobbyToken != null && !lobbyToken.isBlank() && !lobbyToken.startsWith("room_")) {
            cfg.set("arena.lobby", lobbyToken);
        }
        String startToken = com.hub.world.Worlds.encode(start);
        if (startToken != null && !startToken.isBlank() && !startToken.startsWith("room_")) {
            cfg.set("arena.start", startToken);
        }
        String pos1Token = com.hub.world.Worlds.encode(pos1);
        if (pos1Token != null && !pos1Token.isBlank() && !pos1Token.startsWith("room_")) {
            cfg.set("arena.pos1", pos1Token);
        }
        String pos2Token = com.hub.world.Worlds.encode(pos2);
        if (pos2Token != null && !pos2Token.isBlank() && !pos2Token.startsWith("room_")) {
            cfg.set("arena.pos2", pos2Token);
        }
        List<Map<String, Object>> list = new ArrayList<>();
        // R2：圆环的世界 token 反查不到模板（是 room_ 开头 / 空）时**整段不写**，保留磁盘上的原值；
        // 不能只跳过坏的那几个环 —— 环的序号会因此改变（终点环就认不出来了）。
        boolean ringsEncodable = true;
        for (GroupRaceRing ring : rings) {
            Map<String, Object> map = ring.toMap();
            Object worldToken = map.get("world");
            String token = worldToken == null ? "" : String.valueOf(worldToken);
            if (token.isBlank() || token.startsWith("room_")) {
                ringsEncodable = false;
                break;
            }
            list.add(map);
        }
        if (ringsEncodable) {
            cfg.set("rings", list);
        }
        plugin.saveConfig();
    }

    public void buildRings(Material normalMaterial, Material finishMaterial) {
        for (GroupRaceRing ring : rings()) {
            ring.build(ring.finish() ? finishMaterial : normalMaterial);
        }
    }

    public void clearRings() {
        for (GroupRaceRing ring : runtime) {
            ring.clear();
        }
        runtime.clear();
        for (GroupRaceRing ring : rings) {
            ring.clear();
        }
        rings.clear();
    }

    public boolean isReady() {
        if (lobby == null || start == null || pos1 == null || pos2 == null) {
            return false;
        }
        if (!consistentWorlds()) {
            return false;
        }
        if (autoCourseEnabled()) {
            // 自动生成模式下只需要固定终点环，普通环开局随机生成
            return !rings.isEmpty() && rings.get(rings.size() - 1).finish();
        }
        List<GroupRaceRing> course = rings();
        return course.size() >= 2 && course.get(course.size() - 1).finish()
                && !course.get(0).finish();
    }

    /** 起跑点、出界方框和配置里的环必须在同一个世界（lobby 可以在主城）。 */
    private boolean consistentWorlds() {
        World world = start.getWorld();
        if (world == null) {
            return false;
        }
        if (pos1.getWorld() != world || pos2.getWorld() != world) {
            return false;
        }
        for (GroupRaceRing ring : rings) {
            Location center = ring.center();
            if (center.getWorld() == world) {
                continue;
            }
            return false;
        }
        return true;
    }

    /** 配置里手摆的环是否是一条能跑的赛道（≥2 环、最后是终点、和起跑点同世界）。 */
    public boolean hasConfiguredCourse() {
        if (rings.size() < 2 || !rings.get(rings.size() - 1).finish()) {
            return false;
        }
        return consistentWorlds();
    }

    private boolean autoCourseEnabled() {
        return plugin.getConfig().getBoolean("ring.auto.enabled", true);
    }

    public String missing() {
        List<String> missing = new ArrayList<>();
        if (lobby == null) {
            missing.add("lobby");
        }
        if (start == null) {
            missing.add("start");
        }
        if (pos1 == null) {
            missing.add("pos1");
        }
        if (pos2 == null) {
            missing.add("pos2");
        }
        if (lobby != null && start != null && pos1 != null && pos2 != null && !consistentWorlds()) {
            missing.add("起跑点/出界方框/终点环不在同一个世界（重新 setstart、pos1、pos2、addfinish）");
        }
        List<GroupRaceRing> course = rings();
        if (autoCourseEnabled()) {
            if (rings.isEmpty() || !rings.get(rings.size() - 1).finish()) {
                missing.add("终点环（/race addfinish）");
            }
        } else if (course.size() < 2) {
            missing.add("至少 1 个普通环 + 1 个终点环");
        } else if (!course.get(course.size() - 1).finish()) {
            missing.add("终点环");
        }
        return missing.isEmpty() ? "无" : String.join("、", missing);
    }

    /**
     * 赛道所在世界：**必须和 {@link #getPos1()} / {@link #getLobby()} 走同一套解析**，
     * 否则会出现"世界是 A 房、坐标是 B 房"的组合（{@code World#getNearbyEntities} 直接抛
     * {@code Location cannot be in a different world}）。
     */
    public World world() {
        if (roomWorld != null) {
            return roomWorld;
        }
        Location resolved = com.hub.room.RoomBinding.apply("grouprace", pos1 == null ? lobby : pos1);
        return resolved == null ? null : resolved.getWorld();
    }

    public boolean inside(Location loc) {
        if (loc == null || pos1 == null || pos2 == null) {
            return false;
        }
        World world = world();
        if (world == null || loc.getWorld() == null || !loc.getWorld().equals(world)) {
            return false;
        }
        double minX = Math.min(pos1.getX(), pos2.getX());
        double maxX = Math.max(pos1.getX(), pos2.getX());
        double minZ = Math.min(pos1.getZ(), pos2.getZ());
        double maxZ = Math.max(pos1.getZ(), pos2.getZ());
        // 只比较 X/Z：Y 不做限制（等价于自动覆盖世界最低到最高）
        return loc.getX() >= minX && loc.getX() <= maxX
                && loc.getZ() >= minZ && loc.getZ() <= maxZ;
    }

    /** 起跑位置：以 start 为中心，沿垂直方向散开；并朝向第一个圆环。 */
    public Location startLocation(int index, int total, double spread) {
        Location base = apply(start);
        if (base == null) {
            Location fallback = apply(lobby);
            return fallback == null ? null : fallback.clone();
        }
        Location location = base.clone();
        Vector forward = location.getDirection().setY(0.0);
        if (forward.lengthSquared() < 0.001) {
            forward = new Vector(0.0, 0.0, 1.0);
        }
        forward.normalize();
        Vector right = new Vector(-forward.getZ(), 0.0, forward.getX());
        location.add(right.multiply((index - (total - 1) / 2.0) * spread));
        GroupRaceRing first = firstRing();
        if (first != null) {
            Vector direction = first.center().toVector().subtract(location.toVector());
            if (direction.lengthSquared() > 0.001) {
                location.setDirection(direction);
            }
        }
        return location;
    }

    public GroupRaceRing firstRing() {
        List<GroupRaceRing> course = rings();
        return course.isEmpty() ? null : course.get(0);
    }

    public GroupRaceRing lastRing() {
        List<GroupRaceRing> course = rings();
        return course.isEmpty() ? null : course.get(course.size() - 1);
    }

    public GroupRaceRing ring(int index) {
        List<GroupRaceRing> course = rings();
        if (index < 0 || index >= course.size()) {
            return null;
        }
        return course.get(index);
    }

    public GroupRaceRing nextRing(int index) {
        return ring(index + 1);
    }

    /** 实际使用的赛道：本局自动生成过就用它，否则用配置里的环列表。 */
    public List<GroupRaceRing> rings() {
        return runtime.isEmpty() ? rings : runtime;
    }

    /** 配置里保存的环（自动生成不会写回这里）。 */
    public List<GroupRaceRing> configuredRings() {
        return rings;
    }

    /** 丢弃本局自动生成的环（只清它自己，不动配置里保存的环方块）。 */
    public void clearRuntime() {
        for (GroupRaceRing ring : runtime) {
            ring.clear();
        }
        runtime.clear();
        File file = runtimeFile();
        if (file.isFile()) {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        }
    }

    private File runtimeFile() {
        return new File(plugin.getDataFolder(), "auto-course.yml");
    }

    /** 把本局随机赛道写盘：崩服时下次启动能按坐标把方块清掉，不会越积越多。 */
    private void persistRuntime() {
        YamlConfiguration yml = new YamlConfiguration();
        List<Map<String, Object>> list = new ArrayList<>();
        for (GroupRaceRing ring : runtime) {
            list.add(ring.toMap());
        }
        yml.set("rings", list);
        try {
            yml.save(runtimeFile());
        } catch (IOException exception) {
            plugin.getLogger().warning("保存自动赛道失败：" + exception.getMessage());
        }
    }

    private void clearPersistedRuntime() {
        File file = runtimeFile();
        if (!file.isFile()) {
            return;
        }
        YamlConfiguration yml = YamlConfiguration.loadConfiguration(file);
        int index = 0;
        for (Map<?, ?> map : yml.getMapList("rings")) {
            GroupRaceRing ring = GroupRaceRing.fromMap(index++, map, roomWorld);
            if (ring != null) {
                ring.clear();
            }
        }
        //noinspection ResultOfMethodCallIgnored
        file.delete();
    }

    /**
     * 随机生成一条赛道：出生点固定、配置里的终点环固定，中间的普通环随机摆放在两者之间。
     * 生成结果只放进 runtime，不写回配置；下一局重新生成，所以每局场地都不一样。
     *
     * @param maxRings  总环数上限（含终点环）
     * @param spacing   环与环之间的目标距离（格）
     * @param jitter    随机偏移幅度（格），0 = 一条直线
     * @param ringRadius 普通环半径
     * @return 生成的总环数（含终点环）；0 = 条件不足未生成
     */
    public int generateAutoCourse(int maxRings, double spacing, double jitter,
                                  double ringRadius, Random random) {
        lastAutoError = "";
        GroupRaceRing finish = null;
        for (int i = rings.size() - 1; i >= 0; i--) {
            if (rings.get(i).finish()) {
                finish = rings.get(i);
                break;
            }
        }
        if (finish == null) {
            lastAutoError = "配置里没有终点环（先 /race addfinish）";
            return 0;
        }
        if (start == null || start.getWorld() == null) {
            lastAutoError = "没有起跑点（先 /race setstart）";
            return 0;
        }
        if (pos1 == null || pos2 == null) {
            lastAutoError = "没有出界方框（先 /race pos1、/race pos2）";
            return 0;
        }
        clearRuntime();

        Location from = start.clone().add(0.0, 1.2, 0.0);
        Location to = finish.center();
        if (to.getWorld() == null || !to.getWorld().equals(from.getWorld())) {
            lastAutoError = "起跑点和终点环不在同一个世界";
            return 0;
        }
        double dx = to.getX() - from.getX();
        double dy = to.getY() - from.getY();
        double dz = to.getZ() - from.getZ();
        // 用三维距离：起跑点和终点高度差很大（爬升/俯冲赛道）时也能算出环数
        double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (distance < 1.0) {
            lastAutoError = "起跑点和终点环几乎重合（距离不到 1 格）";
            return 0;
        }
        int total = Math.max(2, maxRings);
        int ringsTotal = (int) Math.round(distance / Math.max(1.0, spacing)) + 1;
        ringsTotal = Math.max(2, Math.min(total, ringsTotal));

        double minX = Math.min(pos1.getX(), pos2.getX()) + ringRadius + 1;
        double maxX = Math.max(pos1.getX(), pos2.getX()) - ringRadius - 1;
        double minZ = Math.min(pos1.getZ(), pos2.getZ()) + ringRadius + 1;
        double maxZ = Math.max(pos1.getZ(), pos2.getZ()) - ringRadius - 1;
        if (minX > maxX) {
            minX = Math.min(pos1.getX(), pos2.getX());
            maxX = Math.max(pos1.getX(), pos2.getX());
        }
        if (minZ > maxZ) {
            minZ = Math.min(pos1.getZ(), pos2.getZ());
            maxZ = Math.max(pos1.getZ(), pos2.getZ());
        }

        Vector flat = new Vector(dx, 0.0, dz);
        if (flat.lengthSquared() < 0.001) {
            flat = new Vector(0.0, 0.0, 1.0);
        }
        flat.normalize();
        Vector perp = new Vector(-flat.getZ(), 0.0, flat.getX());

        // 起点本身不放环：第一环放在 1/ringsTotal 处，否则开局朝向会指着头顶上的环
        List<Location> points = new ArrayList<>();
        double amp = Math.max(0.0, jitter);
        for (int i = 1; i < ringsTotal; i++) {
            double t = (double) i / ringsTotal;
            Location p = from.clone().add(dx * t, dy * t, dz * t);
            if (amp > 0.0) {
                p.add(perp.clone().multiply((random.nextDouble() * 2 - 1) * amp));
                p.add(0.0, (random.nextDouble() * 2 - 1) * amp * 0.6, 0.0);
            }
            p.setX(clamp(p.getX(), minX, maxX));
            p.setZ(clamp(p.getZ(), minZ, maxZ));
            points.add(p);
        }
        points.add(to);

        for (int i = 0; i < points.size(); i++) {
            Location center = points.get(i);
            Vector normal = i + 1 < points.size()
                    ? points.get(i + 1).toVector().subtract(center.toVector())
                    : center.toVector().subtract(points.get(i - 1).toVector());
            boolean isFinish = i == points.size() - 1;
            runtime.add(new GroupRaceRing(i, center, normal, isFinish ? finish.radius() : ringRadius, isFinish));
        }
        persistRuntime();
        return runtime.size();
    }

    /** 上一次自动生成失败的原因；未失败时为空串。 */
    public String lastAutoError() {
        return lastAutoError;
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    public Location getLobby() {
        return apply(lobby);
    }

    public void setLobby(Location lobby) {
        this.lobby = lobby == null ? null : lobby.clone();
    }

    public Location getStart() {
        return apply(start);
    }

    public void setStart(Location start) {
        this.start = start == null ? null : start.clone();
    }

    public Location getPos1() {
        return apply(pos1);
    }

    public void setPos1(Location pos1) {
        this.pos1 = pos1 == null ? null : pos1.clone();
    }

    public Location getPos2() {
        return apply(pos2);
    }

    public void setPos2(Location pos2) {
        this.pos2 = pos2 == null ? null : pos2.clone();
    }

    /** 兼容旧式 Location 配置与字符串；返回 null 表示未设置/世界未加载。 */
    private static Location readLocation(FileConfiguration cfg, String path) {
        Object value = cfg.get(path);
        if (value instanceof Location location) {
            return location.getWorld() == null ? null : location.clone();
        }
        if (value instanceof String raw && !raw.isBlank()) {
            String[] parts = raw.split(",");
            if (parts.length >= 4) {
                World world = com.hub.world.Worlds.resolve(parts[0]);   // R2：支持 tpl:模板键
                if (world != null) {
                    try {
                        double x = Double.parseDouble(parts[1].trim());
                        double y = Double.parseDouble(parts[2].trim());
                        double z = Double.parseDouble(parts[3].trim());
                        float yaw = parts.length > 4 ? Float.parseFloat(parts[4].trim()) : 0f;
                        float pitch = parts.length > 5 ? Float.parseFloat(parts[5].trim()) : 0f;
                        return new Location(world, x, y, z, yaw, pitch);
                    } catch (NumberFormatException ignored) {
                        // fall through
                    }
                }
            }
        }
        return null;
    }

    /** 用于调试/命令输出。 */
    public Map<String, Object> summary() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("lobby", lobby == null ? "未设置" : lobby.toString());
        out.put("start", start == null ? "未设置" : start.toString());
        out.put("pos1", pos1 == null ? "未设置" : pos1.toString());
        out.put("pos2", pos2 == null ? "未设置" : pos2.toString());
        out.put("rings", rings.size());
        return out;
    }
}
