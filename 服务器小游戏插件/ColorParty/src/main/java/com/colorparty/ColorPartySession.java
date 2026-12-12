package com.colorparty;

import com.hub.session.EndReason;
import com.hub.session.GameSession;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.ItemStack;

/**
 * 色盲派对的对局会话（D22：**每个房间一个会话**）。
 */
final class ColorPartySession extends GameSession {

    private final ColorPartyManager manager;
    private final ColorPartyArena arena;
    private boolean completed;
    private UUID winner;

    ColorPartySession(ColorPartyManager manager, ColorPartyArena arena) {
        super("colorparty", arena.getName(), null,
                com.hub.room.RoomManager.room(arena.roomKey()) == null ? null : arena.roomKey());
        this.arena = arena;
        this.manager = manager;
        // I3 C1：禁改方块（OP 豁免；玩家在本场，或方块落在**正在跑的场地**里都算）
        arbiter()
                .on(com.hub.session.EventKind.BLOCK_BREAK, this::cancelBlockChange)
                .on(com.hub.session.EventKind.BLOCK_PLACE, this::cancelBlockChange);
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
        // 本轮不改玩法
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
        ColorPartyArena a = arena;
        if (a == null || !a.getPlayers().contains(p.getUniqueId())) {
            return;
        }
        Location loc = a.getState() == ColorPartyArena.State.RUNNING
                ? a.getSpawn()
                : (a.getLobbyPoint() != null ? a.getLobbyPoint() : a.getSpawn());
        if (loc != null) {
            event.setRespawnLocation(loc);
        }
    }

    /** I3 C1：本场禁改方块（原 `onBlockBreak`/`onBlockPlace` 的逐字等价搬运）。 */
    private void cancelBlockChange(com.hub.session.EventContext ctx) {
        if (ctx.player() != null && ctx.player().isOp()) {
            return;   // OP 豁免：主城建造/清理
        }
        if (ctx.player() != null && manager.arenaOf(ctx.player().getUniqueId()) != null
                || (ctx.block() != null && manager.inRunningArena(ctx.block()))) {
            ctx.cancel();
        }
    }

    @Override
    protected void onGameEvent(Event event) {
        if (event instanceof PlayerMoveEvent e) {
            manager.handleMove(e.getPlayer());
        } else if (event instanceof EntityDamageEvent e && e.getEntity() instanceof Player player
                && manager.arenaOf(player.getUniqueId()) != null) {
            e.setCancelled(true);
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
