package com.bridge.npc;

import com.bridge.BridgePlugin;
import com.bridge.util.Yaml;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import java.io.File;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 大厅 NPC 管理：创建/删除/持久化/点击分发。
 */
public class NpcManager {

    private final BridgePlugin plugin;
    private final NpcRenderer renderer;
    private final File file;
    private final Map<String, Npc> npcs = new LinkedHashMap<>();
    private int counter = 1;

    public NpcManager(BridgePlugin plugin) {
        this.plugin = plugin;
        this.renderer = new NpcRenderer(plugin);
        this.file = new File(plugin.getDataFolder(), "npcs.yml");
    }

    public NpcRenderer renderer() {
        return renderer;
    }

    public Collection<Npc> all() {
        return npcs.values();
    }

    public Npc get(String id) {
        return id == null ? null : npcs.get(id);
    }

    public void load() {
        npcs.clear();
        if (!file.exists()) {
            return;
        }
        YamlConfiguration config = Yaml.load(file);
        ConfigurationSection root = config.getConfigurationSection("npcs");
        if (root == null) {
            return;
        }
        for (String id : root.getKeys(false)) {
            ConfigurationSection section = root.getConfigurationSection(id);
            if (section == null) {
                continue;
            }
            try {
                npcs.put(id, Npc.read(plugin, id, section));
                counter++;
            } catch (Exception ex) {
                plugin.getLogger().warning("读取 NPC " + id + " 失败: " + ex.getMessage());
            }
        }
        plugin.debug("已加载 " + npcs.size() + " 个 NPC。");
    }

    public void save() {
        YamlConfiguration config = new YamlConfiguration();
        ConfigurationSection root = config.createSection("npcs");
        for (Npc npc : npcs.values()) {
            npc.write(root.createSection(npc.getId()));
        }
        File dir = plugin.getDataFolder();
        if (!dir.exists() && !dir.mkdirs()) {
            return;
        }
        Yaml.save(config, file);
    }

    public Npc create(Location location, String typeId, String displayName, String skinName) {
        String id;
        do {
            id = "npc" + counter++;
        } while (npcs.containsKey(id));
        if (displayName == null || displayName.trim().isEmpty()) {
            com.bridge.model.Format format = com.bridge.model.Format.fromId(
                    typeId != null && typeId.startsWith("join:") ? typeId.substring(5) : typeId);
            displayName = format == null ? "&b&l战桥" : "&b&l" + format.display();
        }
        Npc npc = Npc.create(plugin, location, typeId, displayName, skinName);
        if (npc == null) {
            return null;
        }
        npc.setId(id);
        npcs.put(id, npc);
        save();
        renderer.render(npc);
        return npc;
    }

    public boolean remove(String id) {
        if (id == null || npcs.remove(id) == null) {
            return false;
        }
        renderer.remove(id);
        save();
        return true;
    }

    public void spawnAll() {
        renderer.clear();
        for (Npc npc : npcs.values()) {
            renderer.render(npc);
        }
        renderer.refreshAll();
    }

    public void refresh(Player player) {
        renderer.refresh(player);
    }

    public void tick() {
        renderer.tick();
    }

    public void tickLook() {
        renderer.tickLook();
    }

    public void close() {
        renderer.clear();
    }

    public List<String> ids() {
        return new ArrayList<>(npcs.keySet());
    }

    public void handleClick(Player player, String id, boolean leftClick) {
        Npc npc = npcs.get(id);
        if (npc == null) {
            return;
        }
        plugin.debug(player.getName() + " 点击了 NPC " + id + " (" + (leftClick ? "左键" : "右键") + ")");
        npc.interact(player);
    }
}
