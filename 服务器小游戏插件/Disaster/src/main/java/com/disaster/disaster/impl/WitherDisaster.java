package com.disaster.disaster.impl;

import com.disaster.disaster.Disaster;
import com.disaster.disaster.DisasterContext;
import com.disaster.disaster.DisasterDef;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wither;

public class WitherDisaster implements Disaster {

    public static final DisasterDef DEF = DisasterDef.of("wither", "凋灵", 15, 4,
            "zombie-horde", "pillager-invasion");

    @Override
    public DisasterDef def() {
        return DEF;
    }

    @Override
    public void start(DisasterContext ctx) {
        Location base = ctx.randomGround(4.0);
        if (base == null) {
            return;
        }
        int witherCount = Math.max(1, ctx.alive().size() / 2);
        for (int i = 0; i < witherCount; i++) {
            if (ctx.spawnedCount() >= ctx.entityCap()) {
                break;
            }
            Player target = ctx.randomAlive();
            Location ground = target != null ? ctx.blindSpawn(target, 10.0, 20.0) : null;
            Location spawn;
            if (ground != null) {
                spawn = ground.clone().add(0.0, 8.0, 0.0);
            } else {
                spawn = base.clone().add(
                        ctx.random().nextDouble(-8.0, 8.0),
                        8.0 + ctx.random().nextDouble(4.0),
                        ctx.random().nextDouble(-8.0, 8.0));
            }
            Wither wither = spawn.getWorld().spawn(spawn, Wither.class);
            wither.setHealth(Math.min(60.0, wither.getMaxHealth()));
            wither.setRemoveWhenFarAway(true);
            if (target != null) {
                wither.setTarget(target);
            }
            ctx.track(wither);
        }
        ctx.announce("&8&l凋灵 &7降临了！");
    }

    @Override
    public void pulse(DisasterContext ctx) {
        Player nearest = null;
        double best = Double.MAX_VALUE;
        for (Player player : ctx.alive()) {
            for (org.bukkit.entity.Entity entity : player.getWorld().getNearbyEntities(
                    player.getLocation(), 32, 32, 32)) {
                if (entity instanceof Wither && entity.getUniqueId() != null) {
                    Wither wither = (Wither) entity;
                    double dist = wither.getLocation().distanceSquared(player.getLocation());
                    if (dist < best) {
                        best = dist;
                        nearest = player;
                    }
                }
            }
        }
        if (nearest != null) {
            for (org.bukkit.entity.Entity entity : nearest.getWorld().getNearbyEntities(
                    nearest.getLocation(), 32, 32, 32)) {
                if (entity instanceof Wither) {
                    ((Wither) entity).setTarget(nearest);
                }
            }
        }
    }
}
