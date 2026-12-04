package com.npcmenu.command;

import com.npcmenu.NpcMenuPlugin;
import com.npcmenu.data.MenuData;
import com.npcmenu.data.MenuItemData;
import com.npcmenu.data.NpcData;
import com.npcmenu.menu.MenuEditGui;
import com.npcmenu.menu.MenuItemsGui;
import com.npcmenu.menu.MenuListGui;
import com.npcmenu.util.Items;
import com.npcmenu.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * /menu 指令。
 */
public class MenuCommand implements CommandExecutor, TabCompleter {

    private static final List<String> SUB = Arrays.asList("help", "list", "create", "delete", "edit", "open",
            "bind", "title", "size", "permission", "item", "reload");
    private static final List<String> ITEM_SUB = Arrays.asList("material", "name", "lore", "cmd", "perm",
            "amount", "close", "glow", "sound", "remove");

    private final NpcMenuPlugin plugin;

    public MenuCommand(NpcMenuPlugin plugin) {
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
        if (sub.equals("help")) {
            help(sender);
            return true;
        }
        if (sub.equals("list")) {
            list(sender);
            return true;
        }

        Player player = sender instanceof Player ? (Player) sender : null;

        if (sub.equals("create")) {
            if (args.length < 2) {
                usage(sender, "/menu create <id>");
                return true;
            }
            String id = args[1].trim();
            if (Text.validId(id) == null) {
                plugin.getMsg().send(sender, "invalid-id");
                return true;
            }
            if (plugin.getMenuService().exists(id)) {
                plugin.getMsg().send(sender, "menu-exists", "id", id);
                return true;
            }
            MenuData menu = plugin.getMenuService().create(id);
            plugin.getMsg().send(sender, "menu-created", "id", menu.id);
            return true;
        }

        if (sub.equals("open")) {
            if (args.length < 2) {
                usage(sender, "/menu open <id> [玩家]");
                return true;
            }
            MenuData menu = plugin.getMenuService().get(args[1]);
            if (menu == null) {
                plugin.getMsg().send(sender, "menu-not-found", "id", args[1]);
                return true;
            }
            Player target = player;
            if (args.length >= 3) {
                target = Bukkit.getPlayerExact(args[2]);
            }
            if (target == null) {
                plugin.getMsg().send(sender, "player-only");
                return true;
            }
            plugin.getMenuService().open(target, menu, null);
            return true;
        }

        if (sub.equals("edit")) {
            if (player == null) {
                plugin.getMsg().send(sender, "player-only");
                return true;
            }
            if (args.length >= 2) {
                MenuData menu = require(sender, args[1]);
                if (menu != null) {
                    new MenuEditGui(plugin, player, menu).open();
                }
            } else {
                new MenuListGui(plugin, player, 0).open();
            }
            return true;
        }

        if (args.length < 2) {
            usage(sender, "/menu " + sub + " <id>");
            return true;
        }
        MenuData menu = require(sender, args[1]);
        if (menu == null) {
            return true;
        }

        if (sub.equals("delete")) {
            plugin.getMenuService().delete(menu.id);
            plugin.getMsg().send(sender, "menu-deleted", "id", menu.id);
        } else if (sub.equals("bind")) {
            if (args.length < 3) {
                usage(sender, "/menu bind <菜单id> <NPC id>");
                return true;
            }
            NpcData npc = plugin.getNpcManager().byId(args[2]);
            if (npc == null) {
                plugin.getMsg().send(sender, "npc-not-found", "id", args[2]);
                return true;
            }
            npc.menu = menu.id;
            plugin.getNpcManager().changed(npc);
            plugin.getMsg().send(sender, "menu-bound", "id", npc.id, "menu", menu.id);
        } else if (sub.equals("title")) {
            if (args.length < 3) {
                usage(sender, "/menu title <id> <标题...>");
                return true;
            }
            menu.title = NpcCommand.join(args, 2);
            saved(sender, menu);
        } else if (sub.equals("size")) {
            if (args.length < 3) {
                usage(sender, "/menu size <id> <行数1-6|格子9-54>");
                return true;
            }
            int value = Text.toInt(args[2], -1);
            if (value < 1 || value > 54) {
                plugin.getMsg().send(sender, "invalid-number");
                return true;
            }
            menu.size = value <= 6 ? value * 9 : value;
            menu.normalize();
            saved(sender, menu);
        } else if (sub.equals("permission")) {
            if (args.length < 3) {
                usage(sender, "/menu permission <id> <节点|none>");
                return true;
            }
            menu.permission = args[2].equalsIgnoreCase("none") ? "" : args[2];
            saved(sender, menu);
        } else if (sub.equals("item")) {
            item(sender, menu, args);
        } else {
            help(sender);
        }
        return true;
    }

    private void item(CommandSender sender, MenuData menu, String[] args) {
        // 统一用 sender 回消息，控制台也能直接改菜单
        CommandSender player = sender;
        if (args.length < 4) {
            usage(player, "/menu item <菜单id> <槽位> <" + String.join("|", ITEM_SUB) + "> ...");
            return;
        }
        int slot = Text.toInt(args[2], -1);
        if (slot < 0 || slot >= menu.size) {
            plugin.getMsg().send(player, "invalid-number");
            return;
        }
        String action = args[3].toLowerCase(Locale.ROOT);
        MenuItemData item = menu.get(slot);
        if (item == null) {
            if (action.equals("remove")) {
                return;
            }
            item = new MenuItemData(slot);
            item.material = "STONE";
            item.name = "&f新道具";
            menu.put(item);
        }
        if (action.equals("material")) {
            if (args.length < 5) {
                usage(player, "/menu item <id> <槽位> material <材质>");
                return;
            }
            Material material = Items.parseMaterial(args[4]);
            if (material == null) {
                plugin.getMsg().send(player, "invalid-material", "value", args[4]);
                return;
            }
            item.material = args[4].toUpperCase();
            item.data = Items.parseData(args[4], 0);
        } else if (action.equals("name")) {
            item.name = args.length < 5 ? "" : NpcCommand.join(args, 4);
        } else if (action.equals("amount")) {
            int amount = Text.toInt(args.length < 5 ? "" : args[4], -1);
            if (amount < 1 || amount > 64) {
                plugin.getMsg().send(player, "invalid-number");
                return;
            }
            item.amount = amount;
        } else if (action.equals("perm")) {
            item.permission = args.length < 5 || args[4].equalsIgnoreCase("none") ? "" : args[4];
        } else if (action.equals("close")) {
            item.close = true;
        } else if (action.equals("glow")) {
            item.glow = !item.glow;
        } else if (action.equals("sound")) {
            item.sound = args.length < 5 ? "" : args[4].toUpperCase();
        } else if (action.equals("remove")) {
            menu.remove(slot);
            saved(sender, menu);
            plugin.getMsg().send(player, "item-removed", "slot", String.valueOf(slot));
            return;
        } else if (action.equals("lore") || action.equals("cmd")) {
            List<String> list = action.equals("lore") ? item.lore : item.commands;
            String op = args.length >= 5 ? args[4].toLowerCase(Locale.ROOT) : "list";
            if (op.equals("add")) {
                if (args.length < 6) {
                    usage(player, "/menu item <id> <槽位> " + action + " add <内容>");
                    return;
                }
                list.add(NpcCommand.join(args, 5));
            } else if (op.equals("remove")) {
                int index = Text.toInt(args.length < 6 ? "" : args[5], 0) - 1;
                if (index < 0 || index >= list.size()) {
                    plugin.getMsg().send(player, "invalid-number");
                    return;
                }
                list.remove(index);
            } else if (op.equals("clear")) {
                list.clear();
            } else {
                player.sendMessage(Text.color("&7===== " + action + " ====="));
                int i = 1;
                for (String line : list) {
                    player.sendMessage(Text.color("&f" + (i++) + ". &7" + line));
                }
                return;
            }
        } else {
            usage(player, "/menu item <菜单id> <槽位> <" + String.join("|", ITEM_SUB) + "> ...");
            return;
        }
        saved(sender, menu);
    }

    private MenuData require(CommandSender player, String id) {
        MenuData menu = plugin.getMenuService().get(id);
        if (menu == null) {
            plugin.getMsg().send(player, "menu-not-found", "id", id);
        }
        return menu;
    }

    private void saved(CommandSender player, MenuData menu) {
        menu.normalize();
        plugin.getMenuService().save();
        plugin.getMsg().send(player, "saved");
    }

    private void list(CommandSender sender) {
        List<MenuData> menus = new ArrayList<MenuData>(plugin.getMenuService().all());
        if (menus.isEmpty()) {
            plugin.getMsg().send(sender, "menu-list-empty");
            return;
        }
        plugin.getMsg().sendRaw(sender, plugin.getMsg().raw("menu-list-header", "count", String.valueOf(menus.size())));
        for (MenuData menu : menus) {
            plugin.getMsg().sendRaw(sender, plugin.getMsg().raw("menu-list-line",
                    "id", menu.id,
                    "size", String.valueOf(menu.size),
                    "items", String.valueOf(menu.items.size())));
        }
    }

    private void help(CommandSender sender) {
        sender.sendMessage(Text.color("&8&m----- &bNpcMenu 菜单 &8&m-----"));
        sender.sendMessage(Text.color("&f/menu list &7- 列出菜单"));
        sender.sendMessage(Text.color("&f/menu create <id> &7- 新建菜单"));
        sender.sendMessage(Text.color("&f/menu delete <id> &7- 删除菜单"));
        sender.sendMessage(Text.color("&f/menu edit [id] &7- 图形化编辑（推荐）"));
        sender.sendMessage(Text.color("&f/menu open <id> [玩家] &7- 打开菜单"));
        sender.sendMessage(Text.color("&f/menu bind <菜单id> <npc id> &7- 把菜单绑定给 NPC"));
        sender.sendMessage(Text.color("&f/menu title|size|permission <id> ... &7- 标题/大小/权限"));
        sender.sendMessage(Text.color("&f/menu item <id> <槽位> <material|name|lore|cmd|perm|amount|close|glow|sound|remove> ..."));
        sender.sendMessage(Text.color("&7提示: &f/menu create <id> &7然后 &f/menu edit <id> &7用箱子界面点着改，最方便。"));
    }

    private void usage(CommandSender sender, String usage) {
        plugin.getMsg().send(sender, "usage", "usage", usage);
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
            for (MenuData menu : plugin.getMenuService().all()) {
                if (menu.id.toLowerCase(Locale.ROOT).startsWith(args[1].toLowerCase(Locale.ROOT))) {
                    result.add(menu.id);
                }
            }
            return result;
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("bind")) {
            for (NpcData npc : plugin.getNpcManager().all()) {
                result.add(npc.id);
            }
        } else if (args.length == 4 && args[0].equalsIgnoreCase("item")) {
            for (String sub : ITEM_SUB) {
                if (sub.startsWith(args[3].toLowerCase(Locale.ROOT))) {
                    result.add(sub);
                }
            }
        }
        return result;
    }
}
