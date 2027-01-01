package com.disaster.disaster.impl;

import com.disaster.disaster.Disaster;
import com.disaster.disaster.DisasterContext;
import com.disaster.disaster.DisasterDef;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;

public class CobwebsDisaster implements Disaster {

    public static final DisasterDef DEF = DisasterDef.of("cobwebs", "蜘蛛网", 12, 6);

    @Override
    public DisasterDef def() {
        return DEF;
    }

    @Override
    public void start(DisasterContext ctx) {
        ctx.announce("&f&l蜘蛛网 &7铺满了地面！");
    }

    @Override
    public void pulse(DisasterContext ctx) {
        for (Player player : ctx.alive()) {
            Location loc = player.getLocation();
            if (!ctx.inside(loc)) {
                continue;
            }
            // 只在玩家脚底那一格生成，不往四周乱铺
            Block block = loc.getBlock();
            if (!block.getType().isAir()) {
                continue;
            }
            block.setType(Material.COBWEB, false);
            ctx.tag(player, 4000L);
        }
    }
}
