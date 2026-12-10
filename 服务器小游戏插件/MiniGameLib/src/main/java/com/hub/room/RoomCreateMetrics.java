package com.hub.room;

import com.hub.diagnostics.TickWatchdog;
import org.bukkit.Bukkit;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 房间创建与首次进房全链路指标汇总（线程安全、可离线自检）。
 *
 * <p>保留最近 {@value #MAX_HISTORY} 条记录用于统计中位数（P50）、P95 和最大值，
 * 供 {@code /hub doctor}、基准对比脚本和线上诊断查询。
 */
public final class RoomCreateMetrics {

    private static final int MAX_HISTORY = 200;
    private static final AtomicLong REQUEST_SEQ = new AtomicLong(0L);

    private static final Object LOCK = new Object();
    private static final List<RoomCreateTrace> HISTORY = new ArrayList<>();
    /** 房间 ID → 该房间当前最新建房 trace（有界，自动淘汰旧条目；房间名复用时自然覆盖）。 */
    private static final Map<String, RoomCreateTrace> BY_ROOM = new LinkedHashMap<>(64, 0.75f, false) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, RoomCreateTrace> eldest) {
            return size() > MAX_HISTORY;
        }
    };

    /** 单项耗时的分位统计（单位：毫秒）。 */
    public record MetricStats(int count, double medianMs, double p95Ms, double maxMs) {
        public static final MetricStats EMPTY = new MetricStats(0, 0.0, 0.0, 0.0);

        public String format() {
            if (count == 0) {
                return "-";
            }
            return String.format(Locale.ROOT, "P50=%.1fms P95=%.1fms max=%.1fms (n=%d)",
                    medianMs, p95Ms, maxMs, count);
        }
    }

    /** 近期建房与首次进房汇总。 */
    public record Summary(
            int count,
            int successCount,
            int firstJoinCount,
            MetricStats queueWait,
            MetricStats copy,
            MetricStats load,
            MetricStats rules,
            MetricStats region,
            MetricStats teleport,
            MetricStats gameInit,
            MetricStats total,
            MetricStats peakTickMs
    ) {
        public int failureCount() {
            return Math.max(0, count - successCount);
        }

        public List<String> formatLines() {
            List<String> lines = new ArrayList<>();
            lines.add("总请求=" + count + " 成功=" + successCount + " 失败=" + failureCount()
                    + " 含首进=" + firstJoinCount);
            if (successCount > 0) {
                lines.add("  排队: " + queueWait.format() + " | 复制: " + copy.format());
                lines.add("  加载: " + load.format() + " | 规则: " + rules.format() + " | 区域: " + region.format());
                if (firstJoinCount > 0) {
                    lines.add("  首进传送: " + teleport.format() + " | 游戏初始化: " + gameInit.format());
                }
                lines.add("  总耗时: " + total.format() + " | 峰值tick: " + peakTickMs.format());
            }
            return lines;
        }
    }

    private RoomCreateMetrics() {
    }

    /** 分配全服递增的唯一请求 ID（{@code rc-1}、{@code rc-2}…）。 */
    public static String nextRequestId() {
        return "rc-" + REQUEST_SEQ.incrementAndGet();
    }

    /** 登记一次建房结果（成功或失败）并输出结构化 {@code [房间耗时]} 日志。 */
    public static void record(RoomCreateTrace trace) {
        if (trace == null) {
            return;
        }
        synchronized (LOCK) {
            HISTORY.add(trace);
            while (HISTORY.size() > MAX_HISTORY) {
                HISTORY.removeFirst();
            }
            if (trace.success() && !trace.roomId().isBlank()) {
                BY_ROOM.put(trace.roomId(), trace);
            }
        }
        logInfo(trace.formatCreateLog());
    }

    /**
     * 记录某个房间的**首次进房**分段耗时（传送 + 游戏初始化）。
     *
     * <p>幂等：同一个房间（同一次建房请求）只记录首次进房；重复调用直接忽略。
     * 成功后会更新该请求的 {@code totalNanos}（从建房起始到首进完成）和 {@code peakTickMs}，
     * 同步刷新房间对象上的 {@link RoomManager.Room#createTrace()}，并输出带相同 {@code requestId}
     * 的 {@code [房间全链路]} 日志。
     *
     * @return 首次记录成功时返回更新后的 {@link RoomCreateTrace}；房间不存在或已记录过则返回 {@code null}
     */
    public static RoomCreateTrace recordFirstJoin(String roomId, long teleportNanos,
                                                  long gameInitNanos, boolean asyncTeleport) {
        return recordFirstJoin(roomId, teleportNanos, gameInitNanos, asyncTeleport, System.nanoTime());
    }

    /** 指定完成时间戳的重载（供离线自检精确验证用）。 */
    public static RoomCreateTrace recordFirstJoin(String roomId, long teleportNanos,
                                                  long gameInitNanos, boolean asyncTeleport,
                                                  long completedAtNanos) {
        if (roomId == null || roomId.isBlank()) {
            return null;
        }
        RoomCreateTrace updated;
        synchronized (LOCK) {
            RoomCreateTrace prev = BY_ROOM.get(roomId);
            if (prev == null || !prev.success() || prev.hasFirstJoin()) {
                return null;
            }
            long elapsed = completedAtNanos - prev.startedAtNanos();
            long fullTotal = elapsed > 0L
                    ? Math.max(prev.totalNanos(), elapsed)
                    : prev.totalNanos() + Math.max(0L, teleportNanos) + Math.max(0L, gameInitNanos);
            long windowPeak = TickWatchdog.maxTickMs(prev.startedAtNanos(), completedAtNanos);
            long peak = Math.max(prev.peakTickMs(), windowPeak);
            updated = prev.withFirstJoin(teleportNanos, gameInitNanos, asyncTeleport, fullTotal, peak);
            BY_ROOM.put(roomId, updated);
            for (int i = HISTORY.size() - 1; i >= 0; i--) {
                if (HISTORY.get(i).requestId().equals(prev.requestId())) {
                    HISTORY.set(i, updated);
                    break;
                }
            }
        }
        RoomManager.attachUpdatedTrace(roomId, updated);
        logInfo(updated.formatFullChainLog());
        return updated;
    }

    /** 查询某房间最近一次成功建房的追踪快照；无记录返回 {@code null}。 */
    public static RoomCreateTrace traceOfRoom(String roomId) {
        if (roomId == null || roomId.isBlank()) {
            return null;
        }
        synchronized (LOCK) {
            return BY_ROOM.get(roomId);
        }
    }

    /** 汇总近期所有建房请求的计数与各阶段分位耗时（中位数 / P95 / 最大值）。 */
    public static Summary summarize() {
        List<RoomCreateTrace> snap;
        synchronized (LOCK) {
            snap = new ArrayList<>(HISTORY);
        }
        int totalCount = snap.size();
        int successCount = 0;
        List<Double> queueList = new ArrayList<>();
        List<Double> copyList = new ArrayList<>();
        List<Double> loadList = new ArrayList<>();
        List<Double> rulesList = new ArrayList<>();
        List<Double> regionList = new ArrayList<>();
        List<Double> teleportList = new ArrayList<>();
        List<Double> gameInitList = new ArrayList<>();
        List<Double> totalList = new ArrayList<>();
        List<Double> peakTickList = new ArrayList<>();

        for (RoomCreateTrace t : snap) {
            if (!t.success()) {
                continue;
            }
            successCount++;
            queueList.add(t.queueWaitNanos() / 1_000_000.0);
            copyList.add(t.copyNanos() / 1_000_000.0);
            loadList.add(t.loadNanos() / 1_000_000.0);
            rulesList.add(t.rulesNanos() / 1_000_000.0);
            regionList.add(t.regionNanos() / 1_000_000.0);
            totalList.add(t.totalNanos() / 1_000_000.0);
            peakTickList.add((double) t.peakTickMs());
            if (t.teleportNanos() >= 0L) {
                teleportList.add(t.teleportNanos() / 1_000_000.0);
            }
            if (t.gameInitNanos() >= 0L) {
                gameInitList.add(t.gameInitNanos() / 1_000_000.0);
            }
        }
        return new Summary(
                totalCount,
                successCount,
                Math.max(teleportList.size(), gameInitList.size()),
                computeStats(queueList),
                computeStats(copyList),
                computeStats(loadList),
                computeStats(rulesList),
                computeStats(regionList),
                computeStats(teleportList),
                computeStats(gameInitList),
                computeStats(totalList),
                computeStats(peakTickList)
        );
    }

    /** 返回最近最多 {@code limit} 条追踪记录（时间正序：旧 → 新）。 */
    public static List<RoomCreateTrace> recent(int limit) {
        if (limit <= 0) {
            return List.of();
        }
        synchronized (LOCK) {
            int size = HISTORY.size();
            int from = Math.max(0, size - limit);
            return new ArrayList<>(HISTORY.subList(from, size));
        }
    }

    /** 清空历史指标（基准测试切换组别或离线自检用）。 */
    public static void reset() {
        synchronized (LOCK) {
            HISTORY.clear();
            BY_ROOM.clear();
        }
    }

    private static MetricStats computeStats(List<Double> values) {
        int n = values.size();
        if (n == 0) {
            return MetricStats.EMPTY;
        }
        double[] sorted = new double[n];
        for (int i = 0; i < n; i++) {
            sorted[i] = values.get(i);
        }
        Arrays.sort(sorted);
        double median = (n % 2 == 1)
                ? sorted[n / 2]
                : (sorted[n / 2 - 1] + sorted[n / 2]) / 2.0;
        int p95Idx = Math.min(n - 1, Math.max(0, (int) Math.ceil(0.95 * n) - 1));
        double p95 = sorted[p95Idx];
        double max = sorted[n - 1];
        return new MetricStats(n, median, p95, max);
    }

    private static void logInfo(String msg) {
        try {
            if (Bukkit.getServer() != null) {
                Bukkit.getLogger().info(msg);
            }
        } catch (Throwable ignored) {
            // 离线自检无 Bukkit 运行时，静默跳过日志输出
        }
    }
}
