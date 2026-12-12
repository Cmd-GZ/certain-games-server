package com.classicbedwars;

import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.List;

/** 时间以游戏秒计。每局冻结一份设置，重载配置只影响新房间。 */
record Rules(int minimum, int regular, int half, int full, int respawn, int shield, int rejoin,
             int shoutCooldown, List<Integer> schedule, int ending) {
    enum Phase {
        DIAMOND_2("diamond-2", "钻石 II"), EMERALD_2("emerald-2", "绿宝石 II"),
        DIAMOND_3("diamond-3", "钻石 III"), EMERALD_3("emerald-3", "绿宝石 III"),
        BEDS("beds", "床全部摧毁"), DRAGONS("dragons", "末影龙来袭"), FINISH("finish", "比赛结束");

        final String key;
        final String label;

        Phase(String key, String label) {
            this.key = key;
            this.label = label;
        }
    }

    static Rules read(ConfigurationSection cfg) {
        List<Integer> times = new ArrayList<>();
        for (Phase phase : Phase.values()) {
            int time = seconds(cfg, "events." + phase.key);
            if (!times.isEmpty() && time <= times.getLast()) {
                throw new IllegalArgumentException("起床事件时间必须严格递增 " + phase.key);
            }
            times.add(time);
        }
        return new Rules(Math.max(2, cfg.getInt("waiting.minimum")), seconds(cfg, "waiting.regular"),
                seconds(cfg, "waiting.half-full"), seconds(cfg, "waiting.full"), seconds(cfg, "respawn"),
                seconds(cfg, "protection"), seconds(cfg, "rejoin"), seconds(cfg, "shout-cooldown"),
                List.copyOf(times), seconds(cfg, "ending"));
    }

    private static int seconds(ConfigurationSection cfg, String path) {
        int n = cfg.getInt(path);
        if (n <= 0 || n > 86400) {
            throw new IllegalArgumentException("无效时长 " + path);
        }
        return n;
    }

    int time(Phase phase) {
        return schedule.get(phase.ordinal());
    }

    int countdown(int players, int capacity) {
        return players < minimum ? -1 : players >= capacity ? full : players * 2 >= capacity ? half : regular;
    }

    static int nextLevelCost(int level) {
        return level < 5 ? 400 + level * 100 : level <= 10 ? 900 : 1000;
    }

    record Rate(int delay, int amount, int limit) {}

    // 还原原包 generators.yml 和 upgrades2.yml 的每级参数，锻造炉并非按固定倍数升级。
    static final List<Rate> IRON = List.of(new Rate(1, 4, 40), new Rate(2, 2, 41),
            new Rate(1, 2, 48), new Rate(1, 2, 64), new Rate(1, 4, 120));
    static final List<Rate> GOLD = List.of(new Rate(6, 2, 7), new Rate(3, 1, 14),
            new Rate(3, 2, 21), new Rate(3, 2, 29), new Rate(2, 4, 80));
    static final List<Rate> FORGE_EMERALD = List.of(new Rate(10, 1, 10), new Rate(10, 2, 20));
    static final List<Rate> DIAMOND = List.of(new Rate(30, 1, 4), new Rate(20, 1, 6), new Rate(15, 1, 8));
    static final List<Rate> EMERALD = List.of(new Rate(70, 1, 4), new Rate(50, 1, 6), new Rate(30, 1, 8));
}
