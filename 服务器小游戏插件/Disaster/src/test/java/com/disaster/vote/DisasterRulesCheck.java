package com.disaster.vote;

import com.disaster.DisasterArenaSettings;
import com.disaster.disaster.DisasterDef;
import com.disaster.disaster.DisasterRegistry;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** 自检只读模块自带的出厂配置，不创建 Bukkit 服务器或覆盖现场文件。 */
public final class DisasterRulesCheck {
    public static void main(String[] args) throws Exception {
        UUID a = new UUID(0, 1), b = new UUID(0, 2), c = new UUID(0, 3);
        var rules = List.of("one-heart", "pvp", "swapper");
        var votes = Map.of(a, "pvp", b, "one-heart", c, "pvp");
        check(Ballot.select(List.of(a,b,c), votes, rules, .5, 2).equals(List.of("pvp")), "三人两票");
        check(Ballot.select(List.of(a,b), votes, rules, .5, 2).equals(rules.subList(0, 2)), "退出票作废");
        check(Ballot.select(List.of(a,b), votes, rules, .5, 1).equals(List.of("one-heart")), "同票限额");
        check(Ballot.select(List.of(a,b,c), Map.of(a,"pvp"), rules, .5, 2).isEmpty(), "弃权计入分母");
        check(Ballot.select(List.of(a), Map.of(a,"invalid"), rules, 0, 2).isEmpty(), "无效票");
        check(Ballot.select(List.of(), votes, rules, .5, 2).isEmpty(), "空房");
        var defaults = new YamlConfiguration();
        var disasters = new YamlConfiguration();
        defaults.load(new File(args[0], "config.yml"));
        disasters.load(new File(args[0], "disasters.yml"));
        var base = new DisasterArenaSettings(defaults, disasters, null);
        var all = DisasterRegistry.all();
        var ids = all.stream().map(DisasterDef::id).collect(Collectors.toSet());
        check(ids.size() == 35 && ids.equals(disasters.getConfigurationSection("disasters").getKeys(false)),
                "配置与注册表");
        check(ids.stream().filter(id -> !base.isDisasterEnabled(id)).collect(Collectors.toSet())
                .equals(Set.of("blizzard", "cobwebs")), "默认禁用名单");
        check(!base.isPartyMode() && all.stream().filter(d -> base.isDisasterEnabled(d.id()))
                .filter(d -> !d.partyOnly()).count() == 28, "常规模式候选");
        check(base.getMaxSimultaneous() == 2 && base.getGameSeconds() == 300, "默认上限");
        for (DisasterDef def : all) {
            check(ids.containsAll(def.incompatible()), "互斥定义 " + def.id());
            check(DisasterRegistry.create(def.id()) != DisasterRegistry.create(def.id()), "独立实例 " + def.id());
        }
        var map = new YamlConfiguration();
        map.set("enabled-disasters", List.of("blizzard"));
        map.set("party-mode", true);
        var custom = new DisasterArenaSettings(defaults, disasters, map);
        check(custom.isPartyMode() && custom.isDisasterEnabled("blizzard") && !custom.isDisasterEnabled("acid-rain")
                && !base.isPartyMode() && !base.isDisasterEnabled("blizzard"), "场地覆盖隔离");
        System.out.println("末日降临投票、默认池、35 种灾难实例与场地隔离检查通过");
    }

    private static void check(boolean condition, String name) {
        if (!condition) throw new AssertionError(name);
    }
}
