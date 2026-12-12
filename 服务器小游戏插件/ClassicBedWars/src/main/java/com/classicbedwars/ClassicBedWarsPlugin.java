package com.classicbedwars;

import com.hub.api.HubAPI;
import com.hub.diagnostics.Failures;
import com.hub.room.RoomContext;
import com.hub.room.RoomManager;
import com.hub.session.EndReason;
import com.hub.session.PlayerSessions;
import com.hub.util.Chat;
import com.hub.util.LiveSidebar;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class ClassicBedWarsPlugin extends JavaPlugin {
    static final String KEY = "classicbedwars";
    final Squads squads = new Squads();
    private final Map<String, BedMatch> matches = new LinkedHashMap<>();
    private YamlConfiguration arenas;
    private Rules settings;
    LiveSidebar sidebar;
    Profiles profiles;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        if (!new File(getDataFolder(), "arenas.yml").isFile()) {
            saveResource("arenas.yml", false);
        }
        loadSettings();
        profiles = new Profiles(new File(getDataFolder(), "legacy.yml"));
        sidebar = new LiveSidebar(this);
        HubAPI.registerLobbyHandler(player -> {
            if (PlayerSessions.sessionOf(player.getUniqueId()) instanceof BedMatch match) {
                match.depart(player, false);
            }
        });
        getServer().getScheduler().runTaskTimer(this, () -> {
            squads.expire();
            profiles.save();
        }, 200, 200);
    }

    private void loadSettings() {
        reloadConfig();
        Rules next = Rules.read(getConfig());
        YamlConfiguration maps = YamlConfiguration.loadConfiguration(new File(getDataFolder(), "arenas.yml"));
        if (maps.getKeys(false).isEmpty()) {
            throw new IllegalArgumentException("传统起床战争缺少可用地图");
        }
        arenas = maps;
        settings = next;
    }

    @Override
    public void onDisable() {
        List.copyOf(matches.values()).forEach(match -> match.end(EndReason.ADMIN_STOP));
        if (profiles != null) {
            profiles.save();
        }
        if (sidebar != null) {
            sidebar.dispose();
        }
    }

    void closed(BedMatch match) {
        matches.remove(match.roomId(), match);
    }

    private void enter(Player p, String roomId) {
        var room = RoomManager.room(roomId);
        if (room == null || !KEY.equals(room.game()) || room.world != p.getWorld()
                || RoomContext.roomOfPlayer(p.getUniqueId()) != room) {
            Chat.send(p, "&c请从主城进入传统起床房间。");
            return;
        }
        try {
            BedMatch match = matches.computeIfAbsent(roomId, id -> new BedMatch(this, room,
                    Arena.read(room, arenas.getConfigurationSection(room.map())), settings));
            if (!match.add(p)) {
                Chat.send(p, "&c房间已经满员或不再允许加入。");
                HubAPI.teleportToLobby(p);
            } else {
                squads.follow(p, match);
            }
        } catch (RuntimeException ex) {
            Failures.recordAndWarn("ClassicBedWars.进房/" + roomId, ex);
            BedMatch failed = matches.get(roomId);
            if (failed != null) {
                failed.end(EndReason.ERROR);
            } else if (RoomManager.room(roomId) == room) {
                RoomManager.delete(roomId);
            }
            Chat.send(p, "&c起床场地加载失败，请联系管理员。");
            HubAPI.teleportToLobby(p);
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String action = switch (command.getName()) {
            case "shout", "rejoin" -> command.getName();
            default -> args.length == 0 ? "gui" : args[0].toLowerCase(Locale.ROOT);
        };
        Player player = sender instanceof Player p ? p : null;
        BedMatch current = player != null && PlayerSessions.sessionOf(player.getUniqueId())
                instanceof BedMatch match ? match : null;
        String value = args.length > 1 ? args[1] : "";
        switch (action) {
            case "start", "stop", "reload" -> {
                if (player != null && !player.hasPermission("classicbedwars.admin")) {
                    Chat.send(sender, "&c需要传统起床管理权限。");
                    return true;
                }
                var target = value.isBlank() ? current : matches.get(value);
                if (action.equals("reload")) {
                    try {
                        loadSettings();
                    } catch (RuntimeException ex) {
                        Failures.recordAndWarn("ClassicBedWars.重载", ex);
                        Chat.send(sender, "&c重载失败，保持原配置。");
                    }
                } else if (target == null) {
                    Chat.send(sender, "&c该房间没有传统起床会话。");
                } else if (action.equals("stop")) {
                    target.end(EndReason.ADMIN_STOP);
                } else {
                    target.startNow(sender);
                }
            }
            case "stats" -> profiles.show(sender, value.isBlank() ? sender.getName() : value);
            case "top" -> profiles.top(sender);
            default -> {
                if (player == null) {
                    Chat.send(sender, "&7/bw start|stop <房间>，/bw stats <玩家>，/bw top");
                    return true;
                }
                switch (action) {
                    case "join" -> {
                        if (RoomContext.currentRoomId() != null) {
                            enter(player, RoomContext.currentRoomId());
                        } else if (RoomManager.room(value) != null && KEY.equals(RoomManager.room(value).game())) {
                            player.performCommand("hub join " + value);
                        } else {
                            String mode = switch (value.toLowerCase(Locale.ROOT)) {
                                case "4v4v4v4", "四人" -> "四人";
                                case "solo", "单挑" -> "单挑";
                                case "doubles", "双人" -> "双人";
                                default -> "";
                            };
                            player.performCommand("hub play " + KEY + (mode.isEmpty() ? "" : " " + mode));
                        }
                    }
                    case "rejoin" -> matches.values().stream().filter(m -> m.acceptsLateJoin(player)).findFirst()
                            .ifPresentOrElse(m -> player.performCommand("hub join " + m.roomId()),
                                    () -> Chat.send(player, "&7当前没有可重连的传统起床对局。"));
                    case "leave", "lobby" -> HubAPI.teleportToLobby(player);
                    case "team" -> {
                        if (current != null && current.waiting()) {
                            current.chooseByName(player, value);
                        }
                    }
                    case "party" -> squads.command(player, args);
                    case "shout" -> {
                        if (current != null) {
                            int from = command.getName().equals("shout") ? 0 : 1;
                            current.shout(player, String.join(" ", Arrays.copyOfRange(args, from, args.length)));
                        }
                    }
                    case "gui", "menu" -> player.performCommand("hub play " + KEY);
                    default -> Chat.send(player, "&e/bw gui · join · team · party · stats · top · rejoin · leave");
                }
            }
        }
        return true;
    }
}
