package com.luckybedwars;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.Container;
import org.bukkit.block.data.BlockData;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Base64;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * 一块手动地图场地的方块的“开局前基线”快照。
 * <p>
 * 只记录非空气方块（空气由 {@link #restore(World)} 先整块清空补齐），以及容器里的物品。
 * 开局和结束时都把选区还原成这份基线，因此玩家在局内拆的床、放的方块、翻过的箱子都会复原。
 * <p>
 * 文件格式（UTF-8 文本）：
 * <pre>
 * # LuckyBedWars snapshot v1
 * # arena=场名 world=世界名 min=x,y,z max=x,y,z
 * x,y,z;blockdata
 * C x,y,z;槽位:Base64物品,槽位:Base64物品
 * </pre>
 * 物品用 {@link ItemStack#serializeAsBytes()} 序列化，避免依赖 NBT 字符串格式。
 */
final class LuckyBedWarsSnapshot {

    private static final int FORMAT_VERSION = 1;

    /** 常见带物品栏的方块；仅这些方块会额外读取/还原容器内容。 */
    private static final Set<Material> CONTAINERS = EnumSet.noneOf(Material.class);

    static {
        for (Material material : Material.values()) {
            String name = material.name();
            if (name.endsWith("SHULKER_BOX")) {
                CONTAINERS.add(material);
            }
        }
        CONTAINERS.add(Material.CHEST);
        CONTAINERS.add(Material.TRAPPED_CHEST);
        CONTAINERS.add(Material.BARREL);
        // 末影箱的内容是“每个玩家各一份”，由 Manager 的末影箱单局备份处理；
        // 方块本身只按 BlockData 还原，绝不能把某个玩家的末影箱内容写回世界方块。
        CONTAINERS.add(Material.HOPPER);
        CONTAINERS.add(Material.DROPPER);
        CONTAINERS.add(Material.DISPENSER);
        CONTAINERS.add(Material.FURNACE);
        CONTAINERS.add(Material.BLAST_FURNACE);
        CONTAINERS.add(Material.SMOKER);
        CONTAINERS.add(Material.BREWING_STAND);
        CONTAINERS.add(Material.DECORATED_POT);
        CONTAINERS.add(Material.CHISELED_BOOKSHELF);
        CONTAINERS.add(Material.CRAFTER);
        CONTAINERS.add(Material.JUKEBOX);
        CONTAINERS.add(Material.LECTERN);
    }

    private final String arenaName;
    private final String worldName;
    private final int minX;
    private final int minY;
    private final int minZ;
    private final int maxX;
    private final int maxY;
    private final int maxZ;

    private final Map<BlockPos, BlockData> blocks = new HashMap<>();
    /** 容器方块坐标 → 完整物品栏（空槽为 null）。 */
    private final Map<BlockPos, ItemStack[]> containers = new HashMap<>();

    private LuckyBedWarsSnapshot(String arenaName, String worldName,
                                 int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        this.arenaName = arenaName;
        this.worldName = worldName;
        this.minX = minX;
        this.minY = minY;
        this.minZ = minZ;
        this.maxX = maxX;
        this.maxY = maxY;
        this.maxZ = maxZ;
    }

    // ---------------------------------------------------------------- 文件

    static File fileFor(File dataFolder, String arenaName) {
        return new File(dataFolder, "arena-" + safeFileName(arenaName) + ".snap");
    }

    private static String safeFileName(String name) {
        return name.replaceAll("[\\\\/:*?\"<>|]", "_");
    }

    // ---------------------------------------------------------------- 采集

    /**
     * 扫描场地选区并生成快照。
     *
     * @param maxBlocks 选区体积上限（≤0 表示不限制）
     */
    static LuckyBedWarsSnapshot capture(LuckyBedWarsArena arena, int maxBlocks) throws IOException {
        if (arena == null || !arena.hasRegion()) {
            throw new IOException("场地没有划选区");
        }
        World world = arena.world();
        if (world == null) {
            throw new IOException("场地世界未加载");
        }
        long volume = arena.regionVolume();
        if (maxBlocks > 0 && volume > maxBlocks) {
            throw new IOException("选区体积 " + volume + " 超过 max-snapshot-blocks=" + maxBlocks);
        }

        LuckyBedWarsSnapshot snapshot = new LuckyBedWarsSnapshot(arena.getName(), world.getName(),
                arena.regionMinX(), arena.regionMinY(), arena.regionMinZ(),
                arena.regionMaxX(), arena.regionMaxY(), arena.regionMaxZ());
        for (int x = snapshot.minX; x <= snapshot.maxX; x++) {
            for (int z = snapshot.minZ; z <= snapshot.maxZ; z++) {
                for (int y = snapshot.minY; y <= snapshot.maxY; y++) {
                    Block block = world.getBlockAt(x, y, z);
                    if (block.getType().isAir()) {
                        continue;
                    }
                    BlockPos pos = new BlockPos(x, y, z);
                    snapshot.blocks.put(pos, block.getBlockData().clone());
                    if (CONTAINERS.contains(block.getType())) {
                        ItemStack[] contents = readContainer(block);
                        if (hasItems(contents)) {
                            snapshot.containers.put(pos, contents);
                        }
                    }
                }
            }
        }
        return snapshot;
    }

    private static ItemStack[] readContainer(Block block) {
        BlockState state = block.getState(false);
        if (!(state instanceof Container container)) {
            return new ItemStack[0];
        }
        ItemStack[] source = container.getSnapshotInventory().getContents();
        ItemStack[] copy = new ItemStack[source.length];
        for (int i = 0; i < source.length; i++) {
            ItemStack item = source[i];
            if (item != null && !item.getType().isAir()) {
                copy[i] = item.clone();
            }
        }
        return copy;
    }

    private static boolean hasItems(ItemStack[] contents) {
        for (ItemStack item : contents) {
            if (item != null && !item.getType().isAir()) {
                return true;
            }
        }
        return false;
    }

    // ---------------------------------------------------------------- 存/读

    void save(File file) throws IOException {
        File parent = file.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IOException("无法创建目录 " + parent.getAbsolutePath());
        }
        try (BufferedWriter writer = Files.newBufferedWriter(file.toPath(), StandardCharsets.UTF_8)) {
            writer.write("# LuckyBedWars snapshot v" + FORMAT_VERSION);
            writer.newLine();
            writer.write("# arena=" + arenaName + " world=" + worldName
                    + " min=" + minX + "," + minY + "," + minZ
                    + " max=" + maxX + "," + maxY + "," + maxZ);
            writer.newLine();
            for (Map.Entry<BlockPos, BlockData> entry : blocks.entrySet()) {
                BlockPos pos = entry.getKey();
                writer.write(pos.x() + "," + pos.y() + "," + pos.z() + ";" + entry.getValue().getAsString());
                writer.newLine();
            }
            for (Map.Entry<BlockPos, ItemStack[]> entry : containers.entrySet()) {
                BlockPos pos = entry.getKey();
                writer.write("C " + pos.x() + "," + pos.y() + "," + pos.z() + ";");
                boolean first = true;
                for (int slot = 0; slot < entry.getValue().length; slot++) {
                    ItemStack item = entry.getValue()[slot];
                    if (item == null || item.getType().isAir()) {
                        continue;
                    }
                    if (!first) {
                        writer.write(',');
                    }
                    first = false;
                    writer.write(slot + ":" + Base64.getEncoder().encodeToString(item.serializeAsBytes()));
                }
                writer.newLine();
            }
        }
    }

    static LuckyBedWarsSnapshot load(File file, LuckyBedWarsArena arena, String sourceWorld) throws IOException {
        if (!file.isFile()) {
            throw new IOException("快照文件不存在：" + file.getName());
        }
        String headerArena = null;
        String headerWorld = null;
        int hMinX = 0;
        int hMinY = 0;
        int hMinZ = 0;
        int hMaxX = 0;
        int hMaxY = 0;
        int hMaxZ = 0;

        LuckyBedWarsSnapshot snapshot = null;
        try (BufferedReader reader = Files.newBufferedReader(file.toPath(), StandardCharsets.UTF_8)) {
            String line;
            int lineNo = 0;
            while ((line = reader.readLine()) != null) {
                lineNo++;
                if (line.isBlank()) {
                    continue;
                }
                if (line.startsWith("#")) {
                    String body = line.substring(1).trim();
                    if (body.startsWith("arena=")) {
                        for (String token : body.split("\\s+")) {
                            int eq = token.indexOf('=');
                            if (eq <= 0) {
                                continue;
                            }
                            String key = token.substring(0, eq);
                            String value = token.substring(eq + 1);
                            switch (key) {
                                case "arena" -> headerArena = value;
                                case "world" -> headerWorld = value;
                                case "min" -> {
                                    String[] parts = value.split(",");
                                    if (parts.length == 3) {
                                        hMinX = Integer.parseInt(parts[0]);
                                        hMinY = Integer.parseInt(parts[1]);
                                        hMinZ = Integer.parseInt(parts[2]);
                                    }
                                }
                                case "max" -> {
                                    String[] parts = value.split(",");
                                    if (parts.length == 3) {
                                        hMaxX = Integer.parseInt(parts[0]);
                                        hMaxY = Integer.parseInt(parts[1]);
                                        hMaxZ = Integer.parseInt(parts[2]);
                                    }
                                }
                                default -> {
                                }
                            }
                        }
                    }
                    continue;
                }
                if (snapshot == null) {
                    if (headerArena == null || headerWorld == null) {
                        throw new IOException("快照缺少文件头");
                    }
                    if (arena != null && !arena.getName().equals(headerArena)) {
                        throw new IOException("快照属于场地 " + headerArena + "，不是 " + arena.getName());
                    }
                    snapshot = new LuckyBedWarsSnapshot(headerArena, headerWorld,
                            hMinX, hMinY, hMinZ, hMaxX, hMaxY, hMaxZ);
                }
                if (line.startsWith("C ")) {
                    readContainerLine(snapshot, line.substring(2), lineNo);
                } else {
                    readBlockLine(snapshot, line, lineNo);
                }
            }
        }
        if (snapshot == null) {
            throw new IOException("快照是空的");
        }
        if (sourceWorld != null && !sourceWorld.equals(snapshot.worldName)) {
            throw new IOException("快照世界 " + snapshot.worldName + " 与场地世界 "
                    + sourceWorld + " 不一致");
        }
        if (arena != null && arena.hasRegion()) {
            // 选区改过但没重新 /lbw save：旧快照的范围对不上，必须拒绝，否则会还原到错误区域。
            if (snapshot.minX != arena.regionMinX() || snapshot.minY != arena.regionMinY()
                    || snapshot.minZ != arena.regionMinZ() || snapshot.maxX != arena.regionMaxX()
                    || snapshot.maxY != arena.regionMaxY() || snapshot.maxZ != arena.regionMaxZ()) {
                throw new IOException("选区已改变（快照 " + snapshot.boundsText()
                        + "，当前 " + arena.regionMinX() + "," + arena.regionMinY() + ","
                        + arena.regionMinZ() + " ~ " + arena.regionMaxX() + ","
                        + arena.regionMaxY() + "," + arena.regionMaxZ()
                        + "），请重新 /lbw save");
            }
        }
        return snapshot;
    }

    private static void readBlockLine(LuckyBedWarsSnapshot snapshot, String line, int lineNo) throws IOException {
        int split = line.indexOf(';');
        if (split <= 0) {
            throw new IOException("第 " + lineNo + " 行格式错误（缺少分号）");
        }
        int[] xyz = parseXyz(line.substring(0, split), lineNo);
        try {
            snapshot.blocks.put(new BlockPos(xyz[0], xyz[1], xyz[2]),
                    Bukkit.createBlockData(line.substring(split + 1)));
        } catch (IllegalArgumentException ex) {
            throw new IOException("第 " + lineNo + " 行方块数据无法解析：" + ex.getMessage(), ex);
        }
    }

    private static void readContainerLine(LuckyBedWarsSnapshot snapshot, String line, int lineNo) throws IOException {
        int split = line.indexOf(';');
        if (split <= 0) {
            throw new IOException("第 " + lineNo + " 行容器格式错误（缺少分号）");
        }
        int[] xyz = parseXyz(line.substring(0, split), lineNo);
        ItemStack[] contents = new ItemStack[54];
        String payload = line.substring(split + 1);
        if (!payload.isBlank()) {
            for (String part : payload.split(",")) {
                int colon = part.indexOf(':');
                if (colon <= 0) {
                    throw new IOException("第 " + lineNo + " 行容器槽位格式错误");
                }
                int slot = Integer.parseInt(part.substring(0, colon));
                byte[] bytes = Base64.getDecoder().decode(part.substring(colon + 1));
                ItemStack item = ItemStack.deserializeBytes(bytes);
                if (slot < 0 || slot >= contents.length) {
                    throw new IOException("第 " + lineNo + " 行容器槽位越界：" + slot);
                }
                contents[slot] = item;
            }
        }
        snapshot.containers.put(new BlockPos(xyz[0], xyz[1], xyz[2]), contents);
    }

    private static int[] parseXyz(String text, int lineNo) throws IOException {
        String[] parts = text.split(",");
        if (parts.length != 3) {
            throw new IOException("第 " + lineNo + " 行坐标格式错误");
        }
        try {
            return new int[]{Integer.parseInt(parts[0]), Integer.parseInt(parts[1]), Integer.parseInt(parts[2])};
        } catch (NumberFormatException ex) {
            throw new IOException("第 " + lineNo + " 行坐标不是整数", ex);
        }
    }

    // ---------------------------------------------------------------- 还原

    /** 应用基线方块与容器内容，保留已经匹配的方块。 */
    void restore(World world) {
        if (world == null) {
            return;
        }
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                for (int y = minY; y <= maxY; y++) {
                    Block block = world.getBlockAt(x, y, z);
                    if (!block.getType().isAir() && !blocks.containsKey(new BlockPos(x, y, z))) {
                        block.setType(Material.AIR, false);
                    }
                }
            }
        }
        for (Map.Entry<BlockPos, BlockData> entry : blocks.entrySet()) {
            BlockPos pos = entry.getKey();
            Block block = world.getBlockAt(pos.x(), pos.y(), pos.z());
            if (!block.getBlockData().equals(entry.getValue())) {
                block.setBlockData(entry.getValue(), false);
            }
        }
        for (Map.Entry<BlockPos, ItemStack[]> entry : containers.entrySet()) {
            BlockPos pos = entry.getKey();
            Block block = world.getBlockAt(pos.x(), pos.y(), pos.z());
            if (!(block.getState(false) instanceof Container container)) {
                continue;
            }
            Inventory inventory = container.getSnapshotInventory();
            inventory.clear();
            ItemStack[] contents = entry.getValue();
            for (int slot = 0; slot < contents.length && slot < inventory.getSize(); slot++) {
                if (contents[slot] != null && !contents[slot].getType().isAir()) {
                    inventory.setItem(slot, contents[slot].clone());
                }
            }
            container.update(true, false);
        }
    }

    int blockCount() {
        return blocks.size();
    }

    int containerCount() {
        return containers.size();
    }

    String boundsText() {
        return minX + "," + minY + "," + minZ + " ~ " + maxX + "," + maxY + "," + maxZ;
    }
}
