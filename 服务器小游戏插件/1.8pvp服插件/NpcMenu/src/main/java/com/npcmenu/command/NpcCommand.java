package com.npcmenu.command;

import com.npcmenu.NpcMenuPlugin;
import com.npcmenu.data.NpcData;
import com.npcmenu.npc.Skin;
import com.npcmenu.menu.NpcEditGui;
import com.npcmenu.menu.NpcListGui;
import com.npcmenu.util.Text;
import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * /npc 指令。
 */
public class NpcCommand implements CommandExecutor, TabCompleter {

    private static final List<String> SUB = Arrays.asList("help", "list", "create", "delete", "edit", "tp", "tphere",
            "info", "name", "skin", "skinclear", "menu", "cmd", "holo", "perm", "cooldown", "look", "reload");

    private final NpcMenuPlugin plugin;

    public NpcCommand(NpcMenuPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("npcmenu.admin")) {
            plugin.getMsg().send(sender, "no-permission");
            return true;
        }
        if (args.length == 0) {
            help(sender);
            return true;
        }
        String sub = args[0].toLowerCase(Locale.ROOT);

        if (sub.equals("reload")) {
            plugin.reloadAll();
            plugin.getMsg().send(sender, "reloaded");
            return true;
        }
        if (sub.equals("list")) {
            list(sender);
            return true;
        }
        if (sub.equals("help")) {
            help(sender);
            return true;
        }

        Player player = sender instanceof Player ? (Player) sender : null;

        if (sub.equals("create")) {
            if (!needPlayer(sender)) {
                return true;
            }
            if (args.length < 2) {
                usage(sender, "/npc create <id>");
                return true;
            }
            String id = args[1].trim();
            if (Text.validId(id) == null) {
                plugin.getMsg().send(sender, "invalid-id");
                return true;
            }
            if (plugin.getNpcManager().exists(id)) {
                plugin.getMsg().send(sender, "npc-exists", "id", id);
                return true;
            }
            NpcData npc = plugin.getNpcManager().create(id, player.getLocation());
            if (args.length > 2) {
                StringBuilder name = new StringBuilder();
                for (int i = 2; i < args.length; i++) {
                    if (name.length() > 0) {
                        name.append(' ');
                    }
                    name.append(args[i]);
                }
                npc.name = name.toString();
                plugin.getNpcManager().changed(npc);
            }
            plugin.getMsg().send(sender, "npc-created", "id", npc.id);
            return true;
        }

        if (sub.equals("edit")) {
            if (!needPlayer(sender)) {
                return true;
            }
            if (args.length >= 2) {
                NpcData npc = require(sender, args[1]);
                if (npc == null) {
                    return true;
                }
                new NpcEditGui(plugin, player, npc).open();
            } else {
                new NpcListGui(plugin, player, 0).open();
            }
            return true;
        }

        if (sub.equals("delete")) {
            if (args.length < 2) {
                usage(sender, "/npc delete <id>");
                return true;
            }
            NpcData npc = require(sender, args[1]);
            if (npc == null) {
                return true;
            }
            plugin.getNpcManager().delete(npc);
            plugin.getMsg().send(sender, "npc-deleted", "id", npc.id);
            return true;
        }

        if (args.length < 2) {
            usage(sender, "/npc " + sub + " <id>");
            return true;
        }
        NpcData npc = require(sender, args[1]);
        if (npc == null) {
            return true;
        }

        if (sub.equals("tp")) {
            if (!needPlayer(sender)) {
                return true;
            }
            player.teleport(npc.toLocation());
            plugin.getMsg().send(sender, "npc-teleported", "id", npc.id);
        } else if (sub.equals("tphere")) {
            if (!needPlayer(sender)) {
                return true;
            }
            npc.setLocation(player.getLocation());
            plugin.getNpcManager().changed(npc);
            plugin.getMsg().send(sender, "npc-moved", "id", npc.id);
        } else if (sub.equals("info")) {
            info(sender, npc);
        } else if (sub.equals("name")) {
            if (args.length < 3) {
                usage(sender, "/npc name <id> <名字>");
                return true;
            }
            npc.name = join(args, 2);
            plugin.getNpcManager().changed(npc);
            plugin.getMsg().send(sender, "npc-renamed", "id", npc.id, "name", npc.name);
            if (npc.nameTrimmed()) {
                plugin.getMsg().send(sender, "npc-name-too-long");
            }
        } else if (sub.equals("skin")) {
            if (args.length < 3) {
                usage(sender, "/npc skin <id> <正版玩家名>  |  /npc skin <id> value <textures> [signature]");
                return true;
            }
            if (args[2].equalsIgnoreCase("value")) {
                if (args.length < 4) {
                    usage(sender, "/npc skin <id> value <textures> [signature]");
                    return true;
                }
                npc.skinName = "";
                npc.skinValue = args[3];
                npc.skinSignature = args.length > 4 ? args[4] : "";
                plugin.getNpcManager().changed(npc);
                plugin.getMsg().send(sender, "skin-set", "id", npc.id);
            } else {
                String name = args[2];
                plugin.getMsg().send(sender, "skin-fetching", "name", name);
                plugin.getSkinFetcher().fetch(name, false, new Consumer<Skin>() {
                    @Override
                    public void accept(Skin skin) {
                        if (skin == null || !skin.isComplete()) {
                            plugin.getMsg().send(sender, "skin-failed", "name", name);
                            return;
                        }
                        npc.skinName = skin.name;
                        npc.skinValue = skin.value;
                        npc.skinSignature = skin.signature;
                        plugin.getNpcManager().changed(npc);
                        plugin.getMsg().send(sender, "skin-fetched", "id", npc.id, "name", skin.name);
                    }
                });
            }
        } else if (sub.equals("skinclear")) {
            npc.skinName = "";
            npc.skinValue = "";
            npc.skinSignature = "";
            plugin.getNpcManager().changed(npc);
            plugin.getMsg().send(sender, "skin-cleared", "id", npc.id);
        } else if (sub.equals("menu")) {
            if (args.length < 3) {
                usage(sender, "/npc menu <id> <菜单id|none>");
                return true;
            }
            if (args[2].equalsIgnoreCase("none") || args[2].equalsIgnoreCase("clear")) {
                npc.menu = "";
                plugin.getNpcManager().changed(npc);
                plugin.getMsg().send(sender, "menu-unbound", "id", npc.id);
            } else if (plugin.getMenuService().exists(args[2])) {
                npc.menu = plugin.getMenuService().get(args[2]).id;
                plugin.getNpcManager().changed(npc);
                plugin.getMsg().send(sender, "menu-bound", "id", npc.id, "menu", npc.menu);
            } else {
                plugin.getMsg().send(sender, "menu-not-found", "id", args[2]);
            }
        } else if (sub.equals("cmd")) {
            commands(sender, npc, args);
        } else if (sub.equals("holo")) {
            hologram(sender, npc, args);
        } else if (sub.equals("perm")) {
            if (args.length < 3) {
                usage(sender, "/npc perm <id> <权限节点|none>");
                return true;
            }
            npc.permission = args[2].equalsIgnoreCase("none") ? "" : args[2];
            plugin.getNpcManager().changed(npc);
            plugin.getMsg().send(sender, "saved");
        } else if (sub.equals("cooldown")) {
            if (args.length < 3) {
                usage(sender, "/npc cooldown <id> <秒>");
                return true;
            }
            double seconds = Text.toDouble(args[2], -1);
            if (seconds < 0) {
                plugin.getMsg().send(sender, "invalid-number");
                return true;
            }
            npc.cooldown = (long) (seconds * 1000);
            plugin.getNpcManager().changed(npc);
            plugin.getMsg().send(sender, "saved");
        } else if (sub.equals("look")) {
            npc.lookClose = !npc.lookClose;
            plugin.getNpcManager().changed(npc);
            plugin.getMsg().send(sender, "saved");
        } else {
            help(sender);
        }
        return true;
    }

    private void commands(CommandSender player, NpcData npc, String[] args) {
        String side = args.length >= 3 ? args[2].toLowerCase(Locale.ROOT) : "right";
        if (!side.equals("left") && !side.equals("right")) {
            usage(player, "/npc cmd <id> <left|right> <add|remove|list|clear> [内容]");
            return;
        }
        List<String> list = side.equals("left") ? npc.leftCommands : npc.commands;
        String action = args.length >= 4 ? args[3].toLowerCase(Locale.ROOT) : "list";
        if (action.equals("add")) {
            if (args.length < 5) {
                usage(player, "/npc cmd <id> " + side + " add <内容>");
                return;
            }
            list.add(join(args, 4));
            plugin.getNpcManager().changed(npc);
            plugin.getMsg().send(player, "command-added");
        } else if (action.equals("remove")) {
            if (args.length < 5) {
                usage(player, "/npc cmd <id> " + side + " remove <序号>");
                return;
            }
            int index = Text.toInt(args[4], 0) - 1;
            if (index < 0 || index >= list.size()) {
                plugin.getMsg().send(player, "invalid-number");
                return;
            }
            list.remove(index);
            plugin.getNpcManager().changed(npc);
            plugin.getMsg().send(player, "command-removed");
        } else if (action.equals("clear")) {
            list.clear();
            plugin.getNpcManager().changed(npc);
            plugin.getMsg().send(player, "saved");
        } else {
            player.sendMessage(Text.color("&7===== " + side + " 指令 ({count}) =====".replace("{count}", String.valueOf(list.size()))));
            int i = 1;
            for (String line : list) {
                player.sendMessage(Text.color("&f" + (i++) + ". &7" + line));
            }
            if (list.isEmpty()) {
                player.sendMessage(Text.color("&8（空）"));
            }
        }
    }

    private void hologram(CommandSender player, NpcData npc, String[] args) {
        String action = args.length >= 3 ? args[2].toLowerCase(Locale.ROOT) : "list";
        if (action.equals("add")) {
            if (args.length < 4) {
                usage(player, "/npc holo <id> add <文字...>");
                return;
            }
            npc.hologram.add(join(args, 3));
            plugin.getNpcManager().changed(npc);
            plugin.getMsg().send(player, "saved");
        } else if (action.equals("remove")) {
            if (args.length < 4) {
                usage(player, "/npc holo <id> remove <序号>");
                return;
            }
            int index = Text.toInt(args[3], 0) - 1;
            if (index < 0 || index >= npc.hologram.size()) {
                plugin.getMsg().send(player, "invalid-number");
                return;
            }
            npc.hologram.remove(index);
            plugin.getNpcManager().changed(npc);
            plugin.getMsg().send(player, "saved");
        } else if (action.equals("clear")) {
            npc.hologram.clear();
            plugin.getNpcManager().changed(npc);
            plugin.getMsg().send(player, "saved");
        } else {
            player.sendMessage(Text.color("&7===== 全息文字 ({count}) =====".replace("{count}", String.valueOf(npc.hologram.size()))));
            int i = 1;
            for (String line : npc.hologram) {
                player.sendMessage(Text.color("&f" + (i++) + ". &7" + line));
            }
            if (npc.hologram.isEmpty()) {
                player.sendMessage(Text.color("&8（空）"));
            }
        }
    }

    private void info(CommandSender player, NpcData npc) {
        player.sendMessage(Text.color("&7===== NPC &f" + npc.id + " &7====="));
        player.sendMessage(Text.color("&7名字: &f" + npc.name));
        player.sendMessage(Text.color("&7位置: &f" + npc.world + " " + Math.round(npc.x) + ", "
                + Math.round(npc.y) + ", " + Math.round(npc.z)));
        player.sendMessage(Text.color("&7菜单: &f" + (npc.menu.isEmpty() ? "无" : npc.menu)));
        player.sendMessage(Text.color("&7皮肤: &f" + (npc.hasSkin() ? "有" : "无")));
        player.sendMessage(Text.color("&7右键指令: &f" + npc.commands.size() + " &7条，左键指令: &f" + npc.leftCommands.size() + " &7条"));
        player.sendMessage(Text.color("&7全息: &f" + npc.hologram.size() + " &7行，冷却: &f" + (npc.cooldown / 1000.0D) + " &7秒"));
        player.sendMessage(Text.color("&7权限: &f" + (npc.permission.isEmpty() ? "无" : npc.permission)));
    }

    private NpcData require(CommandSender player, String id) {
        NpcData npc = plugin.getNpcManager().byId(id);
        if (npc == null) {
            plugin.getMsg().send(player, "npc-not-found", "id", id);
        }
        return npc;
    }

    /** 少数指令需要玩家（位置/图形界面），其余控制台也能用。 */
    private boolean needPlayer(CommandSender sender) {
        if (sender instanceof Player) {
            return true;
        }
        plugin.getMsg().send(sender, "player-only");
        return false;
    }

    private void help(CommandSender sender) {
        sender.sendMessage(Text.color("&8&m----- &bNpcMenu NPC &8&m-----"));
        sender.sendMessage(Text.color("&f/npc list &7- 查看所有 NPC"));
        sender.sendMessage(Text.color("&f/npc create <id> [名字] &7- 创建 NPC"));
        sender.sendMessage(Text.color("&f/npc delete <id> &7- 删除 NPC"));
        sender.sendMessage(Text.color("&f/npc edit [id] &7- 打开图形编辑界面"));
        sender.sendMessage(Text.color("&f/npc tp <id> &7- 传送到 NPC"));
        sender.sendMessage(Text.color("&f/npc tphere <id> &7- 把 NPC 移到自己身边"));
        sender.sendMessage(Text.color("&f/npc name <id> <名字> &7- 改名（支持颜色）"));
        sender.sendMessage(Text.color("&f/npc skin <id> <正版名> &7- 皮肤，或 &f/npc skin <id> value <数据> [签名]"));
        sender.sendMessage(Text.color("&f/npc menu <id> <菜单|none> &7- 绑定右键菜单"));
        sender.sendMessage(Text.color("&f/npc cmd <id> <left|right> add|remove|list|clear ... &7- 点击指令"));
        sender.sendMessage(Text.color("&f/npc holo <id> add|remove|list|clear ... &7- 头顶全息文字"));
        sender.sendMessage(Text.color("&f/npc perm <id> <节点|none> &7- 点击权限"));
        sender.sendMessage(Text.color("&f/npc cooldown <id> <秒> &7- 点击冷却"));
        sender.sendMessage(Text.color("&f/npc look <id> &7- 切换靠近时看向玩家"));
        sender.sendMessage(Text.color("&f/npc reload &7- 重载配置与数据"));
        sender.sendMessage(Text.color("&8指令前缀: &7[player] [console] [message] [broadcast] [sound] [open] [close]"));
    }

    private void list(CommandSender sender) {
        List<NpcData> npcs = new ArrayList<NpcData>(plugin.getNpcManager().all());
        if (npcs.isEmpty()) {
            plugin.getMsg().send(sender, "npc-list-empty");
            return;
        }
        plugin.getMsg().sendRaw(sender, plugin.getMsg().raw("npc-list-header", "count", String.valueOf(npcs.size())));
        for (NpcData npc : npcs) {
            plugin.getMsg().sendRaw(sender, plugin.getMsg().raw("npc-list-line",
                    "id", npc.id,
                    "world", npc.world,
                    "x", String.valueOf(Math.round(npc.x)),
                    "y", String.valueOf(Math.round(npc.y)),
                    "z", String.valueOf(Math.round(npc.z)),
                    "menu", npc.menu.isEmpty() ? "无" : npc.menu));
        }
    }

    private void usage(CommandSender sender, String usage) {
        plugin.getMsg().send(sender, "usage", "usage", usage);
    }

    static String join(String[] args, int from) {
        StringBuilder builder = new StringBuilder();
        for (int i = from; i < args.length; i++) {
            if (builder.length() > 0) {
                builder.append(' ');
            }
            builder.append(args[i]);
        }
        return builder.toString();
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> result = new ArrayList<String>();
        if (args.length == 1) {
            for (String sub : SUB) {
                if (sub.startsWith(args[0].toLowerCase(Locale.ROOT))) {
                    result.add(sub);
                }
            }
            return result;
        }
        if (args.length == 2) {
            for (String id : plugin.getNpcManager().ids()) {
                if (id.toLowerCase(Locale.ROOT).startsWith(args[1].toLowerCase(Locale.ROOT))) {
                    result.add(id);
                }
            }
            return result;
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        if (args.length == 3) {
            if (sub.equals("cmd")) {
                result.add("right");
                result.add("left");
            } else if (sub.equals("menu")) {
                for (com.npcmenu.data.MenuData menu : plugin.getMenuService().all()) {
                    result.add(menu.id);
                }
            } else if (sub.equals("holo")) {
                result.add("add");
                result.add("remove");
                result.add("list");
                result.add("clear");
            }
        } else if (args.length == 4 && sub.equals("cmd")) {
            result.add("add");
            result.add("remove");
            result.add("list");
            result.add("clear");
        }
        return result;
    }
}
