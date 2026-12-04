package com.npcmenu.data;

import com.npcmenu.NpcMenuPlugin;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * npcs.yml / menus.yml / skins.yml 的读写。
 */
public class Storage {

    private final NpcMenuPlugin plugin;

    public Storage(NpcMenuPlugin plugin) {
        this.plugin = plugin;
    }

    private File file(String name) {
        return new File(plugin.getDataFolder(), name);
    }

    private YamlConfiguration load(String name) {
        File f = file(name);
        if (!f.exists()) {
            return new YamlConfiguration();
        }
        try {
            YamlConfiguration config = new YamlConfiguration();
            config.loadFromString(readUtf8(f));
            return config;
        } catch (Exception e) {
            plugin.getLogger().warning("读取 " + name + " 失败: " + e.getMessage());
            return new YamlConfiguration();
        }
    }

    private void save(String name, YamlConfiguration config) {
        File f = file(name);
        try {
            File dir = f.getParentFile();
            if (!dir.exists() && !dir.mkdirs()) {
                plugin.getLogger().warning("无法创建目录: " + dir);
            }
            writeUtf8(f, config.saveToString());
        } catch (Exception e) {
            plugin.getLogger().severe("保存 " + name + " 失败: " + e.getMessage());
        }
    }

    /**
     * 1.8.8 的 YamlConfiguration 读写文件时用的是 JVM 默认字符集（中文 Windows 上是 GBK），
     * 直接用它保存/读取会把中文写坏，所以这里统一强制 UTF-8。
     */
    public static String readUtf8(File file) throws IOException {
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }

    public static void writeUtf8(File file, String text) throws IOException {
        Files.write(file.toPath(), text.getBytes(StandardCharsets.UTF_8));
    }

    public void saveAll() {
        saveNpcs();
        saveMenus();
        saveSkins();
    }

    // ------------------------------------------------------------------ NPC

    public void saveNpcs() {
        YamlConfiguration config = new YamlConfiguration();
        config.options().header("NpcMenu NPC 数据，支持在游戏内用 /npc 指令或编辑界面修改。");
        for (NpcData npc : plugin.getNpcManager().all()) {
            config.createSection(npc.key(), npc.serialize());
        }
        save("npcs.yml", config);
    }

    public List<NpcData> loadNpcs() {
        List<NpcData> list = new ArrayList<NpcData>();
        YamlConfiguration config = load("npcs.yml");
        for (String key : config.getKeys(false)) {
            if ("npc".equalsIgnoreCase(key)) {
                // 兼容 list 形式
                for (Map<?, ?> raw : config.getMapList(key)) {
                    NpcData npc = fromMap(raw, String.valueOf(raw.get("id")));
                    if (npc != null) {
                        list.add(npc);
                    }
                }
                continue;
            }
            ConfigurationSection section = config.getConfigurationSection(key);
            if (section == null) {
                continue;
            }
            try {
                list.add(NpcData.deserialize(key, section));
            } catch (Exception e) {
                plugin.getLogger().warning("NPC " + key + " 数据损坏: " + e.getMessage());
            }
        }
        return list;
    }

    @SuppressWarnings("unchecked")
    private NpcData fromMap(Map<?, ?> raw, String key) {
        String id = raw.get("id") == null ? key : String.valueOf(raw.get("id"));
        NpcData npc = new NpcData(id);
        npc.setKey(key);
        npc.name = raw.get("name") == null ? id : String.valueOf(raw.get("name"));
        npc.world = raw.get("world") == null ? "world" : String.valueOf(raw.get("world"));
        npc.x = toDouble(raw.get("x"));
        npc.y = toDouble(raw.get("y"));
        npc.z = toDouble(raw.get("z"));
        npc.yaw = (float) toDouble(raw.get("yaw"));
        npc.pitch = (float) toDouble(raw.get("pitch"));
        npc.skinName = raw.get("skin-name") == null ? "" : String.valueOf(raw.get("skin-name"));
        npc.skinValue = raw.get("skin-value") == null ? "" : String.valueOf(raw.get("skin-value"));
        npc.skinSignature = raw.get("skin-signature") == null ? "" : String.valueOf(raw.get("skin-signature"));
        npc.menu = raw.get("menu") == null ? "" : String.valueOf(raw.get("menu"));
        npc.commands = toList(raw.get("commands"));
        npc.leftCommands = toList(raw.get("left-commands"));
        npc.permission = raw.get("permission") == null ? "" : String.valueOf(raw.get("permission"));
        npc.cooldown = (long) toDouble(raw.get("cooldown"));
        npc.lookClose = !Boolean.FALSE.equals(raw.get("look-close"));
        npc.hologram = toList(raw.get("hologram"));
        return npc;
    }

    private static double toDouble(Object o) {
        if (o instanceof Number) {
            return ((Number) o).doubleValue();
        }
        try {
            return Double.parseDouble(String.valueOf(o));
        } catch (Exception e) {
            return 0;
        }
    }

    private static List<String> toList(Object raw) {
        List<String> list = new ArrayList<String>();
        if (raw instanceof List) {
            for (Object o : (List<?>) raw) {
                if (o != null) {
                    list.add(String.valueOf(o));
                }
            }
        }
        return list;
    }

    // ----------------------------------------------------------------- 菜单

    public void saveMenus() {
        YamlConfiguration config = new YamlConfiguration();
        config.options().header("NpcMenu 菜单数据，支持在游戏内用 /menu 指令或编辑界面修改。");
        for (MenuData menu : plugin.getMenuService().all()) {
            config.createSection(menu.id, menu.serialize());
        }
        save("menus.yml", config);
    }

    public List<MenuData> loadMenus() {
        List<MenuData> list = new ArrayList<MenuData>();
        YamlConfiguration config = load("menus.yml");
        for (String key : config.getKeys(false)) {
            ConfigurationSection section = config.getConfigurationSection(key);
            if (section == null) {
                continue;
            }
            try {
                MenuData menu = MenuData.deserialize(key, section);
                list.add(menu);
            } catch (Exception e) {
                plugin.getLogger().warning("菜单 " + key + " 数据损坏: " + e.getMessage());
            }
        }
        return list;
    }

    // ----------------------------------------------------------------- 皮肤

    public void saveSkins() {
        YamlConfiguration config = new YamlConfiguration();
        config.options().header("皮肤缓存，请勿手动修改（可整个删除以强制刷新）。");
        for (Map.Entry<String, CachedSkin> entry : plugin.getSkins().cache().entrySet()) {
            CachedSkin skin = entry.getValue();
            ConfigurationSection section = config.createSection(entry.getKey().toLowerCase());
            section.set("name", skin.name);
            section.set("value", skin.value);
            section.set("signature", skin.signature);
            section.set("time", skin.time);
        }
        save("skins.yml", config);
    }

    public void loadSkins() {
        YamlConfiguration config = load("skins.yml");
        for (String key : config.getKeys(false)) {
            ConfigurationSection section = config.getConfigurationSection(key);
            if (section == null) {
                continue;
            }
            CachedSkin skin = new CachedSkin(
                    section.getString("name", key),
                    section.getString("value", ""),
                    section.getString("signature", ""),
                    section.getLong("time", 0L));
            if (skin.isComplete()) {
                plugin.getSkins().cache().put(key, skin);
            }
        }
    }

    /** 皮肤缓存条目。 */
    public static class CachedSkin {
        public final String name;
        public final String value;
        public final String signature;
        public final long time;

        public CachedSkin(String name, String value, String signature, long time) {
            this.name = name;
            this.value = value;
            this.signature = signature;
            this.time = time;
        }

        public boolean isComplete() {
            return value != null && !value.isEmpty();
        }
    }

    @SuppressWarnings("unused")
    private static Set<String> setOf(String... values) {
        Set<String> set = new LinkedHashSet<String>();
        for (String value : values) {
            set.add(value);
        }
        return set;
    }
}
