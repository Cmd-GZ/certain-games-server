package com.disaster.disaster.impl;

import com.disaster.DisasterArena;
import com.disaster.disaster.Disaster;
import com.disaster.disaster.DisasterContext;
import com.disaster.disaster.DisasterDef;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 玩家走过的路：黄色羊毛 → 橙色羊毛 → 红色羊毛 → 岩浆。
 * 灾难结束后不再还原：还没变成岩浆的方块会继续按流程推进，岩浆留到对局结束由场地重置处理。
 */
public class FloorIsLavaDisaster implements Disaster {

    public static final DisasterDef DEF = DisasterDef.of("floor-is-lava", "地板变岩浆", 12, 6,
            "rising-flood", "blizzard");

    private static final class Trail {
        int stage;
        int seconds;
    }

    private final Map<BlockPos, Trail> trail = new LinkedHashMap<>();
    private int stageSeconds = 2;
    private BukkitTask finishTask;

    @Override
    public DisasterDef def() {
        return DEF;
    }

    @Override
    public void start(DisasterContext ctx) {
        trail.clear();
        cancelFinishTask();
        ctx.announce("&c&l地板变岩浆 &7——走过的路会变成岩浆，别停下！");
        // 每一步都立即在脚底生成，跑动也不会留空档
        ctx.setMoveHook(event -> {
            Player player = event.getPlayer();
            if (ctx.arena().isAlive(player.getUniqueId())) {
                touch(ctx, player);
            }
        });
    }

    @Override
    public void pulse(DisasterContext ctx) {
        stageSeconds = Math.max(1, ctx.extraInt("stage-seconds", 2));
        World world = ctx.arena().getWorld();
        if (world == null) {
            return;
        }
        // 站着不动也在脚底持续生成
        for (Player player : ctx.alive()) {
            touch(ctx, player);
        }
        advance(world);
    }

    @Override
    public void stop(DisasterContext ctx) {
        World world = ctx.arena().getWorld();
        if (!ctx.arena().isLive() || world == null || trail.isEmpty()) {
            return;
        }
        // 不还原：剩下的方块继续慢慢变成岩浆
        cancelFinishTask();
        DisasterArena arena = ctx.arena();
        finishTask = arena.track(Bukkit.getScheduler().runTaskTimer(ctx.plugin(), () -> {
            if (!arena.isLive()) {
                cancelFinishTask();
                trail.clear();
                return;
            }
            World finishWorld = arena.getWorld();
            if (finishWorld == null) {
                cancelFinishTask();
                trail.clear();
                return;
            }
            advance(finishWorld);
            if (trail.isEmpty()) {
                cancelFinishTask();
            }
        }, 20L, 20L));
    }

    /** 把玩家脚下的方块标记成第一级（黄色羊毛）。 */
    private void touch(DisasterContext ctx, Player player) {
        Location below = player.getLocation().clone().subtract(0.0, 1.0, 0.0);
        if (!ctx.inside(below)) {
            return;
        }
        Block block = below.getBlock();
        Material type = block.getType();
        if (type.isAir() || type == Material.BEDROCK || type == Material.LAVA) {
            return;
        }
        BlockPos key = BlockPos.of(block.getLocation());
        if (trail.containsKey(key)) {
            return;
        }
        Trail entry = new Trail();
        trail.put(key, entry);
        block.setType(Material.YELLOW_WOOL, false);
    }

    /** 每秒推进一次颜色，同时清理已经不存在的方块。 */
    private void advance(World world) {
        Iterator<Map.Entry<BlockPos, Trail>> iterator = trail.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<BlockPos, Trail> mapEntry = iterator.next();
            Trail value = mapEntry.getValue();
            Block block = mapEntry.getKey().in(world);
            if (block == null || block.getType().isAir() || block.getType() == Material.BEDROCK) {
                iterator.remove();
                continue;
            }
            if (value.stage >= 3) {
                iterator.remove();
                continue;
            }
            value.seconds++;
            if (value.seconds < stageSeconds) {
                continue;
            }
            value.seconds = 0;
            value.stage++;
            switch (value.stage) {
                case 1 -> block.setType(Material.ORANGE_WOOL, false);
                case 2 -> block.setType(Material.RED_WOOL, false);
                default -> {
                    block.setType(Material.LAVA, false);
                    iterator.remove();
                }
            }
        }
    }

    private void cancelFinishTask() {
        if (finishTask != null) {
            finishTask.cancel();
            finishTask = null;
        }
    }

}
