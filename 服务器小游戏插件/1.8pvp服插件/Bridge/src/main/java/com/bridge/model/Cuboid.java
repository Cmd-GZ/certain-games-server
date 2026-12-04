package com.bridge.model;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;

/**
 * 轴对齐长方体区域(方块坐标)。用来标记游戏场地、基地保护区、传送门、保护区。
 */
public final class Cuboid {

    private final String world;
    private final int minX;
    private final int minY;
    private final int minZ;
    private final int maxX;
    private final int maxY;
    private final int maxZ;

    public Cuboid(String world, int x1, int y1, int z1, int x2, int y2, int z2) {
        this.world = world;
        this.minX = Math.min(x1, x2);
        this.minY = Math.min(y1, y2);
        this.minZ = Math.min(z1, z2);
        this.maxX = Math.max(x1, x2);
        this.maxY = Math.max(y1, y2);
        this.maxZ = Math.max(z1, z2);
    }

    public static Cuboid of(Location first, Location second) {
        if (first == null || second == null || first.getWorld() == null || second.getWorld() == null) {
            return null;
        }
        if (!first.getWorld().getName().equals(second.getWorld().getName())) {
            return null;
        }
        return new Cuboid(first.getWorld().getName(),
                first.getBlockX(), first.getBlockY(), first.getBlockZ(),
                second.getBlockX(), second.getBlockY(), second.getBlockZ());
    }

    public String world() {
        return world;
    }

    public boolean contains(Block block) {
        return block != null && block.getWorld() != null
                && containsBlock(block.getX(), block.getY(), block.getZ())
                && world != null && world.equals(block.getWorld().getName());
    }

    public boolean contains(Location location) {
        return location != null && location.getWorld() != null
                && contains(location.getWorld().getName(),
                (int) Math.floor(location.getX()), (int) Math.floor(location.getY()), (int) Math.floor(location.getZ()));
    }

    public boolean contains(String worldName, double x, double y, double z) {
        if (worldName == null || !worldName.equals(world)) {
            return false;
        }
        return x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ;
    }

    public boolean containsBlock(int x, int y, int z) {
        return x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ;
    }

    public int centerX() {
        return (minX + maxX) / 2;
    }

    public int centerZ() {
        return (minZ + maxZ) / 2;
    }

    public int minY() {
        return minY;
    }

    public int maxY() {
        return maxY;
    }

    public int volume() {
        return (maxX - minX + 1) * (maxY - minY + 1) * (maxZ - minZ + 1);
    }

    /** 区域中心点(用于观战传送等)。 */
    public Location center(World target) {
        return new Location(target, (minX + maxX) / 2.0 + 0.5, minY + 1.0, (minZ + maxZ) / 2.0 + 0.5);
    }

    public void write(ConfigurationSection section) {
        ConfigurationSection min = section.createSection("min");
        min.set("x", minX);
        min.set("y", minY);
        min.set("z", minZ);
        ConfigurationSection max = section.createSection("max");
        max.set("x", maxX);
        max.set("y", maxY);
        max.set("z", maxZ);
    }

    public static Cuboid read(ConfigurationSection section, String worldName) {
        if (section == null) {
            return null;
        }
        ConfigurationSection min = section.getConfigurationSection("min");
        ConfigurationSection max = section.getConfigurationSection("max");
        if (min == null || max == null) {
            return null;
        }
        return new Cuboid(section.getString("world", worldName),
                min.getInt("x"), min.getInt("y"), min.getInt("z"),
                max.getInt("x"), max.getInt("y"), max.getInt("z"));
    }

    @Override
    public String toString() {
        return world + " (" + minX + "," + minY + "," + minZ + ") -> (" + maxX + "," + maxY + "," + maxZ + ")";
    }
}
