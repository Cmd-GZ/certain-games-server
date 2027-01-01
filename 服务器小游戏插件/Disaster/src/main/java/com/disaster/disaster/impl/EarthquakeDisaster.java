package com.disaster.disaster.impl;

import com.disaster.disaster.Disaster;
import com.disaster.disaster.DisasterContext;
import com.disaster.disaster.DisasterDef;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.FallingBlock;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

public class EarthquakeDisaster implements Disaster {

    public static final DisasterDef DEF = DisasterDef.of("earthquake", "地震", 12, 7,
            "sinkhole");

    private int timer;

    @Override
    public DisasterDef def() {
        return DEF;
    }

    @Override
    public void start(DisasterContext ctx) {
        timer = 0;
        ctx.announce("&8&l地震 &7！地表碎石被震飞了！");
    }

    @Override
    public void pulse(DisasterContext ctx) {
        timer++;
        for (Player player : ctx.alive()) {
            ctx.effect(player, PotionEffectType.NAUSEA, 3, 0);
            player.setVelocity(player.getVelocity()
                    .add(new Vector(ctx.random().nextDouble(-0.15, 0.15), 0.15,
                            ctx.random().nextDouble(-0.15, 0.15))));
        }
        // 地表方块被震飞：原地方块保留，生成带速度的飞溅碎片
        int count = Math.max(1, ctx.extraInt("count", 135));
        ctx.stagger(count, 20, amount -> {
            for (int i = 0; i < amount; i++) {
                if (ctx.spawnedCount() >= ctx.entityCap()) {
                    return;
                }
                splashSurface(ctx);
            }
        });
    }

    /** 随机取一列的地表方块，生成一块飞溅的碎片（不破坏原方块）。 */
    private void splashSurface(DisasterContext ctx) {
        World world = ctx.arena().getWorld();
        if (world == null) {
            return;
        }
        int minX = ctx.arena().getMinX() + 2;
        int maxX = ctx.arena().getMaxX() - 2;
        int minZ = ctx.arena().getMinZ() + 2;
        int maxZ = ctx.arena().getMaxZ() - 2;
        if (minX > maxX || minZ > maxZ) {
            return;
        }
        int x = minX + ctx.random().nextInt(maxX - minX + 1);
        int z = minZ + ctx.random().nextInt(maxZ - minZ + 1);
        int topY = world.getHighestBlockYAt(x, z);
        if (topY < ctx.arena().getMinY() || topY > ctx.arena().getMaxY()) {
            return;
        }
        Block block = world.getBlockAt(x, topY, z);
        Material type = block.getType();
        if (type.isAir() || type == Material.BEDROCK
                || type == Material.WATER || type == Material.LAVA) {
            return;
        }
        BlockData data = block.getBlockData();
        Location spawn = block.getLocation().add(0.5, 0.2, 0.5);
        FallingBlock debris = world.spawnFallingBlock(spawn, data);
        debris.setDropItem(false);
        debris.setHurtEntities(true);
        debris.setVelocity(new Vector(
                ctx.random().nextDouble(-0.5, 0.5),
                0.7 + ctx.random().nextDouble(0.6),
                ctx.random().nextDouble(-0.5, 0.5)));
        ctx.track(debris);
    }
}
