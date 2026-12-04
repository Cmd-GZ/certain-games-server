package com.lobbytoys;

import io.papermc.paper.event.entity.EntityCollideWithEntityEvent;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDismountEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerAnimationEvent;
import org.bukkit.event.player.PlayerAnimationType;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

import java.util.List;

/**
 * 头顶骑乘的交互：
 * <ul>
 *   <li>空手右键玩家 → 坐到对方头顶（只认 Player，NPC/分身不行）；</li>
 *   <li>被骑的人按 Shift → 头顶的人全部下来；</li>
 *   <li>被骑的人右键（方块 / 空气 / 头顶上的人）→ 头顶上的一串人一起被甩飞；</li>
 *   <li>下线 / 死亡 / 离开主城世界 → 自动下来。</li>
 * </ul>
 */
public final class HeadSitListener implements Listener {

    private final HeadSitManager headSit;

    public HeadSitListener(HeadSitManager headSit) {
        this.headSit = headSit;
    }

    /**
     * 右键另一个玩家：头上叠着人就先甩飞，否则空手坐上去。
     * 只处理 Player，其他实体（NPC、分身、盔甲架）也会在下面按空手右键处理。
     * 甩飞和乘坐都要求主手为空。
     */
    @EventHandler(ignoreCancelled = true)
    public void onInteractEntity(PlayerInteractEntityEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Player player = event.getPlayer();
        if (!player.getInventory().getItemInMainHand().getType().isAir()) {
            return;
        }
        if (headSit.isBubble(event.getRightClicked())) {
            // 空手右键空气的兜底点击体
            event.setCancelled(true);
            headSit.throwIfCarrying(player);
            return;
        }
        if (event.getRightClicked() instanceof Player target && headSit.isAbove(player, target)) {
            event.setCancelled(true);
            headSit.throwIfCarrying(player);
            return;
        }
        if (event.getRightClicked() instanceof Player target && headSit.sit(player, target)) {
            // 拦住原版/其他插件对这个玩家的右键效果
            event.setCancelled(true);
            return;
        }
        if (headSit.throwIfCarrying(player)) {
            event.setCancelled(true);
        }
    }

    /** 空手右键方块/空气：头顶有人就整串甩出去（不需要长按，也不用对着地面）。 */
    @EventHandler
    public void onInteract(PlayerInteractEvent event) {
        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        if (event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Player player = event.getPlayer();
        if (!player.getInventory().getItemInMainHand().getType().isAir()) {
            return;
        }
        if (headSit.throwIfCarrying(player)) {
            event.setCancelled(true);
            event.setUseInteractedBlock(org.bukkit.event.Event.Result.DENY);
            event.setUseItemInHand(org.bukkit.event.Event.Result.DENY);
        }
    }

    /**
     * 空手右键空气时原版客户端不发 use 包（SPIGOT-604），只会挥手；
     * 这里用挥手兜底（左键挥手也会触发，和右键在服务端没法区分）。
     */
    @EventHandler
    public void onSwing(PlayerAnimationEvent event) {
        if (event.getAnimationType() != PlayerAnimationType.ARM_SWING) {
            return;
        }
        Player player = event.getPlayer();
        ItemStack mainHand = player.getInventory().getItemInMainHand();
        if (!mainHand.getType().isAir()) {
            return;
        }
        headSit.throwIfCarrying(player);
    }

    /** 被骑的人蹲下 → 让头顶的人下来；骑在别人头上的人蹲下 → 自己也下来。 */
    @EventHandler(ignoreCancelled = true)
    public void onSneak(PlayerToggleSneakEvent event) {
        if (!event.isSneaking()) {
            return;
        }
        Player player = event.getPlayer();
        if (headSit.directRiderOf(player) != null) {
            headSit.dropAbove(player);
        }
        if (headSit.mountOf(player) != null) {
            headSit.dropSelf(player);
        }
    }

    /** 同一串头顶骑乘里的人不许互相推挤（座位调低时碰撞箱会叠在一起）。 */
    @EventHandler
    public void onCollide(EntityCollideWithEntityEvent event) {
        List<Entity> entities = event.getEntities();
        if (entities.size() != 2) {
            return;
        }
        if (!(entities.get(0) instanceof Player a) || !(entities.get(1) instanceof Player b)) {
            return;
        }
        if (headSit.inSameStack(a, b)) {
            event.setCancelled(true);
        }
    }

    /** 玩家从座位上下来（Shift 原生下车 / 座位被删）时把座位实体收掉。 */
    @EventHandler
    public void onDismount(EntityDismountEvent event) {
        if (event.getEntity() instanceof Player player) {
            headSit.handleDismount(player, event.getDismounted());
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        headSit.hideBubblesFrom(event.getPlayer());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        headSit.dropAbove(player);
        headSit.dropSelf(player);
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent event) {
        Player player = event.getEntity();
        headSit.dropAbove(player);
        headSit.dropSelf(player);
    }

    @EventHandler
    public void onWorldChange(PlayerChangedWorldEvent event) {
        headSit.handleWorldChange(event.getPlayer());
    }
}
