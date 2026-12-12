package com.hub.room;

import com.hub.api.CombatRule;
import com.hub.api.CombatRules;

import java.util.List;

/**
 * 一张**地图**：某个游戏要用哪些世界实例、每个世界里的区域与规则。
 *
 * <p>为什么需要这一层（用户拍板的两条）：
 * <ol>
 *   <li>**一个模板世界会被多个游戏引用**，每个游戏对它的初始化不同 —— 所以区域/规则属于
 *       「(游戏, 地图)」而不是属于模板世界；</li>
 *   <li>**一张地图可能散落在多个世界里**（派对就是：子游戏分别在 3 个世界），
 *       所以一张地图对应**一组**世界实例。</li>
 * </ol>
 *
 * @param game   游戏 key
 * @param name   地图名（{@code /hub create <game> <map>} 里的 map）
 * @param worlds 这张地图需要的世界实例（按顺序创建）
 * @param entry  入口点（玩家进房间后先出现在这；**不是出生点**，游戏可再按玩家调整）；可为 null
 */
public record GameMap(String game, String name, List<WorldPlan> worlds, Entry entry,
                      java.util.Map<String, String> policy) {

    /** 兼容旧构造（没有策略）。 */
    public GameMap(String game, String name, List<WorldPlan> worlds, Entry entry) {
        this(game, name, worlds, entry, java.util.Map.of());
    }

    public CombatRule combatRule() {
        return CombatRules.resolve(game, policy == null ? null : policy.get("combat"));
    }

    /** 单次建房可显式覆盖，禁止修改地图登记表里的共享策略。 */
    public GameMap withCombatRule(CombatRule rule) {
        var copy = new java.util.LinkedHashMap<String, String>();
        if (policy != null) {
            copy.putAll(policy);
        }
        copy.put("combat", rule.id());
        return new GameMap(game, name, worlds, entry, java.util.Map.copyOf(copy));
    }

    /**
     * 这张地图**自己的策略**（来自 maps.yml 的 `policy:` 段），例如：
     * <pre>policy: { flow: party, games-per-party: "2" }</pre>
     *
     * <p>为什么要它：以前 `flow` / `games-per-party` 只能写全局 config，
     * 于是"同一游戏的不同房间想跑不同编排"就做不到（R5 房间级策略）。
     * 现在房间建房时把这张地图的策略带走，游戏读房间的策略、读不到再回落全局配置。
     */
    public String policy(String key, String fallback) {
        if (policy == null || key == null) {
            return fallback;
        }
        String v = policy.get(key);
        return v == null || v.isBlank() ? fallback : v;
    }


    /**
     * 模板裁切的额外水平包围盒（仅按 X/Z 确定保留的 MCA 区域，纵向保留完整区块）。
     */
    public record CropBox(double x1, double z1, double x2, double z2) {
        public CropBox {
            double minX = Math.min(x1, x2);
            double maxX = Math.max(x1, x2);
            double minZ = Math.min(z1, z2);
            double maxZ = Math.max(z1, z2);
            x1 = minX;
            x2 = maxX;
            z1 = minZ;
            z2 = maxZ;
        }
    }

    /** 模板裁切的额外坐标点（等待点、出生点、观战点、传送目标等）。 */
    public record CropPoint(double x, double z) {
    }

    /**
     * 世界实例的 MCA 裁切声明（来自 {@code maps.yml} 中每个世界条目的可选 {@code crop:} 段）。
     *
     * @param enabled      是否已人工核对完坐标依赖并允许按 MCA 裁切复制；未启用时自动回退完整复制
     * @param bufferBlocks 边缘缓冲格数（{@code <= 0} 时使用 {@code templates.yml} 的 {@code copy.default-buffer-blocks}）
     * @param extraBoxes   除 {@code regions} 之外需要保留的额外水平框
     * @param extraPoints  除 {@code regions} / {@code entry} 之外需要保留的额外坐标点
     */
    public record CropSpec(boolean enabled, int bufferBlocks,
                           List<CropBox> extraBoxes, List<CropPoint> extraPoints) {
        public CropSpec {
            extraBoxes = extraBoxes == null ? List.of() : List.copyOf(extraBoxes);
            extraPoints = extraPoints == null ? List.of() : List.copyOf(extraPoints);
        }

        /** 实际生效的缓冲格数：{@code bufferBlocks > 0} 时用声明值，否则回落默认值。 */
        public int effectiveBufferBlocks(int defaultBufferBlocks) {
            return bufferBlocks > 0 ? bufferBlocks : Math.max(0, defaultBufferBlocks);
        }
    }

    /**
     * 一个世界实例的计划：从哪个模板来、里面有哪些区域、默认规则是什么、是否允许按 MCA 裁切。
     *
     * @param templateKey 模板键（{@link WorldTemplate#key()}）
     * @param rules       世界级规则（区域级没写时用它）
     * @param regions     该世界里属于这张地图的区域
     * @param crop        可选的 MCA 裁切声明；为 null 或 {@code !enabled} 时走完整模板复制
     */
    public record WorldPlan(String templateKey, WorldTemplate.Rules rules,
                            List<RegionPlan> regions, CropSpec crop) {
        public WorldPlan {
            regions = regions == null ? List.of() : List.copyOf(regions);
        }

        /** 兼容旧三参构造（无裁切声明，回退完整模板复制）。 */
        public WorldPlan(String templateKey, WorldTemplate.Rules rules, List<RegionPlan> regions) {
            this(templateKey, rules, regions, null);
        }
    }

    /**
     * 一块区域的计划。
     *
     * <p>{@code rules} 可以为 null —— 表示"跟随世界级规则"。用户已拍板：世界级缺省 + 区域级覆盖，
     * 因为同一个世界里"高台之王"要 pvp、隔壁"蛇行"不要 pvp。
     */
    public record RegionPlan(String name, double x1, double y1, double z1,
                             double x2, double y2, double z2, WorldTemplate.Rules rules,
                             String game) {

        /**
         * 这块区域属于哪个**子游戏**。
         *
         * <p>为什么需要：派对一张地图里有多个小游戏的场地，派对换关时要按子游戏找场地；
         * 而地图本身属于 `arcadeparty`。所以区域要能标注"它是给 hillking 用的还是给 tntrun 用的"。
         * 为空表示"等于地图所属的游戏"（普通单游戏地图都是这种情况）。
         */
        public String gameOr(String fallback) {
            return game == null || game.isBlank() ? fallback : game;
        }

        /** 实际生效的规则：自己有就用自己，否则用世界的。 */
        public WorldTemplate.Rules effectiveRules(WorldTemplate.Rules worldRules) {
            return rules != null ? rules : worldRules;
        }

        /** 区域中心点（用于推导入口点等）。 */
        public double centerX() {
            return (x1 + x2) / 2.0;
        }

        public double centerZ() {
            return (z1 + z2) / 2.0;
        }
    }

    /**
     * 入口点：玩家进房间后先站在这里（属于哪个模板世界 + 坐标 + 朝向）。
     *
     * <p>{@code yaw}/{@code pitch} 是 2026-11-03 补的：以前只有坐标，玩家进房间后一律朝南
     * （yaw=0），站在建造台/棋盘边上要自己转视角。缺省值就是 0（旧 maps.yml 不用改）。
     * 单位与 Bukkit {@link org.bukkit.Location} 一致：yaw 0=+z（南）、90=-x（西）、180=-z（北）、
     * 270=+x（东）；pitch 正数=低头。
     */
    public record Entry(String templateKey, double x, double y, double z, float yaw, float pitch) {

        /** 兼容老写法：不给朝向就用 0（朝南、平视）。 */
        public Entry(String templateKey, double x, double y, double z) {
            this(templateKey, x, y, z, 0f, 0f);
        }
    }
}
