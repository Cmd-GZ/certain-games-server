package com.disaster.vote;

import com.disaster.DisasterPlugin;
import com.hub.util.Chat;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.List;

/** 投票界面；点击由 DisasterListener 通过 InventoryHolder 识别。 */
public final class VoteGui implements InventoryHolder {

    private final VoteSession session;
    private final List<VoteOption> options;
    private final Inventory inventory;
    private final int offset;

    private VoteGui(VoteSession session, Player player) {
        this.session = session;
        this.options = session.options();
        int size = options.size() <= 9 ? 9 : (options.size() <= 18 ? 18 : 27);
        this.offset = (size - options.size()) / 2;
        this.inventory = Bukkit.createInventory(this, size, Chat.color("&8规则投票"));
        for (int i = 0; i < options.size(); i++) {
            VoteOption option = options.get(i);
            ItemStack item = new ItemStack(option.material());
            ItemMeta meta = item.getItemMeta();
            if (meta != null) {
                meta.displayName(Chat.noItalic(Chat.color("&e&l" + option.display())));
                List<net.kyori.adventure.text.Component> lore = new ArrayList<>();
                for (String line : option.lore()) {
                    lore.add(Chat.color(line));
                }
                meta.lore(lore);
                item.setItemMeta(meta);
            }
            inventory.setItem(offset + i, item);
        }
    }

    public static void open(DisasterPlugin plugin, VoteSession session, Player player) {
        if (!session.isEnabled()) {
            return;
        }
        player.openInventory(new VoteGui(session, player).inventory);
    }

    public static void close(Player player) {
        if (player.getOpenInventory().getTopInventory().getHolder() instanceof VoteGui) {
            player.closeInventory();
        }
    }

    public VoteSession session() {
        return session;
    }

    public VoteOption optionAt(int rawSlot) {
        int index = rawSlot - offset;
        if (index < 0 || index >= options.size()) {
            return null;
        }
        return options.get(index);
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }
}
