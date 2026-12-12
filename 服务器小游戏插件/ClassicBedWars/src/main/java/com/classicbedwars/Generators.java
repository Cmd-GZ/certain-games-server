package com.classicbedwars;

import com.hub.util.Chat;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Display;
import org.bukkit.entity.Item;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;

import static com.classicbedwars.Team.Upgrade.FORGE;

/** 一秒一轮。熔炉和公共资源点是分别计时的，所有物品只在当前房间产生。 */
final class Generators {
    private final BedMatch match;
    private final List<Node> nodes = new ArrayList<>();
    private int diamond;
    private int emerald;

    Generators(BedMatch match) {
        this.match = match;
    }

    void open() {
        for (Team team : match.teams) {
            for (Location point : team.base.forge()) {
                nodes.add(new Node(point, Material.IRON_INGOT, team));
                nodes.add(new Node(point, Material.GOLD_INGOT, team));
                nodes.add(new Node(point, Material.EMERALD, team));
            }
        }
        match.arena.diamonds().forEach(point -> nodes.add(new Node(point, Material.DIAMOND, null)));
        match.arena.emeralds().forEach(point -> nodes.add(new Node(point, Material.EMERALD, null)));
    }

    void promote(Rules.Phase next) {
        switch (next) {
            case DIAMOND_2, DIAMOND_3 -> diamond++;
            case EMERALD_2, EMERALD_3 -> emerald++;
            default -> throw new IllegalArgumentException("未知的资源升级 " + next);
        }
    }

    void produce() {
        nodes.forEach(Node::produce);
    }

    void close() {
        nodes.forEach(Node::close);
        nodes.clear();
    }

    static TextDisplay label(Location point, String lines) {
        return point.getWorld().spawn(point, TextDisplay.class, entity -> {
            entity.text(Chat.color(lines));
            entity.setBillboard(Display.Billboard.CENTER);
            entity.setShadowed(true);
            entity.setPersistent(false);
        });
    }

    private final class Node {
        final Location point;
        final Material material;
        final Team team;
        final TextDisplay text;
        final ItemDisplay icon;
        int remaining = -1;

        Node(Location point, Material material, Team team) {
            this.point = point;
            this.material = material;
            this.team = team;
            if (team == null) {
                text = label(point.clone().add(0, 2.5, 0), "");
                icon = point.getWorld().spawn(point.clone().add(0, 1.8, 0), ItemDisplay.class, e -> {
                    e.setItemStack(new ItemStack(material == Material.DIAMOND ? Material.DIAMOND_BLOCK
                            : Material.EMERALD_BLOCK));
                    e.setPersistent(false);
                    e.setTeleportDuration(20);
                });
            } else {
                text = null;
                icon = null;
            }
        }

        private Rules.Rate rate() {
            if (team == null) {
                return material == Material.DIAMOND ? Rules.DIAMOND.get(diamond) : Rules.EMERALD.get(emerald);
            }
            int level = team.level(FORGE);
            return switch (material) {
                case IRON_INGOT -> Rules.IRON.get(level);
                case GOLD_INGOT -> Rules.GOLD.get(level);
                case EMERALD -> level < 3 ? null : Rules.FORGE_EMERALD.get(level - 3);
                default -> throw new IllegalStateException("未知熔炉资源 " + material);
            };
        }

        void produce() {
            Rules.Rate rate = rate();
            if (rate == null) {
                return;
            }
            // 原插件从 delay 倒数到 0，在下一次调用 spawn 时才产出。
            if (remaining < 0) {
                remaining = rate.delay();
            }
            if (remaining == 0) {
                remaining = rate.delay();
                generate(rate);
            } else {
                remaining--;
            }
            if (text != null) {
                String name = material == Material.DIAMOND ? "&b钻石 " + (diamond + 1) : "&a绿宝石 " + (emerald + 1);
                text.text(Chat.color(name + " 级\n&e" + (remaining + 1) + " 秒后生成"));
                icon.setRotation(icon.getYaw() + 60, 0);
            }
        }

        private void generate(Rules.Rate rate) {
            int existing = 0;
            for (Item drop : point.getWorld().getNearbyEntitiesByType(Item.class, point, 3)) {
                if (drop.getItemStack().getType() == material) {
                    existing += drop.getItemStack().getAmount();
                }
            }
            if (existing >= rate.limit()) {
                return;
            }
            if (team != null && match.size(team) != 1) {
                List<Player> nearby = point.getWorld().getNearbyPlayers(point, 1, match::fighting).stream().toList();
                if (nearby.size() > 1) {
                    for (Player p : nearby) {
                        p.getInventory().addItem(new ItemStack(material, rate.amount())).values().forEach(this::drop);
                    }
                    return;
                }
            }
            for (int i = 0; i < rate.amount(); i++) {
                drop(new ItemStack(material));
            }
        }

        private void drop(ItemStack item) {
            point.getWorld().dropItem(point, item, e -> {
                e.setVelocity(new Vector());
                e.setCanMobPickup(false);
                e.setPersistent(false);
            });
        }

        void close() {
            if (text != null) {
                text.remove();
                icon.remove();
            }
        }
    }
}
