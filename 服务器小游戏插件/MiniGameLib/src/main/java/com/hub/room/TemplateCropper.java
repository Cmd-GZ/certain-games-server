package com.hub.room;

import com.hub.diagnostics.Failures;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * 模板目录复制与按 MCA 选择性裁切引擎（无 Bukkit 依赖，可离线自检）。
 *
 * <p>职责：
 * <ol>
 *   <li>根据 {@link GameMap.WorldPlan}（{@code regions} + 匹配模板的 {@code entry} + {@code crop.extraBoxes/extraPoints}）
 *       外扩 {@code bufferBlocks} 计算相交的 {@link McaRegionFile.RegionCoord} 集合（多框取并集，负坐标向下取整）；</li>
 *   <li>按 {@code (templateDir, selectedRegions)} 构建并缓存 {@link CopyManifest}，
 *       缓存命中时核对模板与 {@code region/entities/poi} 目录 mtime；</li>
 *   <li>同步裁切 {@code region/}、{@code entities/}、{@code poi/}，保留选中的 {@code r.X.Z.mca} 与归属同区域的
 *       {@code c.cx.cz.mcc}，并核对所有 {@code 0x80} 外置引用完整（源缺文件时记录 {@link Failures} 并报错）；</li>
 *   <li>复制阶段使用分批 {@code cp -a --reflink=<auto|never>}（严禁 {@code always}），失败时回落 Java {@link Files#copy}，
 *       并始终剥离 {@code data/paper/metadata.dat}、{@code session.lock}、{@code level.dat_old}。</li>
 * </ol>
 */
public final class TemplateCropper {

    /** 每次 cp 子进程最多携带的相对路径数，远低于 Linux ARG_MAX。 */
    private static final int CP_BATCH_SIZE = 256;

    /** 禁止拷贝到房间世界的身份文件（相对模板根，统一使用 `/`）。 */
    private static final Set<String> STRIPPED_RELATIVE_PATHS = Set.of(
            "data/paper/metadata.dat",
            "session.lock",
            "level.dat_old"
    );

    private static final Set<String> REGION_DIR_SET = Set.copyOf(McaRegionFile.REGION_SUBDIRS);

    /** 缓存键：(归一化模板路径, 不可变选中区域集合)。 */
    private record ManifestKey(Path templateDir, Set<McaRegionFile.RegionCoord> selectedRegions) {
    }

    /** 模板四项关键目录的修改时间快照，用于缓存失效检测。 */
    private record MtimeStamp(long rootMtime, long regionMtime, long entitiesMtime, long poiMtime) {
        static MtimeStamp capture(Path dir) {
            return new MtimeStamp(
                    mtimeOf(dir),
                    mtimeOf(dir.resolve("region")),
                    mtimeOf(dir.resolve("entities")),
                    mtimeOf(dir.resolve("poi")));
        }

        private static long mtimeOf(Path p) {
            try {
                if (Files.exists(p, LinkOption.NOFOLLOW_LINKS)) {
                    return Files.getLastModifiedTime(p, LinkOption.NOFOLLOW_LINKS).toMillis();
                }
            } catch (IOException ex) {
                Failures.record("TemplateCropper.mtime", ex);
            }
            return -1L;
        }
    }

    /** 预计算好的裁切文件清单（不可变、可缓存复用）。 */
    public record CopyManifest(
            Path templateDir,
            Set<McaRegionFile.RegionCoord> selectedRegions,
            List<Path> dirsToCreate,
            List<Path> relativeFiles,
            long templateBytes,
            int templateFiles,
            long copiedBytes,
            int copiedFiles,
            MtimeStamp stamp
    ) {
        public CopyManifest {
            selectedRegions = Set.copyOf(selectedRegions);
            dirsToCreate = List.copyOf(dirsToCreate);
            relativeFiles = List.copyOf(relativeFiles);
        }
    }

    /** 完整模板的字节与文件数缓存（同样按目录 mtime 校验新鲜度）。 */
    private record FullStats(long templateBytes, int templateFiles,
                             long copiedBytes, int copiedFiles, MtimeStamp stamp) {
    }

    /** 单次复制的结果统计。 */
    public record CopyResult(
            String copyMode,
            long templateBytes,
            int templateFiles,
            long copiedBytes,
            int copiedFiles,
            int selectedRegionsCount
    ) {
    }

    private static final Map<ManifestKey, CopyManifest> MANIFEST_CACHE = new ConcurrentHashMap<>();
    private static final Map<Path, FullStats> FULL_STATS_CACHE = new ConcurrentHashMap<>();

    private TemplateCropper() {
    }

    /** 规范化 reflink 参数：只允许 {@code auto} 或 {@code never}，严禁 {@code always}（工程规则 #3）。 */
    public static String normalizeReflinkMode(String raw) {
        if (raw != null && "never".equalsIgnoreCase(raw.trim())) {
            return "never";
        }
        return "auto";
    }

    /** 清空清单与模板体积缓存（配置重载 / 关服 / 自检用）。 */
    public static void clearCache() {
        MANIFEST_CACHE.clear();
        FULL_STATS_CACHE.clear();
    }

    /** 当前已缓存的裁切清单数量（诊断/自检用）。 */
    public static int manifestCacheSize() {
        return MANIFEST_CACHE.size();
    }

    /**
     * 计算某个 {@link GameMap.WorldPlan} 应该保留的所有 MCA 区域坐标（按各矩形/点外扩后取并集）。
     *
     * <p>输入并集来源：
     * <ol>
     *   <li>{@code plan.regions()} 中的每一块区域；</li>
     *   <li>{@code map.entry()}（仅当 {@code entry.templateKey()} 与 {@code plan.templateKey()} 一致时）；</li>
     *   <li>{@code plan.crop().extraBoxes()} 与 {@code plan.crop().extraPoints()}。</li>
     * </ol>
     */
    public static Set<McaRegionFile.RegionCoord> computeRegions(
            GameMap map, GameMap.WorldPlan plan, int defaultBufferBlocks) {
        if (plan == null) {
            return Set.of();
        }
        GameMap.CropSpec crop = plan.crop();
        int buf = crop != null
                ? crop.effectiveBufferBlocks(defaultBufferBlocks)
                : Math.max(0, defaultBufferBlocks);

        Set<McaRegionFile.RegionCoord> regions = new TreeSet<>();
        for (GameMap.RegionPlan rp : plan.regions()) {
            addBoxRegions(regions, rp.x1(), rp.z1(), rp.x2(), rp.z2(), buf);
        }
        if (map != null && map.entry() != null && plan.templateKey().equals(map.entry().templateKey())) {
            GameMap.Entry e = map.entry();
            addBoxRegions(regions, e.x(), e.z(), e.x(), e.z(), buf);
        }
        if (crop != null) {
            for (GameMap.CropBox b : crop.extraBoxes()) {
                addBoxRegions(regions, b.x1(), b.z1(), b.x2(), b.z2(), buf);
            }
            for (GameMap.CropPoint pt : crop.extraPoints()) {
                addBoxRegions(regions, pt.x(), pt.z(), pt.x(), pt.z(), buf);
            }
        }
        return new LinkedHashSet<>(regions);
    }

    private static void addBoxRegions(Set<McaRegionFile.RegionCoord> out,
                                      double x1, double z1, double x2, double z2, int bufferBlocks) {
        double minX = Math.min(x1, x2) - bufferBlocks;
        double maxX = Math.max(x1, x2) + bufferBlocks;
        double minZ = Math.min(z1, z2) - bufferBlocks;
        double maxZ = Math.max(z1, z2) + bufferBlocks;

        int minRx = McaRegionFile.regionOfBlock(minX, minZ).rx();
        int maxRx = McaRegionFile.regionOfBlock(maxX, maxZ).rx();
        int minRz = McaRegionFile.regionOfBlock(minX, minZ).rz();
        int maxRz = McaRegionFile.regionOfBlock(maxX, maxZ).rz();

        for (int rx = minRx; rx <= maxRx; rx++) {
            for (int rz = minRz; rz <= maxRz; rz++) {
                out.add(new McaRegionFile.RegionCoord(rx, rz));
            }
        }
    }

    /**
     * 获取或构建并缓存 {@link CopyManifest}。
     * 若选中的 MCA 存在缺失的外置 {@code .mcc} 文件，将记录到 {@link Failures} 并抛出 {@link IOException}（不写入缓存）。
     */
    public static CopyManifest getOrBuildManifest(Path templateDir,
                                                  Set<McaRegionFile.RegionCoord> selectedRegions)
            throws IOException {
        Path norm = templateDir.toAbsolutePath().normalize();
        Set<McaRegionFile.RegionCoord> immutableRegions = Set.copyOf(selectedRegions);
        ManifestKey key = new ManifestKey(norm, immutableRegions);
        MtimeStamp currentStamp = MtimeStamp.capture(norm);

        CopyManifest cached = MANIFEST_CACHE.get(key);
        if (cached != null && cached.stamp().equals(currentStamp)) {
            return cached;
        }

        CopyManifest built = buildManifest(norm, immutableRegions, currentStamp);
        MANIFEST_CACHE.put(key, built);
        return built;
    }

    private static CopyManifest buildManifest(Path normDir,
                                              Set<McaRegionFile.RegionCoord> selectedRegions,
                                              MtimeStamp stamp) throws IOException {
        if (!Files.isDirectory(normDir)) {
            throw new IOException("模板目录不存在：" + normDir);
        }

        // 先核对选定 MCA 在 region/entities/poi 里的外置 .mcc 完整性（源数据损坏直接失败并入 Failures）
        List<McaRegionFile.MissingExternal> missing =
                McaRegionFile.verifyExternalChunks(normDir, selectedRegions);
        if (!missing.isEmpty()) {
            String detail = missing.stream()
                    .limit(5)
                    .map(McaRegionFile.MissingExternal::describe)
                    .collect(Collectors.joining("; "));
            if (missing.size() > 5) {
                detail += " 等共 " + missing.size() + " 处";
            }
            IOException err = new IOException("模板 " + normDir.getFileName()
                    + " 源数据缺失外置区块文件(.mcc)：" + detail);
            Failures.recordAndWarn("TemplateCropper.missingExternal/" + normDir.getFileName(), err);
            throw err;
        }

        List<Path> dirsToCreate = new ArrayList<>();
        List<Path> relativeFiles = new ArrayList<>();
        long[] stats = new long[4]; // [0]=tplBytes, [1]=tplFiles, [2]=copiedBytes, [3]=copiedFiles

        Files.walkFileTree(normDir, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                if (dir.equals(normDir)) {
                    return FileVisitResult.CONTINUE;
                }
                Path rel = normDir.relativize(dir);
                if (rel.getNameCount() >= 2 && REGION_DIR_SET.contains(rel.getName(0).toString())) {
                    return FileVisitResult.SKIP_SUBTREE;
                }
                dirsToCreate.add(rel);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                Path rel = normDir.relativize(file);
                long size = attrs.isRegularFile() ? attrs.size() : 0L;
                stats[0] += size;
                stats[1] += 1L;

                String relUnix = toUnixPath(rel);
                if (STRIPPED_RELATIVE_PATHS.contains(relUnix)) {
                    return FileVisitResult.CONTINUE;
                }

                String topDir = rel.getNameCount() >= 2 ? rel.getName(0).toString() : "";
                if (REGION_DIR_SET.contains(topDir)) {
                    // region/ entities/ poi/ 仅保留选中区域的 .mca 和归属同一区域的 .mcc
                    if (rel.getNameCount() != 2) {
                        return FileVisitResult.CONTINUE;
                    }
                    String fileName = rel.getFileName().toString();
                    boolean keep = false;
                    McaRegionFile.RegionCoord rc = McaRegionFile.parseMcaFilename(fileName);
                    if (rc != null) {
                        keep = selectedRegions.contains(rc);
                    } else {
                        McaRegionFile.ChunkCoord cc = McaRegionFile.parseMccFilename(fileName);
                        if (cc != null) {
                            keep = selectedRegions.contains(cc.region());
                        }
                    }
                    if (!keep) {
                        return FileVisitResult.CONTINUE;
                    }
                }

                relativeFiles.add(rel);
                stats[2] += size;
                stats[3] += 1L;
                return FileVisitResult.CONTINUE;
            }
        });

        dirsToCreate.sort(Comparator.comparing(Path::toString));
        relativeFiles.sort(Comparator.comparing(Path::toString));
        return new CopyManifest(
                normDir, selectedRegions, dirsToCreate, relativeFiles,
                stats[0], (int) stats[1], stats[2], (int) stats[3], stamp);
    }

    /**
     * 按 MCA 裁切方式复制模板目录到目标房间目录。
     *
     * @param srcDir          源模板目录
     * @param dstDir          目标房间世界目录
     * @param selectedRegions 需要保留的 MCA 区域集合（不可为空）
     * @param reflinkMode     {@code "auto"} 或 {@code "never"}（任何其他值自动归一化为 {@code "auto"}）
     */
    public static CopyResult copyCropped(Path srcDir, Path dstDir,
                                         Set<McaRegionFile.RegionCoord> selectedRegions,
                                         String reflinkMode) throws IOException, InterruptedException {
        if (selectedRegions == null || selectedRegions.isEmpty()) {
            throw new IllegalArgumentException("按 MCA 裁切复制需要至少一个目标区域");
        }
        String safeReflink = normalizeReflinkMode(reflinkMode);
        CopyManifest manifest = getOrBuildManifest(srcDir, selectedRegions);

        deleteDirRecursively(dstDir);
        Files.createDirectories(dstDir);
        for (Path relDir : manifest.dirsToCreate()) {
            Files.createDirectories(dstDir.resolve(relDir));
        }

        List<Path> files = manifest.relativeFiles();
        if (!files.isEmpty()) {
            boolean cpOk = runBatchedCpParents(manifest.templateDir(), dstDir, files, safeReflink);
            if (!cpOk) {
                // 若 cp 失败，清掉该清单缓存（防止源目录并发改动）并回落 Java 逐文件复制
                MANIFEST_CACHE.remove(new ManifestKey(manifest.templateDir(), manifest.selectedRegions()));
                copyManifestJava(manifest.templateDir(), dstDir, files);
            }
        }
        stripWorldIdentity(dstDir);
        return new CopyResult(
                "mca",
                manifest.templateBytes(),
                manifest.templateFiles(),
                manifest.copiedBytes(),
                manifest.copiedFiles(),
                manifest.selectedRegions().size());
    }

    /**
     * 完整目录复制（保留原有路径，同时提供准确的模板/复制字节与文件数统计）。
     */
    public static CopyResult copyFull(Path srcDir, Path dstDir, String reflinkMode)
            throws IOException, InterruptedException {
        Path normSrc = srcDir.toAbsolutePath().normalize();
        if (!Files.isDirectory(normSrc)) {
            throw new IOException("模板目录不存在：" + normSrc);
        }
        String safeReflink = normalizeReflinkMode(reflinkMode);
        FullStats stats = getOrComputeFullStats(normSrc);

        deleteDirRecursively(dstDir);
        Files.createDirectories(dstDir);

        boolean cpOk = runCpFull(normSrc, dstDir, safeReflink);
        if (!cpOk) {
            copyTreeJava(normSrc, dstDir);
        }
        stripWorldIdentity(dstDir);
        return new CopyResult(
                "full",
                stats.templateBytes(),
                stats.templateFiles(),
                stats.copiedBytes(),
                stats.copiedFiles(),
                0);
    }

    /** 清理房间世界的身份文件（工程规则 #4）。 */
    public static void stripWorldIdentity(Path worldDir) {
        if (worldDir == null) {
            return;
        }
        for (String rel : STRIPPED_RELATIVE_PATHS) {
            try {
                Files.deleteIfExists(worldDir.resolve(rel));
            } catch (IOException ex) {
                Failures.record("TemplateCropper.stripIdentity/" + rel, ex);
            }
        }
    }

    private static FullStats getOrComputeFullStats(Path normSrc) throws IOException {
        MtimeStamp stamp = MtimeStamp.capture(normSrc);
        FullStats cached = FULL_STATS_CACHE.get(normSrc);
        if (cached != null && cached.stamp().equals(stamp)) {
            return cached;
        }
        long[] s = new long[4]; // tplBytes, tplFiles, copiedBytes, copiedFiles
        Files.walkFileTree(normSrc, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                long sz = attrs.isRegularFile() ? attrs.size() : 0L;
                s[0] += sz;
                s[1] += 1L;
                String relUnix = toUnixPath(normSrc.relativize(file));
                if (!STRIPPED_RELATIVE_PATHS.contains(relUnix)) {
                    s[2] += sz;
                    s[3] += 1L;
                }
                return FileVisitResult.CONTINUE;
            }
        });
        FullStats built = new FullStats(s[0], (int) s[1], s[2], (int) s[3], stamp);
        FULL_STATS_CACHE.put(normSrc, built);
        return built;
    }

    private static boolean runCpFull(Path srcDir, Path dstDir, String reflinkMode)
            throws InterruptedException {
        try {
            ProcessBuilder pb = new ProcessBuilder(
                    "cp", "-a", "--reflink=" + reflinkMode,
                    srcDir.toAbsolutePath() + "/.",
                    dstDir.toAbsolutePath().toString());
            pb.redirectErrorStream(true);
            Process p = pb.start();
            drainQuietly(p.getInputStream());
            return p.waitFor() == 0;
        } catch (IOException ex) {
            return false;
        }
    }

    /**
     * 使用 {@code cp -a --reflink=<auto|never> --parents -- <rel1> ... <dstDir>} 分批复制，
     * 一次进程调用即可覆盖多子目录的选中文件，极大减少 fork/exec 固定开销。
     */
    private static boolean runBatchedCpParents(Path srcDir, Path dstDir, List<Path> relativeFiles,
                                               String reflinkMode) throws InterruptedException {
        String absDst = dstDir.toAbsolutePath().toString();
        int total = relativeFiles.size();
        for (int from = 0; from < total; from += CP_BATCH_SIZE) {
            int to = Math.min(total, from + CP_BATCH_SIZE);
            List<String> cmd = new ArrayList<>(to - from + 6);
            cmd.add("cp");
            cmd.add("-a");
            cmd.add("--reflink=" + reflinkMode);
            cmd.add("--parents");
            cmd.add("--");
            for (int i = from; i < to; i++) {
                cmd.add(toUnixPath(relativeFiles.get(i)));
            }
            cmd.add(absDst);
            try {
                ProcessBuilder pb = new ProcessBuilder(cmd);
                pb.directory(srcDir.toFile());
                pb.redirectErrorStream(true);
                Process p = pb.start();
                drainQuietly(p.getInputStream());
                if (p.waitFor() != 0) {
                    return false;
                }
            } catch (IOException ex) {
                return false;
            }
        }
        return true;
    }

    private static void copyManifestJava(Path srcDir, Path dstDir, List<Path> relativeFiles)
            throws IOException {
        for (Path rel : relativeFiles) {
            Path src = srcDir.resolve(rel);
            Path dst = dstDir.resolve(rel);
            Path parent = dst.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.copy(src, dst, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void copyTreeJava(Path srcDir, Path dstDir) throws IOException {
        Files.walkFileTree(srcDir, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                Path target = dstDir.resolve(srcDir.relativize(dir));
                Files.createDirectories(target);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Path rel = srcDir.relativize(file);
                if (STRIPPED_RELATIVE_PATHS.contains(toUnixPath(rel))) {
                    return FileVisitResult.CONTINUE;
                }
                Path target = dstDir.resolve(rel);
                Files.copy(file, target, StandardCopyOption.REPLACE_EXISTING);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    static void deleteDirRecursively(Path dir) throws IOException {
        if (dir == null || !Files.exists(dir, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        Files.walkFileTree(dir, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Files.deleteIfExists(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path d, IOException exc) throws IOException {
                Files.deleteIfExists(d);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    private static void drainQuietly(InputStream in) {
        if (in == null) {
            return;
        }
        byte[] buf = new byte[1024];
        try (InputStream stream = in) {
            while (stream.read(buf) >= 0) {
                // 排空子进程输出，防止缓冲区写满导致 waitFor 死锁
            }
        } catch (IOException ex) {
            Failures.record("TemplateCropper.cpDrain", ex);
        }
    }

    private static String toUnixPath(Path rel) {
        return rel.toString().replace('\\', '/');
    }
}
