package com.disaster.disaster.impl;

import com.disaster.disaster.Disaster;
import com.disaster.disaster.DisasterContext;
import com.disaster.disaster.DisasterDef;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffectType;

public class HeatwaveDisaster implements Disaster {

    public static final DisasterDef DEF = DisasterDef.of("heatwave", "SCP-001 破晓之时", 15, 6,
            "blizzard", "acid-rain");

    private int timer;

    @Override
    public DisasterDef def() {
        return DEF;
    }

    @Override
    public void start(DisasterContext ctx) {
        timer = 0;
        ctx.announce("&6&lSCP-001 破晓之时 &7席卷全场，快找地方躲！");
    }

    @Override
    public void pulse(DisasterContext ctx) {
        timer++;
        for (Player player : ctx.alive()) {
            player.setFireTicks(Math.max(player.getFireTicks(), 50));
            ctx.effect(player, PotionEffectType.HUNGER, 3, 0);
            if (timer % 2 == 0) {
                player.damage(ctx.damage(1.0));
                ctx.tag(player, 4000L);
            }
        }
    }
}
