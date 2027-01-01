package com.disaster.disaster.impl;

import com.disaster.disaster.Disaster;
import com.disaster.disaster.DisasterContext;
import com.disaster.disaster.DisasterDef;
import com.hub.util.Chat;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

/**
 * 核弹：锁定场地四分之一（以场地中心为原点的四个象限之一），
 * 先把完整方块和楼梯刷成黄色陶瓦，过几秒刷成橙色陶瓦并倒数，
 * 倒数结束整片区域的方块全部消失。
 */
public class NukeDisaster implements Disaster {

    public static final DisasterDef DEF = DisasterDef.party("nuke", "核弹", 30, 2,
            "tnt-rain", "meteor-shower", "landmines");

    private enum Phase { YELLOW, WAIT, ORANGE, CLEAR, DONE }

    private Phase phase = Phase.YELLOW;
    private BukkitTask task;

    private int minX;
    private int maxX;
    private int minY;
    private int maxY;
    private int minZ;
    private int maxZ;
    private int cursorX;
    private int cursorY;
    private int cursorZ;
    private int phaseTicks;
    private int lastCountdown = -1;

    @Override
    public DisasterDef def() {
        return DEF;
    }

    @Override
    public void start(DisasterContext ctx) {
        phase = Phase.YELLOW;
        phaseTicks = 0;
        lastCountdown = -1;
        chooseQuadrant(ctx);
        ctx.announce("&6&l核弹 &7锁定了一块区域，正在灼烧……");
        task = ctx.repeat(() -> tick(ctx), 1L, 1L);
    }

    @Override
    public void stop(DisasterContext ctx) {
        cancel();
    }

    @Override
    public void pulse(DisasterContext ctx) {
        // 阶段推进都在每 tick 的任务里
    }

    /** 以场地中心为原点随机选一个象限。 */
    private void chooseQuadrant(DisasterContext ctx) {
        int centerX = (ctx.arena().getMinX() + ctx.arena().getMaxX() + 1) / 2;
        int centerZ = (ctx.arena().getMinZ() + ctx.arena().getMaxZ() + 1) / 2;
        boolean positiveX = ctx.random().nextBoolean();
        boolean positiveZ = ctx.random().nextBoolean();
        minX = positiveX ? centerX : ctx.arena().getMinX();
        maxX = positiveX ? ctx.arena().getMaxX() : centerX - 1;
        minZ = positiveZ ? centerZ : ctx.arena().getMinZ();
        maxZ = positiveZ ? ctx.arena().getMaxZ() : centerZ - 1;
        minY = ctx.arena().getMinY();
        maxY = ctx.arena().getMaxY();
        resetCursor();
    }

    private void tick(DisasterContext ctx) {
        if (!ctx.arena().isLive()) {
            cancel();
            return;
        }
        World world = ctx.arena().getWorld();
        if (world == null) {
            cancel();
            return;
        }
        phaseTicks++;
        switch (phase) {
            case YELLOW -> {
                if (paint(ctx, world, Material.YELLOW_TERRACOTTA)) {
                    phase = Phase.WAIT;
                    phaseTicks = 0;
                }
            }
            case WAIT -> {
                if (phaseTicks >= Math.max(1, ctx.extraInt("yellow-seconds", 5)) * 20) {
                    phase = Phase.ORANGE;
                    phaseTicks = 0;
                    lastCountdown = -1;
                    resetCursor();
                }
            }
            case ORANGE -> {
                boolean painted = paint(ctx, world, Material.ORANGE_TERRACOTTA);
                int countdownSeconds = Math.max(1, ctx.extraInt("countdown-seconds", 5));
                int remaining = Math.max(1, countdownSeconds - phaseTicks / 20);
                if (remaining != lastCountdown) {
                    lastCountdown = remaining;
                    for (Player player : ctx.alive()) {
                        Chat.title(player, "&6&l" + remaining, "&c核弹即将引爆", 1);
                        // 音高逐秒升高
                        player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING,
                                1.0f,
                                0.8f + (countdownSeconds - remaining) * 0.18f);
                    }
                }
                if (painted && phaseTicks >= countdownSeconds * 20) {
                    phase = Phase.CLEAR;
                    phaseTicks = 0;
                    resetCursor();
                    detonate(ctx, world);
                }
            }
            case CLEAR -> {
                if (clear(ctx, world)) {
                    phase = Phase.DONE;
                    cancel();
                }
            }
            default -> {
            }
        }
    }

    /** 把象限内的完整方块和楼梯刷成指定颜色；做完返回 true。 */
    private boolean paint(DisasterContext ctx, World world, Material material) {
        int budget = Math.max(256, ctx.extraInt("blocks-per-tick", 4096));
        while (budget-- > 0) {
            Block block = world.getBlockAt(cursorX, cursorY, cursorZ);
            if (paintable(block)) {
                block.setType(material, false);
            }
            if (!advance()) {
                return true;
            }
        }
        return false;
    }

    /** 爆炸：清空整个象限的方块。 */
    private boolean clear(DisasterContext ctx, World world) {
        int budget = Math.max(512, ctx.extraInt("blocks-per-tick", 4096));
        while (budget-- > 0) {
            Block block = world.getBlockAt(cursorX, cursorY, cursorZ);
            Material type = block.getType();
            if (!type.isAir() && type != Material.BEDROCK) {
                block.setType(Material.AIR, false);
            }
            if (!advance()) {
                return true;
            }
        }
        return false;
    }

    private static boolean paintable(Block block) {
        Material type = block.getType();
        if (type.isAir() || type == Material.BEDROCK
                || type == Material.WATER || type == Material.LAVA) {
            return false;
        }
        BlockData data = block.getBlockData();
        return data instanceof org.bukkit.block.data.type.Stairs
                || (type.isSolid() && type.isOccluding());
    }

    private void detonate(DisasterContext ctx, World world) {
        Location center = new Location(world,
                (minX + maxX + 1) / 2.0, (minY + maxY) / 2.0, (minZ + maxZ + 1) / 2.0);
        world.playSound(center, Sound.ENTITY_GENERIC_EXPLODE, 6.0f, 0.6f);
        for (int i = 0; i < 12; i++) {
            Location loc = new Location(world,
                    minX + ctx.random().nextDouble(Math.max(1, maxX - minX + 1)),
                    minY + ctx.random().nextDouble(Math.max(1, maxY - minY)),
                    minZ + ctx.random().nextDouble(Math.max(1, maxZ - minZ + 1)));
            world.spawnParticle(Particle.EXPLOSION_EMITTER, loc, 1);
            world.spawnParticle(Particle.LARGE_SMOKE, loc, 8, 1.0, 1.0, 1.0, 0.02);
        }
        for (Player player : ctx.alive()) {
            Location loc = player.getLocation();
            if (loc.getWorld() != world) {
                continue;
            }
            if (loc.getX() < minX || loc.getX() > maxX + 1
                    || loc.getZ() < minZ || loc.getZ() > maxZ + 1) {
                continue;
            }
            player.damage(ctx.damage(30.0));
            ctx.tag(player, 8000L);
        }
    }

    private boolean advance() {
        cursorZ++;
        if (cursorZ > maxZ) {
            cursorZ = minZ;
            cursorY++;
            if (cursorY > maxY) {
                cursorY = minY;
                cursorX++;
                if (cursorX > maxX) {
                    return false;
                }
            }
        }
        return true;
    }

    private void resetCursor() {
        cursorX = minX;
        cursorY = minY;
        cursorZ = minZ;
    }

    private void cancel() {
        if (task != null) {
            task.cancel();
            task = null;
        }
    }
}
