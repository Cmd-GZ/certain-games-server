package com.npcmenu.menu;

import com.npcmenu.NpcMenuPlugin;
import com.npcmenu.util.Items;
import com.npcmenu.util.Text;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * 通用的“字符串列表”编辑器：常用于 NPC 指令、全息文字、道具 lore、道具指令。
 */
public class StringListGui extends Gui {

    private static final int PAGE_SIZE = 45;

    private final String title;
    private final List<String> values;
    private final String addPrompt;
    private final Consumer<List<String>> onSave;
    private final Supplier<Gui> back;
    private int page;

    public StringListGui(NpcMenuPlugin plugin, Player player, String title, List<String> values,
                         String addPrompt, Consumer<List<String>> onSave, Supplier<Gui> back) {
        super(plugin, player, 54, title);
        this.title = title;
        this.values = values;
        this.addPrompt = addPrompt;
        this.onSave = onSave;
        this.back = back;
        render();
    }

    private int pages() {
        return Math.max(1, (values.size() + PAGE_SIZE - 1) / PAGE_SIZE);
    }

    private void render() {
        int pages = pages();
        if (page >= pages) {
            page = pages - 1;
        }
        if (page < 0) {
            page = 0;
        }
        for (int i = 0; i < PAGE_SIZE; i++) {
            clear(i);
        }
        int start = page * PAGE_SIZE;
        for (int i = 0; i < PAGE_SIZE; i++) {
            int index = start + i;
            if (index < values.size()) {
                String value = values.get(index);
                set(i, Items.icon(Material.PAPER, "&f" + Text.cut(value, 40),
                        Arrays.asList("&8序号: " + (index + 1), " ", "&a左键 &7修改", "&c右键 &7删除")));
            }
        }
        set(45, Items.icon(Material.EMERALD, "&a新增一行", Arrays.asList("&7点击后在聊天框输入")));
        set(48, page > 0 ? Items.icon(Material.ARROW, "&7上一页") : Items.icon(Material.STAINED_GLASS_PANE, 15, " ", null));
        set(49, Items.icon(Material.IRON_DOOR, "&e保存并返回", Arrays.asList("&7保存当前列表")));
        set(50, page + 1 < pages ? Items.icon(Material.ARROW, "&7下一页") : Items.icon(Material.STAINED_GLASS_PANE, 15, " ", null));
        set(52, Items.icon(Material.BOOK, "&7共 " + values.size() + " 行", Arrays.asList("&8第 " + (page + 1) + "/" + pages + " 页")));
        set(53, Items.icon(Material.BARRIER, "&c取消", Arrays.asList("&7丢弃本次修改")));
    }

    @Override
    public void handleClick(int slot, ClickType type) {
        if (slot >= 0 && slot < PAGE_SIZE) {
            int index = page * PAGE_SIZE + slot;
            if (index >= values.size()) {
                return;
            }
            final int target = index;
            if (type == ClickType.RIGHT || type == ClickType.SHIFT_RIGHT) {
                values.remove(target);
                plugin.getMsg().send(player, "list-removed");
                render();
                open();
            } else {
                plugin.getChatInput().ask(player, "修改第 " + (target + 1) + " 行（当前: " + Text.cut(values.get(target), 24) + "）",
                        new Consumer<String>() {
                            @Override
                            public void accept(String input) {
                                values.set(target, input);
                                render();
                                open();
                            }
                        });
            }
            return;
        }
        if (slot == 45) {
            plugin.getChatInput().ask(player, addPrompt, new Consumer<String>() {
                @Override
                public void accept(String input) {
                    values.add(input);
                    page = pages() - 1;
                    render();
                    open();
                }
            });
        } else if (slot == 48 && page > 0) {
            page--;
            render();
            open();
        } else if (slot == 50 && page + 1 < pages()) {
            page++;
            render();
            open();
        } else if (slot == 49) {
            if (onSave != null) {
                onSave.accept(new ArrayList<String>(values));
            }
            goBack();
        } else if (slot == 53) {
            goBack();
        }
    }

    private void goBack() {
        if (back != null) {
            Gui gui = back.get();
            if (gui != null) {
                switchTo(gui);
                return;
            }
        }
        player.closeInventory();
    }
}
