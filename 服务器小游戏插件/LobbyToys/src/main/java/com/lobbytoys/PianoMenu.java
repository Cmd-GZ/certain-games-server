package com.lobbytoys;

import com.hub.util.Chat;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerResourcePackStatusEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.List;

/**
 * 钢琴菜单：坐下后第 9 格的「钢琴菜单」右键打开。
 * 上两行是 18 种音色，中间两行是 12 个根音的大调/小调。
 */
public final class PianoMenu implements Listener {

    private static final int SIZE = 54;
    private static final int TIMBRE_SLOTS = 18;
    private static final int MAJOR_START = 18;
    private static final int MINOR_START = 30;
    private static final int INFO_SLOT = 45;
    private static final int CLOSE_SLOT = 49;
    private static final String PACK_URL =
            "https://forum.gtmc.top/uploads/short-url/ihn9r3L5ZiVxAsoF7pwCT5papK5.zip";
    private static final String PACK_SHA1 = "801de379dcd7ae908925d8d6d66201d10063c9ed";

    private final LobbyToysPlugin plugin;
    private final PianoManager piano;

    public PianoMenu(LobbyToysPlugin plugin, PianoManager piano) {
        this.plugin = plugin;
        this.piano = piano;
    }

    public static boolean isOpen(Player player) {
        return player.getOpenInventory().getTopInventory().getHolder() instanceof Holder;
    }

    /** 右键第 9 格的钢琴菜单：打开 GUI。 */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onInteract(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_AIR
                && event.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        if (!piano.isPianoMenuItem(event.getItem())) {
            return;
        }
        event.setCancelled(true);
        event.setUseInteractedBlock(org.bukkit.event.Event.Result.DENY);
        event.setUseItemInHand(org.bukkit.event.Event.Result.DENY);
        Player player = event.getPlayer();
        if (piano.pianoSeat(player) == null) {
            return;
        }
        if (!isOpen(player)) {
            open(player);
        }
    }

    public void open(Player player) {
        Block block = piano.pianoSeat(player);
        if (block == null) {
            return;
        }
        Holder holder = new Holder(block);
        Inventory inventory = Bukkit.createInventory(holder, SIZE, Chat.color("&8钢琴菜单"));
        holder.inventory = inventory;
        fill(inventory, player, block);
        player.openInventory(inventory);
    }

    /** 崩溃/异常退出可能把钢琴菜单留在背包里；进服时如果没坐着就清掉，交给 HubCore/Toy 补发。 */
    /** 记录客户端资源包状态，排查“自定义音效没声”到底是包没加载还是音效文件问题。 */
    @EventHandler
    public void onResourcePack(PlayerResourcePackStatusEvent event) {
        plugin.getLogger().info("[pack] " + event.getPlayer().getName() + " " + event.getStatus());
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        // server.properties 的强制包偶尔没有实际发到客户端；这里再主动发一次同一 URL/SHA，
        // 客户端已有缓存时会立即 SUCCESS，没有则会走 required 下载。
        try {
            player.setResourcePack(PACK_URL, PACK_SHA1, true);
            plugin.getLogger().info("[pack] requested " + PACK_URL + " -> " + player.getName());
        } catch (RuntimeException ex) {
            plugin.getLogger().warning("[pack] request failed for " + player.getName() + ": " + ex.getMessage());
        }
        if (piano.pianoSeat(player) != null) {
            return;
        }
        var inventory = player.getInventory();
        for (int slot = 0; slot <= 35; slot++) {
            if (piano.isPianoMenuItem(inventory.getItem(slot))) {
                inventory.setItem(slot, null);
            }
        }
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof Holder holder)) {
            return;
        }
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        if (event.getClickedInventory() != event.getView().getTopInventory()) {
            return;
        }
        int slot = event.getRawSlot();
        if (slot >= 0 && slot < TIMBRE_SLOTS) {
            if (slot >= piano.timbres().size()) {
                return;
            }
            piano.setInstrument(player, holder.block, piano.timbres().get(slot).id());
            Chat.actionBar(player, "&d音色 &8· &f" + piano.timbres().get(slot).name());
            click(player, 1.4f);
            // 选完立刻回到钢琴，避免 GUI 还开着时按 1-8 不触发弹奏
            player.closeInventory();
        } else if (slot >= MAJOR_START && slot < MAJOR_START + 12) {
            piano.setKey(player, slot - MAJOR_START, false);
            Chat.actionBar(player, "&d调式 &8· &f"
                    + PianoManager.keyLabel(slot - MAJOR_START, false));
            click(player, 1.1f);
            player.closeInventory();
        } else if (slot >= MINOR_START && slot < MINOR_START + 12) {
            piano.setKey(player, slot - MINOR_START, true);
            Chat.actionBar(player, "&d调式 &8· &f"
                    + PianoManager.keyLabel(slot - MINOR_START, true));
            click(player, 0.9f);
            player.closeInventory();
        } else if (slot == CLOSE_SLOT) {
            player.closeInventory();
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof Holder) {
            event.setCancelled(true);
            return;
        }
        if (event.getWhoClicked() instanceof Player player
                && piano.hasInventorySession(player)) {
            event.setCancelled(true);
        }
    }

    /** 防止钢琴菜单被丢掉 / 换到副手 / 在背包里挪走。 */
    @EventHandler
    public void onDrop(PlayerDropItemEvent event) {
        if (piano.isPianoMenuItem(event.getItemDrop().getItemStack())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onSwap(PlayerSwapHandItemsEvent event) {
        if (piano.isPianoMenuItem(event.getMainHandItem())
                || piano.isPianoMenuItem(event.getOffHandItem())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)
                || event.getView().getTopInventory().getHolder() instanceof Holder) {
            return;
        }
        // 坐在钢琴上时整包锁定：玩家只能通过 GUI 切音色/调式，不能挪动钢琴菜单或收走的物品
        if (piano.hasInventorySession(player)) {
            event.setCancelled(true);
        }
    }

    private void fill(Inventory inventory, Player player, Block block) {
        ItemStack background = item(Material.GRAY_STAINED_GLASS_PANE, " ", List.of());
        for (int i = 0; i < SIZE; i++) {
            inventory.setItem(i, background.clone());
        }

        String selectedId = piano.registry().instrumentOf(block);
        List<PianoManager.Timbre> timbres = piano.timbres();
        for (int i = 0; i < timbres.size() && i < TIMBRE_SLOTS; i++) {
            PianoManager.Timbre timbre = timbres.get(i);
            boolean selected = timbre.id().equalsIgnoreCase(selectedId);
            ItemStack stack = new ItemStack(Material.NOTE_BLOCK);
            ItemMeta meta = stack.getItemMeta();
            if (meta != null) {
                meta.displayName(Chat.noItalic(Chat.color(
                        (selected ? "&a✔ " : "&e") + timbre.name() + " &7(" + (i + 1) + ")")));
                meta.lore(List.of(Chat.noItalic(Chat.color(
                        selected ? "&a当前音色" : "&7点击切换"))));
                stack.setItemMeta(meta);
            }
            inventory.setItem(i, stack);
        }

        int root = piano.keyRootOf(player);
        boolean minor = piano.isMinor(player);
        for (int i = 0; i < 12; i++) {
            inventory.setItem(MAJOR_START + i, keyItem(i, false, root, minor));
            inventory.setItem(MINOR_START + i, keyItem(i, true, root, minor));
        }

        ItemStack info = item(Material.BOOK, "&e当前设置", List.of(
                "&7音色：&f" + timbreName(selectedId),
                "&7调式：&f" + PianoManager.keyLabel(root, minor)));
        inventory.setItem(INFO_SLOT, info);

        inventory.setItem(CLOSE_SLOT, item(Material.BARRIER, "&c关闭", List.of()));
    }

    private ItemStack keyItem(int root, boolean minor, int selectedRoot, boolean selectedMinor) {
        boolean selected = root == selectedRoot && minor == selectedMinor;
        boolean accidental = root == 1 || root == 3 || root == 6 || root == 8 || root == 10;
        Material material;
        if (selected) {
            material = Material.LIME_CONCRETE;
        } else if (minor) {
            material = accidental ? Material.BLUE_CONCRETE : Material.LIGHT_BLUE_CONCRETE;
        } else {
            material = accidental ? Material.BLACK_CONCRETE : Material.WHITE_CONCRETE;
        }
        ItemStack stack = new ItemStack(material);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.displayName(Chat.noItalic(Chat.color(
                    (selected ? "&a✔ " : "&e") + PianoManager.keyLabel(root, minor))));
            meta.lore(List.of(Chat.noItalic(Chat.color(
                    selected ? "&a当前调式" : "&7点击切换"))));
            stack.setItemMeta(meta);
        }
        return stack;
    }

    private String timbreName(String id) {
        for (PianoManager.Timbre timbre : piano.timbres()) {
            if (timbre.id().equalsIgnoreCase(id)) {
                return timbre.name();
            }
        }
        return "钢琴";
    }

    private static ItemStack item(Material material, String name, List<String> lore) {
        ItemStack stack = new ItemStack(material);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.displayName(Chat.noItalic(Chat.color(name)));
            if (!lore.isEmpty()) {
                meta.lore(lore.stream().map(line -> Chat.noItalic(Chat.color(line))).toList());
            }
            stack.setItemMeta(meta);
        }
        return stack;
    }

    private static void click(Player player, float pitch) {
        player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.5f, pitch);
    }

    static final class Holder implements InventoryHolder {
        final Block block;
        Inventory inventory;

        Holder(Block block) {
            this.block = block;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }
}
