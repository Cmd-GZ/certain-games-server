package com.deathswap.listener;

import com.deathswap.DeathSwapPlugin;
import com.deathswap.Msg;
import com.deathswap.game.Participant;
import com.deathswap.game.Room;
import com.deathswap.map.Island;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Entity;
import org.bukkit.entity.PiglinAbstract;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntitySpawnEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;

/** 对局事件：死亡/重生、掉线、虚空回传、队友免伤、屏障保护、猪人免疫僵尸化。 */
public final class GameListener implements Listener {

    private final DeathSwapPlugin plugin;

    public GameListener(DeathSwapPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDeath(PlayerDeathEvent event) {
        Player player = event.getEntity();
        Room room = plugin.rooms().roomOf(player);
        if (room == null) {
            return;
        }
        room.handleDeath(player, player.getKiller(), event);
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        Room room = plugin.rooms().roomOf(player);
        if (room == null) {
            return;
        }
        Participant participant = room.participant(player);
        if (participant != null && !participant.alive() && room.phase() == Room.Phase.RUNNING) {
            Location spectator = room.spectatorLocation();
            if (spectator != null) {
                event.setRespawnLocation(spectator);
            }
        } else if (participant != null && participant.alive() && participant.island() != null) {
            event.setRespawnLocation(participant.island().spawn());
        }
        room.handleRespawn(player);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        plugin.rooms().quit(event.getPlayer());
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        plugin.rooms().onLogin(event.getPlayer());
    }

    /** 掉进虚空：不受伤害，传回本岛出生点；等待阶段传回等待区。 */
    @EventHandler(ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        Location to = event.getTo();
        if (to == null) {
            return;
        }
        Player player = event.getPlayer();
        Room room = plugin.rooms().roomOf(player);
        if (room == null) {
            return;
        }
        if (plugin.gameWorld() == null || to.getWorld() != plugin.gameWorld()) {
            return;
        }
        int voidY = plugin.getConfig().getInt("map.void-y", 20);
        if (to.getY() >= voidY) {
            return;
        }
        if (room.phase() == Room.Phase.WAITING || room.phase() == Room.Phase.PREPARING
                || room.phase() == Room.Phase.STARTING) {
            Location wait = room.waitingSpawn();
            if (wait != null) {
                player.teleport(wait);
                player.setFallDistance(0f);
                player.setVelocity(new org.bukkit.util.Vector(0, 0, 0));
                Msg.actionBar(player, "&e你掉下去了，已把你送回等待区。");
            }
            return;
        }
        if (room.phase() != Room.Phase.RUNNING) {
            return;
        }
        Participant participant = room.participant(player);
        if (participant == null || !participant.alive()) {
            return;
        }
        Island island = participant.island();
        if (island == null) {
            return;
        }
        player.teleport(island.spawn());
        player.setFallDistance(0f);
        player.setVelocity(new org.bukkit.util.Vector(0, 0, 0));
        Msg.actionBar(player, "&e你掉进了虚空，已把你送回本岛出生点。");
    }

    /** 队友之间免 PvP 伤害；环境伤害（岩浆、摔落、爆炸等）照常。 */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player victim)) {
            return;
        }
        Player attacker = resolveAttacker(event.getDamager());
        if (attacker == null || attacker == victim) {
            return;
        }
        Room room = plugin.rooms().roomOf(victim);
        if (room == null || room != plugin.rooms().roomOf(attacker)) {
            return;
        }
        if (room.isTeammate(victim, attacker)) {
            event.setCancelled(true);
        }
    }

    private Player resolveAttacker(Entity damager) {
        if (damager instanceof Player player) {
            return player;
        }
        if (damager instanceof Projectile projectile
                && projectile.getShooter() instanceof Player player) {
            return player;
        }
        return null;
    }

    /**
     * 致命伤害拦截：血量将被扣到 0 时不进入死亡，取消这次伤害并直接切成旁观者。
     * 这样客户端不会出现死亡界面。
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onFatalDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player player)) {
            return;
        }
        Room room = plugin.rooms().roomOf(player);
        if (room == null || room.phase() != Room.Phase.RUNNING) {
            return;
        }
        Participant participant = room.participant(player);
        if (participant == null || !participant.alive()) {
            return;
        }
        if (player.getHealth() - event.getFinalDamage() > 0.0) {
            return;
        }
        event.setCancelled(true);
        Player killer = event instanceof EntityDamageByEntityEvent byEntity
                ? resolveAttacker(byEntity.getDamager()) : null;
        room.eliminate(player, killer);
    }

    /** 屏障不可破坏。 */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        if (event.getBlock().getType() == Material.BARRIER
                && event.getBlock().getWorld() == plugin.gameWorld()) {
            event.setCancelled(true);
        }
    }

    /**
     * GuessTheBuild 的全局保护会取消所有非 OP 的方块破坏（主城防拆）。
     * 本游戏对局中的玩家在自己场地里需要正常挖掘，这里在 HIGHEST 重新放行；
     * 屏障除外（上面的 onBreak 会继续拦）。
     */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onBreakAllow(BlockBreakEvent event) {
        if (event.getBlock().getType() == Material.BARRIER) {
            return;
        }
        Room room = plugin.rooms().roomOf(event.getPlayer());
        if (room == null || room.phase() != Room.Phase.RUNNING) {
            return;
        }
        if (event.getBlock().getWorld() != plugin.gameWorld()) {
            return;
        }
        event.setCancelled(false);
    }

    /** 同理，对局中允许正常放置方块；同时限制最高建筑高度。 */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPlaceAllow(org.bukkit.event.block.BlockPlaceEvent event) {
        Room room = plugin.rooms().roomOf(event.getPlayer());
        if (room == null || room.phase() != Room.Phase.RUNNING) {
            return;
        }
        if (event.getBlock().getWorld() != plugin.gameWorld()) {
            return;
        }
        int maxBuildY = plugin.getConfig().getInt("map.max-build-y",
                plugin.getConfig().getInt("map.surface-y", 96) + 80);
        if (event.getBlockPlaced().getY() > maxBuildY) {
            event.setCancelled(true);
            Msg.actionBar(event.getPlayer(), "&c最高建筑高度为 Y=" + maxBuildY);
            return;
        }
        event.setCancelled(false);
    }

    /**
     * 彻底关闭 world_ds 的原版自然生成（白天黑夜都不刷）。
     * 只拦截自然来源；插件定制刷怪（CUSTOM）和刷怪笼（SPAWNER）不受影响。
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onNaturalSpawn(CreatureSpawnEvent event) {
        if (event.getEntity().getWorld() != plugin.gameWorld()) {
            return;
        }
        switch (event.getSpawnReason()) {
            case NATURAL, CHUNK_GEN, PATROL, RAID, VILLAGE_INVASION, REINFORCEMENTS ->
                    event.setCancelled(true);
            default -> {
            }
        }
    }

    /** 主世界里刷出的猪人/疣猪兽一律免疫僵尸化（含刷怪笼/自然生成/插件刷怪）。 */
    @EventHandler
    public void onSpawn(EntitySpawnEvent event) {
        if (event.getEntity().getWorld() != plugin.gameWorld()) {
            return;
        }
        if (event.getEntity() instanceof PiglinAbstract piglin) {
            piglin.setImmuneToZombification(true);
            piglin.setConversionTime(-1);
        } else if (event.getEntity() instanceof org.bukkit.entity.Hoglin hoglin) {
            hoglin.setImmuneToZombification(true);
            hoglin.setConversionTime(-1);
        }
    }
}
