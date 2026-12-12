package com.classicbedwars;

import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Color;
import org.bukkit.DyeColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.type.Bed;
import org.bukkit.configuration.ConfigurationSection;
import com.hub.room.RoomManager;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/** 房间独占一份世界，坐标只解析到本房间。位置不含任何可写回磁盘的世界名。 */
record Arena(World world, Location waiting, Location spectator, Location min, Location max,
             int teamSize, int generatorProtection, List<Base> bases, List<Location> diamonds, List<Location> emeralds,
             List<Decoration> decorations) {

    enum Side {
        RED("红", "c", DyeColor.RED, NamedTextColor.RED),
        BLUE("蓝", "9", DyeColor.BLUE, NamedTextColor.BLUE),
        GREEN("绿", "a", DyeColor.LIME, NamedTextColor.GREEN),
        YELLOW("黄", "e", DyeColor.YELLOW, NamedTextColor.YELLOW),
        AQUA("青", "b", DyeColor.CYAN, NamedTextColor.AQUA),
        WHITE("白", "f", DyeColor.WHITE, NamedTextColor.WHITE),
        PINK("粉", "d", DyeColor.PINK, NamedTextColor.LIGHT_PURPLE),
        GRAY("灰", "8", DyeColor.GRAY, NamedTextColor.DARK_GRAY);

        final String label;
        final String code;
        final String prefix;
        final NamedTextColor color;
        final Color leather;
        final Material wool;
        final Material clay;
        final Material bed;

        Side(String label, String code, DyeColor dye, NamedTextColor color) {
            this.label = label + "队";
            this.code = code;
            this.prefix = "&" + code;
            this.color = color;
            leather = dye.getColor();
            wool = Material.valueOf(dye.name() + "_WOOL");
            clay = Material.valueOf(dye.name() + "_TERRACOTTA");
            bed = Material.valueOf(dye.name() + "_BED");
        }

        String title() {
            return prefix + label;
        }
    }

    record Decoration(Material material, Location point) {}

    record Base(Side side, Location spawn, Location bed, List<Location> forge,
                Location shop, Location upgrade, Location drops) {
        /** 从床头或床尾都能读出另一半，绝不按最近的两格猜。 */
        List<Block> bedBlocks() {
            Block first = bed.getBlock();
            if (!(first.getBlockData() instanceof Bed data)) {
                throw new IllegalStateException(side.label + "的床不存在 " + bed);
            }
            Block second = first.getRelative(data.getPart() == Bed.Part.FOOT
                    ? data.getFacing() : data.getFacing().getOppositeFace());
            if (!(second.getBlockData() instanceof Bed other) || other.getPart() == data.getPart()
                    || other.getFacing() != data.getFacing()) {
                throw new IllegalStateException(side.label + "的床不完整 " + second);
            }
            return List.of(first, second);
        }

        boolean protectedAt(Location p, int radius) {
            return p.distanceSquared(spawn) <= 25 || p.distanceSquared(shop) <= 1
                    || p.distanceSquared(upgrade) <= 1 || near(forge, p, radius);
        }

        boolean island(Location p) {
            return p.getWorld() == spawn.getWorld() && p.distanceSquared(spawn) <= 17 * 17;
        }
    }

    static Arena read(RoomManager.Room room, ConfigurationSection data) {
        World world = Objects.requireNonNull(room.world);
        Location waiting = Objects.requireNonNull(room.entry());
        if (data == null || waiting.getWorld() != world) {
            throw new IllegalArgumentException("场地缺失或等待点不属于当前房间 " + room.map());
        }
        int size = Integer.parseInt(room.policy("team-size", "0"));
        var teams = Objects.requireNonNull(data.getConfigurationSection("teams"));
        List<Base> bases = new ArrayList<>();
        for (String key : teams.getKeys(false)) {
            var team = Objects.requireNonNull(teams.getConfigurationSection(key));
            Location spawn = point(world, team.getString("spawn"));
            List<Location> forge = points(world, team, "forge");
            bases.add(new Base(Side.valueOf(key), spawn, point(world, team.getString("bed")), forge,
                    point(world, team.getString("shop")), point(world, team.getString("upgrade")),
                    team.contains("drops") ? point(world, team.getString("drops")) : spawn));
        }
        if ((size != 1 && size != 2 && size != 4) || bases.size() < 2 || bases.size() > 8
                || size * bases.size() != Integer.parseInt(room.policy("capacity", "0"))) {
            throw new IllegalArgumentException("地图人数与队伍配置不符 " + room.map());
        }
        Location min = point(world, data.getString("cage-min"));
        Location max = point(world, data.getString("cage-max"));
        if (min.getY() < 90 || min.getY() > max.getY() || max.getY() - min.getY() > 40
                || min.getX() > max.getX() || max.getX() - min.getX() > 48
                || min.getZ() > max.getZ() || max.getZ() - min.getZ() > 48) {
            throw new IllegalArgumentException("等待室范围无效 " + room.map());
        }
        List<Decoration> decor = data.getStringList("decorations").stream().map(value -> {
            String[] parts = value.split(",", 2);
            return new Decoration(Material.valueOf(parts[0].toUpperCase(Locale.ROOT)), point(world, parts[1]));
        }).toList();
        return new Arena(world, waiting, point(world, data.getString("spectator")), min, max, size,
                data.getInt("generator-protection", 1), List.copyOf(bases), points(world, data, "diamond"), points(world, data, "emerald"), decor);
    }

    private static List<Location> points(World world, ConfigurationSection cfg, String key) {
        var list = cfg.getStringList(key);
        if (list.isEmpty()) {
            throw new IllegalArgumentException("缺资源点 " + cfg.getCurrentPath() + "." + key);
        }
        // 与原 OreGenerator 一致，矿岛居中，队伍熔炉使用建图者给出的精确位置。
        return list.stream().map(s -> point(world, s)).map(p -> key.equals("forge") ? p.add(0, 1.3, 0)
                : p.getBlock().getLocation().add(0.5, 1.3, 0.5)).toList();
    }

    private static Location point(World world, String raw) {
        double[] values = Arrays.stream(Objects.requireNonNull(raw).split(","))
                .mapToDouble(Double::parseDouble).toArray();
        if (values.length != 3 && values.length != 5 || Arrays.stream(values).anyMatch(v -> !Double.isFinite(v))
                || Math.abs(values[0]) > 150 || Math.abs(values[2]) > 150 || values[1] < 0 || values[1] > 180) {
            throw new IllegalArgumentException("坐标超出起床场地 " + raw);
        }
        return new Location(world, values[0], values[1], values[2],
                values.length == 5 ? (float) values[3] : 0, values.length == 5 ? (float) values[4] : 0);
    }

    private static boolean near(List<Location> locations, Location p, int radius) {
        return locations.stream().anyMatch(l -> l.distanceSquared(p) <= radius * radius);
    }

    boolean buildable(Block block) {
        if (block.getWorld() != world || block.getY() < 0 || block.getY() > 180
                || Math.abs(block.getX()) >= 150 || Math.abs(block.getZ()) >= 150) {
            return false;
        }
        Location p = block.getLocation();
        return !near(diamonds, p, generatorProtection) && !near(emeralds, p, generatorProtection)
                && bases.stream().noneMatch(b -> b.protectedAt(p, generatorProtection));
    }

    void removeCage() {
        // 仅清除原场地等待室，房间销毁后原模板天然复原。
        for (int x = min.getBlockX(); x <= max.getBlockX(); x++) {
            for (int z = min.getBlockZ(); z <= max.getBlockZ(); z++) {
                for (int y = min.getBlockY(); y <= max.getBlockY(); y++) {
                    Block block = world.getBlockAt(x, y, z);
                    if (!block.isEmpty()) {
                        block.setType(Material.AIR, false);
                    }
                }
            }
        }
    }
}
