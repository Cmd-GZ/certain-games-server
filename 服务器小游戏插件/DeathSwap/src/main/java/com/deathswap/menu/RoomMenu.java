package com.deathswap.menu;

import com.deathswap.DeathSwapPlugin;
import com.deathswap.game.Participant;
import com.deathswap.game.Room;
import com.deathswap.game.RoomMode;
import com.deathswap.game.TeamColor;
import com.hub.util.Chat;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.List;

/** 房间列表与创建菜单、队伍选择菜单。 */
public final class RoomMenu {

    private RoomMenu() {
    }

    public static void openRooms(DeathSwapPlugin plugin, Player player) {
        MenuHolder holder = new MenuHolder(plugin.menus(), MenuHolder.Type.ROOMS, null);
        Inventory inventory = Bukkit.createInventory(holder, 27, Chat.color("&6死亡交换 · 房间"));
        holder.bind(inventory);

        int slot = 0;
        for (Room room : plugin.rooms().all()) {
            if (slot >= 21) {
                break;
            }
            List<String> lore = new ArrayList<>();
            lore.add("&7模式：" + (room.mode() == RoomMode.SOLO
                    ? "单人" : "团队（" + room.teamCount() + " 队）"));
            lore.add("&7人数：&e" + room.participants().size());
            lore.add("&7房主：&e" + hostName(room));
            lore.add("");
            lore.add("&a点击加入");
            inventory.setItem(slot, icon(Material.PAPER, "&e房间 &f" + room.id(), lore));
            holder.actions().put(slot, "join:" + room.id());
            slot++;
        }
        inventory.setItem(22, icon(Material.IRON_SWORD, "&a创建单人房间",
                List.of("&7每人一座岛，活到最后")));
        holder.actions().put(22, "create:solo");
        inventory.setItem(23, icon(Material.RED_WOOL, "&a创建 2 队房间",
                List.of("&7每队一座岛，队内不交换")));
        holder.actions().put(23, "create:team:2");
        inventory.setItem(24, icon(Material.BLUE_WOOL, "&a创建 3 队房间",
                List.of("&7每队一座岛，队内不交换")));
        holder.actions().put(24, "create:team:3");
        inventory.setItem(25, icon(Material.LIME_WOOL, "&a创建 4 队房间",
                List.of("&7每队一座岛，队内不交换")));
        holder.actions().put(25, "create:team:4");
        inventory.setItem(26, icon(Material.BARRIER, "&c关闭", List.of()));
        holder.actions().put(26, "close");
        player.openInventory(inventory);
    }

    public static void openTeams(DeathSwapPlugin plugin, Room room, Player player) {
        MenuHolder holder = new MenuHolder(plugin.menus(), MenuHolder.Type.TEAMS, room.id());
        List<TeamColor> teams = room.teams();
        Inventory inventory = Bukkit.createInventory(holder, 27,
                Chat.color("&6选择队伍 · " + room.id()));
        holder.bind(inventory);
        Participant self = room.participant(player);
        for (int i = 0; i < teams.size(); i++) {
            TeamColor color = teams.get(i);
            List<String> lore = new ArrayList<>();
            lore.add("&7当前人数：&e" + room.teamSize(i));
            if (self != null && self.teamId() == i) {
                lore.add("&a你在这个队伍");
            } else {
                lore.add("&a点击加入");
            }
            inventory.setItem(i, icon(color.wool(), color.colored(), lore));
            holder.actions().put(i, "team:" + i);
        }
        inventory.setItem(26, icon(Material.BARRIER, "&c关闭", List.of()));
        holder.actions().put(26, "close");
        player.openInventory(inventory);
    }

    private static String hostName(Room room) {
        Player online = Bukkit.getPlayer(room.host());
        if (online != null) {
            return online.getName();
        }
        Participant participant = room.participant(room.host());
        return participant == null ? "未知" : participant.name();
    }

    private static ItemStack icon(Material material, String name, List<String> lore) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.displayName(Chat.color(name));
            List<Component> loreComponents = new ArrayList<>();
            for (String line : lore) {
                loreComponents.add(Chat.color(line));
            }
            meta.lore(loreComponents);
        }
        item.setItemMeta(meta);
        return item;
    }
}
