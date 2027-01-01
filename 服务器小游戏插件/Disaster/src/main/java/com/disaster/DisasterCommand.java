package com.disaster;

import com.hub.diagnostics.Failures;
import com.hub.session.EndReason;
import com.hub.util.Chat;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 玩家快捷指令与 HubCore 调度共用同一组房间操作。 */
final class DisasterCommand implements TabExecutor {
    private final DisasterManager manager;

    DisasterCommand(DisasterPlugin plugin) {
        manager = plugin.getManager();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        int offset = args.length > 0 && args[0].equalsIgnoreCase("room") ? 1 : 0;
        String sub = args.length > offset ? args[offset].toLowerCase(Locale.ROOT) : "help";
        String target = args.length > offset + 1 ? args[offset + 1] : null;
        boolean admin = sender.hasPermission("disaster.admin");
        Player player = sender instanceof Player p ? p : null;
        switch (sub) {
            case "list" -> {
                Chat.send(sender, "&e可用地图 &f" + String.join("、", manager.mapNames()));
                for (var room : manager.rooms()) {
                    var arena = manager.arena(room.roomId);
                    String status = arena == null ? "空房" : arena.isLive() ? "进行中"
                            : arena.isOpenForJoin() ? "等待" : "倒计时";
                    int count = arena == null ? 0 : arena.getPlayers().size();
                    Chat.send(sender, "&e" + room.roomId + " &f" + room.map() + " &7" + status + " " + count + " 人");
                }
            }
            case "join", "create" -> {
                if (player == null) Chat.send(sender, "&c只有玩家可以加入房间。");
                else manager.join(player, target, sub.equals("create"));
            }
            case "leave" -> {
                if (player != null && !manager.leave(player, false)) Chat.send(player, "&7你没有加入末日降临。");
            }
            case "start", "stop" -> {
                DisasterArena arena = target != null ? manager.arena(target)
                        : player == null ? null : manager.arenaOf(player);
                if (arena == null) {
                    Chat.send(sender, "&c未找到对局，请指定房间号。");
                } else if (sub.equals("start") && DisasterManager.canStart(sender, arena)) {
                    manager.start(sender, arena);
                } else if (sub.equals("stop") && admin) {
                    arena.session().end(EndReason.ADMIN_STOP);
                } else {
                    Chat.send(sender, "&c只有房主或管理员可以开始，强制结束需要管理员权限。");
                }
            }
            case "stats" -> stats(sender, java.util.Arrays.copyOfRange(args, offset, args.length));
            case "reload" -> {
                if (!admin) {
                    Chat.send(sender, "&c没有权限。");
                } else if (manager.busy()) {
                    Chat.send(sender, "&c请先结束末日降临的对局与建房请求。");
                } else {
                    try {
                        manager.load();
                        Chat.send(sender, "&a已重新加载场地、规则与灾难配置。");
                    } catch (RuntimeException ex) {
                        Failures.recordAndWarn("Disaster.reload", ex);
                        Chat.send(sender, "&c重载失败，请检查 /hub doctor。");
                    }
                }
            }
            default -> {
                Chat.send(sender, "&c末日降临 &f/disaster list | create <地图|random> | join [房间号] | leave");
                Chat.send(sender, "&7/disaster start [房间号] | stats [玩家]");
                if (admin) Chat.send(sender, "&7/disaster stop <房间号> | reload | stats reset <玩家>");
            }
        }
        return true;
    }

    private void stats(CommandSender sender, String[] args) {
        boolean reset = args.length > 1 && args[1].equalsIgnoreCase("reset");
        if (reset && (!sender.hasPermission("disaster.admin") || args.length < 3)) {
            Chat.send(sender, "&c重置战绩需要管理员权限和玩家名。");
            return;
        }
        var target = args.length > 1 ? Bukkit.getOfflinePlayerIfCached(args[reset ? 2 : 1])
                : sender instanceof Player p ? p : null;
        if (target == null) {
            Chat.send(sender, "&c请输入已在本服登录过的玩家名。");
            return;
        }
        var id = target.getUniqueId();
        if (reset) {
            manager.resetStats(id);
            Chat.send(sender, "&a已清空 " + target.getName() + " 的末日降临记录。");
            return;
        }
        Chat.send(sender, "&e" + target.getName() + " 的末日降临记录");
        Chat.send(sender, "&7胜场 &f" + manager.getWins(id) + " &7场次 &f" + manager.getGames(id));
        Chat.send(sender, "&7击杀 &f" + manager.getKills(id) + " &7死亡 &f" + manager.getDeaths(id));
        Chat.send(sender, "&7最长存活 &f" + manager.getBestSurvival(id) + " 秒");
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        int i = args.length > 1 && args[0].equalsIgnoreCase("room") ? 1 : 0;
        List<String> choices = new ArrayList<>();
        if (args.length == i + 1) {
            choices.addAll(List.of("list", "create", "join", "leave", "start", "stats"));
            if (sender.hasPermission("disaster.admin")) choices.addAll(List.of("stop", "reload"));
        } else if (args.length == i + 2) {
            switch (args[i].toLowerCase(Locale.ROOT)) {
                case "create" -> {
                    choices.add("random");
                    choices.addAll(manager.mapNames());
                }
                case "start", "stop", "join" -> manager.rooms().forEach(r -> choices.add(r.roomId));
                case "stats" -> Bukkit.getOnlinePlayers().forEach(p -> choices.add(p.getName()));
            }
        }
        String prefix = args[args.length - 1].toLowerCase(Locale.ROOT);
        return choices.stream().filter(s -> s.toLowerCase(Locale.ROOT).startsWith(prefix)).toList();
    }
}
