package com.disaster.disaster.impl;

import com.disaster.disaster.Disaster;
import com.disaster.disaster.DisasterContext;
import com.disaster.disaster.DisasterDef;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.WeatherType;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;

/**
 * 酸雨：露天玩家持续掉血（不再中毒），露天方块被随机、逐个侵蚀。
 * 下雨时在玩家周围补一层云粒子模拟雾气。
 */
public class AcidRainDisaster implements Disaster {

    public static final DisasterDef DEF = DisasterDef.of("acid-rain", "酸雨", 15, 6,
            "heatwave");

    @Override
    public DisasterDef def() {
        return DEF;
    }

    @Override
    public void start(DisasterContext ctx) {
        for (Player player : ctx.alive()) {
            ctx.weather(player, WeatherType.DOWNFALL);
        }
        ctx.announce("&a&l酸雨 &7正在腐蚀一切！");
    }

    @Override
    public void pulse(DisasterContext ctx) {
        World world = ctx.arena().getWorld();
        if (world == null) {
            return;
        }
        for (Player player : ctx.alive()) {
            ctx.weather(player, WeatherType.DOWNFALL);
            Location loc = player.getLocation();
            if (loc.getWorld() == null) {
                continue;
            }
            // the_void 群系不会渲染降雨；把玩家周围一圈强制成平原，配合 setPlayerWeather 才会真的下雨
            int bx = loc.getBlockX();
            int by = loc.getBlockY();
            int bz = loc.getBlockZ();
            for (int x = bx - 8; x <= bx + 8; x++) {
                for (int z = bz - 8; z <= bz + 8; z++) {
                    world.setBiome(x, by, z, org.bukkit.block.Biome.PLAINS);
                    world.setBiome(x, by + 8, z, org.bukkit.block.Biome.PLAINS);
                }
            }
            // 雨滴 + 雾气
            world.spawnParticle(Particle.RAIN,
                    loc.clone().add(0.0, 6.0, 0.0), 30, 3.0, 1.5, 3.0, 0.0);
            world.spawnParticle(Particle.FALLING_WATER,
                    loc.clone().add(0.0, 4.0, 0.0), 18, 2.5, 1.0, 2.5, 0.0);
            world.spawnParticle(Particle.CLOUD,
                    loc.clone().add(0.0, 1.5, 0.0), 12, 3.5, 0.8, 3.5, 0.01);
            world.spawnParticle(Particle.CAMPFIRE_COSY_SMOKE,
                    loc.clone().add(0.0, 0.8, 0.0), 4, 3.0, 0.4, 3.0, 0.0);

            // 只有头上没有遮挡（露天）才会被酸雨淋到
            if (world.getHighestBlockYAt(loc) > loc.getBlockY()) {
                continue;
            }
            player.damage(ctx.damage(ctx.extraDouble("damage-per-second", 1.0)));
            ctx.tag(player, 4000L);
        }
        erode(ctx, world);
    }

    /** 每秒随机侵蚀一批露天方块（每列最顶上的那一块）。 */
    private void erode(DisasterContext ctx, World world) {
        int count = Math.max(0, ctx.extraInt("erode-per-second", 8));
        for (int i = 0; i < count; i++) {
            int x = ctx.arena().getMinX() + ctx.random().nextInt(
                    Math.max(1, ctx.arena().getMaxX() - ctx.arena().getMinX() + 1));
            int z = ctx.arena().getMinZ() + ctx.random().nextInt(
                    Math.max(1, ctx.arena().getMaxZ() - ctx.arena().getMinZ() + 1));
            int y = world.getHighestBlockYAt(x, z);
            Location loc = new Location(world, x, y, z);
            if (!ctx.inside(loc)) {
                continue;
            }
            Block block = world.getBlockAt(x, y, z);
            Material type = block.getType();
            if (type.isAir() || type == Material.BEDROCK || type == Material.WATER
                    || type == Material.LAVA) {
                continue;
            }
            world.spawnParticle(Particle.HAPPY_VILLAGER,
                    loc.clone().add(0.5, 0.6, 0.5), 8, 0.3, 0.3, 0.3, 0.0);
            block.setType(Material.AIR, false);
        }
    }
}
