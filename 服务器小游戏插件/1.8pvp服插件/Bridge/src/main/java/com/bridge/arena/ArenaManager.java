package com.bridge.arena;

import com.bridge.BridgePlugin;
import com.bridge.model.Arena;
import com.bridge.util.Yaml;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 战桥地图的加载/保存/增删。 */
public class ArenaManager {

    private final BridgePlugin plugin;
    private final File file;
    private final Map<String, Arena> arenas = new LinkedHashMap<>();

    public ArenaManager(BridgePlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "arenas.yml");
    }

    public void load() {
        arenas.clear();
        if (!file.exists()) {
            return;
        }
        YamlConfiguration config = Yaml.load(file);
        ConfigurationSection root = config.getConfigurationSection("arenas");
        if (root == null) {
            return;
        }
        for (String id : root.getKeys(false)) {
            ConfigurationSection section = root.getConfigurationSection(id);
            if (section == null) {
                continue;
            }
            try {
                Arena arena = Arena.read(id, section);
                arenas.put(id, arena);
            } catch (Exception ex) {
                plugin.getLogger().warning("读取地图 " + id + " 失败: " + ex.getMessage());
            }
        }
        plugin.getLogger().info("已加载 " + arenas.size() + " 张战桥地图。");
    }

    public void save() {
        YamlConfiguration config = new YamlConfiguration();
        ConfigurationSection root = config.createSection("arenas");
        for (Arena arena : arenas.values()) {
            arena.write(root.createSection(arena.id()));
        }
        File dir = plugin.getDataFolder();
        if (!dir.exists() && !dir.mkdirs()) {
            plugin.getLogger().warning("无法创建插件数据目录，地图配置没有保存!");
            return;
        }
        Yaml.save(config, file);
    }

    public boolean validId(String id) {
        return id != null && id.matches("[A-Za-z0-9_-]{1,32}");
    }

    public Arena create(String id) {
        if (!validId(id) || arenas.containsKey(id)) {
            return null;
        }
        Arena arena = new Arena(id);
        arenas.put(id, arena);
        save();
        return arena;
    }

    public boolean delete(String id) {
        if (id == null || arenas.remove(id) == null) {
            return false;
        }
        save();
        return true;
    }

    public Arena get(String id) {
        return id == null ? null : arenas.get(id);
    }

    public Collection<Arena> all() {
        return arenas.values();
    }

    public List<String> ids() {
        return new ArrayList<>(arenas.keySet());
    }

    public int size() {
        return arenas.size();
    }
}
