package com.hub.room;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 地图登记表（{@code plugins/MiniGameLib/maps.yml}）的读取与查询。
 *
 * <p>单一事实源：一张地图需要哪些世界、每个世界里的区域与规则，只写在这里。
 * 游戏侧 {@code init} 从 {@link GameMap} 读数据，**具体的开局动作仍由游戏自己写**。
 */
public final class GameMaps {

    private static final Map<String, Map<String, GameMap>> BY_GAME = new LinkedHashMap<>();

    private GameMaps() {
    }

    /** 从数据目录读取（首次自动从 jar 复制）。 */
    @SuppressWarnings("unused")
    static void load(JavaPlugin plugin) {
        BY_GAME.clear();
        File f = new File(plugin.getDataFolder(), "maps.yml");
        if (!f.isFile()) {
            plugin.saveResource("maps.yml", false);
        }
        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(f);
        ConfigurationSection maps = cfg.getConfigurationSection("maps");
        if (maps == null) {
            plugin.getLogger().warning("[地图] maps.yml 里没有 maps: 段");
            return;
        }
        for (String game : maps.getKeys(false)) {
            ConfigurationSection gm = maps.getConfigurationSection(game);
            if (gm == null) {
                continue;
            }
            Map<String, GameMap> byName = new LinkedHashMap<>();
            for (String mapName : gm.getKeys(false)) {
                ConfigurationSection m = gm.getConfigurationSection(mapName);
                if (m == null) {
                    continue;
                }
                List<GameMap.WorldPlan> plans = new ArrayList<>();
                for (Map<?, ?> raw : m.getMapList("worlds")) {
                    String tpl = str(raw.get("template"));
                    if (tpl == null || tpl.isBlank()) {
                        continue;
                    }
                    WorldTemplate.Rules rules = rules(raw.get("rules"), WorldTemplate.Rules.defaults());
                    List<GameMap.RegionPlan> regions = new ArrayList<>();
                    Object rr = raw.get("regions");
                    if (rr instanceof List<?> list) {
                        for (Object one : list) {
                            if (!(one instanceof Map<?, ?> r)) {
                                continue;
                            }
                            Object boxObj = r.get("box");
                            Map<?, ?> box = boxObj instanceof Map<?, ?> bmp ? bmp : r;
                            regions.add(new GameMap.RegionPlan(
                                    str(r.get("name")) == null ? "" : str(r.get("name")),
                                    dbl(box.get("x1")), dbl(box.get("y1")), dbl(box.get("z1")),
                                    dbl(box.get("x2")), dbl(box.get("y2")), dbl(box.get("z2")),
                                    r.get("rules") == null ? null : rules(r.get("rules"), rules),
                                    str(r.get("game"))));
                        }
                    }
                    GameMap.CropSpec crop = parseCrop(raw.get("crop"));
                    plans.add(new GameMap.WorldPlan(tpl, rules, regions, crop));
                }
                GameMap.Entry entry = null;
                ConfigurationSection es = m.getConfigurationSection("entry");
                if (es != null) {
                    // yaw/pitch 可选（缺省 0 = 朝南平视），老地图定义不用改
                    entry = new GameMap.Entry(es.getString("template", ""),
                            es.getDouble("x"), es.getDouble("y"), es.getDouble("z"),
                            (float) es.getDouble("yaw", 0.0), (float) es.getDouble("pitch", 0.0));
                }
                java.util.Map<String, String> policy = new java.util.LinkedHashMap<>();
                var polSec = m.getConfigurationSection("policy");
                if (polSec != null) {
                    for (String pk : polSec.getKeys(false)) {
                        policy.put(pk, String.valueOf(polSec.get(pk)));
                    }
                }
                if (policy.containsKey("combat")) {
                    try {
                        com.hub.api.CombatRule.parse(policy.get("combat"));
                    } catch (IllegalArgumentException ex) {
                        com.hub.diagnostics.Failures.recordAndWarn("GameMaps.战斗规则/" + game + "/" + mapName, ex);
                        continue;
                    }
                }
                byName.put(mapName, new GameMap(game, mapName, plans, entry, Map.copyOf(policy)));
            }
            if (!byName.isEmpty()) {
                BY_GAME.put(game, byName);
            }
        }
        plugin.getLogger().info("[地图] 已登记 " + BY_GAME.size() + " 个游戏 / "
                + BY_GAME.values().stream().mapToInt(Map::size).sum() + " 张地图");
    }

    /**
     * 把一张**子小游戏**的地图**套壳**成"只有一个游戏的派对"地图。
     *
     * <p>为什么需要：子小游戏被单独打开时，按 D15 应当走**派对**的流程（{@code PARTY_OF_ONE}），
     * 房间的拥有者永远是派对。所以这里把
     * {@code maps.<子游戏>.<地图>} 转成
     * {@code game = "arcadeparty"}、区域标注原属子游戏的同一份世界计划。
     *
     * @param src 子小游戏自己的地图定义
     * @return 套壳后的地图（房间会以 arcadeparty 的身份创建）
     */
    public static GameMap wrapAsParty(GameMap src) {
        if (src == null) {
            return null;
        }
        List<GameMap.WorldPlan> worlds = new ArrayList<>();
        for (GameMap.WorldPlan wp : src.worlds()) {
            List<GameMap.RegionPlan> tagged = new ArrayList<>();
            for (GameMap.RegionPlan rp : wp.regions()) {
                // 区域记住"它属于哪个子游戏"，派对换关/开局就靠这个找场地
                tagged.add(new GameMap.RegionPlan(rp.name(), rp.x1(), rp.y1(), rp.z1(),
                        rp.x2(), rp.y2(), rp.z2(), rp.rules(), src.game()));
            }
            GameMap.CropSpec crop = preserveEntryInCrop(wp.crop(), wp.templateKey(), src.entry());
            worlds.add(new GameMap.WorldPlan(wp.templateKey(), wp.rules(), tagged, crop));
        }
        GameMap.Entry entry = src.entry();
        GameMap partyMap = BY_GAME.getOrDefault("arcadeparty", Map.of()).values().stream().findFirst().orElse(null);
        if (partyMap != null && partyMap.entry() != null) {
            String lobbyTemplate = partyMap.entry().templateKey();
            var lobbyPlan = partyMap.worlds().stream().filter(plan -> lobbyTemplate.equals(plan.templateKey()))
                    .findFirst().orElse(null);
            if (lobbyPlan != null) {
                var lobbyRegions = lobbyPlan.regions().stream()
                        .filter(region -> "arcadeparty".equals(region.game())).toList();
                int index = -1;
                for (int i = 0; i < worlds.size(); i++) {
                    if (lobbyTemplate.equals(worlds.get(i).templateKey())) {
                        index = i;
                        break;
                    }
                }
                if (index >= 0) {
                    var plan = worlds.get(index);
                    var regions = new ArrayList<>(plan.regions());
                    regions.addAll(lobbyRegions);
                    GameMap.CropSpec mergedCrop = mergeCropSpecs(plan.crop(), lobbyPlan.crop());
                    worlds.set(index, new GameMap.WorldPlan(plan.templateKey(), plan.rules(), regions, mergedCrop));
                } else {
                    worlds.add(new GameMap.WorldPlan(lobbyTemplate, lobbyPlan.rules(), lobbyRegions, lobbyPlan.crop()));
                }
                entry = partyMap.entry();
            }
        }
        Map<String, String> policy = new LinkedHashMap<>(src.policy());
        policy.put("combat", src.combatRule().id());
        policy.put("flow", "single");
        policy.put("single-game", src.game());
        return new GameMap("arcadeparty", src.game() + ":" + src.name(), worlds, entry, policy);
    }

    /** 某张地图的定义；没有返回 null。 */
    public static GameMap get(String game, String map) {
        Map<String, GameMap> byName = BY_GAME.get(game);
        return byName == null ? null : byName.get(map);
    }

    /** 某个游戏登记了哪些地图（给 UI / 补全用）。 */
    public static List<String> mapNames(String game) {
        Map<String, GameMap> byName = BY_GAME.get(game);
        return byName == null ? List.of() : new ArrayList<>(byName.keySet());
    }

    /** 已登记的游戏清单。 */
    public static java.util.List<String> games() {
        return new ArrayList<>(BY_GAME.keySet());
    }

    /** 已登记的游戏数 / 地图总数（doctor 用）。 */
    public static int gameCount() {
        return BY_GAME.size();
    }

    public static int mapCount() {
        return BY_GAME.values().stream().mapToInt(Map::size).sum();
    }

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private static double dbl(Object o) {
        return o instanceof Number n ? n.doubleValue() : 0.0;
    }

    private static WorldTemplate.Rules rules(Object raw, WorldTemplate.Rules def) {
        if (!(raw instanceof Map<?, ?> m)) {
            return def;
        }
        return new WorldTemplate.Rules(
                m.get("pvp") instanceof Boolean b ? b : def.pvp(),
                m.get("difficulty") == null ? def.difficulty() : String.valueOf(m.get("difficulty")),
                m.get("mob-spawning") instanceof Boolean mb ? mb : def.mobSpawning(),
                m.get("keep-inventory") instanceof Boolean kb ? kb : def.keepInventory(),
                m.get("fixed-time") instanceof Number n ? n.longValue() : def.fixedTime());
    }

    /**
     * 解析 {@code maps.yml} 世界条目下的可选 {@code crop:} 段。
     * 缺省或格式不是映射时返回 {@code null}（回退完整模板复制）。
     */
    public static GameMap.CropSpec parseCrop(Object raw) {
        Map<?, ?> m;
        if (raw instanceof Map<?, ?> map) {
            m = map;
        } else if (raw instanceof ConfigurationSection sec) {
            m = sec.getValues(false);
        } else {
            return null;
        }
        boolean enabled = m.get("enabled") instanceof Boolean b && b;
        int bufferBlocks = m.get("buffer-blocks") instanceof Number n ? n.intValue() : 0;

        List<GameMap.CropBox> extraBoxes = new ArrayList<>();
        Object rawBoxes = m.get("extra-boxes");
        if (rawBoxes instanceof List<?> list) {
            for (Object one : list) {
                if (one instanceof Map<?, ?> bm
                        && bm.get("x1") instanceof Number
                        && bm.get("z1") instanceof Number
                        && bm.get("x2") instanceof Number
                        && bm.get("z2") instanceof Number) {
                    extraBoxes.add(new GameMap.CropBox(
                            dbl(bm.get("x1")), dbl(bm.get("z1")),
                            dbl(bm.get("x2")), dbl(bm.get("z2"))));
                }
            }
        }

        List<GameMap.CropPoint> extraPoints = new ArrayList<>();
        Object rawPoints = m.get("extra-points");
        if (rawPoints instanceof List<?> list) {
            for (Object one : list) {
                if (one instanceof Map<?, ?> pm
                        && pm.get("x") instanceof Number
                        && pm.get("z") instanceof Number) {
                    extraPoints.add(new GameMap.CropPoint(dbl(pm.get("x")), dbl(pm.get("z"))));
                }
            }
        }
        return new GameMap.CropSpec(enabled, bufferBlocks, extraBoxes, extraPoints);
    }

    /**
     * 合并同一模板上的两份 {@link GameMap.CropSpec}（用于 {@link #wrapAsParty}）。
     * 只有两份均非空且 {@code enabled == true} 才合并，否则返回 {@code null} 安全回退完整复制。
     */
    public static GameMap.CropSpec mergeCropSpecs(GameMap.CropSpec a, GameMap.CropSpec b) {
        if (a == null || !a.enabled() || b == null || !b.enabled()) {
            return null;
        }
        int buf;
        if (a.bufferBlocks() <= 0 && b.bufferBlocks() <= 0) {
            buf = 0;
        } else if (a.bufferBlocks() > 0 && b.bufferBlocks() > 0) {
            buf = Math.max(a.bufferBlocks(), b.bufferBlocks());
        } else {
            buf = Math.max(Math.max(a.bufferBlocks(), b.bufferBlocks()), RoomManager.defaultBufferBlocks());
        }
        List<GameMap.CropBox> boxes = new ArrayList<>(a.extraBoxes().size() + b.extraBoxes().size());
        boxes.addAll(a.extraBoxes());
        boxes.addAll(b.extraBoxes());
        List<GameMap.CropPoint> points = new ArrayList<>(a.extraPoints().size() + b.extraPoints().size());
        points.addAll(a.extraPoints());
        points.addAll(b.extraPoints());
        return new GameMap.CropSpec(true, buf, boxes, points);
    }

    private static GameMap.CropSpec preserveEntryInCrop(GameMap.CropSpec crop, String templateKey,
                                                        GameMap.Entry srcEntry) {
        if (crop == null || !crop.enabled() || srcEntry == null
                || !templateKey.equals(srcEntry.templateKey())) {
            return crop;
        }
        List<GameMap.CropPoint> points = new ArrayList<>(crop.extraPoints().size() + 1);
        points.addAll(crop.extraPoints());
        points.add(new GameMap.CropPoint(srcEntry.x(), srcEntry.z()));
        return new GameMap.CropSpec(true, crop.bufferBlocks(), crop.extraBoxes(), points);
    }
}
