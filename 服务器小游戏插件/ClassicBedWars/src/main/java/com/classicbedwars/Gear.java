package com.classicbedwars;

import com.hub.util.Chat;
import org.bukkit.Color;
import org.bukkit.Material;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.Arrays;
import java.util.List;

import static com.classicbedwars.Product.Page.ARMOR;
import static com.classicbedwars.Product.Page.TOOLS;
import static com.classicbedwars.Team.Upgrade.PROTECTION;
import static com.classicbedwars.Team.Upgrade.SHARPNESS;

final class Gear {
    private static final List<String> LEGS = List.of("LEATHER", "CHAINMAIL", "IRON", "DIAMOND");

    static ItemStack named(Material type, String title, String... lines) {
        ItemStack item = new ItemStack(type);
        item.editMeta(meta -> {
            meta.displayName(Chat.noItalic(Chat.color(title)));
            meta.lore(Arrays.stream(lines).map(Chat::color).map(Chat::noItalic).toList());
        });
        return item;
    }

    void kit(Player p, Fighter f) {
        var inventory = p.getInventory();
        inventory.setItem(0, sword(Material.WOODEN_SWORD, f.team));
        f.tools.forEach((product, level) -> inventory.addItem(item(f, product, level - 1)));
        armor(p, f);
    }

    static boolean swordType(Material type) {
        return type == Material.WOODEN_SWORD || type == Material.STONE_SWORD
                || type == Material.IRON_SWORD || type == Material.DIAMOND_SWORD;
    }

    static boolean bound(ItemStack item) {
        if (item == null) {
            return false;
        }
        Material type = item.getType();
        return type == Material.WOODEN_SWORD || type == Material.SHEARS
                || type.name().endsWith("_PICKAXE") || type.name().endsWith("_AXE");
    }

    static boolean tool(Material type) {
        return type.name().endsWith("_AXE") || type.name().endsWith("_PICKAXE");
    }

    private ItemStack sword(Material material, Team team) {
        ItemStack sword = new ItemStack(material);
        sword.editMeta(meta -> meta.setUnbreakable(true));
        sharpen(sword, team);
        return sword;
    }

    private void sharpen(ItemStack item, Team team) {
        if (team.level(SHARPNESS) > 0) {
            item.addUnsafeEnchantment(Enchantment.SHARPNESS, 1);
        } else {
            item.removeEnchantment(Enchantment.SHARPNESS);
        }
    }

    void refreshSwords(Player p, Fighter f) {
        var inventory = p.getInventory();
        boolean better = false;
        for (ItemStack item : inventory.getContents()) {
            if (item != null && swordType(item.getType())) {
                if (item.getType() != Material.WOODEN_SWORD) {
                    better = true;
                }
                sharpen(item, f.team);
            }
        }
        if (better) {
            inventory.remove(Material.WOODEN_SWORD);
        } else if (!inventory.contains(Material.WOODEN_SWORD) && inventory.firstEmpty() != -1) {
            inventory.addItem(sword(Material.WOODEN_SWORD, f.team));
        }
    }

    void armor(Player p, Fighter f) {
        var inventory = p.getInventory();
        String material = LEGS.get(f.armor);
        inventory.setHelmet(piece(Material.LEATHER_HELMET, f.team));
        inventory.setChestplate(piece(Material.LEATHER_CHESTPLATE, f.team));
        inventory.setLeggings(piece(Material.valueOf(material + "_LEGGINGS"), f.team));
        inventory.setBoots(piece(Material.valueOf(material + "_BOOTS"), f.team));
    }

    private ItemStack piece(Material material, Team team) {
        ItemStack item = new ItemStack(material);
        item.editMeta(meta -> {
            meta.setUnbreakable(true);
            if (meta instanceof LeatherArmorMeta leather) {
                leather.setColor(team.side.leather);
            }
        });
        if (team.level(PROTECTION) > 0) {
            item.addUnsafeEnchantment(Enchantment.PROTECTION, team.level(PROTECTION));
        }
        return item;
    }

    private ItemStack potion(Product p, PotionEffectType type, int seconds, int level, Color color) {
        ItemStack item = named(Material.POTION, "&d" + p.title);
        item.editMeta(PotionMeta.class, meta -> {
            meta.setColor(color);
            meta.addCustomEffect(new PotionEffect(type, seconds * 20, level - 1, false,
                    type != PotionEffectType.INVISIBILITY), true);
        });
        return item;
    }

    ItemStack item(Fighter f, Product product, int tier) {
        Material mat = product.tiers.get(tier).type();
        if (swordType(mat)) {
            return sword(mat, f.team);
        }
        if (product == Product.SPEED_POTION) {
            return potion(product, PotionEffectType.SPEED, 45, 2, Color.AQUA);
        }
        if (product == Product.JUMP_POTION) {
            return potion(product, PotionEffectType.JUMP_BOOST, 45, 5, Color.LIME);
        }
        if (product == Product.INVISIBILITY) {
            return potion(product, PotionEffectType.INVISIBILITY, 30, 1, Color.GRAY);
        }
        var item = switch (product) {
            case WOOL -> new ItemStack(f.team.side.wool, product.count);
            case CLAY -> new ItemStack(f.team.side.clay, product.count);
            case MAGIC_MILK, FIREBALL, BEDBUG, DREAM_DEFENDER, TOWER, BRIDGE_EGG -> named(mat, "&b" + product.title);
            default -> new ItemStack(mat, product.count);
        };
        if (product.page == TOOLS || mat == Material.BOW) {
            item.editMeta(meta -> meta.setUnbreakable(true));
        }
        switch (product) {
            case STICK -> item.addUnsafeEnchantment(Enchantment.KNOCKBACK, 1);
            case BOW2, BOW3 -> {
                item.addEnchantment(Enchantment.POWER, 1);
                if (product == Product.BOW3) {
                    item.addEnchantment(Enchantment.PUNCH, 1);
                }
            }
            case PICKAXE -> {
                if (tier > 0) {
                    item.addEnchantment(Enchantment.EFFICIENCY, Math.min(3, tier + 1));
                }
                if (tier == 2) {
                    item.addUnsafeEnchantment(Enchantment.SHARPNESS, 2);
                }
            }
            case AXE -> item.addEnchantment(Enchantment.EFFICIENCY, Math.max(1, tier));
            default -> { }
        }
        return item;
    }

    boolean buy(Player player, Fighter f, Product product) {
        int level = f.owned(product);
        if (level >= product.tiers.size()) {
            Chat.send(player, "&c已拥有该装备或更高等级的装备。");
            return false;
        }
        var tier = product.tiers.get(level);
        var inv = player.getInventory();
        if (!inv.contains(tier.currency().type, tier.cost())) {
            Chat.send(player, "&c资源不足，需要 " + tier.cost() + " " + tier.currency().name);
            return false;
        }
        ItemStack[] after = payment(inv, tier.currency().type, tier.cost());
        if (product.page != ARMOR) {
            ItemStack receive = item(f, product, level);
            Material replace = level > 0 ? product.tiers.get(level - 1).type()
                    : swordType(receive.getType()) ? Material.WOODEN_SWORD : null;
            if (!insert(after, receive, replace)) {
                Chat.send(player, "&c背包没有足够的空间。");
                return false;
            }
        }
        // 先在快照上完成付款和放置，放不下时不扣费、不升阶。
        inv.setStorageContents(after);
        if (product.page == ARMOR) {
            f.armor = product.armorLevel();
            armor(player, f);
        } else if (product.page == TOOLS) {
            f.tools.put(product, level + 1);
        }
        return true;
    }

    static ItemStack[] payment(PlayerInventory inventory, Material currency, int due) {
        ItemStack[] after = inventory.getStorageContents();
        for (int i = 0; i < after.length && due > 0; i++) {
            ItemStack item = after[i];
            if (item != null && item.getType() == currency) {
                int count = Math.min(item.getAmount(), due);
                after[i] = count == item.getAmount() ? null : item.asQuantity(item.getAmount() - count);
                due -= count;
            }
        }
        if (due > 0) {
            throw new IllegalArgumentException("资源不足");
        }
        return after;
    }

    private static boolean insert(ItemStack[] after, ItemStack receive, Material replace) {
        int empty = -1;
        for (int i = 0; i < after.length; i++) {
            var item = after[i];
            if (item == null || item.isEmpty()) {
                if (empty < 0) {
                    empty = i;
                }
            } else if (item.getType() == replace) {
                after[i] = receive;
                return true;
            } else if (item.isSimilar(receive)) {
                int count = Math.min(receive.getAmount(), item.getMaxStackSize() - item.getAmount());
                if (count > 0) {
                    after[i] = item.asQuantity(item.getAmount() + count);
                    if (receive.getAmount() == count) {
                        return true;
                    }
                    receive = receive.asQuantity(receive.getAmount() - count);
                }
            }
        }
        if (empty < 0) {
            return false;
        }
        after[empty] = receive;
        return true;
    }
}
