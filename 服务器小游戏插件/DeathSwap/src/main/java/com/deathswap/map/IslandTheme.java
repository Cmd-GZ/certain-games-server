package com.deathswap.map;

import org.bukkit.block.Biome;
import org.bukkit.entity.EntityType;

import java.util.List;

/**
 * 每座浮空岛的群系主题。主题决定地表方块、植被、危险方块、可刷怪物与地下资源。
 * 每个主题都保证至少有一种能伤到玩家的东西（危险方块或该环境的怪物）。
 */
public enum IslandTheme {

    NETHER("地狱荒原", Biome.NETHER_WASTES,
            List.of(EntityType.PIGLIN, EntityType.HOGLIN, EntityType.PIGLIN_BRUTE),
            List.of(EntityType.PIG, EntityType.HOGLIN)),

    SNOWY("雪原", Biome.SNOWY_PLAINS,
            List.of(EntityType.STRAY, EntityType.POLAR_BEAR),
            List.of(EntityType.RABBIT, EntityType.SHEEP, EntityType.CHICKEN)),

    DESERT("沙漠", Biome.DESERT,
            List.of(EntityType.HUSK, EntityType.SKELETON),
            List.of(EntityType.RABBIT, EntityType.CHICKEN)),

    JUNGLE("雨林", Biome.JUNGLE,
            List.of(EntityType.WITCH, EntityType.SPIDER, EntityType.SLIME),
            List.of(EntityType.PANDA, EntityType.PARROT, EntityType.CHICKEN)),

    FOREST("森林", Biome.FOREST,
            List.of(EntityType.ZOMBIE, EntityType.SKELETON, EntityType.SPIDER, EntityType.CREEPER),
            List.of(EntityType.COW, EntityType.PIG, EntityType.SHEEP, EntityType.CHICKEN, EntityType.RABBIT)),

    DRIPSTONE("露天钟乳洞穴", Biome.DRIPSTONE_CAVES,
            List.of(EntityType.ZOMBIE, EntityType.SKELETON, EntityType.CAVE_SPIDER),
            List.of(EntityType.BAT, EntityType.CHICKEN)),

    MUSHROOM("蘑菇岛", Biome.MUSHROOM_FIELDS,
            List.of(EntityType.ZOMBIE, EntityType.SKELETON, EntityType.WITCH),
            List.of(EntityType.MOOSHROOM, EntityType.CHICKEN)),

    CHERRY("樱花繁茂洞", Biome.CHERRY_GROVE,
            List.of(EntityType.BOGGED, EntityType.ZOMBIE),
            List.of(EntityType.AXOLOTL, EntityType.GLOW_SQUID, EntityType.CHICKEN)),

    BADLANDS("恶地", Biome.BADLANDS,
            List.of(EntityType.HUSK, EntityType.SKELETON),
            List.of(EntityType.RABBIT, EntityType.CHICKEN)),

    END("末地荒岛", Biome.END_BARRENS,
            List.of(EntityType.ENDERMAN),
            List.of(EntityType.CHICKEN));

    private final String display;
    private final Biome biome;
    private final List<EntityType> hostiles;
    private final List<EntityType> passives;

    IslandTheme(String display, Biome biome, List<EntityType> hostiles, List<EntityType> passives) {
        this.display = display;
        this.biome = biome;
        this.hostiles = hostiles;
        this.passives = passives;
    }

    public String display() {
        return display;
    }

    public Biome biome() {
        return biome;
    }

    public List<EntityType> hostiles() {
        return hostiles;
    }

    public List<EntityType> passives() {
        return passives;
    }
}
