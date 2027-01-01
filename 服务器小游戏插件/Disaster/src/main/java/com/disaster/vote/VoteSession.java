package com.disaster.vote;

import com.disaster.DisasterArena;
import com.disaster.DisasterPlugin;
import com.disaster.modifier.ModifierRegistry;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 一局的开局规则投票。 */
public final class VoteSession {

    private final DisasterPlugin plugin;
    private final DisasterArena arena;
    private final List<VoteOption> options = new ArrayList<>();
    private final Map<UUID, String> votes = new HashMap<>();
    private boolean open;

    public VoteSession(DisasterPlugin plugin, DisasterArena arena) {
        this.plugin = plugin;
        this.arena = arena;
        FileConfiguration config = plugin.getConfig();
        ConfigurationSection section = config.getConfigurationSection("voting.options");
        if (section != null) {
            for (String id : section.getKeys(false)) {
                ConfigurationSection entry = section.getConfigurationSection(id);
                if (entry == null) {
                    continue;
                }
                if (!ModifierRegistry.exists(id)) {
                    continue;
                }
                Material material = Material.matchMaterial(entry.getString("material", "PAPER"));
                if (material == null) {
                    material = Material.PAPER;
                }
                options.add(new VoteOption(id,
                        entry.getString("display", id),
                        material,
                        entry.getStringList("lore")));
            }
        }
    }

    public boolean isEnabled() {
        return plugin.getConfig().getBoolean("voting.enabled", true) && !options.isEmpty();
    }

    public List<VoteOption> options() {
        return options;
    }

    /** 打开投票界面并允许记录票（同一人可以反复打开改票，不清空已有票）。 */
    public void open(Player player) {
        if (!isEnabled() || player == null || !arena.isInGame(player.getUniqueId())) {
            return;
        }
        open = true;
        VoteGui.open(plugin, this, player);
    }

    public boolean isOpen() {
        return open;
    }

    public void close() {
        open = false;
        for (Player player : arena.onlinePlayers()) {
            VoteGui.close(player);
        }
    }

    public void vote(Player player, String optionId) {
        if (!open || !arena.isInGame(player.getUniqueId())) {
            return;
        }
        votes.put(player.getUniqueId(), optionId);
    }

    /** 玩家离场时清掉他的票，避免用已经不在场的人的票参与结算。 */
    public void removeVoter(UUID id) {
        votes.remove(id);
    }

    /** 采用全体在场玩家作分母，默认至少半数赞成。 */
    public List<String> resolve() {
        close();
        var config = plugin.getConfig();
        List<String> selected = Ballot.select(arena.getPlayers(), votes,
                options.stream().map(VoteOption::id).toList(),
                config.getDouble("voting.threshold", 0.5), config.getInt("voting.max-selected", 2));
        votes.clear();
        return selected;
    }
}
