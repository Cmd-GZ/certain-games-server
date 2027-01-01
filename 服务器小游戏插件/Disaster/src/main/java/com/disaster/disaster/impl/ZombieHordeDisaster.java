package com.disaster.disaster.impl;

import com.disaster.disaster.Disaster;
import com.disaster.disaster.DisasterContext;
import com.disaster.disaster.DisasterDef;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.entity.Zombie;

public class ZombieHordeDisaster implements Disaster {

    public static final DisasterDef DEF = DisasterDef.of("zombie-horde", "僵尸潮", 18, 7,
            "wither", "pillager-invasion");

    private int timer;

    @Override
    public DisasterDef def() {
        return DEF;
    }

    @Override
    public void start(DisasterContext ctx) {
        timer = 0;
        ctx.announce("&2&l僵尸潮 &7从四面涌来！");
        spawnWave(ctx);
    }

    @Override
    public void pulse(DisasterContext ctx) {
        timer++;
        if (timer % 3 == 0) {
            spawnWave(ctx);
        }
    }

    /** 每波给每名存活玩家身边刷 5 只。 */
    private void spawnWave(DisasterContext ctx) {
        for (Player target : ctx.alive()) {
            int perPlayer = Math.max(1, ctx.extraInt("count", 5));
            for (int i = 0; i < perPlayer; i++) {
                if (ctx.spawnedCount() >= ctx.entityCap()) {
                    return;
                }
                Location ground = ctx.blindSpawn(target, 8.0, 16.0);
                if (ground == null) {
                    ground = ctx.randomGround(3.0);
                }
                if (ground == null) {
                    return;
                }
                Zombie zombie = ground.getWorld().spawn(ground, Zombie.class);
                zombie.setShouldBurnInDay(false);
                zombie.setTarget(target);
                zombie.setRemoveWhenFarAway(true);
                ctx.track(zombie);
            }
        }
    }
}
