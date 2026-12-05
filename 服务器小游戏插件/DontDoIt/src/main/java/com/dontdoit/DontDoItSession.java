package com.dontdoit;

import com.dontdoit.menu.TeamSelectMenu;
import com.hub.session.EndReason;
import com.hub.session.GameSession;
import com.hub.util.Chat;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.Event;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerEditBookEvent;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.List;

/** 一间房的事件裁决和生命周期。词条按事件裁决后的结果判定。 */
final class DontDoItSession extends GameSession {
    private final DontDoItManager manager;
    private final Game game;

    DontDoItSession(DontDoItManager manager, Game game) {
        super(DontDoItManager.KEY, game.arena().getName());
        this.manager = manager;
        this.game = game;
        bindRoom(game.roomId());
        rules().noHunger(false);
        enterWaiting();
    }

    void start() {
        enterRunning();
    }

    void settling() {
        enterEnding();
    }

    BukkitTask track(BukkitTask task) {
        return ownTask(task);
    }

    @Override
    protected void onStart() {
        // 地图准备及队伍初始化由 Game.begin 执行。
    }

    @Override
    protected void onEnd(EndReason reason) {
        game.finish();
    }

    @Override
    protected boolean endWhenEmpty() {
        return game.state() == Game.State.WAITING || game.state() == Game.State.STARTING;
    }

    @Override
    protected void onPlayerQuit(Player player) {
        manager.leave(player, true);
    }

    @Override
    protected void onObservedAction(Player player, Event event) {
        if (event instanceof EntityDeathEvent death && death.getEntity().equals(player)) {
            game.onDeath(player);
        }
        if (event instanceof EntityPickupItemEvent pickup
                && pickup.getItem().getItemStack().getType() == Material.DIAMOND
                && game.state() == Game.State.RUNNING) {
            game.onDiamond(player);
        }
        game.handleEvent(player, event);
    }

    @Override
    protected void onGameEvent(Event event) {
        if (event instanceof PlayerEditBookEvent book) {
            onBookSign(book);
        } else if (event instanceof PlayerGameModeChangeEvent mode
                && game.state() == Game.State.RUNNING && mode.getNewGameMode() == GameMode.CREATIVE) {
            mode.setCancelled(true);
        }
    }

    @Override
    protected void onEntityDamage(EntityDamageEvent event) {
        if (!(event instanceof EntityDamageByEntityEvent attack)
                || !(attack.getEntity() instanceof Player victim) || game.state() != Game.State.RUNNING) {
            return;
        }
        Player attacker = switch (attack.getDamager()) {
            case Player player -> player;
            case Projectile projectile when projectile.getShooter() instanceof Player player -> player;
            default -> null;
        };
        if (attacker != null && (!manager.pvpEnabled() || manager.gameOf(attacker) != game
                || !game.isInsideArena(victim.getLocation()) || !game.isInsideArena(attacker.getLocation()))) {
            event.setCancelled(true);
        }
    }

    @Override
    protected void onBlockBreak(BlockBreakEvent event) {
        if (game.state() == Game.State.RUNNING && !game.isInsideArena(event.getBlock().getLocation())) {
            event.setCancelled(true);
        }
    }

    @Override
    protected void onBlockPlace(BlockPlaceEvent event) {
        if (game.state() == Game.State.WAITING
                || game.state() == Game.State.RUNNING && !game.isInsideArena(event.getBlock().getLocation())) {
            event.setCancelled(true);
        }
    }

    @Override
    protected void onPlayerMove(PlayerMoveEvent event) {
        if (event.isCancelled() || game.state() != Game.State.RUNNING || event.getTo() == null
                || event.getFrom().getWorld() != event.getTo().getWorld()) {
            return;
        }
        game.onMove(event.getPlayer(), event.getFrom(), event.getTo());
        game.onMoveState(event.getPlayer());
    }

    @Override
    protected void onPlayerRespawn(PlayerRespawnEvent event) {
        game.onRespawn(event.getPlayer());
    }

    @Override
    protected void onPlayerDropItem(PlayerDropItemEvent event) {
        ItemStack item = event.getItemDrop().getItemStack();
        if (manager.isStartPaper(item) || manager.isLeaveBed(item) || manager.isTeamMenuItem(item)) {
            event.setCancelled(true);
        }
    }

    @Override
    protected void onPlayerInteract(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        ItemStack item = event.getItem();
        if (item == null) {
            return;
        }
        if (event.getHand() != EquipmentSlot.HAND || game.state() != Game.State.WAITING) {
            return;
        }
        if (!event.getAction().isRightClick()) {
            return;
        }
        if (manager.isTeamMenuItem(item)) {
            event.setCancelled(true);
            TeamSelectMenu.open(manager.plugin(), manager, game, player);
            return;
        }
        if (manager.isStartPaper(item)) {
            event.setCancelled(true);
            if (!player.isOp() && !player.hasPermission("ddi.admin")) {
                Chat.send(player, "&c只有管理员可以开始游戏。");
                return;
            }
            game.autoAssignTeams();
            if (!game.start(player)) {
                Chat.send(player, "&c开局失败，检查队伍人数与场地石层。");
            }
            return;
        }
        if (manager.isLeaveBed(item)) {
            event.setCancelled(true);
            manager.leave(player, false);
            Chat.send(player, "&7你退出了不要做挑战。");
        }
    }

    private void onBookSign(PlayerEditBookEvent event) {
        if (event.isSigning()) {
            Player player = event.getPlayer();
            if (game.state() != Game.State.WAITING) {
                return;
            }
            if (!manager.customCriteriaEnabled()) {
                return;
            }
            String text = "";
            for (String page : event.getNewBookMeta().getPages()) {
                String plain = Chat.toLegacy(Chat.color(page)).replace("§", "");
                if (!plain.isBlank()) {
                    text = plain;
                    break;
                }
            }
            String error = manager.setCustomCriteria(player, text);
            if (error != null) {
                Chat.send(player, "&c" + error);
            }
        }
    }

    @Override
    protected void onPlayerDeath(PlayerDeathEvent event) {
        Player player = event.getEntity();
        if (game.state() == Game.State.ENDED) {
            return;
        }
        if (manager.keepInventoryOnDeath()) {
            event.setKeepInventory(true);
            event.setKeepLevel(true);
            return;
        }
        event.setKeepInventory(false);
        event.setKeepLevel(false);
        // 死亡那一刻世界的 keepInventory 还是 true（GameWorlds 默认开、或别的插件改回来）时，
        // 服务端在发事件之前就按「保留背包」算好了掉落表，这里再关 keepInventory 只会把背包清空、
        // 地上什么都不掉。掉落表是空的就补一份背包快照，保证物品真的掉出来。
        if (!event.getDrops().isEmpty()) {
            return;
        }
        List<ItemStack> loot = new ArrayList<>();
        for (ItemStack item : player.getInventory().getContents()) {
            if (item != null && !item.getType().isAir()) {
                loot.add(item.clone());
            }
        }
        if (loot.isEmpty()) {
            return;
        }
        event.getDrops().addAll(loot);
        manager.getLogger().warning("玩家 " + player.getName() + " 死亡时世界 "
                + player.getWorld().getName() + " 的 keepInventory 仍为 "
                + player.getWorld().getGameRuleValue(org.bukkit.GameRule.KEEP_INVENTORY)
                + "（被其它插件改回？），已按本插件设置强制掉落 " + loot.size() + " 件物品。");
    }
}
