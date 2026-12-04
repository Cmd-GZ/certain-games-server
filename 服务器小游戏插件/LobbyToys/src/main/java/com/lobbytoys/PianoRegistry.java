package com.lobbytoys;

import org.bukkit.block.Block;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 登记过的钢琴：楼梯方块坐标 + 当前音色，存 {@code plugins/LobbyToys/pianos.yml}。
 * 钢琴同时也是椅子（chairs.yml），玩家才能坐上去弹。
 */
public final class PianoRegistry {

    private final LobbyToysPlugin plugin;
    private final File file;
    /** 坐标键 "world;x;y;z" → 音色 id（harp / bass / …）。 */
    private final Map<String, String> pianos = new LinkedHashMap<>();

    public PianoRegistry(LobbyToysPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "pianos.yml");
        load();
    }

    private static String key(Block block) {
        return block.getWorld().getName() + ";" + block.getX() + ";" + block.getY() + ";" + block.getZ();
    }

    public boolean isPiano(Block block) {
        return block != null && pianos.containsKey(key(block));
    }

    /** 这架钢琴当前的音色 id；不是钢琴返回 null。 */
    public String instrumentOf(Block block) {
        return block == null ? null : pianos.get(key(block));
    }

    public void add(Block block, String instrument) {
        pianos.put(key(block), instrument);
        save();
    }

    public void setInstrument(Block block, String instrument) {
        String key = key(block);
        if (!pianos.containsKey(key)) {
            return;
        }
        pianos.put(key, instrument);
        save();
    }

    public boolean remove(Block block) {
        if (block == null || pianos.remove(key(block)) == null) {
            return false;
        }
        save();
        return true;
    }

    public int size() {
        return pianos.size();
    }

    private void load() {
        pianos.clear();
        if (!file.isFile()) {
            return;
        }
        YamlConfiguration config = YamlConfiguration.loadConfiguration(file);
        for (String entry : config.getStringList("pianos")) {
            String[] parts = entry.split(";");
            if (parts.length != 5) {
                continue;
            }
            try {
                Integer.parseInt(parts[1]);
                Integer.parseInt(parts[2]);
                Integer.parseInt(parts[3]);
                pianos.put(parts[0] + ";" + parts[1] + ";" + parts[2] + ";" + parts[3], parts[4]);
            } catch (NumberFormatException ignored) {
            }
        }
        plugin.getLogger().info("已读取 " + pianos.size() + " 架登记的钢琴。");
    }

    private void save() {
        List<String> entries = new ArrayList<>(pianos.size());
        for (Map.Entry<String, String> e : pianos.entrySet()) {
            entries.add(e.getKey() + ";" + e.getValue());
        }
        YamlConfiguration config = new YamlConfiguration();
        config.set("pianos", entries);
        try {
            if (!plugin.getDataFolder().isDirectory() && !plugin.getDataFolder().mkdirs()) {
                plugin.getLogger().warning("无法创建插件数据目录，钢琴登记只保存在内存里。");
                return;
            }
            config.save(file);
        } catch (IOException ex) {
            plugin.getLogger().warning("保存 pianos.yml 失败：" + ex.getMessage());
        }
    }
}
