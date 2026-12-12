package com.classicbedwars;

import com.hub.session.GameMenu;
import com.hub.util.Chat;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

import static com.classicbedwars.Gear.named;

/** 每次打开独立的菜单实例。所有点击均由框架的 GameMenu 分发。 */
final class ShopMenu implements GameMenu {
    private final BedMatch match;
    private final Fighter buyer;
    private final Inventory inventory;
    private final Map<Integer, Consumer<Boolean>> actions = new HashMap<>();
    private final boolean waiting;

    private ShopMenu(BedMatch match, Fighter f, int size, String title, boolean waiting) {
        this.match = match;
        this.buyer = f;
        this.inventory = Bukkit.createInventory(this, size, Chat.color(title));
        this.waiting = waiting;
    }

    @Override public Inventory getInventory() { return inventory; }

    private void set(int slot, ItemStack item, Consumer<Boolean> action) {
        inventory.setItem(slot, item);
        actions.put(slot, action);
    }

    @Override
    public void onClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player) || !player.getUniqueId().equals(buyer.id)
                || event.getClick() != ClickType.LEFT && event.getClick() != ClickType.RIGHT
                && event.getClick() != ClickType.SHIFT_LEFT) {
            return;
        }
        var action = actions.get(event.getRawSlot());
        if (action == null || !usable(player)) {
            return;
        }
        boolean shift = event.getClick() == ClickType.SHIFT_LEFT;
        // Bukkit 不允许在 InventoryClick 中直接切换界面。下 tick 再核对房间、界面和生命状态。
        match.later(() -> {
            if (usable(player) && player.getOpenInventory().getTopInventory().getHolder() == this) {
                action.accept(shift);
            }
        });
    }

    private boolean usable(Player player) {
        return player.isOnline() && match.fighter(player) == buyer
                && (waiting ? match.waiting() : match.running() && buyer.fighting() && match.nearShop(player));
    }

    static void teams(BedMatch match, Fighter f, Player player) {
        var menu = new ShopMenu(match, f, 9, "&8选择队伍", true);
        int slot = 0;
        for (Team t : match.teams) {
            String status = f.team == t ? "&a你在这支队伍" : "&e点击加入";
            menu.set(slot++, named(t.side.wool, t.side.title(),
                    "&7人数 " + match.size(t) + "/" + match.arena.teamSize(), status), shift -> {
                player.closeInventory();
                match.choose(player, t);
            });
        }
        player.openInventory(menu.inventory);
    }

    static void shop(BedMatch match, Fighter f, Player player, Product.Page page) {
        var menu = new ShopMenu(match, f, 54, "&8物品商店 · " + page.title, false);
        for (var category : Product.Page.values()) {
            int slot = category.ordinal();
            menu.set(slot, named(category.icon, (category == page ? "&a" : "&e") + category.title),
                    shift -> shop(match, f, player, category));
            menu.inventory.setItem(slot + 9, named(category == page ? Material.LIME_STAINED_GLASS_PANE
                    : Material.GRAY_STAINED_GLASS_PANE, " "));
        }
        if (page == Product.Page.QUICK) {
            var quick = match.plugin.profiles.quick(f.id);
            for (int slot : Product.QUICK_SLOTS) {
                Product item = quick.get(slot);
                if (item == null) {
                    menu.inventory.setItem(slot, named(Material.YELLOW_STAINED_GLASS_PANE,
                            "&7空槽位", "&7在分类页按住 Shift 左键选择商品"));
                } else {
                    menu.product(slot, player, page, item);
                }
            }
        } else {
            for (var item : Product.values()) {
                if (item.page == page) {
                    menu.product(item.slot, player, page, item);
                }
            }
        }
        player.openInventory(menu.inventory);
    }

    private void product(int slot, Player player, Product.Page page, Product product) {
        int level = buyer.owned(product);
        int index = Math.min(level, product.tiers.size() - 1);
        boolean max = level == product.tiers.size();
        var tier = product.tiers.get(index);
        ItemStack icon = match.gear.item(buyer, product, index);
        String name = "&e" + product.title + (product.tiers.size() == 1 ? "" : " · " + (index + 1) + " 级");
        boolean quick = page == Product.Page.QUICK;
        String price = max ? "&a已经拥有" : "&7价格 " + tier.cost() + " " + tier.currency().name;
        icon.editMeta(meta -> {
            meta.displayName(Chat.noItalic(Chat.color(name)));
            var lines = new java.util.ArrayList<String>();
            lines.add(price);
            if (product.tiers.size() > 1) {
                lines.add("&7死亡后降低一级，最低保留一级");
            }
            lines.add(quick ? "&7Shift 左键从快捷购买移除" : "&7Shift 左键添加至快捷购买");
            meta.lore(lines.stream().map(Chat::color).map(Chat::noItalic).toList());
        });
        set(slot, icon, shift -> {
            if (shift) {
                if (quick) {
                    match.plugin.profiles.setQuick(player, slot, null);
                } else {
                    chooseSlot(player, product);
                    return;
                }
            } else if (match.gear.buy(player, buyer, product)) {
                Chat.send(player, "&a购买成功 &f" + product.title + " ×" + product.count);
                player.playSound(player.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.65f, 1);
            }
            shop(match, buyer, player, page);
        });
    }

    private void chooseSlot(Player player, Product product) {
        var menu = new ShopMenu(match, buyer, 54, "&8选择快捷购买槽位", false);
        var quick = match.plugin.profiles.quick(buyer.id);
        for (int slot : Product.QUICK_SLOTS) {
            Product before = quick.get(slot);
            menu.set(slot, named(before == null ? Material.YELLOW_STAINED_GLASS_PANE : before.tiers.getFirst().type(),
                    before == null ? "&7空槽位" : "&f" + before.title, "&e点击设为 " + product.title), shift -> {
                match.plugin.profiles.setQuick(player, slot, product);
                shop(match, buyer, player, Product.Page.QUICK);
            });
        }
        player.openInventory(menu.inventory);
    }

    static void upgrades(BedMatch match, Fighter f, Player player, boolean traps) {
        var menu = new ShopMenu(match, f, 36, traps ? "&8购买陷阱" : "&8团队升级", false);
        if (traps) {
            for (Team.Trap trap : Team.Trap.values()) {
                int cost = 1 + f.team.traps.size();
                menu.set(10 + trap.ordinal(), named(trap.icon, "&e" + trap.title, "&7" + trap.description,
                        cost > 3 ? "&c陷阱队列已满" : "&b" + cost + " 钻石"), shift -> {
                    if (f.team.traps.size() < 3 && menu.pay(player, 1 + f.team.traps.size())) {
                        f.team.traps.add(trap);
                        match.tell(f.team, f.title() + " &a购买了 " + trap.title);
                    }
                    upgrades(match, f, player, false);
                });
            }
            menu.set(31, named(Material.ARROW, "&7返回团队升级"), shift -> upgrades(match, f, player, false));
        } else {
            for (Team.Upgrade upgrade : Team.Upgrade.values()) {
                int level = f.team.level(upgrade);
                String cost = level == upgrade.costs.length ? "&a已满级" : "&b" + upgrade.costs[level] + " 钻石";
                menu.set(10 + upgrade.ordinal(), named(upgrade.icon, "&e" + upgrade.title,
                        "&7等级 " + level + "/" + upgrade.costs.length, cost), shift -> {
                    int current = f.team.level(upgrade);
                    if (current < upgrade.costs.length && menu.pay(player, upgrade.costs[current])) {
                        f.team.upgrades.put(upgrade, current + 1);
                        match.upgraded(f.team, upgrade);
                        match.tell(f.team, f.title() + " &a购买了 " + upgrade.title + " " + (current + 1));
                    }
                    upgrades(match, f, player, false);
                });
            }
            menu.set(16, named(Material.LEATHER, "&e陷阱", "&7按购买顺序触发，最多 3 个"),
                    shift -> upgrades(match, f, player, true));
            int index = 0;
            for (Team.Trap trap : f.team.traps) {
                menu.inventory.setItem(30 + index++, named(trap.icon, "&f" + trap.title, "&7" + trap.description));
            }
            while (index < 3) {
                menu.inventory.setItem(30 + index++, named(Material.GRAY_STAINED_GLASS, "&7空陷阱槽"));
            }
        }
        player.openInventory(menu.inventory);
    }

    private boolean pay(Player player, int amount) {
        var inventory = player.getInventory();
        if (!inventory.contains(Material.DIAMOND, amount)) {
            Chat.send(player, "&c资源不足，需要 " + amount + " 颗钻石。");
            return false;
        }
        inventory.setStorageContents(Gear.payment(inventory, Material.DIAMOND, amount));
        return true;
    }
}
