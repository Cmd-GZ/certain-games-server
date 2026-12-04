package com.dreamcore;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerMoveEvent;

/** Falling into the void is the dream's way of waking you up. */
public final class VoidRescueListener implements Listener {

    private final World world;

    public VoidRescueListener(World world) {
        this.world = world;
    }

    @EventHandler(ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        if (!player.getWorld().equals(world)) {
            return;
        }
        if (event.getTo().getY() > 0.0) {
            return;
        }
        Location spawn = world.getSpawnLocation();
        player.teleport(spawn);
        player.setFallDistance(0.0f);
        player.sendActionBar(Component.text("你从梦里醒来。", NamedTextColor.LIGHT_PURPLE));
    }
}
