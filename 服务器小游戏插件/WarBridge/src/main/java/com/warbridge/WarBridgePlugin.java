package com.warbridge;

import com.hub.api.HubAPI;
import com.hub.data.PlayerStats;
import com.hub.diagnostics.Failures;
import com.hub.room.RoomContext;
import com.hub.room.RoomManager;
import com.hub.session.EndReason;
import com.hub.session.PlayerSessions;
import com.hub.util.Chat;
import com.hub.util.LiveSidebar;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

public final class WarBridgePlugin extends JavaPlugin {
    static final String KEY = "warbridge";
    static final String[] KIT_ITEMS = {"sword", "bow", "apple", "pickaxe", "blocks", "arrows", "blocks2", "blocks3"};
    private static final int[] DEFAULT_SLOTS = {0, 1, 2, 3, 4, 9, 5, 6};

    private final Map<String, BridgeMatch> matches = new HashMap<>();
    private LiveSidebar sidebar;
    private YamlConfiguration arenas;
    private YamlConfiguration stats;
    private YamlConfiguration kitLayouts;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        if (!new File(getDataFolder(), "arenas.yml").isFile()) {
            saveResource("arenas.yml", false);
        }
        reloadArenas();
        sidebar = new LiveSidebar(this);
        stats = PlayerStats.load(KEY, new File(getDataFolder(), "stats.yml"));
        kitLayouts = YamlConfiguration.loadConfiguration(layoutFile());
        HubAPI.registerLobbyHandler(player -> {
            if (PlayerSessions.sessionOf(player.getUniqueId()) instanceof BridgeMatch match) {
                match.depart(player);
            }
        });
    }

    @Override
    public void onDisable() {
        List.copyOf(matches.values()).forEach(match -> match.end(EndReason.ADMIN_STOP));
        if (sidebar != null) {
            sidebar.dispose();
        }
    }

    private void reloadArenas() {
        arenas = YamlConfiguration.loadConfiguration(new File(getDataFolder(), "arenas.yml"));
    }

    LiveSidebar sidebar() {
        return sidebar;
    }

    void closed(BridgeMatch match) {
        matches.remove(match.roomId(), match);
    }

    void increment(UUID player, String name, String statistic) {
        String path = "players." + player + ".";
        stats.set(path + "name", name);
        stats.set(path + statistic, stats.getInt(path + statistic) + 1);
    }

    void saveStats() {
        try {
            PlayerStats.save(KEY, stats);
        } catch (IOException ex) {
            Failures.recordAndWarn("WarBridge 战绩保存", ex);
        }
    }

    int[] slots(UUID player) {
        int[] values = DEFAULT_SLOTS.clone();
        boolean[] used = new boolean[36];
        for (int i = 0; i < values.length; i++) {
            int requested = kitLayouts.getInt("players." + player + "." + KIT_ITEMS[i], values[i]);
            if (requested < 0 || requested >= 36 || used[requested]) {
                requested = 0;
                while (used[requested]) {
                    requested++;
                }
            }
            used[requested] = true;
            values[i] = requested;
        }
        return values;
    }

    private File layoutFile() {
        return new File(getDataFolder(), "kits.yml");
    }

    private void editKit(Player player, String[] args) {
        if (PlayerSessions.sessionOf(player.getUniqueId()) != null) {
            Chat.send(player, "&c回主城后才能编辑战桥装备。");
            return;
        }
        if (args.length != 3) {
            Chat.send(player, "&e/wb kit <物品> <1–36> &7可调整装备槽位，已有物品会交换位置。");
            Chat.send(player, "&7物品：" + String.join("、", KIT_ITEMS));
            return;
        }
        int item = List.of(KIT_ITEMS).indexOf(args[1].toLowerCase(Locale.ROOT));
        int slot;
        try {
            slot = Integer.parseInt(args[2]) - 1;
        } catch (NumberFormatException ex) {
            Chat.send(player, "&c请输入 1–36 的槽位。");
            return;
        }
        if (item < 0 || slot < 0 || slot >= 36) {
            Chat.send(player, "&c未知物品或槽位，输入 /wb kit 查看用法。");
            return;
        }
        int[] positions = slots(player.getUniqueId());
        for (int i = 0; i < positions.length; i++) {
            if (positions[i] == slot) {
                positions[i] = positions[item];
                break;
            }
        }
        positions[item] = slot;
        YamlConfiguration next = YamlConfiguration.loadConfiguration(layoutFile());
        for (int i = 0; i < positions.length; i++) {
            next.set("players." + player.getUniqueId() + "." + KIT_ITEMS[i], positions[i]);
        }
        try {
            next.save(layoutFile());
            kitLayouts = next;
            Chat.send(player, "&a装备槽位已保存。");
        } catch (IOException ex) {
            Failures.recordAndWarn("WarBridge 装备布局保存", ex);
            Chat.send(player, "&c装备布局保存失败。");
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String action = args.length == 0 ? "help" : args[0].toLowerCase(Locale.ROOT);
        String roomId = RoomContext.currentRoomId();
        if (roomId == null && args.length > 1) {
            roomId = args[1];
        }
        BridgeMatch match = roomId == null ? null : matches.get(roomId);
        if (sender instanceof Player player && match == null
                && PlayerSessions.sessionOf(player.getUniqueId()) instanceof BridgeMatch current) {
            match = current;
        }
        switch (action) {
            case "join" -> {
                if (sender instanceof Player player) {
                    if (RoomContext.currentRoomId() == null) {
                        if (roomId != null && RoomManager.room(roomId) != null
                                && KEY.equals(RoomManager.room(roomId).game())) {
                            player.performCommand("hub join " + roomId);
                        } else {
                            Chat.send(player, "&e请从主城指南针选择战桥模式，或使用 /wb join <房间名>。");
                        }
                    } else {
                        joinRoom(player, roomId);
                    }
                }
            }
            case "start", "stop", "reload" -> {
                if (!sender.hasPermission("warbridge.admin") && sender instanceof Player) {
                    Chat.send(sender, "&c需要战桥管理权限。");
                } else if ("reload".equals(action)) {
                    reloadConfig();
                    reloadArenas();
                } else if (match == null) {
                    Chat.send(sender, "&c该战桥房间还没有玩家。");
                } else if ("start".equals(action)) {
                    if (!match.startCountdown(true)) {
                        Chat.send(sender, "&c须在等待阶段且红蓝双方都有人。");
                    }
                } else {
                    match.end(EndReason.ADMIN_STOP);
                }
            }
            case "leave", "lobby" -> {
                if (sender instanceof Player player) {
                    HubAPI.teleportToLobby(player);
                }
            }
            case "ready" -> {
                if (sender instanceof Player player && match != null) {
                    match.toggleReady(player);
                }
            }
            case "team" -> {
                if (sender instanceof Player player && match != null && args.length > 1) {
                    var side = switch (args[1].toLowerCase(Locale.ROOT)) {
                        case "red", "红", "红队" -> BridgeArena.Side.RED;
                        case "blue", "蓝", "蓝队" -> BridgeArena.Side.BLUE;
                        default -> null;
                    };
                    if (side != null) {
                        match.chooseTeam(player, side);
                    }
                }
            }
            case "kit" -> {
                if (sender instanceof Player player) {
                    editKit(player, args);
                }
            }
            case "stats" -> showStats(sender, args.length > 1 ? args[1] : sender.getName());
            case "top" -> showTop(sender);
            default -> Chat.send(sender, "&b战桥 &7| 主城指南针选择战桥，/wb ready、/wb team、/wb kit、/wb stats、/wb top");
        }
        return true;
    }

    private void joinRoom(Player player, String id) {
        RoomManager.Room room = RoomManager.room(id);
        if (room == null || !KEY.equals(room.game())) {
            HubAPI.teleportToLobby(player);
            return;
        }
        try {
            BridgeMatch match = matches.computeIfAbsent(id, key -> {
                var world = room.arenasOf(KEY).stream().map(RoomManager.ArenaSlot::world)
                        .findFirst().orElse(room.world);
                var arena = BridgeArena.read(arenas.getConfigurationSection("arenas." + room.policy("arena", "")),
                        world, Integer.parseInt(room.policy("team-size", "1")));
                return new BridgeMatch(this, room, arena);
            });
            if (!match.add(player)) {
                Chat.send(player, "&c战桥房间已满或正在结算。");
                HubAPI.teleportToLobby(player);
            }
        } catch (RuntimeException ex) {
            Failures.recordAndWarn("WarBridge 建立房间 " + id, ex);
            BridgeMatch match = matches.get(id);
            if (match != null) {
                match.end(EndReason.ERROR);
            }
            Chat.send(player, "&c战桥场地配置有误。");
            HubAPI.teleportToLobby(player);
        }
    }

    private void showStats(CommandSender viewer, String name) {
        ConfigurationSection players = stats.getConfigurationSection("players");
        if (players != null) {
            for (String id : players.getKeys(false)) {
                ConfigurationSection record = players.getConfigurationSection(id);
                if (record != null && name.equalsIgnoreCase(record.getString("name"))) {
                    Chat.send(viewer, "&b" + name + " &7| 胜 " + record.getInt("wins") + " 负 "
                            + record.getInt("losses") + " 进球 " + record.getInt("goals")
                            + " 击杀 " + record.getInt("kills") + " 死亡 " + record.getInt("deaths"));
                    return;
                }
            }
        }
        Chat.send(viewer, "&7尚无该玩家的战桥战绩。");
    }

    private void showTop(CommandSender viewer) {
        Chat.send(viewer, "&b战桥胜场排行");
        ConfigurationSection players = stats.getConfigurationSection("players");
        if (players == null) {
            return;
        }
        players.getKeys(false).stream().map(players::getConfigurationSection)
                .filter(java.util.Objects::nonNull)
                .sorted(Comparator.comparingInt((ConfigurationSection p) -> p.getInt("wins")).reversed()
                        .thenComparing(p -> p.getString("name", "")))
                .limit(10).forEach(p -> Chat.send(viewer, "&f" + p.getString("name") + " &7" + p.getInt("wins") + " 胜"));
    }
}
