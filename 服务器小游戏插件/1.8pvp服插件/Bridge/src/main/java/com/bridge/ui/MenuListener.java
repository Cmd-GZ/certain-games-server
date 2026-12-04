package com.bridge.ui;

import com.bridge.BridgePlugin;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

/**
 * 菜单点击处理。
 */
public class MenuListener implements Listener {

    private final BridgePlugin plugin;

    public MenuListener(BridgePlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onClick(InventoryClickEvent event) {
        InventoryHolder holder = event.getInventory().getHolder();
        if (holder instanceof KitEditor.Holder) {
            if (!(event.getWhoClicked() instanceof Player)) {
                event.setCancelled(true);
                return;
            }
            Player player = (Player) event.getWhoClicked();
            KitEditor.Holder editor = (KitEditor.Holder) holder;
            int raw = event.getRawSlot();
            boolean allowed = raw >= 0 && raw <= 35 && !event.isShiftClick()
                    && (event.getClick() == ClickType.LEFT || event.getClick() == ClickType.RIGHT);
            // 大厅保护监听器会在 NORMAL 优先级取消所有点击，这里要显式放行镜像区的移动
            event.setCancelled(!allowed);
            if (raw == KitEditor.SAVE || raw == KitEditor.RESET || raw == KitEditor.CANCEL) {
                plugin.kitEditor().click(player, editor, raw);
                return;
            }
            if (!allowed) {
                return;
            }
            Bukkit.getScheduler().runTask(plugin, new Runnable() {
                @Override
                public void run() {
                    plugin.kitEditor().afterMove(player, editor);

                }
            });
            return;
        }
        if (holder instanceof SpectateMenu.Holder) {
            event.setCancelled(true);
            if (!(event.getWhoClicked() instanceof Player)) {
                return;
            }
            Player player = (Player) event.getWhoClicked();
            int slot = event.getRawSlot();
            if (slot >= 0 && slot < event.getInventory().getSize()) {
                plugin.spectateMenu().click(player, (SpectateMenu.Holder) holder, slot);
            }
            return;
        }
        if (!(holder instanceof HubMenu.Holder)) {
            return;
        }
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player)) {
            return;
        }
        Player player = (Player) event.getWhoClicked();
        HubMenu.Holder menu = (HubMenu.Holder) holder;
        int slot = event.getRawSlot();
        if (slot < 0 || slot >= event.getInventory().getSize()) {
            return;
        }
        plugin.menu().click(player, menu, slot, event.isShiftClick());
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        InventoryHolder holder = event.getInventory().getHolder();
        if (holder instanceof KitEditor.Holder) {
            for (Integer raw : event.getRawSlots()) {
                if (raw == null || raw < 0 || raw > 35) {
                    event.setCancelled(true);
                    return;
                }
            }
            return;
        }
        if (holder instanceof HubMenu.Holder || holder instanceof SpectateMenu.Holder) {
            event.setCancelled(true);
        }
    }

    /** 关闭编辑器时清掉可能被玩家拿在手上/塞进背包的编辑用物品，避免外带。 */
    @EventHandler
    public void onClose(InventoryCloseEvent event) {
        if (!(event.getInventory().getHolder() instanceof KitEditor.Holder)) {
            return;
        }
        if (!(event.getPlayer() instanceof Player)) {
            return;
        }
        final Player player = (Player) event.getPlayer();
        cleanEditorItems(player);
        // 1.8 在关闭窗口时可能把光标物品放回背包，下一 tick 再清一次兜底
        Bukkit.getScheduler().runTask(plugin, new Runnable() {
            @Override
            public void run() {
                cleanEditorItems(player);
            }
        });
    }

    private void cleanEditorItems(Player player) {
        player.setItemOnCursor(null);
        for (ItemStack stack : player.getInventory().getContents()) {
            if (stack == null) {
                continue;
            }
            if (stack.hasItemMeta() && stack.getItemMeta().hasDisplayName()
                    && plugin.kit().editorKey(stack) != null) {
                player.getInventory().remove(stack);
            }
        }
    }
}
