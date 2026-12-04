package com.npcmenu.util;

import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import com.npcmenu.data.MenuItemData;
import org.bukkit.Material;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * 物品构建工具。
 */
public final class Items {

    private Items() {
    }

    public static Material parseMaterial(String raw) {
        if (raw == null) {
            return null;
        }
        String name = raw.trim();
        int idx = name.indexOf(':');
        if (idx > 0) {
            name = name.substring(0, idx);
        }
        name = name.toUpperCase(Locale.ROOT);
        Material material = Material.getMaterial(name);
        if (material == null && name.contains(":")) {
            material = Material.getMaterial(name.substring(name.indexOf(':') + 1));
        }
        return material;
    }

    public static int parseData(String raw, int def) {
        if (raw == null) {
            return def;
        }
        int idx = raw.indexOf(':');
        if (idx < 0 || idx + 1 >= raw.length()) {
            return def;
        }
        return Text.toInt(raw.substring(idx + 1), def);
    }

    public static ItemStack build(MenuItemData item) {
        return build(item, null);
    }

    public static ItemStack build(MenuItemData item, List<String> extraLore) {
        Material material = parseMaterial(item.material);
        if (material == null || material == Material.AIR) {
            material = Material.STONE;
        }
        int amount = Math.max(1, Math.min(64, item.amount));
        ItemStack stack = new ItemStack(material, amount, (short) Math.max(0, item.data));

        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            if (item.name != null && !item.name.isEmpty()) {
                meta.setDisplayName(Text.color(item.name));
            }
            List<String> lore = new ArrayList<String>();
            if (item.lore != null) {
                for (String line : item.lore) {
                    lore.add(Text.color(line));
                }
            }
            if (extraLore != null) {
                for (String line : extraLore) {
                    lore.add(Text.color(line));
                }
            }
            if (!lore.isEmpty()) {
                meta.setLore(lore);
            }
            stack.setItemMeta(meta);
            if (item.glow) {
                glow(stack);
            }
        }
        return stack;
    }

    public static ItemStack icon(Material material, int data, String name, List<String> lore) {
        Material mat = material == null ? Material.STONE : material;
        ItemStack stack = new ItemStack(mat, 1, (short) Math.max(0, data));
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            if (name != null && !name.isEmpty()) {
                meta.setDisplayName(Text.color(name));
            }
            if (lore != null && !lore.isEmpty()) {
                List<String> colored = new ArrayList<String>();
                for (String line : lore) {
                    colored.add(Text.color(line));
                }
                meta.setLore(colored);
            }
            stack.setItemMeta(meta);
        }
        return stack;
    }

    public static ItemStack icon(Material material, String name) {
        return icon(material, 0, name, null);
    }

    public static ItemStack icon(Material material, String name, List<String> lore) {
        return icon(material, 0, name, lore);
    }

    /**
     * 构建一个带自定义皮肤的头颅（1.8.8 通过反射写 CraftMetaSkull 的 GameProfile）。
     */
    public static ItemStack skull(UUID uuid, String profileName, String value, String signature,
                                  String name, List<String> lore) {
        ItemStack stack = new ItemStack(Material.SKULL_ITEM, 1, (short) 3);
        if (!(stack.getItemMeta() instanceof SkullMeta)) {
            return stack;
        }
        SkullMeta meta = (SkullMeta) stack.getItemMeta();
        try {
            if (value != null && !value.isEmpty()) {
                GameProfile profile = new GameProfile(
                        uuid == null ? UUID.randomUUID() : uuid,
                        profileName == null || profileName.isEmpty() ? "Steve" : profileName);
                Property property = (signature == null || signature.isEmpty())
                        ? new Property("textures", value)
                        : new Property("textures", value, signature);
                profile.getProperties().put("textures", property);
                Field field = meta.getClass().getDeclaredField("profile");
                field.setAccessible(true);
                field.set(meta, profile);
            } else {
                meta.setOwner(profileName == null || profileName.isEmpty() ? "Steve" : profileName);
            }
        } catch (Throwable ignored) {
            // 皮肤写不进去就退回普通头颅
        }
        if (name != null && !name.isEmpty()) {
            meta.setDisplayName(Text.color(name));
        }
        if (lore != null && !lore.isEmpty()) {
            List<String> colored = new ArrayList<String>();
            for (String line : lore) {
                colored.add(Text.color(line));
            }
            meta.setLore(colored);
        }
        stack.setItemMeta(meta);
        return stack;
    }

    public static void glow(ItemStack stack) {
        ItemMeta meta = stack.getItemMeta();
        if (meta == null) {
            return;
        }
        meta.addEnchant(Enchantment.DURABILITY, 1, true);
        meta.addItemFlags(ItemFlag.HIDE_ENCHANTS);
        stack.setItemMeta(meta);
    }

    public static String describeMaterial(ItemStack stack) {
        if (stack == null) {
            return "AIR";
        }
        return stack.getType().name() + (stack.getDurability() == 0 ? "" : ":" + stack.getDurability());
    }
}
