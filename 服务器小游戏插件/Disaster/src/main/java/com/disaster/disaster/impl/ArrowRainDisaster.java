package com.disaster.disaster.impl;

import com.disaster.disaster.Disaster;
import com.disaster.disaster.DisasterContext;
import com.disaster.disaster.DisasterDef;
import org.bukkit.Location;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Arrow;
import org.bukkit.util.Vector;

public class ArrowRainDisaster implements Disaster {

    public static final DisasterDef DEF = DisasterDef.of("arrow-rain", "箭雨", 10, 8);

    @Override
    public DisasterDef def() {
        return DEF;
    }

    @Override
    public void start(DisasterContext ctx) {
        ctx.announce("&f&l箭雨 &7覆盖了场地！");
    }

    @Override
    public void pulse(DisasterContext ctx) {
        int count = Math.max(1, ctx.extraInt("count", 315));
        ctx.stagger(count, 20, amount -> {
            for (int i = 0; i < amount; i++) {
                if (ctx.spawnedCount() >= ctx.entityCap()) {
                    return;
                }
                Location spawn = ctx.skySpawn(2);
                if (spawn == null) {
                    return;
                }
                Arrow arrow = spawn.getWorld().spawnArrow(spawn,
                        new Vector(0.0, -1.0, 0.0), 1.4f, 0.06f);
                arrow.setDamage(2.0);
                arrow.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
                ctx.track(arrow);
            }
        });
    }
}
