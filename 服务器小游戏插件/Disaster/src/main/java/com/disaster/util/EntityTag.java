package com.disaster.util;

import org.bukkit.NamespacedKey;
import org.bukkit.entity.Entity;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

/** 插件自己用的 PDC 键：实体/物品归属，重启后也能扫出来清理。 */
public final class EntityTag {

    public static NamespacedKey ARENA;
    public static NamespacedKey DISASTER;
    public static NamespacedKey ROUND;
    public static NamespacedKey LOOT;
    public static NamespacedKey GAME_ITEM;

    private EntityTag() {
    }

    public static void init(Plugin plugin) {
        ARENA = new NamespacedKey(plugin, "arena");
        DISASTER = new NamespacedKey(plugin, "disaster");
        ROUND = new NamespacedKey(plugin, "round");
        LOOT = new NamespacedKey(plugin, "loot");
        GAME_ITEM = new NamespacedKey(plugin, "game_item");
    }

    public static void tag(Entity entity, NamespacedKey key, String value) {
        if (entity == null) {
            return;
        }
        entity.getPersistentDataContainer().set(key, PersistentDataType.STRING, value);
    }

    public static String get(Entity entity, NamespacedKey key) {
        if (entity == null) {
            return null;
        }
        return entity.getPersistentDataContainer().get(key, PersistentDataType.STRING);
    }

    public static void tagItem(ItemStack item, NamespacedKey key, String value) {
        if (item == null) {
            return;
        }
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return;
        }
        meta.getPersistentDataContainer().set(key, PersistentDataType.STRING, value);
        item.setItemMeta(meta);
    }

    public static String itemTag(ItemStack item, NamespacedKey key) {
        if (item == null || !item.hasItemMeta()) {
            return null;
        }
        ItemMeta meta = item.getItemMeta();
        return meta == null ? null : meta.getPersistentDataContainer().get(key, PersistentDataType.STRING);
    }

    public static boolean isGameItem(ItemStack item, String value) {
        return value.equals(itemTag(item, GAME_ITEM));
    }
}
