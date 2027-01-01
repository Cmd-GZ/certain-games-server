package com.disaster.disaster.impl;

import com.disaster.disaster.Disaster;
import com.disaster.disaster.DisasterContext;
import com.disaster.disaster.DisasterDef;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffectType;

/** 停电：全场玩家失明，视野一片黑暗。 */
public class BlackoutDisaster implements Disaster {

    public static final DisasterDef DEF = DisasterDef.of("blackout", "停电", 15, 6);

    @Override
    public DisasterDef def() {
        return DEF;
    }

    @Override
    public void start(DisasterContext ctx) {
        ctx.announce("&0&l停电 &7——一片漆黑，只能靠记忆躲灾难了！");
        for (Player player : ctx.alive()) {
            ctx.effect(player, PotionEffectType.BLINDNESS, 4, 0);
        }
    }

    @Override
    public void pulse(DisasterContext ctx) {
        // 每秒续一次失明，保证整段灾难期间都黑
        for (Player player : ctx.alive()) {
            ctx.effect(player, PotionEffectType.BLINDNESS, 4, 0);
        }
    }

    @Override
    public void stop(DisasterContext ctx) {
        for (Player player : ctx.arena().onlinePlayers()) {
            player.removePotionEffect(PotionEffectType.BLINDNESS);
        }
    }
}
