package com.disaster.disaster.impl;

import com.disaster.disaster.Disaster;
import com.disaster.disaster.DisasterContext;
import com.disaster.disaster.DisasterDef;
import org.bukkit.Location;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Pillager;
import org.bukkit.entity.Ravager;
import org.bukkit.entity.Vindicator;
import org.bukkit.entity.Player;

public class PillagerInvasionDisaster implements Disaster {

    public static final DisasterDef DEF = DisasterDef.of("pillager-invasion", "掠夺者入侵", 18, 6,
            "zombie-horde", "wither");

    private int timer;

    @Override
    public DisasterDef def() {
        return DEF;
    }

    @Override
    public void start(DisasterContext ctx) {
        timer = 0;
        ctx.announce("&4&l掠夺者 &7入侵了场地！");
        spawnWave(ctx);
    }

    @Override
    public void pulse(DisasterContext ctx) {
        timer++;
        if (timer % 4 == 0) {
            spawnWave(ctx);
        }
    }

    /** 每波给每名存活玩家身边刷 5 个。 */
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
                int roll = ctx.random().nextInt(10);
                org.bukkit.entity.Mob mob;
                if (roll == 0) {
                    mob = ground.getWorld().spawn(ground, Ravager.class);
                } else if (roll < 4) {
                    mob = ground.getWorld().spawn(ground, Vindicator.class);
                } else {
                    mob = ground.getWorld().spawn(ground, Pillager.class);
                }
                mob.setTarget(target);
                mob.setRemoveWhenFarAway(true);
                ctx.track(mob);
            }
        }
    }
}
