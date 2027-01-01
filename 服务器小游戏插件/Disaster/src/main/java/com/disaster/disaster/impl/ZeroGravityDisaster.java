package com.disaster.disaster.impl;

import com.disaster.disaster.Disaster;
import com.disaster.disaster.DisasterContext;
import com.disaster.disaster.DisasterDef;
import org.bukkit.entity.Player;

public class ZeroGravityDisaster implements Disaster {

    public static final DisasterDef DEF = DisasterDef.of("zero-gravity", "零重力", 15, 6,
            "anvil-rain", "tornado", "meteor-shower");

    @Override
    public DisasterDef def() {
        return DEF;
    }

    @Override
    public void start(DisasterContext ctx) {
        for (Player player : ctx.alive()) {
            ctx.noGravity(player, true);
            ctx.allowFlight(player, true);
        }
        ctx.announce("&d&l零重力 &7——你飘起来了！");
    }

    @Override
    public void pulse(DisasterContext ctx) {
        for (Player player : ctx.alive()) {
            ctx.noGravity(player, true);
            ctx.allowFlight(player, true);
        }
    }

    @Override
    public void stop(DisasterContext ctx) {
        for (Player player : ctx.alive()) {
            ctx.noGravity(player, false);
            ctx.allowFlight(player, false);
        }
    }
}
