package com.classicbedwars;

import com.hub.api.GameState;
import com.hub.api.HubAPI;
import com.hub.room.RoomContext;
import com.hub.util.Chat;
import com.hub.util.LiveSidebar;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

import static com.classicbedwars.ClassicBedWarsPlugin.KEY;

final class MatchDisplay {
    private final BedMatch match;
    private final String map;

    MatchDisplay(BedMatch match, String map) {
        this.match = match;
        this.map = map;
    }

    void render(String status) {
        RoomContext.pushRoom(match.roomId());
        try {
            HubAPI.setArena(KEY, match.roomId(), match.waiting() ? GameState.WAITING : GameState.PLAYING,
                    match.players().size(), map + " · " + status);
        } finally {
            RoomContext.popRoom();
        }
        List<String> lines = new ArrayList<>();
        lines.add("&7地图 &f" + map);
        lines.add(status);
        if (match.waiting()) {
            lines.add("&7玩家 &f" + match.players().size() + "/" + match.capacity());
        }
        for (Team team : match.teams) {
            int count = match.size(team);
            String flag = match.waiting() ? "&f" + count + "/" + match.arena.teamSize()
                    : team.canRespawn() ? "&a✔" : count == 0 ? "&c✘" : "&e" + count;
            lines.add(team.side.title() + "  " + flag);
        }
        lines.add("&7/bw stats &8· &7/hub");
        List<LiveSidebar.Line> scores = new ArrayList<>();
        for (String line : lines) {
            scores.add(new LiveSidebar.Line(Chat.toLegacy(Chat.color(line)), lines.size() - scores.size()));
        }
        match.plugin.sidebar.update(match.roomId(), "&e&l起床战争", match.players(), scores);
        List<Player> online = match.online();
        if (online.isEmpty()) {
            return;
        }
        var board = online.getFirst().getScoreboard();
        for (Team team : match.teams) {
            String key = "bw_" + team.side.name();
            var entry = board.getTeam(key);
            if (entry == null) {
                entry = board.registerNewTeam(key);
                entry.color(team.side.color);
                entry.setCanSeeFriendlyInvisibles(true);
                entry.setOption(org.bukkit.scoreboard.Team.Option.COLLISION_RULE,
                        org.bukkit.scoreboard.Team.OptionStatus.NEVER);
            }
            var desired = new HashSet<String>();
            for (Player p : online) {
                if (match.fighter(p).team == team) {
                    desired.add(p.getName());
                    HubAPI.setTabNameColor(p.getUniqueId(), team.side.code);
                }
            }
            for (String name : entry.getEntries()) {
                if (!desired.remove(name)) {
                    entry.removeEntry(name);
                }
            }
            desired.forEach(entry::addEntry);
        }
    }
}
