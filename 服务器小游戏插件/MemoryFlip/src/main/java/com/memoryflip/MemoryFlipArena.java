package com.memoryflip;

import com.hub.region.ArenaRegion;
import com.hub.world.Worlds;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** 场地：等待点 + 每个玩家一面竖直翻牌墙（牌位/站位/要清理的方块）。 */
public final class MemoryFlipArena {

    public static final class Board {
        final Location stand;
        final List<Location> frames = new ArrayList<>();
        final Set<Location> blocks = new LinkedHashSet<>();

        Board(Location stand) {
            this.stand = stand;
        }

        /** 使用整面墙的法线。逐格找最近轴会把边角的牌旋转 90 度。 */
        BlockFace face() {
            double dx = stand.getX() - (frames.stream().mapToDouble(Location::getBlockX).average().orElseThrow() + .5);
            double dz = stand.getZ() - (frames.stream().mapToDouble(Location::getBlockZ).average().orElseThrow() + .5);
            if (Math.abs(dx) > Math.abs(dz)) return dx > 0 ? BlockFace.EAST : BlockFace.WEST;
            return dz > 0 ? BlockFace.SOUTH : BlockFace.NORTH;
        }
    }

    private final JavaPlugin plugin;
    /** 房间键（"main" = 没有房间时的老路径，数据仍在 config.yml）。 */
    private final String key;
    private Location lobby;
    private final List<Board> boards = new ArrayList<>();

    public MemoryFlipArena(JavaPlugin plugin) {
        this(plugin, "main");
    }

    public MemoryFlipArena(JavaPlugin plugin, String key) {
        this.plugin = plugin;
        this.key = key == null || key.isBlank() ? "main" : key;
    }

    public String key() {
        return key;
    }

    /** 每个房间一份翻板数据：main 沿用 config.yml，其它房间用 arena-&lt;房间键&gt;.yml。 */
    private org.bukkit.configuration.file.FileConfiguration file() {
        if ("main".equals(key)) {
            return plugin.getConfig();
        }
        java.io.File f = new java.io.File(plugin.getDataFolder(), "arena-" + key + ".yml");
        return org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(f);
    }

    public void load() {
        FileConfiguration cfg = file();
        read(cfg);
    }

    private void read(FileConfiguration cfg) {
        lobby = parse(cfg.getString("lobby", ""));
        boards.clear();
        ConfigurationSection sec = cfg.getConfigurationSection("boards");
        if (sec != null) {
            for (String key : sec.getKeys(false)) {
                ConfigurationSection b = sec.getConfigurationSection(key);
                if (b == null) {
                    continue;
                }
                Location stand = parse(b.getString("stand", ""));
                if (stand == null) {
                    continue;
                }
                Board board = new Board(stand);
                for (String raw : b.getStringList("frames")) {
                    Location loc = parse(raw);
                    if (loc != null) {
                        board.frames.add(loc);
                    }
                }
                for (String raw : b.getStringList("blocks")) {
                    Location loc = parse(raw);
                    if (loc != null) {
                        board.blocks.add(loc);
                    }
                }
                boards.add(board);
            }
        }
    }

    /** 只在当前房间上下文解析地图已建好的墙。地图没有预设翻板时才允许自动铺板。 */
    boolean loadLayout(ArenaRegion region, Location entry, int cells) {
        var config = plugin.getConfig();
        if (!config.isConfigurationSection("boards") || config.getConfigurationSection("boards").getKeys(false).isEmpty()) {
            return false;
        }
        read(config);
        boards.removeIf(board -> !region.contains(board.stand));
        lobby = entry;
        Set<Location> used = new LinkedHashSet<>();
        for (Board board : boards) {
            if (board.frames.size() != cells || board.frames.stream().anyMatch(loc ->
                    !region.contains(loc) || !used.add(loc.toBlockLocation()))
                    || board.blocks.stream().anyMatch(loc -> !region.contains(loc))) {
                boards.clear();
                throw new IllegalArgumentException("牌位数量错误、重复或翻牌墙超出登记范围");
            }
            BlockFace face = board.face();
            board.stand.setYaw(yawFacingWall(-face.getModX(), -face.getModZ()));
        }
        return !boards.isEmpty();
    }

    public void save() {
        java.io.File target = "main".equals(key) ? null
                : new java.io.File(plugin.getDataFolder(), "arena-" + key + ".yml");
        FileConfiguration cfg;
        if (target == null) {
            plugin.reloadConfig();
            cfg = plugin.getConfig();
        } else {
            cfg = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(target);
        }
        // R2：读不出来（场地未就绪）时**什么都不写**，绝不能把磁盘上已有的坐标擦成 ''
        if (lobby != null) {
            cfg.set("lobby", encode(lobby));
        }
        // ⚠ 只有读到棋盘时才重写 boards 段：读不出来就**别动它**（R2，否则一次开服就会清空）
        if (boards.isEmpty()) {
            flush(cfg, target);
            return;
        }
        cfg.set("boards", null);
        for (int i = 0; i < boards.size(); i++) {
            Board board = boards.get(i);
            String path = "boards." + i;
            cfg.set(path + ".stand", encode(board.stand));
            List<String> frames = new ArrayList<>();
            for (Location loc : board.frames) {
                frames.add(encode(loc));
            }
            cfg.set(path + ".frames", frames);
            List<String> blocks = new ArrayList<>();
            for (Location loc : board.blocks) {
                blocks.add(encode(loc));
            }
            cfg.set(path + ".blocks", blocks);
        }
        flush(cfg, target);
    }

    /** main → plugin.saveConfig()；房间 → 写自己的 arena-&lt;键&gt;.yml。 */
    private void flush(FileConfiguration cfg, java.io.File target) {
        if (target == null) {
            plugin.saveConfig();
            return;
        }
        try {
            cfg.save(target);
        } catch (java.io.IOException ex) {
            plugin.getLogger().warning("保存翻板数据失败（" + target.getName() + "）：" + ex.getMessage());
        }
    }

    public boolean isReady() {
        return lobby != null && !boards.isEmpty();
    }

    public String missing() {
        List<String> missing = new ArrayList<>();
        if (lobby == null) {
            missing.add("lobby");
        }
        if (boards.isEmpty()) {
            missing.add("boards（/memory build <人数>）");
        }
        return missing.isEmpty() ? "无" : String.join("、", missing);
    }

    public Location getLobby() {
        return  com.hub.room.RoomBinding.apply("memoryflip", lobby == null ? null : lobby.clone());
    }

    public void setLobby(Location lobby) {
        this.lobby = lobby == null ? null : lobby.clone();
    }

    public List<Board> getBoards() {
        return boards;
    }

    /**
     * 这个位置是不是翻牌场地的一部分（墙、地台、展示框所在的空位）。
     * 用于保护场地：展示框的支撑方块一旦被拆，展示框就会整块掉成掉落物。
     */
    public boolean isProtected(Location loc) {
        if (loc == null || loc.getWorld() == null) {
            return false;
        }
        Location key = new Location(loc.getWorld(), loc.getBlockX(), loc.getBlockY(), loc.getBlockZ());
        for (Board board : boards) {
            if (board.blocks.contains(key) || board.frames.contains(key)) {
                return true;
            }
        }
        return false;
    }

    /** 清掉旧场地：先删展示框，再把记录过的方块还原成空气。 */
    public void clear() {
        for (Board board : boards) {
            for (Location loc : board.frames) {
                for (ItemFrame frame : framesAt(loc)) {
                    frame.remove();
                }
            }
            for (Location loc : board.blocks) {
                Block block = loc.getBlock();
                if (!block.getType().isAir()) {
                    block.setType(Material.AIR, false);
                }
            }
        }
        boards.clear();
    }

    /**
     * 以玩家脚下为基准，向玩家面前 3 格处生成 count 面翻牌墙；
     * 每面墙 cols 宽、rows 高，前面铺一小块地台，站位在墙前 2 格。
     */
    public int build(Player player, int count, int rows, int cols, int spacing,
                     Material wall, Material floor) {
        return buildAt(player.getLocation(), count, rows, cols, spacing, wall, floor);
    }

    /**
     * 在**指定位置**建翻板（无玩家也能建：房间初始化 / 地图自动铺板用）。
     *
     * <p>为什么要有它：无客户端环境（脚本/面板）里没有"站在场地的 OP"，
     * 而记忆翻牌的房间必须有翻板才能开局。地图在 maps.yml 里已经声明了 `entry`，
     * 于是房间一建好就能按 entry 自动铺板（见 {@code MemoryFlipManager#autoBuildIfNeeded}）。
     */
    public int buildAt(Location base, int count, int rows, int cols, int spacing,
                       Material wall, Material floor) {
        return buildAt(base, count, rows, cols, spacing, wall, floor, null);
    }

    int buildAt(Location base, int count, int rows, int cols, int spacing,
                Material wall, Material floor, ArenaRegion region) {
        if (base == null) {
            return 0;
        }
        World world = base.getWorld();
        if (world == null || count < 4) {
            return 0;
        }
        int even = count - (count % 2);
        // 间距取偶数，保证一排墙的中心落在方块中心上，左右镜像一致
        if (spacing % 2 != 0) {
            spacing++;
        }
        int feetY = base.getBlockY();
        int floorY = feetY - 1;
        // 对称中心取玩家最近的一个方块角：偶数宽的墙心落在方块角上，四排墙才能同时
        // 在左右、前后、180° 旋转下严格镜像（取方块中心会出现半格错位）。
        int cx = (int) Math.floor(base.getX() + 0.5);
        int cz = (int) Math.floor(base.getZ() + 0.5);
        int half = cols / 2;

        // 四条边：北、东、南、西；f 从中心指向墙（也就是玩家面朝的方向）
        int[][] sides = {{0, -1}, {1, 0}, {0, 1}, {-1, 0}};
        int basePerRow = even / 4;
        int extraPair = even % 4 == 2 ? 1 : 0;
        int[] sizes = new int[4];
        for (int i = 0; i < 4; i++) {
            // 多出来的 2 面同时加到相对的两排（北/南），保持四排镜像对称
            sizes[i] = basePerRow + ((i == 0 || i == 2) ? extraPair : 0);
        }
        int maxRow = 0;
        for (int size : sizes) {
            maxRow = Math.max(maxRow, size);
        }
        double rowHalf = (maxRow - 1) / 2.0 * spacing + (cols - 1) / 2.0 + 2;
        int distance = (int) Math.max(8, Math.ceil(rowHalf + 4));

        // 四面墙及地台都在该盒内。地台上方还会清空三格，必须在第一笔写入前检查。
        if (region != null && (!region.contains(new Location(world, cx - distance, floorY, cz - distance))
                || !region.contains(new Location(world, cx + distance - 1, floorY + Math.max(3, rows),
                        cz + distance - 1)))) {
            plugin.getLogger().warning("翻牌墙和地台超出登记区域 " + region.arenaName() + "，已取消铺板");
            return 0;
        }
        clear();
        for (int side = 0; side < 4; side++) {
            int fx = sides[side][0];
            int fz = sides[side][1];
            // 切线始终取正方向（南北排沿 +X，东西排沿 +Z）：墙的方块永远覆盖
            // [w-half, w+half)，墙心和站位才落在同一个点上，四排才真正镜像。
            int tx = fx != 0 ? 0 : 1;
            int tz = fx != 0 ? 1 : 0;
            int n = sizes[side];
            // 墙所在的方块坐标：正方向要再退一格，反向一格厚墙才会和对面镜面对称
            int baseX = cx + fx * distance - (fx > 0 ? 1 : 0);
            int baseZ = cz + fz * distance - (fz > 0 ? 1 : 0);
            for (int i = 0; i < n; i++) {
                // (2i-(n-1)) 是奇/偶对称的整数序列，spacing 已保证为偶数 → off 为整数且关于 0 对称
                int off = (2 * i - (n - 1)) * spacing / 2;
                int wallX = baseX + tx * off;
                int wallZ = baseZ + tz * off;
                // 站位：沿墙的法线往场地中心退 1.5 格；沿排方向对准这面墙的几何中心
                double standX = fx != 0 ? wallX + (fx < 0 ? 2.5 : -1.5) : wallX;
                double standZ = fz != 0 ? wallZ + (fz < 0 ? 2.5 : -1.5) : wallZ;
                Board board = new Board(new Location(world, standX, feetY, standZ));
                board.stand.setYaw(yawFacingWall(fx, fz));
                for (int row = 0; row < rows; row++) {
                    for (int col = 0; col < cols; col++) {
                        int cOff = col - half;
                        int x = wallX + tx * cOff;
                        int z = wallZ + tz * cOff;
                        int y = feetY + row;
                        Block wallBlock = world.getBlockAt(x, y, z);
                        wallBlock.setType(wall, false);
                        board.blocks.add(wallBlock.getLocation());
                        Block frameBlock = world.getBlockAt(x - fx, y, z - fz);
                        if (!frameBlock.getType().isAir()) {
                            frameBlock.setType(Material.AIR, false);
                        }
                        Location frameLoc = frameBlock.getLocation();
                        board.frames.add(frameLoc);
                        ItemFrame frame = world.spawn(frameLoc.clone().add(0.5, 0.5, 0.5), ItemFrame.class);
                        frame.setFacingDirection(frameFace(fx, fz));
                        frame.setFixed(true);
                        frame.setInvulnerable(true);
                        frame.setItemDropChance(0f);
                        frame.setItem(new org.bukkit.inventory.ItemStack(Material.AIR));
                    }
                }
                // 地台：朝中心方向铺 4 格深
                for (int depth = 0; depth <= 4; depth++) {
                    for (int col = -half - 1; col <= cols - half; col++) {
                        int x = wallX + tx * col - fx * depth;
                        int z = wallZ + tz * col - fz * depth;
                        Block floorBlock = world.getBlockAt(x, floorY, z);
                        floorBlock.setType(floor, false);
                        board.blocks.add(floorBlock.getLocation());
                        if (depth == 0) {
                            continue;
                        }
                        for (int up = 1; up <= 3; up++) {
                            Block above = world.getBlockAt(x, floorY + up, z);
                            if (!above.getType().isAir()) {
                                above.setType(Material.AIR, false);
                            }
                        }
                    }
                }
                boards.add(board);
            }
        }
        return boards.size();
    }

    private static float yawFacingWall(int fx, int fz) {
        return (float) Math.toDegrees(Math.atan2(-fx, fz));
    }

    private static BlockFace frameFace(int fx, int fz) {
        if (fz > 0) {
            return BlockFace.NORTH;
        }
        if (fz < 0) {
            return BlockFace.SOUTH;
        }
        if (fx > 0) {
            return BlockFace.WEST;
        }
        return BlockFace.EAST;
    }

    /** 按方块坐标找到展示框实体（可能没有）。 */
    public List<ItemFrame> framesAt(Location blockLoc) {
        List<ItemFrame> out = new ArrayList<>();
        World world = blockLoc.getWorld();
        if (world == null) {
            return out;
        }
        Location center = blockLoc.clone().add(0.5, 0.5, 0.5);
        for (Entity entity : world.getNearbyEntities(center, 0.6, 0.6, 0.6)) {
            if (entity instanceof ItemFrame frame && !frame.isDead()) {
                out.add(frame);
            }
        }
        return out;
    }

    private static String encode(Location loc) {
        if (loc == null || loc.getWorld() == null) {
            return "";
        }
        return String.format(Locale.ROOT, "%s,%.2f,%.2f,%.2f",
                com.hub.world.Worlds.tokenOf(loc.getWorld()), loc.getX(), loc.getY(), loc.getZ());
    }

    private static Location parse(String raw) {
        return Worlds.parseWithResolver(raw, Worlds::resolve);
    }
}
