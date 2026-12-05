package com.bridgepractice;

import com.hub.session.EndReason;
import com.hub.session.GameSession;
import com.hub.util.Chat;
import org.bukkit.Bukkit;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.EquipmentSlot;

import java.util.UUID;

/** 活动练习房间。路线常驻，每个玩家在房内有独立的计时和搭建记录。 */
final class PracticeRoom extends GameSession {

    private final BridgePracticePlugin plugin;
    private final BridgePracticeManager manager;
    final PracticeCourse course;
    UUID owner;
    boolean allowJoin = true;
    boolean allowBreakOthers;

    PracticeRoom(BridgePracticePlugin plugin, BridgePracticeManager manager, PracticeCourse course) {
        super(BridgePracticeManager.GAME_KEY, course.name());
        this.plugin = plugin;
        this.manager = manager;
        this.course = course;
        rules().noItemDrop(true);
        enterWaiting();
    }

    void start() {
        enterRunning();
    }

    @Override
    protected void onStart() {
    }

    @Override
    protected void onEnd(EndReason reason) {
        manager.closeRoom(this);
    }

    @Override
    protected void onPlayerQuit(Player player) {
        manager.leave(player, false);
    }

    @Override
    protected boolean ownsPlacedBlock(Block block) {
        return manager.tracksBlock(this, block);
    }

    @Override
    protected void onBlockPlace(BlockPlaceEvent event) {
        if (manager.practiceItem(event.getItemInHand()) != null) {
            event.setCancelled(true);
        }
    }

    @Override
    protected void onBlockBreak(BlockBreakEvent event) {
        Player player = event.getPlayer();
        if (!has(player.getUniqueId())) {
            event.setCancelled(true);
            Chat.send(player, "&c这是别人练习中的方块，不能拆。");
        } else if (!manager.canBreak(manager.session(player), event.getBlock())) {
            event.setCancelled(true);
            Chat.send(player, "&c只能拆掉自己这次搭的方块。");
        }
    }

    @Override
    protected void onObservedAction(Player player, Event event) {
        switch (event) {
            case BlockPlaceEvent place when !place.isCancelled() -> manager.notePlacement(player, place.getBlockPlaced());
            case BlockBreakEvent broken when !broken.isCancelled() -> manager.forgetBlock(this, broken.getBlock());
            default -> {
            }
        }
    }

    @Override
    protected void onPlayerInteract(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        BridgePracticeManager.PracticeItem item = manager.practiceItem(event.getItem());
        if (item == null) {
            return;
        }
        event.setCancelled(true);
        Player player = event.getPlayer();
        switch (event.getAction()) {
            case RIGHT_CLICK_AIR, RIGHT_CLICK_BLOCK -> {
                switch (item) {
                    case RESET -> {
                        manager.resetToStart(player);
                        Chat.send(player, "&a已回到出生点，本次搭的方块已清掉。");
                    }
                    case LEAVE -> manager.leave(player);
                    case ROOM -> manager.toggleJoin(player);
                    case ROOM_BREAK -> manager.toggleBreakOthers(player);
                }
            }
            default -> {
            }
        }
    }

    @Override
    protected void onEntityDamage(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player player && has(player.getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @Override
    protected void onPlayerRespawn(PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        var spawn = course.spawnPoint();
        if (spawn != null) {
            event.setRespawnLocation(spawn);
        }
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (has(player.getUniqueId())) {
                manager.resetToStart(player);
            }
        });
    }
}
