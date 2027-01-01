package com.disaster.disaster.impl;

import com.disaster.disaster.Disaster;
import com.disaster.disaster.DisasterContext;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;

/** 水位/岩浆位逐层上涨的共用实现：按预算逐列填空气，填完一层等几秒再升。 */
abstract class RisingFluidDisaster implements Disaster {

    private final Material fluid;
    private int riseInterval;

    private int currentY;
    private int cursorX;
    private int cursorZ;
    private int timer;
    private int nextLayerAt;

    RisingFluidDisaster(Material fluid) {
        this.fluid = fluid;
    }

    @Override
    public void start(DisasterContext ctx) {
        // 从最低露天地面下方一格开始，水/岩浆能更快升到地表
        currentY = Math.max(ctx.arena().getMinY(),
                ctx.arena().lowestExposedBlockY() - 1);
        cursorX = ctx.arena().getMinX();
        cursorZ = ctx.arena().getMinZ();
        timer = 0;
        riseInterval = Math.max(1, ctx.extraInt("rise-interval-seconds", 4));
        nextLayerAt = 0;
    }

    @Override
    public void pulse(DisasterContext ctx) {
        timer++;
        if (timer < nextLayerAt) {
            return;
        }
        World world = ctx.arena().getWorld();
        if (world == null) {
            return;
        }
        int maxY = ctx.arena().getMaxY();
        if (currentY > maxY) {
            return;
        }
        // 泡在流体里的玩家持续掉血（洪水默认开启，岩浆可自行配）
        double fluidDamage = ctx.extraDouble("damage-per-second", 0.0);
        if (fluidDamage > 0) {
            for (Player player : ctx.alive()) {
                if (player.getWorld() != world) {
                    continue;
                }
                boolean inside = fluid == Material.WATER
                        ? player.isInWater()
                        : player.isInLava();
                if (inside) {
                    player.damage(ctx.damage(fluidDamage));
                    ctx.tag(player, 4000L);
                }
            }
        }
        int budget = Math.max(1, ctx.extraInt("blocks-per-pulse", ctx.blocksPerPulse()));
        int maxInspect = (ctx.arena().getMaxX() - ctx.arena().getMinX() + 1)
                * (ctx.arena().getMaxZ() - ctx.arena().getMinZ() + 1);
        int inspected = 0;
        // 允许一整个脉冲扫完整层：实心层不会卡住上涨
        while (budget > 0 && inspected <= maxInspect) {
            Block block = world.getBlockAt(cursorX, currentY, cursorZ);
            if (block.getType().isAir()) {
                block.setType(fluid, false);
                budget--;
            }
            inspected++;
            cursorZ++;
            if (cursorZ > ctx.arena().getMaxZ()) {
                cursorZ = ctx.arena().getMinZ();
                cursorX++;
                if (cursorX > ctx.arena().getMaxX()) {
                    cursorX = ctx.arena().getMinX();
                    currentY++;
                    nextLayerAt = timer + riseInterval;
                    return;
                }
            }
        }
    }
}
