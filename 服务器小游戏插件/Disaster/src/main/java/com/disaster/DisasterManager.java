package com.disaster;

import com.disaster.disaster.ActiveDisaster;
import com.disaster.disaster.DisasterScheduler;
import com.disaster.loot.LootService;
import com.disaster.modifier.GameModifier;
import com.disaster.modifier.ModifierRegistry;
import com.disaster.util.GameItems;
import com.disaster.vote.VoteGui;
import com.hub.diagnostics.Failures;
import com.hub.room.GameMap;
import com.hub.room.GameMaps;
import com.hub.room.RoomContext;
import com.hub.room.RoomCreateMetrics;
import com.hub.room.RoomManager;
import com.hub.room.RoomManager.Room;
import com.hub.session.EndReason;
import com.hub.session.GameSession;
import com.hub.session.PlayerSessions;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.InvalidConfigurationException;
import com.disaster.util.ArenaBorder;
import com.disaster.util.ChatFrame;
import com.disaster.vote.VoteOption;
import com.disaster.vote.VoteSession;
import com.hub.api.ArcadeBridge;
import com.hub.api.GameState;
import com.hub.api.HubAPI;
import com.hub.data.PlayerStats;
import com.hub.util.Chat;
import com.hub.util.LiveSidebar;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 末日降临的全局管理器：场地、对局、结算、统计、主城联动。 */
public final class DisasterManager {

    public static final String GAME = "末日降临";
    public static final String NAMESPACE = "disaster";

    private final DisasterPlugin plugin;
    private final Map<String, DisasterArena> arenas = new LinkedHashMap<>();
    private final Map<UUID, Object> pending = new LinkedHashMap<>();
    private final LiveSidebar sidebar;
    private final YamlConfiguration data;
    private DisasterMessages messages;
    private YamlConfiguration definitions;
    private YamlConfiguration disasters;

    DisasterManager(DisasterPlugin plugin) {
        this.plugin = plugin;
        this.sidebar = new LiveSidebar(plugin);
        this.data = PlayerStats.load(NAMESPACE, new File(plugin.getDataFolder(), "data.yml"));
    }

    void load() {
        var next = new YamlConfiguration();
        var rules = new YamlConfiguration();
        try {
            next.load(new File(plugin.getDataFolder(), "arenas.yml"));
            rules.load(new File(plugin.getDataFolder(), "disasters.yml"));
        } catch (IOException | InvalidConfigurationException ex) {
            Failures.recordAndWarn("Disaster.load", ex);
            throw new IllegalStateException("读取末日降临配置失败", ex);
        }
        if (!next.isConfigurationSection("arenas") || !rules.isConfigurationSection("disasters")) {
            throw new IllegalArgumentException("缺少 arenas 或 disasters 配置段");
        }
        plugin.reloadConfig();
        definitions = next;
        disasters = rules;
        messages = new DisasterMessages(rules);
    }

    boolean busy() {
        return !arenas.isEmpty() || !pending.isEmpty();
    }

    void shutdown() {
        pending.clear();
        for (DisasterArena arena : List.copyOf(arenas.values())) {
            arena.session().end(EndReason.ADMIN_STOP);
        }
        sidebar.dispose();
    }

    public DisasterArena arena(String roomId) {
        return arenas.get(roomId);
    }

    public DisasterArena arenaOf(Player player) {
        if (PlayerSessions.sessionOf(player.getUniqueId()) instanceof DisasterSession session) {
            return session.arena();
        }
        // 退出回调发生在框架摘除归属之后。
        DisasterArena arena = arena(RoomContext.roomIdOfPlayer(player.getUniqueId()));
        return arena != null && arena.isInGame(player.getUniqueId()) ? arena : null;
    }

    DisasterArena arenaAt(Location loc) {
        if (loc == null || loc.getWorld() == null) return null;
        Room room = RoomManager.room(loc.getWorld().getName());
        DisasterArena arena = room == null ? null : arena(room.roomId);
        return arena != null && arena.isInside(loc) ? arena : null;
    }

    DisasterPlugin plugin() {
        return plugin;
    }

    public int getWins(UUID id) {
        return data == null ? 0 : data.getInt("wins." + id, 0);
    }

    public int getGames(UUID id) {
        return data == null ? 0 : data.getInt("games." + id, 0);
    }

    public int getKills(UUID id) {
        return data == null ? 0 : data.getInt("kills." + id, 0);
    }

    public int getDeaths(UUID id) {
        return data == null ? 0 : data.getInt("deaths." + id, 0);
    }

    public int getBestSurvival(UUID id) {
        return data == null ? 0 : data.getInt("survival." + id, 0);
    }

    public void resetStats(UUID id) {
        if (data == null) {
            return;
        }
        for (String key : List.of("wins", "games", "kills", "deaths", "survival")) {
            data.set(key + "." + id, null);
        }
        saveData();
    }

    // ---------- 加入 / 离开 ----------

    List<String> mapNames() {
        return GameMaps.mapNames(NAMESPACE).stream().filter(name -> {
            GameMap map = GameMaps.get(NAMESPACE, name);
            return map.worlds().stream().flatMap(world -> world.regions().stream())
                    .anyMatch(r -> NAMESPACE.equals(r.gameOr(map.game()))
                            && !definitions.getStringList("arenas." + r.name() + ".spawns").isEmpty());
        }).toList();
    }

    List<Room> rooms() {
        return RoomManager.rooms().stream().filter(r -> NAMESPACE.equals(r.game()) && r.acceptingPlayers()).toList();
    }

    private boolean canJoin(Room room) {
        DisasterArena arena = arenas.get(room.roomId);
        return arena == null ? mapNames().contains(room.map()) : arena.isOpenForJoin() && !arena.isFull();
    }

    boolean join(Player player, String target, boolean create) {
        UUID id = player.getUniqueId();
        if (PlayerSessions.sessionOf(id) != null || pending.containsKey(id)) {
            Chat.send(player, "&e你已在对局中或正在创建房间，请先退出。");
            return false;
        }
        String context = RoomContext.currentRoomId();
        if (context != null) {
            return enter(player, RoomManager.room(context));
        }
        if (!create) {
            if (target != null && RoomManager.room(target) != null) {
                return enter(player, RoomManager.room(target));
            }
            Room candidate = rooms().stream().filter(r -> target == null || target.equals(r.map()))
                    .filter(this::canJoin)
                    .max(Comparator.comparingInt(r -> arena(r.roomId) == null ? 0 : arena(r.roomId).getPlayers().size()))
                    .orElse(null);
            if (candidate != null) return enter(player, candidate);
        }
        List<String> options = mapNames();
        if (options.isEmpty() || target != null && !target.equalsIgnoreCase("random") && !options.contains(target)) {
            Chat.send(player, "&c没有可用的末日降临地图，请检查地图登记与出生点。");
            return false;
        }
        String name = target == null || target.equalsIgnoreCase("random")
                ? options.get(java.util.concurrent.ThreadLocalRandom.current().nextInt(options.size())) : target;
        GameMap map = GameMaps.get(NAMESPACE, name);
        Object request = new Object();
        pending.put(id, request);
        Chat.send(player, "&7正在为你创建末日降临房间 &e" + name + "&7…");
        RoomManager.createForMapAsync(map, null, "game:" + NAMESPACE, (room, error) -> {
            boolean valid = pending.remove(id, request) && plugin.isEnabled() && player.isOnline()
                    && PlayerSessions.sessionOf(id) == null;
            if (room == null) {
                if (valid) Chat.send(player, "&c建房失败，请查看 /hub doctor。" + (error == null ? "" : error));
                return;
            }
            if (valid && RoomManager.room(room.roomId) == room && enter(player, room)) return;
            if (room.acceptingPlayers() && RoomManager.room(room.roomId) == room
                    && room.playerCount() == 0 && !arenas.containsKey(room.roomId)
                    && GameSession.activeSessions().stream().noneMatch(s -> room.roomId.equals(s.roomId()))) {
                RoomManager.deleteOwnedBy(room.roomId, NAMESPACE);
            }
        });
        return true;
    }

    private boolean enter(Player player, Room room) {
        if (room == null || !room.acceptingPlayers() || !NAMESPACE.equals(room.game())) {
            Chat.send(player, "&c找不到可加入的末日降临房间。");
            return false;
        }
        long begin = System.nanoTime();
        DisasterArena arena = arenas.get(room.roomId);
        boolean first = arena == null;
        if (first) {
            var slots = room.arenasOf(NAMESPACE);
            if (slots.size() != 1 || slots.getFirst().plan() == null) {
                Chat.send(player, "&c每张末日降临地图需要登记一个比赛区域。");
                return false;
            }
            var slot = slots.getFirst();
            ConfigurationSection sec = definitions.getConfigurationSection("arenas." + slot.arenaName());
            if (sec == null) {
                Chat.send(player, "&c未配置场地 " + slot.arenaName() + " 的出生点。");
                return false;
            }
            try {
                arena = new DisasterArena(plugin, room, slot, sec, disasters);
                DisasterSession.configureWorld(arena);
            } catch (RuntimeException ex) {
                Failures.recordAndWarn("Disaster.arena/" + slot.arenaName(), ex);
                Chat.send(player, "&c场地配置错误，" + ex.getMessage());
                return false;
            }
            new DisasterSession(this, arena);
            arenas.put(room.roomId, arena);
        }
        if (!arena.isOpenForJoin() || arena.isFull()) {
            Chat.send(player, "&c房间已满或对局已经开始。");
            return false;
        }
        var session = arena.session();
        if (!session.join(player)) {
            if (first) session.end(EndReason.ABORT);
            return false;
        }
        long startTeleport = System.nanoTime();
        boolean arrived;
        try {
            arrived = player.teleport(arena.getLobby());
        } catch (RuntimeException ex) {
            Failures.recordAndWarn("Disaster.enter/" + room.roomId, ex);
            arrived = false;
        }
        if (!arrived) {
            session.leave(player);
            if (first) session.end(EndReason.ABORT);
            Chat.send(player, "&c无法传送到等待点。");
            return false;
        }
        if (first) RoomCreateMetrics.recordFirstJoin(room.roomId, System.nanoTime() - startTeleport,
                startTeleport - begin, false);
        UUID id = player.getUniqueId();
        RoomContext.bindPlayer(id, room);
        session.remember(player);
        arena.getPlayers().add(id);
        if (arena.getVote() == null && isVotingEnabled()) {
            arena.setVote(new VoteSession(plugin, arena));
        }
        player.getInventory().clear();
        player.setGameMode(GameMode.ADVENTURE);
        player.setFlying(false);
        player.setAllowFlight(false);
        player.setCollidable(false);
        player.setInvulnerable(false);
        player.setFireTicks(0);
        player.setFallDistance(0);
        player.setFoodLevel(20);
        clearEffects(player);
        player.setHealth(player.getMaxHealth());
        if (arena.getWorld().equals(player.getWorld())) ArenaBorder.apply(player, arena);
        HubAPI.setGame(id, GAME);
        HubAPI.announceJoin(GAME, player.getName(), room.roomId);
        giveWaitItems(arena, player);
        session.waiting().update();
        reportArena(arena);
        Chat.send(player, "&a你加入了 &e" + arena.getDisplayName() + "&a，等待开始…");
        return true;
    }

    private void giveWaitItems(DisasterArena arena, Player player) {
        GameItems.giveLeaveBed(player);
        if (isVotingEnabled()) GameItems.giveVoteItem(player);
        arena.session().waiting().giveReadyItem(player);
        if (canStart(player, arena)) GameItems.giveStartPaper(player);
    }

    private boolean isVotingEnabled() {
        return plugin.getConfig().getBoolean("voting.enabled", true);
    }

    static boolean canStart(CommandSender sender, DisasterArena arena) {
        return sender.hasPermission("disaster.admin")
                || sender instanceof Player player && arena.isHost(player.getUniqueId());
    }

    public boolean leave(Player player, boolean silent) {
        UUID id = player.getUniqueId();
        if (pending.remove(id) != null) {
            if (!silent) Chat.send(player, "&7已取消建房。");
            return true;
        }
        DisasterArena arena = arenaOf(player);
        if (arena == null) return false;
        leave(arena, player, silent);
        return true;
    }

    void leave(DisasterArena arena, Player player, boolean silent) {
        UUID id = player.getUniqueId();
        if (!arena.isInGame(id)) return;
        DisasterSession session = arena.session();
        boolean host = arena.isHost(id);
        session.waiting().removeReady(id);
        if (arena.getVote() != null) arena.getVote().removeVoter(id);
        arena.getPlayers().remove(id);
        arena.getAlive().remove(id);
        arena.getKills().remove(id);
        arena.getDiedAt().remove(id);
        if (session.countingDown()) {
            session.cancelStart();
            arena.broadcast("&e有人离开，重新等待开局。");
        }
        session.leave(player);
        // /hub 和断线回调返回后，玩家才真正离开世界。即使恢复属性失败也不能留下空房。
        session.later(() -> checkFinish(arena));
        resetPlayer(arena, player, silent);
        if (arena.isWaiting() && host && !arena.isEmpty()) {
            Player next = Bukkit.getPlayer(arena.getPlayers().iterator().next());
            if (next != null) {
                GameItems.giveStartPaper(next);
                Chat.send(next, "&e你已成为房主，可以用纸张开始游戏。");
            }
        }
        if (arena.isWaiting() && !arena.isEmpty()) session.waiting().update();
        if (!arena.isEmpty()) {
            arena.broadcast("&e" + player.getName() + "&7 离开了。");
            reportArena(arena);
        }
    }

    private void resetPlayer(DisasterArena arena, Player player, boolean silent) {
        UUID id = player.getUniqueId();
        RoomContext.clearPlayer(id);
        HubAPI.clearGame(id);
        HubAPI.setTabNameColor(id, null);
        VoteGui.close(player);
        if (!silent && player.isOnline() && player.isDead()) player.spigot().respawn();
        player.getInventory().clear();
        player.setFireTicks(0);
        player.setFallDistance(0);
        player.setFreezeTicks(0);
        player.setInvulnerable(false);
        player.setGameMode(GameMode.SURVIVAL);
        clearEffects(player);
        arena.session().restore(player);
        if (!player.isDead()) player.setHealth(player.getMaxHealth());
        player.setFoodLevel(20);
        if (!silent && player.isOnline()) HubAPI.teleportToLobby(player);
    }

    private static void clearEffects(Player player) {
        for (var effect : player.getActivePotionEffects()) {
            player.removePotionEffect(effect.getType());
        }
    }

    boolean start(CommandSender sender, DisasterArena arena) {
        if (arena == null || !arena.isOpenForJoin()) return false;
        int count = arena.getPlayers().size();
        int required = arena.getSettings().getMinPlayers();
        if (count == 0 || count < required && !(count == 1 && sender != null && sender.hasPermission("disaster.admin"))) {
            if (sender != null) Chat.send(sender, "&c至少需要 " + required + " 名玩家才能开局（管理员可以单人开局）。");
            return false;
        }
        arena.session().begin();
        return true;
    }

    void beginLive(DisasterArena arena) {
        List<String> selected = List.of();
        String voteText = null;
        VoteSession vote = arena.getVote();
        if (vote != null) {
            Map<String, String> displays = new LinkedHashMap<>();
            for (VoteOption option : vote.options()) {
                displays.put(option.id(), option.display());
            }
            selected = vote.resolve();
            arena.setVote(null);
            if (!selected.isEmpty()) {
                List<String> names = new ArrayList<>();
                for (String id : selected) {
                    names.add(displays.getOrDefault(id, id));
                }
                voteText = String.join("、", names);
            }
        }
        long now = System.currentTimeMillis();
        arena.setStartMillis(now);
        arena.setEndsAtMs(now + arena.getSettings().getGameSeconds() * 1000L);
        arena.setNextDisasterAtMs(now + arena.getSettings().getFirstDelaySeconds() * 1000L);
        arena.getAlive().clear();
        arena.getAlive().addAll(arena.getPlayers());
        arena.setStartPlayers(arena.getPlayers().size());
        arena.getDiedAt().clear();

        List<Location> spawnPool = new ArrayList<>(arena.getSpawns());
        java.util.Collections.shuffle(spawnPool, arena.getRandom());
        List<Player> participants = new ArrayList<>(arena.onlinePlayers());
        java.util.Collections.shuffle(participants, arena.getRandom());
        int spawnIndex = 0;
        for (Player player : participants) {
            HubAPI.setPlaying(player.getUniqueId(), GAME);
            arena.session().waiting().removeReady(player.getUniqueId());
            player.getInventory().clear();
            player.setGameMode(GameMode.SURVIVAL);
            clearEffects(player);
            player.setHealth(player.getMaxHealth());
            player.setFoodLevel(20);
            player.setFireTicks(0);
            Location spawn = spawnPool.get(spawnIndex++ % spawnPool.size());
            if (!player.teleport(spawn)) {
                throw new IllegalStateException("无法传送到末日降临出生点");
            }
            ArenaBorder.apply(player, arena);
            Chat.title(player, "&c&l末日降临", "&7活到最后");
        }
        // 装备、药水和生命值重置完毕后再应用词条，避免覆盖一颗心等效果。
        for (String id : selected) {
            GameModifier modifier = ModifierRegistry.create(id);
            if (modifier != null) {
                arena.getModifiers().add(modifier);
                modifier.apply(arena);
            }
        }
        arena.broadcast("&c&l灾难即将降临 &7——活到最后！");
        if (voteText != null) {
            final String result = voteText;
            arena.broadcast("&e本局规则投票：&f" + result);
            arena.track(Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (!arena.isLive()) {
                    return;
                }
                for (Player player : arena.onlinePlayers()) {
                    Chat.title(player, "&e&l本局规则", "&f" + result, 3);
                }
            }, 30L));
        }

        var loot = new LootService(plugin, arena);
        arena.session().loot = loot;
        loot.start();
        arena.track(Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            try {
                tickLive(arena);
            } catch (RuntimeException ex) {
                Failures.recordAndWarn("Disaster.tick/" + arena.getRoomId(), ex);
                arena.session().end(EndReason.ERROR);
            }
        }, 20L, 20L));
        reportArena(arena);
        updateSidebar(arena);
    }

    // ---------- 每秒推进 ----------

    private void tickLive(DisasterArena arena) {
        if (!arena.isLive()) {
            return;
        }
        DisasterScheduler.tick(arena, plugin);

        arena.session().loot.tick();
        int second = (int) ((System.currentTimeMillis() - arena.getStartMillis()) / 1000L);
        for (GameModifier modifier : new ArrayList<>(arena.getModifiers())) {
            modifier.tick(arena, second);
        }

        double margin = arena.getSettings().getRegionMargin();
        for (Player player : new ArrayList<>(arena.alivePlayers())) {
            Location loc = player.getLocation();
            if (loc.getY() < arena.getMinY() - 8 || !arena.isInside(loc, margin)) {
                arena.tagPlayer(player.getUniqueId(), "out-of-bounds", 3000L);
                player.setHealth(0.0);
            }
        }
        sweepDroppedItems(arena);

        if (shouldFinish(arena)) {
            // 致死与本秒倒计时可能重合，让 Bukkit 先完整处理死亡事件。
            arena.session().later(() -> checkFinish(arena));
            return;
        }
        updateSidebar(arena);
        reportArena(arena);
    }

    private boolean shouldFinish(DisasterArena arena) {
        return arena.getAlive().isEmpty()
                || arena.getStartPlayers() > 1 && arena.getAlive().size() == 1
                || System.currentTimeMillis() >= arena.getEndsAtMs();
    }

    private void checkFinish(DisasterArena arena) {
        if (arena.isEmpty()) {
            arena.session().end(EndReason.PLAYER_QUIT);
        } else if (arena.isLive() && shouldFinish(arena)) {
            arena.session().end(EndReason.ROUND_END);
        }
    }

    /** 清掉场地水平范围内、非空投产生的掉落物（包括掉到场地下方/外面的）。 */
    private void sweepDroppedItems(DisasterArena arena) {
        org.bukkit.World world = arena.getWorld();
        if (world == null) {
            return;
        }
        for (var entity : world.getEntitiesByClass(org.bukkit.entity.Item.class)) {
            if (com.disaster.util.EntityTag.get(entity,
                    com.disaster.util.EntityTag.LOOT) != null) {
                continue;
            }
            // 玩家刚挖出来的方块留 2 秒，方便顺手捡起
            if (entity.getTicksLived() < 40) {
                continue;
            }
            if (arena.containsColumn(entity.getLocation(), 4)) {
                entity.remove();
            }
        }
    }

    private void updateSidebar(DisasterArena arena) {
        List<LiveSidebar.Line> lines = new ArrayList<>();
        int score = 100;
        lines.add(new LiveSidebar.Line(side("&7剩余时间 &f"
                + com.disaster.util.RoundUtil.clock(arena.getRemainingSeconds())), score--));
        lines.add(new LiveSidebar.Line(side("&7存活 &f" + arena.getAlive().size()
                + "&7/&f" + arena.getPlayers().size()), score--));
        // 灾难优先展示（侧边栏最多约 15 行）
        for (com.disaster.disaster.ActiveDisaster active : arena.getActiveDisasters()) {
            if (lines.size() >= 12) {
                break;
            }
            lines.add(new LiveSidebar.Line(side("&" + disasterColor(active.def().id())
                    + "● " + active.def().display()), score--));
        }
        for (String ended : arena.getEndedDisasters(0).keySet()) {
            if (lines.size() >= 13) {
                break;
            }
            lines.add(new LiveSidebar.Line(side("&7&m" + ended + "&r"), score--));
        }
        sidebar.update(arena.getRoomId(), "&c&l末日降临",
                new ArrayList<>(arena.getPlayers()), lines);
    }

    private static final String[] DISASTER_COLORS = {
            "c", "6", "e", "a", "b", "d", "9", "f", "3", "5"
    };

    private static String disasterColor(String id) {
        return DISASTER_COLORS[Math.floorMod(id.hashCode(), DISASTER_COLORS.length)];
    }

    /** LiveSidebar 的条目不会自动转换 & 颜色码，必须传 § 文本。 */
    private static String side(String text) {
        return Chat.toLegacy(Chat.color(text));
    }

    // ---------- 死亡 ----------

    public void onDeath(DisasterArena arena, Player player) {
        if (!arena.isLive()) {
            return;
        }
        UUID id = player.getUniqueId();
        if (!arena.getAlive().remove(id)) {
            return;
        }
        arena.getDiedAt().put(id, System.currentTimeMillis());
        addStat("deaths", id);

        DisasterArena.DeathTag tag = arena.deathTag(id);
        String disasterId = tag == null ? null : tag.disasterId();
        UUID killer = tag == null ? null : tag.killer();
        if (killer != null && arena.isInGame(killer) && !killer.equals(id)) {
            arena.getKills().merge(killer, 1, Integer::sum);
            addStat("kills", killer);
        }
        String message = messages.death(player, killer, disasterId);
        arena.broadcast(message);

        long survival = Math.max(0,
                (System.currentTimeMillis() - arena.getStartMillis()) / 1000L);
        if (data != null && survival > getBestSurvival(id)) {
            data.set("survival." + id, (int) survival);
        }
        // 死亡和击杀是即时统计，即使没有刷新最长存活且之后管理员中止也要落盘。
        saveData();
        arena.session().later(() -> {
            if (arena.isInGame(id) && player.isOnline() && player.isDead()) player.spigot().respawn();
            checkFinish(arena);
        });
    }

    private static void cleanup(String step, Runnable action) {
        try {
            action.run();
        } catch (RuntimeException ex) {
            Failures.recordAndWarn("Disaster.cleanup/" + step, ex);
        }
    }

    void finish(DisasterArena arena, EndReason why) {
        arenas.remove(arena.getRoomId(), arena);
        if (arena.getVote() != null) cleanup("vote", () -> arena.getVote().close());
        for (ActiveDisaster active : List.copyOf(arena.getActiveDisasters())) {
            cleanup(active.def().id(), active::close);
        }
        arena.getActiveDisasters().clear();
        if (arena.session().loot != null) cleanup("loot", arena.session().loot::clear);
        for (GameModifier modifier : List.copyOf(arena.getModifiers())) {
            cleanup(modifier.id(), () -> modifier.revert(arena));
        }
        arena.getModifiers().clear();

        if (why.recordsScore()) {
            cleanup("results", () -> score(arena, System.currentTimeMillis() >= arena.getEndsAtMs()));
        } else if (arena.getStartPlayers() > 0) {
            cleanup("abort", () -> ArcadeBridge.aborted(NAMESPACE));
        }
        cleanup("sidebar", () -> sidebar.hide(arena.getRoomId()));
        cleanup("arena", () -> {
            HubAPI.removeArena(GAME, arena.getName());
            HubAPI.setArenaSpectator(GAME, arena.getName(), null);
        });
        for (UUID id : List.copyOf(arena.getPlayers())) {
            arena.session().waiting().removeReady(id);
            Player player = Bukkit.getPlayer(id);
            if (player != null) {
                cleanup("player", () -> resetPlayer(arena, player, false));
            } else {
                RoomContext.clearPlayer(id);
                HubAPI.clearGame(id);
            }
        }
        arena.getPlayers().clear();
        arena.getAlive().clear();
    }

    private void score(DisasterArena arena, boolean timeUp) {
        List<UUID> firsts = new ArrayList<>(arena.getAlive());
        List<UUID> seconds = new ArrayList<>();
        List<UUID> thirds = new ArrayList<>();
        // 狼人：必须活到最后且亲手击杀其余所有玩家才算获胜，否则按普通规则结算
        UUID wolf = arena.getWerewolf();
        if (wolf != null && firsts.contains(wolf)
                && arena.getKills().getOrDefault(wolf, 0) >= arena.getStartPlayers() - 1) {
            firsts.clear();
            firsts.add(wolf);
            seconds.clear();
            thirds.clear();
        } else if (firsts.isEmpty() && arena.getStartPlayers() > 1) {
            List<UUID> ranked = rankDead(arena);
            if (!ranked.isEmpty()) {
                firsts.add(ranked.get(0));
            }
            for (int i = 1; i < ranked.size() && seconds.size() < 2; i++) {
                seconds.add(ranked.get(i));
            }
        }

        List<String> frameLines = new ArrayList<>();
        frameLines.add("&b&l末日降临");
        if (timeUp) {
            frameLines.add("&7时间到！存活玩家共同获胜。");
        }
        if (!firsts.isEmpty()) {
            StringBuilder names = new StringBuilder();
            for (UUID id : firsts) {
                Player player = Bukkit.getPlayer(id);
                names.append(player != null ? player.getName() : "?").append(" ");
                addStat("wins", id);
            }
            frameLines.add("&6&l幸存者：&f" + names.toString().trim());
            ArcadeBridge.report("disaster", firsts, seconds, thirds);
        } else {
            frameLines.add("&7本局没有产生获胜者。");
        }
        for (UUID id : arena.getPlayers()) {
            addStat("games", id);
        }
        saveData();

        // 结算框固定 10 行：1 行顶边 + 8 行内容/空行 + 1 行底边，标题也放在中间
        arena.broadcast(ChatFrame.border("&b"));
        int slots = 8;
        int offset = Math.max(0, (slots - frameLines.size()) / 2);
        for (int i = 0; i < slots; i++) {
            int index = i - offset;
            if (index >= 0 && index < frameLines.size()) {
                arena.broadcast(ChatFrame.line(frameLines.get(index)));
            } else {
                arena.broadcast(" ");
            }
        }
        arena.broadcast(ChatFrame.border("&b"));
    }

    private List<UUID> rankDead(DisasterArena arena) {
        List<UUID> ranked = new ArrayList<>(arena.getPlayers());
        ranked.removeIf(id -> arena.getAlive().contains(id));
        ranked.sort(Comparator.<UUID>comparingLong(id ->
                        arena.getDiedAt().getOrDefault(id, 0L)).reversed()
                .thenComparing(Comparator.<UUID>comparingInt(id ->
                        arena.getKills().getOrDefault(id, 0)).reversed()));
        return ranked;
    }

    // ---------- 工具 ----------

    private void addStat(String key, UUID id) {
        if (data == null || id == null) {
            return;
        }
        int value = data.getInt(key + "." + id, 0) + 1;
        data.set(key + "." + id, value);
    }

    private void saveData() {
        if (data == null) {
            return;
        }
        try {
            PlayerStats.save(NAMESPACE, data);
        } catch (IOException ex) {
            Failures.recordAndWarn("Disaster.saveStats", ex);
        }
    }

    private void reportArena(DisasterArena arena) {
        if (!HubAPI.isReady()) return;
        RoomContext.runIn(arena.getRoomId(), () -> {
            GameState state = arena.isLive() ? GameState.PLAYING : GameState.WAITING;
            String extra = arena.isLive() ? "存活 " + arena.getAlive().size() + "/" + arena.getPlayers().size() : null;
            HubAPI.setArena(GAME, arena.getName(), state, arena.getPlayers().size(), extra);
            HubAPI.setArenaSpectator(GAME, arena.getName(), arena.getSpectatorSpot());
        });
    }
}
