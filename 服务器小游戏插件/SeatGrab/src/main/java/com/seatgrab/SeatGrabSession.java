package com.seatgrab;

import com.hub.session.EndReason;
import com.hub.session.GameSession;
import com.hub.session.SessionState;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.hanging.HangingBreakEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;

import io.papermc.paper.event.player.PlayerStopUsingItemEvent;

/** 抢位占座事件：展示框交互、偷袋/投掷、击退笔、局内保护。 */
final class SeatGrabSession extends GameSession {

    private final SeatGrabPlugin plugin;
    private final SeatGrabManager manager;

    SeatGrabSession(SeatGrabPlugin plugin, SeatGrabManager manager, String roomId) {
        super(SeatGrabManager.ARCADE_KEY, SeatGrabManager.ARENA);
        this.plugin = plugin;
        this.manager = manager;
        bindRoom(roomId);
        rules().noItemDrop(true);
        enterWaiting();
    }

    void start() {
        enterRunning();
    }

    void settling() {
        enterEnding();
    }

    BukkitTask track(BukkitTask task) {
        return ownTask(task);
    }

    @Override
    protected void onStart() {
        // 开局的展示框和回合由 manager 初始化。
    }

    @Override
    protected boolean endWhenEmpty() {
        return state() == SessionState.WAITING;
    }

    @Override
    protected void onEnd(EndReason reason) {
        manager.finish(reason, parent() != null);
    }

    @Override
    protected void onPlayerInteract(PlayerInteractEvent event) {
        onWaitInteract(event);
        onInteract(event);
    }

    @Override
    protected void onEntityDamage(EntityDamageEvent event) {
        if (event instanceof EntityDamageByEntityEvent attack) {
            onDamageByEntity(attack);
        } else {
            onDamage(event);
        }
    }

    @Override
    protected void onGameEvent(Event event) {
        switch (event) {
            case PlayerInteractAtEntityEvent interact -> onInteractAtEntity(interact);
            case PlayerInteractEntityEvent interact -> onInteractEntity(interact);
            case PlayerStopUsingItemEvent stop -> onStopUsing(stop);
            case HangingBreakEvent hanging -> onHangingBreak(hanging);
            case InventoryClickEvent click -> onInventoryClick(click);
            case InventoryDragEvent drag -> onInventoryDrag(drag);
            case PlayerItemHeldEvent held -> onItemHeld(held);
            case PlayerSwapHandItemsEvent swap -> onSwapHands(swap);
            case EntityPickupItemEvent pickup -> manager.handlePickup(pickup);
            default -> { }
        }
    }

    // ---------- 等待室道具 ----------

    private void onWaitInteract(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_AIR && event.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        Player player = event.getPlayer();
        if (!manager.isWaiting(player)) {
            return;
        }
        ItemStack item = event.getItem();
        if (item == null) {
            return;
        }
        if (manager.isReturnItem(item)) {
            event.setCancelled(true);
            manager.leave(player, false);
            return;
        }
        if (manager.isStartItem(item)) {
            event.setCancelled(true);
            if (player.hasPermission("seatgrab.admin")) {
                manager.startGame(true);
            }
        }
    }

    // ---------- 展示框 / 玩家右键 ----------

    private void onInteractEntity(PlayerInteractEntityEvent event) {
        Player player = event.getPlayer();
        if (event.getRightClicked() instanceof ItemFrame frame) {
            if (!manager.isArenaFrame(frame)) {
                return;
            }
            event.setCancelled(true);
            if (event.getHand() == EquipmentSlot.HAND) {
                manager.handleFrameInteract(player, frame);
            }
            return;
        }
        if (event.getRightClicked() instanceof Player target && event.getHand() == EquipmentSlot.HAND) {
            if (manager.isPlaying(player) && manager.isPlaying(target)
                    && manager.isPen(player.getInventory().getItemInMainHand())) {
                event.setCancelled(true);
                manager.penHit(player, target);
            }
        }
    }

    /** 展示框还可能触发 at 事件，统一拦掉，避免旋转/取物品。 */
    private void onInteractAtEntity(PlayerInteractAtEntityEvent event) {
        if (event.getRightClicked() instanceof ItemFrame frame && manager.isArenaFrame(frame)) {
            event.setCancelled(true);
        }
    }

    // ---------- 偷袋蓄力 ----------

    /** 手里拿着别人袋子时，右键空气/方块开始蓄力（不取消事件，让原版 bundle 的“按住”状态生效）。 */
    private void onInteract(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_AIR && event.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        Player player = event.getPlayer();
        if (!manager.isPlaying(player) || event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        ItemStack item = event.getItem();
        if (item == null || !manager.isBagItem(item)) {
            return;
        }
        if (manager.isOwnBag(item, player)) {
            return;
        }
        if (manager.isCarrying(player)) {
            manager.startCharge(player);
        }
    }

    private void onStopUsing(PlayerStopUsingItemEvent event) {
        manager.finishCharge(event.getPlayer(), event.getTicksHeldFor());
    }

    // ---------- 击退笔：0 伤害 + 受击动画 ----------

    private void onDamageByEntity(EntityDamageByEntityEvent event) {
        if (event.getEntity() instanceof ItemFrame frame && manager.isArenaFrame(frame)) {
            event.setCancelled(true);
            return;
        }
        if (!(event.getEntity() instanceof Player victim)) {
            return;
        }
        Player attacker = event.getDamager() instanceof Player p ? p : null;
        if (!manager.isInGame(victim) && (attacker == null || !manager.isInGame(attacker))) {
            return;
        }
        event.setCancelled(true);
        if (attacker != null) {
            manager.penHit(attacker, victim);
        }
    }

    private void onDamage(EntityDamageEvent event) {
        if (event instanceof EntityDamageByEntityEvent) {
            return;
        }
        if (event.getEntity() instanceof ItemFrame frame && manager.isArenaFrame(frame)) {
            event.setCancelled(true);
            return;
        }
        if (event.getEntity() instanceof Player player && manager.isInGame(player)) {
            event.setCancelled(true);
        }
    }

    // ---------- 局内保护 ----------

    @Override
    protected void onBlockPlace(BlockPlaceEvent event) {
        if (manager.isInGame(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    @Override
    protected void onBlockBreak(BlockBreakEvent event) {
        if (manager.isInGame(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    private void onHangingBreak(HangingBreakEvent event) {
        if (event.getEntity() instanceof ItemFrame frame && manager.isArenaFrame(frame)) {
            event.setCancelled(true);
        }
    }

    private void onInventoryClick(InventoryClickEvent event) {
        if (event.getWhoClicked() instanceof Player player && manager.isPlaying(player)) {
            event.setCancelled(true);
        }
    }

    private void onInventoryDrag(InventoryDragEvent event) {
        if (event.getWhoClicked() instanceof Player player && manager.isPlaying(player)) {
            event.setCancelled(true);
        }
    }

    private void onItemHeld(PlayerItemHeldEvent event) {
        if (manager.isCarrying(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    private void onSwapHands(PlayerSwapHandItemsEvent event) {
        if (manager.isCarrying(event.getPlayer()) || manager.isPlaying(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    // ---------- 死亡 / 重生 / 退出 ----------

    @Override
    protected void onPlayerDeath(PlayerDeathEvent event) {
        Player player = event.getEntity();
        if (!manager.isPlaying(player)) {
            return;
        }
        event.getDrops().clear();
        event.setDroppedExp(0);
        event.setKeepInventory(true);
        manager.eliminate(player, "死亡");
    }

    @Override
    protected void onPlayerRespawn(PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        if (!manager.isInGame(player)) {
            return;
        }
        Location lobby = manager.arena().lobby();
        if (lobby != null) {
            event.setRespawnLocation(lobby);
        }
        ownTask(Bukkit.getScheduler().runTask(plugin, () -> {
            if (player.isOnline() && manager.isInGame(player)) {
                player.setGameMode(GameMode.SPECTATOR);
            }
        }));
    }

    @Override
    protected void onPlayerQuit(Player player) {
        manager.handleQuit(player);
    }
}
