package com.disaster.disaster.impl;

import com.disaster.disaster.Disaster;
import com.disaster.disaster.DisasterContext;
import com.disaster.disaster.DisasterDef;
import org.bukkit.entity.Player;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

public class SimonSaysDisaster implements Disaster {

    public static final DisasterDef DEF = DisasterDef.party("simon-says", "西蒙说", 15, 4,
            "red-light-green-light");

    private final Set<UUID> done = new HashSet<>();
    private String action = "jump";
    private int timer;

    @Override
    public DisasterDef def() {
        return DEF;
    }

    @Override
    public void start(DisasterContext ctx) {
        timer = 0;
        done.clear();
        action = "jump";
        ctx.setJumpHook(player -> {
            if ("jump".equals(action) && ctx.arena().isAlive(player.getUniqueId())) {
                done.add(player.getUniqueId());
            }
        });
        ctx.setSneakHook((player, sneaking) -> {
            if (sneaking && "sneak".equals(action) && ctx.arena().isAlive(player.getUniqueId())) {
                done.add(player.getUniqueId());
            }
        });
        ctx.announce("&e&l西蒙说 &7——听指令做动作！");
        announce(ctx);
    }

    @Override
    public void pulse(DisasterContext ctx) {
        timer++;
        ctx.actionBarAll(actionBar());
        if (timer % 5 != 0) {
            return;
        }
        for (Player player : ctx.alive()) {
            if (!done.contains(player.getUniqueId())) {
                player.damage(3.0);
                ctx.tag(player, 5000L);
            }
        }
        done.clear();
        action = ctx.random().nextBoolean() ? "jump" : "sneak";
        announce(ctx);
    }

    @Override
    public void stop(DisasterContext ctx) {
        ctx.arena().clearHooks(ctx);
    }

    private void announce(DisasterContext ctx) {
        String text = "jump".equals(action) ? "跳一下！" : "潜行一下！";
        for (Player player : ctx.alive()) {
            com.hub.util.Chat.title(player, "&e&l西蒙说", "&f" + text, 2);
        }
        ctx.broadcast("&e西蒙说：&f" + text + " &7(5 秒内完成)");
    }

    private String actionBar() {
        return "jump".equals(action) ? "&e指令：&f跳一下" : "&e指令：&f潜行一下";
    }
}
