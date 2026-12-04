package com.blockedcombat;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.ItemStack;

/** 方块保护、PvP/友伤、死亡复活、越界与退出道具。 */
public class BlockedCombatListener implements Listener {

    private final BlockedCombatPlugin plugin;

    public BlockedCombatListener(BlockedCombatPlugin plugin) {
        this.plugin = plugin;
    }

    private BlockedCombatManager manager() {
        return plugin.getManager();
    }

    /**
     * HIGHEST + 先判断是不是自己场地：不是就直接 return，绝不影响别的世界/别的游戏。
     * 场内的方块对局中必须显式放行，否则会被 GTB 的全局保护吃掉（AGENTS.md 5.5）。
     */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onBlockBreak(BlockBreakEvent event) {
        Block block = event.getBlock();
        BlockedCombatArena arena = manager().arenaAt(block.getLocation());
        if (arena == null) {
            return;
        }
        Player player = event.getPlayer();
        if (arena.getState() != BlockedCombatArena.State.RUNNING
                || !manager().isParticipant(arena, player.getUniqueId())
                || arena.getLives().getOrDefault(player.getUniqueId(), 0) <= 0) {
            event.setCancelled(true);
            return;
        }
        if (event.isCancelled()) {
            event.setCancelled(false);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onBlockPlace(BlockPlaceEvent event) {
        Player player = event.getPlayer();
        BlockedCombatArena here = manager().arenaAt(event.getBlock().getLocation());
        if (here != null) {
            if (here.getState() != BlockedCombatArena.State.RUNNING
                    || !manager().isParticipant(here, player.getUniqueId())
                    || here.getLives().getOrDefault(player.getUniqueId(), 0) <= 0) {
                event.setCancelled(true);
            }
            return;
        }
        BlockedCombatArena own = manager().arenaOf(player.getUniqueId());
        if (own != null && own.getState() == BlockedCombatArena.State.RUNNING) {
            // 对局中把方块放到区域外（例如挖穿边界）一律禁止
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onInteract(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_AIR
                && event.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        Player player = event.getPlayer();
        BlockedCombatArena own = manager().arenaOf(player.getUniqueId());
        ItemStack item = event.getItem();
        if (own != null && item != null) {
            if (manager().isLeaveBed(item)) {
                event.setCancelled(true);
                manager().leave(player);
                return;
            }
            if (manager().isStartPaper(item)) {
                event.setCancelled(true);
                manager().handleStartPaper(player);
                return;
            }
        }
        Block clicked = event.getClickedBlock();
        if (clicked != null) {
            BlockedCombatArena arena = manager().arenaAt(clicked.getLocation());
            if (arena != null) {
                boolean allowed = arena.getState() == BlockedCombatArena.State.RUNNING
                        && manager().isParticipant(arena, player.getUniqueId())
                        && arena.getLives().getOrDefault(player.getUniqueId(), 0) > 0;
                if (!allowed) {
                    event.setCancelled(true);
                    return;
                }
                // 场内禁止用打火石点黑曜石造下界门
                if (item != null && item.getType() == Material.FLINT_AND_STEEL
                        && clicked.getType() == Material.OBSIDIAN) {
                    event.setCancelled(true);
                    manager().msg(player, "&c场内不能造下界传送门。");
                }
            }
        }
    }

    @EventHandler
    public void onDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player player)) {
            return;
        }
        BlockedCombatArena arena = manager().arenaOf(player.getUniqueId());
        if (arena == null) {
            return;
        }
        if (arena.getState() != BlockedCombatArena.State.RUNNING
                || arena.getLives().getOrDefault(player.getUniqueId(), 0) <= 0) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onDamageByEntity(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player victim)) {
            return;
        }
        BlockedCombatArena arena = manager().arenaOf(victim.getUniqueId());
        if (arena == null || arena.getState() != BlockedCombatArena.State.RUNNING) {
            return;
        }
        if (arena.getLives().getOrDefault(victim.getUniqueId(), 0) <= 0) {
            event.setCancelled(true);
            return;
        }
        Player attacker = resolveAttacker(event);
        if (attacker == null) {
            return;
        }
        if (!manager().isParticipant(arena, attacker.getUniqueId())
                || arena.getLives().getOrDefault(attacker.getUniqueId(), 0) <= 0) {
            event.setCancelled(true);
            return;
        }
        if (arena.getMode() == BlockedCombatArena.Mode.TEAM
                && arena.getTeamOf().getOrDefault(attacker.getUniqueId(), -1)
                .equals(arena.getTeamOf().getOrDefault(victim.getUniqueId(), -2))) {
            event.setCancelled(true);
        }
    }

    private Player resolveAttacker(EntityDamageByEntityEvent event) {
        if (event.getDamager() instanceof Player player) {
            return player;
        }
        if (event.getDamager() instanceof Projectile projectile
                && projectile.getShooter() instanceof Player player) {
            return player;
        }
        return null;
    }

    @EventHandler
    public void onFood(FoodLevelChangeEvent event) {
        if (event.getEntity() instanceof Player player) {
            BlockedCombatArena arena = manager().arenaOf(player.getUniqueId());
            if (arena != null && arena.getState() != BlockedCombatArena.State.RUNNING) {
                event.setCancelled(true);
            }
        }
    }

    @EventHandler
    public void onDrop(PlayerDropItemEvent event) {
        Player player = event.getPlayer();
        BlockedCombatArena arena = manager().arenaOf(player.getUniqueId());
        if (arena != null && arena.getState() != BlockedCombatArena.State.RUNNING) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDeath(PlayerDeathEvent event) {
        Player player = event.getEntity();
        Player killer = player.getKiller();
        if (manager().handleDeath(player, killer)) {
            event.deathMessage(null);
        }
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        org.bukkit.Location spawn = manager().respawnLocation(player);
        if (spawn == null) {
            return;
        }
        event.setRespawnLocation(spawn);
        Bukkit.getScheduler().runTask(plugin, () -> manager().afterRespawn(player));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        manager().handleQuit(event.getPlayer());
    }

    /** 等待室掉进虚空：送回等待点（对局中由每秒的越界检查负责判死）。 */
    @EventHandler
    public void onMove(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        BlockedCombatArena arena = manager().arenaOf(player.getUniqueId());
        if (arena == null || arena.getState() == BlockedCombatArena.State.RUNNING) {
            return;
        }
        org.bukkit.Location loc = player.getLocation();
        if (loc.getY() < loc.getWorld().getMinHeight() - 10 && arena.getLobby() != null) {
            player.teleport(arena.getLobby());
            manager().msg(player, "&c你掉出了等待室，已送回等待点。");
        }
    }

    /** 爆炸只破坏本场区域内的方块，不影响外面的建筑。 */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onExplode(EntityExplodeEvent event) {
        BlockedCombatArena arena = manager().arenaAt(event.getLocation());
        if (arena == null) {
            return;
        }
        if (arena.getState() != BlockedCombatArena.State.RUNNING) {
            event.setCancelled(true);
            return;
        }
        event.blockList().removeIf(block -> !arena.contains(block.getLocation(), 0));
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onBlockExplode(BlockExplodeEvent event) {
        BlockedCombatArena arena = manager().arenaAt(event.getBlock().getLocation());
        if (arena == null) {
            return;
        }
        if (arena.getState() != BlockedCombatArena.State.RUNNING) {
            event.setCancelled(true);
            return;
        }
        event.blockList().removeIf(block -> !arena.contains(block.getLocation(), 0));
    }

    @EventHandler
    public void onPortal(PlayerPortalEvent event) {
        if (manager().arenaOf(event.getPlayer().getUniqueId()) != null) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onBucketEmpty(PlayerBucketEmptyEvent event) {
        BlockedCombatArena arena = manager().arenaOf(event.getPlayer().getUniqueId());
        if (arena == null) {
            return;
        }
        if (arena.getState() != BlockedCombatArena.State.RUNNING
                || !manager().isParticipant(arena, event.getPlayer().getUniqueId())
                || arena.getLives().getOrDefault(event.getPlayer().getUniqueId(), 0) <= 0
                || !arena.contains(event.getBlock().getLocation(), 0)) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onBucketFill(PlayerBucketFillEvent event) {
        BlockedCombatArena arena = manager().arenaOf(event.getPlayer().getUniqueId());
        if (arena == null) {
            return;
        }
        if (arena.getState() != BlockedCombatArena.State.RUNNING
                || !manager().isParticipant(arena, event.getPlayer().getUniqueId())
                || arena.getLives().getOrDefault(event.getPlayer().getUniqueId(), 0) <= 0) {
            event.setCancelled(true);
        }
    }
}
