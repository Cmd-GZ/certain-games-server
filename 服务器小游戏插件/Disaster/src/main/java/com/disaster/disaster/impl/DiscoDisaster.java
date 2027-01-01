package com.disaster.disaster.impl;

import com.disaster.disaster.Disaster;
import com.disaster.disaster.DisasterContext;
import com.disaster.disaster.DisasterDef;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** 迪斯科：必须持续移动，停下就每秒扣 0.5 心。 */
public class DiscoDisaster implements Disaster {

    public static final DisasterDef DEF = DisasterDef.of("disco", "迪斯科", 15, 5);

    private final Map<UUID, Location> lastPositions = new HashMap<>();

    @Override
    public DisasterDef def() {
        return DEF;
    }

    @Override
    public void start(DisasterContext ctx) {
        lastPositions.clear();
        ctx.announce("&d&l迪斯科 &7——必须一直移动，停下来就会掉血！");
    }

    @Override
    public void pulse(DisasterContext ctx) {
        double threshold = Math.max(0.2, ctx.extraDouble("move-threshold", 1.0));
        double limitSq = threshold * threshold;
        for (Player player : ctx.alive()) {
            Location now = player.getLocation();
            Location previous = lastPositions.put(player.getUniqueId(), now);
            boolean stayedStill = previous != null
                    && previous.getWorld() == now.getWorld()
                    && previous.distanceSquared(now) < limitSq;
            if (stayedStill) {
                player.damage(ctx.damage(1.0));
                ctx.tag(player, 4000L);
            }
            World world = now.getWorld();
            if (world != null) {
                org.bukkit.Color color = org.bukkit.Color.fromRGB(
                        ctx.random().nextInt(256), ctx.random().nextInt(256),
                        ctx.random().nextInt(256));
                world.spawnParticle(Particle.DUST, now.clone().add(0.0, 1.2, 0.0), 8,
                        0.9, 0.9, 0.9, 0.0, new Particle.DustOptions(color, 1.2f));
                player.playSound(now, Sound.BLOCK_NOTE_BLOCK_PLING,
                        0.6f, 0.8f + ctx.random().nextFloat() * 0.6f);
                player.playSound(now, Sound.BLOCK_NOTE_BLOCK_HAT, 0.4f, 1.0f);
            }
        }
    }
}
