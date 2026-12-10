package com.hub.room;

import java.util.List;
import java.util.Locale;

/**
 * 单次房间创建及首次进房的全链路追踪快照（不可变、线程安全）。
 *
 * <p>同一条请求的建房阶段输出 {@code [房间耗时]}，首次进房完成后输出 {@code [房间全链路]}，
 * 两者携带完全相同的 {@link #requestId()}，方便按请求 ID 关联分析。
 */
public record RoomCreateTrace(
        String requestId,
        String source,
        String gameKey,
        String mapName,
        String roomId,
        String copyMode,
        String reflinkMode,
        String fileStoreType,
        long startedAtNanos,
        long queueWaitNanos,
        long copyNanos,
        long loadNanos,
        long rulesNanos,
        long regionNanos,
        long teleportNanos,
        long gameInitNanos,
        boolean asyncTeleport,
        long totalNanos,
        long peakTickMs,
        boolean success,
        String failureReason,
        List<WorldTiming> worlds
) {

    /** 单个世界实例的复制/加载/规则分段耗时与字节文件统计。 */
    public record WorldTiming(
            String worldName,
            String templateKey,
            String copyMode,
            long templateBytes,
            int templateFiles,
            long copiedBytes,
            int copiedFiles,
            long copyNanos,
            long loadNanos,
            long rulesNanos
    ) {
        public double copyMs() {
            return copyNanos / 1_000_000.0;
        }

        public double loadMs() {
            return loadNanos / 1_000_000.0;
        }

        public double rulesMs() {
            return rulesNanos / 1_000_000.0;
        }
    }

    public RoomCreateTrace {
        requestId = requestId == null ? "" : requestId;
        source = source == null || source.isBlank() ? "unknown" : source;
        gameKey = gameKey == null ? "" : gameKey;
        mapName = mapName == null ? "" : mapName;
        roomId = roomId == null ? "" : roomId;
        copyMode = copyMode == null || copyMode.isBlank() ? "full" : copyMode;
        reflinkMode = reflinkMode == null || reflinkMode.isBlank() ? "auto" : reflinkMode;
        fileStoreType = fileStoreType == null || fileStoreType.isBlank() ? "unknown" : fileStoreType;
        worlds = worlds == null ? List.of() : List.copyOf(worlds);
    }

    /** 是否已经记录了该房间的首次进房（传送 + 游戏初始化）。 */
    public boolean hasFirstJoin() {
        return teleportNanos >= 0L || gameInitNanos >= 0L;
    }

    /** 所有计划世界的源模板字节总数。 */
    public long totalTemplateBytes() {
        long sum = 0L;
        for (WorldTiming w : worlds) {
            sum += w.templateBytes();
        }
        return sum;
    }

    /** 所有计划世界的源模板文件总数。 */
    public int totalTemplateFiles() {
        int sum = 0;
        for (WorldTiming w : worlds) {
            sum += w.templateFiles();
        }
        return sum;
    }

    /** 所有计划世界实际复制的字节总数。 */
    public long totalCopiedBytes() {
        long sum = 0L;
        for (WorldTiming w : worlds) {
            sum += w.copiedBytes();
        }
        return sum;
    }

    /** 所有计划世界实际复制的文件总数。 */
    public int totalCopiedFiles() {
        int sum = 0;
        for (WorldTiming w : worlds) {
            sum += w.copiedFiles();
        }
        return sum;
    }

    /** 返回附带首次进房分段耗时与更新后总耗时/峰值 tick 的新快照。 */
    public RoomCreateTrace withFirstJoin(long tpNanos, long initNanos, boolean usedAsyncTeleport,
                                         long updatedTotalNanos, long updatedPeakTickMs) {
        return new RoomCreateTrace(
                requestId, source, gameKey, mapName, roomId, copyMode, reflinkMode, fileStoreType,
                startedAtNanos, queueWaitNanos, copyNanos, loadNanos, rulesNanos, regionNanos,
                Math.max(0L, tpNanos), Math.max(0L, initNanos), usedAsyncTeleport,
                Math.max(totalNanos, updatedTotalNanos), Math.max(peakTickMs, updatedPeakTickMs),
                success, failureReason, worlds);
    }

    /** 建房完成或失败时的结构化日志行（{@code [房间耗时]}）。 */
    public String formatCreateLog() {
        StringBuilder sb = new StringBuilder("[房间耗时] ");
        sb.append("id=").append(requestId)
                .append(" src=").append(source)
                .append(" ok=").append(success)
                .append(" game=").append(emptyDash(gameKey))
                .append(" map=").append(emptyDash(mapName))
                .append(" room=").append(emptyDash(roomId))
                .append(" worlds=").append(worlds.size())
                .append(" mode=").append(copyMode)
                .append(" reflink=").append(reflinkMode)
                .append(" fs=").append(fileStoreType)
                .append(" queue=").append(fmtMs(queueWaitNanos))
                .append(" copy=").append(fmtMs(copyNanos))
                .append(" load=").append(fmtMs(loadNanos))
                .append(" rules=").append(fmtMs(rulesNanos))
                .append(" region=").append(fmtMs(regionNanos))
                .append(" total=").append(fmtMs(totalNanos))
                .append(" peakTick=").append(peakTickMs).append("ms");
        if (totalTemplateFiles() > 0 || totalCopiedFiles() > 0) {
            sb.append(" bytes=").append(fmtBytes(totalCopiedBytes()))
                    .append('/').append(fmtBytes(totalTemplateBytes()))
                    .append(" files=").append(totalCopiedFiles())
                    .append('/').append(totalTemplateFiles());
        }
        if (!success && failureReason != null && !failureReason.isBlank()) {
            sb.append(" reason=").append(failureReason);
        }
        return sb.toString();
    }

    /** 首次进房完成后的结构化全链路日志行（{@code [房间全链路]}），沿用同一 {@link #requestId()}。 */
    public String formatFullChainLog() {
        return "[房间全链路] "
                + "id=" + requestId
                + " src=" + source
                + " game=" + emptyDash(gameKey)
                + " map=" + emptyDash(mapName)
                + " room=" + emptyDash(roomId)
                + " worlds=" + worlds.size()
                + " mode=" + copyMode
                + " reflink=" + reflinkMode
                + " fs=" + fileStoreType
                + " asyncTp=" + asyncTeleport
                + " queue=" + fmtMs(queueWaitNanos)
                + " copy=" + fmtMs(copyNanos)
                + " load=" + fmtMs(loadNanos)
                + " teleport=" + fmtMs(Math.max(0L, teleportNanos))
                + " gameInit=" + fmtMs(Math.max(0L, gameInitNanos))
                + " total=" + fmtMs(totalNanos)
                + " peakTick=" + peakTickMs + "ms";
    }

    private static String emptyDash(String s) {
        return s == null || s.isBlank() ? "-" : s;
    }

    static String fmtMs(long nanos) {
        return String.format(Locale.ROOT, "%.1fms", nanos / 1_000_000.0);
    }

    static String fmtBytes(long bytes) {
        if (bytes >= 1024L * 1024L) {
            return String.format(Locale.ROOT, "%.2fMiB", bytes / (1024.0 * 1024.0));
        }
        if (bytes >= 1024L) {
            return String.format(Locale.ROOT, "%.1fKiB", bytes / 1024.0);
        }
        return bytes + "B";
    }
}
