package com.disaster.disaster.impl;

import com.disaster.disaster.Disaster;
import com.disaster.disaster.DisasterContext;
import com.disaster.disaster.DisasterDef;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * 龙卷风：沿途卷碎方块，靠近的玩家被直接吸上天（只升不推）。
 * 风柱本体由旋转的灰色玻璃方块实体 + 被卷起的方块碎片 + 粒子拼成。
 */
public class TornadoDisaster implements Disaster {

    public static final DisasterDef DEF = DisasterDef.of("tornado", "龙卷风", 15, 7,
            "zero-gravity");

    private static final Material FUNNEL_MATERIAL = Material.GRAY_STAINED_GLASS;
    private static final int FUNNEL_PIECES = 16;
    private static final int MAX_DEBRIS = 64;

    /** 一个绕风柱螺旋上升的方块实体。 */
    private static final class Orbiter {
        final Entity entity;
        final boolean debris;
        double angle;
        double progress;
        double spin;
        double rise;

        Orbiter(Entity entity, boolean debris, double angle, double progress,
                double spin, double rise) {
            this.entity = entity;
            this.debris = debris;
            this.angle = angle;
            this.progress = progress;
            this.spin = spin;
            this.rise = rise;
        }
    }

    private Location center;
    private double dirX;
    private double dirZ;
    private int turnIn;
    private int tick;
    private BukkitTask task;
    private final List<Orbiter> orbiters = new ArrayList<>();
    private final Set<UUID> lifted = new LinkedHashSet<>();
    private final java.util.Map<UUID, Long> thrownUntil = new java.util.HashMap<>();

    @Override
    public DisasterDef def() {
        return DEF;
    }

    @Override
    public void start(DisasterContext ctx) {
        // 场上随机地面点落地，不在玩家脚底生成
        center = ctx.randomGround(4.0);
        dirX = ctx.random().nextDouble(-1.0, 1.0);
        dirZ = ctx.random().nextDouble(-1.0, 1.0);
        turnIn = 3 + ctx.random().nextInt(3);
        tick = 0;
        lifted.clear();
        thrownUntil.clear();
        orbiters.clear();
        spawnFunnel(ctx);
        task = ctx.repeat(() -> tickOrbiters(ctx), 1L, 1L);
        ctx.announce("&7&l龙卷风 &7登陆了！");
    }

    @Override
    public void pulse(DisasterContext ctx) {
        if (center == null) {
            return;
        }
        // 时不时换个方向，走出不规则的随机路线
        if (--turnIn <= 0) {
            double angle = ctx.random().nextDouble(Math.PI * 2.0);
            dirX = Math.cos(angle);
            dirZ = Math.sin(angle);
            turnIn = 3 + ctx.random().nextInt(3);
        }
        center = center.clone().add(dirX * 1.5, 0.0, dirZ * 1.5);
        if (!ctx.inside(center)) {
            dirX = -dirX;
            dirZ = -dirZ;
            center = center.clone().add(dirX * 3.0, 0.0, dirZ * 3.0);
        }
        breakAlongPath(ctx);
    }

    @Override
    public void stop(DisasterContext ctx) {
        if (task != null) {
            task.cancel();
            task = null;
        }
        for (Orbiter orbiter : orbiters) {
            UUID id = orbiter.entity.getUniqueId();
            if (orbiter.entity.isValid()) {
                orbiter.entity.remove();
            }
            ctx.untrack(id);
        }
        orbiters.clear();
        lifted.clear();
    }

    // ---------- 风柱外观 ----------

    private void spawnFunnel(DisasterContext ctx) {
        World world = center.getWorld();
        if (world == null) {
            return;
        }
        BlockData glass = FUNNEL_MATERIAL.createBlockData();
        for (int i = 0; i < FUNNEL_PIECES; i++) {
            spawnPiece(ctx, glass, ctx.random().nextDouble(Math.PI * 2.0),
                    i / (double) FUNNEL_PIECES,
                    0.15 + ctx.random().nextDouble(0.08),
                    0.010 + ctx.random().nextDouble(0.006), false);
        }
    }

    /** 每 tick 推进所有方块实体：绕轴旋转 + 螺旋上升，玻璃到顶回到柱底，碎片到顶消失。 */
    private void tickOrbiters(DisasterContext ctx) {
        if (!ctx.arena().isLive()) {
            if (task != null) {
                task.cancel();
                task = null;
            }
            return;
        }
        World world = center == null ? null : center.getWorld();
        if (world == null) {
            return;
        }
        tick++;
        Iterator<Orbiter> iterator = orbiters.iterator();
        while (iterator.hasNext()) {
            Orbiter orbiter = iterator.next();
            if (!orbiter.entity.isValid()) {
                ctx.untrack(orbiter.entity.getUniqueId());
                iterator.remove();
                continue;
            }
            orbiter.angle += orbiter.spin;
            orbiter.progress += orbiter.rise;
            if (orbiter.progress >= 1.0) {
                if (orbiter.debris) {
                    UUID id = orbiter.entity.getUniqueId();
                    orbiter.entity.remove();
                    ctx.untrack(id);
                    iterator.remove();
                    continue;
                }
                orbiter.progress -= 1.0;
            }
            orbiter.entity.teleport(
                    orbitLocation(world, orbiter.angle, orbiter.progress));
        }
        if (tick % 2 == 0) {
            drawParticles(world);
        }
        tickLift(ctx, world);
    }

    private Location orbitLocation(World world, double angle, double progress) {
        double radius = 1.2 + progress * 3.8;
        return new Location(world,
                center.getX() + Math.cos(angle) * radius,
                center.getY() + progress * 11.0,
                center.getZ() + Math.sin(angle) * radius,
                (float) Math.toDegrees(angle), 0.0f);
    }

    private void spawnPiece(DisasterContext ctx, BlockData data, double angle, double progress,
                            double spin, double rise, boolean debris) {
        World world = center.getWorld();
        if (world == null) {
            return;
        }
        BlockDisplay display = world.spawn(orbitLocation(world, angle, progress),
                BlockDisplay.class, entity -> {
                    entity.setBlock(data);
                    entity.setBillboard(Display.Billboard.FIXED);
                    entity.setTeleportDuration(1);
                    entity.setPersistent(false);
                });
        ctx.track(display);
        orbiters.add(new Orbiter(display, debris, angle, progress, spin, rise));
    }

    private void drawParticles(World world) {
        int points = 18;
        for (int i = 0; i < points; i++) {
            double t = i / (double) points;
            double angle = tick * 0.25 + t * Math.PI * 4.0;
            double radius = 1.2 + t * 3.8;
            double x = center.getX() + Math.cos(angle) * radius;
            double z = center.getZ() + Math.sin(angle) * radius;
            double y = center.getY() + t * 11.0;
            world.spawnParticle(Particle.CLOUD, x, y, z, 1, 0.08, 0.08, 0.08, 0.0);
            if (i % 4 == 0) {
                world.spawnParticle(Particle.SMOKE, x, y, z, 1, 0.05, 0.05, 0.05, 0.01);
            }
        }
        world.spawnParticle(Particle.POOF, center.getX(), center.getY() + 0.2, center.getZ(),
                10, 2.5, 0.2, 2.5, 0.02);
    }

    // ---------- 破坏与吸人 ----------

    /** 沿途把半径内的方块卷成螺旋飞舞的碎片实体。 */
    private void breakAlongPath(DisasterContext ctx) {
        World world = center.getWorld();
        if (world == null) {
            return;
        }
        int budget = Math.max(1, ctx.extraInt("blocks-per-pulse", 24));
        int radius = Math.max(1, ctx.extraInt("break-radius", 3));
        int columns = Math.max(1, ctx.extraInt("break-height", 12));
        int baseY = Math.max(ctx.arena().getMinY(), center.getBlockY() - 1);
        int attempts = budget * 6;
        while (budget > 0 && attempts-- > 0) {
            if (debrisCount() >= MAX_DEBRIS) {
                return;
            }
            int dx = ctx.random().nextInt(-radius, radius + 1);
            int dz = ctx.random().nextInt(-radius, radius + 1);
            if (dx * dx + dz * dz > radius * radius) {
                continue;
            }
            int y = baseY + ctx.random().nextInt(columns);
            Block block = world.getBlockAt(center.getBlockX() + dx, y, center.getBlockZ() + dz);
            if (!ctx.inside(block.getLocation())) {
                continue;
            }
            Material type = block.getType();
            if (type.isAir() || type == Material.BEDROCK) {
                continue;
            }
            BlockData data = block.getBlockData();
            block.setType(Material.AIR, false);
            spawnPiece(ctx, data,
                    ctx.random().nextDouble(Math.PI * 2.0),
                    ctx.random().nextDouble(0.0, 0.15),
                    0.18 + ctx.random().nextDouble(0.10),
                    0.020 + ctx.random().nextDouble(0.012), true);
            budget--;
        }
    }

    private int debrisCount() {
        int count = 0;
        for (Orbiter orbiter : orbiters) {
            if (orbiter.debris) {
                count++;
            }
        }
        return count;
    }

    /** 靠近的玩家被竖直吸到天上，到了上限高度就被朝外甩出去。 */
    private void tickLift(DisasterContext ctx, World world) {
        double radius = Math.max(2.0, ctx.extraDouble("pull-radius", 6.0));
        double rise = Math.max(0.05, ctx.extraDouble("lift-speed", 0.55));
        double maxLift = Math.max(1.0, ctx.extraDouble("max-lift", 12.0));
        double throwPower = Math.max(0.1, ctx.extraDouble("throw-power", 1.0));
        long now = System.currentTimeMillis();
        Set<UUID> inside = new HashSet<>();
        for (Player player : ctx.alive()) {
            if (player.getWorld() != world) {
                continue;
            }
            UUID id = player.getUniqueId();
            Long until = thrownUntil.get(id);
            if (until != null && now < until) {
                continue;
            }
            double dx = player.getLocation().getX() - center.getX();
            double dz = player.getLocation().getZ() - center.getZ();
            double distSq = dx * dx + dz * dz;
            if (distSq > radius * radius) {
                continue;
            }
            inside.add(id);
            double height = player.getLocation().getY() - center.getY();
            if (height >= maxLift) {
                throwOut(ctx, player, dx, dz, throwPower);
                lifted.remove(id);
                thrownUntil.put(id, now + 3000L);
                continue;
            }
            lifted.add(id);
            // 长时间离地会被原版反飞行踢出，先放开飞行权限
            ctx.allowFlight(player, true);
            ctx.noGravity(player, true);
            player.setVelocity(new Vector(0.0, rise, 0.0));
            ctx.tag(player, 8000L);
        }
        Iterator<UUID> iterator = lifted.iterator();
        while (iterator.hasNext()) {
            UUID id = iterator.next();
            if (inside.contains(id)) {
                continue;
            }
            iterator.remove();
            Player player = Bukkit.getPlayer(id);
            if (player != null && ctx.arena().isInGame(id)) {
                ctx.noGravity(player, false);
            }
        }
        thrownUntil.entrySet().removeIf(entry -> entry.getValue() < now);
    }

    /** 朝远离风柱的方向甩出去，恢复重力自由落体。 */
    private void throwOut(DisasterContext ctx, Player player, double dx, double dz,
                          double power) {
        double dist = Math.sqrt(dx * dx + dz * dz);
        double nx;
        double nz;
        if (dist < 0.01) {
            double angle = ctx.random().nextDouble(Math.PI * 2.0);
            nx = Math.cos(angle);
            nz = Math.sin(angle);
        } else {
            nx = dx / dist;
            nz = dz / dist;
        }
        // 加一点随机偏转，避免所有人被甩向同一条线
        double offset = ctx.random().nextDouble(-0.5, 0.5);
        double cos = Math.cos(offset);
        double sin = Math.sin(offset);
        double vx = nx * cos - nz * sin;
        double vz = nx * sin + nz * cos;
        ctx.noGravity(player, false);
        player.setVelocity(new Vector(vx * power, 0.35, vz * power));
        ctx.tag(player, 8000L);
    }
}
