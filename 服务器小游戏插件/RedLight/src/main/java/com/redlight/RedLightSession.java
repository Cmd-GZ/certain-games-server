package com.redlight;

import com.hub.session.EndReason;
import com.hub.session.GameSession;
import com.hub.session.SessionState;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerToggleSprintEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;

/** 一二三木头人事件：等待室道具、局内禁止伤害/破坏/丢弃、死亡与退出。 */
final class RedLightSession extends GameSession {

    private final RedLightPlugin plugin;
    private final RedLightManager manager;

    RedLightSession(RedLightPlugin plugin, RedLightManager manager, String roomId) {
        super(RedLightManager.ARCADE_KEY, RedLightManager.ARENA);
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
        // 开局时的传送与装备由 manager 初始化。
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
        if (event.getHand() != EquipmentSlot.HAND
                || (event.getAction() != Action.RIGHT_CLICK_AIR && event.getAction() != Action.RIGHT_CLICK_BLOCK)) {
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
            if (player.hasPermission("redlight.admin")) {
                manager.startGame(true);
            }
        }
    }

    /** 对局中禁止疾跑；取消开始疾跑的事件，客户端也会被纠正为走路。 */
    @Override
    protected void onGameEvent(Event gameEvent) {
        if (!(gameEvent instanceof PlayerToggleSprintEvent event)) {
            return;
        }
        if (!event.isSprinting() || !manager.disableSprint()) {
            return;
        }
        if (manager.isPlaying(event.getPlayer())) {
            event.setCancelled(true);
            event.getPlayer().setSprinting(false);
        }
    }

    /** 局内不产生任何伤害；不是本游戏的玩家一律不碰。 */
    @Override
    protected void onEntityDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player victim)) {
            return;
        }
        if (manager.isInGame(victim)) {
            event.setCancelled(true);
            return;
        }
        if (event instanceof EntityDamageByEntityEvent byEntity
                && byEntity.getDamager() instanceof Player attacker
                && manager.isInGame(attacker)) {
            event.setCancelled(true);
        }
    }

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

    @Override
    protected void onPlayerQuit(Player player) {
        manager.handleQuit(player);
    }
}
