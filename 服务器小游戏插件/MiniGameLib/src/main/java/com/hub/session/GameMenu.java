package com.hub.session;

import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.inventory.InventoryHolder;

/** 由框架派发的只读游戏菜单。菜单实例本身标识点击的归属。 */
public interface GameMenu extends InventoryHolder {

    void onClick(InventoryClickEvent event);

    default void onClose(InventoryCloseEvent event) {
    }
}
