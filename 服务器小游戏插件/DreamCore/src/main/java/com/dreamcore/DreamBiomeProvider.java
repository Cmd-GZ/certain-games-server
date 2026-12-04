package com.dreamcore;

import org.bukkit.block.Biome;
import org.bukkit.generator.BiomeProvider;
import org.bukkit.generator.WorldInfo;

import java.util.List;
import java.util.Random;

public final class DreamBiomeProvider extends BiomeProvider {

    @Override
    public Biome getBiome(WorldInfo worldInfo, int x, int y, int z) {
        return Biome.CHERRY_GROVE;
    }

    @Override
    public List<Biome> getBiomes(WorldInfo worldInfo) {
        return List.of(Biome.CHERRY_GROVE);
    }

    @Override
    public Biome getBiome(WorldInfo worldInfo, int x, int y, int z,
                          org.bukkit.generator.BiomeParameterPoint parameterPoint) {
        return Biome.CHERRY_GROVE;
    }
}
