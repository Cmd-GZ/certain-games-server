package com.deathswap.command;

import com.deathswap.DeathSwapPlugin;
import com.deathswap.Msg;
import com.deathswap.game.Room;
import com.deathswap.game.RoomMode;
import com.deathswap.menu.RoomMenu;
import com.hub.api.ArcadeBridge;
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

/** /deathswap（别名 /ds）。 */
public final class DeathSwapCommand implements CommandExecutor, TabCompleter {

    private final DeathSwapPlugin plugin;

    public DeathSwapCommand(DeathSwapPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            help(sender, label);
            return true;
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "menu" -> {
                if (!requirePlayer(sender)) {
                    return true;
                }
                if (!requireUse(sender)) {
                    return true;
                }
                RoomMenu.openRooms(plugin, (Player) sender);
            }
            case "create" -> create(sender, args);
            case "join" -> join(sender, args);
            case "leave" -> {
                if (!requirePlayer(sender)) {
                    return true;
                }
                plugin.rooms().leaveToLobby((Player) sender);
            }
            case "start" -> {
                if (!requirePlayer(sender)) {
                    return true;
                }
                Room room = plugin.rooms().roomOf((Player) sender);
                if (room == null) {
                    Msg.send(sender, "&c你不在任何房间里。");
                } else {
                    room.startGame((Player) sender);
                }
            }
            case "list" -> list(sender);
            case "stats" -> stats(sender, args);
            case "party" -> party(sender, args);
            case "admin" -> admin(sender, args);
            case "help", "?" -> help(sender, label);
            default -> help(sender, label);
        }
        return true;
    }

    private void create(CommandSender sender, String[] args) {
        if (!requirePlayer(sender) || !requireUse(sender)) {
            return;
        }
        Player player = (Player) sender;
        if (args.length < 2) {
            Msg.send(sender, "&c用法：/" + "ds create solo | team <2-4>");
            return;
        }
        RoomMode mode;
        int teams = 0;
        if (args[1].equalsIgnoreCase("solo")) {
            mode = RoomMode.SOLO;
        } else if (args[1].equalsIgnoreCase("team")) {
            mode = RoomMode.TEAM;
            try {
                teams = args.length > 2 ? Integer.parseInt(args[2]) : 2;
            } catch (NumberFormatException ex) {
                teams = 2;
            }
            teams = Math.max(2, Math.min(4, teams));
        } else {
            Msg.send(sender, "&c用法：/" + "ds create solo | team <2-4>");
            return;
        }
        try {
            Room room = plugin.rooms().create(mode, teams, player);
            if (plugin.rooms().join(room.id(), player)) {
                Msg.send(sender, "&a已创建房间 &e" + room.id()
                        + (mode == RoomMode.SOLO ? "&a（单人模式）" : "&a（团队模式，" + room.teamCount() + " 队）"));
            }
        } catch (IllegalStateException ex) {
            Msg.send(sender, "&c" + ex.getMessage());
        }
    }

    private void join(CommandSender sender, String[] args) {
        if (!requirePlayer(sender) || !requireUse(sender)) {
            return;
        }
        if (args.length < 2) {
            Msg.send(sender, "&c用法：/ds join <房间号>");
            return;
        }
        if (!plugin.rooms().join(args[1], (Player) sender)) {
            Msg.send(sender, "&c无法加入房间 " + args[1] + "。");
        }
    }

    private void list(CommandSender sender) {
        if (plugin.rooms().all().isEmpty()) {
            Msg.send(sender, "&7当前没有房间。用 /ds create 或 /ds menu 开房。");
            return;
        }
        Msg.send(sender, "&6房间列表：");
        for (Room room : plugin.rooms().all()) {
            String mode = room.mode() == RoomMode.SOLO ? "单人" : "团队" + room.teamCount() + "队";
            Msg.send(sender, "&e" + room.id() + " &7- " + mode + " 人数=" + room.participants().size()
                    + " 阶段=" + room.phase());
        }
    }

    private void stats(CommandSender sender, String[] args) {
        Player target;
        if (args.length > 1) {
            target = Bukkit.getPlayerExact(args[1]);
            if (target == null) {
                Msg.send(sender, "&c玩家不在线。");
                return;
            }
        } else if (sender instanceof Player player) {
            target = player;
        } else {
            Msg.send(sender, "&c用法：/ds stats <玩家>");
            return;
        }
        Msg.send(sender, "&6" + target.getName() + " &7对局 &e" + plugin.stats().games(target.getUniqueId())
                + " &7胜场 &e" + plugin.stats().wins(target.getUniqueId())
                + " &7击杀 &e" + plugin.stats().kills(target.getUniqueId()));
    }

    /** 街机派对专用：join 自动创建/加入同一间房；start 由控制台直接开局。 */
    private void party(CommandSender sender, String[] args) {
        if (args.length < 2) {
            Msg.send(sender, "&c用法：/ds party join|start");
            return;
        }
        String action = args[1].toLowerCase(Locale.ROOT);
        if (action.equals("join")) {
            if (!requirePlayer(sender) || !requireUse(sender)) {
                return;
            }
            Player player = (Player) sender;
            Room current = plugin.rooms().roomOf(player);
            if (current != null && current.isParty() && current.phase() != Room.Phase.WAITING) {
                plugin.rooms().leave(player, false);
            }
            Room room = plugin.rooms().partyRoom();
            if (room != null && System.currentTimeMillis() - room.createdAt() > 30_000L) {
                // 上一轮派对遗留的等待房间：安静关掉，避免把新一轮玩家塞进旧房间
                room.abandonQuietly();
                room = null;
            }
            if (room == null) {
                try {
                    room = plugin.rooms().create(RoomMode.SOLO, 0, player, true);
                } catch (IllegalStateException ex) {
                    Msg.send(sender, "&c" + ex.getMessage());
                    ArcadeBridge.aborted("deathswap");
                    return;
                }
            }
            if (!plugin.rooms().join(room.id(), player)) {
                Msg.send(sender, "&c加入死亡交换失败。");
            }
            return;
        }
        if (action.equals("start")) {
            Room room = plugin.rooms().partyRoom();
            if (room == null) {
                ArcadeBridge.aborted("deathswap");
                return;
            }
            room.partyStart();
            return;
        }
        Msg.send(sender, "&c用法：/ds party join|start");
    }

    private void admin(CommandSender sender, String[] args) {        if (!sender.hasPermission("deathswap.admin")) {
            Msg.send(sender, "&c你没有权限。");
            return;
        }
        if (args.length < 2) {
            Msg.send(sender, "&c用法：/ds admin reload | stop <房间号>");
            return;
        }
        String action = args[1].toLowerCase(Locale.ROOT);
        if (action.equals("reload")) {
            plugin.reloadAll();
            Msg.send(sender, "&a配置已重载。");
            return;
        }
        if (action.equals("stop")) {
            if (args.length < 3) {
                Msg.send(sender, "&c用法：/ds admin stop <房间号>");
                return;
            }
            Room room = plugin.rooms().byId(args[2]);
            if (room == null) {
                Msg.send(sender, "&c房间不存在。");
                return;
            }
            room.forceStop("&7管理员关闭了房间。");
            Msg.send(sender, "&a已关闭房间 " + room.id() + "。");
            return;
        }
        Msg.send(sender, "&c用法：/ds admin reload | stop <房间号>");
    }

    private void help(CommandSender sender, String label) {
        Msg.send(sender, "&6死亡交换命令：");
        Msg.send(sender, "&e/" + label + " menu &7- 打开房间菜单");
        Msg.send(sender, "&e/" + label + " create solo &7- 创建单人房");
        Msg.send(sender, "&e/" + label + " create team <2-4> &7- 创建团队房");
        Msg.send(sender, "&e/" + label + " join <房间号> &7- 加入房间");
        Msg.send(sender, "&e/" + label + " start &7- 房主开始游戏");
        Msg.send(sender, "&e/" + label + " leave &7- 离开房间");
        Msg.send(sender, "&e/" + label + " list &7- 房间列表");
        Msg.send(sender, "&e/" + label + " stats [玩家] &7- 查看战绩");
        Msg.send(sender, "&e/" + label + " party join|start &7- 街机派对专用");
        if (sender.hasPermission("deathswap.admin")) {
            Msg.send(sender, "&e/" + label + " admin reload|stop <房间号> &7- 管理员命令");
        }
    }

    private boolean requirePlayer(CommandSender sender) {
        if (!(sender instanceof Player)) {
            Msg.send(sender, "&c这个命令只能由玩家执行。");
            return false;
        }
        return true;
    }

    private boolean requireUse(CommandSender sender) {
        if (!sender.hasPermission("deathswap.use")) {
            Msg.send(sender, "&c你没有权限使用死亡交换。");
            return false;
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            for (String sub : List.of("menu", "create", "join", "start", "leave", "list", "stats", "party", "help")) {
                if (sub.startsWith(args[0].toLowerCase(Locale.ROOT))) {
                    out.add(sub);
                }
            }
            if (sender.hasPermission("deathswap.admin") && "admin".startsWith(args[0].toLowerCase(Locale.ROOT))) {
                out.add("admin");
            }
        } else if (args.length == 2) {
            String sub = args[0].toLowerCase(Locale.ROOT);
            if (sub.equals("create")) {
                for (String mode : List.of("solo", "team")) {
                    if (mode.startsWith(args[1].toLowerCase(Locale.ROOT))) {
                        out.add(mode);
                    }
                }
            } else if (sub.equals("join") || (sub.equals("admin") && args[1].equalsIgnoreCase("stop"))) {
                for (String id : plugin.rooms().ids()) {
                    if (id.toLowerCase(Locale.ROOT).startsWith(args[1].toLowerCase(Locale.ROOT))) {
                        out.add(id);
                    }
                }
            } else if (sub.equals("admin")) {
                for (String option : List.of("reload", "stop")) {
                    if (option.startsWith(args[1].toLowerCase(Locale.ROOT))) {
                        out.add(option);
                    }
                }
            } else if (sub.equals("stats")) {
                for (Player player : Bukkit.getOnlinePlayers()) {
                    if (player.getName().toLowerCase(Locale.ROOT).startsWith(args[1].toLowerCase(Locale.ROOT))) {
                        out.add(player.getName());
                    }
                }
            } else if (sub.equals("party")) {
                for (String option : List.of("join", "start")) {
                    if (option.startsWith(args[1].toLowerCase(Locale.ROOT))) {
                        out.add(option);
                    }
                }
            }
        } else if (args.length == 3) {
            if (args[0].equalsIgnoreCase("create") && args[1].equalsIgnoreCase("team")) {
                for (String count : List.of("2", "3", "4")) {
                    if (count.startsWith(args[2])) {
                        out.add(count);
                    }
                }
            } else if (args[0].equalsIgnoreCase("admin") && args[1].equalsIgnoreCase("stop")) {
                for (String id : plugin.rooms().ids()) {
                    if (id.toLowerCase(Locale.ROOT).startsWith(args[2].toLowerCase(Locale.ROOT))) {
                        out.add(id);
                    }
                }
            }
        }
        return out;
    }
}
