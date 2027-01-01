package com.disaster.disaster.impl;

import com.disaster.disaster.Disaster;
import com.disaster.disaster.DisasterContext;
import com.disaster.disaster.DisasterDef;
import com.disaster.util.EntityTag;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.EnderDragon;
import org.bukkit.entity.Entity;
import org.bukkit.entity.FallingBlock;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;

/** 末影龙：召唤几只末影龙在场地里横冲直撞，沿途撞碎方块并产生飞溅碎片。 */
public class EnderDragonDisaster implements Disaster {

    public static final DisasterDef DEF = DisasterDef.of("ender-dragon", "末影龙", 25, 4,
            "zero-gravity", "tornado");

    private static final class DragonState {
        final UUID id;
        Location target;
        double speed;

        DragonState(UUID id, double speed) {
            this.id = id;
            this.speed = speed;
        }
    }

    private BukkitTask task;
    private final List<DragonState> dragons = new ArrayList<>();
    private int breakBudget;

    @Override
    public DisasterDef def() {
        return DEF;
    }

    @Override
    public void start(DisasterContext ctx) {
        World world = ctx.arena().getWorld();
        if (world == null) {
            return;
        }
        dragons.clear();
        int count = Math.max(1, ctx.extraInt("count", 3));
        for (int i = 0; i < count && ctx.spawnedCount() < ctx.entityCap(); i++) {
            Location spawn = ctx.randomAt(ctx.skyY(12));
            if (spawn == null) {
                continue;
            }
            EnderDragon dragon = world.spawn(spawn, EnderDragon.class,
                    entity -> {
                        entity.setAI(true);
                        entity.setPersistent(true);
                        entity.setRemoveWhenFarAway(false);
                        Location podium = new Location(world,
                                ctx.arena().getMinX() + 0.5,
                                ctx.arena().getMinY() + 2.0,
                                ctx.arena().getMinZ() + 0.5);
                        try {
                            entity.setPodium(podium);
                        } catch (RuntimeException ex) {
                            com.hub.diagnostics.Failures.recordAndWarn("Disaster.enderDragon.podium", ex);
                        }
                        entity.setPhase(org.bukkit.entity.EnderDragon.Phase.CIRCLING);
                    });
            ctx.track(dragon);
            dragons.add(new DragonState(dragon.getUniqueId(), 0.0));
        }
        ctx.announce("&5&l末影龙 &7撕裂了天空，小心它们撞碎地面！");
        task = ctx.repeat(() -> tick(ctx), 1L, 1L);
    }

    @Override
    public void pulse(DisasterContext ctx) {
        // 移动与破坏都在每 tick 的任务里
    }

    @Override
    public void stop(DisasterContext ctx) {
        if (task != null) {
            task.cancel();
            task = null;
        }
        for (DragonState state : dragons) {
            Entity entity = Bukkit.getEntity(state.id);
            if (entity != null) {
                entity.remove();
            }
            ctx.untrack(state.id);
        }
        dragons.clear();
    }

    private void tick(DisasterContext ctx) {
        if (!ctx.arena().isLive()) {
            if (task != null) {
                task.cancel();
                task = null;
            }
            return;
        }
        World world = ctx.arena().getWorld();
        if (world == null) {
            return;
        }
        breakBudget = Math.max(24, ctx.extraInt("blocks-per-pulse", 240));
        Iterator<DragonState> iterator = dragons.iterator();
        while (iterator.hasNext()) {
            DragonState state = iterator.next();
            Entity entity = Bukkit.getEntity(state.id);
            if (!(entity instanceof EnderDragon dragon) || !dragon.isValid()) {
                iterator.remove();
                ctx.untrack(state.id);
                continue;
            }
            Location next = dragon.getLocation();
            if (!ctx.arena().isInside(next, 8.0)) {
                // 飞出场地就拉回来
                dragon.teleport(randomPoint(ctx, world));
                continue;
            }
            for (int i = 0; i < 24 && breakBudget > 0; i++) {
                smash(ctx, world, next);
            }
            for (Player player : ctx.alive()) {
                if (player.getWorld() == world
                        && player.getLocation().distanceSquared(next) <= 9.0) {
                    player.damage(ctx.damage(2.0));
                    ctx.tag(player, 4000L);
                }
            }
        }
    }

    private Location randomPoint(DisasterContext ctx, World world) {
        int x = ctx.arena().getMinX() + ctx.random().nextInt(
                Math.max(1, ctx.arena().getMaxX() - ctx.arena().getMinX() + 1));
        int z = ctx.arena().getMinZ() + ctx.random().nextInt(
                Math.max(1, ctx.arena().getMaxZ() - ctx.arena().getMinZ() + 1));
        int top = Math.min(ctx.arena().getMaxY(), world.getHighestBlockYAt(x, z) + 6);
        int y = Math.max(ctx.arena().getMinY() + 2, top);
        return new Location(world, x + 0.5, y, z + 0.5);
    }

    private void smash(DisasterContext ctx, World world, Location center) {
        int x = center.getBlockX() + ctx.random().nextInt(-3, 4);
        int y = center.getBlockY() + ctx.random().nextInt(-2, 3);
        int z = center.getBlockZ() + ctx.random().nextInt(-3, 4);
        Location loc = new Location(world, x, y, z);
        if (!ctx.inside(loc)) {
            return;
        }
        Block block = world.getBlockAt(x, y, z);
        Material type = block.getType();
        if (type.isAir() || type == Material.BEDROCK) {
            return;
        }
        BlockData data = block.getBlockData();
        block.setType(Material.AIR, false);
        FallingBlock debris = world.spawnFallingBlock(block.getLocation().add(0.5, 0.2, 0.5), data);
        debris.setDropItem(false);
        debris.setHurtEntities(true);
        debris.setVelocity(new Vector(
                ctx.random().nextDouble(-0.6, 0.6),
                0.5 + ctx.random().nextDouble(0.6),
                ctx.random().nextDouble(-0.6, 0.6)));
        EntityTag.tag(debris, EntityTag.ARENA, ctx.arena().getName());
        EntityTag.tag(debris, EntityTag.DISASTER, "debris");
        breakBudget--;
    }
}
