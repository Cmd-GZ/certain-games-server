package com.disaster.disaster.impl;

import com.disaster.disaster.Disaster;
import com.disaster.disaster.DisasterContext;
import com.disaster.disaster.DisasterDef;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.util.Vector;

import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

public class TntRainDisaster implements Disaster {

    public static final DisasterDef DEF = DisasterDef.of("tnt-rain", "TNT 雨", 12, 10,
            "rising-lava", "floor-is-lava");

    /** 落地后才点燃的 TNT（外部 UUID 集合，落地后设 0.5 秒引信）。 */
    private final Set<UUID> falling = new LinkedHashSet<>();

    @Override
    public DisasterDef def() {
        return DEF;
    }

    @Override
    public void start(DisasterContext ctx) {
        falling.clear();
        ctx.announce("&c&lTNT 雨 &7从天而降！");
    }

    @Override
    public void pulse(DisasterContext ctx) {
        igniteLanded(ctx);

        int count = Math.max(1, ctx.extraInt("count", 30));
        ctx.stagger(count, 20, amount -> {
            for (int i = 0; i < amount; i++) {
                if (ctx.spawnedCount() >= ctx.entityCap()) {
                    return;
                }
                // 全场随机落点，避免人少时全挤在一个人附近
                Location spawn = ctx.skySpawn(10);
                if (spawn == null) {
                    return;
                }
                spawn.add(0.0, ctx.random().nextDouble(5.0), 0.0);
                TNTPrimed tnt = spawn.getWorld().spawn(spawn, TNTPrimed.class);
                // 长引信：保证不会在半空爆炸；落地点燃由 igniteLanded 负责
                tnt.setFuseTicks(600);
                tnt.setYield(ctx.power(4.0f));
                tnt.setVelocity(new Vector(0.0, -0.5, 0.0));
                ctx.track(tnt);
                falling.add(tnt.getUniqueId());
            }
        });
    }

    /** 每秒检查一次：落地的 TNT 改成 0.5 秒引信。 */
    private void igniteLanded(DisasterContext ctx) {
        Iterator<UUID> it = falling.iterator();
        while (it.hasNext()) {
            UUID id = it.next();
            org.bukkit.entity.Entity entity = Bukkit.getEntity(id);
            if (!(entity instanceof TNTPrimed tnt)) {
                it.remove();
                continue;
            }
            if (!landed(tnt)) {
                continue;
            }
            tnt.setFuseTicks(Math.max(1, ctx.extraInt("fuse-ticks", 40)));
            it.remove();
        }
    }

    private static boolean landed(TNTPrimed tnt) {
        if (tnt.isOnGround() || tnt.isInWater() || tnt.isInLava()) {
            return true;
        }
        Location below = tnt.getLocation().subtract(0.0, 0.2, 0.0);
        return below.getBlock().getType().isSolid();
    }
}
