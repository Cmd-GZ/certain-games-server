package com.knockback;

import com.hub.session.EndReason;
import com.hub.session.GameSession;
import com.hub.util.Chat;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Snowball;
import org.bukkit.event.Event;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.inventory.ItemStack;

/** 击退大战每个房间一个会话。 */
final class KnockbackSession extends GameSession {

    private final KnockbackManager manager;

    KnockbackSession(KnockbackManager manager, String arenaName) {
        super("knockback", arenaName);
        this.manager = manager;

        // I3 C1（区域裁决）：本局禁改方块。原来 listener 里的 BlockBreak/BlockPlace 两个处理器
        // 都是"玩家在本局 → 取消"，框架只把**归属本局**的这类事件派发过来，所以这里直接取消。
        arbiter()
                .on(com.hub.session.EventKind.BLOCK_BREAK, ctx -> ctx.cancel())
                .on(com.hub.session.EventKind.BLOCK_PLACE, ctx -> ctx.cancel());
        enterWaiting();
    }

    void start() {
        enterRunning();
    }

    @Override
    protected void onStart() {
        // 由管理器在分配出生点后发放道具。
    }

    @Override
    protected void onEnd(EndReason reason) {
        manager.doEndGame(reason);
    }

    @Override
    protected void onPlayerQuit(Player player) {
        manager.handleQuit(player);
    }

    /** 掉落：只禁击退镐 / 风弹 / 回城床 / 开始纸。 */
    @Override
    protected void onPlayerDropItem(PlayerDropItemEvent event) {
        if (!manager.isInGame(event.getPlayer())) {
            return;
        }
        ItemStack item = event.getItemDrop().getItemStack();
        if (manager.isStick(item) || manager.isWindCharge(item)
                || manager.isReturnItem(item) || manager.isStartItem(item)) {
            event.setCancelled(true);
        }
    }

    /** 右键：返回大厅床、管理员开始纸、风弹。 */
    @Override
    protected void onPlayerInteract(PlayerInteractEvent event) {
        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        Player player = event.getPlayer();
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
            if (!manager.isAdmin(player)) {
                Chat.send(player, "&c只有管理员可以开始游戏。");
            } else if (manager.isWaiting(player)) {
                manager.startGame(true);
            } else {
                Chat.send(player, "&e你不在等待队列中。");
            }
            return;
        }
        if (manager.isWindCharge(item)) {
            event.setCancelled(true);
            manager.useWindCharge(player);
        }
    }

    @Override
    protected boolean ownsProjectile(Projectile projectile) {
        // 投掷者可能已退房或转到另一场。由发射时记录风弹的对局裁决。
        return projectile instanceof Snowball && manager.isOurWindCharge(projectile.getUniqueId());
    }

    @Override
    protected void onGameEvent(Event event) {
        if (event instanceof PlayerInteractEntityEvent e) {
            Player player = e.getPlayer();
            if (manager.isWindCharge(player.getInventory().getItem(e.getHand()))) {
                e.setCancelled(true);
                manager.useWindCharge(player);
            }
            return;
        }
        if (event instanceof EntityDamageEvent damage) {
            if (!(damage.getEntity() instanceof Player victim) || !manager.isInGame(victim)) {
                return;
            }
            damage.setCancelled(true);
            if (!(damage instanceof EntityDamageByEntityEvent hit)
                    || !(hit.getDamager() instanceof Player attacker)
                    || !manager.isPlaying(victim) || !manager.isPlaying(attacker)) {
                return;
            }
            ItemStack main = attacker.getInventory().getItemInMainHand();
            ItemStack off = attacker.getInventory().getItemInOffHand();
            if (!manager.isStick(main) && !manager.isStick(off)) {
                Chat.actionBar(attacker, "&e请手持击退镐再左键敲人");
                return;
            }
            if (manager.stickHit(attacker, victim)) {
                Chat.actionBar(attacker, "&a击飞！");
            } else {
                Chat.actionBar(attacker, "&c击退镐冷却中…");
            }
            return;
        }
        if (event instanceof ProjectileHitEvent e && e.getEntity() instanceof Snowball ball
                && manager.isOurWindCharge(ball.getUniqueId())) {
            e.setCancelled(true);
            manager.detonateWindCharge(ball);
        } else if (event instanceof PlayerMoveEvent e) {
            manager.handleMove(e);
        }
    }
}
