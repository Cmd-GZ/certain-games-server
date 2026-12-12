package com.classicbedwars;

import com.hub.data.PlayerStats;
import com.hub.diagnostics.Failures;
import com.hub.util.Chat;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import java.io.File;
import java.io.IOException;
import java.util.Comparator;
import java.util.Map;
import java.util.UUID;

final class Profiles {
    private final YamlConfiguration data;
    private boolean dirty;

    Profiles(File old) {
        data = PlayerStats.load(ClassicBedWarsPlugin.KEY, old);
    }

    private ConfigurationSection view(UUID id) {
        String path = "players." + id;
        var sec = data.getConfigurationSection(path);
        return sec == null ? data.createSection(path) : sec;
    }

    void begin(Fighter f) {
        var p = view(f.id);
        p.set("name", f.name);
        long now = System.currentTimeMillis();
        if (p.getLong("first-play") <= 0) {
            p.set("first-play", now);
        }
        p.set("last-play", now);
        increment(f, "games-played", 0);
    }

    void increment(Fighter f, String key, int xp) {
        var p = view(f.id);
        p.set(key, p.getInt(key) + 1);
        experience(f, xp);
    }

    void experience(Fighter f, int amount) {
        var p = view(f.id);
        int level = Math.max(1, p.getInt("level", 1));
        int xp = p.getInt("xp") + amount;
        int cost = p.getInt("next-cost", Rules.nextLevelCost(level));
        if (cost <= 0) {
            cost = Rules.nextLevelCost(level);
        }
        while (xp >= cost) {
            xp -= cost;
            cost = Rules.nextLevelCost(++level);
        }
        p.set("level", level);
        p.set("xp", xp);
        p.set("next-cost", cost);
        dirty = true;
    }

    Map<Integer, Product> quick(UUID id) {
        var section = view(id).getConfigurationSection("quick");
        if (section == null) {
            return Product.DEFAULT_QUICK;
        }
        Map<Integer, Product> result = new java.util.LinkedHashMap<>();
        for (int slot : Product.QUICK_SLOTS) {
            Product product = Product.lookup(section.getString(Integer.toString(slot)));
            if (product != null) {
                result.put(slot, product);
            }
        }
        return result;
    }

    void setQuick(Player player, int slot, Product choice) {
        if (!Product.QUICK_SLOTS.contains(slot)) {
            return;
        }
        var current = quick(player.getUniqueId());
        var section = view(player.getUniqueId()).createSection("quick");
        current.forEach((key, item) -> {
            if (key != slot && item != choice) {
                section.set(key.toString(), item.id());
            }
        });
        if (choice != null) {
            section.set(Integer.toString(slot), choice.id());
        }
        dirty = true;
        save();
    }

    void show(CommandSender sender, String name) {
        ConfigurationSection players = data.getConfigurationSection("players");
        if (players != null) {
            for (String id : players.getKeys(false)) {
                ConfigurationSection p = players.getConfigurationSection(id);
                if (p == null || !name.equalsIgnoreCase(p.getString("name"))) {
                    continue;
                }
                Chat.send(sender, "&c传统起床 &f" + name + " &e" + p.getInt("level", 1) + "✩ &7"
                        + p.getInt("xp") + "/" + p.getInt("next-cost", 500) + " 经验");
                Chat.send(sender, "&7对局 " + p.getInt("games-played") + "  胜 " + p.getInt("wins")
                        + "  负 " + p.getInt("losses") + "  拆床 " + p.getInt("beds-destroyed"));
                Chat.send(sender, "&7击杀 " + p.getInt("kills") + "  死亡 " + p.getInt("deaths")
                        + "  最终击杀 " + p.getInt("final-kills") + "  最终死亡 " + p.getInt("final-deaths"));
                return;
            }
        }
        Chat.send(sender, "&7尚无该玩家的传统起床战绩。");
    }

    void top(CommandSender sender) {
        Chat.send(sender, "&e传统起床战争 · 胜场排行");
        var players = data.getConfigurationSection("players");
        if (players != null) {
            players.getKeys(false).stream().map(players::getConfigurationSection)
                    .filter(p -> p != null && p.isString("name"))
                    .sorted(Comparator.comparingInt((ConfigurationSection p) -> p.getInt("wins")).reversed()
                            .thenComparing(p -> p.getString("name")))
                    .limit(10).forEach(p -> Chat.send(sender, "&f" + p.getString("name")
                            + " &7胜 " + p.getInt("wins") + "  拆床 " + p.getInt("beds-destroyed")));
        }
    }

    void save() {
        if (!dirty) {
            return;
        }
        try {
            PlayerStats.save(ClassicBedWarsPlugin.KEY, data);
            dirty = false;
        } catch (IOException ex) {
            Failures.recordAndWarn("ClassicBedWars.战绩保存", ex);
        }
    }
}
