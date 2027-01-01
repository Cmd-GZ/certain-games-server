package com.disaster.disaster.impl;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;

/** 只在当前灾难所属的比赛世界中使用，不长期持有区块或实体。 */
record BlockPos(int x, int y, int z) {
    static BlockPos of(Location loc) {
        return new BlockPos(loc.getBlockX(), loc.getBlockY(), loc.getBlockZ());
    }

    Block in(World world) {
        return world.getBlockAt(x, y, z);
    }
}
