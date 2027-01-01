package com.disaster.disaster.impl;

import com.disaster.disaster.Disaster;
import com.disaster.disaster.DisasterContext;
import com.disaster.disaster.DisasterDef;
import org.bukkit.Particle;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffectType;

public class BlizzardDisaster implements Disaster {

    public static final DisasterDef DEF = DisasterDef.of("blizzard", "暴风雪", 15, 7,
            "heatwave", "floor-is-lava");

    private int timer;

    @Override
    public DisasterDef def() {
        return DEF;
    }

    @Override
    public void start(DisasterContext ctx) {
        timer = 0;
        ctx.announce("&b&l暴风雪 &7来袭，注意保暖！");
    }

    @Override
    public void pulse(DisasterContext ctx) {
        timer++;
        for (Player player : ctx.alive()) {
            player.getWorld().spawnParticle(Particle.SNOWFLAKE,
                    player.getLocation().add(0.0, 1.0, 0.0), 30, 3.0, 2.0, 3.0, 0.02);
            ctx.effect(player, PotionEffectType.SLOWNESS, 3, 1);
            if (timer % 3 == 0) {
                player.damage(ctx.damage(1.0));
                ctx.tag(player, 4000L);
            }
        }
    }
}
