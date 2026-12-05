package com.superniuma.menu;

import org.bukkit.inventory.Inventory;
import com.hub.session.GameMenu;
import com.superniuma.Msg;
import com.superniuma.SuperNiumaPlugin;
import com.superniuma.arena.Arena;
import com.superniuma.game.GameRoom;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;

import java.util.HashMap;
import java.util.Map;

/** 菜单容器的标记与槽位动作。 */
public final class MenuHolder implements GameMenu {

    public enum Type {
        MAIN, CREATE, SELECT
    }

    private final SuperNiumaPlugin plugin;
    private final Type type;
    private final Map<Integer, String> actions = new HashMap<>();
    private Inventory inventory;
    private GameRoom selectionRoom;

    public MenuHolder(SuperNiumaPlugin plugin, Type type) {
        this.plugin = plugin;
        this.type = type;
    }

    public void setInventory(Inventory inventory) {
        this.inventory = inventory;
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }

    public void action(int slot, String action) {
        actions.put(slot, action);
    }

    void setSelectionRoom(GameRoom room) {
        selectionRoom = room;
    }

    boolean isSelectionFor(GameRoom room) {
        return type == Type.SELECT && selectionRoom == room;
    }

    @Override
    public void onClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        if (event.getClickedInventory() != inventory) {
            return;
        }
        String action = actions.get(event.getRawSlot());
        if (action != null) {
            handle(player, action);
        }
    }

    private void handle(Player player, String action) {
        if (action.startsWith("create:")) {
            Arena arena = plugin.arenas().get(action.substring("create:".length()));
            if (arena != null) {
                // 在 InventoryClickEvent 里直接 openInventory 容易被服务端随后关闭，延后 1 tick 打开。
                later(player, () -> CreateRoomMenu.open(plugin, player, arena));
            }
            return;
        }
        if (action.startsWith("join:")) {
            GameRoom room = plugin.rooms().byId(action.substring("join:".length()));
            if (room == null) {
                Msg.send(player, "&c这个房间已经结束或不存在了，请点「刷新」重新读取房间列表。");
                return;
            }
            GameRoom current = plugin.rooms().roomOf(player);
            if (current != null && current != room) {
                Msg.send(player, "&c你已经在另一个房间里了。");
                return;
            }
            if (plugin.rooms().join(room.id(), player)) {
                player.closeInventory();
                Msg.send(player, "&a已加入房间 &e" + room.id() + "&a。");
            } else {
                Msg.send(player, "&c加入失败（房间已结束或已满）。");
            }
            return;
        }
        if (action.startsWith("select:")) {
            GameRoom room = plugin.rooms().roomOf(player);
            if (room != null && room == selectionRoom) {
                room.selectMechanism(player, action.substring("select:".length()));
            }
            return;
        }
        switch (action) {
            case "refresh", "back" -> later(player, () -> RoomMenu.open(plugin, player));
            case "mode" -> later(player, () -> CreateRoomMenu.cycleMode(plugin, player));
            case "win:-" -> later(player, () -> CreateRoomMenu.adjustWin(plugin, player, -1));
            case "win:+" -> later(player, () -> CreateRoomMenu.adjustWin(plugin, player, 1));
            case "rounds:-" -> later(player, () -> CreateRoomMenu.adjustRounds(plugin, player, -1));
            case "rounds:+" -> later(player, () -> CreateRoomMenu.adjustRounds(plugin, player, 1));
            case "create" -> later(player, () -> CreateRoomMenu.create(plugin, player));
            default -> {
            }
        }
    }

    private void later(Player player, Runnable action) {
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (player.isOnline()) {
                action.run();
            }
        });
    }

    @Override
    public void onClose(InventoryCloseEvent event) {
        if (!(event.getPlayer() instanceof Player player)) {
            return;
        }
        if (type != Type.SELECT) {
            return;
        }
        if (selectionRoom != null && plugin.rooms().roomOf(player) == selectionRoom
                && selectionRoom.phase() == GameRoom.Phase.SELECTING) {
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (!player.isOnline()) {
                    return;
                }
                GameRoom current = plugin.rooms().roomOf(player);
                if (current == selectionRoom && current.phase() == GameRoom.Phase.SELECTING) {
                    SelectMechanismMenu.open(plugin, current, player);
                    Msg.send(player, "&c选择环节不能关闭界面。");
                }
            });
        }
    }
}
