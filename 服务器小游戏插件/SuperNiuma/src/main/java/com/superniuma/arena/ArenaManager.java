package com.superniuma.arena;

import com.hub.diagnostics.Failures;
import com.superniuma.SuperNiumaPlugin;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 地图的读写（arenas.yml）。 */
public final class ArenaManager {

    private static final String FILE = "arenas.yml";

    private final SuperNiumaPlugin plugin;
    private final Map<String, Arena> arenas = new LinkedHashMap<>();

    public ArenaManager(SuperNiumaPlugin plugin) {
        this.plugin = plugin;
    }

    public void load() {
        arenas.clear();
        File file = new File(plugin.getDataFolder(), FILE);
        if (!file.exists()) {
            return;
        }
        YamlConfiguration yml = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection root = yml.getConfigurationSection("arenas");
        if (root == null) {
            return;
        }
        for (String name : root.getKeys(false)) {
            ConfigurationSection sec = root.getConfigurationSection(name);
            if (sec == null) {
                continue;
            }
            Arena arena = new Arena(name, sec.getString("world"));
            arena.setSpawn(readLocation(sec, "spawn"));
            arena.setStart(readLocation(sec, "start"));
            Location b1 = readLocation(sec, "build.pos1");
            Location b2 = readLocation(sec, "build.pos2");
            if (b1 != null && b2 != null) {
                arena.setBuildCorner(b1, b2);
            }
            Location f1 = readLocation(sec, "finish.pos1");
            Location f2 = readLocation(sec, "finish.pos2");
            if (f1 != null && f2 != null) {
                arena.setFinishCorner(f1, f2);
            }
            arena.setVoidY(sec.getDouble("void-y", 0.0));
            arenas.put(name, arena);
        }
        plugin.getLogger().info("已加载 " + arenas.size() + " 张超级牛马地图。");
    }

    public void save() {
        YamlConfiguration yml = new YamlConfiguration();
        ConfigurationSection root = yml.createSection("arenas");
        for (Arena arena : arenas.values()) {
            ConfigurationSection sec = root.createSection(arena.getName());
            sec.set("world", arena.getWorldName());
            writeLocation(sec, "spawn", arena.getSpawn());
            writeLocation(sec, "start", arena.getStart());
            writeLocation(sec, "build.pos1", arena.getBuildMin());
            writeLocation(sec, "build.pos2", arena.getBuildMax());
            writeLocation(sec, "finish.pos1", arena.getFinishMin());
            writeLocation(sec, "finish.pos2", arena.getFinishMax());
            sec.set("void-y", arena.getVoidY());
        }
        try {
            File file = new File(plugin.getDataFolder(), FILE);
            if (!file.getParentFile().exists() && !file.getParentFile().mkdirs()) {
                plugin.getLogger().warning("无法创建插件数据目录。");
            }
            yml.save(file);
        } catch (IOException ex) {
            Failures.recordAndWarn("SuperNiuma.保存/" + FILE, ex);
        }
    }

    private static Location readLocation(ConfigurationSection arena, String path) {
        ConfigurationSection coordinates = arena.getConfigurationSection(path);
        if (coordinates == null) {
            return arena.getLocation(path);
        }
        if (!(coordinates.get("x") instanceof Number) || !(coordinates.get("y") instanceof Number)
                || !(coordinates.get("z") instanceof Number)) {
            return null;
        }
        return new Location(null, coordinates.getDouble("x"), coordinates.getDouble("y"),
                coordinates.getDouble("z"), (float) coordinates.getDouble("yaw"),
                (float) coordinates.getDouble("pitch"));
    }

    private static void writeLocation(ConfigurationSection arena, String path, Location location) {
        if (location != null) {
            arena.createSection(path, Map.of("x", location.getX(), "y", location.getY(), "z", location.getZ(),
                    "yaw", location.getYaw(), "pitch", location.getPitch()));
        }
    }

    public Arena get(String name) {
        return name == null ? null : arenas.get(name);
    }

    public Arena create(String name, World world) {
        Arena arena = new Arena(name, world.getName());
        arenas.put(name, arena);
        save();
        return arena;
    }

    public boolean delete(String name) {
        boolean removed = arenas.remove(name) != null;
        if (removed) {
            save();
        }
        return removed;
    }

    public List<Arena> all() {
        return new ArrayList<>(arenas.values());
    }
}
