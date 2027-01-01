package com.disaster;

import com.disaster.loot.LootService;
import com.disaster.util.ArenaBorder;
import com.disaster.vote.VoteGui;
import com.hub.region.ArenaRegion;
import com.hub.session.EndReason;
import com.hub.session.GameSession;
import com.hub.util.Chat;
import com.hub.util.StartCountdown;
import com.hub.util.WaitCountdown;
import com.destroystokyo.paper.event.player.PlayerJumpEvent;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.GameRule;
import org.bukkit.Sound;
import org.bukkit.WorldBorder;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.*;
import org.bukkit.event.world.StructureGrowEvent;
import org.bukkit.scheduler.BukkitTask;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** 每个房间只有这一个会话。开局倒计时仍在 WAITING 内，不能再加入。 */
final class DisasterSession extends GameSession {
    private final DisasterManager manager;
    private final DisasterArena arena;
    private final DisasterEvents events;
    private final WaitCountdown waiting;
    private final StartCountdown start;
    private final Map<UUID, PlayerState> originals = new HashMap<>();
    private BukkitTask sound;
    LootService loot;

    DisasterSession(DisasterManager manager, DisasterArena arena) {
        super(DisasterManager.NAMESPACE, arena.getName(), null, arena.getRoomId());
        this.manager = manager;
        this.arena = arena;
        arena.bind(this);
        events = new DisasterEvents(manager);
        waiting = new WaitCountdown(manager.plugin(), new WaitingHost());
        start = new StartCountdown(manager.plugin());
        rules().noHunger(true).noItemDrop(true);
        enterWaiting();
    }

    DisasterArena arena() { return arena; }
    WaitCountdown waiting() { return waiting; }
    boolean countingDown() { return start.isRunning(roomId()); }

    BukkitTask track(BukkitTask task) {
        if (state().isClosed()) {
            task.cancel();
            return task;
        }
        return ownTask(task);
    }

    void later(Runnable action) {
        track(Bukkit.getScheduler().runTask(manager.plugin(), action));
    }

    // 只还原本局实际会影响的属性。离场立即恢复，不能等到这一房所有灾难结束。
    private record PlayerState(boolean collidable, boolean gravity, float walkSpeed, boolean allowFlight,
                               boolean flying, WorldBorder border, Map<Attribute, Double> attributes) {
        static PlayerState read(Player player) {
            Map<Attribute, Double> values = new HashMap<>();
            for (Attribute key : new Attribute[]{Attribute.MAX_HEALTH, Attribute.SCALE, Attribute.JUMP_STRENGTH}) {
                var value = player.getAttribute(key);
                if (value != null) values.put(key, value.getBaseValue());
            }
            return new PlayerState(player.isCollidable(), player.hasGravity(), player.getWalkSpeed(),
                    player.getAllowFlight(), player.isFlying(), player.getWorldBorder(), values);
        }

        void restore(Player player) {
            attributes.forEach((key, base) -> {
                var attribute = player.getAttribute(key);
                if (attribute != null) attribute.setBaseValue(base);
            });
            player.setCollidable(collidable);
            player.setGravity(gravity);
            player.setWalkSpeed(walkSpeed);
            player.setAllowFlight(allowFlight);
            player.setFlying(flying && allowFlight);
            player.setWorldBorder(border);
            player.resetPlayerWeather();
        }
    }

    void remember(Player player) {
        originals.put(player.getUniqueId(), PlayerState.read(player));
    }

    void restore(Player player) {
        PlayerState original = originals.remove(player.getUniqueId());
        if (original != null) original.restore(player);
    }

    private final class WaitingHost implements WaitCountdown.Host {
        public Collection<UUID> waitingPlayers() { return arena.getPlayers(); }
        public int minPlayers() { return arena.getSettings().getMinPlayers(); }
        public int maxPlayers() { return arena.getSettings().getMaxPlayers(); }
        public boolean hasOpQueued() {
            return arena.onlinePlayers().stream().anyMatch(p -> p.hasPermission("disaster.admin"));
        }
        public void onTick(long secondsLeft) {
            for (Player p : arena.onlinePlayers()) Chat.actionBar(p, "&6开始倒计时：&e" + secondsLeft + "s");
        }
        public void onMessage(String message) { arena.broadcast(message); }
        public void onStart() { manager.start(null, arena); }
    }

    // 只有已登记的独占比赛世界才会应用这些规则。结算由框架销毁整间房。
    static void configureWorld(DisasterArena arena) {
        var world = arena.getWorld();
        world.setGameRule(GameRule.RANDOM_TICK_SPEED, 0);
        world.setGameRule(GameRule.DO_FIRE_TICK, false);
        world.setGameRule(GameRule.DO_MOB_SPAWNING, false);
        world.setGameRule(GameRule.DO_WEATHER_CYCLE, false);
        world.setGameRule(GameRule.DO_MOB_LOOT, false);
        world.setGameRule(GameRule.MOB_GRIEFING, false);
        world.setGameRule(GameRule.FALL_DAMAGE, true);
        world.setPVP(true);
    }

    void begin() {
        waiting.cancel();
        if (start.begin(roomId(), arena.getPlayers(), this::enterRunning)) {
            arena.broadcast("&e对局即将开始…");
            sound = track(Bukkit.getScheduler().runTaskTimer(manager.plugin(), () -> {
                for (Player player : arena.onlinePlayers()) {
                    player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 1, 1);
                }
            }, 0L, 20L));
        } else {
            enterRunning();
        }
    }

    void cancelStart() {
        start.cancel(roomId());
        if (sound != null) {
            sound.cancel();
            sound = null;
        }
    }

    @Override
    protected void onStart() {
        cancelStart();
        rules().noHunger(false).noItemDrop(false);
        manager.beginLive(arena);
    }

    @Override
    protected void onEnd(EndReason reason) {
        cancelStart();
        waiting.cancel();
        manager.finish(arena, reason);
        originals.clear();
    }

    // 玩家最后一次退出要先归还属性、移出现场，再由 manager.checkFinish 在下一 tick 收场。
    @Override
    protected boolean endWhenEmpty() {
        return false;
    }

    @Override
    protected void onPlayerQuit(Player player) {
        manager.leave(arena, player, true);
    }

    @Override
    protected void onPlayerDeath(PlayerDeathEvent event) {
        event.deathMessage(null);
        event.getDrops().clear();
        event.setDroppedExp(0);
        manager.onDeath(arena, event.getEntity());
    }

    @Override
    protected void onPlayerRespawn(PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        boolean eliminated = arena.isLive() && !arena.isAlive(player.getUniqueId());
        event.setRespawnLocation(eliminated ? arena.getSpectatorSpot() : arena.getLobby());
        if (eliminated) later(() -> {
            if (has(player.getUniqueId()) && player.isOnline() && arena.isLive()) {
                player.getInventory().clear();
                player.setGameMode(GameMode.SPECTATOR);
                ArenaBorder.apply(player, arena);
            }
        });
    }

    @Override protected boolean protectsArenaBlocks() { return true; }
    @Override protected boolean protectsArenaInteractions() { return true; }
    @Override protected boolean ownsRegion(ArenaRegion region) { return arena.getName().equals(region.arenaName()); }
    @Override protected void onPlayerInteract(PlayerInteractEvent e) { events.onInteract(e); }
    @Override protected void onBlockBreak(BlockBreakEvent e) { events.onBlockBreak(e); }
    @Override protected void onBlockPlace(BlockPlaceEvent e) { e.setCancelled(true); }
    @Override protected void onPlayerMove(PlayerMoveEvent e) { events.onMove(e); }

    @Override
    protected void onEntityDamage(EntityDamageEvent e) {
        if (e instanceof EntityDamageByEntityEvent hit) events.onBatHit(hit);
        events.onDamage(e);
    }

    @Override
    protected void onGameEvent(Event event) {
        switch (event) {
            case PlayerJumpEvent e -> events.onJump(e);
            case PlayerToggleSneakEvent e -> events.onSneak(e);
            case PlayerToggleFlightEvent e -> events.onToggleFlight(e);
            case PlayerPortalEvent e -> e.setCancelled(true);
            case PlayerBucketEmptyEvent e -> e.setCancelled(true);
            case PlayerBucketFillEvent e -> e.setCancelled(true);
            case InventoryClickEvent e -> events.onInventoryClick(e);
            case InventoryDragEvent e -> {
                if (e.getInventory().getHolder() instanceof VoteGui) e.setCancelled(true);
            }
            case EntityChangeBlockEvent e -> events.onEntityChangeBlock(e);
            case EntityExplodeEvent e -> events.onEntityExplode(e);
            case EntityCombustEvent e -> events.onCombust(e);
            case BlockExplodeEvent e -> events.onBlockExplode(e);
            case ProjectileHitEvent e -> events.onWitherSkullHit(e);
            // 冻结自然更新。灾难直接写方块，陨石、铁砧等仍经上面的专用事件结算。
            case BlockFromToEvent e -> e.setCancelled(true);
            case FluidLevelChangeEvent e -> e.setCancelled(true);
            case LeavesDecayEvent e -> e.setCancelled(true);
            case BlockGrowEvent e -> e.setCancelled(true);
            case BlockFadeEvent e -> e.setCancelled(true);
            case BlockBurnEvent e -> e.setCancelled(true);
            case BlockIgniteEvent e -> e.setCancelled(true);
            case StructureGrowEvent e -> e.setCancelled(true);
            default -> { }
        }
    }
}
