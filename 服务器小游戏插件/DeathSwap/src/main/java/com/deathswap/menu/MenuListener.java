package com.deathswap.menu;

import com.deathswap.DeathSwapPlugin;
import com.deathswap.Msg;
import com.deathswap.game.Room;
import com.deathswap.game.RoomMode;
import org.bukkit.entity.Player;
import org.bukkit.event.block.Action;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

/** 菜单点击与等待室道具右键。 */
public final class MenuListener {

    private final DeathSwapPlugin plugin;

    public MenuListener(DeathSwapPlugin plugin) {
        this.plugin = plugin;
    }

    public void onClick(InventoryClickEvent event) {
        Inventory top = event.getView().getTopInventory();
        if (!(top.getHolder() instanceof MenuHolder holder)) {
            return;
        }
        event.setCancelled(true);
        if (event.getClickedInventory() != top || event.getRawSlot() < 0) {
            return;
        }
        String action = holder.actions().get(event.getRawSlot());
        if (action == null || !(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        if (action.equals("close")) {
            player.closeInventory();
            return;
        }
        if (action.startsWith("join:")) {
            join(player, action.substring("join:".length()));
            player.closeInventory();
            return;
        }
        if (action.startsWith("create:")) {
            String[] parts = action.split(":");
            RoomMode mode = parts[1].equalsIgnoreCase("solo") ? RoomMode.SOLO : RoomMode.TEAM;
            int teams = mode == RoomMode.TEAM && parts.length > 2
                    ? Integer.parseInt(parts[2]) : 0;
            player.closeInventory();
            create(player, mode, teams);
            return;
        }
        if (action.startsWith("team:")) {
            Room room = plugin.rooms().byId(holder.roomId());
            if (room != null) {
                room.setTeam(player, Integer.parseInt(action.substring("team:".length())));
            }
            player.closeInventory();
        }
    }

    private void join(Player player, String id) {
        if (!plugin.rooms().join(id, player)) {
            Msg.send(player, "&c无法加入房间 " + id + "（不存在、已满或已开始）。");
        }
    }

    private void create(Player player, RoomMode mode, int teams) {
        if (!player.hasPermission("deathswap.use")) {
            Msg.send(player, "&c你没有权限使用死亡交换。");
            return;
        }
        plugin.rooms().createAsync(mode, teams, player,
                room -> {
                    if (player.isOnline()) {
                        Msg.send(player, "&a已创建房间 &e" + room.id()
                                + (mode == RoomMode.SOLO ? "&a（单人模式）" : "&a（团队模式，" + room.teamCount() + " 队）"));
                    }
                },
                err -> {
                    if (player.isOnline()) {
                        Msg.send(player, "&c" + err);
                    }
                });
    }

    public void onInteract(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        String itemAction = readAction(event.getItem());
        if (itemAction == null) {
            return;
        }
        Player player = event.getPlayer();
        Room room = plugin.rooms().roomOf(player);
        if (room == null || room.phase() != Room.Phase.WAITING) {
            return;
        }
        event.setCancelled(true);
        switch (itemAction) {
            case "start" -> room.startGame(player);
            case "leave" -> plugin.rooms().leave(player, true);
            case "team" -> {
                if (room.teamCount() > 0) {
                    RoomMenu.openTeams(plugin, room, player);
                }
            }
            default -> {
            }
        }
    }

    private String readAction(ItemStack item) {
        if (item == null || item.getType().isAir()) {
            return null;
        }
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return null;
        }
        return meta.getPersistentDataContainer().get(plugin.itemKey(), PersistentDataType.STRING);
    }
}
