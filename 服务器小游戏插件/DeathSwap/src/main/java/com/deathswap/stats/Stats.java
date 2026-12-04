package com.deathswap.stats;

import com.deathswap.DeathSwapPlugin;
import com.hub.data.PlayerStats;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.UUID;

/** 死亡交换战绩：对局数、胜场、击杀。统一写入 MiniGameLib/players.yml 的 deathswap 命名空间。 */
public final class Stats {

    private final DeathSwapPlugin plugin;
    private final boolean enabled;
    private final YamlConfiguration view;

    public Stats(DeathSwapPlugin plugin) {
        this.plugin = plugin;
        this.enabled = plugin.getConfig().getBoolean("stats.enabled", true);
        this.view = PlayerStats.load("deathswap", new File(plugin.getDataFolder(), "data.yml"));
    }

    public void addGame(UUID id, String name) {
        add("games", id, name);
    }

    public void addWin(UUID id, String name) {
        add("wins", id, name);
    }

    public void addKill(UUID id, String name) {
        add("kills", id, name);
    }

    private void add(String key, UUID id, String name) {
        if (!enabled || id == null) {
            return;
        }
        String path = key + "." + id;
        view.set(path, view.getInt(path, 0) + 1);
        view.set("names." + id, name);
    }

    public int games(UUID id) {
        return view.getInt("games." + id, 0);
    }

    public int wins(UUID id) {
        return view.getInt("wins." + id, 0);
    }

    public int kills(UUID id) {
        return view.getInt("kills." + id, 0);
    }

    public void save() {
        if (!enabled) {
            return;
        }
        try {
            PlayerStats.save("deathswap", view);
        } catch (IOException ex) {
            plugin.getLogger().warning("保存死亡交换战绩失败：" + ex.getMessage());
        }
    }
}
