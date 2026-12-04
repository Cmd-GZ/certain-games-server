package com.luckypillar;

import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockFormEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockSpreadEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

/**
 * 事件监听：死亡/掉线淘汰、圈外与虚空兜底、苦力怕摔落免伤、PvP 开关、
 * 圈外方块判定（玩家放的方块/流体）、配置模式道具、等待室退出道具。
 * <p>
 * <b>爆炸不再由本插件拦截</b>：苦力怕和终局凋零都要能拆方块（2026-11-14 需求），
 * 因此 {@code LuckyPillarListener} 里没有 {@code EntityExplodeEvent} 处理器；
 * 爆炸范围以外的游戏由它们自己的世界判定保护。
 */
public class LuckyPillarListener implements Listener {

    private final LuckyPillarPlugin plugin;

    public LuckyPillarListener(LuckyPillarPlugin plugin) {
        this.plugin = plugin;
    }

    /**
     * 死亡：RUNNING = 淘汰（物品照常掉落）；ENDING（结算展示期）= 不淘汰，只转旁观。
     * 两种情况都交给 {@code handleDeath} 去「跳过死亡界面 → 旁观」。
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(PlayerDeathEvent event) {
        Player p = event.getEntity();
        LuckyPillarArena a = plugin.getManager().activeArenaOf(p.getUniqueId());
        if (a == null || a.getState() == LuckyPillarArena.State.WAITING) {
            return;
        }
        if (a.getState() == LuckyPillarArena.State.RUNNING && !a.getPlayers().contains(p.getUniqueId())) {
            return;
        }
        // 死亡掉落：把背包里的东西全部掉在原地。不能只靠 setKeepInventory(false)——
        // 服务端在 PlayerDeathEvent 触发前就按世界 gamerule 算好了掉落表，世界若开着
        // keep-inventory，这里再关也只会清空背包、地上什么都不掉（26.2 ServerPlayer#die）。
        event.getDrops().clear();
        for (ItemStack item : p.getInventory().getContents()) {
            if (item != null && !item.getType().isAir() && item.getAmount() > 0) {
                event.getDrops().add(item.clone());
            }
        }
        event.setKeepInventory(false);
        event.setDroppedExp(0);
        event.deathMessage(null);
        plugin.getManager().handleDeath(p);
    }

    /** 淘汰后重生 → 旁观点 + 旁观模式。 */
    @EventHandler
    public void onRespawn(PlayerRespawnEvent event) {
        plugin.getManager().handleRespawn(event.getPlayer(), event);
    }

    /** 掉线 = 淘汰（设计稿 §6）。 */
    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        plugin.getManager().handleQuit(event.getPlayer());
    }

    /** 进服兜底：旁观模式残留还原、不在对局却留在对局世界则送回主城。 */
    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        plugin.getManager().handleJoin(event.getPlayer());
    }

    /** 苦力怕雨从高空落下：取消它们自己的摔落伤害，否则落地就摔死炸不出来。 */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onFallDamage(EntityDamageEvent event) {
        if (event.getCause() != EntityDamageEvent.DamageCause.FALL) {
            return;
        }
        if (plugin.getManager().isTrackedEntity(event.getEntity())) {
            event.setCancelled(true);
        }
    }

    /**
     * PvP：本场对局中的存活玩家互伤「放行」，config 的 pvp 关掉时取消。
     * <p>
     * <b>为什么必须显式 {@code setCancelled(false)}</b>：{@code SkyPitListener#onDamageGuard}（LOWEST）
     * 是全服的 PvP 守卫——「双方不都在天坑内」就无条件取消玩家互伤（主城防误伤）。幸运之柱的玩家
     * 当然不在天坑里，所以伤害会被那一层吃掉，表现就是「砍对方完全没伤害」。单挑 PvP 也是用
     * 同样的办法在自己的 HIGHEST 里 {@code setCancelled(false)} 覆盖回来的（{@code DuelListener#onDamage}）。
     * <p>
     * 同理这里<b>不能</b>加 {@code ignoreCancelled = true}：事件已经被上一层的守卫取消了，
     * 加了就根本收不到，放行也无从谈起。
     */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPvp(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player victim)) {
            return;
        }
        Player damager = asPlayer(event.getDamager());
        if (damager == null) {
            return;
        }
        LuckyPillarArena a = plugin.getManager().activeArenaOf(victim.getUniqueId());
        if (a == null || a.getState() != LuckyPillarArena.State.RUNNING) {
            return;
        }
        if (a.getPlayers().contains(victim.getUniqueId()) && a.getPlayers().contains(damager.getUniqueId())) {
            event.setCancelled(!plugin.getConfig().getBoolean("pvp", true));
        }
    }

    /** 取造成伤害的玩家：直接攻击或箭矢/投掷物射手。 */
    private Player asPlayer(Entity damager) {
        if (damager instanceof Player p) {
            return p;
        }
        if (damager instanceof Projectile pr && pr.getShooter() instanceof Player p) {
            return p;
        }
        return null;
    }

    /** 场内不点火（火蔓延由 GameWorlds 关闭，这里拦爆炸/岩浆引燃的兜底）。 */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onIgnite(BlockIgniteEvent event) {
        if (event.getCause() == BlockIgniteEvent.IgniteCause.FLINT_AND_STEEL) {
            return; // 玩家自己点的火属于玩法
        }
        if (plugin.getManager().runningArenaIn(event.getBlock().getWorld()) == null) {
            return;
        }
        event.setCancelled(true);
    }

    /**
     * 场内允许破坏方块（包括别人放的搭桥方块）。
     * <p>
     * <b>为什么必须显式 {@code setCancelled(false)}</b>：建筑猜猜乐（GTB）的
     * {@code GameListener#onBreak} 是「未加入 GTB 对局 = 取消破坏」的全局保护，
     * 幸运之柱的玩家当然不在 GTB 对局里，破坏会被那一层吃掉，表现就是「放下的方块挖不动」。
     * {@code TNTBattleListener#onBreak} 也是用同样的办法在自己的场地里放行的。
     * <p>
     * 只放行「本场对局 + 存活玩家 + 场内空间盒」，别的小游戏 / 主城 / 旁观者一律不碰。
     * 不能加 {@code ignoreCancelled = true}：事件已经被上一层取消，加了就收不到。
     */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onBreak(BlockBreakEvent event) {
        Player p = event.getPlayer();
        LuckyPillarArena a = plugin.getManager().runningArenaIn(p.getWorld());
        if (a == null || !a.getPlayers().contains(p.getUniqueId())) {
            return;
        }
        if (!a.inBox(event.getBlock().getLocation())) {
            return;
        }
        event.setCancelled(false);
    }

    /** 玩家放的方块进本局方块集合（缩圈只吃这个集合）。 */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        plugin.getManager().trackBlock(event.getBlockPlaced());
    }

    /** 倒水 / 倒岩浆：流体方块进本局方块集合。 */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBucketEmpty(PlayerBucketEmptyEvent event) {
        Block target = event.getBlockClicked().getRelative(event.getBlockFace());
        plugin.getManager().trackBlock(target);
    }

    /** 流体蔓延（水/岩浆流出来的格子）。 */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSpread(BlockSpreadEvent event) {
        plugin.getManager().trackBlock(event.getBlock());
    }

    /** 流体流向其他方块（BlockFromTo）。 */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onFromTo(BlockFromToEvent event) {
        plugin.getManager().trackBlock(event.getToBlock());
    }

    /** 结冰 / 生成雪等方块变化。 */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onForm(BlockFormEvent event) {
        plugin.getManager().trackBlock(event.getBlock());
    }

    /** 配置模式道具 + 等待室"开始游戏"纸 / "退出游戏"床。 */
    @EventHandler
    public void onInteract(PlayerInteractEvent event) {
        Player p = event.getPlayer();
        if (plugin.getManager().isInSetup(p.getUniqueId())
                && plugin.getManager().handleSetupTool(p, event.getAction(), event.getClickedBlock())) {
            event.setCancelled(true);
            return;
        }
        if (event.getAction() != Action.RIGHT_CLICK_AIR && event.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        // 主手/副手会各触发一次事件，只认主手（否则开局后会多打一条"正在游戏中"）
        if (event.getHand() != null && event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        ItemStack item = event.getItem();
        if (item == null || plugin.getManager().activeArenaOf(p.getUniqueId()) == null) {
            return;
        }
        if (plugin.getManager().isStartPaper(item)) {
            event.setCancelled(true);
            plugin.getManager().handleStartPaper(p);
        } else if (item.getType() == Material.RED_BED) {
            event.setCancelled(true);
            plugin.getManager().handleLeaveBed(p);
        }
    }
}
