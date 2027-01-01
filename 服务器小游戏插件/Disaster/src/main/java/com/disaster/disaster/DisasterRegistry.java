package com.disaster.disaster;

import com.disaster.disaster.impl.*;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/** 所有灾难的定义与工厂。 */
public final class DisasterRegistry {

    private static final Map<String, DisasterDef> DEFS = new LinkedHashMap<>();
    private static final Map<String, Supplier<Disaster>> FACTORIES = new LinkedHashMap<>();
    private static final Map<String, String> DESCRIPTIONS = new LinkedHashMap<>();

    static {
        register(TntRainDisaster.DEF, TntRainDisaster::new);
        register(AnvilRainDisaster.DEF, AnvilRainDisaster::new);
        register(ArrowRainDisaster.DEF, ArrowRainDisaster::new);
        register(MeteorShowerDisaster.DEF, MeteorShowerDisaster::new);
        register(LightningStormDisaster.DEF, LightningStormDisaster::new);
        register(AcidRainDisaster.DEF, AcidRainDisaster::new);
        register(RisingFloodDisaster.DEF, RisingFloodDisaster::new);
        register(RisingLavaDisaster.DEF, RisingLavaDisaster::new);
        register(FloorIsLavaDisaster.DEF, FloorIsLavaDisaster::new);
        register(DisappearingBlocksDisaster.DEF, DisappearingBlocksDisaster::new);
        register(SinkholeDisaster.DEF, SinkholeDisaster::new);
        register(TornadoDisaster.DEF, TornadoDisaster::new);
        register(BlizzardDisaster.DEF, BlizzardDisaster::new);
        register(HeatwaveDisaster.DEF, HeatwaveDisaster::new);
        register(ShrinkingBorderDisaster.DEF, ShrinkingBorderDisaster::new);
        register(LandminesDisaster.DEF, LandminesDisaster::new);
        register(CobwebsDisaster.DEF, CobwebsDisaster::new);
        register(EarthquakeDisaster.DEF, EarthquakeDisaster::new);
        register(ZombieHordeDisaster.DEF, ZombieHordeDisaster::new);
        register(WitherDisaster.DEF, WitherDisaster::new);
        register(PillagerInvasionDisaster.DEF, PillagerInvasionDisaster::new);
        register(ExplosiveSheepDisaster.DEF, ExplosiveSheepDisaster::new);
        register(ZeroGravityDisaster.DEF, ZeroGravityDisaster::new);
        register(MirrorControlsDisaster.DEF, MirrorControlsDisaster::new);
        register(SimonSaysDisaster.DEF, SimonSaysDisaster::new);
        register(RedLightGreenLightDisaster.DEF, RedLightGreenLightDisaster::new);
        register(SizeChangeDisaster.DEF, SizeChangeDisaster::new);
        register(NukeDisaster.DEF, NukeDisaster::new);
        register(DiscoDisaster.DEF, DiscoDisaster::new);
        register(StampedeDisaster.DEF, StampedeDisaster::new);
        register(NoJumpDisaster.DEF, NoJumpDisaster::new);
        register(EnderDragonDisaster.DEF, EnderDragonDisaster::new);
        register(BlackoutDisaster.DEF, BlackoutDisaster::new);
        register(BatArmyDisaster.DEF, BatArmyDisaster::new);
        register(WerewolfDisaster.DEF, WerewolfDisaster::new);
    }

    private DisasterRegistry() {
    }

    static {
        DESCRIPTIONS.put("tnt-rain", "全场随机下 TNT，落地后才点燃爆炸");
        DESCRIPTIONS.put("anvil-rain", "场地随机掉落铁砧，落地会砸飞周围方块");
        DESCRIPTIONS.put("arrow-rain", "箭矢从天而降，注意找掩体");
        DESCRIPTIONS.put("meteor-shower", "岩浆块从天砸下，落地爆炸起火并炸飞方块");
        DESCRIPTIONS.put("lightning-storm", "黄色预警出现 4 秒后落雷，顶棚下安全");
        DESCRIPTIONS.put("acid-rain", "露天玩家持续中毒掉血，躲进遮蔽处可免疫");
        DESCRIPTIONS.put("rising-flood", "洪水持续上涨，直到淹没场地");
        DESCRIPTIONS.put("rising-lava", "岩浆持续上涨，接触即重伤");
        DESCRIPTIONS.put("floor-is-lava", "走过的地面会依次变黄、橙、红羊毛，最后变成岩浆");
        DESCRIPTIONS.put("disappearing-blocks", "踩过的方块会持续裂开，站着不动也会加深，裂四次后碎裂");
        DESCRIPTIONS.put("sinkhole", "深坑不断向外扩散，扩满后换个位置继续塌陷");
        DESCRIPTIONS.put("tornado", "龙卷风会卷碎沿途方块，靠近的人被竖直吸上天");
        DESCRIPTIONS.put("blizzard", "持续暴风雪：减速并周期掉血");
        DESCRIPTIONS.put("heatwave", "SCP-001 破晓之时：骄阳升起，持续着火、饥饿并周期掉血");
        DESCRIPTIONS.put("shrinking-border", "安全区与世界边界持续收缩，圈外掉血");
        DESCRIPTIONS.put("landmines", "地面埋有压力板地雷，踩到才爆炸");
        DESCRIPTIONS.put("cobwebs", "地面不断生成蜘蛛网，限制移动");
        DESCRIPTIONS.put("earthquake", "持续震动，地表方块被震飞");
        DESCRIPTIONS.put("zombie-horde", "僵尸从视野盲区不断涌出");
        DESCRIPTIONS.put("wither", "凋灵出现并追杀玩家");
        DESCRIPTIONS.put("pillager-invasion", "掠夺者小队从盲区刷出");
        DESCRIPTIONS.put("explosive-sheep", "会爆炸的羊靠近玩家后引爆");
        DESCRIPTIONS.put("zero-gravity", "所有人失去重力，飘在空中");
        DESCRIPTIONS.put("mirror-controls", "移动方向完全反转");
        DESCRIPTIONS.put("simon-says", "听指令做动作，做错掉血");
        DESCRIPTIONS.put("red-light-green-light", "红灯时必须停下，否则掉血");
        DESCRIPTIONS.put("size-change", "所有人体型随机变化");
        DESCRIPTIONS.put("nuke", "四分之一场地会先变黄再变橙，倒计时后整片消失");
        DESCRIPTIONS.put("disco", "迪斯科舞池：必须持续移动，停下每秒掉 0.5 心");
        DESCRIPTIONS.put("stampede", "一条横贯场地的水平预警带会出现兽群，撞飞玩家并撞碎带内方块");
        DESCRIPTIONS.put("no-jump", "所有人无法起跳，跳跃键完全失效");
        DESCRIPTIONS.put("ender-dragon", "召唤几只末影龙横冲直撞，沿途撞碎方块并产生飞溅");
        DESCRIPTIONS.put("blackout", "全场停电，所有玩家失明");
        DESCRIPTIONS.put("bat-army", "蝙蝠会贴到玩家头顶拉扯并扣血，攻击蝙蝠可以把它们赶走");
        DESCRIPTIONS.put("werewolf", "随机一名玩家变成狼人，击杀其余所有玩家并活到最后才能获胜");
    }

    public static String description(String id) {
        return DESCRIPTIONS.get(id);
    }

    private static void register(DisasterDef def, Supplier<Disaster> factory) {
        DEFS.put(def.id(), def);
        FACTORIES.put(def.id(), factory);
    }

    public static List<DisasterDef> all() {
        return Collections.unmodifiableList(new ArrayList<>(DEFS.values()));
    }

    public static DisasterDef get(String id) {
        return id == null ? null : DEFS.get(id);
    }

    public static boolean exists(String id) {
        return id != null && DEFS.containsKey(id);
    }

    public static Disaster create(String id) {
        Supplier<Disaster> supplier = FACTORIES.get(id);
        return supplier == null ? null : supplier.get();
    }
}
