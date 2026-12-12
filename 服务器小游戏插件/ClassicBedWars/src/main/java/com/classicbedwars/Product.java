package com.classicbedwars;

import org.bukkit.Material;

import java.util.List;
import java.util.Locale;
import java.util.Map;

import static com.classicbedwars.Product.Currency.*;
import static com.classicbedwars.Product.Page.*;

/** 旧 shop.yml 的 35 个货位。商品 id 同时兼容旧快捷购买记录，显示名不参与查找。 */
enum Product {
    WOOL(BLOCKS, 19, "羊毛", 16, iron(4, Material.WHITE_WOOL)),
    CLAY(BLOCKS, 20, "硬化黏土", 16, iron(12, Material.WHITE_TERRACOTTA)),
    GLASS(BLOCKS, 21, "防爆玻璃", 4, iron(12, Material.GLASS)),
    STONE(BLOCKS, 22, "末地石", 16, iron(24, Material.END_STONE)),
    LADDER(BLOCKS, 23, "梯子", 16, iron(4, Material.LADDER)),
    WOOD(BLOCKS, 24, "橡木木板", 16, gold(4, Material.OAK_PLANKS)),
    OBSIDIAN(BLOCKS, 25, "黑曜石", 4, emerald(4, Material.OBSIDIAN)),
    STONE_SWORD(MELEE, 19, "石剑", 1, iron(10, Material.STONE_SWORD)),
    IRON_SWORD(MELEE, 20, "铁剑", 1, gold(7, Material.IRON_SWORD)),
    DIAMOND_SWORD(MELEE, 21, "钻石剑", 1, emerald(4, Material.DIAMOND_SWORD)),
    STICK(MELEE, 22, "击退 I 木棍", 1, gold(10, Material.STICK)),
    CHAINMAIL(ARMOR, 19, "永久锁链护甲", 1, iron(40, Material.CHAINMAIL_BOOTS)),
    IRON_ARMOR(ARMOR, 20, "永久铁护甲", 1, gold(12, Material.IRON_BOOTS)),
    DIAMOND_ARMOR(ARMOR, 21, "永久钻石护甲", 1, emerald(6, Material.DIAMOND_BOOTS)),
    SHEARS(TOOLS, 19, "永久剪刀", 1, iron(20, Material.SHEARS)),
    PICKAXE(TOOLS, 20, "镐", 1, iron(10, Material.WOODEN_PICKAXE), iron(10, Material.IRON_PICKAXE),
            gold(3, Material.GOLDEN_PICKAXE), gold(6, Material.DIAMOND_PICKAXE)),
    AXE(TOOLS, 21, "斧", 1, iron(10, Material.WOODEN_AXE), iron(10, Material.IRON_AXE),
            gold(3, Material.GOLDEN_AXE), gold(6, Material.DIAMOND_AXE)),
    ARROW(RANGED, 19, "箭", 8, gold(2, Material.ARROW)),
    BOW1(RANGED, 20, "弓", 1, gold(12, Material.BOW)),
    BOW2(RANGED, 21, "弓 · 力量 I", 1, gold(24, Material.BOW)),
    BOW3(RANGED, 22, "弓 · 力量 I 冲击 I", 1, emerald(6, Material.BOW)),
    SPEED_POTION(POTIONS, 19, "速度 II · 45 秒", 1, emerald(1, Material.POTION)),
    JUMP_POTION(POTIONS, 20, "跳跃提升 V · 45 秒", 1, emerald(1, Material.POTION)),
    INVISIBILITY(POTIONS, 21, "隐身 · 30 秒", 1, emerald(2, Material.POTION)),
    GOLDEN_APPLE(UTILITY, 19, "金苹果", 1, gold(3, Material.GOLDEN_APPLE)),
    BEDBUG(UTILITY, 20, "蠹虫雪球", 1, iron(40, Material.SNOWBALL)),
    DREAM_DEFENDER(UTILITY, 21, "铁傀儡守卫", 1, iron(120, Material.IRON_GOLEM_SPAWN_EGG)),
    FIREBALL(UTILITY, 22, "火球", 1, iron(40, Material.FIRE_CHARGE)),
    TNT(UTILITY, 23, "TNT", 1, gold(4, Material.TNT)),
    ENDER_PEARL(UTILITY, 24, "末影珍珠", 1, emerald(4, Material.ENDER_PEARL)),
    WATER_BUCKET(UTILITY, 25, "水桶", 1, gold(4, Material.WATER_BUCKET)),
    BRIDGE_EGG(UTILITY, 28, "搭桥蛋", 1, emerald(3, Material.EGG)),
    MAGIC_MILK(UTILITY, 29, "魔法牛奶 · 免疫陷阱", 1, gold(4, Material.MILK_BUCKET)),
    SPONGE(UTILITY, 30, "海绵", 1, gold(3, Material.SPONGE)),
    TOWER(UTILITY, 31, "速建防御塔", 1, iron(24, Material.CHEST));

    enum Page {
        QUICK("快捷购买", Material.NETHER_STAR), BLOCKS("方块", Material.TERRACOTTA),
        MELEE("近战", Material.GOLDEN_SWORD), ARMOR("护甲", Material.CHAINMAIL_BOOTS),
        TOOLS("工具", Material.STONE_PICKAXE), RANGED("远程", Material.BOW),
        POTIONS("药水", Material.BREWING_STAND), UTILITY("实用道具", Material.TNT);

        final String title;
        final Material icon;
        Page(String title, Material icon) {
            this.title = title;
            this.icon = icon;
        }
    }

    enum Currency {
        IRON(Material.IRON_INGOT, "&f铁锭"), GOLD(Material.GOLD_INGOT, "&6金锭"),
        DIAMOND(Material.DIAMOND, "&b钻石"), EMERALD(Material.EMERALD, "&a绿宝石");

        final Material type;
        final String name;
        Currency(Material type, String name) {
            this.type = type;
            this.name = name;
        }

        static boolean resource(Material mat) {
            return mat == Material.IRON_INGOT || mat == Material.GOLD_INGOT
                    || mat == Material.DIAMOND || mat == Material.EMERALD;
        }
    }

    record Tier(Currency currency, int cost, Material type) {}

    private static Tier iron(int amount, Material type) { return new Tier(IRON, amount, type); }
    private static Tier gold(int amount, Material type) { return new Tier(GOLD, amount, type); }
    private static Tier emerald(int amount, Material type) { return new Tier(EMERALD, amount, type); }

    static final List<Integer> QUICK_SLOTS = List.of(19, 20, 21, 22, 23, 24, 25,
            28, 29, 30, 31, 32, 33, 34, 37, 38, 39, 40, 41, 42, 43);
    static final Map<Integer, Product> DEFAULT_QUICK = Map.ofEntries(
            Map.entry(19, WOOL), Map.entry(20, STONE_SWORD), Map.entry(21, CHAINMAIL),
            Map.entry(23, BOW1), Map.entry(24, SPEED_POTION), Map.entry(25, TNT),
            Map.entry(28, WOOD), Map.entry(29, IRON_SWORD), Map.entry(30, IRON_ARMOR),
            Map.entry(31, SHEARS), Map.entry(32, ARROW), Map.entry(33, JUMP_POTION),
            Map.entry(34, WATER_BUCKET));
    final Page page;
    final int slot;
    final String title;
    final int count;
    final List<Tier> tiers;

    Product(Page page, int slot, String title, int count, Tier... tiers) {
        this.page = page;
        this.slot = slot;
        this.title = title;
        this.count = count;
        this.tiers = List.of(tiers);
    }

    int armorLevel() {
        return switch (this) {
            case CHAINMAIL -> 1;
            case IRON_ARMOR -> 2;
            case DIAMOND_ARMOR -> 3;
            default -> 0;
        };
    }

    String id() {
        return name().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    static Product lookup(String id) {
        if (id != null) {
            for (Product p : values()) {
                if (p.id().equals(id)) {
                    return p;
                }
            }
        }
        return null;
    }
}
