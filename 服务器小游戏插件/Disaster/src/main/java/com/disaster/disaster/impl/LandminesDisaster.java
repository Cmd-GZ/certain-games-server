package com.disaster.disaster.impl;

import com.disaster.disaster.Disaster;
import com.disaster.disaster.DisasterContext;
import com.disaster.disaster.DisasterDef;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerMoveEvent;

import java.util.LinkedHashSet;
import java.util.Set;

/** 压力板地雷：踩上去才爆炸。 */
public class LandminesDisaster implements Disaster {

    public static final DisasterDef DEF = DisasterDef.of("landmines", "地雷", 15, 7,
            "tnt-rain");

    private final Set<BlockPos> mines = new LinkedHashSet<>();

    @Override
    public DisasterDef def() {
        return DEF;
    }

    @Override
    public void start(DisasterContext ctx) {
        ctx.announce("&4&l地雷 &7被埋进了场地，小心脚下！");
        ctx.setMoveHook(event -> checkStep(ctx, event));
    }

    @Override
    public void pulse(DisasterContext ctx) {
        pruneBroken(ctx);
        int count = Math.max(1, ctx.extraInt("count", 45));
        ctx.stagger(count, 5, amount -> {
            for (int i = 0; i < amount; i++) {
                place(ctx);
            }
        });
    }

    @Override
    public void stop(DisasterContext ctx) {
        // 结束时把没踩到的压力板也清掉
        World world = ctx.arena().getWorld();
        for (BlockPos pos : mines) {
            Block block = pos.in(world);
            if (block.getType() == Material.STONE_PRESSURE_PLATE) block.setType(Material.AIR, false);
        }
        mines.clear();
    }

    private void place(DisasterContext ctx) {
        Location ground = ctx.randomGround(2.0);
        if (ground == null) {
            return;
        }
        Block block = ground.getBlock();
        if (!block.getType().isAir()) {
            return;
        }
        block.setType(Material.STONE_PRESSURE_PLATE, false);
        mines.add(BlockPos.of(block.getLocation()));
    }

    private void checkStep(DisasterContext ctx, PlayerMoveEvent event) {
        Player player = event.getPlayer();
        if (!ctx.arena().isAlive(player.getUniqueId())) {
            return;
        }
        Location to = event.getTo();
        if (to == null) {
            return;
        }
        BlockPos key = BlockPos.of(to.getBlock().getLocation());
        if (!mines.remove(key)) {
            return;
        }
        // 压力板已经被挖掉/替换：这颗雷失效
        if (to.getBlock().getType() != Material.STONE_PRESSURE_PLATE) {
            return;
        }
        Location loc = to.getBlock().getLocation().add(0.5, 0.0, 0.5);
        loc.getBlock().setType(Material.AIR, false);
        World world = loc.getWorld();
        if (world != null) {
            world.createExplosion(loc, ctx.power(2.0f), false, true);
        }
        for (Player target : ctx.alive()) {
            if (target.getWorld() != loc.getWorld()) {
                continue;
            }
            if (target.getLocation().distanceSquared(loc) <= 36.0) {
                target.damage(ctx.damage(8.0));
                ctx.tag(target, 6000L);
            }
        }
        ctx.tag(player, 6000L);
    }


    /** 压力板被玩家挖掉或被替换的雷直接失效。 */
    private void pruneBroken(DisasterContext ctx) {
        World world = ctx.arena().getWorld();
        if (world == null || mines.isEmpty()) {
            return;
        }
        mines.removeIf(pos -> pos.in(world).getType() != Material.STONE_PRESSURE_PLATE);
    }
}
