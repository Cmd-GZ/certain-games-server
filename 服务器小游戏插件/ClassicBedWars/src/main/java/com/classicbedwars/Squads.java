package com.classicbedwars;

import com.hub.api.HubAPI;
import com.hub.session.PlayerSessions;
import com.hub.util.Chat;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** /party 已归街机派对使用。起床小队按 UUID 组队，确认入队后才跟随队长进入等待室。 */
final class Squads {
    private record Invite(UUID leader, long expiry) {}
    private final Map<UUID, Invite> invites = new HashMap<>();
    private final Map<UUID, LinkedHashSet<UUID>> groups = new HashMap<>();

    private UUID leader(UUID id) {
        return groups.getOrDefault(id, new LinkedHashSet<>()).stream().findFirst().orElse(id);
    }

    private boolean available(Player player) {
        UUID id = player.getUniqueId();
        return PlayerSessions.sessionOf(id) == null && !HubAPI.isSpectating(id);
    }

    void command(Player player, String[] args) {
        UUID id = player.getUniqueId();
        UUID leader = leader(id);
        String sub = args.length > 1 ? args[1].toLowerCase(java.util.Locale.ROOT) : "";
        switch (sub) {
            case "invite" -> {
                Player other = args.length > 2 ? Bukkit.getPlayerExact(args[2]) : null;
                if (other == null || other.equals(player) || !leader.equals(id)
                        || groups.containsKey(other.getUniqueId()) || !available(player) || !available(other)) {
                    Chat.send(player, "&c请由队长在主城邀请空闲的玩家。");
                    return;
                }
                invites.put(other.getUniqueId(), new Invite(id, System.currentTimeMillis() + 60_000));
                Chat.send(other, "&e" + player.getName() + " 邀请你一起玩传统起床。60 秒内输入 /bw party accept 跟随队长进房。");
                Chat.send(player, "&a已邀请 " + other.getName());
            }
            case "accept" -> {
                Invite invite = invites.remove(id);
                Player host = invite == null ? null : Bukkit.getPlayer(invite.leader());
                if (host == null || invite.expiry() < System.currentTimeMillis() || groups.containsKey(id)
                        || !leader(invite.leader()).equals(invite.leader()) || !available(host) || !available(player)) {
                    Chat.send(player, "&c邀请无效或有人已进房。");
                    return;
                }
                var group = groups.computeIfAbsent(invite.leader(), ignored -> new LinkedHashSet<>());
                group.add(invite.leader());
                if (group.size() >= 16) {
                    Chat.send(player, "&c小队已满。");
                    return;
                }
                group.add(id);
                groups.put(id, group);
                Chat.send(host, "&a" + player.getName() + " 已加入你的小队。");
                Chat.send(player, "&a已加入小队。使用 /bw party leave 退出。");
            }
            case "leave", "disband" -> {
                remove(id);
                Chat.send(player, "&7已退出起床小队。");
            }
            case "list" -> Chat.send(player, "&e小队成员 " + String.join("、", members(id).stream()
                    .map(Bukkit::getPlayer).filter(java.util.Objects::nonNull).map(Player::getName).toList()));
            default -> Chat.send(player, "&e/bw party invite <玩家> &7· /bw party accept · /bw party list · /bw party leave");
        }
    }

    List<UUID> members(UUID id) {
        return groups.containsKey(id) ? List.copyOf(groups.get(id)) : List.of(id);
    }

    void follow(Player player, BedMatch match) {
        UUID id = player.getUniqueId();
        if (!leader(id).equals(id) || !groups.containsKey(id) || !match.waiting()) {
            return;
        }
        for (UUID member : members(id)) {
            if (member.equals(id)) {
                continue;
            }
            Player friend = Bukkit.getPlayer(member);
            if (friend != null && available(friend)) {
                friend.performCommand("hub join " + match.roomId());
            }
        }
    }

    private void remove(UUID id) {
        invites.remove(id);
        var group = groups.remove(id);
        if (group != null) {
            boolean disband = group.getFirst().equals(id);
            group.remove(id);
            if (disband || group.size() == 1) {
                group.forEach(groups::remove);
            }
        }
    }

    void expire() {
        invites.entrySet().removeIf(e -> e.getValue().expiry() < System.currentTimeMillis());
        for (UUID member : List.copyOf(groups.keySet())) {
            if (Bukkit.getPlayer(member) == null) {
                remove(member);
            }
        }
    }
}
