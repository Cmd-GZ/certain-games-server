package com.disaster.disaster.impl;

import com.disaster.disaster.Disaster;
import com.disaster.disaster.DisasterContext;
import com.disaster.disaster.DisasterDef;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.entity.Sheep;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;

public class ExplosiveSheepDisaster implements Disaster {

    public static final DisasterDef DEF = DisasterDef.of("explosive-sheep", "爆炸羊", 15, 6,
            "zombie-horde");

    private final List<UUID> sheepIds = new ArrayList<>();
    private int timer;


    @Override
    public DisasterDef def() {
        return DEF;
    }

    @Override
    public void start(DisasterContext ctx) {
        timer = 0;
        ctx.announce("&f&l爆炸羊 &7混进了场地，别靠太近！");
        spawnSheep(ctx, Math.max(1, ctx.extraInt("count", 10)));
    }

    @Override
    public void pulse(DisasterContext ctx) {
        timer++;
        if (timer % 3 == 0) {
            int missing = Math.max(1, ctx.extraInt("count", 10)) - sheepIds.size();
            if (missing > 0) {
                spawnSheep(ctx, missing);
            }
        }
        Iterator<UUID> it = sheepIds.iterator();
        while (it.hasNext()) {
            UUID id = it.next();
            org.bukkit.entity.Entity entity = org.bukkit.Bukkit.getEntity(id);
            if (!(entity instanceof Sheep)) {
                it.remove();
                continue;
            }
            Sheep sheep = (Sheep) entity;
            Player near = null;
            for (Player player : ctx.alive()) {
                if (player.getWorld() == sheep.getWorld()
                        && player.getLocation().distanceSquared(sheep.getLocation()) <= 9.0) {
                    near = player;
                    break;
                }
            }
            if (near == null) {
                continue;
            }
            Location loc = sheep.getLocation();
            sheep.getWorld().createExplosion(loc, ctx.power(2.5f), false, true, sheep);
            sheep.remove();
            ctx.untrack(id);
            it.remove();
            for (Player player : ctx.alive()) {
                if (player.getWorld() == loc.getWorld()
                        && player.getLocation().distanceSquared(loc) <= 12.0) {
                    player.damage(ctx.damage(5.0));
                    ctx.tag(player, 5000L);
                }
            }
        }
    }

    private void spawnSheep(DisasterContext ctx, int count) {
        if (ctx.spawnedCount() + count > ctx.entityCap()) {
            return;
        }
        for (int i = 0; i < count; i++) {
            // 全场上随机生成，不扎堆在玩家脚下
            Location ground = ctx.randomGround(3.0);
            if (ground == null) {
                return;
            }
            Sheep sheep = ground.getWorld().spawn(ground, Sheep.class);
            sheep.setRemoveWhenFarAway(true);
            ctx.track(sheep);
            sheepIds.add(sheep.getUniqueId());
        }
    }
}
