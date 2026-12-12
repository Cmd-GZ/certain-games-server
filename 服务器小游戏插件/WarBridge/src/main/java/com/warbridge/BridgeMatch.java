package com.warbridge;

import com.hub.api.GameState;
import com.hub.api.HubAPI;
import com.hub.room.RoomContext;
import com.hub.room.RoomManager;
import com.hub.session.EndReason;
import com.hub.session.GameSession;
import com.hub.session.PlayerSessions;
import com.hub.session.SessionState;
import com.hub.util.Chat;
import com.hub.util.LiveSidebar;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.Event;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerPickupArrowEvent;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.util.Vector;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static com.warbridge.BridgeArena.Side;

final class BridgeMatch extends GameSession {
    private static final int VOID_CREDIT_TICKS = 160;
    private static final int GOAL_COOLDOWN_TICKS = 60;
    private static final java.util.Set<Material> OTHER_BUILDING_BLOCKS = java.util.Set.of(
            Material.SANDSTONE, Material.COBBLESTONE, Material.OAK_PLANKS,
            Material.WHITE_WOOL, Material.GLASS, Material.DIRT, Material.END_STONE);

    private static final class Member {
        final String name;
        Side side;
        int spawn;
        boolean ready;
        int expiry = -1;
        int respawnAt = -1;
        int nextArrow = -1;
        int lastGoal = -1;
        int shieldUntil;
        Location shieldAnchor;
        UUID lastAttacker;
        int lastHit;
        int[] slots;

        Member(Player player, Side side) {
            name = player.getName();
            this.side = side;
        }
    }

    private final WarBridgePlugin plugin;
    private final BridgeArena arena;
    private final String format;
    private final Map<UUID, Member> members = new LinkedHashMap<>();
    private final Map<Block, BlockState> placed = new HashMap<>();
    private final Map<Side, Integer> points = new EnumMap<>(Side.class);
    private final NamespacedKey waitingKey;
    private final ItemStack sword;
    private final int countdownTicks;
    private final int matchTicks;
    private final int winningPoints;
    private final int graceTicks;
    private final int shieldTicks;
    private final int endingTicks;
    private final int arrowTicks;
    private int tick;
    private int countdown = -1;
    private boolean forced;
    private int matchEnds;
    private boolean suddenDeath;
    private int closingAt;

    BridgeMatch(WarBridgePlugin plugin, RoomManager.Room room, BridgeArena arena) {
        super(WarBridgePlugin.KEY, room.roomId, null, room.roomId);
        this.plugin = plugin;
        this.arena = arena;
        this.format = room.map();
        waitingKey = new NamespacedKey(plugin, "waiting-action");
        sword = new ItemStack(Material.IRON_SWORD);
        countdownTicks = config("game.countdown-seconds", 3) * 20;
        matchTicks = config("game.limit-seconds", 600) * 20;
        winningPoints = config("game.points-to-win", 3);
        graceTicks = config("game.disconnect-grace-seconds", 30) * 20;
        shieldTicks = config("game.invulnerable-ticks", 60);
        endingTicks = config("game.ending-seconds", 5) * 20;
        arrowTicks = config("kit.arrow-refill-seconds", 3) * 20;
        for (Side side : Side.values()) {
            points.put(side, 0);
        }
        rules().noItemDrop(true);
        enterWaiting();
        ownTask(Bukkit.getScheduler().runTaskTimer(plugin, this::step, 1, 1));
        HubAPI.setArenaSpectator(WarBridgePlugin.KEY, roomId(), arena.spectator());
    }

    private int config(String key, int defaultValue) {
        return Math.max(1, plugin.getConfig().getInt(key, defaultValue));
    }

    private boolean active(Player player) {
        return state() == SessionState.RUNNING && has(player.getUniqueId());
    }

    private int size(Side side) {
        return (int) members.values().stream().filter(m -> m.side == side).count();
    }

    private int online(Side side) {
        return (int) members.entrySet().stream().filter(e -> e.getValue().side == side && has(e.getKey())).count();
    }

    boolean add(Player player) {
        UUID id = player.getUniqueId();
        if (has(id)) {
            return true;
        }
        Member member = members.get(id);
        boolean reconnect = member != null;
        if (state().isClosed() || (member == null && members.size() >= arena.teamSize() * 2) || !join(player)) {
            return false;
        }
        if (!reconnect) {
            Side side = size(Side.RED) <= size(Side.BLUE) ? Side.RED : Side.BLUE;
            member = new Member(player, side);
            member.spawn = freeSpawn(side);
            members.put(id, member);
        }
        member.slots = plugin.slots(id);
        member.expiry = -1;
        RoomContext.bindPlayer(id, RoomManager.room(roomId()));
        if (state() == SessionState.RUNNING) {
            startPlayer(player, member);
        } else {
            clearPlayer(player);
            player.setGameMode(GameMode.ADVENTURE);
            player.teleport(arena.waiting());
            if (countdown < 0) {
                giveWaitItems(player, member);
            }
            HubAPI.setGame(id, WarBridgePlugin.KEY);
        }
        Chat.send(player, "&a已进入战桥 " + format + "，你的队伍是 " + colored(member.side) + "。");
        updateSidebar();
        return true;
    }

    private int freeSpawn(Side side) {
        for (int slot = 0; slot < arena.teamSize(); slot++) {
            int candidate = slot;
            if (members.values().stream().noneMatch(m -> m.side == side && m.spawn == candidate)) {
                return slot;
            }
        }
        throw new IllegalStateException("战桥队伍已经满员");
    }

    void chooseTeam(Player player, Side side) {
        Member member = members.get(player.getUniqueId());
        if (state() != SessionState.WAITING || countdown >= 0 || member == null || member.side == side) {
            return;
        }
        if (size(side) >= arena.teamSize()) {
            Chat.send(player, "&c该队已满。");
            return;
        }
        member.spawn = freeSpawn(side);
        member.side = side;
        member.ready = false;
        giveWaitItems(player, member);
        updateSidebar();
    }

    void toggleReady(Player player) {
        Member member = members.get(player.getUniqueId());
        if (state() != SessionState.WAITING || countdown >= 0 || member == null) {
            return;
        }
        member.ready = !member.ready;
        giveWaitItems(player, member);
        startCountdown(false);
        updateSidebar();
    }

    private boolean enough(boolean force) {
        return online(Side.RED) > 0 && online(Side.BLUE) > 0
                && (force || players().size() >= Math.max(2, arena.teamSize() * 2 - 1));
    }

    boolean startCountdown(boolean force) {
        if (state() != SessionState.WAITING || countdown >= 0 || !enough(force)
                || !force && members.values().stream().anyMatch(m -> !m.ready)) {
            return false;
        }
        forced = force;
        balanceTeams();
        countdown = countdownTicks;
        broadcast("&e战桥即将开局，先达到 " + winningPoints + " 分获胜。");
        for (Player p : online()) {
            p.getInventory().clear();
        }
        return true;
    }

    private void balanceTeams() {
        Side larger = size(Side.RED) >= size(Side.BLUE) ? Side.RED : Side.BLUE;
        for (Member member : List.copyOf(members.values()).reversed()) {
            if (size(larger) - size(larger.other()) <= 1) {
                return;
            }
            if (member.side == larger) {
                member.spawn = freeSpawn(larger.other());
                member.side = larger.other();
            }
        }
    }

    @Override
    protected void onStart() {
        matchEnds = tick + matchTicks;
        for (Player player : online()) {
            startPlayer(player, members.get(player.getUniqueId()));
            Chat.title(player, "&b&l战桥", "&7抵达对方球门得分", 2);
        }
        updateSidebar();
    }

    private void startPlayer(Player player, Member member) {
        clearPlayer(player);
        HubAPI.setGameState(player.getUniqueId(), WarBridgePlugin.KEY, GameState.PLAYING);
        resetAtSpawn(player, member, true);
    }

    private void step() {
        tick++;
        switch (state()) {
            case WAITING -> waitingTick();
            case RUNNING -> playingTick();
            case ENDING -> {
                if (tick >= closingAt) {
                    end(EndReason.ROUND_END);
                }
            }
            default -> { }
        }
        if (tick % 20 == 0 && isActive()) {
            updateSidebar();
        }
    }

    private void waitingTick() {
        if (countdown < 0) {
            return;
        }
        if (!enough(forced)) {
            countdown = -1;
            forced = false;
            for (Player player : online()) {
                var member = members.get(player.getUniqueId());
                member.ready = false;
                giveWaitItems(player, member);
            }
            broadcast("&e人数不足，已取消开局倒计时。");
        } else if (--countdown <= 0) {
            enterRunning();
        } else if (countdown % 20 == 0) {
            for (Player player : online()) {
                Chat.title(player, "&e" + countdown / 20, "&7即将开局", 1);
            }
        }
    }

    private void playingTick() {
        members.entrySet().removeIf(entry -> {
            Member member = entry.getValue();
            return member.expiry >= 0 && tick >= member.expiry;
        });
        if (members.isEmpty()) {
            end(EndReason.ABORT);
            return;
        }
        if (size(Side.RED) == 0 || size(Side.BLUE) == 0) {
            settle(size(Side.RED) == 0 ? Side.BLUE : Side.RED, "&7对手已离开。");
            return;
        }
        if (!suddenDeath && tick >= matchEnds) {
            int cmp = Integer.compare(points.get(Side.RED), points.get(Side.BLUE));
            if (cmp != 0) {
                settle(cmp > 0 ? Side.RED : Side.BLUE, "&7时间到。");
                return;
            }
            suddenDeath = true;
            broadcast("&c加时赛！下一分决定胜负。");
        }
        for (Player player : online()) {
            Member member = members.get(player.getUniqueId());
            if (member.respawnAt >= 0) {
                if (tick >= member.respawnAt) {
                    resetAtSpawn(player, member, true);
                    Chat.actionBar(player, "&a已在己方出生点复活");
                }
                continue;
            }
            if (member.nextArrow >= 0 && tick >= member.nextArrow) {
                member.nextArrow = -1;
                if (!player.getInventory().contains(Material.ARROW)) {
                    giveArrow(player, member);
                }
            }
            if (player.getWorld().equals(arena.world()) && player.getY() < arena.minY()) {
                die(player, member, credited(member), true);
            }
        }
    }

    private void settle(Side winner, String reason) {
        enterEnding();
        closingAt = tick + endingTicks;
        members.forEach((id, member) -> {
            plugin.increment(id, member.name, "matches");
            plugin.increment(id, member.name, member.side == winner ? "wins" : "losses");
        });
        plugin.saveStats();
        restoreMap();
        broadcast(winner.color + winner.label + "获胜！ &f" + scoreText() + " " + reason);
        for (Player player : online()) {
            player.setGameMode(GameMode.ADVENTURE);
            Chat.title(player, winner.color + winner.label + "获胜", scoreText(), 3);
        }
    }

    @Override
    protected boolean endWhenEmpty() {
        return state() == SessionState.WAITING;
    }

    @Override
    public boolean acceptsLateJoin(Player player) {
        return state() == SessionState.RUNNING && (members.containsKey(player.getUniqueId())
                || members.size() < arena.teamSize() * 2);
    }

    void depart(Player player) {
        Member member = members.remove(player.getUniqueId());
        if (member == null) {
            return;
        }
        cleanMember(player);
        leave(player);
        if (members.isEmpty() && !state().isClosed()) {
            end(EndReason.ABORT);
        } else if (isActive()) {
            updateSidebar();
        }
    }

    @Override
    protected void onPlayerQuit(Player player) {
        UUID id = player.getUniqueId();
        Member member = members.get(id);
        if (state() == SessionState.RUNNING && member != null) {
            member.expiry = tick + graceTicks;
            cleanMember(player);
            leave(player);
        } else {
            depart(player);
        }
    }

    private void cleanMember(Player player) {
        RoomContext.clearPlayer(player.getUniqueId());
        HubAPI.setTabNameColor(player.getUniqueId(), null);
        HubAPI.clearGame(player.getUniqueId());
    }

    @Override
    protected void onEnd(EndReason why) {
        plugin.closed(this);
        plugin.sidebar().hide(roomId());
        HubAPI.removeArena(WarBridgePlugin.KEY, roomId());
        restoreMap();
        for (var entry : members.entrySet()) {
            // 断线席位仅作保留，玩家重新上线后可能已经参加了另一场游戏。
            UUID id = entry.getKey();
            Player player = Bukkit.getPlayer(id);
            if (entry.getValue().expiry < 0 && player != null && PlayerSessions.sessionOf(id) == null) {
                cleanMember(player);
                HubAPI.teleportToLobby(player);
            }
        }
        members.clear();
    }

    private List<Player> online() {
        return players().stream().map(Bukkit::getPlayer).filter(java.util.Objects::nonNull)
                .filter(Player::isOnline).toList();
    }

    private void restoreMap() {
        for (BlockState original : placed.values()) {
            original.update(true, false);
        }
        placed.clear();
        arena.world().getEntitiesByClass(AbstractArrow.class).forEach(Entity::remove);
    }

    private void score(Player player, Member member) {
        if (member.lastGoal >= 0 && tick - member.lastGoal < GOAL_COOLDOWN_TICKS) {
            resetAtSpawn(player, member, false);
            return;
        }
        member.lastGoal = tick;
        points.merge(member.side, 1, Integer::sum);
        plugin.increment(player.getUniqueId(), member.name, "goals");
        plugin.saveStats();
        String message = colored(member.side) + " " + member.name + " &a进球！ &f" + scoreText();
        broadcast(message);
        if (points.get(member.side) >= winningPoints || suddenDeath) {
            settle(member.side, suddenDeath ? "&7加时绝杀。" : "");
            return;
        }
        restoreMap();
        for (Player p : online()) {
            resetAtSpawn(p, members.get(p.getUniqueId()), true);
            Chat.title(p, "&a&l进球！", message, 2);
            p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.8F, 1F);
        }
        updateSidebar();
    }

    private void goalAt(Player player, Location to) {
        if (!active(player)) {
            return;
        }
        Member member = members.get(player.getUniqueId());
        if (member.respawnAt >= 0) {
            return;
        }
        if (member.shieldAnchor != null && (!to.getWorld().equals(member.shieldAnchor.getWorld())
                || member.shieldAnchor.distanceSquared(to) > 0.49)) {
            member.shieldAnchor = null;
        }
        Side side = arena.portal(to);
        if (side == member.side) {
            resetAtSpawn(player, member, false);
        } else if (side != null) {
            score(player, member);
        }
    }

    @Override
    protected void onPlayerMove(PlayerMoveEvent event) {
        if (event.getTo() != null) {
            goalAt(event.getPlayer(), event.getTo());
        }
    }

    private void die(Player player, Member member, UUID killer, boolean voidDeath) {
        if (member.respawnAt >= 0) {
            return;
        }
        member.respawnAt = tick + 1;
        member.lastAttacker = null;
        plugin.increment(player.getUniqueId(), member.name, "deaths");
        Member opponent = members.get(killer);
        if (opponent != null && opponent.side != member.side && has(killer)) {
            plugin.increment(killer, opponent.name, "kills");
            broadcast(colored(opponent.side) + " " + opponent.name + (voidDeath ? " &7把 " : " &7击杀了 ")
                    + colored(member.side) + " " + member.name + (voidDeath ? " &7打下了虚空。" : "。"));
        } else {
            broadcast(colored(member.side) + " " + member.name + (voidDeath ? " &7掉进了虚空。" : " &7死亡了。"));
        }
        plugin.saveStats();
    }

    private UUID credited(Member member) {
        return tick - member.lastHit <= VOID_CREDIT_TICKS ? member.lastAttacker : null;
    }

    @Override
    protected boolean participatesInCombat(Player player) {
        Member member = members.get(player.getUniqueId());
        return member != null && member.respawnAt < 0 && member.expiry < 0;
    }

    @Override
    protected void onPlayerDeath(PlayerDeathEvent event) {
        Player player = event.getEntity();
        if (!active(player)) {
            return;
        }
        event.setCancelled(true);
        event.setReviveHealth(player.getMaxHealth());
        event.deathMessage(null);
        Member member = members.get(player.getUniqueId());
        Player killer = player.getKiller();
        die(player, member, killer == null ? null : killer.getUniqueId(), false);
    }

    @Override
    protected void onEntityDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player player) || !has(player.getUniqueId())) {
            return;
        }
        Member member = members.get(player.getUniqueId());
        if (state() != SessionState.RUNNING || member.respawnAt >= 0
                || member.shieldAnchor != null && tick < member.shieldUntil) {
            event.setCancelled(true);
            return;
        }
        if (event.getCause() == EntityDamageEvent.DamageCause.VOID) {
            event.setCancelled(true);
            die(player, member, credited(member), true);
            return;
        }
        if (event instanceof EntityDamageByEntityEvent by) {
            Player attacker = attackingPlayer(by.getDamager());
            if (attacker == null) {
                return;
            }
            UUID killer = attacker.getUniqueId();
            Member opponent = members.get(killer);
            if (opponent == null || opponent.side == member.side || !active(attacker) || opponent.respawnAt >= 0) {
                event.setCancelled(true);
                return;
            }
            // 本 tick 末可能直接落入虚空，在 MONITOR 的观察钩子里登记最终命中。
        }
    }

    private static Player attackingPlayer(Entity entity) {
        if (entity instanceof Player player) {
            return player;
        }
        return entity instanceof Projectile p && p.getShooter() instanceof Player player ? player : null;
    }

    @Override
    protected boolean protectsArenaBlocks() {
        return true;
    }

    @Override
    protected void onBlockPlace(BlockPlaceEvent event) {
        Member member = members.get(event.getPlayer().getUniqueId());
        Material material = event.getBlockPlaced().getType();
        if (!active(event.getPlayer()) || member.respawnAt >= 0 || !arena.buildable(event.getBlockPlaced())
                || material != member.side.blocks && !OTHER_BUILDING_BLOCKS.contains(material)) {
            event.setCancelled(true);
        }
    }

    @Override
    protected void onBlockBreak(BlockBreakEvent event) {
        Member member = members.get(event.getPlayer().getUniqueId());
        if (!active(event.getPlayer()) || member.respawnAt >= 0 || !placed.containsKey(event.getBlock())) {
            event.setCancelled(true);
        } else {
            event.setDropItems(false);
        }
    }

    @Override
    protected void onObservedAction(Player player, Event event) {
        if (event instanceof EntityDamageByEntityEvent hit && !hit.isCancelled()
                && hit.getEntity() instanceof Player victim && victim == player && active(victim)) {
            Player attacker = attackingPlayer(hit.getDamager());
            if (attacker != null && active(attacker)) {
                Member member = members.get(victim.getUniqueId());
                member.lastAttacker = attacker.getUniqueId();
                member.lastHit = tick;
            }
        }
        if (event instanceof BlockPlaceEvent place && !place.isCancelled() && active(player)) {
            placed.putIfAbsent(place.getBlock(), place.getBlockReplacedState());
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (active(player)) {
                    refillBlocks(player, members.get(player.getUniqueId()));
                }
            });
        }
    }

    @Override
    protected void onGameEvent(Event event) {
        switch (event) {
            case PlayerJoinEvent login -> {
                UUID id = login.getPlayer().getUniqueId();
                Member member = members.get(id);
                if (state() == SessionState.RUNNING && member != null && member.expiry >= 0 && member.expiry > tick) {
                    ownTask(Bukkit.getScheduler().runTaskLater(plugin, () -> {
                        Player p = login.getPlayer();
                        if (p.isOnline() && state() == SessionState.RUNNING && member.expiry > tick
                                && members.get(id) == member && PlayerSessions.sessionOf(id) == null
                                && !HubAPI.isSpectating(id) && add(p)) {
                            Chat.send(p, "&a已回到战桥对局。");
                        }
                    }, 4L));
                }
            }
            case PlayerPortalEvent portal -> {
                portal.setCancelled(true);
                if (active(portal.getPlayer())) {
                    ownTask(Bukkit.getScheduler().runTask(plugin, () -> goalAt(portal.getPlayer(), portal.getFrom())));
                }
            }
            case PlayerTeleportEvent teleport -> {
                if (teleport.getCause() == PlayerTeleportEvent.TeleportCause.END_PORTAL) {
                    teleport.setCancelled(true);
                }
            }
            case EntityShootBowEvent bow when bow.getEntity() instanceof Player shooter && active(shooter) -> {
                members.get(shooter.getUniqueId()).nextArrow = tick + arrowTicks;
                if (bow.getProjectile() instanceof AbstractArrow arrow) {
                    arrow.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
                }
            }
            case PlayerPickupArrowEvent arrow -> arrow.setCancelled(true);
            case EntityPickupItemEvent pickup -> pickup.setCancelled(true);
            case org.bukkit.event.inventory.InventoryClickEvent click when !isPlaying() -> click.setCancelled(true);
            case org.bukkit.event.inventory.InventoryDragEvent drag when !isPlaying() -> drag.setCancelled(true);
            case PlayerBucketEmptyEvent bucket -> bucket.setCancelled(true);
            case PlayerBucketFillEvent bucket -> bucket.setCancelled(true);
            case EntityExplodeEvent explosion -> explosion.blockList().clear();
            case BlockIgniteEvent ignite -> ignite.setCancelled(true);
            case BlockBurnEvent burn -> burn.setCancelled(true);
            case PlayerCommandPreprocessEvent command when active(command.getPlayer()) && !command.getPlayer().isOp() -> {
                String cmd = command.getMessage().split(" ", 2)[0].toLowerCase(Locale.ROOT);
                if (!java.util.Set.of("/hub", "/wb", "/warbridge").contains(cmd)) {
                    command.setCancelled(true);
                    Chat.send(command.getPlayer(), "&7战桥进行中可使用 /wb 和 /hub。");
                }
            }
            default -> { }
        }
    }

    private boolean isPlaying() {
        return state() == SessionState.RUNNING;
    }

    @Override
    protected void onPlayerInteract(PlayerInteractEvent event) {
        if (!event.getAction().isRightClick() || event.getHand() != EquipmentSlot.HAND || event.getItem() == null) {
            return;
        }
        Player player = event.getPlayer();
        Member member = members.get(player.getUniqueId());
        if (member == null) {
            return;
        }
        if (active(player) && event.getItem().getType() == Material.BOW && member.nextArrow > tick) {
            Chat.actionBar(player, "&7还有 " + ((member.nextArrow - tick + 19) / 20) + " 秒补充箭矢");
        }
        String action = event.getItem().getPersistentDataContainer().get(waitingKey, PersistentDataType.STRING);
        if (action == null) {
            return;
        }
        event.setCancelled(true);
        switch (action) {
            case "ready" -> toggleReady(player);
            case "team" -> chooseTeam(player, member.side.other());
            case "start" -> {
                if (player.hasPermission("warbridge.admin") && !startCountdown(true)) {
                    Chat.send(player, "&c红蓝双方都有人才能开始。");
                }
            }
            case "leave" -> HubAPI.teleportToLobby(player);
            default -> { }
        }
    }

    private void giveWaitItems(Player player, Member member) {
        var inventory = player.getInventory();
        inventory.setItem(0, tool(member.ready ? Material.GRAY_DYE : Material.LIME_DYE,
                member.ready ? "&a已准备 &7（右键取消）" : "&a准备 &7（右键）", "ready"));
        inventory.setItem(1, tool(member.side == Side.RED ? Material.RED_WOOL : Material.BLUE_WOOL,
                colored(member.side) + " &7（右键切换）", "team"));
        inventory.setItem(8, tool(Material.RED_BED, "&a返回大厅", "leave"));
        if (player.hasPermission("warbridge.admin")) {
            inventory.setItem(7, tool(Material.EMERALD, "&e快速开始", "start"));
        }
        HubAPI.setTabNameColor(player.getUniqueId(), member.side.color.substring(1));
    }

    private ItemStack tool(Material material, String name, String action) {
        ItemStack item = new ItemStack(material);
        item.editMeta(meta -> {
            meta.displayName(Chat.noItalic(Chat.color(name)));
            meta.getPersistentDataContainer().set(waitingKey, PersistentDataType.STRING, action);
        });
        return item;
    }

    private static void clearPlayer(Player player) {
        player.getInventory().clear();
        player.getInventory().setArmorContents(null);
        player.getInventory().setItemInOffHand(ItemStack.empty());
        player.setFireTicks(0);
        player.setFallDistance(0);
        player.setAbsorptionAmount(0);
        player.setVelocity(new Vector());
        player.getActivePotionEffects().forEach(effect -> player.removePotionEffect(effect.getType()));
        player.setHealth(player.getMaxHealth());
        player.setFoodLevel(20);
        player.setSaturation(20F);
    }

    private void resetAtSpawn(Player player, Member member, boolean replenish) {
        Location spawn = arena.sides().get(member.side).spawns().get(member.spawn);
        player.teleport(spawn);
        player.setVelocity(new Vector());
        player.setFallDistance(0);
        player.setFireTicks(0);
        member.shieldUntil = tick + shieldTicks;
        member.shieldAnchor = spawn.clone();
        if (!replenish) {
            return;
        }
        player.setGameMode(GameMode.SURVIVAL);
        clearPlayer(player);
        member.respawnAt = -1;
        member.lastAttacker = null;
        member.nextArrow = -1;
        int[] slots = member.slots;
        var inventory = player.getInventory();
        inventory.setItem(slots[0], sword.clone());
        inventory.setItem(slots[1], new ItemStack(Material.BOW));
        inventory.setItem(slots[2], new ItemStack(Material.GOLDEN_APPLE, 2));
        inventory.setItem(slots[3], new ItemStack(Material.DIAMOND_PICKAXE));
        giveArrow(player, member);
        refillBlocks(player, member);
        inventory.setHelmet(armor(Material.LEATHER_HELMET, member.side));
        inventory.setChestplate(armor(Material.LEATHER_CHESTPLATE, member.side));
        inventory.setLeggings(armor(Material.LEATHER_LEGGINGS, member.side));
        inventory.setBoots(armor(Material.LEATHER_BOOTS, member.side));
    }

    private void giveArrow(Player p, Member member) {
        var inventory = p.getInventory();
        ItemStack slot = inventory.getItem(member.slots[5]);
        if (slot == null || slot.isEmpty()) {
            inventory.setItem(member.slots[5], new ItemStack(Material.ARROW));
        } else {
            inventory.addItem(new ItemStack(Material.ARROW));
        }
    }

    private void refillBlocks(Player player, Member member) {
        var inventory = player.getInventory();
        for (int i : new int[]{4, 6, 7}) {
            ItemStack item = inventory.getItem(member.slots[i]);
            if (item == null || item.isEmpty() || item.getType() == member.side.blocks) {
                inventory.setItem(member.slots[i], new ItemStack(member.side.blocks, 64));
            }
        }
    }

    private static ItemStack armor(Material material, Side side) {
        ItemStack item = new ItemStack(material);
        item.editMeta(LeatherArmorMeta.class, meta -> meta.setColor(side.armor));
        return item;
    }

    private String scoreText() {
        return "&c" + points.get(Side.RED) + " &7– &9" + points.get(Side.BLUE);
    }

    private static String colored(Side side) {
        return side.color + side.label;
    }

    private void broadcast(String message) {
        for (Player p : online()) {
            Chat.send(p, message);
        }
        for (UUID id : HubAPI.spectatorsNear(players(), 160)) {
            if (Bukkit.getPlayer(id) instanceof Player p && p.getWorld().equals(arena.world())) {
                Chat.send(p, message);
            }
        }
    }

    private void updateSidebar() {
        RoomContext.pushRoom(roomId());
        try {
            HubAPI.setArena(WarBridgePlugin.KEY, roomId(), state() == SessionState.WAITING
                    ? GameState.WAITING : GameState.PLAYING, players().size(), scoreText());
        } finally {
            RoomContext.popRoom();
        }
        List<Player> online = online();
        if (online.isEmpty()) {
            if (members.isEmpty()) {
                plugin.sidebar().hide(roomId());
            }
            return;
        }
        String status = switch (state()) {
            case WAITING -> countdown < 0
                    ? "&7已准备 " + members.values().stream().filter(m -> m.ready).count() + "/" + players().size()
                    : "&e开局倒计时 " + ((countdown + 19) / 20) + " 秒";
            case RUNNING -> suddenDeath ? "&c加时赛" : "&7剩余 " + Math.max(0, (matchEnds - tick) / 20) + " 秒";
            default -> "&7结算中";
        };
        plugin.sidebar().update(roomId(), "&b&l战桥 " + format, players(), List.of(
                line(scoreText(), 4), line(status, 3),
                line("&c红队 " + online(Side.RED) + " &7| &9蓝队 " + online(Side.BLUE), 2)));
        refreshTeams(online.getFirst().getScoreboard(), online);
    }

    private static LiveSidebar.Line line(String text, int score) {
        return new LiveSidebar.Line(Chat.toLegacy(Chat.color(text)), score);
    }

    private void refreshTeams(Scoreboard board, List<Player> online) {
        for (Side side : Side.values()) {
            String key = "wb_" + side.name().toLowerCase(Locale.ROOT);
            var team = board.getTeam(key);
            if (team == null) {
                team = board.registerNewTeam(key);
                team.color(side == Side.RED ? NamedTextColor.RED : NamedTextColor.BLUE);
            }
            var desired = new java.util.HashSet<String>();
            for (Player p : online) {
                if (members.get(p.getUniqueId()).side == side) {
                    desired.add(p.getName());
                    HubAPI.setTabNameColor(p.getUniqueId(), side.color.substring(1));
                }
            }
            for (String name : team.getEntries()) {
                if (!desired.remove(name)) {
                    team.removeEntry(name);
                }
            }
            desired.forEach(team::addEntry);
        }
    }
}
