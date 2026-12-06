package com.cloudwalk;

import com.hub.region.ArenaRegion;
import com.hub.session.EndReason;
import com.hub.session.GameSession;
import com.hub.session.SessionState;
import com.hub.util.Chat;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.EnderPearl;
import org.bukkit.entity.Firework;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityToggleGlideEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerToggleFlightEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** 一名玩家的一局跑酷。path 顺序固定为 [当前方块, 队列1, 队列2, ...]。 */
public final class ParkourSession extends GameSession {

    private final CloudWalkManager manager;
    private Player departingPlayer;
    private String resultMessage;
    private boolean record;
    private boolean teleport;

    public final UUID playerId;
    public final String playerName;
    public final int lane;
    public final LaneBox box;
    public final CloudWalkSettings.Difficulty difficulty;
    public final List<BlockPos> path = new ArrayList<>();

    /** 进入路径末端方块的方向，下一块按它来算前 / 左 / 右。 */
    public Direction heading;
    public int score;
    /** 已经生成过的方块数（不含起始块），用于「开局前几块不出现三远一高」。 */
    public int generated;
    /** 本局处于缩小状态时跳过的方块数（隐藏头衔「利立浦特的踏云者」用）。 */
    public int shrunkJumps;
    /** 本局是否已经处理过缩小头衔发放（避免每块都去查一次头衔插件）。 */
    public boolean shrunkTitleHandled;

    /** 标记「下一个目标方块」的发光方块展示实体。 */
    public BlockDisplay glow;

    ParkourSession(CloudWalkManager manager, UUID playerId, String playerName, int lane, LaneBox box,
                          CloudWalkSettings.Difficulty difficulty) {
        super(CloudWalkManager.NAMESPACE, laneName(lane), null, null);
        this.manager = manager;
        this.playerId = playerId;
        this.playerName = playerName;
        this.lane = lane;
        this.box = box;
        this.difficulty = difficulty;
        enterWaiting();
    }

    private static String laneName(int lane) {
        return "跑道-" + (lane + 1);
    }

    static ArenaRegion region(int lane, LaneBox box) {
        return new ArenaRegion(CloudWalkManager.NAMESPACE, laneName(lane), box.world().getName(),
                box.minX(), box.minY(), box.minZ(), box.maxX() + 0.99, box.maxY() + 2.99, box.maxZ() + 0.99);
    }

    void start() {
        enterRunning();
    }

    void complete(Player player, EndReason reason, String message, boolean record, boolean teleport) {
        if (endReason() != null) {
            return;
        }
        departingPlayer = player;
        resultMessage = message;
        this.record = record;
        this.teleport = teleport;
        end(reason);
    }

    @Override
    protected void onStart() {
    }

    @Override
    protected void onEnd(EndReason reason) {
        Player player = departingPlayer != null ? departingPlayer : Bukkit.getPlayer(playerId);
        departingPlayer = null;
        manager.finishRound(player, this, resultMessage != null ? resultMessage : "中止", record, teleport);
    }

    @Override
    protected boolean ownsRegion(ArenaRegion region) {
        return arenaName().equals(region.arenaName()) && box.world().getName().equals(region.world());
    }

    @Override
    protected boolean ownsPlacedBlock(Block block) {
        return box.world().equals(block.getWorld())
                && path.contains(new BlockPos(block.getX(), block.getY(), block.getZ()));
    }

    @Override
    protected void onBlockBreak(BlockBreakEvent event) {
        if (ownsPlacedBlock(event.getBlock())) {
            event.setCancelled(true);
        }
    }

    @Override
    protected void onPlayerQuit(Player player) {
        manager.removePageView(playerId);
        complete(player, EndReason.PLAYER_QUIT, "下线", true, false);
    }

    @Override
    protected void onPlayerDeath(PlayerDeathEvent event) {
        complete(event.getEntity(), EndReason.ABORT, "死亡", true, false);
    }

    @Override
    protected void onEntityDamage(EntityDamageEvent event) {
        if (event.getEntity().getUniqueId().equals(playerId)) {
            event.setCancelled(true);
        }
    }

    @Override
    protected void onPlayerDropItem(PlayerDropItemEvent event) {
        var item = event.getItemDrop().getItemStack();
        if (manager.isPaletteTool(item) || manager.isSoundItem(item)) {
            event.setCancelled(true);
        }
    }

    @Override
    protected void onPlayerInteract(PlayerInteractEvent event) {
        var item = event.getItem();
        boolean rightClick = event.getAction() == Action.RIGHT_CLICK_AIR || event.getAction() == Action.RIGHT_CLICK_BLOCK;
        Player player = event.getPlayer();
        if (manager.isPaletteTool(item)) {
            event.setCancelled(true);
            if (rightClick) {
                manager.openPalette(player);
            }
        } else if (manager.isSoundItem(item)) {
            event.setCancelled(true);
            if (rightClick) {
                boolean enabled = manager.toggleSound(playerId);
                manager.refreshSoundItem(player);
                Chat.actionBar(player, enabled ? "&a音效已开启" : "&c音效已关闭");
                if (enabled) {
                    player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.8f, 1.4f);
                }
            }
        } else if (item != null && (item.getType() == Material.ENDER_PEARL
                || item.getType() == Material.FIREWORK_ROCKET)) {
            event.setCancelled(true);
            complete(player, EndReason.ABORT, "使用了违禁物品", true, true);
        }
    }

    @Override
    protected void onGameEvent(Event event) {
        if (state() != SessionState.RUNNING) {
            return;
        }
        if (event instanceof PlayerTeleportEvent teleportEvent
                && teleportEvent.getCause() != PlayerTeleportEvent.TeleportCause.UNKNOWN) {
            complete(teleportEvent.getPlayer(), EndReason.PLAYER_QUIT, "传送离开", true, false);
        } else if (event instanceof PlayerGameModeChangeEvent mode
                && (mode.getNewGameMode() == GameMode.CREATIVE || mode.getNewGameMode() == GameMode.SPECTATOR)) {
            complete(mode.getPlayer(), EndReason.ABORT, "切换游戏模式", true, true);
        } else if (event instanceof PlayerToggleFlightEvent flight && flight.isFlying()) {
            // 主城的双击空格只应被拦截，实际起飞再由跑酷循环收场。
            flight.setCancelled(true);
        } else if (event instanceof EntityToggleGlideEvent glide && glide.isGliding()
                && glide.getEntity() instanceof Player player) {
            glide.setCancelled(true);
            complete(player, EndReason.ABORT, "尝试滑翔", true, true);
        } else if (event instanceof ProjectileLaunchEvent launch
                && (launch.getEntity() instanceof EnderPearl || launch.getEntity() instanceof Firework)
                && launch.getEntity().getShooter() instanceof Player player) {
            launch.setCancelled(true);
            complete(player, EndReason.ABORT, "使用了违禁物品", true, true);
        }
    }

    public BlockPos current() {
        return path.get(0);
    }
}
