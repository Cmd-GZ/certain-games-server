package com.tntrun;

import com.hub.session.EndReason;
import com.hub.session.GameSession;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.Sign;
import org.bukkit.entity.Player;
import org.bukkit.entity.Snowball;
import org.bukkit.event.Event;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerSignOpenEvent;
import org.bukkit.inventory.ItemStack;

/** 雪塔大作战每个房间一个会话，同名场地可在多个房间同时开局。 */
final class TntRunSession extends GameSession {

    private final TntRunManager manager;
    private final TntRunArena arena;
    private boolean completed;
    private UUID winner;

    TntRunSession(TntRunManager manager, TntRunArena arena) {
        super("tntrun", arena.getName(), null,
                com.hub.room.RoomManager.room(arena.roomKey()) == null ? null : arena.roomKey());
        this.arena = arena;
        this.manager = manager;
        enterWaiting();
    }

    void finish(UUID winner) {
        this.winner = winner;
        completed = true;
        end(EndReason.ROUND_END);
    }

    void start() {
        enterRunning();
    }

    @Override
    protected void onStart() {
        // 本轮不改玩法：计时/传送仍由 manager 负责
    }

    @Override
    protected void onEnd(EndReason reason) {
        manager.doEndGame(this, arena, completed && reason.recordsScore(), winner);
    }

    @Override
    protected void onPlayerQuit(Player player) {
        manager.handleQuit(player);
    }

    @Override
    protected void onPlayerRespawn(PlayerRespawnEvent event) {
        Player p = event.getPlayer();
        TntRunArena a = arena;
        if (a == null) {
            return;
        }
        if (!a.getPlayers().contains(p.getUniqueId())) {
            return;
        }
        // 对局中重生回自己开局那一格（圆边缘）；没记到（老场地/没设中心）退回出生点
        Location loc = a.getState() == TntRunArena.State.RUNNING
                ? a.getRoundSpawns().getOrDefault(p.getUniqueId(), a.getSpawn())
                : a.getLobbyPoint();
        if (loc != null) {
            event.setRespawnLocation(loc);
        }
    }

    @Override
    protected void onGameEvent(Event event) {
        if (event instanceof PlayerMoveEvent e) {
            manager.handleMove(e.getPlayer());
        } else if (event instanceof EntityDamageEvent e && e.getEntity() instanceof Player
                && e.getCause() == EntityDamageEvent.DamageCause.FALL
                && arena.getState() == TntRunArena.State.RUNNING) {
            e.setCancelled(true);
        } else if (event instanceof BlockBreakEvent e && e.getBlock().getType() == Material.SNOW_BLOCK
                && manager.isPlayingIn(e.getPlayer(), e.getBlock().getLocation())) {
            e.setDropItems(false);
            manager.breakSnow(e.getPlayer(), e.getBlock());
        } else if (event instanceof ProjectileHitEvent e && e.getEntity() instanceof Snowball) {
            Block hit = e.getHitBlock();
            if (hit != null && hit.getType() == Material.SNOW_BLOCK) {
                manager.breakSnowByBall(hit);
            }
        } else if (event instanceof PlayerSignOpenEvent e && e.getSign() != null
                && manager.isJoinSign(e.getSign().getLocation())) {
            e.setCancelled(true);
            manager.onSignClick(e.getPlayer(), e.getSign().getLocation());
        }
    }

    @Override
    protected void onPlayerInteract(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        if (manager.isInSetup(player.getUniqueId())
                && manager.handleSetupTool(player, event.getAction(), event.getClickedBlock())) {
            event.setCancelled(true);
            return;
        }
        if (event.getAction() != Action.RIGHT_CLICK_AIR && event.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        if (event.getClickedBlock() != null && event.getClickedBlock().getState() instanceof Sign sign) {
            if (manager.handleSignBind(player, sign.getLocation())) {
                event.setCancelled(true);
                return;
            }
            if (manager.isJoinSign(sign.getLocation())) {
                event.setCancelled(true);
                manager.onSignClick(player, sign.getLocation());
                return;
            }
        }
        ItemStack item = event.getItem();
        if (item == null) {
            return;
        }
        if (item.getType() == Material.PAPER) {
            event.setCancelled(true);
            manager.handleStartPaper(player);
        } else if (item.getType() == Material.RED_BED) {
            event.setCancelled(true);
            manager.handleLeaveBed(player);
        }
    }
}
