package com.archery;

import com.hub.session.GameMenu;
import com.hub.util.Chat;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 选择难度的 27 格菜单。 */
public class DifficultyMenu implements GameMenu {

    private final Map<Integer, ArcherySettings.Difficulty> slots = new HashMap<>();
    private final Inventory inventory;
    private final ArcheryManager manager;

    public DifficultyMenu(ArcheryManager manager, Player player) {
        this.manager = manager;
        this.inventory = Bukkit.createInventory(this, 27, Chat.color("&8箭术大师 · 选择难度"));
        List<ArcherySettings.Difficulty> difficulties = manager.difficulties();
        int[] positions = {11, 13, 15};
        for (int i = 0; i < difficulties.size() && i < positions.length; i++) {
            ArcherySettings.Difficulty difficulty = difficulties.get(i);
            slots.put(positions[i], difficulty);
            inventory.setItem(positions[i], icon(difficulty));
        }

        ItemStack filler = new ItemStack(Material.GRAY_STAINED_GLASS_PANE);
        ItemMeta fillerMeta = filler.getItemMeta();
        if (fillerMeta != null) {
            fillerMeta.displayName(Chat.color(" "));
            filler.setItemMeta(fillerMeta);
        }
        for (int i = 0; i < inventory.getSize(); i++) {
            if (inventory.getItem(i) == null) {
                inventory.setItem(i, filler);
            }
        }
    }

    @Override
    public void onClick(InventoryClickEvent event) {
        if (event.getClickedInventory() != inventory || !(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        ArcherySettings.Difficulty difficulty = slots.get(event.getRawSlot());
        if (difficulty == null) {
            return;
        }
        player.closeInventory();
        if (!difficulty.enabled) {
            Chat.send(player, "&c这个难度还没有开放。");
            return;
        }
        manager.join(player, difficulty);
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }

    private ItemStack icon(ArcherySettings.Difficulty difficulty) {
        Material material = switch (difficulty.id) {
            case "normal" -> Material.LIME_WOOL;
            case "hard" -> Material.YELLOW_WOOL;
            default -> Material.RED_WOOL;
        };
        if (!difficulty.enabled) {
            material = Material.BARRIER;
        }
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.displayName(Chat.noItalic(Chat.color(difficulty.color + "&l" + difficulty.name)));
            List<String> lore = !difficulty.enabled
                    ? List.of("&7尚未开放，敬请期待")
                    : switch (difficulty.id) {
                        case "normal" -> List.of("&7标准靶场", "&a点击开始");
                        case "hard" -> List.of("&7更快的靶子与更刁钻的配置", "&a点击开始");
                        default -> List.of("&7恶意模式", "&a点击开始");
                    };
            meta.lore(lore.stream().map(Chat::color).toList());
            item.setItemMeta(meta);
        }
        return item;
    }
}
