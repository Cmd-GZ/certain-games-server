package com.hub.room;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 纯 Java 的 Minecraft Anvil {@code .mca} / Paper 外置区块 {@code .mcc} 格式工具（无 Bukkit 依赖，可离线单测）。
 *
 * <p>格式对齐 Paper 26.2 {@code net.minecraft.world.level.chunk.storage.RegionFile} 字节码：
 * <ul>
 *   <li>前 4096 字节为 1024 个大端 32-bit 位置项（索引 {@code localX + localZ * 32}）；</li>
 *   <li>高 24 位为扇区偏移（每扇区 4096 字节，{@code >= 2} 才合法），低 8 位为扇区数；</li>
 *   <li>记录头 5 字节 = 4 字节大端长度 + 1 字节压缩类型；</li>
 *   <li>压缩类型的 {@code 0x80}（128）位为外置区块标志，对应同目录下 {@code c.<cx>.<cz>.mcc}。</li>
 * </ul>
 */
public final class McaRegionFile {

    public static final int SECTOR_BYTES = 4096;
    public static final int HEADER_ENTRIES = 1024;
    public static final int CHUNK_HEADER_SIZE = 5;
    public static final int EXTERNAL_STREAM_FLAG = 0x80;
    public static final List<String> REGION_SUBDIRS = List.of("region", "entities", "poi");

    private static final Pattern MCA_PATTERN =
            Pattern.compile("^r\\.(0|-?[1-9]\\d*)\\.(0|-?[1-9]\\d*)\\.mca$");
    private static final Pattern MCC_PATTERN =
            Pattern.compile("^c\\.(0|-?[1-9]\\d*)\\.(0|-?[1-9]\\d*)\\.mcc$");

    /** 区域坐标（每个 MCA 覆盖 32×32 个区块 = 512×512 格）。 */
    public record RegionCoord(int rx, int rz) implements Comparable<RegionCoord> {
        public String mcaFilename() {
            return "r." + rx + "." + rz + ".mca";
        }

        @Override
        public int compareTo(RegionCoord o) {
            int c = Integer.compare(this.rx, o.rx);
            return c != 0 ? c : Integer.compare(this.rz, o.rz);
        }
    }

    /** 绝对区块坐标（每个区块 16×16 格）。 */
    public record ChunkCoord(int cx, int cz) implements Comparable<ChunkCoord> {
        public String mccFilename() {
            return "c." + cx + "." + cz + ".mcc";
        }

        public RegionCoord region() {
            return regionOfChunk(cx, cz);
        }

        @Override
        public int compareTo(ChunkCoord o) {
            int c = Integer.compare(this.cx, o.cx);
            return c != 0 ? c : Integer.compare(this.cz, o.cz);
        }
    }

    /** 单个 MCA 文件的头部扫描结果。 */
    public record InspectionResult(
            RegionCoord region,
            int presentChunks,
            List<ChunkCoord> externalChunks,
            int invalidHeaders
    ) {
        public InspectionResult {
            externalChunks = externalChunks == null ? List.of() : List.copyOf(externalChunks);
        }
    }

    /** 源模板中外置区块引用与磁盘文件不配对的报告项。 */
    public record MissingExternal(
            String subDir,
            RegionCoord region,
            ChunkCoord chunk,
            String expectedFile
    ) {
        public String describe() {
            return subDir + "/" + expectedFile + "（被 " + subDir + "/" + region.mcaFilename() + " 引用）";
        }
    }

    private McaRegionFile() {
    }

    // ---------- 坐标换算（全部使用 Math.floorDiv 正确处理负坐标） ----------

    /** 方块坐标（浮点，先 floor）→ 区块坐标。 */
    public static int chunkOfBlock(double coord) {
        return Math.floorDiv((int) Math.floor(coord), 16);
    }

    /** 方块整数坐标 → 区块坐标。 */
    public static int chunkOfBlock(int blockCoord) {
        return Math.floorDiv(blockCoord, 16);
    }

    /** 绝对区块坐标 → 所属 MCA 区域坐标。 */
    public static RegionCoord regionOfChunk(int cx, int cz) {
        return new RegionCoord(Math.floorDiv(cx, 32), Math.floorDiv(cz, 32));
    }

    /** 方块坐标 → 所属 MCA 区域坐标。 */
    public static RegionCoord regionOfBlock(double x, double z) {
        return regionOfChunk(chunkOfBlock(x), chunkOfBlock(z));
    }

    // ---------- 文件名解析 ----------

    /** 严格解析 {@code r.<rx>.<rz>.mca}；不合法或整数溢出返回 {@code null}。 */
    public static RegionCoord parseMcaFilename(String name) {
        if (name == null || name.isEmpty()) {
            return null;
        }
        Matcher m = MCA_PATTERN.matcher(name);
        if (!m.matches()) {
            return null;
        }
        try {
            return new RegionCoord(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)));
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    /** 严格解析 {@code c.<cx>.<cz>.mcc}；不合法或整数溢出返回 {@code null}。 */
    public static ChunkCoord parseMccFilename(String name) {
        if (name == null || name.isEmpty()) {
            return null;
        }
        Matcher m = MCC_PATTERN.matcher(name);
        if (!m.matches()) {
            return null;
        }
        try {
            return new ChunkCoord(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)));
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    // ---------- 二进制 MCA 头部检查 ----------

    /**
     * 读取单个 {@code r.<rx>.<rz>.mca} 的 4096 字节位置表与每条非空区块的 5 字节记录头，
     * 找出所有带 {@code 0x80} 外置标志的区块绝对坐标。
     */
    public static InspectionResult inspect(Path mcaPath) throws IOException {
        if (mcaPath == null || mcaPath.getFileName() == null) {
            throw new IllegalArgumentException("无效的 MCA 路径：" + mcaPath);
        }
        RegionCoord region = parseMcaFilename(mcaPath.getFileName().toString());
        if (region == null) {
            throw new IllegalArgumentException("文件名不符合 r.X.Z.mca 规范：" + mcaPath.getFileName());
        }
        return inspect(mcaPath, region);
    }

    /** 同 {@link #inspect(Path)}，显式提供区域坐标。 */
    public static InspectionResult inspect(Path mcaPath, RegionCoord region) throws IOException {
        if (mcaPath == null || region == null) {
            throw new IllegalArgumentException("mcaPath 与 region 均不能为空");
        }
        try (FileChannel ch = FileChannel.open(mcaPath, StandardOpenOption.READ)) {
            long fileSize = ch.size();
            if (fileSize < SECTOR_BYTES) {
                return new InspectionResult(region, 0, List.of(), 0);
            }
            ByteBuffer locTable = ByteBuffer.allocate(SECTOR_BYTES).order(ByteOrder.BIG_ENDIAN);
            if (!readFully(ch, locTable, 0L)) {
                return new InspectionResult(region, 0, List.of(), 0);
            }
            locTable.flip();

            ByteBuffer chunkHdr = ByteBuffer.allocate(CHUNK_HEADER_SIZE).order(ByteOrder.BIG_ENDIAN);
            int present = 0;
            int invalid = 0;
            List<ChunkCoord> externals = new ArrayList<>();

            for (int index = 0; index < HEADER_ENTRIES; index++) {
                int entry = locTable.getInt(index * 4);
                if (entry == 0) {
                    continue;
                }
                int sectorOffset = (entry >>> 8) & 0xFFFFFF;
                int sectorCount = entry & 0xFF;
                if (sectorOffset == 0 || sectorCount == 0) {
                    continue;
                }
                long byteOffset = (long) sectorOffset * SECTOR_BYTES;
                if (sectorOffset < 2 || byteOffset + CHUNK_HEADER_SIZE > fileSize) {
                    invalid++;
                    continue;
                }
                chunkHdr.clear();
                if (!readFully(ch, chunkHdr, byteOffset)) {
                    invalid++;
                    continue;
                }
                chunkHdr.flip();
                int length = chunkHdr.getInt(0);
                int compressionType = chunkHdr.get(4) & 0xFF;
                if (length < 1) {
                    invalid++;
                    continue;
                }
                present++;
                if ((compressionType & EXTERNAL_STREAM_FLAG) != 0) {
                    int localX = index & 31;
                    int localZ = index >>> 5;
                    int absCx = region.rx() * 32 + localX;
                    int absCz = region.rz() * 32 + localZ;
                    externals.add(new ChunkCoord(absCx, absCz));
                }
            }
            return new InspectionResult(region, present, externals, invalid);
        }
    }

    /**
     * 分别检查世界目录下 {@code region/}、{@code entities/}、{@code poi/} 中选定 MCA 的外置区块引用，
     * 核对同目录下对应的 {@code c.<cx>.<cz>.mcc} 文件是否存在。
     *
     * @param worldDir        世界目录
     * @param selectedRegions 需要校验的 MCA 坐标集合；为 {@code null} 时扫描目录下所有 {@code r.*.mca}
     * @return 缺失的外置文件列表（为空表示完整）
     */
    public static List<MissingExternal> verifyExternalChunks(Path worldDir, Set<RegionCoord> selectedRegions)
            throws IOException {
        if (worldDir == null || !Files.isDirectory(worldDir)) {
            return List.of();
        }
        List<MissingExternal> missing = new ArrayList<>();
        for (String subDir : REGION_SUBDIRS) {
            Path dir = worldDir.resolve(subDir);
            if (!Files.isDirectory(dir)) {
                continue;
            }
            if (selectedRegions != null) {
                for (RegionCoord rc : selectedRegions) {
                    Path mca = dir.resolve(rc.mcaFilename());
                    if (Files.isRegularFile(mca)) {
                        checkMcaExternals(subDir, dir, mca, rc, missing);
                    }
                }
            } else {
                try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir)) {
                    for (Path p : stream) {
                        if (!Files.isRegularFile(p) || p.getFileName() == null) {
                            continue;
                        }
                        RegionCoord rc = parseMcaFilename(p.getFileName().toString());
                        if (rc != null) {
                            checkMcaExternals(subDir, dir, p, rc, missing);
                        }
                    }
                }
            }
        }
        return List.copyOf(missing);
    }

    private static void checkMcaExternals(String subDir, Path dir, Path mca, RegionCoord rc,
                                          List<MissingExternal> missing) throws IOException {
        InspectionResult ir = inspect(mca, rc);
        for (ChunkCoord ext : ir.externalChunks()) {
            Path mcc = dir.resolve(ext.mccFilename());
            if (!Files.isRegularFile(mcc)) {
                missing.add(new MissingExternal(subDir, rc, ext, ext.mccFilename()));
            }
        }
    }

    private static boolean readFully(FileChannel ch, ByteBuffer dst, long position) throws IOException {
        long pos = position;
        while (dst.hasRemaining()) {
            int n = ch.read(dst, pos);
            if (n < 0) {
                return false;
            }
            pos += n;
        }
        return true;
    }
}
