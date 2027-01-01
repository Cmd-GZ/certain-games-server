package com.disaster.disaster.impl;

import com.disaster.disaster.Disaster;
import com.disaster.disaster.DisasterContext;
import com.disaster.disaster.DisasterDef;
import com.hub.util.Chat;
import org.bukkit.Location;
import org.bukkit.entity.Player;

public class RedLightGreenLightDisaster implements Disaster {

    public static final DisasterDef DEF = DisasterDef.party("red-light-green-light", "红绿灯", 18, 5,
            "simon-says");

    private boolean red;
    private int timer;

    @Override
    public DisasterDef def() {
        return DEF;
    }

    @Override
    public void start(DisasterContext ctx) {
        red = false;
        timer = 0;
        ctx.announce("&a&l绿灯 &7——可以移动！");
        ctx.setMoveHook(event -> {
            if (!red) {
                return;
            }
            Player player = event.getPlayer();
            if (!ctx.arena().isAlive(player.getUniqueId())) {
                return;
            }
            Location from = event.getFrom();
            Location to = event.getTo();
            if (to == null) {
                return;
            }
            double dx = to.getX() - from.getX();
            double dz = to.getZ() - from.getZ();
            if (dx * dx + dz * dz < 0.03) {
                return;
            }
            player.damage(3.0);
            ctx.tag(player, 5000L);
            event.setTo(from);
        });
    }

    @Override
    public void pulse(DisasterContext ctx) {
        timer++;
        if (timer % 3 != 0) {
            return;
        }
        red = !red;
        for (Player player : ctx.alive()) {
            if (red) {
                Chat.title(player, "&c&l红灯", "&f停下！", 2);
            } else {
                Chat.title(player, "&a&l绿灯", "&f快跑！", 2);
            }
        }
    }

    @Override
    public void stop(DisasterContext ctx) {
        ctx.arena().clearHooks(ctx);
    }
}
