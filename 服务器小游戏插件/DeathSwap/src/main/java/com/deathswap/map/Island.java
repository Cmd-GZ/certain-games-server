package com.deathswap.map;

import org.bukkit.Location;
import org.bukkit.World;

/** 一座浮空岛。 */
public final class Island {

    private final World world;
    private final int index;
    private final int centerX;
    private final int centerZ;
    private final int surfaceY;
    private final int radius;
    private final int woodCount;
    private final IslandTheme theme;
    private final long seed;
    private Location spawn;

    public Island(World world, int index, int centerX, int centerZ, int surfaceY,
                  int radius, int woodCount, IslandTheme theme, long seed) {
        this.world = world;
        this.index = index;
        this.centerX = centerX;
        this.centerZ = centerZ;
        this.surfaceY = surfaceY;
        this.radius = radius;
        this.woodCount = woodCount;
        this.theme = theme;
        this.seed = seed;
        this.spawn = new Location(world, centerX + 0.5, surfaceY + 1.0, centerZ + 0.5, 0f, 0f);
    }

    public World world() {
        return world;
    }

    public int index() {
        return index;
    }

    public int centerX() {
        return centerX;
    }

    public int centerZ() {
        return centerZ;
    }

    public int surfaceY() {
        return surfaceY;
    }

    public int radius() {
        return radius;
    }

    public int woodCount() {
        return woodCount;
    }

    public IslandTheme theme() {
        return theme;
    }

    public long seed() {
        return seed;
    }

    /** 出生点：默认岛中心地表上方一格，生成完成后由 finalizeSpawn 修正到安全位置。 */
    public Location spawn() {
        return spawn.clone();
    }

    public void setSpawn(Location spawn) {
        this.spawn = spawn.clone();
    }

    /** 环形屏障所在半径。 */
    public int wallRadius() {
        return radius + 2;
    }

    public boolean contains(Location loc) {
        if (loc == null || loc.getWorld() != world) {
            return false;
        }
        double dx = loc.getX() - centerX;
        double dz = loc.getZ() - centerZ;
        return dx * dx + dz * dz <= (double) wallRadius() * wallRadius();
    }
}
