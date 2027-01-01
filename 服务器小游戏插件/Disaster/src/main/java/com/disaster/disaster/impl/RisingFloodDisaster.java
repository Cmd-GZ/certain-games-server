package com.disaster.disaster.impl;

import com.disaster.disaster.DisasterContext;
import com.disaster.disaster.DisasterDef;
import org.bukkit.Material;

public class RisingFloodDisaster extends RisingFluidDisaster {

    public static final DisasterDef DEF = DisasterDef.of("rising-flood", "洪水上涨", 20, 7,
            "rising-lava", "floor-is-lava");

    public RisingFloodDisaster() {
        super(Material.WATER);
    }

    @Override
    public DisasterDef def() {
        return DEF;
    }

    @Override
    public void start(DisasterContext ctx) {
        super.start(ctx);
        ctx.announce("&9&l洪水 &7开始上涨！");
    }
}
