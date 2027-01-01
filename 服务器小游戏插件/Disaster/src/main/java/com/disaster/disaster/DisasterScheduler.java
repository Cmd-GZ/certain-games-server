package com.disaster.disaster;

import com.disaster.DisasterArena;
import com.disaster.DisasterPlugin;
import com.disaster.util.ChatFrame;
import com.disaster.util.RoundUtil;
import com.hub.util.Chat;
import com.hub.diagnostics.Failures;
import org.bukkit.Sound;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;

/** 灾难的抽取与每秒推进。 */
public final class DisasterScheduler {

    private static final long RETRY_DELAY_MS = 2000L;
    private static final long WARNING_MS = 5000L;

    private DisasterScheduler() {
    }

    public static void tick(DisasterArena arena, DisasterPlugin plugin) {
        long now = System.currentTimeMillis();

        for (ActiveDisaster active : new ArrayList<>(arena.getActiveDisasters())) {
            boolean failed = active.context().failed();
            if (!failed) {
                try {
                    active.disaster().pulse(active.context());
                } catch (RuntimeException ex) {
                    Failures.recordAndWarn("Disaster.pulse/" + active.def().id(), ex);
                    failed = true;
                }
            }
            if (failed || now >= active.endsAtMs() || !arena.isLive()) {
                active.close();
                arena.getActiveDisasters().remove(active);
                arena.addEndedDisaster(active.def().display());
            }
        }

        if (!arena.isLive()) {
            return;
        }

        // ---- 降临前 5 秒预警：先抽好这一轮的灾难，倒计时结束再真正触发 ----
        DisasterDef pending = arena.getPendingDisaster();
        if (pending == null) {
            long warnAt = arena.getNextDisasterAtMs() - WARNING_MS;
            if (now < warnAt) {
                return;
            }
            if (timedActive(arena) >= arena.getSettings().getMaxSimultaneous()) {
                arena.setNextDisasterAtMs(now + RETRY_DELAY_MS);
                return;
            }
            pending = pick(arena);
            if (pending == null) {
                arena.setNextDisasterAtMs(now + RETRY_DELAY_MS);
                return;
            }
            arena.setPendingDisaster(pending);
            arena.setLastWarnSecond(-1);
        }

        long leftMs = arena.getNextDisasterAtMs() - now;
        int seconds = (int) Math.ceil(Math.max(0.0, leftMs) / 1000.0);
        if (seconds < 1) {
            seconds = 1;
        }
        if (seconds != arena.getLastWarnSecond()) {
            arena.setLastWarnSecond(seconds);
            boolean first = arena.totalTriggers() == 0;
            for (Player player : arena.onlinePlayers()) {
                Chat.actionBar(player, "&c灾难降临 &8- &e" + seconds + "s");
                // 像时针一样滴答：奇偶秒换音高
                player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_HAT,
                        0.9f, seconds % 2 == 0 ? 1.6f : 1.1f);
                if (first) {
                    Chat.title(player, "&c&l" + seconds, "&7灾难即将降临", 1);
                }
            }
        }

        if (now >= arena.getNextDisasterAtMs()) {
            arena.setPendingDisaster(null);
            arena.setLastWarnSecond(-1);
            boolean first = arena.totalTriggers() == 0;
            activate(arena, pending, plugin, now);
            if (first) {
                for (Player player : arena.onlinePlayers()) {
                    player.playSound(player.getLocation(),
                            Sound.ENTITY_ENDER_DRAGON_GROWL, 1.0f, 0.8f);
                }
            }
            arena.setNextDisasterAtMs(now + arena.nextIntervalMs());
        }
    }


    /** 同时数量上限只统计“限时”灾难；常驻灾难（洪水/岩浆/缩圈）不占名额。 */
    private static int timedActive(DisasterArena arena) {
        int count = 0;
        for (ActiveDisaster active : arena.getActiveDisasters()) {
            if (!arena.getSettings().isPersistent(active.def().id())) {
                count++;
            }
        }
        return count;
    }

    public static DisasterDef pick(DisasterArena arena) {
        List<DisasterDef> candidates = new ArrayList<>();
        List<Integer> weights = new ArrayList<>();
        for (DisasterDef def : DisasterRegistry.all()) {
            if (!arena.getSettings().isDisasterEnabled(def.id())) {
                continue;
            }
            if (def.partyOnly() && !arena.getSettings().isPartyMode()) {
                continue;
            }
            if (arena.triggerCount(def.id()) >= arena.getSettings().getMaxTriggers(def.id())) {
                continue;
            }
            int elapsedSeconds = (int) ((System.currentTimeMillis() - arena.getStartMillis()) / 1000L);
            if (elapsedSeconds < arena.getSettings().getEarliestSeconds(def.id())) {
                continue;
            }
            if (arena.hasActive(def.id())) {
                continue;
            }
            boolean incompatible = false;
            for (ActiveDisaster active : arena.getActiveDisasters()) {
                if (def.incompatible().contains(active.def().id())
                        || active.def().incompatible().contains(def.id())) {
                    incompatible = true;
                    break;
                }
            }
            if (incompatible) {
                continue;
            }
            candidates.add(def);
            weights.add(arena.getSettings().getWeight(def.id(), def.defaultWeight()));
        }
        if (candidates.isEmpty()) {
            return null;
        }
        return candidates.get(RoundUtil.pickWeighted(arena.getRandom(), weights));
    }

    public static void activate(DisasterArena arena, DisasterDef def, DisasterPlugin plugin, long now) {
        Disaster disaster = DisasterRegistry.create(def.id());
        if (disaster == null) {
            return;
        }
        DisasterContext ctx = new DisasterContext(plugin, arena, def.id());
        int seconds = arena.getSettings().getDurationSeconds(def.id(), def.defaultDurationSeconds());
        long endsAt = arena.getSettings().isPersistent(def.id())
                ? Long.MAX_VALUE
                : now + seconds * 1000L;
        ActiveDisaster active = new ActiveDisaster(disaster, def, ctx, endsAt);
        try {
            disaster.start(ctx);
        } catch (RuntimeException t) {
            Failures.recordAndWarn("Disaster.start/" + def.id(), t);
            active.close();
            return;
        }
        arena.getActiveDisasters().add(active);
        arena.addTrigger(def.id());
        // 同一灾难再次降临：侧边栏去掉上次的划掉条目
        arena.removeEndedDisaster(def.display());
        arena.broadcast(ChatFrame.line("&c&l⚠ &f" + def.display() + " &7降临！"));
        String description = arena.getSettings().getDescription(def.id());
        if (description != null && !description.isBlank()) {
            arena.broadcast(ChatFrame.line("&7效果：&f" + description));
        }
    }
}
