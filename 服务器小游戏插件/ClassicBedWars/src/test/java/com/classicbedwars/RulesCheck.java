package com.classicbedwars;

import org.bukkit.configuration.file.YamlConfiguration;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** 用真实默认配置验证开局门槛和时间表快照，不需要启动 Paper。 */
public final class RulesCheck {
    public static void main(String[] args) throws Exception {
        var cfg = new YamlConfiguration();
        cfg.loadFromString(Files.readString(Path.of(args[0])));
        Rules rules = Rules.read(cfg);
        for (int capacity : List.of(8, 16)) {
            if (rules.countdown(1, capacity) != -1 || rules.countdown(2, capacity) != 40
                    || rules.countdown(capacity / 2, capacity) != 25 || rules.countdown(capacity, capacity) != 5) {
                throw new AssertionError("倒计时门槛错误，容量 " + capacity);
            }
        }
        cfg.set("events.beds", 1500);
        if (rules.time(Rules.Phase.BEDS) != 1800 || Rules.read(cfg).time(Rules.Phase.BEDS) != 1500
                || !rules.schedule().equals(List.of(360, 720, 1080, 1440, 1800, 2400, 2520))) {
            throw new AssertionError("修改配置影响了已经开始的比赛");
        }
        cfg.set("events.beds", 1440);
        try {
            Rules.read(cfg);
            throw new AssertionError("必须拒绝倒序或重叠的事件时间");
        } catch (IllegalArgumentException expected) {
            if (!expected.getMessage().contains("beds")) {
                throw expected;
            }
        }
        System.out.println("✔ 传统起床倒计时、升级与终局时间、配置隔离");
    }
}
