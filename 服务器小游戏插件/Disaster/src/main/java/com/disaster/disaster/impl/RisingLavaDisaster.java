package com.disaster.disaster.impl;

import com.disaster.disaster.DisasterContext;
import com.disaster.disaster.DisasterDef;
import org.bukkit.Material;

public class RisingLavaDisaster extends RisingFluidDisaster {

    public static final DisasterDef DEF = DisasterDef.of("rising-lava", "岩浆上涨", 20, 6,
            "rising-flood", "acid-rain");

    public RisingLavaDisaster() {
        super(Material.LAVA);
    }

    @Override
    public DisasterDef def() {
        return DEF;
    }

    @Override
    public void start(DisasterContext ctx) {
        super.start(ctx);
        ctx.announce("&c&l岩浆 &7开始上涨！");
    }
}
