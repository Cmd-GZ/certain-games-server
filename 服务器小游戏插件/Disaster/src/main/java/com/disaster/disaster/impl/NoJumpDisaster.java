package com.disaster.disaster.impl;

import com.disaster.disaster.Disaster;
import com.disaster.disaster.DisasterContext;
import com.disaster.disaster.DisasterDef;
import com.hub.util.Chat;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 禁止跳跃：把玩家的 JUMP_STRENGTH 属性设成 0（客户端同步生效，跳不起来），
 * 同时取消跳跃事件兜底；结束时恢复原属性值。
 * 开始时 title 提示，剩余时间显示在经验条上方。
 */
public class NoJumpDisaster implements Disaster {

    public static final DisasterDef DEF = DisasterDef.of("no-jump", "禁止跳跃", 15, 6,
            "zero-gravity");

    private int remaining;
    private BukkitTask task;
    private final Map<UUID, Double> originalJump = new HashMap<>();

    @Override
    public DisasterDef def() {
        return DEF;
    }

    @Override
    public void start(DisasterContext ctx) {
        ctx.setNoJump(true);
        remaining = Math.max(1, ctx.arena().getSettings()
                .getDurationSeconds(ctx.id(), DEF.defaultDurationSeconds()));
        for (Player player : ctx.alive()) {
            Chat.title(player, "&9&l禁止跳跃", "&7跳跃键已失效", 1);
            disableJump(player);
        }
        // 中途加入/复活的玩家也要按 0 处理
        task = ctx.repeat(() -> {
            if (!ctx.arena().isLive()) {
                cancelTask();
                return;
            }
            for (Player player : ctx.alive()) {
                disableJump(player);
            }
        }, 20L, 20L);
    }

    @Override
    public void pulse(DisasterContext ctx) {
        remaining = Math.max(0, remaining - 1);
        ctx.actionBarAll("&9禁止跳跃 &8- &e" + remaining + "s");
    }

    @Override
    public void stop(DisasterContext ctx) {
        ctx.setNoJump(false);
        cancelTask();
        for (Player player : ctx.arena().onlinePlayers()) {
            restoreJump(player);
        }
        originalJump.clear();
        for (Player player : ctx.alive()) {
            Chat.title(player, "&a&l跳跃恢复", "&7可以起跳了", 1);
        }
    }

    private void disableJump(Player player) {
        AttributeInstance attribute = player.getAttribute(Attribute.JUMP_STRENGTH);
        if (attribute == null) {
            return;
        }
        originalJump.putIfAbsent(player.getUniqueId(), attribute.getBaseValue());
        if (attribute.getBaseValue() != 0.0) {
            attribute.setBaseValue(0.0);
        }
    }

    private void restoreJump(Player player) {
        AttributeInstance attribute = player.getAttribute(Attribute.JUMP_STRENGTH);
        if (attribute == null) {
            return;
        }
        Double original = originalJump.get(player.getUniqueId());
        attribute.setBaseValue(original != null ? original : 0.42);
    }

    private void cancelTask() {
        if (task != null) {
            task.cancel();
            task = null;
        }
    }
}
