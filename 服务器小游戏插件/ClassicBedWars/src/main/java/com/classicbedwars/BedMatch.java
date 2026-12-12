package com.classicbedwars;

import com.hub.api.HubAPI;
import com.hub.diagnostics.Failures;
import com.hub.room.RoomContext;
import com.hub.room.RoomManager;
import com.hub.session.EndReason;
import com.hub.session.GameSession;
import com.hub.session.PlayerSessions;
import com.hub.session.SessionState;
import com.hub.util.Chat;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.Event;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import static com.classicbedwars.ClassicBedWarsPlugin.KEY;
import static com.classicbedwars.Gear.named;

/** 每个房间独立持有席位、商店、资源点、战场和时钟。只有本会话推进比赛状态。 */
final class BedMatch extends GameSession {
    final ClassicBedWarsPlugin plugin;
    final Arena arena;
    final List<Team> teams;
    final Gear gear;
    final Rules settings;
    private final Battlefield field;
    private final MatchDisplay display;
    private final Map<UUID, Fighter> seats = new LinkedHashMap<>();
    private final ArrayDeque<Runnable> deferred = new ArrayDeque<>();
    private int clock;
    private int startAt = -1;
    private int started;
    private int phase;
    private int finishAt;

    BedMatch(ClassicBedWarsPlugin plugin, RoomManager.Room room, Arena arena, Rules settings) {
        super(KEY, room.roomId, null, room.roomId);
        this.plugin = plugin;
        this.arena = arena;
        this.settings = settings;
        teams = arena.bases().stream().map(Team::new).toList();
        gear = new Gear();
        field = new Battlefield(this);
        display = new MatchDisplay(this, room.map());
        enterWaiting();
        ownTask(Bukkit.getScheduler().runTaskTimer(plugin, this::step, 1, 1));
        HubAPI.setArenaSpectator(KEY, roomId(), arena.spectator());
    }

    boolean waiting() { return state() == SessionState.WAITING; }
    boolean running() { return state() == SessionState.RUNNING; }
    int tick() { return clock; }
    int capacity() { return arena.teamSize() * teams.size(); }

    Fighter fighter(Player p) {
        return has(p.getUniqueId()) ? seats.get(p.getUniqueId()) : null;
    }

    @Override
    protected boolean participatesInCombat(Player p) {
        return fighting(p);
    }

    boolean fighting(Player p) {
        Fighter f = fighter(p);
        return running() && f != null && f.fighting() && p.getWorld() == arena.world();
    }

    List<Player> online() {
        return players().stream().map(Bukkit::getPlayer).filter(Objects::nonNull).filter(Player::isOnline).toList();
    }

    int size(Team team) {
        return (int) seats.values().stream().filter(f -> f.team == team && f.alive()).count();
    }

    private Team allocate(UUID id) {
        for (UUID member : plugin.squads.members(id)) {
            Fighter other = seats.get(member);
            if (other != null && other.alive() && size(other.team) < arena.teamSize()) {
                return other.team;
            }
        }
        return teams.stream().filter(t -> size(t) < arena.teamSize()).min(Comparator.comparingInt(this::size))
                .orElse(null);
    }

    boolean add(Player p) {
        UUID id = p.getUniqueId();
        if (has(id)) {
            return true;
        }
        boolean reconnect = acceptsLateJoin(p);
        Team team = waiting() ? allocate(id) : null;
        if (team == null && !reconnect || !join(p)) {
            return false;
        }
        RoomContext.bindPlayer(id, RoomManager.room(roomId()));
        if (reconnect) {
            Fighter f = seats.get(id);
            f.rejoinUntil = -1;
            HubAPI.setPlaying(id, KEY);
            if (f.respawnAt > clock) {
                watch(p);
            } else {
                spawn(p, f);
            }
            broadcast(f.title() + " &a已重连。");
        } else {
            Fighter f = new Fighter(p, team);
            seats.put(id, f);
            clean(p);
            p.setGameMode(GameMode.ADVENTURE);
            p.teleport(arena.waiting());
            HubAPI.setGame(id, KEY);
            giveWaiting(p, f);
            broadcast(f.title() + " &7加入了房间 &e(" + players().size() + "/" + capacity() + ")");
            countdown();
        }
        render();
        return true;
    }

    private void giveWaiting(Player p, Fighter f) {
        var inv = p.getInventory();
        inv.setItem(0, named(Material.PLAYER_HEAD, "&a我的战绩"));
        inv.setItem(1, named(f.team.side.wool, "&e选择队伍", "&7当前 " + f.team.side.title()));
        if (p.hasPermission("classicbedwars.admin")) {
            inv.setItem(4, named(Material.EMERALD, "&a立即开始"));
        }
        inv.setItem(8, named(Material.RED_BED, "&c返回主城"));
        Chat.actionBar(p, "&7已加入 " + f.team.side.title() + " &7· 右键羊毛选队");
    }

    void chooseByName(Player p, String value) {
        for (Team team : teams) {
            if (team.side.name().equalsIgnoreCase(value) || team.side.label.equals(value)
                    || team.side.label.equals(value + "队")) {
                choose(p, team);
                return;
            }
        }
        ShopMenu.teams(this, fighter(p), p);
    }

    void choose(Player p, Team choice) {
        Fighter f = fighter(p);
        if (!waiting() || f == null || choice == f.team || !teams.contains(choice)) {
            return;
        }
        if (size(choice) >= arena.teamSize()) {
            Chat.send(p, "&c该队已满。");
            return;
        }
        f.team = choice;
        giveWaiting(p, f);
        countdown();
        render();
    }

    private boolean enough() {
        return players().size() >= settings.minimum() && teams.stream().filter(t -> size(t) > 0).limit(2).count() == 2;
    }

    void startNow(CommandSender sender) {
        if (!waiting() || !enough()) {
            Chat.send(sender, "&c需要至少 " + settings.minimum() + " 名玩家分属两支队伍并在等待中。");
            return;
        }
        enterRunning();
    }

    private void countdown() {
        if (!enough()) {
            if (startAt >= 0) {
                broadcast("&c对阵人数不足，已取消开局倒计时。");
            }
            startAt = -1;
            return;
        }
        int length = settings.countdown(players().size(), capacity());
        if (startAt < 0 || clock + length * 20 < startAt) {
            startAt = clock + length * 20;
            broadcast("&e游戏将在 " + length + " 秒后开始！");
        }
    }

    @Override
    protected void onStart() {
        started = clock;
        for (Team team : teams) {
            team.prepare(size(team) > 0);
        }
        field.open();
        for (Player p : online()) {
            Fighter f = fighter(p);
            HubAPI.setPlaying(f.id, KEY);
            plugin.profiles.begin(f);
            spawn(p, f);
            Chat.title(p, f.team.side.title(), "&f保护你的床，摧毁敌方的床！", 3);
        }
        arena.removeCage();
        render();
    }

    private void spawn(Player p, Fighter f) {
        clean(p);
        p.setGameMode(GameMode.SURVIVAL);
        p.teleport(f.team.base.spawn());
        p.setVelocity(new Vector());
        f.lives++;
        f.respawnAt = -1;
        f.attacker = null;
        f.milkUntil = 0;
        f.protectedUntil = clock + settings.shield() * 20;
        gear.kit(p, f);
        applyHaste(p, f);
    }

    private static void clean(Player p) {
        p.closeInventory();
        p.setItemOnCursor(ItemStack.empty());
        p.getInventory().clear();
        p.getInventory().setArmorContents(null);
        p.getInventory().setItemInOffHand(ItemStack.empty());
        p.setNoDamageTicks(0);
        p.setFireTicks(0);
        p.setFallDistance(0);
        p.setVelocity(new Vector());
        p.getActivePotionEffects().forEach(effect -> p.removePotionEffect(effect.getType()));
        p.setAbsorptionAmount(0);
        p.setHealth(p.getMaxHealth());
        p.setFoodLevel(20);
        p.setSaturation(20F);
        p.setLevel(0);
        p.setExp(0);
    }

    private void watch(Player p) {
        clean(p);
        p.setGameMode(GameMode.SPECTATOR);
        p.teleport(arena.spectator());
    }

    void later(Runnable action) {
        deferred.addLast(action);
    }

    private void step() {
        try {
            clock++;
            for (int i = deferred.size(); i > 0 && isActive(); i--) {
                deferred.removeFirst().run();
            }
            if (waiting()) {
                waitTick();
            } else if (running()) {
                playTick();
            } else if (state() == SessionState.ENDING && clock >= finishAt) {
                end(EndReason.ROUND_END);
            }
            if (isActive() && clock % 20 == 0) {
                render();
            }
        } catch (RuntimeException ex) {
            Failures.recordAndWarn("ClassicBedWars.时钟/" + roomId(), ex);
            end(EndReason.ERROR);
        }
    }

    private void waitTick() {
        if (startAt >= 0 && clock >= startAt) {
            if (enough()) {
                enterRunning();
            } else {
                countdown();
            }
            return;
        }
        int ticks = startAt - clock;
        for (Player p : online()) {
            if (p.getY() < arena.min().getY() - 3) {
                p.teleport(arena.waiting());
                p.setFallDistance(0);
            }
            if (startAt >= 0 && ticks % 20 == 0) {
                int seconds = ticks / 20;
                p.setLevel(seconds);
                if (seconds <= 5 || seconds % 10 == 0) {
                    Chat.title(p, "&e" + seconds, "&7即将开局", 1);
                    p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_HAT, 1F, 1F);
                }
            } else if (startAt < 0 && p.getLevel() > 0) {
                p.setLevel(0);
            }
        }
    }

    private void playTick() {
        int elapsed = clock - started;
        if (elapsed % 20 == 0) {
            int seconds = elapsed / 20;
            Rules.Phase next = Rules.Phase.values()[phase];
            if (seconds >= settings.time(next)) {
                broadcast("&e" + next.label + "！");
                phase++;
                switch (next) {
                    case BEDS -> teams.forEach(this::breakBed);
                    case DRAGONS -> field.dragons();
                    case FINISH -> settle(null);
                    default -> field.promote(next);
                }
                if (!running()) {
                    return;
                }
            }
            field.produce();
        }
        for (Fighter f : seats.values()) {
            if (!f.alive()) {
                continue;
            }
            if (f.rejoinUntil >= 0) {
                if (clock >= f.rejoinUntil) {
                    eliminate(f);
                    broadcast(f.title() + " &7重连超时。");
                }
                continue;
            }
            Player p = Bukkit.getPlayer(f.id);
            if (p == null || !p.isOnline()) {
                continue;
            }
            if (f.respawnAt >= 0) {
                int remaining = f.respawnAt - clock;
                if (remaining <= 0) {
                    spawn(p, f);
                    Chat.title(p, "&a已重生", "&f保护你的床！", 1);
                } else if (remaining % 20 == 0) {
                    Chat.title(p, "&c你死了！", "&e将在 " + remaining / 20 + " 秒后重生", 1);
                }
                continue;
            }
            if (p.getWorld() != arena.world()) {
                HubAPI.teleportToLobby(p);
                if (!running()) {
                    return;
                }
                continue;
            }
            if (p.getY() < -1) {
                die(p, f, false);
                continue;
            }
            if (elapsed % 5 == 0) {
                field.effects(p, f);
            }
            if (elapsed % 1200 == 0) {
                plugin.profiles.experience(f, 10 + 5 * Math.max(0, size(f.team) - 1));
            }
        }
        field.tick();
        checkWinner();
    }

    private void checkWinner() {
        if (!running()) {
            return;
        }
        List<Team> survivors = teams.stream().filter(t -> size(t) > 0).toList();
        if (survivors.isEmpty()) {
            if (players().isEmpty()) {
                end(EndReason.ABORT);
            } else {
                settle(null);
            }
        } else if (survivors.size() == 1) {
            Team winner = survivors.getFirst();
            if (seats.values().stream().anyMatch(f -> f.team == winner && f.alive() && f.online())) {
                settle(winner);
            }
        }
    }

    private void settle(Team winner) {
        enterEnding();
        finishAt = clock + settings.ending() * 20;
        String result = winner == null ? "&e平局" : winner.side.title() + " &a获胜";
        broadcast("&6&l传统起床战争 &f· " + result);
        for (Fighter f : seats.values()) {
            if (!f.recorded && winner != null) {
                boolean won = winner == f.team && !f.left;
                plugin.profiles.increment(f, won ? "wins" : "losses", won ? 100 : 0);
                f.recorded = true;
            }
        }
        seats.values().stream().sorted(Comparator.comparingInt((Fighter f) -> f.kills + f.finals).reversed())
                .limit(3).forEach(f -> broadcast(f.title() + " &7击杀 &f" + f.kills + " &7最终击杀 &f" + f.finals
                        + " &7拆床 &f" + f.beds));
        for (Player p : online()) {
            Fighter f = fighter(p);
            if (f.hidden) {
                field.reveal(p, f);
            }
            watch(p);
            Chat.title(p, winner == null ? result : f.team == winner ? "&6&l胜利！" : "&c游戏结束", result, 5);
            Chat.send(p, "&7使用 /hub 返回主城。");
        }
        plugin.profiles.save();
        render();
        if (players().isEmpty()) {
            end(EndReason.ROUND_END);
        }
    }

    @Override
    public boolean acceptsLateJoin(Player p) {
        Fighter f = seats.get(p.getUniqueId());
        return running() && f != null && f.alive() && f.rejoinUntil > clock && f.team.canRespawn();
    }

    @Override
    protected boolean endWhenEmpty() {
        return waiting();
    }

    @Override
    protected void onPlayerQuit(Player p) {
        depart(p, true);
    }

    void depart(Player p, boolean disconnect) {
        Fighter f = fighter(p);
        if (f == null) {
            return;
        }
        if (waiting()) {
            seats.remove(f.id);
        } else if (running() && f.alive()) {
            boolean reserve = disconnect && f.team.canRespawn();
            if (f.fighting()) {
                die(p, f, true);
            }
            if (reserve) {
                f.rejoinUntil = clock + settings.rejoin() * 20;
                broadcast(f.title() + " &7断线，保留重连资格。");
            } else {
                eliminate(f);
                f.left = true;
            }
        } else {
            f.left = true;
        }
        disconnectPlayer(p);
        leave(p);
        if (waiting()) {
            countdown();
        } else if (running()) {
            // 回城处理尚未把玩家传出房间，等本 tick 结束再判胜/删房。
            later(this::checkWinner);
        } else if (state() == SessionState.ENDING && players().isEmpty()) {
            finishAt = clock + 1;
        }
        if (isActive()) {
            render();
        }
    }

    private void disconnectPlayer(Player p) {
        HubAPI.setTabNameColor(p.getUniqueId(), null);
        HubAPI.clearGame(p.getUniqueId());
        RoomContext.clearPlayer(p.getUniqueId());
        p.setLevel(0);
        p.setExp(0);
    }

    @Override
    protected void onEnd(EndReason why) {
        plugin.closed(this);
        deferred.clear();
        plugin.sidebar.hide(roomId());
        HubAPI.removeArena(KEY, roomId());
        field.close();
        for (Fighter f : seats.values()) {
            Player p = Bukkit.getPlayer(f.id);
            if (f.online() && p != null && PlayerSessions.sessionOf(f.id) == null) {
                disconnectPlayer(p);
                HubAPI.teleportToLobby(p);
            }
        }
        seats.clear();
        plugin.profiles.save();
    }

    private void breakBed(Team team) {
        if (!team.canRespawn()) {
            return;
        }
        team.destroyBed();
        for (Fighter f : seats.values()) {
            if (f.team != team || !f.alive()) {
                continue;
            }
            if (f.rejoinUntil >= 0) {
                eliminate(f);
            } else if (Bukkit.getPlayer(f.id) instanceof Player p) {
                Chat.title(p, "&c&l你的床已被摧毁！", "&f你将无法再次重生。", 3);
                p.playSound(p.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, 1F, 1F);
            }
        }
    }

    private void eliminate(Fighter f) {
        if (f.eliminated) {
            return;
        }
        f.eliminated = true;
        f.respawnAt = -1;
        for (ItemStack item : f.vault.getContents()) {
            if (item != null && !item.isEmpty()) {
                arena.world().dropItemNaturally(f.team.base.drops(), item.clone());
            }
        }
        f.vault.clear();
        if (size(f.team) == 0) {
            f.team.destroyBed();
            broadcast(f.team.side.title() + " &c已被淘汰！");
        }
    }

    private void die(Player p, Fighter f, boolean leaving) {
        if (!running() || !f.fighting()) {
            return;
        }
        boolean last = !f.team.canRespawn();
        if (f.hidden) {
            field.reveal(p, f);
        }
        field.forgetLife(f);
        Fighter killer = f.attacker != null && clock - f.lastHit <= 300 ? seats.get(f.attacker) : null;
        if (killer != null) {
            if (last) {
                killer.finals++;
                plugin.profiles.increment(killer, "final-kills", 15);
            } else {
                killer.kills++;
                plugin.profiles.increment(killer, "kills", 10);
            }
        }
        plugin.profiles.increment(f, last ? "final-deaths" : "deaths", 0);
        broadcast(f.title() + (killer == null ? " &7死亡" : " &7被 " + killer.title() + " &7击杀")
                + (last ? " &b&l最终击杀！" : "。"));
        p.closeInventory();
        Player receiver = !leaving && killer != null && killer.fighting() ? Bukkit.getPlayer(killer.id) : null;
        Location where = p.getLocation();
        for (ItemStack item : p.getInventory().getStorageContents()) {
            if (item == null || !Product.Currency.resource(item.getType())) {
                continue;
            }
            if (receiver != null && fighting(receiver)) {
                receiver.getInventory().addItem(item.clone()).values().forEach(left ->
                        arena.world().dropItemNaturally(receiver.getLocation(), left));
            } else if (where.getWorld() == arena.world() && where.getY() >= 0) {
                arena.world().dropItemNaturally(where, item.clone());
            }
        }
        f.downgrade();
        if (last) {
            eliminate(f);
        } else {
            f.respawnAt = clock + settings.respawn() * 20;
        }
        if (!leaving) {
            watch(p);
            Chat.title(p, last ? "&c最终死亡" : "&c你死了！",
                    last ? "&7你已被淘汰，使用 /hub 回城" : "&e将在 " + settings.respawn() + " 秒后重生", 2);
        } else {
            p.getInventory().clear();
        }
    }

    @Override
    protected void onPlayerDeath(PlayerDeathEvent event) {
        Player victim = event.getEntity();
        Fighter f = fighter(victim);
        if (f == null) {
            return;
        }
        event.setCancelled(true);
        event.setReviveHealth(victim.getMaxHealth());
        event.deathMessage(null);
        event.getDrops().clear();
        die(victim, f, false);
    }

    @Override
    protected void onEntityDamage(EntityDamageEvent event) {
        if (event.isCancelled()) {
            return;
        }
        if (!(event.getEntity() instanceof Player victim)) {
            field.damageEntity(event);
            return;
        }
        Fighter f = fighter(victim);
        if (f == null || !fighting(victim)) {
            event.setCancelled(true);
            return;
        }
        if (event.getCause() == EntityDamageEvent.DamageCause.VOID) {
            event.setCancelled(true);
            die(victim, f, false);
            return;
        }
        if (clock < f.protectedUntil) {
            event.setCancelled(true);
            return;
        }
        if (event instanceof EntityDamageByEntityEvent hit) {
            Entity source = hit.getDamager();
            Fighter attacker = field.owner(source);
            if (field.explosiveDamage(hit, attacker, f)) {
                return;
            }
            if (source instanceof org.bukkit.entity.EnderPearl && attacker == f) {
                return; // 自己的珍珠落地伤害不属于友伤。
            }
            if (attacker == null || attacker.team == f.team || source instanceof Player && !attacker.fighting()) {
                event.setCancelled(true);
            }
        }
    }

    @Override
    protected boolean ownsInteraction(Entity entity) {
        return field.isShop(entity);
    }

    @Override
    protected boolean ownsProjectile(Projectile projectile) {
        return field.knows(projectile);
    }

    @Override protected boolean protectsArenaBlocks() { return true; }
    @Override protected boolean protectsArenaInteractions() { return true; }

    @Override
    protected void onBlockBreak(BlockBreakEvent event) {
        Player p = event.getPlayer();
        if (!fighting(p)) {
            event.setCancelled(true);
            return;
        }
        Fighter f = fighter(p);
        for (Team team : teams) {
            if (!team.bed.contains(event.getBlock())) {
                continue;
            }
            event.setCancelled(true);
            if (team == f.team) {
                Chat.send(p, "&c不能拆除自己的床！");
                return;
            }
            breakBed(team);
            f.beds++;
            plugin.profiles.increment(f, "beds-destroyed", 15);
            broadcast("&c&l床被摧毁！ " + team.side.title() + " &7的床被 " + f.title() + " &7摧毁。");
            p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1F, 1F);
            render();
            return;
        }
        field.breakBlock(event);
    }

    @Override
    protected void onBlockPlace(BlockPlaceEvent event) {
        if (!fighting(event.getPlayer())) {
            event.setCancelled(true);
            return;
        }
        field.place(event, fighter(event.getPlayer()));
    }

    @Override
    protected void onObservedAction(Player p, Event event) {
        if (!running() || !has(p.getUniqueId())) {
            return;
        }
        if (event instanceof EntityDamageByEntityEvent hit && !hit.isCancelled() && hit.getEntity() == p) {
            Fighter f = fighter(p);
            Fighter source = field.owner(hit.getDamager());
            if (f.fighting() && source != null && source.team != f.team) {
                f.attacker = source.id;
                f.lastHit = clock;
                if (hit.getDamager() instanceof Player) {
                    source.protectedUntil = clock;
                }
                if (f.hidden) {
                    field.reveal(p, f);
                }
            }
        } else if (event instanceof BlockPlaceEvent placed && !placed.isCancelled()) {
            field.placed(placed, fighter(p));
        } else if (event instanceof BlockBreakEvent broken && !broken.isCancelled()) {
            field.broken(broken.getBlock());
        }
    }

    @Override
    protected void onPlayerInteract(PlayerInteractEvent event) {
        Player p = event.getPlayer();
        Fighter f = fighter(p);
        if (f == null || event.getHand() == EquipmentSlot.OFF_HAND
                && (!fighting(p) || combatRule() != com.hub.api.CombatRule.DEFAULT)) {
            event.setCancelled(true);
            return;
        }
        if (fighting(p)) {
            field.interact(event, f);
            return;
        }
        event.setCancelled(true);
        if (!waiting() || !event.getAction().isRightClick() || event.getItem() == null) {
            return;
        }
        Material held = event.getItem().getType();
        if (held == Material.PLAYER_HEAD) {
            plugin.profiles.show(p, p.getName());
        } else if (held == f.team.side.wool) {
            ShopMenu.teams(this, f, p);
        } else if (held == Material.EMERALD && p.hasPermission("classicbedwars.admin")) {
            startNow(p);
        } else if (held == Material.RED_BED) {
            HubAPI.teleportToLobby(p);
        }
    }

    @Override
    protected void onPlayerDropItem(PlayerDropItemEvent event) {
        Player p = event.getPlayer();
        ItemStack item = event.getItemDrop().getItemStack();
        if (!fighting(p) || Gear.bound(item)) {
            event.setCancelled(true);
        } else if (Gear.swordType(item.getType())) {
            field.refreshLater(p);
        }
    }

    @Override
    protected void onGameEvent(Event event) {
        if (event instanceof AsyncChatEvent chat) {
            if (!chat.isCancelled()) {
                chat.setCancelled(true);
                Player p = chat.getPlayer();
                Component text = chat.message();
                // 聊天事件可能来自异步线程，读席位和发送消息都必须在服务端线程上做。
                Bukkit.getScheduler().runTask(plugin, () -> chat(p, text, false));
            }
        } else if (event instanceof PlayerJoinEvent joined) {
            Player p = joined.getPlayer();
            if (acceptsLateJoin(p)) {
                // 此事件走 MONITOR，排在主城首次回城任务后面，避免复用计时器抢在它之前执行。
                ownTask(Bukkit.getScheduler().runTask(plugin, () -> {
                    UUID id = p.getUniqueId();
                    if (p.isOnline() && acceptsLateJoin(p) && PlayerSessions.sessionOf(id) == null
                            && !HubAPI.isSpectating(id) && RoomContext.roomOfPlayer(id) == null) {
                        p.performCommand("hub join " + roomId());
                    }
                }));
            }
        } else {
            field.handle(event);
        }
    }

    private void applyHaste(Player p, Fighter f) {
        int level = f.team.level(Team.Upgrade.HASTE);
        if (level > 0) {
            p.addPotionEffect(new PotionEffect(PotionEffectType.HASTE, PotionEffect.INFINITE_DURATION,
                    level - 1, true, false));
        }
    }

    void upgraded(Team t, Team.Upgrade upgrade) {
        for (Player p : online()) {
            Fighter f = fighter(p);
            if (f.team == t && f.fighting()) {
                switch (upgrade) {
                    case SHARPNESS -> gear.refreshSwords(p, f);
                    case PROTECTION -> gear.armor(p, f);
                    case HASTE -> applyHaste(p, f);
                    default -> { }
                }
            }
        }
    }

    boolean nearShop(Player player) {
        return field.nearShop(player);
    }

    void tell(Team team, String text) {
        for (Player p : online()) {
            if (fighter(p).team == team) {
                Chat.send(p, text);
            }
        }
    }

    void broadcast(String text) {
        for (Player p : arena.world().getPlayers()) {
            if (has(p.getUniqueId()) || HubAPI.isSpectating(p.getUniqueId())) {
                Chat.send(p, text);
            }
        }
    }

    void shout(Player p, String text) {
        Fighter f = fighter(p);
        if (text.isBlank() || !running() || f == null || !f.alive()) {
            Chat.send(p, "&7对局中使用 /shout 消息 给全场发言。");
        } else if (clock < f.shoutAt) {
            Chat.send(p, "&c还要等 " + ((f.shoutAt - clock + 19) / 20) + " 秒才能再次喊话。");
        } else {
            f.shoutAt = clock + 20 * settings.shoutCooldown();
            chat(p, Component.text(text), true);
        }
    }

    private void chat(Player p, Component text, boolean shout) {
        Fighter sender = fighter(p);
        if (!isActive() || sender == null || !p.isOnline()) {
            return;
        }
        boolean dead = running() && sender.eliminated;
        boolean team = running() && !dead && !shout && arena.teamSize() > 1;
        String prefix = dead ? "&7[观战] " : team ? "&a[队伍] " : shout ? "&6[喊话] " : "";
        Component message = Chat.color(prefix + sender.title() + " &f» ").append(text);
        for (Player recipient : arena.world().getPlayers()) {
            Fighter f = fighter(recipient);
            if (f == null ? HubAPI.isSpectating(recipient.getUniqueId()) && !team
                    : (!team || f.team == sender.team) && (!dead || f.eliminated)) {
                recipient.sendMessage(message);
            }
        }
    }

    private void render() {
        String status = switch (state()) {
            case WAITING -> startAt < 0 ? "&7等待两支队伍" : "&e开始倒计时 " + ((startAt - clock + 19) / 20) + " 秒";
            case RUNNING -> {
                var next = Rules.Phase.values()[phase];
                int s = settings.time(next) - (clock - started) / 20;
                yield "&e" + next.label + " &f" + s / 60 + ":" + (s % 60 < 10 ? "0" : "") + s % 60;
            }
            default -> "&7返回主城 " + Math.max(0, (finishAt - clock + 19) / 20) + " 秒";
        };
        display.render(status);
    }
}
