package com.classicbedwars;

import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.TextDisplay;

import java.util.ArrayDeque;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

final class Team {
    enum Upgrade {
        SHARPNESS("锋利附魔", Material.IRON_SWORD, 4),
        PROTECTION("强化护甲", Material.IRON_CHESTPLATE, 2, 4, 8, 16),
        HASTE("疯狂矿工", Material.GOLDEN_PICKAXE, 2, 4),
        FORGE("资源熔炉", Material.FURNACE, 2, 4, 6, 8),
        HEAL("治愈池", Material.BEACON, 1),
        DRAGON("额外末影龙", Material.DRAGON_EGG, 5);

        final String title;
        final Material icon;
        final int[] costs;

        Upgrade(String title, Material icon, int... costs) {
            this.title = title;
            this.icon = icon;
            this.costs = costs;
        }
    }

    enum Trap {
        BLIND("失明陷阱", Material.TRIPWIRE_HOOK, "让入侵者失明并减速 5 秒"),
        COUNTER("反击陷阱", Material.FEATHER, "基地内队友获得速度 II，持续 15 秒"),
        ALARM("报警陷阱", Material.REDSTONE_TORCH, "解除入侵者的隐身并公布名字"),
        FATIGUE("挖掘疲劳", Material.IRON_PICKAXE, "让入侵者挖掘疲劳 15 秒");

        final String title;
        final Material icon;
        final String description;
        Trap(String title, Material icon, String description) {
            this.title = title;
            this.icon = icon;
            this.description = description;
        }
    }

    final Arena.Base base;
    final Arena.Side side;
    final Map<Upgrade, Integer> upgrades = new EnumMap<>(Upgrade.class);
    final ArrayDeque<Trap> traps = new ArrayDeque<>();
    List<Block> bed = List.of();
    TextDisplay bedLabel;
    int trapCooldown;
    boolean participating;

    Team(Arena.Base base) {
        this.base = base;
        this.side = base.side();
    }

    int level(Upgrade upgrade) {
        return upgrades.getOrDefault(upgrade, 0);
    }

    boolean canRespawn() {
        return !bed.isEmpty();
    }

    void prepare(boolean occupied) {
        participating = occupied;
        bed = base.bedBlocks();
        if (!occupied) {
            destroyBed();
            return;
        }
        for (Block block : bed) {
            var original = (org.bukkit.block.data.type.Bed) block.getBlockData();
            var colored = (org.bukkit.block.data.type.Bed) side.bed.createBlockData();
            colored.setPart(original.getPart());
            colored.setFacing(original.getFacing());
            block.setBlockData(colored, false);
        }
    }

    void destroyBed() {
        if (bedLabel != null) {
            bedLabel.remove();
            bedLabel = null;
        }
        for (Block block : bed) {
            block.setType(Material.AIR, false);
        }
        bed = List.of();
    }
}
