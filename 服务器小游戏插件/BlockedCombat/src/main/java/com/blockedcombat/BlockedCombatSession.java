package com.blockedcombat;

import com.hub.session.EndReason;
import com.hub.session.GameSession;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;

import java.util.List;

final class BlockedCombatSession extends GameSession {

    private final BlockedCombatManager manager;
    private final BlockedCombatArena arena;
    private boolean timedOut;

    BlockedCombatSession(BlockedCombatManager manager, BlockedCombatArena arena) {
        super(BlockedCombatManager.NAMESPACE, arena.getName(), null, arena.runtimeKey());
        this.manager = manager;
        this.arena = arena;
        arena.bindSession(this);
        rules().noHunger(true).noItemDrop(true);
        enterWaiting();
    }

    BlockedCombatArena arena() {
        return arena;
    }

    void start() {
        enterRunning();
    }

    void complete(boolean timeUp) {
        timedOut = timeUp;
        end(EndReason.ROUND_END);
    }

    void track(BukkitTask task) {
        ownTask(task);
    }

    boolean canFight(Player player) {
        return arena.isRunning() && !arena.isFilling() && has(player.getUniqueId())
                && arena.getLives().getOrDefault(player.getUniqueId(), 0) > 0;
    }

    @Override
    protected void onStart() {
        rules().noHunger(false).noItemDrop(false);
        manager.beginRound(arena);
    }

    @Override
    protected void onEnd(EndReason reason) {
        manager.finish(arena, reason, timedOut);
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
    protected boolean protectsArenaInteractions() {
        return true;
    }

    @Override
    protected void onBlockBreak(BlockBreakEvent event) {
        if (!canFight(event.getPlayer()) || !editable(event.getBlock())) {
            event.setCancelled(true);
        }
    }

    @Override
    protected void onBlockPlace(BlockPlaceEvent event) {
        if (!canFight(event.getPlayer()) || !editable(event.getBlock())) {
            event.setCancelled(true);
        }
    }

    private boolean editable(Block block) {
        // 顶部玻璃、四壁、底板和出生点脚下的基岩都不能被挖掉或炸掉。
        return arena.contains(block.getLocation(), -1) && block.getType() != Material.BEDROCK;
    }

    @Override
    protected void onPlayerInteract(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK && event.getAction() != Action.RIGHT_CLICK_AIR) {
            return;
        }
        Player player = event.getPlayer();
        ItemStack item = event.getItem();
        if (has(player.getUniqueId()) && event.getHand() == EquipmentSlot.HAND) {
            if (manager.isLeaveBed(item)) {
                event.setCancelled(true);
                manager.leave(player);
                return;
            }
            if (manager.isStartPaper(item)) {
                event.setCancelled(true);
                manager.handleStartPaper(player);
                return;
            }
        }
        Block clicked = event.getClickedBlock();
        if (clicked == null || !arena.contains(clicked.getLocation(), 0)) {
            return;
        }
        if (!canFight(player)) {
            event.setCancelled(true);
        } else if (item != null && item.getType() == Material.FLINT_AND_STEEL
                && clicked.getType() == Material.OBSIDIAN) {
            event.setCancelled(true);
            manager.msg(player, "&c场内不能造下界传送门。");
        }
    }

    @Override
    protected void onEntityDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player victim)) {
            return;
        }
        if (!canFight(victim)) {
            event.setCancelled(true);
            return;
        }
        if (event instanceof EntityDamageByEntityEvent by && resolveAttacker(by) instanceof Player attacker
                && (!canFight(attacker) || arena.getMode() == BlockedCombatArena.Mode.TEAM
                    && arena.getTeamOf().getOrDefault(attacker.getUniqueId(), -1)
                        .equals(arena.getTeamOf().getOrDefault(victim.getUniqueId(), -2)))) {
            event.setCancelled(true);
        }
    }

    private static Entity resolveAttacker(EntityDamageByEntityEvent event) {
        if (event.getDamager() instanceof Projectile projectile && projectile.getShooter() instanceof Player player) {
            return player;
        }
        return event.getDamager();
    }

    @Override
    protected void onPlayerDeath(PlayerDeathEvent event) {
        Player player = event.getEntity();
        if (manager.handleDeath(player, player.getKiller())) {
            event.deathMessage(null);
        }
    }

    @Override
    protected void onPlayerRespawn(PlayerRespawnEvent event) {
        manager.onRespawn(this, event);
    }

    @Override
    protected void onPlayerQuit(Player player) {
        manager.leave(player, true);
    }

    @Override
    protected void onPlayerMove(PlayerMoveEvent event) {
        Location to = event.getTo();
        if (!arena.isRunning() && to.getY() < to.getWorld().getMinHeight() - 10) {
            event.setTo(arena.getLobby());
            manager.msg(event.getPlayer(), "&c你掉出了等待室，已送回等待点。");
        }
    }

    @Override
    protected void onGameEvent(Event event) {
        switch (event) {
            case EntityExplodeEvent explosion -> restrictExplosion(explosion, explosion.blockList());
            case BlockExplodeEvent explosion -> restrictExplosion(explosion, explosion.blockList());
            case PlayerPortalEvent portal -> portal.setCancelled(true);
            case PlayerBucketEmptyEvent empty -> {
                if (!canFight(empty.getPlayer()) || !editable(empty.getBlock())) {
                    empty.setCancelled(true);
                }
            }
            case PlayerBucketFillEvent fill -> {
                if (!canFight(fill.getPlayer()) || !editable(fill.getBlock())) {
                    fill.setCancelled(true);
                }
            }
            case BlockFromToEvent flow -> {
                if (!editable(flow.getBlock()) || !editable(flow.getToBlock())) {
                    flow.setCancelled(true);
                }
            }
            case BlockPistonExtendEvent piston -> {
                if (!editable(piston.getBlock().getRelative(piston.getDirection()))
                        || piston.getBlocks().stream().anyMatch(b -> !editable(b)
                        || !editable(b.getRelative(piston.getDirection())))) {
                    piston.setCancelled(true);
                }
            }
            case BlockPistonRetractEvent piston -> {
                if (piston.getBlocks().stream().anyMatch(b -> !editable(b))) {
                    piston.setCancelled(true);
                }
            }
            default -> {
            }
        }
    }

    private void restrictExplosion(Cancellable event, List<Block> blocks) {
        if (!arena.isRunning() || arena.isFilling()) {
            event.setCancelled(true);
        } else {
            blocks.removeIf(block -> !editable(block));
        }
    }
}
