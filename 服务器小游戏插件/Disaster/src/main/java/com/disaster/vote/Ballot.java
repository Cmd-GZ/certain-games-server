package com.disaster.vote;

import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 一人一票，可改票。弃权也计入参与人数，同票按配置顺序。 */
final class Ballot {
    private Ballot() { }

    static List<String> select(Collection<UUID> players, Map<UUID, String> votes, List<String> options,
                               double threshold, int limit) {
        if (players.isEmpty()) return List.of();
        int required = Math.max(1, (int) Math.ceil(players.size() * threshold));
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (String id : options) counts.put(id, 0);
        for (UUID player : players) {
            String vote = votes.get(player);
            if (vote != null) counts.computeIfPresent(vote, (key, count) -> count + 1);
        }
        return counts.entrySet().stream().filter(e -> e.getValue() >= required)
                .sorted(Map.Entry.comparingByValue(Comparator.reverseOrder()))
                .limit(Math.max(1, limit)).map(Map.Entry::getKey).toList();
    }
}
