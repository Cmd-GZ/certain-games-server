package com.bridge.command;

import com.bridge.BridgePlugin;
import com.bridge.Config;
import com.bridge.arena.BlockJournal;
import com.bridge.game.Match;
import com.bridge.model.Arena;
import com.bridge.model.Cuboid;
import com.bridge.model.Format;
import com.bridge.model.GameTeam;
import com.bridge.model.Point;
import com.bridge.npc.Npc;
import com.bridge.stats.PlayerStats;
import com.bridge.util.Items;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * /bridge 主命令与 /bridge admin 管理命令。
 */
public class BridgeCommand implements CommandExecutor, TabCompleter {

    private static final String WAND_NAME = "&e选区工具";

    private final BridgePlugin plugin;
    private final Map<UUID, Arena> selected = new HashMap<UUID, Arena>();

    public BridgeCommand(BridgePlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("bridge.use")) {
            plugin.lang().send(sender, "no-permission");
            return true;
        }
        if (command != null && "hub".equalsIgnoreCase(command.getName())) {
            hub(sender, args.length >= 1 ? args[0] : null);
            return true;
        }
        if (args.length == 0) {
            help(sender);
            return true;
        }
        String sub = args[0].toLowerCase();
        if ("admin".equals(sub) || "adm".equals(sub)) {
            admin(sender, args);
            return true;
        }
        if ("help".equals(sub)) {
            help(sender);
        } else if ("join".equals(sub) || "q".equals(sub)) {
            join(sender, args);
        } else if ("leave".equals(sub) || "quit".equals(sub)) {
            leave(sender);
        } else if ("lobby".equals(sub) || "hub".equals(sub) || "spawn".equals(sub)) {
            lobby(sender);
        } else if ("team".equals(sub)) {
            team(sender, args);
        } else if ("spectate".equals(sub) || "watch".equals(sub)) {
            spectateMatch(sender, args);
        } else if ("menu".equals(sub)) {
            if (!(sender instanceof Player)) {
                plugin.lang().send(sender, "only-player");
                return true;
            }
            plugin.menu().open((Player) sender);
        } else if ("kit".equals(sub) || "inventory".equals(sub) || "inv".equals(sub)) {
            kit(sender, args);
        } else if ("stats".equals(sub)) {
            stats(sender, args);
        } else if ("top".equals(sub)) {
            top(sender);
        } else {
            plugin.lang().send(sender, "unknown-command");
        }
        return true;
    }

    // ------------------------------------------------------------------ 玩家命令

    private void help(CommandSender sender) {
        for (String line : plugin.lang().list("help")) {
            sender.sendMessage(line);
        }
    }

    private void join(CommandSender sender, String[] args) {
        if (!(sender instanceof Player)) {
            plugin.lang().send(sender, "only-player");
            return;
        }
        Player player = (Player) sender;
        if (args.length < 2) {
            if (plugin.games().inMatch(player)) {
                plugin.lang().send(player, "queue.in-game");
                return;
            }
            plugin.menu().open(player);
            return;
        }
        Format format = Format.fromId(args[1]);
        if (format == null) {
            plugin.lang().send(player, "admin.format-unknown", "format", args[1]);
            return;
        }
        plugin.games().joinQueue(player, format);
    }

    private void lobby(CommandSender sender) {
        bridgeLobby(sender, (String) null);
    }

    /**
     * 回默认大厅（起床大厅）。装有 BedWars1058 时交给它的 /bw lobby 统一处理：
     * 退出起床对局、传送、发起床大厅物品与侧边栏。
     */
    private void hub(CommandSender sender, String targetName) {
        Player player = resolveTarget(sender, targetName);
        if (player == null) {
            return;
        }
        leaveBridgeState(player);
        boolean bedWarsPresent = Bukkit.getPluginManager().getPlugin("BedWars1058") != null
                && Bukkit.getPluginManager().getPlugin("BedWars1058").isEnabled();
        if (bedWarsPresent) {
            plugin.score().remove(player);
            plugin.tab().reset(player);
            boolean handled;
            try {
                handled = Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "bw lobby " + player.getName());
            } catch (RuntimeException ex) {
                plugin.getLogger().warning("/bw lobby 执行失败: " + ex.getMessage());
                handled = false;
            }
            if (handled) {
                if (!sender.equals(player)) {
                    plugin.lang().send(sender, "hub.teleported");
                }
                return;
            }
        }
        teleportToBridgeLobby(sender, player);
    }

    /** 回战桥自己的大厅。 */
    private void bridgeLobby(CommandSender sender, String targetName) {
        Player player = resolveTarget(sender, targetName);
        if (player == null) {
            return;
        }
        teleportToBridgeLobby(sender, player);
    }

    private void teleportToBridgeLobby(CommandSender sender, Player player) {
        leaveBridgeState(player);
        // 在起床对局里时先让它自己退出（统计/结算由起床处理），等它先落地再传送到战桥大厅
        if (plugin.bedwars().inGame(player)) {
            plugin.bedwars().leave(player);
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (player.isOnline()) {
                    finishBridgeTeleport(sender, player);
                }
            }, 3L);
            return;
        }
        finishBridgeTeleport(sender, player);
    }

    private void finishBridgeTeleport(CommandSender sender, Player player) {
        if (!plugin.lobby().enabled() || plugin.lobby().world() == null) {
            plugin.lang().send(sender, "lobby.world-missing", "world", plugin.config().hubWorld);
            return;
        }
        plugin.lobby().teleport(player);
        plugin.lang().send(player, "bridge.lobby.teleported");
        if (!sender.equals(player)) {
            plugin.lang().send(sender, "bridge.lobby.teleported");
        }
    }

    /** 退出战桥对局与队列，但不负责传送。 */
    private void leaveBridgeState(Player player) {
        boolean wasSpectating = plugin.games().isSpectating(player);
        Match match = plugin.games().matchOf(player);
        if (match != null) {
            match.quit(player, true);
        }
        plugin.games().forget(player.getUniqueId());
        plugin.games().leaveQueueQuiet(player);
        if (wasSpectating && player.getGameMode() == GameMode.SPECTATOR) {
            player.setGameMode(GameMode.ADVENTURE);
        }
    }

    private Player resolveTarget(CommandSender sender, String targetName) {
        if (targetName != null) {
            Player player = Bukkit.getPlayer(targetName);
            if (player == null) {
                plugin.lang().send(sender, "hub.no-player", "player", targetName);
                return null;
            }
            if (!sender.equals(player) && !sender.hasPermission("bridge.admin")) {
                plugin.lang().send(sender, "no-permission");
                return null;
            }
            return player;
        }
        if (sender instanceof Player) {
            return (Player) sender;
        }
        plugin.lang().send(sender, "only-player");
        return null;
    }

    private void leave(CommandSender sender) {
        if (!(sender instanceof Player)) {
            plugin.lang().send(sender, "only-player");
            return;
        }
        Player player = (Player) sender;
        if (plugin.games().isSpectating(player)) {
            plugin.games().stopSpectating(player);
            return;
        }
        if (plugin.games().inMatch(player)) {
            plugin.games().leave(player);
            return;
        }
        if (plugin.games().inQueue(player)) {
            plugin.games().leaveQueue(player);
            return;
        }
        plugin.lang().send(player, "queue.left");
    }

    /** /bridge spectate [地图id|stop]：打开观战列表，或直接进入某张地图比赛观战。 */
    private void spectateMatch(CommandSender sender, String[] args) {
        if (!(sender instanceof Player)) {
            plugin.lang().send(sender, "only-player");
            return;
        }
        Player player = (Player) sender;
        if (args.length < 2) {
            plugin.spectateMenu().open(player);
            return;
        }
        String target = args[1];
        if ("stop".equalsIgnoreCase(target) || "leave".equalsIgnoreCase(target)
                || "quit".equalsIgnoreCase(target)) {
            if (!plugin.games().isSpectating(player)) {
                plugin.lang().send(player, "spectate.not");
                return;
            }
            plugin.games().stopSpectating(player);
            return;
        }
        Match found = null;
        for (Match match : plugin.games().matches()) {
            if (match.state() != Match.State.CLOSED && match.arena().id().equalsIgnoreCase(target)) {
                found = match;
                break;
            }
        }
        if (found == null) {
            plugin.lang().send(player, "spectate.match-missing", "id", target);
            return;
        }
        plugin.games().spectate(player, found);
    }

    private void team(CommandSender sender, String[] args) {        if (!(sender instanceof Player)) {
            plugin.lang().send(sender, "only-player");
            return;
        }
        Player player = (Player) sender;
        if (args.length < 2) {
            plugin.menu().openTeams(player);
            return;
        }
        GameTeam team = parseTeam(args[1]);
        if (team == null) {
            plugin.menu().openTeams(player);
            return;
        }
        Match match = plugin.games().matchOf(player);
        if (match != null && match.state() != Match.State.WAITING) {
            plugin.lang().send(player, "queue.in-game");
            return;
        }
        plugin.games().setPreferredTeam(player, team);
        plugin.menu().openTeams(player);
    }

    private void stats(CommandSender sender, String[] args) {
        PlayerStats stats;
        String name;
        if (args.length >= 2) {
            stats = plugin.stats().byName(args[1]);
            name = args[1];
        } else if (sender instanceof Player) {
            Player player = (Player) sender;
            stats = plugin.stats().getOrCreate(player);
            name = player.getName();
        } else {
            plugin.lang().send(sender, "stats.usage");
            return;
        }
        if (stats == null) {
            plugin.lang().send(sender, "stats.empty");
            return;
        }
        plugin.lang().send(sender, args.length >= 2 ? "stats.other" : "stats.self",
                "player", name,
                "wins", stats.getWins(),
                "losses", stats.getLosses(),
                "kills", stats.getKills(),
                "deaths", stats.getDeaths(),
                "goals", stats.getGoals(),
                "matches", stats.getMatches());
        plugin.lang().send(sender, "stats.kd",
                "kills", stats.getKills(),
                "deaths", stats.getDeaths());
    }

    /** 编辑自己开局默认的物品栏位置。 */
    private void kit(CommandSender sender, String[] args) {
        if (!(sender instanceof Player)) {
            plugin.lang().send(sender, "only-player");
            return;
        }
        Player player = (Player) sender;
        if (plugin.games().inMatch(player)) {
            plugin.lang().send(player, "kit.in-match");
            return;
        }
        if (args.length >= 2 && "reset".equalsIgnoreCase(args[1])) {
            plugin.layouts().reset(player.getUniqueId());
            plugin.lang().send(player, "kit.reset");
            return;
        }
        plugin.kitEditor().open(player);
    }

    private void top(CommandSender sender) {
        List<PlayerStats> list = plugin.stats().topWins(plugin.config().topSize);
        if (list.isEmpty()) {
            plugin.lang().send(sender, "top.empty");
            return;
        }
        plugin.lang().sendRaw(sender, "top.header");
        int rank = 1;
        for (PlayerStats stats : list) {
            plugin.lang().sendRaw(sender, "top.line",
                    "rank", rank++,
                    "player", stats.getName(),
                    "wins", stats.getWins(),
                    "losses", stats.getLosses(),
                    "goals", stats.getGoals());
        }
    }

    // ------------------------------------------------------------------ 管理员

    private void admin(CommandSender sender, String[] args) {
        if (!sender.hasPermission("bridge.admin")) {
            plugin.lang().send(sender, "no-permission");
            return;
        }
        if (args.length < 2 || "help".equalsIgnoreCase(args[1])) {
            for (String line : plugin.lang().list("admin.help")) {
                sender.sendMessage(line);
            }
            return;
        }
        String sub = args[1].toLowerCase();
        if ("reload".equals(sub)) {
            plugin.reloadAll();
            plugin.lang().send(sender, "reload-done");
            return;
        }
        if ("npc".equals(sub)) {
            npc(sender, args);
            return;
        }
        // 下面这些子命令不需要玩家实体，控制台也能执行
        if ("list".equals(sub)) {
            list(sender);
            return;
        }
        if ("delete".equals(sub)) {
            delete(sender, args);
            return;
        }
        if ("restore".equals(sub)) {
            restore(sender, args);
            return;
        }
        if ("start".equals(sub)) {
            start(sender, args);
            return;
        }
        if ("stop".equals(sub)) {
            stop(sender);
            return;
        }
        if (!(sender instanceof Player)) {
            plugin.lang().send(sender, "only-player");
            return;
        }
        Player player = (Player) sender;
        if ("setup".equals(sub)) {
            setup(sender, player, args);
        } else if ("wand".equals(sub)) {
            giveWand(player);
        } else if ("create".equals(sub)) {
            create(sender, player, args);
        } else if ("select".equals(sub)) {
            select(sender, player, args);
        } else if ("pos1".equals(sub)) {
            plugin.setup().mark(player, 1, player.getLocation());
        } else if ("pos2".equals(sub)) {
            plugin.setup().mark(player, 2, player.getLocation());
        } else if ("setwait".equals(sub)) {
            wait(sender, player);
        } else if ("setspectate".equals(sub)) {
            spectate(sender, player);
        } else if ("setlobby".equals(sub)) {
            setLobby(sender, player);
        } else if ("setspawn".equals(sub)) {
            addSpawn(sender, player, args);
        } else if ("clearspawn".equals(sub)) {
            clearSpawn(sender, player, args);
        } else if ("setfield".equals(sub)) {
            setField(sender, player);
        } else if ("setbase".equals(sub)) {
            setRegion(sender, player, args, 0);
        } else if ("setportal".equals(sub)) {
            setRegion(sender, player, args, 1);
        } else if ("setprotect".equals(sub)) {
            setRegion(sender, player, args, 3);
        } else if ("clearprotect".equals(sub)) {
            clearRegion(sender, player, args);
        } else if ("save".equals(sub)) {
            save(sender, player);
        } else {
            plugin.lang().send(sender, "unknown-command");
        }
    }

    /** /bridge admin setup [地图] | setup stop：道具化的地图配置模式(类似起床 ArenaSetup)。 */
    private void setup(CommandSender sender, Player player, String[] args) {
        if (args.length >= 3 && ("stop".equalsIgnoreCase(args[2]) || "off".equalsIgnoreCase(args[2])
                || "exit".equalsIgnoreCase(args[2]))) {
            plugin.setup().stop(player);
            return;
        }
        Arena arena;
        if (args.length >= 3) {
            arena = plugin.arenas().get(args[2]);
            if (arena == null) {
                plugin.lang().send(sender, "admin.arena-missing", "id", args[2]);
                return;
            }
            selected.put(player.getUniqueId(), arena);
        } else {
            arena = selected.get(player.getUniqueId());
            if (arena == null && plugin.arenas().size() == 1) {
                arena = plugin.arenas().all().iterator().next();
            }
        }
        if (arena == null) {
            plugin.lang().send(player, "admin.setup-no-arena");
        }
        plugin.setup().start(player, arena);
    }

    private void giveWand(Player player) {
        String name = WAND_NAME;
        for (Config.SetupItem item : plugin.config().setupItems.values()) {
            if ("wand".equals(item.key)) {
                name = item.name;
                break;
            }
        }
        ItemStack wand = Items.make(Material.BLAZE_ROD, name,
                "&7左键点击方块设置点 &f1",
                "&7右键点击方块设置点 &f2");
        player.getInventory().addItem(wand);
        plugin.lang().send(player, "admin.wand");
    }

    private void create(CommandSender sender, Player player, String[] args) {
        if (args.length < 3) {
            plugin.lang().send(sender, "admin.bad-args");
            return;
        }
        String id = args[2];
        Arena arena = plugin.arenas().create(id);
        if (arena == null) {
            plugin.lang().send(sender, "admin.arena-exists", "id", id);
            return;
        }
        arena.worldName(player.getWorld().getName());
        arena.minY(plugin.config().defaultMinY);
        plugin.arenas().save();
        selected.put(player.getUniqueId(), arena);
        plugin.lang().send(sender, "admin.arena-created", "id", id);
    }

    private void delete(CommandSender sender, String[] args) {
        if (args.length < 3) {
            plugin.lang().send(sender, "admin.bad-args");
            return;
        }
        if (!plugin.arenas().delete(args[2])) {
            plugin.lang().send(sender, "admin.arena-missing", "id", args[2]);
            return;
        }
        plugin.lang().send(sender, "admin.arena-deleted", "id", args[2]);
    }

    private void list(CommandSender sender) {
        Collection<Arena> all = plugin.arenas().all();
        plugin.lang().sendRaw(sender, "admin.arena-list-header", "count", all.size());
        for (Arena arena : all) {
            plugin.lang().sendRaw(sender, "admin.arena-list-line",
                    "id", arena.id(),
                    "ready", plugin.lang().raw(arena.isReady() ? "admin.ready-yes" : "admin.ready-no"),
                    "waiting", arena.waitingSpawn() == null ? "-" : arena.waitingSpawn().world,
                    "red", arena.team(GameTeam.RED).spawns.size(),
                    "blue", arena.team(GameTeam.BLUE).spawns.size());
        }
    }

    private void select(CommandSender sender, Player player, String[] args) {
        if (args.length < 3) {
            plugin.lang().send(sender, "admin.bad-args");
            return;
        }
        Arena arena = plugin.arenas().get(args[2]);
        if (arena == null) {
            plugin.lang().send(sender, "admin.arena-missing", "id", args[2]);
            return;
        }
        selected.put(player.getUniqueId(), arena);
        plugin.lang().send(player, "admin.selected", "id", arena.id());
    }

    private void wait(CommandSender sender, Player player) {
        Arena arena = requireArena(sender, player);
        if (arena == null) {
            return;
        }
        arena.waitingSpawn(Point.of(player.getLocation()));
        plugin.arenas().save();
        plugin.lang().send(sender, "admin.wait-set");
    }

    private void spectate(CommandSender sender, Player player) {
        Arena arena = requireArena(sender, player);
        if (arena == null) {
            return;
        }
        arena.spectatorSpawn(Point.of(player.getLocation()));
        plugin.arenas().save();
        plugin.lang().send(sender, "admin.spectate-set");
    }

    private void setLobby(CommandSender sender, Player player) {
        plugin.lobby().setSpawn(player.getLocation());
        plugin.lang().send(sender, "admin.lobby-set");
        plugin.lobby().teleport(player);
    }

    private void addSpawn(CommandSender sender, Player player, String[] args) {
        if (args.length < 3) {
            plugin.lang().send(sender, "admin.bad-args");
            return;
        }
        GameTeam team = parseTeam(args[2]);
        if (team == null) {
            plugin.lang().send(sender, "admin.bad-args");
            return;
        }
        Arena arena = requireArena(sender, player);
        if (arena == null) {
            return;
        }
        arena.team(team).spawns.add(Point.of(player.getLocation()));
        plugin.arenas().save();
        plugin.lang().send(sender, "admin.spawn-added",
                "team", team.colored(), "index", arena.team(team).spawns.size());
    }

    private void clearSpawn(CommandSender sender, Player player, String[] args) {
        if (args.length < 3) {
            plugin.lang().send(sender, "admin.bad-args");
            return;
        }
        GameTeam team = parseTeam(args[2]);
        if (team == null) {
            plugin.lang().send(sender, "admin.bad-args");
            return;
        }
        Arena arena = requireArena(sender, player);
        if (arena == null) {
            return;
        }
        arena.team(team).spawns.clear();
        plugin.arenas().save();
        plugin.lang().send(sender, "admin.spawns-cleared", "team", team.colored());
    }

    /** /bridge admin setfield：把选区设为整张地图的游戏场地，只有场地内可以建造。 */
    private void setField(CommandSender sender, Player player) {
        Arena arena = requireArena(sender, player);
        if (arena == null) {
            return;
        }
        Cuboid cuboid = plugin.setup().selection(player);
        if (cuboid == null) {
            plugin.lang().send(player, "admin.select-first");
            return;
        }
        if (!cuboid.world().equals(arena.worldName())) {
            plugin.lang().send(player, "admin.arena-world-mismatch");
            return;
        }
        arena.field(cuboid);
        plugin.arenas().save();
        plugin.lang().send(sender, "admin.field-set", "volume", cuboid.volume());
    }

    private void setRegion(CommandSender sender, Player player, String[] args, int type) {
        if (args.length < 3) {
            plugin.lang().send(sender, "admin.bad-args");
            return;
        }
        GameTeam team = parseTeam(args[2]);
        if (team == null) {
            plugin.lang().send(sender, "admin.bad-args");
            return;
        }
        Arena arena = requireArena(sender, player);
        if (arena == null) {
            return;
        }
        Cuboid cuboid = plugin.setup().selection(player);
        if (cuboid == null) {
            plugin.lang().send(player, "admin.select-first");
            return;
        }
        if (!cuboid.world().equals(arena.worldName())) {
            plugin.lang().send(player, "admin.arena-world-mismatch");
            return;
        }
        Arena.TeamData data = arena.team(team);
        switch (type) {
            case 0:
                data.base = cuboid;
                plugin.lang().send(sender, "admin.base-set", "team", team.colored());
                break;
            case 1:
                data.portal = cuboid;
                plugin.lang().send(sender, "admin.portal-set", "team", team.colored());
                break;
            case 3:
                data.protect.add(cuboid);
                plugin.lang().send(sender, "admin.protect-added",
                        "team", team.colored(), "index", data.protect.size());
                break;
            default:
                break;
        }
        plugin.arenas().save();
    }

    private void clearRegion(CommandSender sender, Player player, String[] args) {
        if (args.length < 3) {
            plugin.lang().send(sender, "admin.bad-args");
            return;
        }
        GameTeam team = parseTeam(args[2]);
        if (team == null) {
            plugin.lang().send(sender, "admin.bad-args");
            return;
        }
        Arena arena = requireArena(sender, player);
        if (arena == null) {
            return;
        }
        Arena.TeamData data = arena.team(team);
        data.protect.clear();
        plugin.arenas().save();
        plugin.lang().send(sender, "admin.region-cleared", "team", team.colored(), "type", "保护区");
    }

    private void minY(CommandSender sender, Player player, String[] args) {
        Arena arena = requireArena(sender, player);
        if (arena == null) {
            return;
        }
        if (args.length < 3) {
            plugin.lang().send(sender, "admin.miny-set", "y", arena.minY());
            return;
        }
        int y;
        try {
            y = Integer.parseInt(args[2]);
        } catch (NumberFormatException e) {
            plugin.lang().send(sender, "admin.bad-args");
            return;
        }
        arena.minY(y);
        plugin.arenas().save();
        plugin.lang().send(sender, "admin.miny-set", "y", y);
    }

    private void save(CommandSender sender, Player player) {
        Arena arena = requireArena(sender, player);
        if (arena == null) {
            return;
        }
        plugin.arenas().save();
        plugin.lang().send(sender, "admin.saved", "id", arena.id());
        if (!arena.isReady()) {
            plugin.lang().send(sender, "admin.not-ready", "id", arena.id());
        }
    }

    private void restore(CommandSender sender, String[] args) {
        Arena arena;
        if (args.length >= 3) {
            arena = plugin.arenas().get(args[2]);
        } else if (sender instanceof Player) {
            arena = requireArena(sender, (Player) sender);
        } else {
            arena = null;
        }
        if (arena == null) {
            plugin.lang().send(sender, "admin.arena-missing", "id", args.length >= 3 ? args[2] : "-");
            return;
        }
        BlockJournal journal = new BlockJournal(plugin, arena.id());
        journal.load();
        int count = journal.restore();
        plugin.lang().send(sender, "admin.restored", "count", count);
    }

    private void start(CommandSender sender, String[] args) {
        if (args.length < 3) {
            plugin.lang().send(sender, "admin.bad-args");
            return;
        }
        Format format = Format.fromId(args[2]);
        if (format == null) {
            plugin.lang().send(sender, "admin.format-unknown", "format", args[2]);
            return;
        }
        Arena arena = null;
        if (args.length >= 4) {
            arena = plugin.arenas().get(args[3]);
            if (arena == null) {
                plugin.lang().send(sender, "admin.arena-missing", "id", args[3]);
                return;
            }
        }
        if (arena == null) {
            for (Arena candidate : plugin.arenas().all()) {
                if (candidate.isReady()) {
                    arena = candidate;
                    break;
                }
            }
        }
        if (arena == null) {
            plugin.lang().send(sender, "admin.not-ready", "id", "-");
            return;
        }
        if (!arena.isReady()) {
            plugin.lang().send(sender, "admin.not-ready", "id", arena.id());
            return;
        }
        if (plugin.games().queueCount(format) == 0) {
            Match waiting = plugin.games().waitingMatch(format, arena);
            if (waiting == null) {
                plugin.lang().send(sender, "admin.no-players", "format", format.id());
                return;
            }
            waiting.forceBegin();
            plugin.lang().send(sender, "admin.started", "id", waiting.arena().id());
            return;
        }
        Match match = plugin.games().forceStart(format, arena);
        if (match == null) {
            plugin.lang().send(sender, "admin.not-ready", "id", arena.id());
            return;
        }
        plugin.lang().send(sender, "admin.started", "id", arena.id());
    }

    private void stop(CommandSender sender) {
        List<Match> matches = plugin.games().matches();
        if (matches.isEmpty()) {
            plugin.lang().send(sender, "admin.no-match");
            return;
        }
        for (Match match : new ArrayList<Match>(matches)) {
            plugin.lang().send(sender, "admin.stopped", "id", match.arena().id());
            match.close();
        }
    }

    private void npc(CommandSender sender, String[] args) {
        if (args.length < 3) {
            plugin.lang().send(sender, "admin.npc-usage");
            return;
        }
        String action = args[2].toLowerCase();
        if ("list".equals(action)) {
            StringBuilder sb = new StringBuilder();
            for (String id : plugin.npcs().ids()) {
                if (sb.length() > 0) {
                    sb.append("&7, &f");
                }
                sb.append(id);
            }
            plugin.lang().send(sender, "admin.npc-list", "list", sb.length() == 0 ? "-" : sb.toString());
            return;
        }
        if (!(sender instanceof Player)) {
            plugin.lang().send(sender, "only-player");
            return;
        }
        Player player = (Player) sender;
        if ("create".equals(action)) {
            if (args.length < 4) {
                plugin.lang().send(sender, "admin.npc-usage");
                return;
            }
            String typeId = args[3].toLowerCase();
            String name = args.length >= 5 ? args[4] : null;
            String skin = args.length >= 6 ? args[5] : null;
            Npc npc = plugin.npcs().create(player.getLocation(), typeId, name, skin);
            if (npc == null) {
                plugin.lang().send(sender, "admin.npc-usage");
                return;
            }
            plugin.npcs().save();
            plugin.npcs().renderer().render(npc);
            plugin.lang().send(sender, "admin.npc-created", "id", npc.getId());
            return;
        }
        if ("remove".equals(action) || "delete".equals(action)) {
            if (args.length < 4) {
                plugin.lang().send(sender, "admin.npc-usage");
                return;
            }
            if (!plugin.npcs().remove(args[3])) {
                plugin.lang().send(sender, "admin.npc-missing", "id", args[3]);
                return;
            }
            plugin.lang().send(sender, "admin.npc-removed", "id", args[3]);
            return;
        }
        plugin.lang().send(sender, "admin.npc-usage");
    }

    // ------------------------------------------------------------------ 工具

    private Arena requireArena(CommandSender sender, Player player) {
        Arena arena = selected.get(player.getUniqueId());
        if (arena == null) {
            // 配置模式里没手动 select 的话，用进入 setup 时选的地图
            arena = plugin.setup().arena(player);
            if (arena != null) {
                selected.put(player.getUniqueId(), arena);
            }
        }
        if (arena == null && plugin.arenas().all().size() == 1) {
            arena = plugin.arenas().all().iterator().next();
            selected.put(player.getUniqueId(), arena);
        }
        if (arena == null) {
            plugin.lang().send(sender, "admin.arena-not-selected");
            return null;
        }
        if (!player.getWorld().getName().equals(arena.worldName())) {
            plugin.lang().send(sender, "admin.no-arena-world");
            return null;
        }
        return arena;
    }

    /**
     * 解析队伍名，支持 red/blue/红/蓝。
     */
    public static GameTeam parseTeam(String name) {
        if (name == null) {
            return null;
        }
        String value = name.toLowerCase();
        if (value.startsWith("red") || value.startsWith("r") || value.contains("红")) {
            return GameTeam.RED;
        }
        if (value.startsWith("blue") || value.startsWith("b") || value.contains("蓝")) {
            return GameTeam.BLUE;
        }
        return null;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new LinkedList<String>();
        if (command != null && "hub".equalsIgnoreCase(command.getName())) {
            if (args.length == 1 && sender.hasPermission("bridge.admin")) {
                for (Player online : Bukkit.getOnlinePlayers()) {
                    out.add(online.getName());
                }
            }
            String typed = args[args.length - 1].toLowerCase();
            List<String> names = new ArrayList<String>();
            for (String value : out) {
                if (value.toLowerCase().startsWith(typed)) {
                    names.add(value);
                }
            }
            return names;
        }
        if (args.length == 1) {
            out.addAll(Arrays.asList("join", "leave", "lobby", "team", "menu", "kit", "stats", "top", "spectate",
                    "help", "admin"));
        } else if (args.length == 2 && "join".equalsIgnoreCase(args[0])) {
            for (Format format : Format.values()) {
                out.add(format.id());
            }
        } else if (args.length == 2 && ("spectate".equalsIgnoreCase(args[0]) || "watch".equalsIgnoreCase(args[0]))) {
            out.add("stop");
            for (Match match : plugin.games().matches()) {
                if (match.state() != Match.State.CLOSED) {
                    out.add(match.arena().id());
                }
            }
        } else if (args.length == 2 && "kit".equalsIgnoreCase(args[0])) {
            out.add("reset");
        } else if (args.length == 2 && "team".equalsIgnoreCase(args[0])) {
            out.addAll(Arrays.asList("red", "blue", "红", "蓝"));
        } else if (args.length == 2 && "admin".equalsIgnoreCase(args[0])) {
            out.addAll(Arrays.asList("create", "delete", "list", "select", "setup", "wand", "pos1", "pos2",
                    "setwait", "setspectate", "setfield", "setspawn", "clearspawn", "setbase", "setportal",
                    "setprotect", "clearprotect", "miny", "save", "restore",
                    "reload", "setlobby", "npc", "start", "stop", "help"));
        } else if (args.length == 3) {
            String sub = args[1].toLowerCase();
            if ("delete".equals(sub) || "select".equals(sub) || "restore".equals(sub)
                    || "setup".equals(sub)
                    || "setspawn".equals(sub) || "clearspawn".equals(sub)
                    || "setbase".equals(sub) || "setportal".equals(sub)
                    || "setprotect".equals(sub) || "clearprotect".equals(sub)) {
                out.addAll(plugin.arenas().ids());
            }
            if ("setspawn".equals(sub) || "clearspawn".equals(sub) || "setbase".equals(sub)
                    || "setportal".equals(sub) || "setprotect".equals(sub)
                    || "clearprotect".equals(sub)) {
                out.addAll(Arrays.asList("red", "blue"));
            }
            if ("npc".equals(sub)) {
                out.addAll(Arrays.asList("create", "remove", "list"));
            }
        }
        String last = args[args.length - 1].toLowerCase();
        List<String> filtered = new ArrayList<String>();
        for (String value : out) {
            if (value.toLowerCase().startsWith(last)) {
                filtered.add(value);
            }
        }
        return filtered;
    }
}
