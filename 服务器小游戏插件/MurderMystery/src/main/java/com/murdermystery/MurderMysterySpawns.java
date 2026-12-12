package com.murdermystery;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockSupport;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** 每个出生点在场内，脚下有平台，身体不与方块相交。 */
final class MurderMysterySpawns {
    private MurderMysterySpawns() {}

    static List<Location> pick(MurderMysteryArena arena, List<Location> gold, int count) {
        World world = arena.getPos1().getWorld();
        List<Location> pool = new ArrayList<>(gold);
        Collections.shuffle(pool);
        Set<Location> chosen = new LinkedHashSet<>();
        for (Location g : pool) {
            if (g.getWorld() == world && g.getBlock().getType() == Material.GOLD_BLOCK) {
                add(arena, chosen, world, g.getBlockX(), g.getBlockY() + 1, g.getBlockZ());
                if (chosen.size() == count) {
                    return List.copyOf(chosen);
                }
            }
        }
        // 例如别墅只有 12 个金块，允许 20 人开局。优先围绕可用金块补点。
        // 旧配置的 center 可能在场外等待室，只在没有金块时尝试场内中心附近。
        List<Location> anchors = chosen.isEmpty() ? List.of(arena.getCenter()) : List.copyOf(chosen);
        for (int radius = 1; radius <= 5 && chosen.size() < count; radius++) {
            for (Location anchor : anchors) {
                for (int dx = -radius; dx <= radius; dx++) {
                    for (int dz = -radius; dz <= radius; dz++) {
                        if (Math.max(Math.abs(dx), Math.abs(dz)) != radius) {
                            continue;
                        }
                        add(arena, chosen, world, anchor.getBlockX() + dx, anchor.getBlockY(), anchor.getBlockZ() + dz);
                        if (chosen.size() == count) {
                            return List.copyOf(chosen);
                        }
                    }
                }
            }
        }
        return List.copyOf(chosen);
    }

    private static void add(MurderMysteryArena arena, Set<Location> chosen, World world, int x, int y, int z) {
        Location feet = new Location(world, x + 0.5, y, z + 0.5);
        if (chosen.contains(feet) || !arena.contains(feet) || y <= world.getMinHeight()
                || y + 1 >= world.getMaxHeight() || !world.isChunkLoaded(x >> 4, z >> 4)) {
            return;
        }
        Block floor = world.getBlockAt(x, y - 1, z);
        if (floor.getType() == Material.MAGMA_BLOCK
                || !floor.getBlockData().isFaceSturdy(BlockFace.UP, BlockSupport.FULL)) {
            return;
        }
        if (clear(world.getBlockAt(x, y, z)) && clear(world.getBlockAt(x, y + 1, z))) {
            chosen.add(feet);
        }
    }

    private static boolean clear(Block block) {
        return block.isPassable() && !block.isLiquid() && switch (block.getType()) {
            case FIRE, SOUL_FIRE, POWDER_SNOW, SWEET_BERRY_BUSH, WITHER_ROSE, NETHER_PORTAL,
                    END_PORTAL, END_GATEWAY -> false;
            default -> true;
        };
    }
}
