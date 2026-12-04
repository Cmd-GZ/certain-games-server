package com.bridge.model;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 一个可持久化的坐标(带世界名与朝向)。
 */
public final class Point {

    public final String world;
    public final double x;
    public final double y;
    public final double z;
    public final float yaw;
    public final float pitch;

    public Point(String world, double x, double y, double z, float yaw, float pitch) {
        this.world = world;
        this.x = x;
        this.y = y;
        this.z = z;
        this.yaw = yaw;
        this.pitch = pitch;
    }

    public static Point of(Location location) {
        if (location == null) {
            return null;
        }
        return new Point(location.getWorld() == null ? null : location.getWorld().getName(),
                location.getX(), location.getY(), location.getZ(), location.getYaw(), location.getPitch());
    }

    /** 安全传送(世界未加载时返回 false)。 */
    public boolean teleport(Player player) {
        World target = world == null ? null : Bukkit.getWorld(world);
        if (target == null) {
            return false;
        }
        player.teleport(new Location(target, x, y, z, yaw, pitch));
        return true;
    }

    public Location toLocation() {
        World target = world == null ? null : Bukkit.getWorld(world);
        if (target == null) {
            return null;
        }
        return new Location(target, x, y, z, yaw, pitch);
    }

    public void write(ConfigurationSection section) {
        section.set("world", world);
        section.set("x", x);
        section.set("y", y);
        section.set("z", z);
        section.set("yaw", (double) yaw);
        section.set("pitch", (double) pitch);
    }

    public static Point read(ConfigurationSection section, String worldName) {
        if (section == null) {
            return null;
        }
        String world = section.getString("world", worldName);
        if (world == null || world.isEmpty()) {
            world = worldName;
        }
        return new Point(world,
                section.getDouble("x"),
                section.getDouble("y"),
                section.getDouble("z"),
                (float) section.getDouble("yaw"),
                (float) section.getDouble("pitch"));
    }

    public Map<String, Object> toMap() {
        Map<String, Object> map = new LinkedHashMap<String, Object>();
        map.put("world", world);
        map.put("x", x);
        map.put("y", y);
        map.put("z", z);
        map.put("yaw", (double) yaw);
        map.put("pitch", (double) pitch);
        return map;
    }

    @Override
    public String toString() {
        return String.format("%s [%.1f, %.1f, %.1f]", world, x, y, z);
    }
}
