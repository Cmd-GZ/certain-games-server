package com.blockedcombat;

import com.hub.util.Chat;
import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/** /bc 命令（别名 /kbg）。 */
public class BlockedCombatCommand implements CommandExecutor, TabCompleter {

    private final BlockedCombatPlugin plugin;
    private final Map<UUID, String> editing = new LinkedHashMap<>();

    public BlockedCombatCommand(BlockedCombatPlugin plugin) {
        this.plugin = plugin;
    }

    private boolean isAdmin(Player p) {
        return p.isOp() || p.hasPermission("bc.admin");
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        BlockedCombatManager m = plugin.getManager();
        boolean admin = sender instanceof Player p ? isAdmin(p) : true;
        if (args.length == 0) {
            help(sender);
            return true;
        }
        String sub = args[0].toLowerCase();
        switch (sub) {
            case "create" -> {
                if (!admin) { noPerm(sender); return true; }
                if (args.length < 2) { Chat.send(sender, "&c用法：/bc create <场名>"); return true; }
                if (m.createArena(args[1])) {
                    if (sender instanceof Player p) {
                        editing.put(p.getUniqueId(), args[1]);
                    }
                    Chat.send(sender, "&a已创建 &e" + args[1] + "&a。下一步：/bc pos1、/bc pos2、/bc spawn auto 4、/bc lobby、/bc build。");
                } else {
                    Chat.send(sender, "&c场已存在，或场名不合法（1~20 个中英文/数字/下划线/短横线）。");
                }
                return true;
            }
            case "remove" -> {
                if (!admin) { noPerm(sender); return true; }
                if (args.length < 2) { Chat.send(sender, "&c用法：/bc remove <场名>"); return true; }
                if (m.removeArena(args[1])) {
                    Chat.send(sender, "&a已删除场 &e" + args[1] + "&a。");
                } else {
                    Chat.send(sender, "&c删除失败：场不存在、有人在场中，或正在生成/对局。");
                }
                return true;
            }
            case "rename" -> {
                if (!admin) { noPerm(sender); return true; }
                if (args.length < 3) { Chat.send(sender, "&c用法：/bc rename <旧场名> <新场名>"); return true; }
                if (m.renameArena(args[1], args[2])) {
                    for (Map.Entry<UUID, String> e : editing.entrySet()) {
                        if (e.getValue().equals(args[1])) {
                            e.setValue(args[2]);
                        }
                    }
                    Chat.send(sender, "&a已将场 &e" + args[1] + "&a 改名为 &e" + args[2] + "&a。");
                } else {
                    Chat.send(sender, "&c改名失败：场不存在、新场名不合法/重复，或有人在场中。");
                }
                return true;
            }
            case "edit" -> {
                if (!admin) { noPerm(sender); return true; }
                if (args.length < 2) { Chat.send(sender, "&c用法：/bc edit <场名>"); return true; }
                if (m.getArena(args[1]) == null) { Chat.send(sender, "&c场不存在。"); return true; }
                if (sender instanceof Player p) {
                    editing.put(p.getUniqueId(), args[1]);
                }
                Chat.send(sender, "&a已进入 &e" + args[1] + "&a 编辑。");
                return true;
            }
            case "pos1" -> {
                if (!admin) { noPerm(sender); return true; }
                if (!(sender instanceof Player p)) return true;
                BlockedCombatArena a = editing(p);
                if (a == null) return true;
                if (a.getPos2() != null && !a.getPos2().getWorld().equals(p.getWorld())) {
                    Chat.send(sender, "&c两个对角必须在同一个世界。");
                    return true;
                }
                a.setPos1(p.getLocation());
                m.saveAll();
                Chat.send(sender, "&a对角 1：&e" + shortLoc(p.getLocation()) + "&a。再设 &e/bc pos2&a。");
                return true;
            }
            case "pos2" -> {
                if (!admin) { noPerm(sender); return true; }
                if (!(sender instanceof Player p)) return true;
                BlockedCombatArena a = editing(p);
                if (a == null) return true;
                if (a.getPos1() != null && !a.getPos1().getWorld().equals(p.getWorld())) {
                    Chat.send(sender, "&c两个对角必须在同一个世界。");
                    return true;
                }
                a.setPos2(p.getLocation());
                m.saveAll();
                Chat.send(sender, "&a对角 2：&e" + shortLoc(p.getLocation()) + "&a。区域 &e"
                        + (a.maxX() - a.minX() + 1) + "×" + (a.maxY() - a.minY() + 1) + "×"
                        + (a.maxZ() - a.minZ() + 1) + "&a（&e" + a.volume() + "&a 格）。");
                return true;
            }
            case "lobby" -> {
                if (!admin) { noPerm(sender); return true; }
                if (!(sender instanceof Player p)) return true;
                BlockedCombatArena a = editing(p);
                if (a == null) return true;
                a.setLobby(p.getLocation());
                m.saveAll();
                Chat.send(sender, "&a等待点已设为 &e" + shortLoc(p.getLocation()) + "&a。");
                return true;
            }
            case "spectator" -> {
                if (!admin) { noPerm(sender); return true; }
                if (!(sender instanceof Player p)) return true;
                BlockedCombatArena a = editing(p);
                if (a == null) return true;
                a.setSpectator(p.getLocation());
                m.saveAll();
                Chat.send(sender, "&a观战落点已设为 &e" + shortLoc(p.getLocation())
                        + "&a（不设则默认在区域上方 8 格）。");
                return true;
            }
            case "spawn" -> {
                if (!admin) { noPerm(sender); return true; }
                if (args.length < 2) { Chat.send(sender, "&c用法：/bc spawn add|auto <数量>|clear|list"); return true; }
                BlockedCombatArena a = editing(sender);
                if (a == null) return true;
                String action = args[1].toLowerCase();
                switch (action) {
                    case "add" -> {
                        if (!(sender instanceof Player p)) return true;
                        String error = m.addSpawn(a, p.getLocation());
                        if (error != null) {
                            Chat.send(sender, "&c" + error);
                        } else {
                            Chat.send(sender, "&a已添加出生点（共 &e" + a.getSpawns().size() + "&a 个）。");
                        }
                        return true;
                    }
                    case "auto" -> {
                        if (!(sender instanceof Player p)) return true;
                        int count = 4;
                        if (args.length >= 3) {
                            try {
                                count = Integer.parseInt(args[2]);
                            } catch (NumberFormatException ex) {
                                Chat.send(sender, "&c数量要是数字。");
                                return true;
                            }
                        }
                        if (count < 1 || count > 16) {
                            Chat.send(sender, "&c数量需在 1~16 之间。");
                            return true;
                        }
                        List<Location> generated = m.autoSpawns(a, count, p.getLocation().getBlockY());
                        List<Location> accepted = new ArrayList<>();
                        for (Location loc : generated) {
                            if (!BlockedCombatManager.tooCloseToAny(loc, accepted)) {
                                accepted.add(loc);
                            }
                        }
                        if (accepted.isEmpty()) {
                            Chat.send(sender, "&c自动生成失败：区域太小，请扩大区域或手动 /bc spawn add。");
                            return true;
                        }
                        a.getSpawns().clear();
                        a.getSpawns().addAll(accepted);
                        a.setBuilt(false);
                        m.saveAll();
                        Chat.send(sender, "&a已生成 &e" + accepted.size() + "&a 个出生点（Y=&e"
                                + p.getLocation().getBlockY() + "&a）。确认位置后 /bc build 生成预览。");
                        return true;
                    }
                    case "clear" -> {
                        a.getSpawns().clear();
                        a.setBuilt(false);
                        m.saveAll();
                        Chat.send(sender, "&a已清空出生点。");
                        return true;
                    }
                    case "list" -> {
                        Chat.send(sender, "&6" + a.getName() + " 的出生点（&e" + a.getSpawns().size() + "&6 个）：");
                        for (int i = 0; i < a.getSpawns().size(); i++) {
                            Chat.send(sender, "&7" + (i + 1) + ". &f" + shortLoc(a.getSpawns().get(i)));
                        }
                        return true;
                    }
                    default -> {
                        Chat.send(sender, "&c用法：/bc spawn add|auto <数量>|clear|list");
                        return true;
                    }
                }
            }
            case "mode" -> {
                if (!admin) { noPerm(sender); return true; }
                if (args.length < 2) { Chat.send(sender, "&c用法：/bc mode team|ffa"); return true; }
                BlockedCombatArena a = editing(sender);
                if (a == null) return true;
                if (args[1].equalsIgnoreCase("team")) {
                    a.setMode(BlockedCombatArena.Mode.TEAM);
                } else if (args[1].equalsIgnoreCase("ffa")) {
                    a.setMode(BlockedCombatArena.Mode.FFA);
                } else {
                    Chat.send(sender, "&c模式只能是 team 或 ffa。");
                    return true;
                }
                m.saveAll();
                Chat.send(sender, "&a模式已设为 &e" + a.getMode() + "&a。");
                return true;
            }
            case "teams" -> {
                if (!admin) { noPerm(sender); return true; }
                if (args.length < 2) { Chat.send(sender, "&c用法：/bc teams <2-4>"); return true; }
                BlockedCombatArena a = editing(sender);
                if (a == null) return true;
                int n;
                try {
                    n = Integer.parseInt(args[1]);
                } catch (NumberFormatException ex) {
                    Chat.send(sender, "&c请输入 2~4 的数字。");
                    return true;
                }
                if (n < 2 || n > 4) {
                    Chat.send(sender, "&c队伍数需在 2~4 之间。");
                    return true;
                }
                a.setTeams(n);
                m.saveAll();
                Chat.send(sender, "&a队伍模式最多 &e" + n + "&a 队（人数少时会自动减少）。");
                return true;
            }
            case "build" -> {
                if (!admin) { noPerm(sender); return true; }
                if (!(sender instanceof Player p)) return true;
                BlockedCombatArena a = editing(p);
                if (a == null) return true;
                m.buildPreview(p, a);
                return true;
            }
            case "save" -> {
                if (!admin) { noPerm(sender); return true; }
                BlockedCombatArena a = editing(sender);
                if (a == null) return true;
                m.saveAll();
                Chat.send(sender, "&a场 &e" + a.getName() + "&a 已保存到 config.yml。");
                return true;
            }
            case "start" -> {
                if (!admin) { noPerm(sender); return true; }
                Player player = sender instanceof Player p ? p : null;
                String arenaName;
                if (args.length >= 2) {
                    arenaName = args[1];
                } else if (player != null) {
                    BlockedCombatArena a = editing(player);
                    if (a == null) return true;
                    arenaName = a.getName();
                } else {
                    Chat.send(sender, "&c控制台启动需要指定场地：/bc start <场名>");
                    return true;
                }
                m.start(player, arenaName);
                return true;
            }
            case "stop" -> {
                if (!admin) { noPerm(sender); return true; }
                String arenaName = args.length >= 2 ? args[1]
                        : (sender instanceof Player p ? editingName(p) : null);
                if (arenaName == null) {
                    Chat.send(sender, "&c用法：/bc stop <场名>");
                    return true;
                }
                BlockedCombatArena a = m.getArena(arenaName);
                if (a == null) {
                    Chat.send(sender, "&c场不存在。");
                    return true;
                }
                if (m.stop(a)) {
                    Chat.send(sender, "&a已强制结束 &e" + a.getName() + "&a 的对局。");
                } else {
                    Chat.send(sender, "&c该场没有正在进行的对局。");
                }
                return true;
            }
            case "join" -> {
                if (args.length < 2) { Chat.send(sender, "&c用法：/bc join <场名>"); return true; }
                if (!(sender instanceof Player p)) return true;
                m.join(p, args[1]);
                return true;
            }
            case "leave" -> {
                if (!(sender instanceof Player p)) return true;
                m.leave(p);
                return true;
            }
            case "list" -> {
                if (m.getArenas().isEmpty()) {
                    Chat.send(sender, "&7暂无场。");
                    return true;
                }
                for (BlockedCombatArena a : m.getArenas().values()) {
                    Chat.send(sender, "&e" + a.getName() + " &f[" + a.getState().name() + "] "
                            + (a.isReady() ? "&a已建好" : "&c未建好")
                            + " &7" + a.getPlayers().size() + "人 &7模式=" + a.getMode()
                            + " 出生点=" + a.getSpawns().size()
                            + (a.isFilling() ? " &6生成中" : ""));
                }
                return true;
            }
            case "stats" -> {
                if (!(sender instanceof Player p)) {
                    Chat.send(sender, "&c该命令需要玩家执行。");
                    return true;
                }
                if (args.length >= 2 && args[1].equalsIgnoreCase("reset")) {
                    if (!admin) { noPerm(sender); return true; }
                    m.resetStats();
                    Chat.send(sender, "&a已清空全部战绩记录。");
                    return true;
                }
                Player target = p;
                if (args.length >= 2) {
                    target = plugin.getServer().getPlayerExact(args[1]);
                    if (target == null) {
                        Chat.send(sender, "&c玩家不在线。");
                        return true;
                    }
                }
                UUID id = target.getUniqueId();
                Chat.send(sender, "&6" + target.getName() + " 的 " + BlockedCombatManager.GAME + " 战绩："
                        + "&e胜场 &f" + m.getStat("wins", id)
                        + " &6击杀 &f" + m.getStat("kills", id)
                        + " &6死亡 &f" + m.getStat("deaths", id)
                        + " &6局数 &f" + m.getStat("games", id));
                return true;
            }
            case "reload" -> {
                if (!admin) { noPerm(sender); return true; }
                if (m.hasPlayers()) {
                    Chat.send(sender, "&c有玩家在场，不能重载配置。");
                    return true;
                }
                m.reload();
                Chat.send(sender, "&a配置已重新载入（方块池/生命数/时长等即时生效）。");
                return true;
            }
            case "help" -> help(sender);
            default -> Chat.send(sender, "&c未知子命令。");
        }
        return true;
    }

    private String editingName(Player p) {
        return editing.get(p.getUniqueId());
    }

    private BlockedCombatArena editing(Player p) {
        String name = editing.get(p.getUniqueId());
        if (name == null) {
            Chat.send(p, "&c请先 /bc create 或 /bc edit <场名>。");
            return null;
        }
        BlockedCombatArena arena = plugin.getManager().getArena(name);
        if (arena == null) {
            editing.remove(p.getUniqueId());
            Chat.send(p, "&c场已被删除。");
            return null;
        }
        return arena;
    }

    private BlockedCombatArena editing(CommandSender sender) {
        if (!(sender instanceof Player p)) {
            Chat.send(sender, "&c该命令需要玩家执行。");
            return null;
        }
        return editing(p);
    }

    private String shortLoc(Location loc) {
        return loc.getWorld().getName() + " " + loc.getBlockX() + " " + loc.getBlockY() + " " + loc.getBlockZ();
    }

    private void help(CommandSender sender) {
        boolean admin = sender instanceof Player p ? isAdmin(p) : true;
        Chat.send(sender, "&6====== 惊天矿工团 /bc ======");
        Chat.send(sender, "&e/bc join <场名>&f 加入  &e/bc leave&f 离开  &e/bc list&f 场列表  &e/bc stats [玩家]&f 战绩");
        if (admin) {
            Chat.send(sender, "&6-- OP 建场 --");
            Chat.send(sender, "&e/bc create <场名>&f 创建  &e/bc edit <场名>&f 编辑  &e/bc remove / rename");
            Chat.send(sender, "&e/bc pos1&f / &e/bc pos2&f 框出长方体区域（站在两个对角）");
            Chat.send(sender, "&e/bc spawn auto <数量>&f 环形生成出生点（用你脚下的 Y）  &e/bc spawn add&f 手动加一个  &e/bc spawn clear/list");
            Chat.send(sender, "&e/bc lobby&f 等待点  &e/bc spectator&f 观战落点（可选）");
            Chat.send(sender, "&e/bc mode team|ffa&f 队伍/混战  &e/bc teams <2-4>&f 最多几队");
            Chat.send(sender, "&e/bc build&f 生成随机预览图  &e/bc save&f 保存  &e/bc start [场名]&f 开始  &e/bc stop [场名]&f 强停");
            Chat.send(sender, "&7生命数/时限/方块池/木桶战利品都在 config.yml。");
        }
    }

    private void noPerm(CommandSender sender) {
        Chat.send(sender, "&c只有管理员（OP 或 bc.admin）可以使用。");
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            List<String> subs = new ArrayList<>(List.of("join", "leave", "list", "stats", "help"));
            if (sender instanceof Player p ? isAdmin(p) : true) {
                subs.addAll(List.of("create", "remove", "edit", "rename", "pos1", "pos2", "spawn",
                        "lobby", "spectator", "mode", "teams", "build", "save", "reload", "start", "stop"));
            }
            subs.stream().filter(s -> s.startsWith(args[0].toLowerCase())).forEach(out::add);
        } else if (args.length == 2) {
            if (List.of("join", "edit", "rename", "remove", "start", "stop").contains(args[0].toLowerCase())) {
                out.addAll(plugin.getManager().getArenas().keySet().stream()
                        .filter(n -> n.toLowerCase().startsWith(args[1].toLowerCase()))
                        .collect(Collectors.toList()));
            } else if ("stats".equalsIgnoreCase(args[0])) {
                out.add("reset");
            } else if ("spawn".equalsIgnoreCase(args[0])) {
                for (String s : List.of("add", "auto", "clear", "list")) {
                    if (s.startsWith(args[1].toLowerCase())) {
                        out.add(s);
                    }
                }
            } else if ("mode".equalsIgnoreCase(args[0])) {
                out.addAll(List.of("team", "ffa"));
            }
        } else if (args.length == 3 && "spawn".equalsIgnoreCase(args[0])
                && "auto".equalsIgnoreCase(args[1])) {
            out.addAll(List.of("2", "4", "6", "8"));
        }
        return out;
    }
}
