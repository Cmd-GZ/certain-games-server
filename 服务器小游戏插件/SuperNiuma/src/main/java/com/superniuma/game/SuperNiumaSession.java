package com.superniuma.game;

import com.hub.diagnostics.Failures;
import com.hub.session.EndReason;
import com.hub.session.GameSession;
import com.superniuma.SuperNiumaPlugin;
import com.superniuma.mechanism.PlacementSession;
import io.papermc.paper.event.player.PlayerPickBlockEvent;
import io.papermc.paper.event.player.PlayerPickEntityEvent;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** 对局内的玩家交互与机关运行事件。 */
final class SuperNiumaSession extends GameSession {

    private record RotationRequest(int tick, boolean left) {
    }

    private final SuperNiumaPlugin plugin;
    private final GameRoom room;
    private final Map<UUID, RotationRequest> pendingRotation = new HashMap<>();
    private final Map<UUID, Integer> dropTick = new HashMap<>();

    SuperNiumaSession(SuperNiumaPlugin plugin, GameRoom room, String roomId) {
        super(GameRoom.GAME_KEY, room.arena().getName());
        this.plugin = plugin;
        this.room = room;
        bindRoom(roomId);
        enterWaiting();
    }

    GameRoom room() {
        return room;
    }

    void beginTicking(Runnable tick) {
        ownTask(Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            try {
                tick.run();
            } catch (RuntimeException ex) {
                Failures.recordAndWarn("SuperNiuma.推进对局/" + roomId(), ex);
                end(EndReason.ERROR);
            }
        }, 1L, 1L));
    }

    void start() {
        enterRunning();
    }

    @Override
    protected void onStart() {
        room.startRounds();
    }

    @Override
    protected void onEnd(EndReason reason) {
        pendingRotation.clear();
        dropTick.clear();
        plugin.rooms().removeRoom(room);
        room.cleanup();
    }

    @Override
    protected boolean endWhenEmpty() {
        return room.phase() == GameRoom.Phase.WAITING;
    }

    @Override
    protected void onPlayerQuit(Player player) {
        plugin.rooms().disconnect(room, player);
    }

    void clearInputs(UUID id) {
        pendingRotation.remove(id);
        dropTick.remove(id);
    }

    @Override
    protected void onGameEvent(Event event) {
        switch (event) {
            case PlayerInteractEntityEvent interact -> {
                if (interact.getHand() == EquipmentSlot.HAND && room.phase() == GameRoom.Phase.PLACING) {
                    interact.setCancelled(true);
                }
            }
            case PlayerItemHeldEvent held -> onItemHeld(held);
            case PlayerPickBlockEvent pick -> onPickBlock(pick);
            case PlayerPickEntityEvent pick -> {
                if (room.phase() == GameRoom.Phase.PLACING) {
                    pick.setCancelled(true);
                }
            }
            case InventoryOpenEvent open -> {
                if (room.phase() == GameRoom.Phase.PLACING) {
                    open.setCancelled(true);
                }
            }
            case PlayerBucketEmptyEvent bucket -> bucket.setCancelled(true);
            case PlayerBucketFillEvent bucket -> bucket.setCancelled(true);
            // 机关传送门使用真实门方块，跨门由机关处理。
            case PlayerPortalEvent portal -> portal.setCancelled(true);
            case EntityPickupItemEvent pickup -> {
                if (pickup.getEntity() instanceof Player player && has(player.getUniqueId())) {
                    pickup.setCancelled(true);
                }
            }
            case ProjectileHitEvent hit -> plugin.mechanismManager().handleArrowHit(room, hit);
            case PlayerJoinEvent join -> plugin.rooms().onLogin(room, join.getPlayer());
            default -> {
            }
        }
    }

    @Override
    protected void onPlayerInteract(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        if (event.getHand() != null && event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        if (room.phase() == GameRoom.Phase.WAITING) {
            handleWaitItem(event, player);
            return;
        }
        if (room.phase() != GameRoom.Phase.PLACING) {
            return;
        }
        PlacementSession session = room.session(player);
        if (session == null || session.confirmed()) {
            return;
        }
        Action action = event.getAction();
        if (action == Action.LEFT_CLICK_AIR || action == Action.LEFT_CLICK_BLOCK) {
            event.setCancelled(true);
            queueRotation(player, true);
        } else if (action == Action.RIGHT_CLICK_AIR || action == Action.RIGHT_CLICK_BLOCK) {
            event.setCancelled(true);
            queueRotation(player, false);
        }
    }

    /** 丢弃物品（Q）时客户端会顺带发一次挥手，服务端会收到 LEFT_CLICK_AIR；延后一 tick 并去重。 */
    private void queueRotation(Player player, boolean left) {
        UUID id = player.getUniqueId();
        RotationRequest request = new RotationRequest(Bukkit.getCurrentTick(), left);
        pendingRotation.put(id, request);
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (pendingRotation.get(id) != request) {
                return;
            }
            pendingRotation.remove(id);
            if (dropTick.getOrDefault(id, -100) == request.tick()) {
                return;
            }
            if (!has(id) || room.phase() != GameRoom.Phase.PLACING) {
                return;
            }
            if (left) {
                room.rotateLeft(player);
            } else {
                room.rotateRight(player);
            }
        });
    }

    /** 等待阶段：右键「开始游戏」/「退出房间」。 */
    private void handleWaitItem(PlayerInteractEvent event, Player player) {
        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        ItemStack item = event.getItem();
        if (room.isStartItem(item)) {
            event.setCancelled(true);
            room.startGame(player);
        } else if (room.isExitItem(item)) {
            event.setCancelled(true);
            plugin.rooms().leave(player, true);
        }
    }

    private void onItemHeld(PlayerItemHeldEvent event) {
        Player player = event.getPlayer();
        if (room.phase() != GameRoom.Phase.PLACING) {
            return;
        }
        PlacementSession session = room.session(player);
        if (session == null || session.confirmed()) {
            return;
        }
        int delta = event.getPreviousSlot() - event.getNewSlot();
        if (delta == 0) {
            return;
        }
        // 取消槽位变化，把滚轮当成"向前 / 向后"一步。
        event.setCancelled(true);
        room.scroll(player, delta > 0);
    }

    /** 摆放阶段中键（创造模式拾取方块）：把机关移动到准星位置。 */
    private void onPickBlock(PlayerPickBlockEvent event) {
        Player player = event.getPlayer();
        if (room.phase() != GameRoom.Phase.PLACING) {
            return;
        }
        event.setCancelled(true);
        PlacementSession session = room.session(player);
        if (session != null && !session.confirmed()) {
            room.moveToCrosshair(player, event.getBlock());
        }
    }

    @Override
    protected void onPlayerDropItem(PlayerDropItemEvent event) {
        Player player = event.getPlayer();
        dropTick.put(player.getUniqueId(), Bukkit.getCurrentTick());
        if (room.phase() == GameRoom.Phase.WAITING) {
            ItemStack item = event.getItemDrop().getItemStack();
            if (room.isStartItem(item) || room.isExitItem(item)) {
                event.setCancelled(true);
            }
            return;
        }
        if (room.phase() != GameRoom.Phase.PLACING) {
            return;
        }
        event.setCancelled(true);
        room.handleDrop(player);
    }

    @Override
    protected void onPlayerMove(PlayerMoveEvent event) {
        if (room.phase() == GameRoom.Phase.STARTING
                && event.getPlayer().getGameMode() != org.bukkit.GameMode.SPECTATOR) {
            // 跑酷倒计时期间锁住位置，只允许转头。
            Location from = event.getFrom();
            Location to = event.getTo();
            if (to != null) {
                event.setTo(new Location(from.getWorld(), from.getX(), from.getY(), from.getZ(),
                        to.getYaw(), to.getPitch()));
            }
            return;
        }
        if (room.phase() == GameRoom.Phase.RUNNING
                && plugin.mechanismManager().isTrafficRed(room, event.getPlayer())) {
            // 被活塞/弹簧击飞的瞬间不锁位移，机关造成的移动照常生效。
            if (plugin.mechanismManager().isLaunched(event.getPlayer())) {
                return;
            }
            // 红灯只拿走方向键和跳跃：站在地面时锁住水平位置、禁止起跳；
            // 已经在空中的玩家保留原有速度，照常受重力影响。
            Location from = event.getFrom();
            Location to = event.getTo();
            if (to != null) {
                org.bukkit.block.Block below = from.getBlock().getRelative(BlockFace.DOWN);
                boolean grounded = !below.isPassable() && !below.isLiquid();
                double x = grounded ? from.getX() : to.getX();
                double z = grounded ? from.getZ() : to.getZ();
                double y = to.getY();
                if (grounded && y > from.getY()) {
                    y = from.getY();
                }
                event.setTo(new Location(from.getWorld(), x, y, z, to.getYaw(), to.getPitch()));
            }
            return;
        }
        if (room.phase() != GameRoom.Phase.RUNNING) {
            return;
        }
        room.handleMove(event.getPlayer());
    }

    @Override
    protected void onEntityDamage(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player player && has(player.getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @Override
    protected void onBlockBreak(BlockBreakEvent event) {
        if (has(event.getPlayer().getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @Override
    protected void onBlockPlace(BlockPlaceEvent event) {
        if (has(event.getPlayer().getUniqueId())) {
            event.setCancelled(true);
        }
    }
}
