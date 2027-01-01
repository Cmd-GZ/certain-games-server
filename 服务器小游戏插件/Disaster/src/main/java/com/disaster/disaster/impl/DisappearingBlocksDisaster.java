package com.disaster.disaster.impl;

import com.disaster.DisasterArena;
import com.disaster.disaster.Disaster;
import com.disaster.disaster.DisasterContext;
import com.disaster.disaster.DisasterDef;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.scheduler.BukkitTask;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 易碎地面：玩家踩过/站着的地板会被标记，过 delay-seconds 秒后整块消失（没有分阶段）。
 * 期间持续显示裂痕作为倒计时提示，破坏永久保留。
 */
public class DisappearingBlocksDisaster implements Disaster {

    public static final DisasterDef DEF = DisasterDef.of("disappearing-blocks", "易碎地面", 15, 8,
            "sinkhole");

    /** 固定的虚拟挖掘者 id：裂痕不会被玩家自身的挖掘状态清掉。 */
    private static final int CRACK_SOURCE = 2_000_000;

    private final Map<BlockPos, Long> disappearAt = new LinkedHashMap<>();
    private BukkitTask task;
    private long delayMs = 3000L;

    @Override
    public DisasterDef def() {
        return DEF;
    }

    @Override
    public void start(DisasterContext ctx) {
        disappearAt.clear();
        cancelTask();
        delayMs = (long) (Math.max(0.5, ctx.extraDouble("delay-seconds", 3.0)) * 1000.0);
        ctx.announce("&7&l易碎地面 &7——走过的地板过一会儿就会塌掉！");
        ctx.setMoveHook(event -> {
            Player player = event.getPlayer();
            if (!ctx.arena().isAlive(player.getUniqueId())) {
                return;
            }
            Location to = event.getTo();
            if (to != null) {
                mark(ctx, blockUnder(ctx, to.clone().subtract(0.0, 1.0, 0.0)));
            }
        });
        task = ctx.repeat(() -> tick(ctx), 2L, 2L);
    }

    @Override
    public void pulse(DisasterContext ctx) {
        // 站着不动也会开始倒计时
        for (Player player : ctx.alive()) {
            mark(ctx, blockUnder(ctx, player.getLocation().clone().subtract(0.0, 1.0, 0.0)));
        }
    }

    @Override
    public void stop(DisasterContext ctx) {
        // 不还原：已经开始的倒计时继续走完，破坏永久保留
    }

    private void mark(DisasterContext ctx, Block block) {
        if (block == null) {
            return;
        }
        BlockPos key = BlockPos.of(block.getLocation());
        if (disappearAt.containsKey(key)) {
            return;
        }
        disappearAt.put(key, System.currentTimeMillis() + delayMs);
    }

    private void tick(DisasterContext ctx) {
        World world = ctx.arena().getWorld();
        if (world == null) {
            cancelTask();
            return;
        }
        if (!ctx.arena().isLive()) {
            cancelTask();
            clearAllCracks(ctx.arena(), world);
            disappearAt.clear();
            return;
        }
        long now = System.currentTimeMillis();
        Iterator<Map.Entry<BlockPos, Long>> iterator = disappearAt.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<BlockPos, Long> entry = iterator.next();
            Block block = entry.getKey().in(world);
            if (block == null || block.getType().isAir()) {
                iterator.remove();
                continue;
            }
            long due = entry.getValue();
            if (now >= due) {
                clearCracks(ctx.arena(), block.getLocation());
                breakWithoutDrop(block);
                iterator.remove();
                continue;
            }
            float progress = 1.0f - (float) (due - now) / (float) delayMs;
            showCracksNear(ctx.arena(), block.getLocation(), Math.min(0.95f, Math.max(0.05f, progress)));
        }
        if (disappearAt.isEmpty()) {
            cancelTask();
        }
    }

    /** 破坏方块但不掉落物品。 */
    private static void breakWithoutDrop(Block block) {
        BlockData data = block.getBlockData();
        World world = block.getWorld();
        world.spawnParticle(Particle.BLOCK,
                block.getLocation().add(0.5, 0.5, 0.5), 12, 0.3, 0.3, 0.3, 0.0, data);
        world.playSound(block.getLocation(),
                data.getSoundGroup().getBreakSound(), 0.8f, 0.9f);
        block.setType(Material.AIR, false);
    }

    private void clearAllCracks(DisasterArena arena, World world) {
        for (BlockPos key : disappearAt.keySet()) {
            Block block = key.in(world);
            if (block != null) {
                clearCracks(arena, block.getLocation());
            }
        }
    }

    private Block blockUnder(DisasterContext ctx, Location under) {
        if (!ctx.inside(under)) {
            return null;
        }
        Block block = under.getBlock();
        Material type = block.getType();
        if (type.isAir() || type == Material.BEDROCK) {
            return null;
        }
        return block;
    }

    private void showCracksNear(DisasterArena arena, Location loc, float progress) {
        for (Player player : arena.onlinePlayers()) {
            if (player.getWorld() == loc.getWorld()
                    && player.getLocation().distanceSquared(loc) <= 64.0 * 64.0) {
                player.sendBlockDamage(loc.clone(), progress, CRACK_SOURCE);
            }
        }
    }

    private void clearCracks(DisasterArena arena, Location loc) {
        for (Player player : arena.onlinePlayers()) {
            player.sendBlockDamage(loc.clone(), 0.0f, CRACK_SOURCE);
        }
    }

    private void cancelTask() {
        if (task != null) {
            task.cancel();
            task = null;
        }
    }

}
