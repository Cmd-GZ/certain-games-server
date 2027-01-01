package com.disaster.modifier.impl;

import com.disaster.DisasterArena;
import com.disaster.modifier.GameModifier;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Player;

public class OneHeartModifier implements GameModifier {

    private static final double HEARTS = 2.0;

    @Override
    public String id() {
        return "one-heart";
    }

    @Override
    public void apply(DisasterArena arena) {
        for (Player player : arena.alivePlayers()) {
            AttributeInstance attribute = player.getAttribute(Attribute.MAX_HEALTH);
            if (attribute != null) {
                attribute.setBaseValue(HEARTS);
            }
            player.setHealth(Math.min(HEARTS, player.getHealth()));
        }
    }

    @Override
    public void tick(DisasterArena arena, int second) {
        for (Player player : arena.alivePlayers()) {
            if (player.getHealth() > HEARTS) {
                player.setHealth(HEARTS);
            }
        }
    }

    @Override
    public void revert(DisasterArena arena) {
        for (Player player : arena.onlinePlayers()) {
            AttributeInstance attribute = player.getAttribute(Attribute.MAX_HEALTH);
            if (attribute != null) {
                attribute.setBaseValue(20.0);
            }
            player.setHealth(Math.min(20.0, Math.max(1.0, player.getHealth())));
        }
    }
}
