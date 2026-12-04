package com.luckybedwars;

import com.hub.util.Chat;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

/**
 * 所有事件先判定“是不是本插件的场地世界”，不是就直接放行。
 * <p>
 * 只有对局进行中（RUNNING/ENDING）才保护场地；等待阶段（WAITING）和幸运之柱一样
 * 允许自由放置/破坏，方便建场和改图，也不会因为设了等待室就把整个世界锁死。
 * <p>
 * 床的破坏由 BlockBreakEvent 接管：敌方拆床 → 允许 + 不掉落 + 交给 Manager 广播/淘汰；
 * 自己拆床、拆地图方块 → 取消。
 */
public final class LuckyBedWarsListener implements Listener {

    private final LuckyBedWarsManager manager;

    public LuckyBedWarsListener(LuckyBedWarsManager manager) {
        this.manager = manager;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDeath(PlayerDeathEvent event) {
        Player player = event.getEntity();
        LuckyBedWarsArena arena = manager.arenaOf(player);
        if (arena == null) {
            return;
        }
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

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onRespawn(PlayerRespawnEvent event) {
        manager.handleRespawn(event.getPlayer(), event);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        manager.setup().exit(event.getPlayer());
        manager.handleQuit(event.getPlayer());
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        manager.handleJoin(event.getPlayer());
    }

    @EventHandler
    public void onWorldLoad(WorldLoadEvent event) {
        manager.onWorldLoad(event.getWorld());
    }

    // 必须挂在 MONITOR（所有插件之后）并显式放行，不能用 HIGHEST：
    //  1) 猜猜乐（GuessTheBuild）在 NORMAL、不分世界地取消非 OP 的一切方块破坏（OP 豁免）；
    //  2) 起床战争（BedWars）在 HIGHEST、对自己场地世界里未开局的地图也取消非 OP 破坏。
    // 本插件在自己的场地世界里必须拿最后一句话，否则非 OP 玩家连自己刚放下的方块都拆不掉（OP 却可以）。
    // 只放行「等待阶段」和「本局玩家放置的方块」，地图方块/容器/床仍按下面的规则取消。
    @EventHandler(priority = EventPriority.MONITOR)
    public void onBreak(BlockBreakEvent event) {
        Player player = event.getPlayer();
        if (manager.isSetupEditing(player)) {
            return;
        }
        LuckyBedWarsArena arena = manager.arenaByWorld(event.getBlock().getWorld());
        if (arena == null) {
            return;
        }
        if (arena.getState() == LuckyBedWarsArena.State.WAITING) {
            // 还没开局（建场/等待阶段）：和幸运之柱一样不限制，随便拆
            event.setCancelled(false);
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
            event.setCancelled(false);
            event.setDropItems(false);
            manager.handleBedBreak(player, arena, block);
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
        // 玩家自己放的方块：显式覆盖其它插件在低优先级做的全局拦截。
        event.setCancelled(false);
        arena.untrackPlaced(block);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPlace(BlockPlaceEvent event) {
        if (event.isCancelled()) {
            return;
        }
        Player player = event.getPlayer();
        if (manager.isSetupEditing(player)) {
            return;
        }
        LuckyBedWarsArena arena = manager.arenaByWorld(event.getBlock().getWorld());
        if (arena == null) {
            return;
        }
        if (arena.getState() == LuckyBedWarsArena.State.WAITING) {
            // 还没开局（建场/等待阶段）：和幸运之柱一样不限制放置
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
            return;
        }
        arena.trackPlaced(event.getBlock());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInteract(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        if (manager.handleSetupInteract(player, event.getAction(), event.getItem(), event.getClickedBlock())) {
            event.setCancelled(true);
            return;
        }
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
                || manager.isWaitingItem(player, item, "start-paper")) {
            event.setCancelled(true);
            manager.handleWaitingItem(player, item);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDamage(EntityDamageByEntityEvent event) {
        if (event.getEntity() instanceof Player) {
            manager.handleDamage(event);
        }
    }

    @EventHandler
    public void onExplosion(EntityExplodeEvent event) {
        manager.handleExplosion(event);
    }

    @EventHandler
    public void onBlockExplosion(BlockExplodeEvent event) {
        manager.handleBlockExplosion(event);
    }

    @EventHandler
    public void onPistonExtend(BlockPistonExtendEvent event) {
        manager.handlePiston(event);
    }

    @EventHandler
    public void onPistonRetract(BlockPistonRetractEvent event) {
        manager.handlePiston(event);
    }

    @EventHandler
    public void onBurn(BlockBurnEvent event) {
        manager.handleBurn(event);
    }

    private static boolean isProtectedContainer(Material type) {
        return type == Material.CHEST || type == Material.TRAPPED_CHEST || type == Material.ENDER_CHEST;
    }
}
