package com.bridge.ui;

import com.bridge.BridgePlugin;
import com.bridge.game.KitLayouts;
import com.bridge.model.GameTeam;
import com.bridge.util.Items;
import com.bridge.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 默认物品栏编辑器：把开局套装摆到玩家想要的位置。
 * <p>
 * 界面 0-35 格是一张背包镜像：0-26 对应背包 9-35，27-35 对应快捷栏 0-8。
 * 物品可以像普通箱子一样直接拿起来拖动/交换；点绿宝石保存。
 * 只允许调整这 8 件套的位置，物品本身、数量由 config.yml 的 kit 段决定。
 */
public class KitEditor {

    public static final int SIZE = 54;
    public static final int INFO = 45;
    public static final int SAVE = 49;
    public static final int RESET = 51;
    public static final int CANCEL = 53;

    private final BridgePlugin plugin;

    public KitEditor(BridgePlugin plugin) {
        this.plugin = plugin;
    }

    public static class Holder implements InventoryHolder {
        private final UUID uuid;
        private Inventory inventory;

        Holder(UUID uuid) {
            this.uuid = uuid;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }

        public UUID getUuid() {
            return uuid;
        }
    }

    public void open(Player player) {
        Holder holder = new Holder(player.getUniqueId());
        Inventory inventory = Bukkit.createInventory(holder, SIZE, Text.color("&8编辑默认物品栏"));
        holder.inventory = inventory;
        render(inventory, plugin.layouts().get(player.getUniqueId()));
        player.openInventory(inventory);
    }

    private void render(Inventory inventory, int[] slots) {
        inventory.clear();
        for (int i = 0; i < KitLayouts.KEYS.length; i++) {
            inventory.setItem(toGui(slots[i]), plugin.kit().editorItem(KitLayouts.KEYS[i], GameTeam.RED));
        }
        ItemStack pane = Items.make(Material.STAINED_GLASS_PANE, "&8");
        for (int slot = 36; slot < SIZE; slot++) {
            if (slot == SAVE || slot == RESET || slot == CANCEL) {
                continue;
            }
            inventory.setItem(slot, pane);
        }
        inventory.setItem(SAVE, Items.make(Material.EMERALD_BLOCK, "&a&l保存布局", "&7保存后立即生效",
                "&7下次开局按新位置发放"));
        inventory.setItem(RESET, Items.make(Material.WOOL, "&e&l恢复默认",
                "&7剑0 弓1 苹果2 镐3", "&7方块4/5/6 箭9"));
        inventory.setItem(CANCEL, Items.make(Material.BARRIER, "&c&l取消", "&7不保存，直接关闭"));
        updateInfo(inventory);
    }

    /** 物品移动后刷新说明纸。 */
    public void afterMove(Player player, Holder holder) {
        if (holder.inventory != null) {
            updateInfo(holder.inventory);
        }
    }

    private void updateInfo(Inventory inventory) {
        List<String> lore = new ArrayList<String>();
        lore.add("&7像普通箱子一样把物品拿起来，");
        lore.add("&7放到你想要的位置即可。");
        lore.add("&7最下面一行带物品的是快捷栏(1-9)，");
        lore.add("&7上面三行是背包。只能调整这 8 件套。");
        lore.add("");
        lore.add("&a当前摆放：&f" + describe(currentSlots(inventory)));
        inventory.setItem(INFO, Items.make(Material.PAPER, "&e&l默认物品栏编辑", lore.toArray(new String[0])));
    }

    private String describe(int[] slots) {
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < KitLayouts.KEYS.length; i++) {
            if (i > 0) {
                builder.append("&7, ");
            }
            builder.append("&f").append(nameOf(KitLayouts.KEYS[i])).append("&7=").append(slotName(slots[i]));
        }
        return builder.toString();
    }

    private static String slotName(int storageSlot) {
        return storageSlot < 9 ? "快捷栏" + (storageSlot + 1) : "背包" + (storageSlot - 8);
    }

    private static String nameOf(String key) {
        if (KitLayouts.KEYS[KitLayouts.SWORD].equals(key)) {
            return "剑";
        }
        if (KitLayouts.KEYS[KitLayouts.BOW].equals(key)) {
            return "弓";
        }
        if (KitLayouts.KEYS[KitLayouts.APPLE].equals(key)) {
            return "苹果";
        }
        if (KitLayouts.KEYS[KitLayouts.PICKAXE].equals(key)) {
            return "镐";
        }
        if (KitLayouts.KEYS[KitLayouts.BLOCKS].equals(key)) {
            return "队伍方块";
        }
        if (KitLayouts.KEYS[KitLayouts.BLOCKS2].equals(key)) {
            return "方块组2";
        }
        if (KitLayouts.KEYS[KitLayouts.BLOCKS3].equals(key)) {
            return "方块组3";
        }
        if (KitLayouts.KEYS[KitLayouts.ARROWS].equals(key)) {
            return "箭";
        }
        return key;
    }

    private String keyAt(Inventory inventory, int guiSlot) {
        ItemStack stack = inventory.getItem(guiSlot);
        return stack == null ? null : plugin.kit().editorKey(stack);
    }

    /**
     * 处理按钮点击（物品移动由客户端/服务端原生处理）。
     */
    public void click(Player player, Holder holder, int slot) {
        if (holder.inventory == null) {
            return;
        }
        if (slot == CANCEL) {
            player.closeInventory();
            return;
        }
        if (slot == SAVE) {
            save(player, holder);
            return;
        }
        if (slot == RESET) {
            render(holder.inventory, KitLayouts.DEFAULTS.clone());
            sound(player, 0.8f);
        }
    }

    /** 从界面里读回当前摆放(背包下标)。 */
    private int[] currentSlots(Inventory inventory) {
        int[] slots = KitLayouts.DEFAULTS.clone();
        for (int gui = 0; gui < 36; gui++) {
            String key = keyAt(inventory, gui);
            int index = KitLayouts.indexOf(key);
            if (index >= 0) {
                slots[index] = toStorageSlot(gui);
            }
        }
        return slots;
    }

    private void save(Player player, Holder holder) {
        Inventory inventory = holder.inventory;
        int[] slots = new int[KitLayouts.KEYS.length];
        boolean[] seen = new boolean[KitLayouts.KEYS.length];
        for (int gui = 0; gui < 36; gui++) {
            String key = keyAt(inventory, gui);
            if (key == null) {
                continue;
            }
            int index = KitLayouts.indexOf(key);
            if (index < 0) {
                continue;
            }
            if (seen[index]) {
                plugin.lang().send(player, "kit.duplicate");
                return;
            }
            seen[index] = true;
            slots[index] = toStorageSlot(gui);
        }
        java.util.List<String> missing = new ArrayList<String>();
        for (int i = 0; i < seen.length; i++) {
            if (!seen[i]) {
                missing.add(nameOf(KitLayouts.KEYS[i]));
            }
        }
        if (!missing.isEmpty()) {
            plugin.lang().send(player, "kit.missing", "items", join(missing));
            return;
        }
        ItemStack cursor = player.getItemOnCursor();
        if (cursor != null && cursor.getType() != Material.AIR) {
            plugin.lang().send(player, "kit.cursor");
            return;
        }
        plugin.layouts().set(player.getUniqueId(), slots);
        player.closeInventory();
        plugin.lang().send(player, "kit.saved");
        sound(player, 2.0f);
    }

    private static String join(List<String> names) {
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < names.size(); i++) {
            if (i > 0) {
                builder.append("、");
            }
            builder.append(names.get(i));
        }
        return builder.toString();
    }

    private static void sound(Player player, float pitch) {
        player.playSound(player.getLocation(), Sound.CLICK, 0.6f, pitch);
    }

    /** 背包下标 → 镜像格子下标(0-35)。 */
    public static int toGui(int storageSlot) {
        if (storageSlot >= 0 && storageSlot <= 8) {
            return 27 + storageSlot;
        }
        if (storageSlot >= 9 && storageSlot <= 35) {
            return storageSlot - 9;
        }
        return -1;
    }

    /** 镜像格子下标(0-35) → 背包下标。 */
    public static int toStorageSlot(int guiSlot) {
        if (guiSlot >= 0 && guiSlot <= 26) {
            return guiSlot + 9;
        }
        if (guiSlot >= 27 && guiSlot <= 35) {
            return guiSlot - 27;
        }
        return -1;
    }
}
