package com.disaster.disaster.impl;

import com.disaster.disaster.Disaster;
import com.disaster.disaster.DisasterContext;
import com.disaster.disaster.DisasterDef;
import com.disaster.util.ArenaBorder;
import org.bukkit.Location;
import org.bukkit.WorldBorder;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** 缩圈：方形安全区与世界边界一起向内收缩，边界每秒平滑过渡。 */
public class ShrinkingBorderDisaster implements Disaster {

    public static final DisasterDef DEF = DisasterDef.of("shrinking-border", "缩圈", 20, 7,
            "rising-flood", "rising-lava", "sinkhole");

    private double centerX;
    private double centerZ;
    private double size;
    private final Map<UUID, WorldBorder> borders = new HashMap<>();

    @Override
    public DisasterDef def() {
        return DEF;
    }

    @Override
    public void start(DisasterContext ctx) {
        centerX = (ctx.arena().getMinX() + ctx.arena().getMaxX() + 1) / 2.0;
        centerZ = (ctx.arena().getMinZ() + ctx.arena().getMaxZ() + 1) / 2.0;
        size = Math.max(3, Math.max(ctx.arena().getMaxX() - ctx.arena().getMinX() + 1,
                ctx.arena().getMaxZ() - ctx.arena().getMinZ() + 1));
        borders.clear();
        applyBorder(ctx);
        ctx.announce("&e&l安全区正在收缩！");
    }

    @Override
    public void stop(DisasterContext ctx) {
        for (Player player : ctx.arena().onlinePlayers()) {
            ArenaBorder.apply(player, ctx.arena());
        }
        borders.clear();
    }

    /** 复用同一个边界对象，尺寸变化交给客户端做 1 秒平滑过渡。 */
    private void applyBorder(DisasterContext ctx) {
        for (Player player : ctx.alive()) {
            WorldBorder border = borders.get(player.getUniqueId());
            if (border == null) {
                border = ArenaBorder.create(centerX, centerZ, size);
                ArenaBorder.apply(player, border);
                borders.put(player.getUniqueId(), border);
                continue;
            }
            border.setSize(size, 1L);
        }
    }

    @Override
    public void pulse(DisasterContext ctx) {
        double shrink = Math.max(0.1, ctx.extraDouble("shrink-per-second", 0.4));
        size = Math.max(6.0, size - shrink * 2.0);
        applyBorder(ctx);
        double half = size / 2.0;
        for (Player player : ctx.alive()) {
            Location loc = player.getLocation();
            double dx = Math.abs(loc.getX() - centerX);
            double dz = Math.abs(loc.getZ() - centerZ);
            if (dx <= half && dz <= half) {
                continue;
            }
            player.damage(ctx.damage(2.0));
            ctx.tag(player, 4000L);
            Vector pull = new Vector(centerX - loc.getX(), 0.2, centerZ - loc.getZ())
                    .normalize().multiply(0.6);
            player.setVelocity(pull);
        }
    }
}
