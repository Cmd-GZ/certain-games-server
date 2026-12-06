package com.archery;

import com.hub.region.ArenaRegion;
import com.hub.session.EndReason;
import com.hub.session.GameSession;
import com.hub.session.SessionState;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.Event;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityToggleGlideEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerToggleFlightEvent;
import org.bukkit.World;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 一名玩家的一局射箭。 */
public final class ArcherySession extends GameSession {

    private final ArcheryManager manager;
    private Player departingPlayer;
    private String resultMessage;
    private boolean record;
    private boolean restoreInventory = true;

    public final UUID playerId;
    public final String playerName;
    /** 本局所在世界：靶子只从这个世界的区域里生成。 */
    public final World world;
    public final ArcherySettings.Difficulty difficulty;
    public final SavedInventory inventory;
    public final List<TargetInstance> targets = new ArrayList<>();
    /** 自己射出的、还在飞行的箭：记录上一刻位置用于扫掠命中检测。 */
    public final Map<UUID, ArrowTrack> arrows = new LinkedHashMap<>();

    public int score;
    public int ticksLeft;
    public int tickCounter;

    ArcherySession(ArcheryManager manager, UUID playerId, String playerName, World world,
                          ArcherySettings.Difficulty difficulty,
                          SavedInventory inventory, int ticksLeft) {
        super(ArcheryManager.NAMESPACE, difficulty.id, null, null);
        this.manager = manager;
        this.playerId = playerId;
        this.playerName = playerName;
        this.world = world;
        this.difficulty = difficulty;
        this.inventory = inventory;
        this.ticksLeft = ticksLeft;
        enterWaiting();
    }

    void start() {
        enterRunning();
    }

    void complete(Player player, EndReason reason, String message, boolean record, boolean restoreInventory) {
        if (endReason() != null) {
            return;
        }
        departingPlayer = player;
        resultMessage = message;
        this.record = record;
        this.restoreInventory = restoreInventory;
        end(reason);
    }

    @Override
    protected void onStart() {
    }

    @Override
    protected void onEnd(EndReason reason) {
        Player player = departingPlayer != null ? departingPlayer : Bukkit.getPlayer(playerId);
        departingPlayer = null;
        manager.finishRound(player, this, resultMessage != null ? resultMessage : "中止", record, restoreInventory);
    }

    @Override
    protected boolean ownsRegion(ArenaRegion region) {
        return false;
    }

    @Override
    protected void onPlayerQuit(Player player) {
        complete(player, EndReason.PLAYER_QUIT, "下线", true, true);
    }

    @Override
    protected void onPlayerDeath(PlayerDeathEvent event) {
        complete(event.getEntity(), EndReason.ABORT, "死亡", true, true);
    }

    @Override
    protected boolean ownsProjectile(Projectile projectile) {
        return arrows.containsKey(projectile.getUniqueId());
    }

    @Override
    protected boolean blocksProjectileDamage(Projectile projectile) {
        return ownsProjectile(projectile);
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
        if (manager.isBow(item) || manager.isArrow(item)) {
            event.setCancelled(true);
        }
    }

    @Override
    protected void onPlayerInteract(PlayerInteractEvent event) {
        var item = event.getItem();
        if ((event.getAction() == Action.RIGHT_CLICK_AIR || event.getAction() == Action.RIGHT_CLICK_BLOCK)
                && item != null && (item.getType() == Material.ENDER_PEARL
                || item.getType() == Material.FIREWORK_ROCKET)) {
            event.setCancelled(true);
            complete(event.getPlayer(), EndReason.ABORT, "使用了违禁物品", true, true);
        }
    }

    @Override
    protected void onGameEvent(Event event) {
        // 开局传送发生在 WAITING，等装备和靶子准备好才接管后续事件。
        if (state() != SessionState.RUNNING) {
            return;
        }
        if (event instanceof PlayerTeleportEvent teleport
                && teleport.getCause() != PlayerTeleportEvent.TeleportCause.UNKNOWN) {
            complete(teleport.getPlayer(), EndReason.PLAYER_QUIT, "传送离开", true, true);
        } else if (event instanceof PlayerGameModeChangeEvent mode
                && (mode.getNewGameMode() == GameMode.CREATIVE || mode.getNewGameMode() == GameMode.SPECTATOR)) {
            complete(mode.getPlayer(), EndReason.ABORT, "切换游戏模式", true, true);
        } else if (event instanceof PlayerToggleFlightEvent flight && flight.isFlying()) {
            flight.setCancelled(true);
        } else if (event instanceof EntityToggleGlideEvent glide && glide.isGliding()
                && glide.getEntity() instanceof Player player) {
            glide.setCancelled(true);
            complete(player, EndReason.ABORT, "尝试滑翔", true, true);
        } else if (event instanceof ProjectileLaunchEvent launch && launch.getEntity() instanceof Arrow arrow
                && arrow.getShooter() instanceof Player player) {
            manager.onArrowLaunched(player, arrow);
        } else if (event instanceof ProjectileHitEvent hit && hit.getEntity() instanceof Arrow arrow) {
            manager.onArrowHit(this, arrow);
        }
    }

    public static final class ArrowTrack {
        public Location previous;
        /** 这支箭到目前为止击中的靶子数（靶子命中即移除，不会重复计数）。 */
        public int targetsHit;

        public ArrowTrack(Location previous) {
            this.previous = previous;
        }
    }
}
