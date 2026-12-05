package com.luckybedwars;

import com.hub.util.Chat;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * /luckybedwars（/lbw）：玩家用 join/leave/stats，OP 用 create/setup/testmap/start/stop 等。
 */
public final class LuckyBedWarsCommand implements CommandExecutor, TabCompleter {

    private final LuckyBedWarsPlugin plugin;
    private final LuckyBedWarsManager manager;

    public LuckyBedWarsCommand(LuckyBedWarsPlugin plugin, LuckyBedWarsManager manager) {
        this.plugin = plugin;
        this.manager = manager;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            help(sender);
            return true;
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "help" -> help(sender);
            case "join" -> join(sender, args);
            case "leave" -> leave(sender);
            case "list" -> list(sender);
            case "stats" -> stats(sender, args);
            case "info" -> info(sender, args);
            case "create" -> create(sender, args);
            case "remove" -> remove(sender, args);
            case "setup" -> setup(sender, args);
            case "testmap" -> testMap(sender, args);
            case "start" -> start(sender, args);
            case "stop" -> stop(sender, args);
            case "setlobby" -> setPoint(sender, args, "lobby", null);
            case "setspawn" -> setPoint(sender, args, "spawn", team(args, 2));
            case "setbed" -> setPoint(sender, args, "bed", team(args, 2));
            case "save" -> save(sender);
            case "reload" -> reload(sender);
            default -> {
                Chat.send(sender, "&c未知子命令。输入 &f/" + label + " help");
            }
        }
        return true;
    }

    private void help(CommandSender sender) {
        Chat.send(sender, "&6&l幸运起床战争 &7指令");
        Chat.send(sender, "&f/lbw join [场地] &7加入等待室");
        Chat.send(sender, "&f/lbw leave &7离开当前对局");
        Chat.send(sender, "&f/lbw list &7场地列表");
        Chat.send(sender, "&f/lbw stats [玩家] &7战绩");
        Chat.send(sender, "&f/lbw info [场地] &7场地详情");
        if (sender.hasPermission("luckybedwars.admin")) {
            Chat.send(sender, "&6管理：");
            Chat.send(sender, "&f/lbw create <名> [世界] &7新建场地");
            Chat.send(sender, "&f/lbw remove <名> &7删除场地");
            Chat.send(sender, "&f/lbw setup <名> &7进入建场模式（等待室/出生点/床/选区）");
            Chat.send(sender, "&f/lbw testmap [名] &7生成测试图（需 world_lbw 已加载）");
            Chat.send(sender, "&f/lbw start [名] &7立即开始");
            Chat.send(sender, "&f/lbw stop [名] &7强制结束");
            Chat.send(sender, "&f/lbw setlobby/setspawn/setbed <名> ... &7快速设点");
            Chat.send(sender, "&f/lbw save &7保存配置并重新采集选区快照；&f/lbw reload &7重载");
        }
    }

    private void join(CommandSender sender, String[] args) {
        Player player = player(sender);
        if (player == null) {
            return;
        }
        manager.join(player, args.length >= 2 ? args[1] : null);
    }

    private void leave(CommandSender sender) {
        Player player = player(sender);
        if (player == null) {
            return;
        }
        if (manager.arenaOf(player) == null) {
            Chat.send(sender, "&e你不在任何对局里。");
            return;
        }
        manager.leave(player, true);
        Chat.send(sender, "&a你已离开对局。");
    }

    private void list(CommandSender sender) {
        if (manager.arenas().isEmpty()) {
            Chat.send(sender, "&7还没有场地。OP 可用 &f/lbw create <名> &7+ &f/lbw setup <名>");
            return;
        }
        Chat.send(sender, "&6&l起床战争场地 &7(" + manager.arenas().size() + ")");
        for (LuckyBedWarsArena arena : manager.arenaList()) {
            String ready = arena.isReady() || com.hub.room.GameMaps.get(LuckyBedWarsManager.STATS, arena.getName()) != null
                    ? "&a已配置" : "&c未配置";
            Chat.send(sender, "&f" + arena.getName() + " &7" + ready
                    + " &7地图世界 &f" + (arena.getWorldName() == null ? "?" : arena.getWorldName()));
        }
        for (LuckyBedWarsArena arena : manager.liveArenas()) {
            String state = switch (arena.getState()) {
                case WAITING -> "&a等待";
                case RUNNING -> "&c对局中";
                case ENDING -> "&e结算";
            };
            Chat.send(sender, "&f" + arena.runtimeKey() + " &7(" + arena.getName() + ") ["
                    + state + "&7] &f" + arena.getPlayers().size() + " 人");
        }
    }

    private void stats(CommandSender sender, String[] args) {
        Player target;
        if (args.length >= 2) {
            target = Bukkit.getPlayerExact(args[1]);
            if (target == null) {
                Chat.send(sender, "&c找不到在线玩家 &f" + args[1]);
                return;
            }
        } else {
            target = player(sender);
            if (target == null) {
                return;
            }
        }
        Chat.send(sender, manager.statsLine(target));
    }

    private void info(CommandSender sender, String[] args) {
        LuckyBedWarsArena arena = resolveArena(sender, args);
        if (arena == null) {
            return;
        }
        Chat.send(sender, "&6场地 &f" + arena.getName());
        Chat.send(sender, "&7状态：&f" + arena.getState() + " &7世界：&f" + arena.getWorldName());
        Chat.send(sender, "&7人数：&f" + arena.getPlayers().size() + " &7红 &f" + arena.teamCount(Team.RED)
                + " &7蓝 &f" + arena.teamCount(Team.BLUE));
        Chat.send(sender, "&7床：&c红 " + bedInfo(arena, Team.RED) + " &7/ &9蓝 " + bedInfo(arena, Team.BLUE));
        Chat.send(sender, "&7等待室：&f" + (arena.getLobby() != null) + " &7出生点：&f"
                + (arena.getSpawn(Team.RED) != null) + "/" + (arena.getSpawn(Team.BLUE) != null));
    }

    private String bedInfo(LuckyBedWarsArena arena, Team team) {
        if (arena.getBedFoot(team) == null) {
            return "未设置";
        }
        return arena.isBedAlive(team) ? "完好" : "已毁";
    }

    private void create(CommandSender sender, String[] args) {
        if (!admin(sender)) {
            return;
        }
        if (args.length < 2) {
            Chat.send(sender, "&c用法：/lbw create <场地名> [世界名]");
            return;
        }
        manager.createArena(args[1], args.length >= 3 ? args[2] : null,
                sender instanceof Player p ? p : null);
    }

    private void remove(CommandSender sender, String[] args) {
        if (!admin(sender)) {
            return;
        }
        if (args.length < 2) {
            Chat.send(sender, "&c用法：/lbw remove <场地名>");
            return;
        }
        manager.removeArena(args[1], sender instanceof Player p ? p : null);
    }

    private void setup(CommandSender sender, String[] args) {
        if (!admin(sender)) {
            return;
        }
        Player player = player(sender);
        if (player == null) {
            return;
        }
        LuckyBedWarsArena arena = resolveArena(sender, args);
        if (arena != null) {
            manager.enterSetup(player, arena);
        }
    }

    private void testMap(CommandSender sender, String[] args) {
        if (!admin(sender)) {
            return;
        }
        Player player = sender instanceof Player p ? p : null;
        manager.testMap(sender, player, args.length >= 2 ? args[1] : null);
    }

    private void start(CommandSender sender, String[] args) {
        if (admin(sender)) {
            LuckyBedWarsArena arena = resolveMatch(sender, args);
            if (arena != null) {
                manager.startMatch(arena, true);
            }
        }
    }

    private void stop(CommandSender sender, String[] args) {
        if (admin(sender)) {
            LuckyBedWarsArena arena = resolveMatch(sender, args);
            if (arena != null) {
                manager.stop(arena);
                Chat.send(sender, "&a已结束 &f" + arena.getName() + " &a的对局。");
            }
        }
    }

    private LuckyBedWarsArena resolveMatch(CommandSender sender, String[] args) {
        String room = com.hub.room.RoomContext.currentRoomId();
        LuckyBedWarsArena arena = manager.runningArena(room != null ? room : args.length >= 2 ? args[1] : null);
        if (arena == null) {
            Chat.send(sender, "&c未能找到唯一的对局，请指定房间号。");
        }
        return arena;
    }

    private void setPoint(CommandSender sender, String[] args, String what, Team team) {
        if (!admin(sender)) {
            return;
        }
        Player player = player(sender);
        if (player == null) {
            return;
        }
        if (args.length < 2) {
            Chat.send(sender, "&c用法：/lbw " + args[0] + " <场地名>"
                    + ("lobby".equals(what) ? "" : " <red|blue>"));
            return;
        }
        if (!"lobby".equals(what) && team == null) {
            Chat.send(sender, "&c队伍只能是 &fred &7或 &9blue");
            return;
        }
        manager.setPoint(player, args[1], what, team);
    }

    private void save(CommandSender sender) {
        if (!admin(sender)) {
            return;
        }
        manager.saveAll();
        int snapshots = manager.saveSnapshots(sender);
        if (snapshots > 0) {
            Chat.send(sender, "&a已保存全部场地配置；重新采集了 &f" + snapshots + " &a个选区快照。");
        } else {
            Chat.send(sender, "&a已保存全部场地配置；没有重新采集快照"
                    + "&7（没有选区、是测试图，或场地正在对局中）。");
        }
    }

    private void reload(CommandSender sender) {
        if (!admin(sender)) {
            return;
        }
        manager.reload();
        Chat.send(sender, "&a配置已重载。");
    }

    private LuckyBedWarsArena resolveArena(CommandSender sender, String[] args) {
        LuckyBedWarsArena arena = args.length >= 2 ? manager.arena(args[1]) : manager.onlyArena();
        if (arena == null) {
            Chat.send(sender, "&c请指定场地名（&f/lbw list&c 查看）。");
        }
        return arena;
    }

    private Team team(String[] args, int index) {
        return args.length > index ? Team.parse(args[index]) : null;
    }

    private Player player(CommandSender sender) {
        if (sender instanceof Player p) {
            return p;
        }
        Chat.send(sender, "&c这个命令只能由玩家执行。");
        return null;
    }

    private boolean admin(CommandSender sender) {
        if (sender.hasPermission("luckybedwars.admin")) {
            return true;
        }
        Chat.send(sender, "&c没有权限（需要 luckybedwars.admin）。");
        return false;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            List<String> subs = new ArrayList<>(List.of("help", "join", "leave", "list", "stats", "info"));
            if (sender.hasPermission("luckybedwars.admin")) {
                subs.addAll(List.of("create", "remove", "setup", "testmap", "start", "stop",
                        "setlobby", "setspawn", "setbed", "save", "reload"));
            }
            return filter(subs, args[0]);
        }
        if (args.length == 2) {
            String sub = args[0].toLowerCase(Locale.ROOT);
            if (List.of("join", "start", "stop").contains(sub)) {
                List<String> options = new ArrayList<>(manager.roomIds());
                options.addAll(manager.arenaNames());
                return filter(options, args[1]);
            }
            if (List.of("remove", "setup", "testmap", "info",
                    "setlobby", "setspawn", "setbed").contains(sub)) {
                return filter(manager.arenaNames(), args[1]);
            }
            if ("stats".equals(sub)) {
                List<String> names = new ArrayList<>();
                for (Player p : Bukkit.getOnlinePlayers()) {
                    names.add(p.getName());
                }
                return filter(names, args[1]);
            }
            if ("create".equals(sub)) {
                // /lbw create <场地名> [世界]：第二段是场地名，世界名从第三段开始补全。
                return List.of();
            }
        }
        if (args.length == 3) {
            String sub = args[0].toLowerCase(Locale.ROOT);
            if ("create".equals(sub)) {
                List<String> worlds = new ArrayList<>();
                Bukkit.getWorlds().forEach(w -> worlds.add(w.getName()));
                return filter(worlds, args[2]);
            }
            if (List.of("setspawn", "setbed").contains(sub)) {
                return filter(List.of("red", "blue"), args[2]);
            }
        }
        return List.of();
    }

    private List<String> filter(List<String> values, String prefix) {
        String p = prefix == null ? "" : prefix.toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        for (String value : values) {
            if (value.toLowerCase(Locale.ROOT).startsWith(p)) {
                out.add(value);
            }
        }
        return out;
    }
}
