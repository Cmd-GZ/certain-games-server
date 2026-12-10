package com.hub.selfcheck;

import com.hub.diagnostics.Failures;
import com.hub.diagnostics.TickWatchdog;
import com.hub.room.GameDelegation;
import com.hub.room.GameMap;
import com.hub.room.GameMaps;
import com.hub.room.McaRegionFile;
import com.hub.room.RoomContext;
import com.hub.room.RoomCreateMetrics;
import com.hub.room.RoomCreateTrace;
import com.hub.room.RoomManager;
import com.hub.room.RoomScoped;
import com.hub.room.TemplateCropper;
import com.hub.room.WorldTemplate;
import com.hub.session.SessionState;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 框架自检（**不需要启动服务器**）。
 *
 * <p>为什么不用 JUnit：这台机器上 Maven 是离线模式，`.server/m2repo` 里没有 JUnit 的 jar，
 * 也拉不下来。用 `main()` + 断言做个等价物，由 `tools/selfcheck.sh` 编译并运行，
 * 失败就非零退出，可以进 CI。
 *
 * <p>覆盖的是"纯逻辑、不碰 Bukkit 运行时"的部分：
 * <ul>
 *   <li><b>I5</b> 状态转移表（`SessionState.canTransitionTo`）——合法/非法各若干条</li>
 *   <li><b>D22</b> 房间上下文（压栈/出栈/嵌套/线程隔离）</li>
 *   <li><b>D22</b> `RoomScoped` 的分桶语义（同键同一份、不同键互不影响）</li>
 *   <li><b>D22</b> `GameDelegation` 的<b>按房间多槽</b>（两场派对各自委派互不覆盖）</li>
 * </ul>
 */
public final class SelfCheck {

    private static int passed;
    private static final List<String> failures = new ArrayList<>();

    private SelfCheck() {
    }

    public static void main(String[] args) {
        checkTransitionTable();
        checkRoomContext();
        checkRoomScoped();
        checkDelegationSlots();
        checkContract();
        checkMcaMathAndNames();
        checkCropSpecAndRegions();
        checkBinaryMcaAndTemplateCropper();
        checkRoomCreateMetrics();
        checkTickWatchdogRing();
        checkCopyOptionGuards();
        checkShutdownNoLockDeadlock();

        System.out.println();
        System.out.println("自检结果：" + passed + " 条通过，" + failures.size() + " 条失败");
        for (String f : failures) {
            System.out.println("  ✘ " + f);
        }
        if (!failures.isEmpty()) {
            System.exit(1);
        }
    }

    // ---------- I5：状态转移表 ----------

    private static void checkTransitionTable() {
        // 合法的五级链路
        ok("CREATED→WAITING", SessionState.canTransitionTo(SessionState.CREATED, SessionState.WAITING));
        ok("WAITING→RUNNING", SessionState.canTransitionTo(SessionState.WAITING, SessionState.RUNNING));
        ok("RUNNING→ENDING", SessionState.canTransitionTo(SessionState.RUNNING, SessionState.ENDING));
        ok("ENDING→ENDED", SessionState.canTransitionTo(SessionState.ENDING, SessionState.ENDED));

        // 非法：跳级
        bad("CREATED→RUNNING", SessionState.canTransitionTo(SessionState.CREATED, SessionState.RUNNING));
        bad("WAITING→ENDING", SessionState.canTransitionTo(SessionState.WAITING, SessionState.ENDING));
        bad("RUNNING→WAITING", SessionState.canTransitionTo(SessionState.RUNNING, SessionState.WAITING));

        // 终态不可变
        for (SessionState to : SessionState.values()) {
            bad("ENDED→" + to, SessionState.canTransitionTo(SessionState.ENDED, to));
        }
        // null 安全
        bad("null→WAITING", SessionState.canTransitionTo(null, SessionState.WAITING));

        // isFinal / isClosed 的语义
        ok("ENDED.isFinal", SessionState.ENDED.isFinal());
        bad("RUNNING.isFinal", SessionState.RUNNING.isFinal());
        ok("ENDING.isClosed", SessionState.ENDING.isClosed());
        ok("ENDED.isClosed", SessionState.ENDED.isClosed());
        bad("WAITING.isClosed", SessionState.WAITING.isClosed());
    }

    // ---------- D22：房间上下文 ----------

    private static void checkRoomContext() {
        ok("初始无上下文", RoomContext.currentRoomId() == null);

        RoomContext.pushRoom("room_a");
        ok("push 后可读", "room_a".equals(RoomContext.currentRoomId()));

        RoomContext.pushRoom("room_b");
        ok("嵌套 push 取最内层", "room_b".equals(RoomContext.currentRoomId()));

        RoomContext.popRoom();
        ok("pop 一层回到外层", "room_a".equals(RoomContext.currentRoomId()));

        RoomContext.popRoom();
        ok("pop 完回到 null", RoomContext.currentRoomId() == null);

        // 多 pop 不该炸（防御性）
        try {
            RoomContext.popRoom();
            ok("多余 pop 不抛异常", true);
        } catch (RuntimeException ex) {
            ok("多余 pop 不抛异常", false);
        }

        // 线程隔离：别的线程不该看到主线程压的上下文
        RoomContext.pushRoom("room_main");
        final String[] other = new String[1];
        Thread t = new Thread(() -> other[0] = RoomContext.currentRoomId(), "selfcheck-thread");
        t.start();
        try {
            t.join(2000);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
        ok("线程隔离（子线程看不到主线程上下文）", other[0] == null);
        RoomContext.popRoom();
    }

    // ---------- D22：RoomScoped ----------

    private static void checkRoomScoped() {
        RoomScoped<StringBuilder> scoped = new RoomScoped<>("selfcheck");

        StringBuilder a1 = scoped.ofKey("room_a", k -> new StringBuilder());
        StringBuilder a2 = scoped.ofKey("room_a", k -> new StringBuilder());
        StringBuilder b1 = scoped.ofKey("room_b", k -> new StringBuilder());
        ok("同键返回同一份状态", a1 == a2);
        ok("不同键是不同状态", a1 != b1);
        ok("size 计两份", scoped.size() == 2);

        a1.append("x");
        ok("A 房间的写入不影响 B", b1.length() == 0);

        scoped.remove("room_a");
        ok("移除后 size=1", scoped.size() == 1);
        ok("移除后不再命中", scoped.peek("room_a") == null);

        // 键规则：**按玩家记录到的房间**优先，没有记录就用场地名。
        // 注意 keyOf(UUID, …) 看的是"这个玩家登记在哪个房间"（join 时由框架登记），
        // 不是线程上下文 —— 所以这里只能验兜底分支（未登记的玩家 → 场地名）。
        UUID id = UUID.randomUUID();
        ok("未登记房间的玩家 → 用场地名兜底", "地图A".equals(scoped.keyOf(id, "地图A")));
    }

    // ---------- D22：GameDelegation 按房间多槽 ----------

    private static void checkDelegationSlots() {
        Object worldA = world("world_a", "room_pd1_1");
        Object worldB = world("world_b", "room_pd2_1");

        // 两场派对各自在自己房间的上下文里委派
        RoomContext.pushRoom("room_pd1");
        GameDelegation.begin("game_x", (org.bukkit.World) worldA, "地图A", List.of(), null);
        RoomContext.popRoom();

        RoomContext.pushRoom("room_pd2");
        GameDelegation.begin("game_x", (org.bukkit.World) worldB, "地图A", List.of(), null);
        RoomContext.popRoom();

        // 各自读到自己那份（**不会互相覆盖**，这就是本次多槽改造的目的）
        RoomContext.pushRoom("room_pd1");
        ok("room_pd1 读到自己的世界", GameDelegation.worldFor("game_x") == worldA);
        RoomContext.popRoom();

        RoomContext.pushRoom("room_pd2");
        ok("room_pd2 读到自己的世界", GameDelegation.worldFor("game_x") == worldB);
        RoomContext.popRoom();

        ok("无上下文不能读取房间委派", GameDelegation.worldFor("game_x") == null);

        // 撤销只影响本房间
        GameDelegation.end("game_x", "room_pd1");
        RoomContext.pushRoom("room_pd1");
        ok("撤销 room_pd1 后不借用其他房间的委派", GameDelegation.worldFor("game_x") == null);
        RoomContext.popRoom();

        RoomContext.pushRoom("room_pd2");
        ok("room_pd2 的委派不受影响", GameDelegation.worldFor("game_x") == worldB);
        RoomContext.popRoom();

        GameDelegation.end("game_x", "room_pd2");
        GameDelegation.end();
    }

    /** 造一个不用真实现的 World 桩（只用来比较引用）。 */
    private static Object world(String name, String ignored) {
        return Proxy.newProxyInstance(
                SelfCheck.class.getClassLoader(),
                new Class<?>[]{org.bukkit.World.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getName" -> name;
                    case "toString" -> "World(" + name + ")";
                    case "hashCode" -> name.hashCode();
                    case "equals" -> proxy == (args == null || args.length == 0 ? null : args[0]);
                    default -> null;
                });
    }

    // ---------- R4：契约版本 ----------

    private static void checkContract() {
        ok("版本一致（当前版本）", com.hub.api.Contract.matches(com.hub.api.Contract.VERSION));
        bad("版本不一致（旧版本）", com.hub.api.Contract.matches(com.hub.api.Contract.VERSION - 1));
        bad("未声明（-1）不算一致", com.hub.api.Contract.matches(-1));
        ok("describe(一致)", "一致".equals(com.hub.api.Contract.describe(com.hub.api.Contract.VERSION)));
        ok("describe(未声明)", com.hub.api.Contract.describe(-1).contains("未声明"));
        ok("describe(不一致) 带期望值",
                com.hub.api.Contract.describe(com.hub.api.Contract.VERSION + 7).contains("不一致"));
    }

    // ---------- MCA 负坐标 floorDiv 换算与文件名解析 ----------

    private static void checkMcaMathAndNames() {
        ok("chunkOfBlock(0)=0", McaRegionFile.chunkOfBlock(0) == 0);
        ok("chunkOfBlock(15)=0", McaRegionFile.chunkOfBlock(15) == 0);
        ok("chunkOfBlock(16)=1", McaRegionFile.chunkOfBlock(16) == 1);
        ok("chunkOfBlock(-1)=-1", McaRegionFile.chunkOfBlock(-1) == -1);
        ok("chunkOfBlock(-16)=-1", McaRegionFile.chunkOfBlock(-16) == -1);
        ok("chunkOfBlock(-17)=-2", McaRegionFile.chunkOfBlock(-17) == -2);
        ok("chunkOfBlock(-0.1)=-1", McaRegionFile.chunkOfBlock(-0.1) == -1);
        ok("chunkOfBlock(-16.0)=-1", McaRegionFile.chunkOfBlock(-16.0) == -1);
        ok("chunkOfBlock(-16.1)=-2", McaRegionFile.chunkOfBlock(-16.1) == -2);

        ok("regionOfBlock(0,0)=(0,0)",
                new McaRegionFile.RegionCoord(0, 0).equals(McaRegionFile.regionOfBlock(0, 0)));
        ok("regionOfBlock(511,511)=(0,0)",
                new McaRegionFile.RegionCoord(0, 0).equals(McaRegionFile.regionOfBlock(511, 511)));
        ok("regionOfBlock(512,512)=(1,1)",
                new McaRegionFile.RegionCoord(1, 1).equals(McaRegionFile.regionOfBlock(512, 512)));
        ok("regionOfBlock(-1,-1)=(-1,-1)",
                new McaRegionFile.RegionCoord(-1, -1).equals(McaRegionFile.regionOfBlock(-1, -1)));
        ok("regionOfBlock(-512,-512)=(-1,-1)",
                new McaRegionFile.RegionCoord(-1, -1).equals(McaRegionFile.regionOfBlock(-512, -512)));
        ok("regionOfBlock(-513,-513)=(-2,-2)",
                new McaRegionFile.RegionCoord(-2, -2).equals(McaRegionFile.regionOfBlock(-513, -513)));
        ok("regionOfChunk(-1,-32)=(-1,-1)",
                new McaRegionFile.RegionCoord(-1, -1).equals(McaRegionFile.regionOfChunk(-1, -32)));
        ok("regionOfChunk(-33,32)=(-2,1)",
                new McaRegionFile.RegionCoord(-2, 1).equals(McaRegionFile.regionOfChunk(-33, 32)));

        // 文件名解析：正、零、负、非法
        ok("parseMca r.0.0.mca",
                new McaRegionFile.RegionCoord(0, 0).equals(McaRegionFile.parseMcaFilename("r.0.0.mca")));
        ok("parseMca r.3.-2.mca",
                new McaRegionFile.RegionCoord(3, -2).equals(McaRegionFile.parseMcaFilename("r.3.-2.mca")));
        ok("parseMca r.-1.-10.mca",
                new McaRegionFile.RegionCoord(-1, -10).equals(McaRegionFile.parseMcaFilename("r.-1.-10.mca")));
        ok("parseMca 拒绝 null", McaRegionFile.parseMcaFilename(null) == null);
        ok("parseMca 拒绝缺段", McaRegionFile.parseMcaFilename("r.0.mca") == null);
        ok("parseMca 拒绝后缀错误", McaRegionFile.parseMcaFilename("r.0.0.mcc") == null);
        ok("parseMca 拒绝备份后缀", McaRegionFile.parseMcaFilename("r.0.0.mca.bak") == null);
        ok("parseMca 拒绝 -0", McaRegionFile.parseMcaFilename("r.-0.0.mca") == null);
        ok("parseMca 拒绝前导零", McaRegionFile.parseMcaFilename("r.01.2.mca") == null);
        ok("parseMca 拒绝整数溢出", McaRegionFile.parseMcaFilename("r.99999999999999.0.mca") == null);

        ok("parseMcc c.0.0.mcc",
                new McaRegionFile.ChunkCoord(0, 0).equals(McaRegionFile.parseMccFilename("c.0.0.mcc")));
        ok("parseMcc c.-1.31.mcc",
                new McaRegionFile.ChunkCoord(-1, 31).equals(McaRegionFile.parseMccFilename("c.-1.31.mcc")));
        ok("parseMcc c.-33.-65.mcc",
                new McaRegionFile.ChunkCoord(-33, -65).equals(McaRegionFile.parseMccFilename("c.-33.-65.mcc")));
        ok("parseMcc 拒绝 .mca 后缀", McaRegionFile.parseMccFilename("c.0.0.mca") == null);
        ok("parseMcc 拒绝前导零", McaRegionFile.parseMccFilename("c.00.1.mcc") == null);
        ok("parseMcc 拒绝非数字", McaRegionFile.parseMccFilename("c.a.1.mcc") == null);
    }

    // ---------- 多框 + 入口 + CropSpec 合并与并集计算 ----------

    private static void checkCropSpecAndRegions() {
        WorldTemplate.Rules rules = WorldTemplate.Rules.defaults();

        // 验证 TNTBattle 废墟（buffer=128 → {-1,0} x {-1,0} 4 张 MCA）
        GameMap.RegionPlan ruinsBox = new GameMap.RegionPlan(
                "废墟", 8.0, 167.0, 7.0, 218.0, 196.0, 234.0, null, "tntbattle");
        GameMap.CropSpec ruinsCrop = new GameMap.CropSpec(true, 128, List.of(), List.of());
        GameMap.WorldPlan ruinsPlan = new GameMap.WorldPlan("tntbt_ruins", rules, List.of(ruinsBox), ruinsCrop);
        GameMap ruinsMap = new GameMap("tntbattle", "废墟", List.of(ruinsPlan),
                new GameMap.Entry("tntbt_ruins", 116.67, 196.0, 123.48));
        Set<McaRegionFile.RegionCoord> ruinsRegs = TemplateCropper.computeRegions(ruinsMap, ruinsPlan, 128);
        ok("废墟(128格缓冲) 恰好 4 张 MCA",
                ruinsRegs.equals(Set.of(
                        new McaRegionFile.RegionCoord(-1, -1),
                        new McaRegionFile.RegionCoord(-1, 0),
                        new McaRegionFile.RegionCoord(0, -1),
                        new McaRegionFile.RegionCoord(0, 0))));

        // 验证 TNTBattle 云间接舷战（buffer=128 → {-1,0} x {3,4} 4 张 MCA）
        GameMap.RegionPlan shipBox = new GameMap.RegionPlan(
                "云间接舷战", -15.0, 38.0, 1796.0, 227.0, 75.0, 2130.0, null, "tntbattle");
        GameMap.CropSpec shipCrop = new GameMap.CropSpec(true, 128, List.of(), List.of());
        GameMap.WorldPlan shipPlan = new GameMap.WorldPlan("tntbt_ruins", rules, List.of(shipBox), shipCrop);
        GameMap shipMap = new GameMap("tntbattle", "云间接舷战", List.of(shipPlan),
                new GameMap.Entry("tntbt_ruins", 116.71, 44.0, 1874.91));
        Set<McaRegionFile.RegionCoord> shipRegs = TemplateCropper.computeRegions(shipMap, shipPlan, 128);
        ok("云间接舷战(128格缓冲) 恰好 4 张 MCA",
                shipRegs.equals(Set.of(
                        new McaRegionFile.RegionCoord(-1, 3),
                        new McaRegionFile.RegionCoord(-1, 4),
                        new McaRegionFile.RegionCoord(0, 3),
                        new McaRegionFile.RegionCoord(0, 4))));

        // 验证分离多框 + 同模板 entry + extraBoxes + extraPoints 取并集（绝不把中间空隙也包进来）
        GameMap.RegionPlan boxA = new GameMap.RegionPlan("A", 100, 0, 100, 120, 50, 120, null, "g");
        GameMap.RegionPlan boxB = new GameMap.RegionPlan("B", 2200, 0, 2200, 2220, 50, 2220, null, "g");
        GameMap.CropSpec multiCrop = new GameMap.CropSpec(
                true, 0, // <=0 回退默认缓冲 32
                List.of(new GameMap.CropBox(-800, -800, -700, -700)),
                List.of(new GameMap.CropPoint(1200, -200)));
        GameMap.WorldPlan multiPlan = new GameMap.WorldPlan("tpl_a", rules, List.of(boxA, boxB), multiCrop);
        GameMap multiMap = new GameMap("g", "m", List.of(multiPlan),
                new GameMap.Entry("tpl_a", 3200, 64, 100));
        Set<McaRegionFile.RegionCoord> unionRegs = TemplateCropper.computeRegions(multiMap, multiPlan, 32);
        ok("分离多框并集包含 (0,0)", unionRegs.contains(new McaRegionFile.RegionCoord(0, 0)));
        ok("分离多框并集包含 (4,4)", unionRegs.contains(new McaRegionFile.RegionCoord(4, 4)));
        ok("分离多框并集包含 extraBox (-2,-2)", unionRegs.contains(new McaRegionFile.RegionCoord(-2, -2)));
        ok("分离多框并集包含 extraPoint (2,-1)", unionRegs.contains(new McaRegionFile.RegionCoord(2, -1)));
        ok("分离多框并集包含匹配模板 entry (6,0)", unionRegs.contains(new McaRegionFile.RegionCoord(6, 0)));
        bad("分离多框并集不包含中间空隙 (2,2)", unionRegs.contains(new McaRegionFile.RegionCoord(2, 2)));

        // entry 指向其他模板时不得污染本世界裁切集合
        GameMap otherEntryMap = new GameMap("g", "m", List.of(multiPlan),
                new GameMap.Entry("tpl_other", 9000, 64, 9000));
        Set<McaRegionFile.RegionCoord> otherRegs = TemplateCropper.computeRegions(otherEntryMap, multiPlan, 32);
        bad("异模板 entry 不并入本世界 MCA", otherRegs.contains(McaRegionFile.regionOfBlock(9000, 9000)));

        // CropSpec YAML-Map 解析与 mergeCropSpecs
        GameMap.CropSpec parsed = GameMaps.parseCrop(Map.of(
                "enabled", true,
                "buffer-blocks", 96,
                "extra-boxes", List.of(Map.of("x1", 10, "z1", 20, "x2", -5, "z2", -10)),
                "extra-points", List.of(Map.of("x", -12.5, "z", 34.5))));
        ok("parseCrop enabled=true", parsed != null && parsed.enabled() && parsed.bufferBlocks() == 96);
        ok("parseCrop extraBoxes 规范化 min/max",
                parsed != null && parsed.extraBoxes().size() == 1
                        && parsed.extraBoxes().get(0).x1() == -5.0 && parsed.extraBoxes().get(0).x2() == 10.0);
        ok("parseCrop extraPoints=1",
                parsed != null && parsed.extraPoints().size() == 1 && parsed.extraPoints().get(0).x() == -12.5);

        GameMap.CropSpec mergedBoth = GameMaps.mergeCropSpecs(ruinsCrop, parsed);
        ok("mergeCropSpecs 双方均启用时合并成功",
                mergedBoth != null && mergedBoth.enabled() && mergedBoth.bufferBlocks() == 128
                        && mergedBoth.extraBoxes().size() == 1 && mergedBoth.extraPoints().size() == 1);
        ok("mergeCropSpecs 任一方为 null 时安全回退 null",
                GameMaps.mergeCropSpecs(ruinsCrop, null) == null);
        ok("mergeCropSpecs 任一方 disabled 时安全回退 null",
                GameMaps.mergeCropSpecs(ruinsCrop, new GameMap.CropSpec(false, 64, List.of(), List.of())) == null);
    }

    // ---------- 二进制 MCA + 0x80 外置 .mcc + TemplateCropper 端到端离线验证 ----------

    private static void checkBinaryMcaAndTemplateCropper() {
        Path tmp = null;
        try {
            TemplateCropper.clearCache();
            Failures.clear();
            tmp = Files.createTempDirectory("selfcheck-mca-");
            Path src = tmp.resolve("tmpl_sample");
            Path dstAuto = tmp.resolve("room_auto");
            Path dstNever = tmp.resolve("room_never");
            Path dstFull = tmp.resolve("room_full");

            // 构造元数据 + 必须剥离的三项世界身份文件
            Files.createDirectories(src.resolve("data/paper"));
            Files.createDirectories(src.resolve("data/minecraft"));
            Files.createDirectories(src.resolve("region"));
            Files.createDirectories(src.resolve("entities"));
            Files.createDirectories(src.resolve("poi"));

            Files.writeString(src.resolve("paper-world.yml"), "_version: 31\n");
            Files.writeString(src.resolve("data/paper/level_overrides.dat"), "override-data");
            Files.writeString(src.resolve("data/minecraft/world.dat"), "world-data");
            Files.writeString(src.resolve("data/paper/metadata.dat"), "SHOULD-BE-STRIPPED");
            Files.writeString(src.resolve("session.lock"), "LOCK");
            Files.writeString(src.resolve("level.dat_old"), "OLD");

            // 1) region/r.0.0.mca：含 1 条普通 zlib 区块(1,2) + 1 条 0x80 外置区块(5,7)
            writeSyntheticMca(src.resolve("region/r.0.0.mca"), List.of(
                    new SyntheticChunk(1, 2, 2, false),
                    new SyntheticChunk(5, 7, 2, true)));
            Files.write(src.resolve("region/c.5.7.mcc"), new byte[]{1, 2, 3, 4});

            // 2) region/r.-1.-1.mca（负坐标区域）：含 1 条外置区块 local(31,31) -> 绝对(-1,-1)
            writeSyntheticMca(src.resolve("region/r.-1.-1.mca"), List.of(
                    new SyntheticChunk(31, 31, 2, true)));
            Files.write(src.resolve("region/c.-1.-1.mcc"), new byte[]{9, 8, 7});

            // 3) 非选中的 region/r.1.0.mca 与 c.32.0.mcc（不应被复制）
            writeSyntheticMca(src.resolve("region/r.1.0.mca"), List.of(
                    new SyntheticChunk(0, 0, 2, true)));
            Files.write(src.resolve("region/c.32.0.mcc"), new byte[]{5, 5, 5});

            // 4) entities/r.0.0.mca 含外置区块(0,1) + 非选中 entities/r.2.0.mca 与 c.64.0.mcc
            writeSyntheticMca(src.resolve("entities/r.0.0.mca"), List.of(
                    new SyntheticChunk(0, 1, 2, true)));
            Files.write(src.resolve("entities/c.0.1.mcc"), new byte[]{4, 3, 2});
            writeSyntheticMca(src.resolve("entities/r.2.0.mca"), List.of(
                    new SyntheticChunk(0, 0, 2, false)));
            Files.write(src.resolve("entities/c.64.0.mcc"), new byte[]{7, 7});

            // 5) poi/r.-1.-1.mca 含外置区块 local(0,0) -> 绝对(-32,-32) + 非选中 poi/r.5.5.mca
            writeSyntheticMca(src.resolve("poi/r.-1.-1.mca"), List.of(
                    new SyntheticChunk(0, 0, 2, true)));
            Files.write(src.resolve("poi/c.-32.-32.mcc"), new byte[]{6, 6});
            writeSyntheticMca(src.resolve("poi/r.5.5.mca"), List.of(
                    new SyntheticChunk(0, 0, 2, false)));

            // 检查 McaRegionFile.inspect 精确识别普通块与 0x80 外置块
            McaRegionFile.InspectionResult ir00 = McaRegionFile.inspect(src.resolve("region/r.0.0.mca"));
            ok("inspect r.0.0.mca present=2", ir00.presentChunks() == 2 && ir00.invalidHeaders() == 0);
            ok("inspect r.0.0.mca 仅检出外置 (5,7)",
                    ir00.externalChunks().equals(List.of(new McaRegionFile.ChunkCoord(5, 7))));

            McaRegionFile.InspectionResult irNeg = McaRegionFile.inspect(src.resolve("region/r.-1.-1.mca"));
            ok("inspect r.-1.-1.mca 检出负坐标外置 (-1,-1)",
                    irNeg.externalChunks().equals(List.of(new McaRegionFile.ChunkCoord(-1, -1))));

            Set<McaRegionFile.RegionCoord> selected = Set.of(
                    new McaRegionFile.RegionCoord(0, 0),
                    new McaRegionFile.RegionCoord(-1, -1));
            ok("verifyExternalChunks 完整模板返回空",
                    McaRegionFile.verifyExternalChunks(src, selected).isEmpty());

            // 端到端裁切复制（auto + never，且验证 always 自动降级 auto 不炸）
            TemplateCropper.CopyResult crAuto = TemplateCropper.copyCropped(src, dstAuto, selected, "auto");
            ok("copyCropped(auto) 模式=mca 且裁切后字节/文件数严格减小",
                    "mca".equals(crAuto.copyMode())
                            && crAuto.copiedBytes() < crAuto.templateBytes()
                            && crAuto.copiedFiles() < crAuto.templateFiles()
                            && crAuto.selectedRegionsCount() == 2);
            ok("copyCropped 缓存命中（manifestCacheSize=1）", TemplateCropper.manifestCacheSize() == 1);

            // 检查目标目录内容精确符合预期
            ok("保留元数据 paper-world.yml / level_overrides.dat / world.dat",
                    Files.isRegularFile(dstAuto.resolve("paper-world.yml"))
                            && Files.isRegularFile(dstAuto.resolve("data/paper/level_overrides.dat"))
                            && Files.isRegularFile(dstAuto.resolve("data/minecraft/world.dat")));
            ok("剥离三项世界身份文件",
                    !Files.exists(dstAuto.resolve("data/paper/metadata.dat"))
                            && !Files.exists(dstAuto.resolve("session.lock"))
                            && !Files.exists(dstAuto.resolve("level.dat_old")));
            ok("region/ 保留选中 .mca 与配对 .mcc",
                    Files.isRegularFile(dstAuto.resolve("region/r.0.0.mca"))
                            && Files.isRegularFile(dstAuto.resolve("region/c.5.7.mcc"))
                            && Files.isRegularFile(dstAuto.resolve("region/r.-1.-1.mca"))
                            && Files.isRegularFile(dstAuto.resolve("region/c.-1.-1.mcc")));
            ok("region/ 排除非选中 .mca 与 .mcc",
                    !Files.exists(dstAuto.resolve("region/r.1.0.mca"))
                            && !Files.exists(dstAuto.resolve("region/c.32.0.mcc")));
            ok("entities/ 保留选中 .mca + .mcc 并排除非选中",
                    Files.isRegularFile(dstAuto.resolve("entities/r.0.0.mca"))
                            && Files.isRegularFile(dstAuto.resolve("entities/c.0.1.mcc"))
                            && !Files.exists(dstAuto.resolve("entities/r.2.0.mca"))
                            && !Files.exists(dstAuto.resolve("entities/c.64.0.mcc")));
            ok("poi/ 保留选中 .mca + .mcc 并排除非选中",
                    Files.isRegularFile(dstAuto.resolve("poi/r.-1.-1.mca"))
                            && Files.isRegularFile(dstAuto.resolve("poi/c.-32.-32.mcc"))
                            && !Files.exists(dstAuto.resolve("poi/r.5.5.mca")));

            // 验证 reflink=never 与非法 always 归一化
            TemplateCropper.CopyResult crNever = TemplateCropper.copyCropped(src, dstNever, selected, "never");
            ok("copyCropped(never) 成功且统计一致", crNever.copiedFiles() == crAuto.copiedFiles());
            ok("normalizeReflinkMode(always) 强制降级 auto",
                    "auto".equals(TemplateCropper.normalizeReflinkMode("always")));
            ok("normalizeReflinkMode(never) 保留 never",
                    "never".equals(TemplateCropper.normalizeReflinkMode("never")));

            // 验证完整复制也会剥离三项世界身份并给出准确统计
            TemplateCropper.CopyResult crFull = TemplateCropper.copyFull(src, dstFull, "auto");
            ok("copyFull 剥离三项世界身份且保留所有 MCA",
                    "full".equals(crFull.copyMode())
                            && Files.isRegularFile(dstFull.resolve("region/r.1.0.mca"))
                            && !Files.exists(dstFull.resolve("data/paper/metadata.dat"))
                            && !Files.exists(dstFull.resolve("session.lock"))
                            && !Files.exists(dstFull.resolve("level.dat_old"))
                            && crFull.copiedFiles() == crFull.templateFiles() - 3);

            // 验证缺失 .mcc 源数据损坏检测（更新 entities/ mtime 触发重算并捕获缺失）
            Files.delete(src.resolve("entities/c.0.1.mcc"));
            Files.setLastModifiedTime(src.resolve("entities"),
                    FileTime.fromMillis(System.currentTimeMillis() + 5_000L));
            List<McaRegionFile.MissingExternal> missing = McaRegionFile.verifyExternalChunks(src, selected);
            ok("verifyExternalChunks 精确检出缺失 entities/c.0.1.mcc",
                    missing.size() == 1
                            && "entities".equals(missing.get(0).subDir())
                            && "c.0.1.mcc".equals(missing.get(0).expectedFile()));

            long failBefore = Failures.total();
            boolean threwMissing = false;
            try {
                TemplateCropper.copyCropped(src, tmp.resolve("room_broken"), selected, "auto");
            } catch (IOException ex) {
                threwMissing = ex.getMessage() != null && ex.getMessage().contains("c.0.1.mcc");
            }
            ok("copyCropped 遇缺失 .mcc 抛 IOException 并登记 Failures",
                    threwMissing && Failures.total() > failBefore);

            TemplateCropper.clearCache();
            Failures.clear();
        } catch (Exception ex) {
            ok("MCA 与 TemplateCropper 自检未抛意外异常（" + ex + "）", false);
        } finally {
            if (tmp != null) {
                deleteTreeQuietly(tmp);
            }
        }
    }

    private record SyntheticChunk(int localX, int localZ, int compressionType, boolean external) {
    }

    private static void writeSyntheticMca(Path mcaPath, List<SyntheticChunk> chunks) throws IOException {
        int totalSectors = 2 + chunks.size();
        ByteBuffer buf = ByteBuffer.allocate(totalSectors * McaRegionFile.SECTOR_BYTES).order(ByteOrder.BIG_ENDIAN);
        int nextSector = 2;
        for (SyntheticChunk c : chunks) {
            int index = (c.localX & 31) + ((c.localZ & 31) * 32);
            int packedOffset = (nextSector << 8) | 1;
            buf.putInt(index * 4, packedOffset);
            buf.putInt(McaRegionFile.SECTOR_BYTES + index * 4, 1700000000);

            int pos = nextSector * McaRegionFile.SECTOR_BYTES;
            if (c.external) {
                // Paper 26.2 RegionFile#createExternalStub: length=1, version=(versionId | 0x80)
                buf.putInt(pos, 1);
                buf.put(pos + 4, (byte) (c.compressionType | McaRegionFile.EXTERNAL_STREAM_FLAG));
            } else {
                byte[] payload = new byte[]{0x78, (byte) 0x9C, 0x03, 0x00, 0x00, 0x00, 0x00, 0x01};
                buf.putInt(pos, payload.length + 1);
                buf.put(pos + 4, (byte) c.compressionType);
                for (int i = 0; i < payload.length; i++) {
                    buf.put(pos + 5 + i, payload[i]);
                }
            }
            nextSector++;
        }
        Files.write(mcaPath, buf.array());
    }

    private static void deleteTreeQuietly(Path dir) {
        try (var walk = Files.walk(dir)) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                    // 临时目录尽力清理
                }
            });
        } catch (IOException ignored) {
            // 临时目录尽力清理
        }
    }

    // ---------- RoomCreateMetrics 分位汇总与首次进房幂等 ----------

    private static void checkRoomCreateMetrics() {
        RoomCreateMetrics.reset();
        TickWatchdog.reset();

        String id1 = RoomCreateMetrics.nextRequestId();
        String id2 = RoomCreateMetrics.nextRequestId();
        ok("requestId 格式为 rc-<n> 且递增唯一",
                id1.startsWith("rc-") && id2.startsWith("rc-") && !id1.equals(id2));

        // 写入 20 条成功记录（copy=1..20ms, load=10..200ms, total=20..400ms, peakTick=50..240ms）+ 1 条失败记录
        long baseNanos = 1_000_000_000L;
        for (int i = 1; i <= 20; i++) {
            long start = baseNanos + i * 1_000_000_000L;
            RoomCreateTrace trace = new RoomCreateTrace(
                    "rc-test-" + i, "gui", "tntbattle", "废墟", "room_tntbattle_" + i,
                    "mca", "auto", "btrfs",
                    start,
                    i * 100_000L,         // queueWait: 0.1..2.0ms
                    i * 1_000_000L,       // copy: 1..20ms
                    i * 10_000_000L,      // load: 10..200ms
                    500_000L,             // rules: 0.5ms
                    200_000L,             // region: 0.2ms
                    -1L, -1L, false,
                    i * 20_000_000L,      // total: 20..400ms
                    40L + i * 10L,        // peakTick: 50..240ms
                    true, null, List.of());
            RoomCreateMetrics.record(trace);
        }
        // 1 条失败记录不应拉低成功延迟中位数
        RoomCreateMetrics.record(new RoomCreateTrace(
                "rc-test-fail", "cmd", "tntbattle", "废墟", "",
                "full", "auto", "btrfs",
                baseNanos, 0L, 0L, 0L, 0L, 0L, -1L, -1L, false, 0L, 0L,
                false, "quota exceeded", List.of()));

        RoomCreateMetrics.Summary sum = RoomCreateMetrics.summarize();
        ok("Summary count=21 success=20 failure=1",
                sum.count() == 21 && sum.successCount() == 20 && sum.failureCount() == 1);
        ok("Summary copy median=10.5ms P95=19.0ms max=20.0ms",
                approx(sum.copy().medianMs(), 10.5)
                        && approx(sum.copy().p95Ms(), 19.0)
                        && approx(sum.copy().maxMs(), 20.0));
        ok("Summary load median=105.0ms P95=190.0ms max=200.0ms",
                approx(sum.load().medianMs(), 105.0)
                        && approx(sum.load().p95Ms(), 190.0)
                        && approx(sum.load().maxMs(), 200.0));
        ok("Summary peakTick median=145.0ms P95=230.0ms max=240.0ms",
                approx(sum.peakTickMs().medianMs(), 145.0)
                        && approx(sum.peakTickMs().p95Ms(), 230.0)
                        && approx(sum.peakTickMs().maxMs(), 240.0));

        // 首次进房记录：沿用同一 requestId、更新 totalNanos 与 peakTickMs，且第二次调用幂等忽略
        long r1Start = baseNanos + 1_000_000_000L;
        TickWatchdog.recordSample(r1Start + 45_000_000L, 88L);
        RoomCreateTrace joined = RoomCreateMetrics.recordFirstJoin(
                "room_tntbattle_1", 12_000_000L, 8_000_000L, true, r1Start + 60_000_000L);
        ok("recordFirstJoin 保持同一 requestId 并更新 total/peakTick/asyncTeleport",
                joined != null
                        && "rc-test-1".equals(joined.requestId())
                        && joined.hasFirstJoin()
                        && joined.asyncTeleport()
                        && joined.teleportNanos() == 12_000_000L
                        && joined.gameInitNanos() == 8_000_000L
                        && joined.totalNanos() == 60_000_000L
                        && joined.peakTickMs() == 88L);
        ok("recordFirstJoin 幂等：重复调用返回 null 且不覆盖首次数据",
                RoomCreateMetrics.recordFirstJoin("room_tntbattle_1", 999_000_000L, 999_000_000L, false) == null
                        && RoomCreateMetrics.traceOfRoom("room_tntbattle_1").teleportNanos() == 12_000_000L);
        ok("recent(3) 按时间正序返回最后 3 条",
                RoomCreateMetrics.recent(3).size() == 3
                        && "rc-test-fail".equals(RoomCreateMetrics.recent(3).get(2).requestId()));

        RoomCreateMetrics.reset();
        TickWatchdog.reset();
        ok("reset 清空后 count=0", RoomCreateMetrics.summarize().count() == 0);
    }

    // ---------- TickWatchdog 环形缓冲 maxTickMs ----------

    private static void checkTickWatchdogRing() {
        TickWatchdog.reset();
        long ms = 1_000_000L;
        // 四个相邻 tick：[100..150]=50ms, [150..450]=300ms, [450..500]=50ms, [500..620]=120ms
        TickWatchdog.recordSample(150 * ms, 50L);
        TickWatchdog.recordSample(450 * ms, 300L);
        TickWatchdog.recordSample(500 * ms, 50L);
        TickWatchdog.recordSample(620 * ms, 120L);

        ok("maxTickMs 落在 tick1 内 [110,140]=50", TickWatchdog.maxTickMs(110 * ms, 140 * ms) == 50L);
        ok("maxTickMs 刚好对齐边界 [100,150]=50（不被 tick2 污染）",
                TickWatchdog.maxTickMs(100 * ms, 150 * ms) == 50L);
        ok("maxTickMs 跨 tick1..3 [120,480]=300", TickWatchdog.maxTickMs(120 * ms, 480 * ms) == 300L);
        ok("maxTickMs 落在 tick4 内 [510,600]=120", TickWatchdog.maxTickMs(510 * ms, 600 * ms) == 120L);
        ok("maxTickMs 窗口无覆盖 [700,800]=0", TickWatchdog.maxTickMs(700 * ms, 800 * ms) == 0L);
        ok("maxTickMs 反转窗口 [500,100]=0", TickWatchdog.maxTickMs(500 * ms, 100 * ms) == 0L);

        // 环形覆盖：写入 2100 条（>2048），早期第 5 条的 999ms 应被淘汰，近期第 2090 条的 250ms 保留
        TickWatchdog.reset();
        long t = 1_000_000_000L;
        long earlyStart = 0L;
        long recentStart = 0L;
        for (int i = 1; i <= 2100; i++) {
            long dur = (i == 5) ? 999L : (i == 2090 ? 250L : 50L);
            if (i == 5) {
                earlyStart = t;
            }
            if (i == 2090) {
                recentStart = t;
            }
            t += dur * ms;
            TickWatchdog.recordSample(t, dur);
        }
        ok("环形覆盖淘汰早期 999ms 样本", TickWatchdog.maxTickMs(earlyStart, earlyStart + 999 * ms) == 0L);
        ok("环形缓冲保留近期 250ms 样本", TickWatchdog.maxTickMs(recentStart, recentStart + 250 * ms) == 250L);
        TickWatchdog.reset();
    }

    // ---------- RoomManager 运行期复制选项校验（严禁 always） ----------

    private static void checkCopyOptionGuards() {
        String origMode = RoomManager.copyMode();
        String origReflink = RoomManager.reflinkMode();
        ok("setCopyMode 接受 mca", RoomManager.setCopyMode("mca") && "mca".equals(RoomManager.copyMode()));
        ok("setCopyMode 接受 full", RoomManager.setCopyMode("full") && "full".equals(RoomManager.copyMode()));
        bad("setCopyMode 拒绝非法值", RoomManager.setCopyMode("chunk"));
        ok("setReflinkMode 接受 never", RoomManager.setReflinkMode("never") && "never".equals(RoomManager.reflinkMode()));
        ok("setReflinkMode 接受 auto", RoomManager.setReflinkMode("auto") && "auto".equals(RoomManager.reflinkMode()));
        bad("setReflinkMode 严禁 always（工程规则 #3）", RoomManager.setReflinkMode("always"));
        RoomManager.setCopyMode(origMode);
        RoomManager.setReflinkMode(origReflink);
    }

    // ---------- RoomManager.shutdown() 不得持类锁等待复制线程（否则与 releasePending 互等至 3s 超时） ----------

    @SuppressWarnings("unchecked")
    private static void checkShutdownNoLockDeadlock() {
        try {
            Class<?> rm = RoomManager.class;
            java.lang.reflect.Field fReady = rm.getDeclaredField("ready");
            java.lang.reflect.Field fCopy = rm.getDeclaredField("copyExecutor");
            java.lang.reflect.Field fPendRooms = rm.getDeclaredField("PENDING_ROOMS");
            java.lang.reflect.Field fPendWorlds = rm.getDeclaredField("PENDING_WORLDS");
            java.lang.reflect.Method mRelease = rm.getDeclaredMethod("releasePending", String.class, List.class);
            fReady.setAccessible(true);
            fCopy.setAccessible(true);
            fPendRooms.setAccessible(true);
            fPendWorlds.setAccessible(true);
            mRelease.setAccessible(true);

            java.util.concurrent.ExecutorService exec = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "selfcheck-copy-worker");
                t.setDaemon(true);
                return t;
            });
            synchronized (RoomManager.class) {
                fReady.set(null, true);
                fCopy.set(null, exec);
                ((Map<String, RoomManager.PendingRoom>) fPendRooms.get(null)).put("room_shutdown_test",
                        new RoomManager.PendingRoom("room_shutdown_test", "selfcheck", "map",
                                List.of("room_shutdown_test_1"), System.currentTimeMillis()));
                ((Set<String>) fPendWorlds.get(null)).add("room_shutdown_test_1");
            }

            java.util.concurrent.CountDownLatch running = new java.util.concurrent.CountDownLatch(1);
            java.util.concurrent.CountDownLatch workerDone = new java.util.concurrent.CountDownLatch(1);
            java.util.concurrent.atomic.AtomicReference<Throwable> workerErr = new java.util.concurrent.atomic.AtomicReference<>();
            exec.execute(() -> {
                running.countDown();
                try {
                    Thread.sleep(60_000L);
                } catch (InterruptedException interrupted) {
                    try {
                        mRelease.invoke(null, "room_shutdown_test", List.of("room_shutdown_test_1"));
                    } catch (Throwable t) {
                        workerErr.set(t);
                    }
                } finally {
                    workerDone.countDown();
                }
            });
            ok("shutdown 测试：复制线程已就绪", running.await(2, java.util.concurrent.TimeUnit.SECONDS));

            long t0 = System.nanoTime();
            RoomManager.shutdown();
            long elapsedMs = (System.nanoTime() - t0) / 1_000_000L;
            ok("shutdown 不持类锁等待复制线程（" + elapsedMs + "ms < 1500ms）", elapsedMs < 1500L);
            ok("shutdown 后复制线程完成 releasePending 且无异常",
                    workerDone.await(1, java.util.concurrent.TimeUnit.SECONDS) && workerErr.get() == null);
            ok("shutdown 后待建房间清零", RoomManager.pendingCount() == 0);
        } catch (Throwable t) {
            ok("shutdown 死锁回归测试执行异常：" + t, false);
        }
    }

    private static boolean approx(double actual, double expected) {
        return Math.abs(actual - expected) < 1e-6;
    }

    // ---------- 断言 ----------

    private static void ok(String what, boolean condition) {
        if (condition) {
            passed++;
            System.out.println("  ✔ " + what);
        } else {
            failures.add(what);
            System.out.println("  ✘ " + what);
        }
    }

    private static void bad(String what, boolean conditionThatMustBeFalse) {
        ok(what + "（应当不允许）", !conditionThatMustBeFalse);
    }
}
