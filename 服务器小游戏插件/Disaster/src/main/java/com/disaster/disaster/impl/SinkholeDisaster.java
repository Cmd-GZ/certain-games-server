package com.disaster.disaster.impl;

import com.disaster.disaster.Disaster;
import com.disaster.disaster.DisasterContext;
import com.disaster.disaster.DisasterDef;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 塌陷：选中一个点，球体范围随时间向外扩散。
 * 新进入范围的方块先出现裂痕，三级之后才碎裂，读秒能看清塌陷边缘。
 */
public class SinkholeDisaster implements Disaster {

    public static final DisasterDef DEF = DisasterDef.of("sinkhole", "塌陷", 20, 6,
            "disappearing-blocks", "earthquake", "rising-flood", "rising-lava");

    private static final int MAX_STAGE = 4;
    /** 固定的虚拟挖掘者 id：裂痕不会被玩家自身挖掘状态清掉。 */
    private static final int CRACK_SOURCE = 2_000_001;

    private static final class Crack {
        int stage = 1;
        double seconds;
    }

    private Location center;
    private double radius;
    private double markedRadius;
    private int markBudget;
    private final Map<BlockPos, Crack> cracks = new LinkedHashMap<>();

    @Override
    public DisasterDef def() {
        return DEF;
    }

    @Override
    public void start(DisasterContext ctx) {
        center = randomFloor(ctx);
        radius = 0.0;
        markedRadius = 0.0;
        cracks.clear();
        if (center == null) {
            return;
        }
        ctx.announce("&8&l塌陷 &7——地面正在向下陷落，快离开！");
    }

    /** 在玩家站位的高度附近找一块地面，避免选到屋顶/天花板。 */
    private Location randomFloor(DisasterContext ctx) {
        World world = ctx.arena().getWorld();
        if (world == null) {
            return null;
        }
        int startY = ctx.arena().getMaxY() - 1;
        for (Player player : ctx.alive()) {
            if (player.getWorld() == world) {
                startY = Math.min(startY, player.getLocation().getBlockY());
            }
        }
        int minX = ctx.arena().getMinX() + 3;
        int maxX = ctx.arena().getMaxX() - 3;
        int minZ = ctx.arena().getMinZ() + 3;
        int maxZ = ctx.arena().getMaxZ() - 3;
        if (minX > maxX || minZ > maxZ) {
            return ctx.randomGround(4.0);
        }
        for (int attempt = 0; attempt < 24; attempt++) {
            int x = minX + ctx.random().nextInt(maxX - minX + 1);
            int z = minZ + ctx.random().nextInt(maxZ - minZ + 1);
            for (int y = startY; y >= ctx.arena().getMinY(); y--) {
                if (!world.getBlockAt(x, y, z).getType().isAir()) {
                    while (y + 1 <= ctx.arena().getMaxY()
                            && !world.getBlockAt(x, y + 1, z).getType().isAir()) {
                        y++;
                    }
                    return new Location(world, x + 0.5, y + 1.0, z + 0.5);
                }
            }
        }
        return ctx.randomGround(4.0);
    }

    @Override
    public void pulse(DisasterContext ctx) {
        if (center == null) {
            return;
        }
        World world = ctx.arena().getWorld();
        if (world == null) {
            return;
        }
        double grow = Math.max(0.05, ctx.extraDouble("radius-per-second", 0.35));
        double maxRadius = Math.max(2.0, ctx.extraDouble("max-radius", 12.0));
        radius = Math.min(maxRadius, radius + grow);
        // 扩到上限就换一个新位置接着塌，常驻时不至于只剩一个死坑
        if (radius >= maxRadius) {
            Location next = randomFloor(ctx);
            if (next != null) {
                center = next;
                radius = 0.0;
                markedRadius = 0.0;
            }
        }

        advanceCracks(ctx, world);
        if (markNewBlocks(ctx, world)) {
            markedRadius = radius;
        }

        double radiusSq = radius * radius;
        double damage = ctx.extraDouble("damage-per-second", 1.0);
        if (damage > 0) {
            for (Player player : ctx.alive()) {
                if (player.getWorld() != world) {
                    continue;
                }
                if (player.getLocation().distanceSquared(center) <= radiusSq) {
                    player.damage(ctx.damage(damage));
                    ctx.tag(player, 4000L);
                }
            }
        }
    }

    @Override
    public void stop(DisasterContext ctx) {
        World world = ctx.arena().getWorld();
        if (world == null) {
            return;
        }
        for (BlockPos key : cracks.keySet()) {
            Block block = key.in(world);
            if (block != null) {
                clearCracks(ctx, block.getLocation());
            }
        }
        cracks.clear();
    }

    /** 把已经开裂的方块推进一级，裂满三级的直接碎掉；stage-seconds 控制每级间隔。 */
    private void advanceCracks(DisasterContext ctx, World world) {
        double stageSeconds = Math.max(0.1, ctx.extraDouble("stage-seconds", 1.0));
        Iterator<Map.Entry<BlockPos, Crack>> iterator = cracks.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<BlockPos, Crack> entry = iterator.next();
            Block block = entry.getKey().in(world);
            if (block == null || block.getType().isAir()) {
                iterator.remove();
                continue;
            }
            Crack crack = entry.getValue();
            crack.seconds += 1.0;
            if (crack.seconds < stageSeconds) {
                // 每秒重发一次，避免客户端把裂痕进度刷掉
                showCracksNear(ctx, block.getLocation(), crack.stage / (float) MAX_STAGE);
                continue;
            }
            crack.seconds = 0;
            crack.stage++;
            if (crack.stage >= MAX_STAGE) {
                clearCracks(ctx, block.getLocation());
                block.setType(Material.AIR, false);
                iterator.remove();
                continue;
            }
            showCracksNear(ctx, block.getLocation(), crack.stage / (float) MAX_STAGE);
            world.spawnParticle(org.bukkit.Particle.BLOCK,
                    block.getLocation().add(0.5, 0.5, 0.5), 8, 0.3, 0.3, 0.3, 0.0,
                    block.getBlockData());
            world.playSound(block.getLocation(),
                    block.getBlockData().getSoundGroup().getHitSound(), 0.4f, 0.7f);
        }
    }

    /** 只处理这一秒新扩出来的球壳，返回 true = 整个壳都处理完了。 */
    private boolean markNewBlocks(DisasterContext ctx, World world) {
        markBudget = Math.max(16, ctx.extraInt("blocks-per-pulse", 512));
        int r = (int) Math.ceil(radius);
        int bx = center.getBlockX();
        int by = center.getBlockY();
        int bz = center.getBlockZ();
        double outerSq = radius * radius;
        double inner = Math.max(0.0, markedRadius);
        double innerSq = inner * inner;
        for (int dx = -r; dx <= r; dx++) {
            for (int dz = -r; dz <= r; dz++) {
                double horiz = (double) dx * dx + (double) dz * dz;
                if (horiz > outerSq) {
                    continue;
                }
                double outerY = Math.sqrt(outerSq - horiz);
                double innerY = innerSq > horiz ? Math.sqrt(innerSq - horiz) : -1.0;
                int low = (int) Math.ceil(-outerY);
                int high = (int) Math.floor(outerY);
                if (innerY < 0) {
                    markColumn(ctx, world, bx, by, bz, dx, dz, low, high);
                } else {
                    markColumn(ctx, world, bx, by, bz, dx, dz, low,
                            (int) Math.ceil(-innerY) - 1);
                    markColumn(ctx, world, bx, by, bz, dx, dz,
                            (int) Math.floor(innerY) + 1, high);
                }
                if (markBudget <= 0) {
                    return false;
                }
            }
        }
        return true;
    }

    /** 标记一列里 dy 范围内的方块。 */
    private void markColumn(DisasterContext ctx, World world,
                            int bx, int by, int bz, int dx, int dz, int dyLow, int dyHigh) {
        for (int dy = dyLow; dy <= dyHigh && markBudget > 0; dy++) {
            Location loc = new Location(world, bx + dx, by + dy, bz + dz);
            if (!ctx.inside(loc)) {
                continue;
            }
            Block block = loc.getBlock();
            Material type = block.getType();
            if (type.isAir() || type == Material.BEDROCK) {
                continue;
            }
            BlockPos key = BlockPos.of(loc);
            if (cracks.containsKey(key)) {
                continue;
            }
            cracks.put(key, new Crack());
            showCracksNear(ctx, block.getLocation(), 1 / (float) MAX_STAGE);
            markBudget--;
        }
    }

    /** 只发给附近的玩家，几千个开裂方块时不至于给全场刷包。 */
    private void showCracksNear(DisasterContext ctx, Location loc, float progress) {
        for (Player player : ctx.arena().onlinePlayers()) {
            if (player.getWorld() == loc.getWorld()
                    && player.getLocation().distanceSquared(loc) <= 48.0 * 48.0) {
                player.sendBlockDamage(loc.clone(), progress, CRACK_SOURCE);
            }
        }
    }

    private void clearCracks(DisasterContext ctx, Location loc) {
        for (Player player : ctx.arena().onlinePlayers()) {
            player.sendBlockDamage(loc.clone(), 0.0f, CRACK_SOURCE);
        }
    }

}
