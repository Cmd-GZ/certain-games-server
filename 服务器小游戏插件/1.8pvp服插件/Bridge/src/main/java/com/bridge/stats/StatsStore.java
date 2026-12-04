package com.bridge.stats;

import com.bridge.BridgePlugin;
import com.bridge.util.Yaml;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 战绩存储（YAML 持久化）。
 */
public class StatsStore {

    private final BridgePlugin plugin;
    private final File file;
    private final Map<UUID, PlayerStats> stats = new HashMap<>();
    private final Map<String, UUID> byName = new HashMap<>();
    private boolean dirty;

    public StatsStore(BridgePlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "stats.yml");
    }

    public void load() {
        stats.clear();
        byName.clear();
        if (!file.exists()) {
            return;
        }
        YamlConfiguration config = Yaml.load(file);
        ConfigurationSection root = config.getConfigurationSection("players");
        if (root == null) {
            return;
        }
        for (String key : root.getKeys(false)) {
            ConfigurationSection section = root.getConfigurationSection(key);
            if (section == null) {
                continue;
            }
            UUID uuid;
            try {
                uuid = UUID.fromString(key);
            } catch (IllegalArgumentException ex) {
                continue;
            }
            PlayerStats playerStats = PlayerStats.read(uuid, section);
            stats.put(uuid, playerStats);
            byName.put(playerStats.getName().toLowerCase(), uuid);
        }
        plugin.debug("已加载 " + stats.size() + " 名玩家的战绩。");
    }

    public void save() {
        YamlConfiguration config = new YamlConfiguration();
        ConfigurationSection root = config.createSection("players");
        for (PlayerStats playerStats : stats.values()) {
            playerStats.write(root.createSection(playerStats.getUuid().toString()));
        }
        File dir = plugin.getDataFolder();
        if (!dir.exists() && !dir.mkdirs()) {
            return;
        }
        Yaml.save(config, file);
        dirty = false;
    }

    public void saveIfDirty() {
        if (dirty) {
            save();
        }
    }

    public PlayerStats get(UUID uuid) {
        return uuid == null ? null : stats.get(uuid);
    }

    public PlayerStats getOrCreate(Player player) {
        PlayerStats playerStats = stats.get(player.getUniqueId());
        if (playerStats == null) {
            playerStats = new PlayerStats(player.getUniqueId(), player.getName());
            stats.put(player.getUniqueId(), playerStats);
            byName.put(player.getName().toLowerCase(), player.getUniqueId());
            dirty = true;
        } else {
            playerStats.setName(player.getName());
            registerName(playerStats);
        }
        return playerStats;
    }

    private void registerName(PlayerStats playerStats) {
        byName.put(playerStats.getName().toLowerCase(), playerStats.getUuid());
    }

    public PlayerStats byName(String name) {
        if (name == null) {
            return null;
        }
        UUID uuid = byName.get(name.toLowerCase());
        return uuid == null ? null : stats.get(uuid);
    }

    public void addGoal(Player player) {
        getOrCreate(player).addGoal();
        dirty = true;
    }

    public void addKill(Player killer) {
        getOrCreate(killer).addKill();
        dirty = true;
    }

    public void addDeath(Player victim) {
        getOrCreate(victim).addDeath();
        dirty = true;
    }

    public void addWin(Set<UUID> winners, Set<UUID> losers, Map<UUID, String> names) {
        if (winners != null) {
            for (UUID uuid : winners) {
                obtain(uuid, names).addWin();
            }
        }
        if (losers != null) {
            for (UUID uuid : losers) {
                obtain(uuid, names).addLoss();
            }
        }
        dirty = true;
        save();
    }

    private PlayerStats obtain(UUID uuid, Map<UUID, String> names) {
        PlayerStats playerStats = stats.get(uuid);
        if (playerStats == null) {
            String name = names == null ? null : names.get(uuid);
            if (name == null) {
                name = uuid.toString().substring(0, 8);
            }
            playerStats = new PlayerStats(uuid, name);
            stats.put(uuid, playerStats);
            registerName(playerStats);
        }
        return playerStats;
    }

    public List<PlayerStats> topWins(int limit) {
        List<PlayerStats> list = new ArrayList<>(stats.values());
        Collections.sort(list, new Comparator<PlayerStats>() {
            @Override
            public int compare(PlayerStats a, PlayerStats b) {
                int result = Integer.compare(b.getWins(), a.getWins());
                if (result != 0) {
                    return result;
                }
                return Integer.compare(b.getGoals(), a.getGoals());
            }
        });
        return limit(list, limit);
    }

    public List<PlayerStats> topGoals(int limit) {
        List<PlayerStats> list = new ArrayList<>(stats.values());
        Collections.sort(list, new Comparator<PlayerStats>() {
            @Override
            public int compare(PlayerStats a, PlayerStats b) {
                int result = Integer.compare(b.getGoals(), a.getGoals());
                if (result != 0) {
                    return result;
                }
                return Integer.compare(b.getWins(), a.getWins());
            }
        });
        return limit(list, limit);
    }

    private List<PlayerStats> limit(List<PlayerStats> list, int limit) {
        if (list.size() <= limit) {
            return list;
        }
        return new ArrayList<>(list.subList(0, limit));
    }

    public Set<UUID> allUuids() {
        return stats.keySet();
    }
}
