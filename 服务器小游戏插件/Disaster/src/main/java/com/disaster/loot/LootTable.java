package com.disaster.loot;

import com.disaster.DisasterPlugin;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** 配置里的掉落表：MATERIAL:数量:权重。 */
public final class LootTable {

    public record Entry(Material material, int amount, int weight) {
    }

    private final List<Entry> entries = new ArrayList<>();

    public static LootTable fromConfig(DisasterPlugin plugin) {
        LootTable table = new LootTable();
        for (String line : plugin.getConfig().getStringList("loot.items")) {
            if (line == null || line.isBlank()) {
                continue;
            }
            String[] parts = line.split(":");
            Material material = Material.matchMaterial(parts[0].trim());
            if (material == null) {
                plugin.getLogger().warning("掉落表里的材料不存在：" + line);
                continue;
            }
            int amount = parts.length > 1 ? parseInt(parts[1], 1) : 1;
            int weight = parts.length > 2 ? parseInt(parts[2], 1) : 1;
            table.entries.add(new Entry(material, amount, Math.max(1, weight)));
        }
        return table;
    }

    private static int parseInt(String raw, int fallback) {
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException ex) {
            com.hub.diagnostics.Failures.recordAndWarn("Disaster.loot.amount", ex);
            return fallback;
        }
    }

    public boolean isEmpty() {
        return entries.isEmpty();
    }

    public ItemStack roll(Random random) {
        if (entries.isEmpty()) {
            return null;
        }
        int total = 0;
        for (Entry entry : entries) {
            total += entry.weight();
        }
        int roll = random.nextInt(total);
        for (Entry entry : entries) {
            roll -= entry.weight();
            if (roll < 0) {
                return new ItemStack(entry.material(), Math.max(1, entry.amount()));
            }
        }
        Entry last = entries.get(entries.size() - 1);
        return new ItemStack(last.material(), Math.max(1, last.amount()));
    }
}
