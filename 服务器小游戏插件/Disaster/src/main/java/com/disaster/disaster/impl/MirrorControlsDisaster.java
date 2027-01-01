package com.disaster.disaster.impl;

import com.disaster.disaster.Disaster;
import com.disaster.disaster.DisasterContext;
import com.disaster.disaster.DisasterDef;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerMoveEvent;

public class MirrorControlsDisaster implements Disaster {

    public static final DisasterDef DEF = DisasterDef.party("mirror-controls", "镜像操作", 15, 4);

    @Override
    public DisasterDef def() {
        return DEF;
    }

    @Override
    public void start(DisasterContext ctx) {
        ctx.announce("&5&l镜像操作 &7——前后左右全部反转！");
        ctx.setMoveHook(event -> {
            Player player = event.getPlayer();
            if (!ctx.arena().isAlive(player.getUniqueId())) {
                return;
            }
            Location from = event.getFrom();
            Location to = event.getTo();
            if (to == null) {
                return;
            }
            double dx = from.getX() - to.getX();
            double dz = from.getZ() - to.getZ();
            Location mirrored = to.clone().add(dx * 2.0, 0.0, dz * 2.0);
            event.setTo(mirrored);
        });
    }

    @Override
    public void pulse(DisasterContext ctx) {
    }

    @Override
    public void stop(DisasterContext ctx) {
        ctx.arena().clearHooks(ctx);
    }
}
