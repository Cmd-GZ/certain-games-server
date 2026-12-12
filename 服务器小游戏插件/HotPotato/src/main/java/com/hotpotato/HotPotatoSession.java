package com.hotpotato;

import com.hub.session.EndReason;
import com.hub.session.GameSession;
import java.util.UUID;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.block.Sign;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerSignOpenEvent;
import org.bukkit.inventory.ItemStack;

/**
 * HotPotato 的对局会话（D22：**每个房间一个会话**，多图游戏照 TntRun 的写法）。
 */
final class HotPotatoSession extends GameSession {

    private final HotPotatoManager manager;
    private final HotPotatoArena arena;
    private boolean completed;
    private UUID winner;

    HotPotatoSession(HotPotatoManager manager, HotPotatoArena arena) {
        super("hotpotato", arena.getName(), null,
                com.hub.room.RoomManager.room(arena.roomKey()) == null ? null : arena.roomKey());
        this.arena = arena;
        this.manager = manager;
        // I3 C1：手上拿着炸弹的人不许把 TNT 放下（原 onTntPlace 的逐字等价搬运）
        arbiter().on(com.hub.session.EventKind.BLOCK_PLACE, ctx -> {
            if (ctx.block() == null || ctx.block().getType() != org.bukkit.Material.TNT) {
                return;
            }
            Player p = ctx.player();
            if (p == null) {
                return;
            }
            HotPotatoArena a = arena;
            if (a == null || a.getState() != HotPotatoArena.State.RUNNING
                    || !a.getPlayers().contains(p.getUniqueId())
                    || !a.isBombHolder(p.getUniqueId())) {
                return;
            }
            ctx.cancel();
            p.sendMessage("§c烫手山芋不能放置！把它传给其他玩家吧！");
        });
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
    @SuppressWarnings("deprecation")
    protected void onPlayerDeath(PlayerDeathEvent event) {
        Player p = event.getEntity();
        HotPotatoArena a = arena;
        if (a == null || a.getState() != HotPotatoArena.State.RUNNING) {
            return;
        }
        if (!a.getPlayers().contains(p.getUniqueId())) {
            return;
        }
        event.setCancelled(true);
        p.setHealth(20);
        p.setFoodLevel(20);
        p.teleport(a.getCenter());
    }

    /** 掉落：手上拿着炸弹的人不许丢（否则就等于把山芋扔地上了）——原来的掉落逻辑。 */
    @Override
    protected void onPlayerDropItem(PlayerDropItemEvent event) {
        if (event.getItemDrop().getItemStack().getType() != Material.TNT) {
            return;
        }
        Player p = event.getPlayer();
        HotPotatoArena a = arena;
        if (a == null || a.getState() != HotPotatoArena.State.RUNNING
                || !a.getPlayers().contains(p.getUniqueId())
                || !a.isBombHolder(p.getUniqueId())) {
            return;
        }
        event.setCancelled(true);
        p.sendMessage("§c烫手山芋不能丢弃！把它传给其他玩家吧！");
    }

    @Override
    protected void onGameEvent(Event event) {
        if (event instanceof EntityDamageEvent damage) {
            if (!(damage.getEntity() instanceof Player victim) || !arena.getPlayers().contains(victim.getUniqueId())
                    || arena.getState() != HotPotatoArena.State.RUNNING) {
                return;
            }
            damage.setCancelled(true);
            // 攻击事件也是伤害事件。免伤与传递山芋必须在同一次裁决中处理。
            if (damage instanceof EntityDamageByEntityEvent hit && hit.getDamager() instanceof Player damager
                    && arena.getPlayers().contains(damager.getUniqueId()) && damager.getWorld() == victim.getWorld()) {
                victim.playHurtAnimation(0);
                victim.getWorld().playSound(victim.getLocation(), Sound.ENTITY_PLAYER_HURT, 0.5f, 1.1f);
                var dir = victim.getLocation().toVector().subtract(damager.getLocation().toVector()).setY(0);
                if (dir.lengthSquared() > 0.0001) {
                    victim.setVelocity(dir.normalize().multiply(0.35).setY(0.18));
                }
                manager.handleAttack(damager, victim);
            }
            return;
        }
        if (event instanceof PlayerMoveEvent e) {
            Player player = e.getPlayer();
            // 另一处理器可能已把玩家传回主城，跨世界时不能调用 distanceSquared。
            if (player.getWorld().equals(e.getFrom().getWorld())
                    && player.getLocation().distanceSquared(e.getFrom()) >= 0.0001) {
                manager.handleMove(player);
            }
        } else if (event instanceof PlayerJoinEvent e) {
            manager.handleJoin(e.getPlayer());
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
