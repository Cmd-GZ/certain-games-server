package com.liarbar;

import com.hub.session.EndReason;
import com.hub.session.GameSession;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.Event;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDismountEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.hanging.HangingBreakEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.ItemStack;

/** 酒馆区域与每张活动牌桌共用同一套交互处理。 */
final class LiarBarSession extends GameSession {

    private final LiarBarManager manager;
    private final LiarBarTable table;

    LiarBarSession(LiarBarManager manager, LiarBarTable table) {
        super(LiarBarManager.KEY, table == null ? "酒馆" : table.getName(), null, null);
        this.manager = manager;
        this.table = table;
        enterWaiting();
        if (table == null) {
            enterRunning();
        }
    }

    void start() {
        enterRunning();
    }

    void settle() {
        enterEnding();
    }

    @Override
    protected boolean endWhenEmpty() {
        return false;
    }

    @Override
    protected void onStart() {
        if (table != null) {
            table.beginPlay();
        }
    }

    @Override
    protected void onEnd(EndReason reason) {
        if (table != null) {
            table.finishSession(reason);
        }
    }

    @Override
    protected boolean handlesVisitor(Player player) {
        return table == null && manager.room().inRoom(player.getLocation());
    }

    @Override
    protected boolean protectsArenaBlocks() {
        return table == null;
    }

    @Override
    protected boolean ownsConsumable(ItemStack item) {
        return table == null && manager.items().isLiquor(item);
    }

    @Override
    protected boolean ownsProjectile(Projectile projectile) {
        return table == null && manager.tracksBottle(projectile.getUniqueId());
    }

    @Override
    protected void onPlayerQuit(Player player) {
        manager.events().onQuit(player);
    }

    @Override
    protected void onPlayerInteract(PlayerInteractEvent event) {
        manager.events().onInteract(event);
    }

    @Override
    protected void onPlayerDropItem(PlayerDropItemEvent event) {
        manager.events().onDrop(event);
    }

    @Override
    protected void onBlockBreak(BlockBreakEvent event) {
        manager.events().onBreak(event);
    }

    @Override
    protected void onBlockPlace(BlockPlaceEvent event) {
        manager.events().onPlace(event);
    }

    @Override
    protected void onEntityDamage(EntityDamageEvent event) {
        manager.events().onDamage(event);
    }

    @Override
    protected void onGameEvent(Event event) {
        LiarBarEvents events = manager.events();
        switch (event) {
            case ProjectileHitEvent hit -> events.onProjectileHit(hit);
            case PlayerItemConsumeEvent consume -> events.onConsume(consume);
            case PlayerItemHeldEvent held -> events.onItemHeld(held);
            case EntityDismountEvent dismount -> events.onDismount(dismount);
            case BlockFromToEvent flow -> events.onBlockFromTo(flow);
            case HangingBreakEvent hanging -> events.onHangingBreak(hanging);
            case InventoryClickEvent click -> events.onInventoryClick(click);
            case InventoryDragEvent drag -> events.onInventoryDrag(drag);
            case PlayerSwapHandItemsEvent swap -> events.onSwap(swap);
            default -> {
            }
        }
    }
}
