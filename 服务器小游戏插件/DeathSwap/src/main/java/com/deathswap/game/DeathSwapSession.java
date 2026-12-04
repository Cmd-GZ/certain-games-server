package com.deathswap.game;

import com.deathswap.DeathSwapPlugin;
import com.deathswap.listener.GameListener;
import com.hub.room.RoomContext;
import com.hub.session.EndReason;
import com.hub.session.GameSession;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntitySpawnEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerRespawnEvent;

final class DeathSwapSession extends GameSession {
    private final DeathSwapPlugin plugin;
    private final Room room;
    private final GameListener events;

    DeathSwapSession(DeathSwapPlugin plugin, Room room) {
        super("deathswap", room.id());
        this.plugin = plugin;
        this.room = room;
        this.events = new GameListener(plugin, room);
        bindRoom(room.id());
        rules().noHunger(false);
        enterWaiting();
    }

    void start() {
        enterRunning();
    }

    @Override
    protected void onStart() {
        // 房间在地图生成和读秒结束后推进到 RUNNING。
    }

    @Override
    protected boolean endWhenEmpty() {
        return room.phase() == Room.Phase.WAITING;
    }

    @Override
    protected void onEnd(EndReason reason) {
        RoomContext.pushRoom(room.id());
        try {
            room.finish(reason);
        } finally {
            RoomContext.popRoom();
        }
    }

    @Override
    protected void onPlayerQuit(Player player) {
        plugin.rooms().quit(player);
    }

    @Override
    protected void onPlayerDeath(PlayerDeathEvent event) {
        events.onDeath(event);
    }

    @Override
    protected void onPlayerRespawn(PlayerRespawnEvent event) {
        events.onRespawn(event);
    }

    @Override
    protected void onPlayerInteract(org.bukkit.event.player.PlayerInteractEvent event) {
        plugin.menus().onInteract(event);
    }

    @Override
    protected void onEntityDamage(EntityDamageEvent event) {
        if (event instanceof EntityDamageByEntityEvent attack && !event.isCancelled()) {
            events.onDamage(attack);
        }
        if (!event.isCancelled()) {
            events.onFatalDamage(event);
        }
    }

    @Override
    protected void onGameEvent(Event event) {
        switch (event) {
            case PlayerJoinEvent join -> {
                if (room.participant(join.getPlayer()) != null) {
                    plugin.rooms().onLogin(join.getPlayer());
                }
            }
            case PlayerMoveEvent move when !move.isCancelled() -> events.onMove(move);
            case BlockBreakEvent broken -> events.onBreak(broken);
            case BlockPlaceEvent placed -> events.onPlaceAllow(placed);
            case CreatureSpawnEvent spawn -> {
                events.onNaturalSpawn(spawn);
                if (!spawn.isCancelled()) {
                    events.onSpawn(spawn);
                }
            }
            case EntitySpawnEvent spawn -> events.onSpawn(spawn);
            default -> { }
        }
    }
}
