package com.warbridge;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;

import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

record BridgeArena(World world, Location waiting, Location spectator, Box field, int minY,
                   Map<Side, Base> sides, int teamSize) {

    enum Side {
        RED("红队", "&c", Material.RED_TERRACOTTA, org.bukkit.Color.RED),
        BLUE("蓝队", "&9", Material.BLUE_TERRACOTTA, org.bukkit.Color.BLUE);

        final String label;
        final String color;
        final Material blocks;
        final org.bukkit.Color armor;

        Side(String label, String color, Material blocks, org.bukkit.Color armor) {
            this.label = label;
            this.color = color;
            this.blocks = blocks;
            this.armor = armor;
        }

        Side other() {
            return this == RED ? BLUE : RED;
        }
    }

    record Base(List<Location> spawns, Box protectedArea, Box portal, List<Box> extra) {
        boolean protectedBlock(Block block) {
            return protectedArea.contains(block.getLocation()) || portal.contains(block.getLocation())
                    || extra.stream().anyMatch(box -> box.contains(block.getLocation()));
        }
    }

    record Box(int x1, int y1, int z1, int x2, int y2, int z2) {
        boolean contains(Location p) {
            return p.getBlockX() >= x1 && p.getBlockX() <= x2 && p.getBlockY() >= y1
                    && p.getBlockY() <= y2 && p.getBlockZ() >= z1 && p.getBlockZ() <= z2;
        }

        static Box read(Map<?, ?> section) {
            if (!(section.get("min") instanceof Map<?, ?> min) || !(section.get("max") instanceof Map<?, ?> max)) {
                throw new IllegalArgumentException("战桥区域缺少 min 或 max");
            }
            return new Box(integer(min, "x"), integer(min, "y"), integer(min, "z"),
                    integer(max, "x"), integer(max, "y"), integer(max, "z"));
        }

        private static int integer(Map<?, ?> values, String key) {
            return Math.toIntExact((long) number(values, key));
        }
    }

    static BridgeArena read(ConfigurationSection root, World world, int teamSize) {
        if (root == null || world == null || teamSize != 1 && teamSize != 2 && teamSize != 4) {
            throw new IllegalArgumentException("战桥场地、房间世界或模式缺失");
        }
        Map<Side, Base> sides = new EnumMap<>(Side.class);
        for (Side side : Side.values()) {
            ConfigurationSection team = required(root, "teams." + side.name().toUpperCase(Locale.ROOT));
            List<Location> spawns = team.getMapList("spawns").stream().map(point -> location(world, point)).toList();
            if (spawns.size() < teamSize) {
                throw new IllegalArgumentException(side.label + "出生点数量少于 " + teamSize);
            }
            sides.put(side, new Base(spawns, Box.read(values(team, "base")), Box.read(values(team, "portal")),
                    team.getMapList("protect").stream().map(Box::read).toList()));
        }
        return new BridgeArena(world, location(world, values(root, "waiting-spawn")),
                location(world, values(root, "spectator-spawn")), Box.read(values(root, "field")),
                root.getInt("min-y"), Map.copyOf(sides), teamSize);
    }

    boolean buildable(Block block) {
        return world.equals(block.getWorld()) && field.contains(block.getLocation())
                && block.getType() != Material.END_PORTAL
                && sides.values().stream().noneMatch(base -> base.protectedBlock(block));
    }

    Side portal(Location p) {
        if (!world.equals(p.getWorld())) {
            return null;
        }
        for (Side side : Side.values()) {
            if (sides.get(side).portal().contains(p)) {
                return side;
            }
        }
        return null;
    }

    private static ConfigurationSection required(ConfigurationSection parent, String key) {
        ConfigurationSection section = parent.getConfigurationSection(key);
        if (section == null) {
            throw new IllegalArgumentException("战桥场地缺少 " + key);
        }
        return section;
    }

    private static Map<String, Object> values(ConfigurationSection parent, String key) {
        ConfigurationSection section = required(parent, key);
        Map<String, Object> values = new java.util.LinkedHashMap<>();
        section.getValues(false).forEach((name, value) -> values.put(name,
                value instanceof ConfigurationSection child ? child.getValues(false) : value));
        return values;
    }

    private static Location location(World world, Map<?, ?> values) {
        return new Location(world, number(values, "x"), number(values, "y"), number(values, "z"),
                (float) number(values, "yaw"), (float) number(values, "pitch"));
    }

    private static double number(Map<?, ?> values, String key) {
        if (values.get(key) instanceof Number number && Double.isFinite(number.doubleValue())) {
            return number.doubleValue();
        }
        throw new IllegalArgumentException("战桥场地缺少有效坐标 " + key);
    }
}
