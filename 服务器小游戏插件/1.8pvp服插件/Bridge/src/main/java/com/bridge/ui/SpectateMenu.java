package com.bridge.ui;

import com.bridge.BridgePlugin;
import com.bridge.game.Match;
import com.bridge.model.GameTeam;
import com.bridge.util.Items;
import com.bridge.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

import java.util.ArrayList;
import java.util.List;

/**
 * 观战菜单：列出当前所有未关闭的对局，点击进入观战。
 */
public class SpectateMenu {

    /** 菜单打开时保存一份对局快照，点击时按槽位索引，避免列表变化导致点错。 */
    public static class Holder implements InventoryHolder {
        private final List<Match> matches;

        public Holder(List<Match> matches) {
            this.matches = matches;
        }

        public List<Match> matches() {
            return matches;
        }

        @Override
        public Inventory getInventory() {
            return null;
        }
    }

    private static final int CLOSE_SLOT = 49;

    private final BridgePlugin plugin;

    public SpectateMenu(BridgePlugin plugin) {
        this.plugin = plugin;
    }

    public List<Match> activeMatches() {
        List<Match> list = new ArrayList<Match>();
        for (Match match : plugin.games().matches()) {
            if (match.state() != Match.State.CLOSED) {
                list.add(match);
            }
        }
        return list;
    }

    public void open(Player player) {
        List<Match> active = activeMatches();
        Inventory inventory = Bukkit.createInventory(new Holder(active), 54,
                Text.color("&8战桥 &7- &f观战"));
        for (int i = 0; i < active.size() && i < 45; i++) {
            Match match = active.get(i);
            inventory.setItem(i, Items.make(Material.EYE_OF_ENDER,
                    "&b&l" + match.arena().display(),
                    "&7模式: &f" + match.format().display(),
                    "&7状态: &e" + match.state().display(),
                    "&7比分: &c" + match.score(GameTeam.RED) + " &7- &9" + match.score(GameTeam.BLUE),
                    "&7人数: &f" + match.totalPlayers() + "&7/&f" + match.maxPlayers(),
                    "&7观战: &f" + match.spectatorCount() + " 人",
                    "",
                    "&a点击进入观战"));
        }
        if (active.isEmpty()) {
            inventory.setItem(22, Items.make(Material.PAPER, "&7当前没有可观的比赛",
                    "&7等有人开局后再来看看吧"));
        }
        inventory.setItem(CLOSE_SLOT, Items.make(Material.BARRIER, "&c关闭"));
        player.openInventory(inventory);
    }

    public void click(Player player, Holder holder, int slot) {
        if (slot == CLOSE_SLOT) {
            player.closeInventory();
            return;
        }
        List<Match> list = holder.matches();
        if (slot < 0 || slot >= list.size() || slot >= 45) {
            return;
        }
        Match match = list.get(slot);
        player.closeInventory();
        if (match.state() == Match.State.CLOSED) {
            plugin.lang().send(player, "spectate.closed");
            return;
        }
        plugin.games().spectate(player, match);
    }
}
