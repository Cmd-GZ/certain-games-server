package com.deathswap.map;

import com.deathswap.DeathSwapPlugin;
import com.deathswap.map.StagedEditor.Edit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.PointedDripstone;
import org.bukkit.entity.EntityType;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

/**
 * 程序化浮空岛生成器。
 *
 * <p>每座岛按一个群系主题生成：地表、植被、危险方块、地下矿脉、洞穴、岩浆、滴水石、
 * 刷怪笼与外围隐形屏障墙。生成结果先落到 {@link Edit} 列表，再由 {@link StagedEditor}
 * 分帧写入世界，避免卡服。
 */
public final class IslandGenerator {

    /** 需要事后设置刷怪类型的刷怪笼。 */
    public record SpawnerSpec(int x, int y, int z, EntityType type) {
    }

    /** 树叶统一用永久状态，防止离原木远了被原版落叶机制清掉。 */
    private static final java.util.Map<Material, BlockData> PERSISTENT_LEAVES =
            new java.util.EnumMap<>(Material.class);

    private final DeathSwapPlugin plugin;
    private final int radius;    private final int radiusPerMember;
    private final int radiusMax;
    private final int ringRadius;
    private final int surfaceY;
    private final int depth;
    private final int barrierTop;
    private final int spawnerCount;
    private final int woodMin;
    private final int woodMax;
    private final int woodPerMember;
    private final int woodPerPlayer;
    private final double woodForestMultiplier;

    public IslandGenerator(DeathSwapPlugin plugin) {
        this.plugin = plugin;
        this.radius = Math.max(12, plugin.getConfig().getInt("map.island-radius", 20));
        this.radiusPerMember = Math.max(0, plugin.getConfig().getInt("map.island-radius-per-member", 4));
        this.radiusMax = Math.max(radius, plugin.getConfig().getInt("map.island-radius-max", 48));
        this.ringRadius = Math.max(radius * 3, plugin.getConfig().getInt("map.ring-radius", 160));
        this.surfaceY = plugin.getConfig().getInt("map.surface-y", 96);
        this.depth = Math.max(20, plugin.getConfig().getInt("map.depth", 48));
        this.barrierTop = plugin.getConfig().getInt("map.barrier-top-y", 320);
        this.spawnerCount = Math.max(0, plugin.getConfig().getInt("map.mob-spawner-count", 2));
        this.woodMin = Math.max(1, plugin.getConfig().getInt("wood.min", 4));
        this.woodMax = Math.max(woodMin, plugin.getConfig().getInt("wood.max", 8));
        this.woodPerMember = Math.max(0, plugin.getConfig().getInt("wood.per-member", 2));
        this.woodPerPlayer = Math.max(0, plugin.getConfig().getInt("wood.per-player", 1));
        this.woodForestMultiplier = Math.max(1.0, plugin.getConfig().getDouble("wood.forest-multiplier", 2.0));
    }

    public int ringRadius() {
        return ringRadius;
    }

    /**
     * 在房间区域内规划岛屿位置（圆环分布）、主题、大小与木头数量。
     *
     * @param membersPerIsland 每座岛对应的人数（单人模式每人 1；团队模式按该队人数）
     * @param globalPlayers    本局总人数（用于全局木头加成）
     */
    public List<Island> plan(World world, int regionId, List<Integer> membersPerIsland,
                             int globalPlayers, int centerX, int centerZ) {
        int islandCount = Math.max(2, membersPerIsland.size());
        Random rnd = new Random(regionId * 31L + 13L);
        List<IslandTheme> pool = new ArrayList<>(Arrays.asList(IslandTheme.values()));
        Collections.shuffle(pool, rnd);

        int[] radii = new int[islandCount];
        int maxRadius = radius;
        for (int i = 0; i < islandCount; i++) {
            int members = i < membersPerIsland.size() ? Math.max(1, membersPerIsland.get(i)) : 1;
            int r = Math.min(radiusMax, radius + (members - 1) * radiusPerMember);
            radii[i] = r;
            maxRadius = Math.max(maxRadius, r);
        }
        double neededSpacing = (maxRadius + 2) * 2.0 + 8.0;
        int effectiveRing = (int) Math.max(ringRadius,
                Math.ceil(neededSpacing * islandCount / (2 * Math.PI) * 1.15));

        List<Island> islands = new ArrayList<>(islandCount);
        for (int i = 0; i < islandCount; i++) {
            double angle = (2 * Math.PI * i) / islandCount - Math.PI / 2.0;
            int cx = centerX + (int) Math.round(Math.cos(angle) * effectiveRing);
            int cz = centerZ + (int) Math.round(Math.sin(angle) * effectiveRing);
            IslandTheme theme = pool.get(i % pool.size());
            int members = i < membersPerIsland.size() ? Math.max(1, membersPerIsland.get(i)) : 1;
            int wood = woodMin + rnd.nextInt(woodMax - woodMin + 1)
                    + (members - 1) * woodPerMember
                    + Math.max(0, globalPlayers - 1) * woodPerPlayer;
            if (theme == IslandTheme.FOREST) {
                wood = (int) Math.round(wood * woodForestMultiplier);
            }
            wood = Math.max(1, Math.min(120, wood));
            islands.add(new Island(world, i, cx, cz, surfaceY, radii[i], wood, theme,
                    regionId * 131L + i * 17L));
        }
        return islands;
    }

    /** 方块写完之后再设置群系（此时区块已加载，保证生效）。 */
    public void applyBiome(Island island) {
        World world = island.world();
        int off = island.radius() + 2;
        for (int dx = -off; dx <= off; dx++) {
            for (int dz = -off; dz <= off; dz++) {
                if (dx * dx + dz * dz > off * off) {
                    continue;
                }
                world.setBiome(island.centerX() + dx, island.centerZ() + dz, island.theme().biome());
            }
        }
    }

    /**
     * 选一个安全出生点：不能是坑洞/洞穴里，头顶要有空间；并清出站脚的三格空间。
     * 钟乳洞主题的地表天坑就在岛中心，所以必须生成完方块后再修正。
     */
    public void finalizeSpawn(Island island) {
        World world = island.world();
        int r = island.radius();
        Location best = null;
        for (int ring = 0; ring <= r - 4 && best == null; ring++) {
            for (int dx = -ring; dx <= ring && best == null; dx++) {
                for (int dz = -ring; dz <= ring && best == null; dz++) {
                    if (ring > 0 && Math.max(Math.abs(dx), Math.abs(dz)) != ring) {
                        continue;
                    }
                    if (dx * dx + dz * dz > (r - 4) * (r - 4)) {
                        continue;
                    }
                    int x = island.centerX() + dx;
                    int z = island.centerZ() + dz;
                    int y = world.getHighestBlockYAt(x, z);
                    if (y < island.surfaceY() - 4) {
                        continue; // 坑洞/洞穴
                    }
                    Material ground = world.getBlockAt(x, y, z).getType();
                    if (ground.isAir() || !ground.isSolid() || ground == Material.LAVA
                            || ground == Material.WATER || ground == Material.BARRIER
                            || ground == Material.POWDER_SNOW || ground == Material.CACTUS
                            || ground == Material.MAGMA_BLOCK || ground == Material.SWEET_BERRY_BUSH
                            || ground == Material.WITHER_ROSE || ground == Material.FIRE
                            || ground == Material.SOUL_FIRE || ground == Material.POINTED_DRIPSTONE
                            || ground == Material.CAMPFIRE) {
                        continue;
                    }
                    var above1 = world.getBlockAt(x, y + 1, z);
                    var above2 = world.getBlockAt(x, y + 2, z);
                    if (!above1.isPassable() || !above2.isPassable()
                            || above1.isLiquid() || above2.isLiquid()
                            || above1.getType() == Material.FIRE || above1.getType() == Material.SOUL_FIRE) {
                        continue; // 树干/树叶/水/火挡头
                    }
                    best = new Location(world, x + 0.5, y + 1.0, z + 0.5, 0f, 0f);
                }
            }
        }
        if (best == null) {
            best = new Location(world, island.centerX() + 0.5, island.surfaceY() + 1.0,
                    island.centerZ() + 0.5, 0f, 0f);
        }
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                for (int dy = 1; dy <= 3; dy++) {
                    var block = world.getBlockAt(best.getBlockX() + dx, best.getBlockY() + dy,
                            best.getBlockZ() + dz);
                    if (block.getType() != Material.BARRIER && !block.getType().isAir()) {
                        block.setType(Material.AIR, false);
                    }
                }
            }
        }
        island.setSpawn(best);
    }

    /** 生成一座岛的全部方块修改。 */
    public void build(Island island, List<Edit> edits, List<SpawnerSpec> spawners) {
        Random rnd = new Random(island.seed());
        World world = island.world();
        int cx = island.centerX();
        int cz = island.centerZ();
        int r = island.radius();
        int top = island.surfaceY();
        int bottom = top - depth;
        int off = r + 2;
        int size = r * 2 + 5;
        int[][] heights = new int[size][size];
        for (int[] row : heights) {
            Arrays.fill(row, -1);
        }

        // 1. 地形柱
        for (int dx = -off; dx <= off; dx++) {
            for (int dz = -off; dz <= off; dz++) {
                double dist = Math.hypot(dx, dz);
                double edge = r - 1 + noise(dx, dz, island.seed()) * 2.0;
                if (dist > edge) {
                    continue;
                }
                int h = top + (int) Math.round(noise(dx + 31, dz - 17, island.seed() * 3 + 11) * 1.5);
                heights[dx + off][dz + off] = h;
                for (int y = bottom; y <= h; y++) {
                    edits.add(new Edit(cx + dx, y, cz + dz, columnMaterial(island.theme(), y, h, bottom, rnd)));
                }
            }
        }

        // 3. 矿脉（在地形之后、洞穴之前，洞穴会把部分矿脉挖穿）
        ores(edits, island, rnd, bottom, top);

        // 4. 洞穴、岩浆、滴水石
        carveCaves(edits, island, rnd, heights, off, bottom, top);

        // 5. 地表水体/岩浆池
        List<int[]> ponds = new ArrayList<>();
        surfacePonds(edits, island, rnd, heights, off, ponds);

        // 6. 树木与植被
        decorateSurface(edits, island, rnd, heights, off, ponds);

        // 7. 地下刷怪笼
        placeSpawners(edits, island, rnd, spawners, bottom, top);

        // 8. 外围隐形屏障墙（岛底下方 12 格一直到顶部）
        barrier(edits, island, bottom);
    }

    // ---------- 地形 ----------

    private Material columnMaterial(IslandTheme theme, int y, int h, int bottom, Random rnd) {
        if (y == h) {
            return topMaterial(theme, rnd);
        }
        if (y >= h - 3) {
            return subMaterial(theme, rnd);
        }
        if (theme == IslandTheme.BADLANDS && y >= bottom + depth * 0.2) {
            return terracottaBand(y);
        }
        if (y < bottom + depth * 0.45) {
            return rnd.nextDouble() < 0.7 ? Material.DEEPSLATE : Material.STONE;
        }
        return Material.STONE;
    }

    private Material topMaterial(IslandTheme theme, Random rnd) {
        switch (theme) {
            case NETHER:
                return Material.NETHERRACK;
            case SNOWY:
                return rnd.nextInt(4) == 0 ? Material.SNOW_BLOCK : Material.GRASS_BLOCK;
            case DESERT:
                return Material.SAND;
            case JUNGLE:
                return Material.GRASS_BLOCK;
            case DRIPSTONE:
                return rnd.nextInt(3) == 0 ? Material.GRAVEL : Material.DRIPSTONE_BLOCK;
            case MUSHROOM:
                return Material.MYCELIUM;
            case CHERRY:
                return Material.GRASS_BLOCK;
            case BADLANDS:
                return rnd.nextBoolean() ? Material.RED_SAND : Material.ORANGE_TERRACOTTA;
            case END:
            default:
                return Material.END_STONE;
        }
    }

    private Material subMaterial(IslandTheme theme, Random rnd) {
        switch (theme) {
            case NETHER:
                return Material.NETHERRACK;
            case DESERT:
                return Material.SANDSTONE;
            case DRIPSTONE:
                return rnd.nextBoolean() ? Material.STONE : Material.GRAVEL;
            case BADLANDS:
                return terracottaBand(rnd.nextInt(40));
            case END:
                return Material.END_STONE;
            default:
                return Material.DIRT;
        }
    }

    private Material terracottaBand(int y) {
        Material[] bands = {
                Material.ORANGE_TERRACOTTA, Material.RED_TERRACOTTA, Material.YELLOW_TERRACOTTA,
                Material.BROWN_TERRACOTTA, Material.WHITE_TERRACOTTA, Material.LIGHT_GRAY_TERRACOTTA
        };
        return bands[Math.floorMod(y / 2, bands.length)];
    }

    // ---------- 矿脉 ----------

    private void ores(List<Edit> edits, Island island, Random rnd, int bottom, int top) {
        vein(edits, island, rnd, bottom + 4, top - 6, Material.COAL_ORE, 40);
        vein(edits, island, rnd, bottom + 4, top - 6, Material.IRON_ORE, 36);
        vein(edits, island, rnd, bottom + 6, top - 6, Material.COPPER_ORE, 30);
        vein(edits, island, rnd, bottom + 8, top - 8, Material.GOLD_ORE, 18);
        vein(edits, island, rnd, bottom + 8, top - 8, Material.REDSTONE_ORE, 20);
        vein(edits, island, rnd, bottom + 10, top - 10, Material.LAPIS_ORE, 10);
        vein(edits, island, rnd, bottom + 12, top - 12, Material.DIAMOND_ORE, 8);
        vein(edits, island, rnd, bottom + 12, top - 12, Material.EMERALD_ORE, 4);

        switch (island.theme()) {
            case NETHER:
                vein(edits, island, rnd, bottom + 4, top - 4, Material.NETHER_QUARTZ_ORE, 30);
                vein(edits, island, rnd, bottom + 4, top - 4, Material.NETHER_GOLD_ORE, 20);
                vein(edits, island, rnd, bottom + 10, top - 16, Material.ANCIENT_DEBRIS, 4);
                break;
            case BADLANDS:
                vein(edits, island, rnd, bottom + 6, top - 8, Material.GOLD_ORE, 20);
                break;
            case SNOWY:
                vein(edits, island, rnd, bottom + 10, top - 12, Material.EMERALD_ORE, 6);
                break;
            case DRIPSTONE:
                vein(edits, island, rnd, bottom + 4, top - 6, Material.IRON_ORE, 10);
                vein(edits, island, rnd, bottom + 4, top - 6, Material.COPPER_ORE, 10);
                amethystGeode(edits, island, rnd, bottom, top);
                break;
            case CHERRY:
                vein(edits, island, rnd, bottom + 10, top - 12, Material.EMERALD_ORE, 5);
                amethystGeode(edits, island, rnd, bottom, top);
                break;
            default:
                break;
        }
    }

    private void vein(List<Edit> edits, Island island, Random rnd, int minY, int maxY,
                      Material ore, int count) {
        if (maxY <= minY) {
            return;
        }
        for (int n = 0; n < count; n++) {
            double angle = rnd.nextDouble() * Math.PI * 2;
            double dist = Math.sqrt(rnd.nextDouble()) * island.radius() * 0.8;
            int cx = island.centerX() + (int) Math.round(Math.cos(angle) * dist);
            int cz = island.centerZ() + (int) Math.round(Math.sin(angle) * dist);
            int cy = minY + rnd.nextInt(maxY - minY + 1);
            int blocks = 2 + rnd.nextInt(4);
            for (int k = 0; k < blocks; k++) {
                edits.add(new Edit(cx + rnd.nextInt(3) - 1, cy + rnd.nextInt(3) - 1,
                        cz + rnd.nextInt(3) - 1, ore));
            }
        }
    }

    private void amethystGeode(List<Edit> edits, Island island, Random rnd, int bottom, int top) {
        double angle = rnd.nextDouble() * Math.PI * 2;
        double dist = rnd.nextDouble() * island.radius() * 0.5;
        int cx = island.centerX() + (int) Math.round(Math.cos(angle) * dist);
        int cz = island.centerZ() + (int) Math.round(Math.sin(angle) * dist);
        int cy = bottom + 10 + rnd.nextInt(Math.max(1, top - bottom - 24));
        int gr = 3 + rnd.nextInt(2);
        for (int dx = -gr; dx <= gr; dx++) {
            for (int dy = -gr; dy <= gr; dy++) {
                for (int dz = -gr; dz <= gr; dz++) {
                    double d = Math.sqrt(dx * dx + dy * dy + dz * dz);
                    if (d > gr) {
                        continue;
                    }
                    Material material;
                    if (d > gr - 0.8) {
                        material = rnd.nextBoolean() ? Material.SMOOTH_BASALT : Material.CALCITE;
                    } else if (d > gr - 1.8) {
                        material = Material.AMETHYST_BLOCK;
                    } else {
                        material = Material.AIR;
                        if (d > gr - 2.6 && rnd.nextInt(4) == 0) {
                            material = rnd.nextBoolean() ? Material.BUDDING_AMETHYST : Material.AMETHYST_CLUSTER;
                        }
                    }
                    edits.add(new Edit(cx + dx, cy + dy, cz + dz, material));
                }
            }
        }
    }

    // ---------- 洞穴 ----------

    private void carveCaves(List<Edit> edits, Island island, Random rnd, int[][] heights,
                            int off, int bottom, int top) {
        int caves = 4 + rnd.nextInt(4);
        for (int c = 0; c < caves; c++) {
            double angle = rnd.nextDouble() * Math.PI * 2;
            double dist = rnd.nextDouble() * island.radius() * 0.65;
            int cx = island.centerX() + (int) Math.round(Math.cos(angle) * dist);
            int cz = island.centerZ() + (int) Math.round(Math.sin(angle) * dist);
            int available = Math.max(1, top - bottom - 20);
            int cy = bottom + 10 + rnd.nextInt(available);
            int rx = 3 + rnd.nextInt(4);
            int ry = 2 + rnd.nextInt(2);
            int rz = 3 + rnd.nextInt(4);
            for (int dx = -rx; dx <= rx; dx++) {
                for (int dy = -ry; dy <= ry; dy++) {
                    for (int dz = -rz; dz <= rz; dz++) {
                        double d = (double) (dx * dx) / (rx * rx)
                                + (double) (dy * dy) / (ry * ry)
                                + (double) (dz * dz) / (rz * rz);
                        if (d > 1.0) {
                            continue;
                        }
                        int y = cy + dy;
                        if (y >= top - 3 || y <= bottom) {
                            continue;
                        }
                        edits.add(new Edit(cx + dx, y, cz + dz, Material.AIR));
                    }
                }
            }
            // 洞底零散的单格岩浆：用石头围成 1×1 小坑，避免流成岩浆湖
            int lavaSpots = 2 + rnd.nextInt(4);
            List<int[]> placedLava = new ArrayList<>();
            for (int l = 0; l < lavaSpots; l++) {
                int lx = cx + rnd.nextInt(rx * 2 + 1) - rx;
                int lz = cz + rnd.nextInt(rz * 2 + 1) - rz;
                int ly = cy - ry + 1 + rnd.nextInt(Math.max(1, ry * 2 - 1));
                if (ly <= bottom + 2 || ly >= top - 6) {
                    continue;
                }
                double ld = (double) ((lx - cx) * (lx - cx)) / (rx * rx)
                        + (double) ((ly - cy) * (ly - cy)) / (ry * ry)
                        + (double) ((lz - cz) * (lz - cz)) / (rz * rz);
                if (ld > 0.75) {
                    continue;
                }
                boolean tooClose = false;
                for (int[] placed : placedLava) {
                    if (Math.max(Math.abs(placed[0] - lx), Math.abs(placed[2] - lz)) < 3
                            && Math.abs(placed[1] - ly) < 3) {
                        tooClose = true;
                        break;
                    }
                }
                if (tooClose) {
                    continue;
                }
                placedLava.add(new int[]{lx, ly, lz});
                for (int ox = -1; ox <= 1; ox++) {
                    for (int oz = -1; oz <= 1; oz++) {
                        if (ox == 0 && oz == 0) {
                            continue;
                        }
                        edits.add(new Edit(lx + ox, ly, lz + oz, Material.STONE));
                        edits.add(new Edit(lx + ox, ly - 1, lz + oz, Material.STONE));
                    }
                }
                edits.add(new Edit(lx, ly - 1, lz, Material.STONE));
                edits.add(new Edit(lx, ly, lz, Material.LAVA));
                edits.add(new Edit(lx, ly + 1, lz, Material.AIR));
            }
            // 洞穴里的滴水石/发光石
            int features = island.theme() == IslandTheme.DRIPSTONE ? 18 : 8;
            for (int f = 0; f < features; f++) {
                int fx = cx + rnd.nextInt(rx * 2 + 1) - rx;
                int fz = cz + rnd.nextInt(rz * 2 + 1) - rz;
                int ceiling = cy + ry - 1;
                int floor = cy - ry + 1;
                if (island.theme() == IslandTheme.NETHER && rnd.nextInt(3) == 0) {
                    edits.add(new Edit(fx, ceiling, fz, Material.GLOWSTONE));
                } else if (rnd.nextBoolean()) {
                    edits.add(new Edit(fx, ceiling, fz, pointedDown()));
                } else {
                    edits.add(new Edit(fx, floor, fz, pointedUp()));
                }
            }
        }

        // 表层下方的钟乳石洞穴：从地表往下开一个天坑（露天钟乳洞穴主题）
        if (island.theme() == IslandTheme.DRIPSTONE) {
            int craterR = 4 + rnd.nextInt(3);
            // 天坑偏离岛中心，避免把出生点挖进洞里
            double ca = rnd.nextDouble() * Math.PI * 2;
            int cdist = island.radius() / 2 + rnd.nextInt(3);
            int cx = island.centerX() + (int) Math.round(Math.cos(ca) * cdist);
            int cz = island.centerZ() + (int) Math.round(Math.sin(ca) * cdist);
            int relX = cx - island.centerX();
            int relZ = cz - island.centerZ();
            for (int dx = -craterR; dx <= craterR; dx++) {
                for (int dz = -craterR; dz <= craterR; dz++) {
                    if (dx * dx + dz * dz > craterR * craterR) {
                        continue;
                    }
                    int hx = relX + dx + off;
                    int hz = relZ + dz + off;
                    if (hx < 0 || hz < 0 || hx >= heights.length || hz >= heights.length) {
                        continue;
                    }
                    int h = heights[hx][hz];
                    if (h < 0) {
                        continue;
                    }
                    int depthBelow = 5 + rnd.nextInt(6);
                    for (int y = h; y > h - depthBelow; y--) {
                        edits.add(new Edit(cx + dx, y, cz + dz, Material.AIR));
                    }
                    edits.add(new Edit(cx + dx, h - depthBelow, cz + dz, pointedUp()));
                }
            }
        }
    }

    private BlockData pointedDown() {
        BlockData data = Material.POINTED_DRIPSTONE.createBlockData();
        if (data instanceof PointedDripstone dripstone) {
            dripstone.setVerticalDirection(BlockFace.DOWN);
            dripstone.setThickness(PointedDripstone.Thickness.TIP);
        }
        return data;
    }

    private BlockData pointedUp() {
        BlockData data = Material.POINTED_DRIPSTONE.createBlockData();
        if (data instanceof PointedDripstone dripstone) {
            dripstone.setVerticalDirection(BlockFace.UP);
            dripstone.setThickness(PointedDripstone.Thickness.TIP);
        }
        return data;
    }

    // ---------- 地表 ----------

    private void surfacePonds(List<Edit> edits, Island island, Random rnd, int[][] heights,
                              int off, List<int[]> ponds) {
        // 地表不再生成岩浆（地狱岛也不生成岩浆池）；其他主题只生成水池
        if (island.theme() == IslandTheme.NETHER) {
            return;
        }
        int count = 1 + rnd.nextInt(2);
        for (int p = 0; p < count; p++) {
            double angle = rnd.nextDouble() * Math.PI * 2;
            double dist = rnd.nextDouble() * island.radius() * 0.5;
            int px = island.centerX() + (int) Math.round(Math.cos(angle) * dist);
            int pz = island.centerZ() + (int) Math.round(Math.sin(angle) * dist);
            int pondR = 2 + rnd.nextInt(3);
            ponds.add(new int[]{px, pz, pondR});
            for (int dx = -pondR - 2; dx <= pondR + 2; dx++) {
                for (int dz = -pondR - 2; dz <= pondR + 2; dz++) {
                    int hx = dx + (px - island.centerX()) + off;
                    int hz = dz + (pz - island.centerZ()) + off;
                    if (hx < 0 || hz < 0 || hx >= heights.length || hz >= heights.length) {
                        continue;
                    }
                    int h = heights[hx][hz];
                    if (h < 0) {
                        continue;
                    }
                    double d = Math.hypot(dx, dz);
                    if (d <= pondR) {
                        edits.add(new Edit(px + dx, h, pz + dz, Material.WATER));
                        edits.add(new Edit(px + dx, h - 1, pz + dz, Material.WATER));
                        edits.add(new Edit(px + dx, h + 1, pz + dz, Material.AIR));
                        edits.add(new Edit(px + dx, h + 2, pz + dz, Material.AIR));
                    } else if (d <= pondR + 1.5) {
                        edits.add(new Edit(px + dx, h, pz + dz,
                                island.theme() == IslandTheme.DESERT ? Material.SAND : Material.GRAVEL));
                    }
                }
            }
        }
    }

    private void decorateSurface(List<Edit> edits, Island island, Random rnd, int[][] heights,
                                 int off, List<int[]> ponds) {
        IslandTheme theme = island.theme();
        int cx = island.centerX();
        int cz = island.centerZ();
        int r = island.radius();

        // 木头：数量由 Island.woodCount() 决定（按岛上人数、全局人数、森林倍率计算）
        int totalWood = Math.max(1, island.woodCount());
        boolean treeTheme = switch (theme) {
            case NETHER, SNOWY, JUNGLE, CHERRY, FOREST -> true;
            default -> false;
        };
        int trees = treeTheme ? Math.min(60, totalWood) : 0;
        int fallen = treeTheme ? Math.max(1, totalWood / 8) : Math.min(80, totalWood);
        int placedTrees = 0;
        for (int t = 0; t < trees * 2 && placedTrees < trees; t++) {
            int dx = rnd.nextInt(r * 2 - 8) - (r - 4);
            int dz = rnd.nextInt(r * 2 - 8) - (r - 4);
            if (dx * dx + dz * dz > (r - 5) * (r - 5) || inPond(ponds, cx + dx, cz + dz)) {
                continue;
            }
            int h = heights[dx + off][dz + off];
            if (h < 0) {
                continue;
            }
            tree(edits, cx + dx, h + 1, cz + dz, theme, rnd);
            placedTrees++;
        }
        int placedLogs = 0;
        for (int f = 0; f < fallen * 2 && placedLogs < fallen; f++) {
            int dx = rnd.nextInt(r * 2 - 10) - (r - 5);
            int dz = rnd.nextInt(r * 2 - 10) - (r - 5);
            if (dx * dx + dz * dz > (r - 6) * (r - 6) || inPond(ponds, cx + dx, cz + dz)) {
                continue;
            }
            int h = heights[dx + off][dz + off];
            if (h < 0) {
                continue;
            }
            fallenLog(edits, cx + dx, h + 1, cz + dz, theme, rnd);
            placedLogs++;
        }

        // 仙人掌
        if (theme == IslandTheme.DESERT || theme == IslandTheme.BADLANDS) {
            for (int c = 0; c < 6; c++) {
                int dx = rnd.nextInt(r * 2 - 8) - (r - 4);
                int dz = rnd.nextInt(r * 2 - 8) - (r - 4);
                if (dx * dx + dz * dz > (r - 5) * (r - 5) || inPond(ponds, cx + dx, cz + dz)) {
                    continue;
                }
                int h = heights[dx + off][dz + off];
                if (h < 0) {
                    continue;
                }
                int tall = 1 + rnd.nextInt(3);
                for (int y = 1; y <= tall; y++) {
                    edits.add(new Edit(cx + dx, h + y, cz + dz, Material.CACTUS));
                }
            }
        }

        // 随机植被
        int flora = 45 + rnd.nextInt(25);
        for (int f = 0; f < flora; f++) {
            int dx = rnd.nextInt(r * 2) - r + 1;
            int dz = rnd.nextInt(r * 2) - r + 1;
            if (dx * dx + dz * dz > (r - 2) * (r - 2) || inPond(ponds, cx + dx, cz + dz)) {
                continue;
            }
            int h = heights[dx + off][dz + off];
            if (h < 0) {
                continue;
            }
            Material material = floraFor(theme, rnd);
            if (material != null) {
                BlockData data = material.name().endsWith("_LEAVES")
                        ? leaves(material) : material.createBlockData();
                edits.add(new Edit(cx + dx, h + 1, cz + dz, data));
            }
        }

        // 主题专属装饰
        switch (theme) {
            case NETHER:
                netherDecor(edits, island, rnd, heights, off, ponds);
                break;
            case SNOWY:
                for (int s = 0; s < 80; s++) {
                    int dx = rnd.nextInt(r * 2) - r + 1;
                    int dz = rnd.nextInt(r * 2) - r + 1;
                    if (dx * dx + dz * dz > (r - 1) * (r - 1) || inPond(ponds, cx + dx, cz + dz)) {
                        continue;
                    }
                    int h = heights[dx + off][dz + off];
                    if (h >= 0) {
                        edits.add(new Edit(cx + dx, h + 1, cz + dz, Material.SNOW));
                    }
                }
                for (int p = 0; p < 3; p++) {
                    int dx = rnd.nextInt(r * 2 - 8) - (r - 4);
                    int dz = rnd.nextInt(r * 2 - 8) - (r - 4);
                    int h = (dx + off >= 0 && dz + off >= 0 && dx + off < heights.length && dz + off < heights.length)
                            ? heights[dx + off][dz + off] : -1;
                    if (h < 0) {
                        continue;
                    }
                    for (int ax = -2; ax <= 2; ax++) {
                        for (int az = -2; az <= 2; az++) {
                            if (ax * ax + az * az <= 4) {
                                edits.add(new Edit(cx + dx + ax, h + 1, cz + dz + az, Material.POWDER_SNOW));
                            }
                        }
                    }
                }
                break;
            case CHERRY:
                for (int s = 0; s < 40; s++) {
                    int dx = rnd.nextInt(r * 2) - r + 1;
                    int dz = rnd.nextInt(r * 2) - r + 1;
                    if (dx * dx + dz * dz > (r - 1) * (r - 1) || inPond(ponds, cx + dx, cz + dz)) {
                        continue;
                    }
                    int h = heights[dx + off][dz + off];
                    if (h >= 0) {
                        edits.add(new Edit(cx + dx, h + 1, cz + dz,
                                rnd.nextBoolean() ? Material.PINK_PETALS : Material.SHORT_GRASS));
                    }
                }
                break;
            case MUSHROOM:
                for (int s = 0; s < 10; s++) {
                    int dx = rnd.nextInt(r * 2 - 10) - (r - 5);
                    int dz = rnd.nextInt(r * 2 - 10) - (r - 5);
                    if (dx * dx + dz * dz > (r - 6) * (r - 6) || inPond(ponds, cx + dx, cz + dz)) {
                        continue;
                    }
                    int h = heights[dx + off][dz + off];
                    if (h < 0) {
                        continue;
                    }
                    hugeMushroom(edits, cx + dx, h + 1, cz + dz, rnd);
                }
                break;
            case DRIPSTONE:
                for (int s = 0; s < 25; s++) {
                    int dx = rnd.nextInt(r * 2) - r + 1;
                    int dz = rnd.nextInt(r * 2) - r + 1;
                    if (dx * dx + dz * dz > (r - 2) * (r - 2)) {
                        continue;
                    }
                    int h = heights[dx + off][dz + off];
                    if (h >= 0) {
                        edits.add(new Edit(cx + dx, h + 1, cz + dz,
                                rnd.nextBoolean() ? Material.DRIPSTONE_BLOCK : Material.POINTED_DRIPSTONE));
                    }
                }
                break;
            case BADLANDS:
                for (int s = 0; s < 8; s++) {
                    int dx = rnd.nextInt(r * 2 - 10) - (r - 5);
                    int dz = rnd.nextInt(r * 2 - 10) - (r - 5);
                    if (dx * dx + dz * dz > (r - 6) * (r - 6) || inPond(ponds, cx + dx, cz + dz)) {
                        continue;
                    }
                    int h = heights[dx + off][dz + off];
                    if (h < 0) {
                        continue;
                    }
                    int height = 4 + rnd.nextInt(7);
                    for (int y = 1; y <= height; y++) {
                        edits.add(new Edit(cx + dx, h + y, cz + dz, terracottaBand(y + h)));
                    }
                }
                break;
            case END:
                for (int s = 0; s < 8; s++) {
                    int dx = rnd.nextInt(r * 2 - 10) - (r - 5);
                    int dz = rnd.nextInt(r * 2 - 10) - (r - 5);
                    if (dx * dx + dz * dz > (r - 6) * (r - 6)) {
                        continue;
                    }
                    int h = heights[dx + off][dz + off];
                    if (h < 0) {
                        continue;
                    }
                    int height = 3 + rnd.nextInt(4);
                    for (int y = 1; y <= height; y++) {
                        edits.add(new Edit(cx + dx, h + y, cz + dz,
                                y == height ? Material.CHORUS_FLOWER : Material.CHORUS_PLANT));
                    }
                }
                break;
            default:
                break;
        }

        // 蘑菇岛/末地岛的地表危险点：单格岩浆 + 岩浆块围边（不生成岩浆湖）
        if (theme == IslandTheme.MUSHROOM || theme == IslandTheme.END) {
            int dx = rnd.nextInt(r - 6) - (r - 6) / 2;
            int dz = rnd.nextInt(r - 6) - (r - 6) / 2;
            int h = (dx + off >= 0 && dz + off >= 0 && dx + off < heights.length && dz + off < heights.length)
                    ? heights[dx + off][dz + off] : -1;
            if (h > 0) {
                for (int ax = -1; ax <= 1; ax++) {
                    for (int az = -1; az <= 1; az++) {
                        edits.add(new Edit(cx + dx + ax, h, cz + dz + az, Material.MAGMA_BLOCK));
                    }
                }
                edits.add(new Edit(cx + dx, h, cz + dz, Material.LAVA));
                edits.add(new Edit(cx + dx, h + 1, cz + dz, Material.AIR));
            }
        }
    }

    private boolean inPond(List<int[]> ponds, int x, int z) {
        int margin = 3;
        for (int[] pond : ponds) {
            if (Math.hypot(x - pond[0], z - pond[1]) <= pond[2] + margin) {
                return true;
            }
        }
        return false;
    }

    private Material floraFor(IslandTheme theme, Random rnd) {
        switch (theme) {
            case NETHER:
                return switch (rnd.nextInt(5)) {
                    case 0 -> Material.CRIMSON_FUNGUS;
                    case 1 -> Material.WARPED_FUNGUS;
                    default -> null;
                };
            case SNOWY:
                return switch (rnd.nextInt(5)) {
                    case 0 -> Material.SWEET_BERRY_BUSH;
                    case 1 -> Material.FERN;
                    default -> null;
                };
            case DESERT:
                return rnd.nextInt(3) == 0 ? Material.DEAD_BUSH : null;
            case JUNGLE:
                return switch (rnd.nextInt(7)) {
                    case 0 -> Material.BAMBOO;
                    case 1 -> Material.MELON;
                    case 2 -> Material.PUMPKIN;
                    default -> Material.SHORT_GRASS;
                };
            case DRIPSTONE:
                return switch (rnd.nextInt(6)) {
                    case 0 -> Material.BROWN_MUSHROOM;
                    case 1 -> Material.RED_MUSHROOM;
                    default -> Material.SHORT_GRASS;
                };
            case MUSHROOM:
                return switch (rnd.nextInt(4)) {
                    case 0 -> Material.RED_MUSHROOM;
                    case 1 -> Material.BROWN_MUSHROOM;
                    default -> null;
                };
            case CHERRY:
                return switch (rnd.nextInt(6)) {
                    case 0 -> Material.AZALEA_LEAVES;
                    case 1 -> Material.FLOWERING_AZALEA_LEAVES;
                    case 2 -> Material.BIG_DRIPLEAF;
                    default -> Material.SHORT_GRASS;
                };
            case FOREST:
                return switch (rnd.nextInt(10)) {
                    case 0 -> Material.POPPY;
                    case 1 -> Material.DANDELION;
                    case 2 -> Material.CORNFLOWER;
                    case 3 -> Material.BROWN_MUSHROOM;
                    case 4 -> Material.RED_MUSHROOM;
                    case 5 -> Material.SWEET_BERRY_BUSH;
                    default -> Material.SHORT_GRASS;
                };
            case BADLANDS:
                return rnd.nextInt(3) == 0 ? Material.DEAD_BUSH : null;
            case END:
                return rnd.nextInt(4) == 0 ? Material.CHORUS_PLANT : null;
            default:
                return Material.SHORT_GRASS;
        }
    }

    private void netherDecor(List<Edit> edits, Island island, Random rnd, int[][] heights,
                             int off, List<int[]> ponds) {
        int cx = island.centerX();
        int cz = island.centerZ();
        int r = island.radius();
        for (int s = 0; s < 35; s++) {
            int dx = rnd.nextInt(r * 2 - 6) - (r - 3);
            int dz = rnd.nextInt(r * 2 - 6) - (r - 3);
            if (dx * dx + dz * dz > (r - 4) * (r - 4) || inPond(ponds, cx + dx, cz + dz)) {
                continue;
            }
            int h = heights[dx + off][dz + off];
            if (h < 0) {
                continue;
            }
            switch (rnd.nextInt(6)) {
                case 0 -> {
                    edits.add(new Edit(cx + dx, h + 1, cz + dz, Material.SOUL_SOIL));
                    edits.add(new Edit(cx + dx, h + 2, cz + dz, Material.SOUL_FIRE));
                }
                case 1 -> edits.add(new Edit(cx + dx, h + 1, cz + dz, Material.MAGMA_BLOCK));
                case 2 -> edits.add(new Edit(cx + dx, h + 1, cz + dz, Material.GLOWSTONE));
                case 3 -> edits.add(new Edit(cx + dx, h + 1, cz + dz, Material.SHROOMLIGHT));
                default -> edits.add(new Edit(cx + dx, h + 1, cz + dz,
                        rnd.nextBoolean() ? Material.CRIMSON_FUNGUS : Material.WARPED_FUNGUS));
            }
        }
    }

    // ---------- 树/蘑菇 ----------

    /** 横躺的枯木/倒木：保证每座岛开局都有木头资源。 */
    private void fallenLog(List<Edit> edits, int x, int y, int z, IslandTheme theme, Random rnd) {
        Material log = switch (theme) {
            case NETHER -> rnd.nextBoolean() ? Material.CRIMSON_STEM : Material.WARPED_STEM;
            case SNOWY -> Material.SPRUCE_LOG;
            case JUNGLE -> Material.JUNGLE_LOG;
            case CHERRY -> Material.CHERRY_LOG;
            default -> Material.OAK_LOG;
        };
        boolean alongX = rnd.nextBoolean();
        int length = 3 + rnd.nextInt(3);
        BlockData horizontal = log.createBlockData();
        if (horizontal instanceof org.bukkit.block.data.Orientable orientable) {
            orientable.setAxis(alongX ? org.bukkit.Axis.X : org.bukkit.Axis.Z);
        }
        for (int i = 0; i < length; i++) {
            int px = alongX ? x + i : x;
            int pz = alongX ? z : z + i;
            edits.add(new Edit(px, y, pz, horizontal));
        }
        // 一端留一截竖着的枯木桩
        edits.add(new Edit(x, y, z, log));
        edits.add(new Edit(x, y + 1, z, log));
    }

    private void tree(List<Edit> edits, int x, int y, int z, IslandTheme theme, Random rnd) {
        switch (theme) {
            case NETHER -> {
                Material log = rnd.nextBoolean() ? Material.CRIMSON_STEM : Material.WARPED_STEM;
                int h = 4 + rnd.nextInt(3);
                for (int i = 0; i < h; i++) {
                    edits.add(new Edit(x, y + i, z, log));
                }
                blobLeaves(edits, x, y + h, z, Material.NETHER_WART_BLOCK, 2, rnd);
                edits.add(new Edit(x, y + h, z, Material.SHROOMLIGHT));
            }
            case SNOWY -> {
                int h = 5 + rnd.nextInt(4);
                for (int i = 0; i < h; i++) {
                    edits.add(new Edit(x, y + i, z, Material.SPRUCE_LOG));
                }
                int radius = 2;
                for (int layer = 0; layer < 5; layer++) {
                    int ly = y + h - layer;
                    int lr = Math.min(radius, 1 + layer / 2);
                    for (int dx = -lr; dx <= lr; dx++) {
                        for (int dz = -lr; dz <= lr; dz++) {
                            if (Math.abs(dx) + Math.abs(dz) <= lr) {
                                edits.add(new Edit(x + dx, ly, z + dz, leaves(Material.SPRUCE_LEAVES)));
                            }
                        }
                    }
                }
                edits.add(new Edit(x, y + h + 1, z, leaves(Material.SPRUCE_LEAVES)));
            }
            case JUNGLE -> {
                int h = 6 + rnd.nextInt(4);
                for (int i = 0; i < h; i++) {
                    edits.add(new Edit(x, y + i, z, Material.JUNGLE_LOG));
                }
                blobLeaves(edits, x, y + h, z, leaves(Material.JUNGLE_LEAVES), 2, rnd);
                for (int v = 0; v < 4; v++) {
                    int vy = y + 2 + rnd.nextInt(Math.max(1, h - 2));
                    edits.add(new Edit(x, vy, z + 1, Material.VINE));
                }
            }
            case CHERRY -> {
                int h = 4 + rnd.nextInt(3);
                for (int i = 0; i < h; i++) {
                    edits.add(new Edit(x, y + i, z, Material.CHERRY_LOG));
                }
                blobLeaves(edits, x, y + h, z, leaves(Material.CHERRY_LEAVES), 2, rnd);
            }
            case FOREST -> {
                Material log = rnd.nextInt(3) == 0 ? Material.BIRCH_LOG : Material.OAK_LOG;
                Material leaf = log == Material.BIRCH_LOG ? Material.BIRCH_LEAVES : Material.OAK_LEAVES;
                int h = 4 + rnd.nextInt(4);
                for (int i = 0; i < h; i++) {
                    edits.add(new Edit(x, y + i, z, log));
                }
                blobLeaves(edits, x, y + h, z, leaves(leaf), 2, rnd);
            }
            case MUSHROOM -> hugeMushroom(edits, x, y, z, rnd);
            case DRIPSTONE -> {
                int h = 3 + rnd.nextInt(3);
                for (int i = 0; i < h; i++) {
                    edits.add(new Edit(x, y + i, z, Material.DRIPSTONE_BLOCK));
                    edits.add(new Edit(x, y + i + 1, z, pointedDown()));
                }
            }
            default -> {
                int h = 4 + rnd.nextInt(3);
                for (int i = 0; i < h; i++) {
                    edits.add(new Edit(x, y + i, z, Material.OAK_LOG));
                }
                blobLeaves(edits, x, y + h, z, leaves(Material.OAK_LEAVES), 2, rnd);
            }
        }
    }

    private void blobLeaves(List<Edit> edits, int x, int y, int z, Material material, int radius, Random rnd) {
        blobLeaves(edits, x, y, z, material.createBlockData(), radius, rnd);
    }

    private void blobLeaves(List<Edit> edits, int x, int y, int z, BlockData leafData, int radius, Random rnd) {
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dy = -radius; dy <= radius; dy++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    double d = Math.sqrt(dx * dx + dy * dy + dz * dz);
                    if (d <= radius - 0.3 || (d <= radius + 0.4 && rnd.nextInt(3) == 0)) {
                        edits.add(new Edit(x + dx, y + dy, z + dz, leafData));
                    }
                }
            }
        }
    }

    /** 树叶一律设为永久，避免生成后因为“离原木太远”被原版落叶机制清掉。 */
    private static BlockData leaves(Material material) {
        return PERSISTENT_LEAVES.computeIfAbsent(material, m -> {
            BlockData data = m.createBlockData();
            if (data instanceof org.bukkit.block.data.type.Leaves leaves) {
                leaves.setPersistent(true);
            }
            return data;
        });
    }

    private void hugeMushroom(List<Edit> edits, int x, int y, int z, Random rnd) {
        boolean red = rnd.nextBoolean();
        Material cap = red ? Material.RED_MUSHROOM_BLOCK : Material.BROWN_MUSHROOM_BLOCK;
        int h = 4 + rnd.nextInt(3);
        for (int i = 0; i < h; i++) {
            edits.add(new Edit(x, y + i, z, Material.MUSHROOM_STEM));
        }
        int radius = 2 + rnd.nextInt(2);
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                if (dx * dx + dz * dz <= radius * radius + 1) {
                    edits.add(new Edit(x + dx, y + h, z + dz, cap));
                }
            }
        }
        edits.add(new Edit(x, y + h + 1, z, Material.MUSHROOM_STEM));
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (Math.abs(dx) + Math.abs(dz) <= 1) {
                    edits.add(new Edit(x + dx, y + h + 1, z + dz, cap));
                }
            }
        }
    }

    // ---------- 刷怪笼 ----------

    private void placeSpawners(List<Edit> edits, Island island, Random rnd,
                               List<SpawnerSpec> spawners, int bottom, int top) {
        List<EntityType> types = island.theme().hostiles();
        if (types.isEmpty()) {
            types = List.of(EntityType.ZOMBIE);
        }
        for (int s = 0; s < spawnerCount; s++) {
            double angle = rnd.nextDouble() * Math.PI * 2;
            double dist = rnd.nextDouble() * island.radius() * 0.6;
            int sx = island.centerX() + (int) Math.round(Math.cos(angle) * dist);
            int sz = island.centerZ() + (int) Math.round(Math.sin(angle) * dist);
            int sy = bottom + 8 + rnd.nextInt(Math.max(1, top - bottom - 18));
            for (int dx = -2; dx <= 2; dx++) {
                for (int dy = -2; dy <= 2; dy++) {
                    for (int dz = -2; dz <= 2; dz++) {
                        if (dx * dx + dy * dy + dz * dz <= 4) {
                            edits.add(new Edit(sx + dx, sy + dy, sz + dz, Material.AIR));
                        }
                    }
                }
            }
            updatespawnerFloor(edits, sx, sy - 3, sz);
            edits.add(new Edit(sx, sy, sz, Material.SPAWNER));
            spawners.add(new SpawnerSpec(sx, sy, sz, types.get(rnd.nextInt(types.size()))));
        }
    }

    private void updatespawnerFloor(List<Edit> edits, int x, int y, int z) {
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                edits.add(new Edit(x + dx, y, z + dz, Material.STONE));
            }
        }
    }

    // ---------- 屏障 ----------

    private void barrier(List<Edit> edits, Island island, int bottom) {
        int wallR = island.wallRadius();
        int cx = island.centerX();
        int cz = island.centerZ();
        int from = bottom - 12;
        int topY = Math.min(barrierTop, island.world().getMaxHeight() - 1);
        Set<Long> columns = new HashSet<>();
        for (int a = 0; a < 720; a++) {
            double angle = a * Math.PI * 2.0 / 720.0;
            int ox = (int) Math.round(Math.cos(angle) * wallR);
            int oz = (int) Math.round(Math.sin(angle) * wallR);
            columns.add(pack(ox, oz));
        }
        for (long key : columns) {
            int ox = unpackX(key);
            int oz = unpackZ(key);
            for (int y = from; y <= topY; y++) {
                edits.add(new Edit(cx + ox, y, cz + oz, Material.BARRIER));
            }
        }
    }

    private static long pack(int x, int z) {
        return (((long) x) << 32) | (z & 0xffffffffL);
    }

    private static int unpackX(long key) {
        return (int) (key >> 32);
    }

    private static int unpackZ(long key) {
        return (int) key;
    }

    // ---------- 噪声 ----------

    private static double noise(int x, int z, long seed) {
        double a = Math.sin((x + seed * 0.37) * 0.19) * Math.cos((z - seed * 0.71) * 0.23);
        double b = Math.sin((x + z) * 0.07 + seed * 0.011);
        return (a + b) * 0.5;
    }
}
