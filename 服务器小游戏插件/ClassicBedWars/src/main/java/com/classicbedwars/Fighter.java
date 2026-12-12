package com.classicbedwars;

import com.hub.util.Chat;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;

import java.util.EnumMap;
import java.util.Map;
import java.util.UUID;

/** 本局席位，暂离玩家保留永久装备和私有末影箱，绝不使用全服存档里的末影箱。 */
final class Fighter {
    final UUID id;
    final String name;
    final Inventory vault;
    final Map<Product, Integer> tools = new EnumMap<>(Product.class);
    Team team;
    int armor;
    int kills;
    int finals;
    int beds;
    int lives;
    int respawnAt = -1;
    int protectedUntil;
    int rejoinUntil = -1;
    int milkUntil;
    int nextFireball;
    int shoutAt;
    int lastHit;
    UUID attacker;
    boolean eliminated;
    boolean hidden;
    boolean left;
    boolean recorded;

    Fighter(Player player, Team team) {
        this.id = player.getUniqueId();
        this.name = player.getName();
        this.team = team;
        this.vault = Bukkit.createInventory(null, 27, Chat.color("&5末影箱"));
    }

    boolean online() {
        return !left && rejoinUntil < 0;
    }

    boolean alive() {
        return !left && !eliminated;
    }

    boolean fighting() {
        return alive() && online() && respawnAt < 0;
    }

    String title() {
        return team.side.prefix + name;
    }

    int owned(Product p) {
        if (p.armorLevel() > 0) {
            return armor >= p.armorLevel() ? 1 : 0;
        }
        return tools.getOrDefault(p, 0);
    }

    void downgrade() {
        tools.replaceAll((p, tier) -> Math.max(1, tier - 1));
    }
}
