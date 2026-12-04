package com.bridge.listener;

import com.bridge.BridgePlugin;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerPickupItemEvent;
import org.bukkit.event.weather.WeatherChangeEvent;
import org.bukkit.projectiles.ProjectileSource;

/**
 * 大厅保护：
 * - 大厅是安全区：所有玩家(包括 OP/管理员)都不受伤、不饿、不能 PvP；
 * - 建造/物品限制只对没有 bridge.lobby.bypass 的玩家生效，管理员仍可在盖大厅时建造。
 */
public class LobbyListener implements Listener {

    private final BridgePlugin plugin;

    public LobbyListener(BridgePlugin plugin) {
        this.plugin = plugin;
    }

    /** 玩家在大厅世界里，并且没有正在进行的比赛。 */
    private boolean inLobby(Player player) {
        return plugin.lobby().isInLobbyWorld(player) && plugin.games().matchOf(player) == null;
    }

    /** 建造/丢弃/背包等限制，管理员可通过 bridge.lobby.bypass 跳过。 */
    private boolean protectedPlayer(Player player) {
        if (player.hasPermission("bridge.lobby.bypass")) {
            return false;
        }
        return plugin.config().protectLobby && inLobby(player);
    }

    /** 安全区：不受伤、不饿。管理员也不豁免，否则 OP 在大厅仍会被打/摔死。 */
    private boolean safeZone(Player player) {
        return plugin.config().protectLobby && inLobby(player);
    }

    private Player attackerOf(Entity damager) {
        if (damager instanceof Player) {
            return (Player) damager;
        }
        if (damager instanceof Projectile) {
            ProjectileSource shooter = ((Projectile) damager).getShooter();
            if (shooter instanceof Player) {
                return (Player) shooter;
            }
        }
        return null;
    }

    /**
     * 大厅禁止 PvP：与服务端 pvp 开关、bridge.lobby.bypass 权限都无关。
     * lobby.pvp 设为 true 时才放行。
     */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onPvP(EntityDamageByEntityEvent event) {
        if (plugin.config().lobbyPvp) {
            return;
        }
        if (!(event.getEntity() instanceof Player)) {
            return;
        }
        Player victim = (Player) event.getEntity();
        Player attacker = attackerOf(event.getDamager());
        if (attacker == null || attacker.getUniqueId().equals(victim.getUniqueId())) {
            return;
        }
        if (inLobby(victim) && inLobby(attacker)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player)) {
            return;
        }
        Player victim = (Player) event.getEntity();
        if (!safeZone(victim)) {
            return;
        }
        if (event.getCause() == EntityDamageEvent.DamageCause.VOID) {
            // 掉出世界：送回大厅出生点，而不是取消伤害后卡在虚空里
            plugin.lobby().teleport(victim);
            event.setCancelled(true);
            return;
        }
        if (plugin.config().lobbyPvp && event instanceof EntityDamageByEntityEvent) {
            Player attacker = attackerOf(((EntityDamageByEntityEvent) event).getDamager());
            if (attacker != null && !attacker.getUniqueId().equals(victim.getUniqueId())
                    && inLobby(attacker)) {
                return; // lobby.pvp: true —— 大厅 PvP 放行，其它伤害照旧按安全区处理
            }
        }
        event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onBreak(BlockBreakEvent event) {
        if (protectedPlayer(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlace(BlockPlaceEvent event) {
        if (protectedPlayer(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onFood(FoodLevelChangeEvent event) {
        if (!(event.getEntity() instanceof Player)) {
            return;
        }
        Player player = (Player) event.getEntity();
        if (safeZone(player)) {
            event.setCancelled(true);
            player.setFoodLevel(20);
        }
    }

    @EventHandler
    public void onDrop(PlayerDropItemEvent event) {
        if (protectedPlayer(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onPickup(PlayerPickupItemEvent event) {
        if (protectedPlayer(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player)) {
            return;
        }
        Player player = (Player) event.getWhoClicked();
        if (protectedPlayer(player)) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onWeather(WeatherChangeEvent event) {
        if (!plugin.config().hubWorld.isEmpty()
                && event.getWorld().getName().equals(plugin.config().hubWorld) && event.toWeatherState()) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInteract(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        if (!inLobby(player)) {
            return;
        }
        if (event.getAction() == Action.PHYSICAL) {
            if (plugin.config().protectLobby) {
                event.setCancelled(true);
            }
            return;
        }
        if (event.getItem() != null && (event.getAction() == Action.RIGHT_CLICK_AIR
                || event.getAction() == Action.RIGHT_CLICK_BLOCK)) {
            if (plugin.lobby().isHubItem(event.getItem())) {
                event.setCancelled(true);
                plugin.lobby().onItemUse(player, event.getItem());
                return;
            }
        }
        if (event.getAction() == Action.RIGHT_CLICK_BLOCK && plugin.config().protectLobby
                && !player.hasPermission("bridge.lobby.bypass")) {
            event.setCancelled(true);
        }
    }
}
