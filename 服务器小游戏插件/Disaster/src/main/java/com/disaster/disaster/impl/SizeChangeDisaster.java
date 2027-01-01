package com.disaster.disaster.impl;

import com.disaster.disaster.Disaster;
import com.disaster.disaster.DisasterContext;
import com.disaster.disaster.DisasterDef;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Player;

public class SizeChangeDisaster implements Disaster {

    public static final DisasterDef DEF = DisasterDef.party("size-change", "大小变化", 15, 4);

    @Override
    public DisasterDef def() {
        return DEF;
    }

    @Override
    public void start(DisasterContext ctx) {
        for (Player player : ctx.alive()) {
            setScale(player, 0.6 + ctx.random().nextDouble(1.0));
        }
        ctx.announce("&d&l大小变化 &7——每个人都变了个尺寸！");
    }

    @Override
    public void pulse(DisasterContext ctx) {
    }

    @Override
    public void stop(DisasterContext ctx) {
        for (Player player : ctx.alive()) {
            setScale(player, 1.0);
        }
    }

    private void setScale(Player player, double scale) {
        AttributeInstance attribute = player.getAttribute(Attribute.SCALE);
        if (attribute != null) {
            attribute.setBaseValue(scale);
        }
    }
}
