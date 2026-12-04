package com.bridge.util;

import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 物品构造工具。
 */
public final class Items {

    private Items() {
    }

    public static ItemStack make(Material material, int amount, String name, String... lore) {
        ItemStack stack = new ItemStack(material, Math.max(1, amount));
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            if (name != null) {
                meta.setDisplayName(Text.color(name));
            }
            if (lore != null && lore.length > 0) {
                List<String> lines = new ArrayList<String>();
                for (String line : lore) {
                    if (line != null) {
                        lines.add(Text.color(line));
                    }
                }
                meta.setLore(lines);
            }
            stack.setItemMeta(meta);
        }
        return stack;
    }

    public static ItemStack make(Material material, String name, String... lore) {
        return make(material, 1, name, lore);
    }

    /** 在已有物品上改名/加描述（保留材质与数据值）。 */
    public static ItemStack make(ItemStack base, String name, String... lore) {
        ItemStack stack = base.clone();
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            if (name != null) {
                meta.setDisplayName(Text.color(name));
            }
            if (lore != null && lore.length > 0) {
                List<String> lines = new ArrayList<String>();
                for (String line : lore) {
                    if (line != null) {
                        lines.add(Text.color(line));
                    }
                }
                meta.setLore(lines);
            }
            stack.setItemMeta(meta);
        }
        return stack;
    }

    /** 从物品里读名字(已带颜色)。 */
    public static String name(ItemStack stack) {
        if (stack == null || stack.getType() == Material.AIR || !stack.hasItemMeta()) {
            return null;
        }
        ItemMeta meta = stack.getItemMeta();
        return meta == null ? null : meta.getDisplayName();
    }

    public static boolean isNamed(ItemStack stack, String name) {
        String actual = name(stack);
        return actual != null && actual.equals(Text.color(name));
    }

    public static List<String> loreLines(String... lines) {
        return new ArrayList<String>(Arrays.asList(lines));
    }
}
