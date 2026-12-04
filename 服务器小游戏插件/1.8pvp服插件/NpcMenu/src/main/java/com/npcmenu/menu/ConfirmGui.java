package com.npcmenu.menu;

import com.npcmenu.NpcMenuPlugin;
import com.npcmenu.util.Items;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;

import java.util.Arrays;

/**
 * 通用确认框。
 */
public class ConfirmGui extends Gui {

    public interface Action {
        void run();
    }

    private final Action onConfirm;
    private final Action onCancel;

    public ConfirmGui(NpcMenuPlugin plugin, Player player, String title, Action onConfirm) {
        this(plugin, player, title, onConfirm, null);
    }

    public ConfirmGui(NpcMenuPlugin plugin, Player player, String title, Action onConfirm, Action onCancel) {
        super(plugin, player, 27, title);
        this.onConfirm = onConfirm;
        this.onCancel = onCancel;
        border(Material.STAINED_GLASS_PANE, 7);
        set(11, Items.icon(Material.EMERALD_BLOCK, "&a确认", Arrays.asList("&7点击执行")));
        set(15, Items.icon(Material.REDSTONE_BLOCK, "&c取消", Arrays.asList("&7点击返回")));
    }

    @Override
    public void handleClick(int slot, ClickType type) {
        if (slot == 11) {
            player.closeInventory();
            if (onConfirm != null) {
                onConfirm.run();
            }
        } else if (slot == 15) {
            player.closeInventory();
            if (onCancel != null) {
                onCancel.run();
            }
        }
    }
}
