package com.bridge.listener;

import com.bridge.BridgePlugin;
import com.bridge.game.Match;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerPickupItemEvent;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerTeleportEvent.TeleportCause;
import org.bukkit.inventory.ItemStack;
import org.bukkit.projectiles.ProjectileSource;

/**
 * 比赛中的规则：建房限制、伤害、复活、掉出地图、传送门计分。
 */
public class GameListener implements Listener {

    private final BridgePlugin plugin;

    public GameListener(BridgePlugin plugin) {
        this.plugin = plugin;
    }

    // ------------------------------------------------------------------ 建造

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        Player player = event.getPlayer();
        Match match = plugin.games().matchOf(player);
        if (match == null) {
            return;
        }
        if (match.state() != Match.State.PLAYING) {
            // 等待/倒计时/结算阶段手里是等待厅道具（比如退出床），点到方块时安静地拦下来，别刷提示
            event.setCancelled(true);
            return;
        }
        if (!match.canBuild(player, event.getBlock())) {
            event.setCancelled(true);
            plugin.lang().send(player, "block.not-allowed");
            return;
        }
        if (!plugin.kit().canPlace(event.getBlock(), match.teamOf(player))) {
            event.setCancelled(true);
            plugin.lang().send(player, "block.material-denied");
            return;
        }
        // 记录“放下之前”的原方块，否则还原时记录的是新方块，球场永远清不干净
        org.bukkit.block.BlockState replaced = event.getBlockReplacedState();
        match.recordBlock(event.getBlock(), replaced.getTypeId(), replaced.getRawData());
        plugin.kit().refill(player, match.teamOf(player));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        Player player = event.getPlayer();
        Match match = plugin.games().matchOf(player);
        if (match == null) {
            return;
        }
        if (!match.canBreak(player, event.getBlock())) {
            event.setCancelled(true);
            plugin.lang().send(player, "block.cannot-break");
        }
    }

    @EventHandler
    public void onBucket(PlayerBucketEmptyEvent event) {
        if (plugin.games().matchOf(event.getPlayer()) != null) {
            event.setCancelled(true);
        }
    }

    // ------------------------------------------------------------------ 弓箭

    /** 射出一根箭后进入补箭冷却（背包里始终最多 1 根）。 */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onShootBow(EntityShootBowEvent event) {
        if (!(event.getEntity() instanceof Player)) {
            return;
        }
        Player player = (Player) event.getEntity();
        Match match = plugin.games().matchOf(player);
        if (match == null || match.state() != Match.State.PLAYING) {
            return;
        }
        plugin.kit().onArrowShoot(player);
    }

    /** 比赛中禁止捡箭，保证背包里始终只有套装发的那 1 根。 */
    @EventHandler(ignoreCancelled = true)
    public void onPickupArrow(PlayerPickupItemEvent event) {
        if (event.getItem().getItemStack().getType() == Material.ARROW
                && plugin.games().matchOf(event.getPlayer()) != null) {
            event.setCancelled(true);
        }
    }

    /** 没箭时右键弓：动作栏提示还有几秒补箭。 */
    @EventHandler
    public void onDrawBowWithoutArrow(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_AIR && event.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        ItemStack item = event.getItem();
        if (item == null || item.getType() != Material.BOW) {
            return;
        }
        Player player = event.getPlayer();
        Match match = plugin.games().matchOf(player);
        if (match == null || match.state() != Match.State.PLAYING) {
            return;
        }
        if (plugin.kit().hasArrow(player)) {
            return;
        }
        int seconds = plugin.kit().secondsUntilArrow(player);
        String key = seconds > 0 ? "kit.arrow-cooldown" : "kit.arrow-pending";
        com.bridge.util.Packets.actionBar(player, plugin.lang().get(key, "seconds", seconds));
    }

    // ------------------------------------------------------------------ 伤害

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player)) {
            return;
        }
        Player player = (Player) event.getEntity();
        Match match = plugin.games().matchOf(player);
        if (match == null) {
            return;
        }
        if (!match.playing()) {
            event.setCancelled(true);
            return;
        }
        if (match.isInvulnerable(player)) {
            event.setCancelled(true);
            return;
        }
        if (event.getFinalDamage() >= player.getHealth()) {
            // 不显示死亡界面，直接原地复活；能 PvP 的实体伤害记一次击杀
            event.setCancelled(true);
            Player attacker = event instanceof EntityDamageByEntityEvent
                    ? resolveAttacker(((EntityDamageByEntityEvent) event).getDamager())
                    : null;
            if (attacker != null && match.canPvP(attacker, player)) {
                match.onKill(attacker, player);
            }
            match.respawn(player);
            return;
        }
        // 没致死也记一笔：之后被击退掉进虚空时，击杀要算到这个人头上
        if (event instanceof EntityDamageByEntityEvent) {
            Player attacker = resolveAttacker(((EntityDamageByEntityEvent) event).getDamager());
            if (attacker != null) {
                match.recordCombatHit(attacker, player);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamageByEntity(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player)) {
            return;
        }
        Player victim = (Player) event.getEntity();
        Player attacker = resolveAttacker(event.getDamager());
        if (attacker == null) {
            return;
        }
        Match match = plugin.games().matchOf(victim);
        if (match == null || match != plugin.games().matchOf(attacker)) {
            return;
        }
        if (!match.canPvP(attacker, victim)) {
            event.setCancelled(true);
        }
    }

    private Player resolveAttacker(Entity entity) {
        if (entity instanceof Player) {
            return (Player) entity;
        }
        if (entity instanceof Projectile) {
            ProjectileSource source = ((Projectile) entity).getShooter();
            if (source instanceof Player) {
                return (Player) source;
            }
        }
        return null;
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent event) {
        Player player = event.getEntity();
        Match match = plugin.games().matchOf(player);
        if (match == null) {
            return;
        }
        event.setKeepInventory(true);
        event.setDroppedExp(0);
        event.setDeathMessage(null);
        event.getDrops().clear();
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent event) {
        Match match = plugin.games().matchOf(event.getPlayer());
        if (match != null) {
            Location location = match.teamSpawnLocation(event.getPlayer());
            if (location != null) {
                event.setRespawnLocation(location);
            }
            return;
        }
        if (plugin.lobby().isInLobbyWorld(event.getPlayer())) {
            if (plugin.lobby().spawn() != null) {
                event.setRespawnLocation(plugin.lobby().spawn().toLocation());
            }
        }
    }

    @EventHandler
    public void onFood(FoodLevelChangeEvent event) {
        if (!(event.getEntity() instanceof Player)) {
            return;
        }
        Player player = (Player) event.getEntity();
        if (plugin.games().matchOf(player) != null) {
            event.setCancelled(true);
            player.setFoodLevel(20);
        }
    }

    @EventHandler
    public void onDrop(PlayerDropItemEvent event) {
        if (plugin.games().matchOf(event.getPlayer()) != null) {
            event.setCancelled(true);
        }
    }

    // ------------------------------------------------------------------ 移动 / 计分 / 掉出地图

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        Match match = plugin.games().matchOf(player);
        if (match != null) {
            match.onMove(player);
            return;
        }
        Match watching = plugin.games().spectatingOf(player);
        if (watching != null) {
            // 旁观模式掉出世界不会受伤，但会卡在虚空里：低过地图底部就拉回观战点
            if (player.getLocation().getY() < watching.minY() - 5) {
                watching.teleportSpectator(player);
            }
            return;
        }
        if (plugin.lobby().isInLobbyWorld(player) && player.getLocation().getY() < 0) {
            if (plugin.lobby().spawn() != null) {
                plugin.lobby().spawn().teleport(player);
            }
        }
    }

    @EventHandler
    public void onPortal(PlayerPortalEvent event) {
        Player player = event.getPlayer();
        if (plugin.games().matchOf(player) != null || plugin.games().isSpectating(player)) {
            event.setCancelled(true);
            return;
        }
        if (plugin.lobby().isInLobbyWorld(player)) {
            event.setCancelled(true);
        }
    }

    /** 末地传送门/传送门方块会直接把玩家传送走，这里拦下，让传送门只作为得分点。 */
    @EventHandler(priority = EventPriority.HIGH)
    public void onTeleport(PlayerTeleportEvent event) {
        TeleportCause cause = event.getCause();
        if (cause != TeleportCause.END_PORTAL && cause != TeleportCause.NETHER_PORTAL) {
            return;
        }
        Player player = event.getPlayer();
        if (plugin.games().matchOf(player) != null || plugin.games().isSpectating(player)
                || plugin.lobby().isInLobbyWorld(player)) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onChange(BlockIgniteEvent event) {
        Player player = event.getPlayer();
        if (player != null && plugin.games().matchOf(player) != null) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onBurn(BlockBurnEvent event) {
        for (Player player : event.getBlock().getWorld().getPlayers()) {
            if (plugin.games().matchOf(player) != null) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler
    public void onExplode(EntityExplodeEvent event) {
        for (Player player : event.getLocation().getWorld().getPlayers()) {
            if (plugin.games().matchOf(player) != null) {
                event.blockList().clear();
                return;
            }
        }
    }

    @EventHandler
    public void onCommand(PlayerCommandPreprocessEvent event) {
        Player player = event.getPlayer();
        if (plugin.games().matchOf(player) == null) {
            return;
        }
        String command = event.getMessage().toLowerCase();
        if (command.startsWith("/bridge") || command.startsWith("/zq") || command.startsWith("/battlebridge")
                || command.equals("/hub") || command.startsWith("/hub ")) {
            return;
        }
        event.setCancelled(true);
        plugin.lang().send(player, "game.command-blocked");
    }
}
