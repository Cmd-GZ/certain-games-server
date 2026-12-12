package com.luckybedwars;

import com.hub.session.EndReason;
import com.hub.session.GameSession;
import com.hub.util.Chat;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

final class LuckyBedWarsSession extends GameSession {

    private final LuckyBedWarsManager manager;
    private final LuckyBedWarsArena arena;

    LuckyBedWarsSession(LuckyBedWarsManager manager, LuckyBedWarsArena arena) {
        super(LuckyBedWarsManager.STATS, arena.getName(), null, arena.room() == null ? null : arena.room().roomId);
        this.manager = manager;
        this.arena = arena;
        rules().noHunger(false);
        enterWaiting();
    }

    LuckyBedWarsArena arena() {
        return arena;
    }

    void start() {
        enterRunning();
    }

    void settle() {
        enterEnding();
    }

    @Override
    protected void onStart() {
        manager.beginMatch(arena);
    }

    @Override
    protected void onEnd(EndReason reason) {
        manager.finish(arena);
    }

    @Override
    protected boolean endWhenEmpty() {
        return false;
    }

    @Override
    protected boolean protectsArenaBlocks() {
        return true;
    }

    @Override
    protected void onPlayerQuit(Player player) {
        manager.disconnect(player);
    }

    @Override
    protected void onPlayerRespawn(PlayerRespawnEvent event) {
        manager.handleRespawn(event.getPlayer(), event);
    }

    @Override
    protected void onEntityDamage(EntityDamageEvent event) {
        if (event instanceof EntityDamageByEntityEvent damage) {
            manager.handleDamage(damage);
        }
    }

    @Override
    protected void onGameEvent(Event event) {
        if (arena.getState() == LuckyBedWarsArena.State.WAITING) {
            return;
        }
        switch (event) {
            case EntityExplodeEvent explosion -> explosion.blockList().clear();
            case BlockExplodeEvent explosion -> explosion.blockList().clear();
            case BlockPistonExtendEvent piston -> piston.setCancelled(true);
            case BlockPistonRetractEvent piston -> piston.setCancelled(true);
            case BlockBurnEvent burn -> burn.setCancelled(true);
            default -> {
            }
        }
    }

    @Override
    protected void onObservedAction(Player player, Event event) {
        if (arena.getState() != LuckyBedWarsArena.State.RUNNING) {
            return;
        }
        switch (event) {
            case BlockPlaceEvent place when !place.isCancelled() && inWorld(place.getBlockPlaced()) ->
                    arena.trackPlaced(place.getBlockPlaced());
            case BlockBreakEvent broken when !broken.isCancelled() && inWorld(broken.getBlock()) -> {
                if (arena.bedTeamAt(broken.getBlock()) != null) {
                    manager.handleBedBreak(player, arena, broken.getBlock());
                } else {
                    arena.untrackPlaced(broken.getBlock());
                }
            }
            default -> {
            }
        }
    }

    private boolean inWorld(Block block) {
        return block.getWorld().getName().equals(arena.getWorldName());
    }

    @Override
    protected void onPlayerDeath(PlayerDeathEvent event) {
        Player player = event.getEntity();
        event.deathMessage(null);
        if (arena.getState() == LuckyBedWarsArena.State.ENDING
                || arena.getState() == LuckyBedWarsArena.State.WAITING) {
            // 结算展示/等待室里死亡：不掉东西；重生后由 Manager 还原等待室或旁观。
            event.getDrops().clear();
            event.setKeepInventory(true);
            event.setKeepLevel(false);
            event.setDroppedExp(0);
            return;
        }
        if (arena.getState() != LuckyBedWarsArena.State.RUNNING) {
            return;
        }
        event.getDrops().clear();
        event.setKeepInventory(false);
        event.setKeepLevel(false);
        event.setDroppedExp(0);
        manager.handleDeath(player);
    }

    @Override
    protected void onBlockBreak(BlockBreakEvent event) {
        Player player = event.getPlayer();
        if (arena.getState() == LuckyBedWarsArena.State.WAITING
                || !inWorld(event.getBlock())) {
            return;
        }
        Block block = event.getBlock();
        if (arena.inBox(block.getLocation()) && isProtectedContainer(block.getType())) {
            // 木箱/陷阱箱/末影箱是地图设施，开局后不允许拆（爆炸/活塞/火烧在 Manager 里也拦）。
            event.setCancelled(true);
            Chat.send(player, "&c木箱和末影箱在开局后不能破坏。");
            return;
        }
        Team owner = arena.bedTeamAt(block);
        if (owner != null) {
            if (arena.getState() != LuckyBedWarsArena.State.RUNNING) {
                event.setCancelled(true);
                return;
            }
            if (!arena.contains(player.getUniqueId())) {
                event.setCancelled(true);
                return;
            }
            if (arena.teamOf(player) == owner) {
                event.setCancelled(true);
                Chat.send(player, "&c不能拆自己队的床。");
                return;
            }
            if (!arena.isBedAlive(owner)) {
                event.setCancelled(true);
                return;
            }
            event.setDropItems(false);
            return;
        }

        if (arena.getState() != LuckyBedWarsArena.State.RUNNING) {
            event.setCancelled(true);
            return;
        }
        if (!arena.contains(player.getUniqueId())) {
            event.setCancelled(true);
            return;
        }
        if (arena.isGenerated(block) || !arena.isPlaced(block)) {
            event.setCancelled(true);
            Chat.send(player, "&c地图方块不能破坏，只能拆对方的床。");
            return;
        }
    }

    @Override
    protected void onBlockPlace(BlockPlaceEvent event) {
        Player player = event.getPlayer();
        if (arena.getState() == LuckyBedWarsArena.State.WAITING || !inWorld(event.getBlockPlaced())) {
            return;
        }
        if (arena.getState() != LuckyBedWarsArena.State.RUNNING) {
            event.setCancelled(true);
            return;
        }
        if (!arena.contains(player.getUniqueId())) {
            event.setCancelled(true);
            return;
        }
        ItemStack item = event.getItemInHand();
        if (item != null && Tag.BEDS.isTagged(item.getType())) {
            event.setCancelled(true);
            Chat.send(player, "&c不能自己放床。");
            return;
        }
        if (!arena.inBox(event.getBlock().getLocation())) {
            event.setCancelled(true);
            Chat.send(player, "&c不能把方块放到场地外。");
        }
    }

    @Override
    protected void onPlayerInteract(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        if (event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        ItemStack item = event.getItem();
        if (item == null || item.getType().isAir()) {
            return;
        }
        if (event.getAction() != org.bukkit.event.block.Action.RIGHT_CLICK_AIR
                && event.getAction() != org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        if (manager.isWaitingItem(player, item, "leave-bed")
                || manager.isWaitingItem(player, item, "start-paper")
                || manager.isWaitingItem(player, item, "team-selector")) {
            event.setCancelled(true);
            manager.handleWaitingItem(player, item);
        }
    }

    private static boolean isProtectedContainer(Material type) {
        return type == Material.CHEST || type == Material.TRAPPED_CHEST || type == Material.ENDER_CHEST;
    }
}
