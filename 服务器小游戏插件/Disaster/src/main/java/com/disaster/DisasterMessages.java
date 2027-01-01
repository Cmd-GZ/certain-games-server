package com.disaster;

import org.bukkit.Bukkit;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;

import java.util.UUID;

/** 把死亡原因翻译成配置里的专属文案（death-messages 在 disasters.yml）。 */
public final class DisasterMessages {

    private final FileConfiguration disasters;

    public DisasterMessages(FileConfiguration disasters) {
        this.disasters = disasters;
    }

    public String death(Player victim, UUID killer, String disasterId) {
        String key = disasterId != null ? disasterId : (killer != null ? "pvp" : "generic");
        String template = disasters == null ? null
                : disasters.getString("death-messages." + key);
        if (template == null) {
            template = disasters == null ? null
                    : disasters.getString("death-messages.generic", "&7{player} 倒下了。");
        }
        if (template == null) {
            template = "&7{player} 倒下了。";
        }
        String killerName = "环境";
        if (killer != null) {
            Player killerPlayer = Bukkit.getPlayer(killer);
            killerName = killerPlayer != null ? killerPlayer.getName() : "某位玩家";
        }
        return template
                .replace("{player}", victim.getName())
                .replace("{killer}", killerName);
    }
}
