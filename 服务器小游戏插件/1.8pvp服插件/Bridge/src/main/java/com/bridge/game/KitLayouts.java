package com.bridge.game;

import com.bridge.BridgePlugin;
import com.bridge.util.Yaml;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 每名玩家自己编辑的套装摆放(只改位置，不改物品本身)，保存在 kits.yml。
 * <p>
 * 槽位使用背包原始下标 0-35：0-8 是快捷栏，9-35 是背包。
 * 默认摆放：剑0、弓1、金苹果2、搭桥镐3、队伍方块4/5/6、箭9。
 */
public class KitLayouts {

    public static final int SWORD = 0;
    public static final int BOW = 1;
    public static final int APPLE = 2;
    public static final int PICKAXE = 3;
    public static final int BLOCKS = 4;
    public static final int ARROWS = 5;
    public static final int BLOCKS2 = 6;
    public static final int BLOCKS3 = 7;

    public static final String[] KEYS = {"sword", "bow", "apple", "pickaxe", "blocks", "arrows", "blocks2", "blocks3"};
    public static final int[] DEFAULTS = {0, 1, 2, 3, 4, 9, 5, 6};

    private final File file;
    private final Map<UUID, int[]> layouts = new LinkedHashMap<UUID, int[]>();

    public KitLayouts(BridgePlugin plugin) {
        this.file = new File(plugin.getDataFolder(), "kits.yml");
    }

    public void load() {
        layouts.clear();
        YamlConfiguration config = Yaml.load(file);
        ConfigurationSection root = config.getConfigurationSection("players");
        if (root == null) {
            return;
        }
        for (String key : root.getKeys(false)) {
            UUID uuid;
            try {
                uuid = UUID.fromString(key);
            } catch (IllegalArgumentException e) {
                continue;
            }
            ConfigurationSection section = root.getConfigurationSection(key);
            if (section == null) {
                continue;
            }
            int[] raw = new int[KEYS.length];
            for (int i = 0; i < KEYS.length; i++) {
                raw[i] = section.getInt(KEYS[i], DEFAULTS[i]);
            }
            layouts.put(uuid, sanitize(raw));
        }
    }

    public void save() {
        YamlConfiguration config = new YamlConfiguration();
        for (Map.Entry<UUID, int[]> entry : layouts.entrySet()) {
            int[] slots = entry.getValue();
            for (int i = 0; i < KEYS.length; i++) {
                config.set("players." + entry.getKey() + "." + KEYS[i], slots[i]);
            }
        }
        Yaml.save(config, file);
    }

    /** 取该玩家的槽位(防御性拷贝)，没有自定义时返回默认。 */
    public int[] get(UUID uuid) {
        int[] stored = layouts.get(uuid);
        return stored == null ? DEFAULTS.clone() : stored.clone();
    }

    public int slotOf(UUID uuid, int index) {
        return get(uuid)[index];
    }

    public void set(UUID uuid, int[] slots) {
        layouts.put(uuid, sanitize(slots));
        save();
    }

    public void reset(UUID uuid) {
        if (layouts.remove(uuid) != null) {
            save();
        }
    }

    public boolean isCustom(UUID uuid) {
        return layouts.containsKey(uuid);
    }

    public static int indexOf(String key) {
        for (int i = 0; i < KEYS.length; i++) {
            if (KEYS[i].equals(key)) {
                return i;
            }
        }
        return -1;
    }

    /** 把任意读入的槽位修正成 0-35 且互不重复。 */
    public static int[] sanitize(int[] raw) {
        int[] out = new int[KEYS.length];
        boolean[] used = new boolean[36];
        for (int i = 0; i < KEYS.length; i++) {
            int slot = raw != null && i < raw.length ? raw[i] : -1;
            if (slot < 0 || slot >= 36 || used[slot]) {
                slot = DEFAULTS[i];
            }
            if (used[slot]) {
                slot = firstFree(used);
            }
            used[slot] = true;
            out[i] = slot;
        }
        return out;
    }

    private static int firstFree(boolean[] used) {
        for (int i = 0; i < used.length; i++) {
            if (!used[i]) {
                return i;
            }
        }
        return 0;
    }
}
