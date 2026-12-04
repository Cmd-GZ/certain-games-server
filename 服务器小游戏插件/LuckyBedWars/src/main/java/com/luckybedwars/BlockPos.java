package com.luckybedwars;

import org.bukkit.Location;
import org.bukkit.block.Block;

/** 只按方块坐标比较的位置键（世界由场地自己限定，所以不重复存世界）。 */
public record BlockPos(int x, int y, int z) {

    public static BlockPos of(Block block) {
        return new BlockPos(block.getX(), block.getY(), block.getZ());
    }

    public static BlockPos of(Location location) {
        return new BlockPos(location.getBlockX(), location.getBlockY(), location.getBlockZ());
    }

    public Block block(org.bukkit.World world) {
        return world.getBlockAt(x, y, z);
    }
}
