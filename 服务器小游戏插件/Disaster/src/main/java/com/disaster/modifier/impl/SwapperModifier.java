package com.disaster.modifier.impl;

import com.disaster.DisasterArena;
import com.disaster.DisasterPlugin;
import com.disaster.modifier.GameModifier;
import com.hub.util.Chat;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

public class SwapperModifier implements GameModifier {

    private int timer;

    @Override
    public String id() {
        return "swapper";
    }

    @Override
    public void apply(DisasterArena arena) {
        timer = 0;
        arena.broadcast("&d本局每 " + interval(arena) + " 秒随机交换两名玩家的位置。");
    }

    @Override
    public void tick(DisasterArena arena, int second) {
        timer++;
        if (timer % interval(arena) != 0) {
            return;
        }
        List<Player> alive = new ArrayList<>(arena.alivePlayers());
        if (alive.size() < 2) {
            return;
        }
        Random random = arena.getRandom();
        Player first = alive.remove(random.nextInt(alive.size()));
        Player other = alive.get(random.nextInt(alive.size()));
        org.bukkit.Location firstLoc = first.getLocation();
        org.bukkit.Location secondLoc = other.getLocation();
        if (!first.teleport(secondLoc)) return;
        if (!other.teleport(firstLoc)) {
            first.teleport(firstLoc);
            return;
        }
        Chat.send(first, "&d你被交换了位置。");
        Chat.send(other, "&d你被交换了位置。");
    }

    private int interval(DisasterArena arena) {
        DisasterPlugin plugin = arena.getPlugin();
        return Math.max(5, plugin.getConfig().getInt("modifiers.swapper.interval-seconds", 20));
    }
}
