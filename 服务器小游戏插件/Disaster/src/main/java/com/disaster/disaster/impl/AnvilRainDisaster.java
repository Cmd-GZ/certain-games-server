package com.disaster.disaster.impl;

import com.disaster.disaster.Disaster;
import com.disaster.disaster.DisasterContext;
import com.disaster.disaster.DisasterDef;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.FallingBlock;

public class AnvilRainDisaster implements Disaster {

    public static final DisasterDef DEF = DisasterDef.of("anvil-rain", "铁砧雨", 10, 8,
            "zero-gravity");

    private int spawnY;

    @Override
    public DisasterDef def() {
        return DEF;
    }

    @Override
    public void start(DisasterContext ctx) {
        // 场地最高方块再高 10 格开始下落
        spawnY = ctx.skyY(10);
        ctx.announce("&7&l铁砧雨 &7开始了！");
    }

    @Override
    public void pulse(DisasterContext ctx) {
        int count = Math.max(1, ctx.extraInt("count", 195));
        ctx.stagger(count, 20, amount -> {
            for (int i = 0; i < amount; i++) {
                if (ctx.spawnedCount() >= ctx.entityCap()) {
                    return;
                }
                Location spawn = ctx.randomAt(spawnY);
                if (spawn == null) {
                    return;
                }
                FallingBlock anvil = spawn.getWorld().spawnFallingBlock(spawn,
                        Material.ANVIL.createBlockData());
                anvil.setDropItem(false);
                anvil.setHurtEntities(true);
                ctx.track(anvil);
            }
        });
    }
}
