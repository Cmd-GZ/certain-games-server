package com.disaster.disaster.impl;

import com.disaster.disaster.Disaster;
import com.disaster.disaster.DisasterContext;
import com.disaster.disaster.DisasterDef;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.FallingBlock;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

/** 流星雨：岩浆块斜着落下，落地爆炸起火并炸飞方块。 */
public class MeteorShowerDisaster implements Disaster {

    public static final DisasterDef DEF = DisasterDef.of("meteor-shower", "流星雨", 14, 6,
            "rising-lava", "zero-gravity");

    private double dirX;
    private double dirZ;
    private BukkitTask task;
    private int tick;
    private final Set<UUID> meteors = new LinkedHashSet<>();
    private final Set<BlockPos> fires = new LinkedHashSet<>();
    private static final int MAX_FIRES = 400;

    @Override
    public DisasterDef def() {
        return DEF;
    }

    @Override
    public void start(DisasterContext ctx) {
        // 本局的流星统一朝一个随机水平方向飞
        double angle = ctx.random().nextDouble() * Math.PI * 2.0;
        dirX = Math.cos(angle);
        dirZ = Math.sin(angle);
        meteors.clear();
        fires.clear();
        tick = 0;
        ctx.announce("&c&l流星雨 &7正在坠落！");
        task = ctx.repeat(() -> tick(ctx), 1L, 1L);
    }

    @Override
    public void pulse(DisasterContext ctx) {
        int count = Math.max(1, ctx.extraInt("count", 45));
        ctx.stagger(count, 20, amount -> {
            for (int i = 0; i < amount; i++) {
                if (ctx.spawnedCount() >= ctx.entityCap()) {
                    return;
                }
                Location spawn = ctx.skySpawn(12);
                if (spawn == null) {
                    return;
                }
                FallingBlock meteor = spawn.getWorld().spawnFallingBlock(spawn,
                        Material.MAGMA_BLOCK.createBlockData());
                meteor.setDropItem(false);
                meteor.setHurtEntities(true);
                // 斜向下：水平漂移与下落速度都可配，默认能看出明显倾角
                double drift = Math.max(0.0, ctx.extraDouble("drift-speed", 0.6));
                double fall = Math.max(0.2, ctx.extraDouble("fall-speed", 0.8));
                meteor.setVelocity(new Vector(
                        dirX * drift,
                        -(fall + ctx.random().nextDouble(0.3)),
                        dirZ * drift));
                ctx.track(meteor);
                meteors.add(meteor.getUniqueId());
            }
        });
    }

    @Override
    public void stop(DisasterContext ctx) {
        if (task != null) {
            task.cancel();
            task = null;
        }
        for (UUID id : new ArrayList<>(meteors)) {
            Entity entity = Bukkit.getEntity(id);
            if (entity != null) {
                entity.remove();
            }
            ctx.untrack(id);
        }
        meteors.clear();
        clearFires(ctx);
    }

    /** 每 tick 检查流星是否落地：一落地就炸，本身不再变成岩浆块。 */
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
        tick++;
        Iterator<UUID> iterator = meteors.iterator();
        while (iterator.hasNext()) {
            UUID id = iterator.next();
            Entity entity = Bukkit.getEntity(id);
            if (!(entity instanceof FallingBlock meteor) || !meteor.isValid()) {
                iterator.remove();
                ctx.untrack(id);
                continue;
            }
            if (!landed(meteor)) {
                continue;
            }
            Location loc = meteor.getLocation();
            iterator.remove();
            ctx.untrack(id);
            meteor.remove();
            if (!ctx.inside(loc)) {
                continue;
            }
            world.createExplosion(loc, ctx.power(4.0f), true, true);
            ignite(ctx, world, loc);
            for (Player player : ctx.alive()) {
                if (player.getWorld() == world
                        && player.getLocation().distanceSquared(loc) <= 64.0) {
                    ctx.tag(player, 6000L);
                }
            }
        }
        if (tick % 5 == 0) {
            maintainFires(ctx, world);
        }
    }

    /** 冲击点周围点几把火，火不会自己灭（每 5 tick 补回被烧掉的）。 */
    private void ignite(DisasterContext ctx, World world, Location center) {
        for (int i = 0; i < 16 && fires.size() < MAX_FIRES; i++) {
            int x = center.getBlockX() + ctx.random().nextInt(-4, 5);
            int z = center.getBlockZ() + ctx.random().nextInt(-4, 5);
            int top = world.getHighestBlockYAt(x, z);
            if (top < ctx.arena().getMinY() || top >= ctx.arena().getMaxY()) {
                continue;
            }
            Location fireLoc = new Location(world, x, top + 1, z);
            if (!ctx.inside(fireLoc) || !world.getBlockAt(x, top, z).getType().isSolid()) {
                continue;
            }
            Block fire = fireLoc.getBlock();
            if (!fire.getType().isAir()) {
                continue;
            }
            fire.setType(Material.FIRE, false);
            fires.add(BlockPos.of(fireLoc));
        }
    }

    private void maintainFires(DisasterContext ctx, World world) {
        Iterator<BlockPos> iterator = fires.iterator();
        while (iterator.hasNext()) {
            BlockPos key = iterator.next();
            Block fire = key.in(world);
            if (fire == null) {
                iterator.remove();
                continue;
            }
            Block below = world.getBlockAt(fire.getX(), fire.getY() - 1, fire.getZ());
            if (!below.getType().isSolid()) {
                iterator.remove();
                continue;
            }
            if (fire.getType() == Material.FIRE) {
                continue;
            }
            if (!fire.getType().isAir()) {
                // 被水/方块盖住了，不再补
                iterator.remove();
                continue;
            }
            // 玩家在附近说明是被打灭的，尊重玩家操作；没人靠近才当成自然熄灭补回来
            boolean playerNear = false;
            for (Player player : ctx.alive()) {
                if (player.getWorld() == world
                        && player.getLocation().distanceSquared(fire.getLocation()) <= 64.0) {
                    playerNear = true;
                    break;
                }
            }
            if (playerNear) {
                iterator.remove();
                continue;
            }
            fire.setType(Material.FIRE, false);
        }
    }

    private void clearFires(DisasterContext ctx) {
        World world = ctx.arena().getWorld();
        if (world != null) {
            for (BlockPos key : fires) {
                Block fire = key.in(world);
                if (fire != null && fire.getType() == Material.FIRE) {
                    fire.setType(Material.AIR, false);
                }
            }
        }
        fires.clear();
    }


    private static boolean landed(FallingBlock meteor) {
        if (meteor.isOnGround() || meteor.isInWater() || meteor.isInLava()) {
            return true;
        }
        Location below = meteor.getLocation().subtract(0.0, 0.3, 0.0);
        return below.getBlock().getType().isSolid();
    }
}
