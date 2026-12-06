package com.cloudwalk;

import com.hub.region.ArenaRegion;
import com.hub.session.EndReason;
import com.hub.session.GameSession;
import org.bukkit.entity.Entity;
import org.bukkit.event.Event;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.EquipmentSlot;

/** 常驻主城的设施会话，负责公共排行榜；参与者各有自己的对局。 */
final class CloudWalkVenueSession extends GameSession {

    private final CloudWalkManager manager;

    CloudWalkVenueSession(CloudWalkManager manager) {
        super(CloudWalkManager.NAMESPACE, "主城", null, null);
        this.manager = manager;
        enterWaiting();
        enterRunning();
    }

    @Override
    protected boolean endWhenEmpty() {
        return false;
    }

    @Override
    protected void onStart() {
    }

    @Override
    protected void onEnd(EndReason reason) {
    }

    @Override
    protected boolean ownsRegion(ArenaRegion region) {
        return false;
    }

    @Override
    protected boolean ownsInteraction(Entity entity) {
        return manager.isBoardInteraction(entity.getUniqueId());
    }

    @Override
    protected void onGameEvent(Event event) {
        if (event instanceof PlayerJoinEvent join) {
            manager.handleJoin(join.getPlayer());
        } else if (event instanceof PlayerInteractEntityEvent click && click.getHand() == EquipmentSlot.HAND) {
            click.setCancelled(true);
            manager.handleBoardClick(click.getPlayer(), click.getRightClicked().getUniqueId());
        }
    }
}
