package com.disaster.disaster.impl;

import com.disaster.disaster.Disaster;
import com.disaster.disaster.DisasterContext;
import com.disaster.disaster.DisasterDef;
import com.disaster.util.EntityTag;
import com.hub.util.Chat;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.FallingBlock;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * 雷暴：先在露天玩家脚下、场地最高处和随机位置出现黄色预警粒子，
 * 靠近能听到急促的小声滴答，预警时间到了才落雷。
 */
public class LightningStormDisaster implements Disaster {

    public static final DisasterDef DEF = DisasterDef.of("lightning-storm", "雷暴", 10, 7);

    private static final class Strike {
        final Location loc;
        final int strikeAt;

        Strike(Location loc, int strikeAt) {
            this.loc = loc;
            this.strikeAt = strikeAt;
        }
    }

    private BukkitTask task;
    private final List<Strike> strikes = new ArrayList<>();
    private final Set<UUID> hitRecently = new HashSet<>();
    private int tick;

    @Override
    public DisasterDef def() {
        return DEF;
    }

    @Override
    public void start(DisasterContext ctx) {
        strikes.clear();
        hitRecently.clear();
        tick = 0;
        ctx.announce("&e&l雷暴 &7正在酝酿！注意脚下的落雷。");
        task = ctx.repeat(() -> tick(ctx), 1L, 1L);
    }

    @Override
    public void stop(DisasterContext ctx) {
        if (task != null) {
            task.cancel();
            task = null;
        }
        strikes.clear();
        hitRecently.clear();
    }

    /** 每秒生成一批预警点。 */
    @Override
    public void pulse(DisasterContext ctx) {
        World world = ctx.arena().getWorld();
        if (world == null) {
            return;
        }
        int delay = Math.max(1, ctx.extraInt("marker-seconds", 4)) * 20;
        hitRecently.clear();

        // 露天玩家脚底下
        for (Player player : ctx.alive()) {
            if (player.getWorld() == world && exposed(player.getLocation())) {
                Location under = player.getLocation().clone().subtract(0.0, 1.0, 0.0);
                addStrike(world, under.getBlockX(), under.getBlockZ(), delay);
            }
        }
        // 场地最高处与随机位置
        int count = Math.max(1, ctx.extraInt("count", 10));
        for (int i = 0; i < count; i++) {
            int x = ctx.arena().getMinX() + ctx.random().nextInt(
                    Math.max(1, ctx.arena().getMaxX() - ctx.arena().getMinX() + 1));
            int z = ctx.arena().getMinZ() + ctx.random().nextInt(
                    Math.max(1, ctx.arena().getMaxZ() - ctx.arena().getMinZ() + 1));
            addStrike(world, x, z, delay);
        }
    }

    private void addStrike(World world, int x, int z, int delay) {
        int top = world.getHighestBlockYAt(x, z);
        Location loc = new Location(world, x + 0.5, top + 1.0, z + 0.5);
        strikes.add(new Strike(loc, tick + delay));
    }

    /** 每 tick：画黄色预警粒子、给附近玩家放滴答声，到点落雷。 */
    private void tick(DisasterContext ctx) {
        if (!ctx.arena().isLive()) {
            if (task != null) {
                task.cancel();
                task = null;
            }
            return;
        }
        tick++;
        Iterator<Strike> iterator = strikes.iterator();
        Particle.DustOptions yellow = new Particle.DustOptions(org.bukkit.Color.YELLOW, 1.6f);
        while (iterator.hasNext()) {
            Strike strike = iterator.next();
            World world = strike.loc.getWorld();
            if (world == null) {
                iterator.remove();
                continue;
            }
            if (tick >= strike.strikeAt) {
                iterator.remove();
                strike(ctx, strike.loc);
                continue;
            }
            world.spawnParticle(Particle.DUST, strike.loc, 2,
                    0.25, 0.25, 0.25, 0.0, yellow);
            if (tick % 4 == 0) {
                for (Player player : ctx.alive()) {
                    if (player.getWorld() == world
                            && player.getLocation().distanceSquared(strike.loc) <= 64.0) {
                        player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_HAT,
                                0.3f, 2.0f);
                    }
                }
            }
        }
    }

    private void strike(DisasterContext ctx, Location loc) {
        World world = loc.getWorld();
        if (world == null) {
            return;
        }
        world.strikeLightningEffect(loc);
        splash(ctx, loc);
        for (Player player : ctx.alive()) {
            if (player.getWorld() != world) {
                continue;
            }
            if (player.getLocation().distanceSquared(loc) > 9.0) {
                continue;
            }
            if (!exposed(player.getLocation())) {
                continue;
            }
            if (!hitRecently.add(player.getUniqueId())) {
                continue;
            }
            player.damage(ctx.damage(3.0));
            ctx.tag(player, 5000L);
            Chat.actionBar(player, "&e被雷劈了！");
        }
    }

    /** 落雷点周围炸碎几块方块，带飞溅碎片。 */
    private void splash(DisasterContext ctx, Location loc) {
        World world = loc.getWorld();
        if (world == null) {
            return;
        }
        int radius = Math.max(1, ctx.extraInt("break-radius", 2));
        int count = Math.max(0, ctx.extraInt("break-count", 6));
        int attempts = count * 4;
        while (count > 0 && attempts-- > 0) {
            int x = loc.getBlockX() + ctx.random().nextInt(-radius, radius + 1);
            int y = loc.getBlockY() + ctx.random().nextInt(-1, 2);
            int z = loc.getBlockZ() + ctx.random().nextInt(-radius, radius + 1);
            Block block = world.getBlockAt(x, y, z);
            if (!ctx.inside(block.getLocation())) {
                continue;
            }
            Material type = block.getType();
            if (type.isAir() || type == Material.BEDROCK) {
                continue;
            }
            BlockData data = block.getBlockData();
            block.setType(Material.AIR, false);
            FallingBlock debris = world.spawnFallingBlock(
                    block.getLocation().add(0.5, 0.2, 0.5), data);
            debris.setDropItem(false);
            debris.setHurtEntities(true);
            debris.setVelocity(new org.bukkit.util.Vector(
                    ctx.random().nextDouble(-0.4, 0.4),
                    0.5 + ctx.random().nextDouble(0.5),
                    ctx.random().nextDouble(-0.4, 0.4)));
            EntityTag.tag(debris, EntityTag.ARENA, ctx.arena().getName());
            EntityTag.tag(debris, EntityTag.DISASTER, "debris");
            count--;
        }
    }

    /** 该位置上方没有遮挡（露天）。 */
    private static boolean exposed(Location loc) {
        World world = loc.getWorld();
        return world != null && world.getHighestBlockYAt(loc) <= loc.getBlockY();
    }
}
