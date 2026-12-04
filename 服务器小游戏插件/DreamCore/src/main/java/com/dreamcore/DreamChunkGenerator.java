package com.dreamcore;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Biome;
import org.bukkit.generator.ChunkGenerator;

import java.util.Random;

/**
 * Dreamcore chunk generator: pale tiled ground, liminal rooms/corridors,
 * empty pools, floating islands and oversized childhood props.
 */
public final class DreamChunkGenerator extends ChunkGenerator {

    public static final int CELL = 64;
    public static final int GROUND_Y = 64;
    public static final int MIN_Y = -64;
    public static final int MAX_Y = 319;

    private final long seed;
    private final int halfChunks;

    public DreamChunkGenerator(long seed, int halfChunks) {
        this.seed = seed;
        this.halfChunks = halfChunks;
    }

    public long seed() {
        return seed;
    }

    public int halfChunks() {
        return halfChunks;
    }

    // ---------------------------------------------------------------- random

    private static long mix(long z) {
        z = (z ^ (z >>> 33)) * 0xff51afd7ed558ccdL;
        z = (z ^ (z >>> 33)) * 0xc4ceb9fe1a85ec53L;
        return z ^ (z >>> 33);
    }

    private long hash(int a, int b, long salt) {
        return mix(a * 0x9E3779B97F4A7C15L + mix(b * 0xC2B2AE3D27D4EB4FL + salt + seed));
    }

    private static double unit(long h) {
        return ((h >>> 11) & 0x1FFFFFFFFFFFFFL) / (double) 0x1FFFFFFFFFFFFFL;
    }

    private Random rng(long h) {
        return new Random(h ^ seed);
    }

    private double vnoise(double x, double z, long salt) {
        int xi = (int) Math.floor(x);
        int zi = (int) Math.floor(z);
        double fx = x - xi;
        double fz = z - zi;
        fx = fx * fx * (3.0 - 2.0 * fx);
        fz = fz * fz * (3.0 - 2.0 * fz);
        double a = unit(hash(xi, zi, salt));
        double b = unit(hash(xi + 1, zi, salt));
        double c = unit(hash(xi, zi + 1, salt));
        double d = unit(hash(xi + 1, zi + 1, salt));
        return (a * (1.0 - fx) + b * fx) * (1.0 - fz) + (c * (1.0 - fx) + d * fx) * fz;
    }

    private double fbm(int x, int z, double scale, long salt) {
        return vnoise(x * scale, z * scale, salt) * 0.68
                + vnoise(x * scale * 2.7, z * scale * 2.7, salt + 17) * 0.32;
    }

    // ----------------------------------------------------------------- cells

    public enum CellType {PLAZA, POOL, INTERIOR, CLOUD}

    public static final class Cell {
        private final int cx;
        private final int cz;
        private final CellType type;
        private final long hash;

        private Cell(int cx, int cz, CellType type, long hash) {
            this.cx = cx;
            this.cz = cz;
            this.type = type;
            this.hash = hash;
        }

        public int cx() { return cx; }
        public int cz() { return cz; }
        public CellType type() { return type; }
        public long hash() { return hash; }
    }

    public static int cellIndexOf(int worldCoord) {
        return Math.floorDiv(worldCoord + CELL / 2, CELL);
    }

    public Cell cell(int cx, int cz) {
        long h = hash(cx, cz, 0x51ED270BL);
        CellType type;
        if (cx == 0 && cz == 0) {
            type = CellType.PLAZA;
        } else {
            long roll = (h >>> 20) % 100L;
            if (roll < 32) {
                type = CellType.PLAZA;
            } else if (roll < 52) {
                type = CellType.POOL;
            } else if (roll < 82) {
                type = CellType.INTERIOR;
            } else {
                type = CellType.CLOUD;
            }
        }
        return new Cell(cx, cz, type, h);
    }

    public Cell cellAt(int wx, int wz) {
        return cell(cellIndexOf(wx), cellIndexOf(wz));
    }

    private static boolean isCorridor(Cell c) {
        return c.type() == CellType.INTERIOR && ((c.hash() >>> 9) & 1L) == 1L;
    }

    private static int corridorAxis(Cell c) {
        return (int) ((c.hash() >>> 11) & 1L);
    }

    private static boolean hasCeiling(Cell c) {
        return ((c.hash() >>> 13) & 3L) != 0L;
    }

    private static int cellMin(int center) {
        return center - CELL / 2;
    }

    // ------------------------------------------------------------- materials

    private static final Material[] SURFACE = {
            Material.SMOOTH_QUARTZ,
            Material.WHITE_CONCRETE,
            Material.SAND,
            Material.LIGHT_GRAY_CONCRETE,
            Material.SMOOTH_SANDSTONE,
            Material.WHITE_TERRACOTTA,
            Material.PINK_CONCRETE,
            Material.LIGHT_BLUE_CONCRETE
    };

    private Material surfaceMat(int wx, int wz) {
        if (((wx & 15) == 0) || ((wz & 15) == 0)) {
            return Material.LIGHT_GRAY_CONCRETE;
        }
        double n = fbm(wx, wz, 0.011, 101L);
        int i = (int) (n * SURFACE.length);
        if (i < 0) i = 0;
        if (i >= SURFACE.length) i = SURFACE.length - 1;
        return SURFACE[i];
    }

    private Material poolFloorMat(int wx, int wz) {
        if (((wx & 7) == 0) || ((wz & 7) == 0)) {
            return Material.BLUE_CONCRETE;
        }
        boolean check = (((wx >> 2) + (wz >> 2)) & 1) == 0;
        return check ? Material.WHITE_CONCRETE : Material.LIGHT_BLUE_CONCRETE;
    }

    private Material roomFloorMat(Cell c, int wx, int wz) {
        if (((wx & 7) == 0) || ((wz & 7) == 0)) {
            return Material.WHITE_CARPET;
        }
        boolean band = (((wx >> 4) + (wz >> 4)) & 1) == 0;
        return band ? Material.RED_CARPET : Material.LIGHT_GRAY_CARPET;
    }

    // -------------------------------------------------------------- chunk gen

    @Override
    public ChunkData generateChunkData(World world, Random random, int chunkX, int chunkZ, BiomeGrid biomeGrid) {
        ChunkData data = createChunkData(world);
        for (int x = 0; x < 16; x += 4) {
            for (int z = 0; z < 16; z += 4) {
                for (int y = MIN_Y; y < MAX_Y; y += 4) {
                    biomeGrid.setBiome(x, y, z, Biome.CHERRY_GROVE);
                }
            }
        }

        Writer w = new Writer(data, chunkX, chunkZ);
        int baseX = chunkX * 16;
        int baseZ = chunkZ * 16;

        for (int lx = 0; lx < 16; lx++) {
            for (int lz = 0; lz < 16; lz++) {
                int wx = baseX + lx;
                int wz = baseZ + lz;
                Cell c = cellAt(wx, wz);
                switch (c.type()) {
                    case CLOUD -> {
                        // void: stepping stones and islands are written below
                    }
                    case POOL -> poolColumn(w, lx, lz, c, wx, wz);
                    case INTERIOR -> interiorColumn(w, lx, lz, c, wx, wz);
                    case PLAZA -> plainColumn(w, lx, lz, surfaceMat(wx, wz));
                }
            }
        }

        int gx0 = cellIndexOf(baseX - 24);
        int gx1 = cellIndexOf(baseX + 15 + 24);
        int gz0 = cellIndexOf(baseZ - 24);
        int gz1 = cellIndexOf(baseZ + 15 + 24);
        for (int gx = gx0; gx <= gx1; gx++) {
            for (int gz = gz0; gz <= gz1; gz++) {
                Cell c = cell(gx, gz);
                switch (c.type()) {
                    case PLAZA -> plaza(c, w);
                    case POOL -> pool(c, w);
                    case INTERIOR -> {
                        if (isCorridor(c)) {
                            corridor(c, w);
                        } else {
                            room(c, w);
                        }
                    }
                    case CLOUD -> cloud(c, w);
                }
            }
        }

        for (int lx = 0; lx < 16; lx++) {
            for (int lz = 0; lz < 16; lz++) {
                rimCloud(w, baseX + lx, baseZ + lz);
            }
        }

        spawnLandmark(w);
        return data;
    }

    // ------------------------------------------------------------ base layers

    private void plainColumn(Writer w, int lx, int lz, Material top) {
        w.local(lx, GROUND_Y, lz, top);
        w.local(lx, GROUND_Y - 1, lz, Material.SMOOTH_SANDSTONE);
        w.local(lx, GROUND_Y - 2, lz, Material.SMOOTH_SANDSTONE);
        w.local(lx, GROUND_Y - 3, lz, Material.LIGHT_GRAY_CONCRETE);
    }

    private void poolColumn(Writer w, int lx, int lz, Cell c, int wx, int wz) {
        int midX = c.cx() * CELL;
        int midZ = c.cz() * CELL;
        int dx = wx - midX;
        int dz = wz - midZ;
        boolean inBasin = Math.abs(dx) <= 16 && Math.abs(dz) <= 10;
        if (!inBasin) {
            plainColumn(w, lx, lz, poolFloorMat(wx, wz));
            return;
        }
        boolean rimX = Math.abs(dx) == 16;
        boolean rimZ = Math.abs(dz) == 10;
        if (rimX || rimZ) {
            for (int y = 61; y <= 63; y++) {
                Material m = (((wx + wz + y) & 1) == 0)
                        ? Material.LIGHT_BLUE_CONCRETE : Material.WHITE_CONCRETE;
                w.local(lx, y, lz, m);
            }
            w.local(lx, GROUND_Y, lz, Material.SMOOTH_QUARTZ);
            return;
        }
        boolean filled = ((c.hash() >>> 15) & 1L) == 0L;
        w.local(lx, 61, lz, (((wx + wz) & 1) == 0)
                ? Material.LIGHT_BLUE_CONCRETE : Material.WHITE_CONCRETE);
        w.local(lx, 62, lz, filled ? Material.WATER : Material.AIR);
        w.local(lx, 63, lz, filled ? Material.WATER : Material.AIR);
        w.local(lx, GROUND_Y, lz, Material.AIR);
        if (Math.abs(dx) == 5) {
            w.local(lx, 61, lz, Material.BLUE_CONCRETE);
        }
    }

    private void interiorColumn(Writer w, int lx, int lz, Cell c, int wx, int wz) {
        int midX = c.cx() * CELL;
        int midZ = c.cz() * CELL;
        int dx = wx - midX;
        int dz = wz - midZ;
        boolean corridor = isCorridor(c);

        if (corridor) {
            int axis = corridorAxis(c);
            int across = axis == 0 ? Math.abs(dz) : Math.abs(dx);
            if (across <= 3) {
                w.local(lx, GROUND_Y, lz, across <= 1 ? Material.RED_CARPET : Material.LIGHT_GRAY_CARPET);
                w.local(lx, GROUND_Y - 1, lz, Material.SMOOTH_SANDSTONE);
                w.local(lx, GROUND_Y - 2, lz, Material.SMOOTH_SANDSTONE);
                w.local(lx, GROUND_Y - 3, lz, Material.LIGHT_GRAY_CONCRETE);
            } else {
                plainColumn(w, lx, lz, surfaceMat(wx, wz));
            }
            if (across <= 5 && hasCeiling(c)) {
                w.local(lx, 71, lz, Material.SMOOTH_SANDSTONE);
            }
            if (across == 0 && (((axis == 0 ? dx : dz) & 7) == 0)) {
                w.local(lx, 70, lz, Material.SEA_LANTERN);
            }
            return;
        }

        w.local(lx, GROUND_Y, lz, roomFloorMat(c, wx, wz));
        w.local(lx, GROUND_Y - 1, lz, Material.SMOOTH_SANDSTONE);
        w.local(lx, GROUND_Y - 2, lz, Material.SMOOTH_SANDSTONE);
        w.local(lx, GROUND_Y - 3, lz, Material.LIGHT_GRAY_CONCRETE);
        if (hasCeiling(c)) {
            Material roof = (((wx & 7) == 4) && ((wz & 7) == 4))
                    ? Material.SEA_LANTERN : Material.SMOOTH_SANDSTONE;
            w.local(lx, 72, lz, roof);
        }
    }

    // --------------------------------------------------------------- interiors

    private void room(Cell c, Writer w) {
        int midX = c.cx() * CELL;
        int midZ = c.cz() * CELL;
        int minX = cellMin(midX);
        int maxX = minX + CELL - 1;
        int minZ = cellMin(midZ);
        int maxZ = minZ + CELL - 1;
        boolean ceiling = hasCeiling(c);

        if (cell(c.cx() - 1, c.cz()).type() != CellType.INTERIOR) {
            wallAlongZ(w, minX, minX + 1, minZ, maxZ, midZ, ceiling);
        }
        if (cell(c.cx() + 1, c.cz()).type() != CellType.INTERIOR) {
            wallAlongZ(w, maxX - 1, maxX, minZ, maxZ, midZ, ceiling);
        }
        if (cell(c.cx(), c.cz() - 1).type() != CellType.INTERIOR) {
            wallAlongX(w, minZ, minZ + 1, minX, maxX, midX, ceiling);
        }
        if (cell(c.cx(), c.cz() + 1).type() != CellType.INTERIOR) {
            wallAlongX(w, maxZ - 1, maxZ, minX, maxX, midX, ceiling);
        }

        for (int sx = -1; sx <= 1; sx += 2) {
            for (int sz = -1; sz <= 1; sz += 2) {
                int x = midX + sx * 16;
                int z = midZ + sz * 16;
                w.box(x, GROUND_Y + 1, z, x, 70, z, Material.SMOOTH_QUARTZ);
                w.box(x, 70, z, x, 70, z, Material.SEA_LANTERN);
            }
        }
        w.put(midX, 70, midZ, Material.END_ROD);

        Random r = rng(c.hash() ^ 0x7AB1L);
        int fx = midX + (r.nextBoolean() ? 1 : -1) * (8 + r.nextInt(10));
        int fz = midZ + (r.nextBoolean() ? 1 : -1) * (8 + r.nextInt(10));
        tableSet(w, fx, GROUND_Y + 1, fz);
        if (r.nextInt(3) == 0) {
            vendingMachine(w, midX + 18, GROUND_Y + 1, midZ + 18);
        }
        if (r.nextInt(4) == 0) {
            flowerPot(w, midX - 18, GROUND_Y + 1, midZ - 18);
        }
    }

    private void wallAlongZ(Writer w, int x0, int x1, int zMin, int zMax, int doorZ, boolean ceiling) {
        w.box(x0, 65, zMin, x1, 70, doorZ - 5, Material.SMOOTH_SANDSTONE);
        w.box(x0, 65, doorZ + 5, x1, 70, zMax, Material.SMOOTH_SANDSTONE);
        w.box(x0, 65, zMin, x1, 66, doorZ - 5, Material.LIGHT_GRAY_TERRACOTTA);
        w.box(x0, 65, doorZ + 5, x1, 66, zMax, Material.LIGHT_GRAY_TERRACOTTA);
        w.box(x0, 65, doorZ - 5, x1, 70, doorZ - 5, Material.DARK_OAK_PLANKS);
        w.box(x0, 65, doorZ + 5, x1, 70, doorZ + 5, Material.DARK_OAK_PLANKS);
        w.box(x0, 70, doorZ - 4, x1, 70, doorZ + 4, Material.DARK_OAK_PLANKS);
        if (ceiling) {
            w.box(x0, 71, zMin, x1, 71, zMax, Material.WHITE_CONCRETE);
        }
    }

    private void wallAlongX(Writer w, int z0, int z1, int xMin, int xMax, int doorX, boolean ceiling) {
        w.box(xMin, 65, z0, doorX - 5, 70, z1, Material.SMOOTH_SANDSTONE);
        w.box(doorX + 5, 65, z0, xMax, 70, z1, Material.SMOOTH_SANDSTONE);
        w.box(xMin, 65, z0, doorX - 5, 66, z1, Material.LIGHT_GRAY_TERRACOTTA);
        w.box(doorX + 5, 65, z0, xMax, 66, z1, Material.LIGHT_GRAY_TERRACOTTA);
        w.box(doorX - 5, 65, z0, doorX - 5, 70, z1, Material.DARK_OAK_PLANKS);
        w.box(doorX + 5, 65, z0, doorX + 5, 70, z1, Material.DARK_OAK_PLANKS);
        w.box(doorX - 4, 70, z0, doorX + 4, 70, z1, Material.DARK_OAK_PLANKS);
        if (ceiling) {
            w.box(xMin, 71, z0, xMax, 71, z1, Material.WHITE_CONCRETE);
        }
    }

    private void corridor(Cell c, Writer w) {
        int midX = c.cx() * CELL;
        int midZ = c.cz() * CELL;
        int minX = cellMin(midX);
        int maxX = minX + CELL - 1;
        int minZ = cellMin(midZ);
        int maxZ = minZ + CELL - 1;
        boolean ceiling = hasCeiling(c);
        int axis = corridorAxis(c);

        if (axis == 0) {
            w.box(minX, 65, midZ - 5, maxX, 70, midZ - 4, Material.SMOOTH_SANDSTONE);
            w.box(minX, 65, midZ + 4, maxX, 70, midZ + 5, Material.SMOOTH_SANDSTONE);
            w.box(minX, 65, midZ - 5, maxX, 66, midZ - 4, Material.LIGHT_GRAY_TERRACOTTA);
            w.box(minX, 65, midZ + 4, maxX, 66, midZ + 5, Material.LIGHT_GRAY_TERRACOTTA);
            for (int x : new int[]{minX, maxX}) {
                w.box(x, 65, midZ - 5, x, 70, midZ - 5, Material.DARK_OAK_PLANKS);
                w.box(x, 65, midZ + 5, x, 70, midZ + 5, Material.DARK_OAK_PLANKS);
                w.box(x, 70, midZ - 5, x, 70, midZ + 5, Material.DARK_OAK_PLANKS);
            }
            if (ceiling) {
                w.box(minX, 71, midZ - 5, maxX, 71, midZ + 5, Material.SMOOTH_SANDSTONE);
            }
            if (((c.hash() >>> 17) & 3L) == 0L) {
                int x = ((c.hash() >>> 19) & 1L) == 0L ? minX : maxX;
                w.box(x, 65, midZ - 4, x, 69, midZ + 4, Material.DARK_OAK_PLANKS);
                w.box(x, 66, midZ - 1, x, 67, midZ + 1, Material.SEA_LANTERN);
            }
        } else {
            w.box(midX - 5, 65, minZ, midX - 4, 70, maxZ, Material.SMOOTH_SANDSTONE);
            w.box(midX + 4, 65, minZ, midX + 5, 70, maxZ, Material.SMOOTH_SANDSTONE);
            w.box(midX - 5, 65, minZ, midX - 4, 66, maxZ, Material.LIGHT_GRAY_TERRACOTTA);
            w.box(midX + 4, 65, minZ, midX + 5, 66, maxZ, Material.LIGHT_GRAY_TERRACOTTA);
            for (int z : new int[]{minZ, maxZ}) {
                w.box(midX - 5, 65, z, midX - 5, 70, z, Material.DARK_OAK_PLANKS);
                w.box(midX + 5, 65, z, midX + 5, 70, z, Material.DARK_OAK_PLANKS);
                w.box(midX - 5, 70, z, midX + 5, 70, z, Material.DARK_OAK_PLANKS);
            }
            if (ceiling) {
                w.box(midX - 5, 71, minZ, midX + 5, 71, maxZ, Material.SMOOTH_SANDSTONE);
            }
            if (((c.hash() >>> 17) & 3L) == 0L) {
                int z = ((c.hash() >>> 19) & 1L) == 0L ? minZ : maxZ;
                w.box(midX - 4, 65, z, midX + 4, 69, z, Material.DARK_OAK_PLANKS);
                w.box(midX - 1, 66, z, midX + 1, 67, z, Material.SEA_LANTERN);
            }
        }
    }

    private void tableSet(Writer w, int x, int y, int z) {
        w.put(x, y, z, Material.OAK_FENCE);
        w.put(x, y + 1, z, Material.SMOOTH_STONE_SLAB);
        w.put(x + 2, y, z, Material.SMOOTH_QUARTZ_STAIRS);
        w.put(x - 2, y, z, Material.SMOOTH_QUARTZ_STAIRS);
        w.put(x, y, z + 2, Material.SMOOTH_QUARTZ_STAIRS);
        w.put(x, y, z - 2, Material.SMOOTH_QUARTZ_STAIRS);
        w.put(x + 1, y + 1, z, Material.PINK_PETALS);
    }

    private void vendingMachine(Writer w, int x, int y, int z) {
        w.box(x, y, z, x + 1, y + 3, z, Material.RED_CONCRETE);
        w.box(x, y + 1, z - 1, x + 1, y + 2, z - 1, Material.GLASS);
        w.box(x, y, z - 1, x + 1, y, z - 1, Material.BLACK_CONCRETE);
        w.box(x, y + 3, z - 1, x + 1, y + 3, z - 1, Material.SEA_LANTERN);
    }

    private void flowerPot(Writer w, int x, int y, int z) {
        w.put(x, y, z, Material.FLOWER_POT);
        w.put(x, y + 1, z, Material.AZALEA_LEAVES);
    }

    // ---------------------------------------------------------------- outdoor

    private void plaza(Cell c, Writer w) {
        int midX = c.cx() * CELL;
        int midZ = c.cz() * CELL;
        Random r = rng(c.hash() ^ 0xA11CEL);

        boolean giant = r.nextInt(100) < 45;
        if (giant) {
            giantProp(c, w);
        }

        int trees = 1 + r.nextInt(3);
        for (int i = 0; i < trees; i++) {
            int x = midX + r.nextInt(53) - 26;
            int z = midZ + r.nextInt(53) - 26;
            if (giant && Math.abs(x - midX) < 14 && Math.abs(z - midZ) < 14) {
                continue;
            }
            cherryTree(w, x, GROUND_Y + 1, z, r);
        }

        for (int sx = -1; sx <= 1; sx += 2) {
            for (int sz = -1; sz <= 1; sz += 2) {
                lamp(w, midX + sx * 22, GROUND_Y + 1, midZ + sz * 22);
            }
        }

        for (int i = 0; i < 5; i++) {
            int x = midX + r.nextInt(51) - 25;
            int z = midZ + r.nextInt(51) - 25;
            bench(w, x, GROUND_Y + 1, z);
        }

        for (int i = 0; i < 110; i++) {
            int x = midX + r.nextInt(61) - 30;
            int z = midZ + r.nextInt(61) - 30;
            Material below = w.get(x, GROUND_Y, z);
            if (below == Material.AIR || below == Material.WATER) {
                continue;
            }
            if (w.get(x, GROUND_Y + 1, z) != Material.AIR) {
                continue;
            }
            int k = r.nextInt(100);
            Material m;
            if (k < 55) {
                m = Material.PINK_PETALS;
            } else if (k < 85) {
                m = Material.SHORT_GRASS;
            } else if (k < 93) {
                m = Material.DANDELION;
            } else {
                m = Material.POPPY;
            }
            w.put(x, GROUND_Y + 1, z, m);
        }
    }

    private void lamp(Writer w, int x, int y, int z) {
        w.box(x, y, z, x, y + 4, z, Material.SMOOTH_QUARTZ);
        w.put(x, y + 5, z, Material.END_ROD);
        w.put(x, y + 4, z, Material.SEA_LANTERN);
    }

    private void bench(Writer w, int x, int y, int z) {
        w.put(x, y, z, Material.SMOOTH_STONE_SLAB);
        w.put(x + 1, y, z, Material.SMOOTH_STONE_SLAB);
        w.put(x - 1, y, z, Material.SMOOTH_STONE_SLAB);
    }

    private void cherryTree(Writer w, int x, int y, int z, Random r) {
        int height = 4 + r.nextInt(3);
        for (int i = 0; i < height; i++) {
            w.put(x, y + i, z, Material.CHERRY_LOG);
        }
        int top = y + height - 1;
        w.ellipsoid(x, top + 1, z, 3, 2, 3, Material.CHERRY_LEAVES);
        w.ellipsoid(x + (r.nextBoolean() ? 1 : -1), top, z, 2, 2, 2, Material.CHERRY_LEAVES);
        for (int i = 0; i < 3; i++) {
            int px = x + r.nextInt(5) - 2;
            int pz = z + r.nextInt(5) - 2;
            if (w.get(px, GROUND_Y, pz) != Material.AIR) {
                w.put(px, GROUND_Y + 1, pz, Material.PINK_PETALS);
            }
        }
    }

    private void giantProp(Cell c, Writer w) {
        Random r = rng(c.hash() ^ 0x9E3779B9L);
        int x = c.cx() * CELL;
        int z = c.cz() * CELL;
        switch (r.nextInt(6)) {
            case 0 -> giantChair(w, x, z);
            case 1 -> giantTeddy(w, x, z);
            case 2 -> giantTv(w, x, z);
            case 3 -> giantDoor(w, x, z);
            case 4 -> giantSwing(w, x, z);
            default -> giantMushroom(w, x, z);
        }
    }

    private void giantChair(Writer w, int x, int z) {
        int y = GROUND_Y + 1;
        for (int sx = -1; sx <= 1; sx += 2) {
            for (int sz = -1; sz <= 1; sz += 2) {
                w.box(x + sx * 4 - 1, y, z + sz * 4 - 1,
                        x + sx * 4 + 1, y + 4, z + sz * 4 + 1, Material.WHITE_CONCRETE);
            }
        }
        w.box(x - 5, y + 5, z - 5, x + 5, y + 5, z + 5, Material.WHITE_CONCRETE);
        w.box(x - 5, y + 6, z - 5, x + 5, y + 6, z + 5, Material.RED_WOOL);
        w.box(x - 5, y + 5, z - 5, x + 5, y + 14, z - 4, Material.WHITE_CONCRETE);
        w.box(x - 4, y + 6, z - 4, x + 4, y + 13, z - 4, Material.RED_WOOL);
        w.box(x - 5, y + 6, z - 5, x - 4, y + 9, z + 4, Material.WHITE_CONCRETE);
        w.box(x + 4, y + 6, z - 5, x + 5, y + 9, z + 4, Material.WHITE_CONCRETE);
    }

    private void giantTeddy(Writer w, int x, int z) {
        int y = GROUND_Y + 1;
        w.ellipsoid(x, y + 7, z, 5, 5, 4, Material.WHITE_WOOL);
        w.ellipsoid(x, y + 14, z + 1, 3, 3, 3, Material.LIGHT_GRAY_WOOL);
        w.ellipsoid(x - 3, y + 17, z + 1, 1, 1, 1, Material.LIGHT_GRAY_WOOL);
        w.ellipsoid(x + 3, y + 17, z + 1, 1, 1, 1, Material.LIGHT_GRAY_WOOL);
        w.ellipsoid(x - 6, y + 8, z, 2, 4, 2, Material.WHITE_WOOL);
        w.ellipsoid(x + 6, y + 8, z, 2, 4, 2, Material.WHITE_WOOL);
        w.ellipsoid(x - 3, y + 2, z + 3, 2, 2, 2, Material.WHITE_WOOL);
        w.ellipsoid(x + 3, y + 2, z + 3, 2, 2, 2, Material.WHITE_WOOL);
        w.put(x - 1, y + 15, z + 3, Material.BLACK_CONCRETE);
        w.put(x + 1, y + 15, z + 3, Material.BLACK_CONCRETE);
        w.put(x, y + 13, z + 4, Material.BLACK_CONCRETE);
        w.put(x, y + 11, z + 3, Material.PINK_CONCRETE);
    }

    private void giantTv(Writer w, int x, int z) {
        int y = GROUND_Y + 1;
        w.box(x - 6, y, z - 3, x + 6, y + 1, z + 3, Material.DARK_OAK_PLANKS);
        w.box(x - 5, y + 2, z - 2, x + 5, y + 9, z + 2, Material.BLACK_CONCRETE);
        for (int sx = -4; sx <= 4; sx++) {
            for (int sy = 0; sy <= 6; sy++) {
                long h = hash(x + sx, z + sy, 0x7E1E);
                Material m;
                int v = (int) ((h >>> 8) % 3);
                if (v == 0) {
                    m = Material.WHITE_CONCRETE;
                } else if (v == 1) {
                    m = Material.GRAY_CONCRETE;
                } else {
                    m = Material.BLACK_CONCRETE;
                }
                w.put(x + sx, y + 3 + sy, z + 3, m);
            }
        }
        w.put(x - 3, y + 11, z, Material.END_ROD);
        w.put(x + 3, y + 11, z, Material.END_ROD);
        w.put(x, y + 10, z + 3, Material.SEA_LANTERN);
    }

    private void giantDoor(Writer w, int x, int z) {
        int y = GROUND_Y + 1;
        w.box(x - 7, y, z - 2, x - 5, y + 13, z + 2, Material.SMOOTH_QUARTZ);
        w.box(x + 5, y, z - 2, x + 7, y + 13, z + 2, Material.SMOOTH_QUARTZ);
        w.box(x - 7, y + 12, z - 2, x + 7, y + 14, z + 2, Material.SMOOTH_QUARTZ);
        w.box(x - 4, y, z - 1, x + 4, y + 11, z - 1, Material.DARK_OAK_PLANKS);
        w.put(x + 3, y + 5, z - 2, Material.GOLD_BLOCK);
        w.box(x - 4, y, z - 2, x + 4, y, z - 2, Material.SEA_LANTERN);
        w.box(x - 1, y, z - 2, x + 1, y + 2, z - 2, Material.SEA_LANTERN);
    }

    private void giantSwing(Writer w, int x, int z) {
        int y = GROUND_Y + 1;
        w.box(x - 6, y, z - 1, x - 5, y + 13, z + 1, Material.SMOOTH_QUARTZ);
        w.box(x + 5, y, z - 1, x + 6, y + 13, z + 1, Material.SMOOTH_QUARTZ);
        w.box(x - 6, y + 13, z - 1, x + 6, y + 14, z + 1, Material.SMOOTH_QUARTZ);
        for (int s = -1; s <= 1; s += 2) {
            w.box(x + s * 3, y + 5, z, x + s * 3, y + 12, z, Material.OAK_FENCE);
        }
        w.box(x - 3, y + 4, z - 1, x + 3, y + 5, z + 1, Material.DARK_OAK_PLANKS);
        w.box(x - 2, y + 4, z + 2, x + 2, y + 4, z + 2, Material.PINK_CARPET);
    }

    private void giantMushroom(Writer w, int x, int z) {
        int y = GROUND_Y + 1;
        w.ellipsoid(x, y + 4, z, 3, 6, 3, Material.WHITE_CONCRETE);
        w.ellipsoid(x, y + 10, z, 8, 3, 8, Material.RED_CONCRETE);
        w.ellipsoid(x, y + 9, z, 7, 1, 7, Material.LIGHT_GRAY_CONCRETE);
        for (int i = 0; i < 10; i++) {
            long h = hash(x + i, z - i, 0x3A11A);
            int sx = (int) ((h >>> 8) % 11) - 5;
            int sz = (int) ((h >>> 16) % 11) - 5;
            int sy = y + 12 + (int) ((h >>> 24) % 2);
            w.put(x + sx, sy, z + sz, Material.WHITE_CONCRETE);
        }
    }

    // ------------------------------------------------------------------ pools

    private void pool(Cell c, Writer w) {
        int midX = c.cx() * CELL;
        int midZ = c.cz() * CELL;

        w.box(midX - 2, GROUND_Y + 4, midZ - 14, midX + 2, GROUND_Y + 4, midZ - 11,
                Material.SMOOTH_STONE_SLAB);
        for (int sx : new int[]{-2, 2}) {
            for (int sz : new int[]{-14, -11}) {
                w.box(midX + sx, GROUND_Y + 1, midZ + sz,
                        midX + sx, GROUND_Y + 3, midZ + sz, Material.SMOOTH_QUARTZ);
            }
        }
        for (int y = GROUND_Y - 3; y <= GROUND_Y - 1; y++) {
            w.put(midX, y, midZ + 9, Material.LADDER);
        }

        for (int i = 0; i < 3; i++) {
            int x = midX - 10 + i * 10;
            int z = midZ + 14;
            w.box(x, GROUND_Y + 1, z, x + 2, GROUND_Y + 1, z + 4, Material.WHITE_WOOL);
            w.box(x, GROUND_Y + 2, z, x, GROUND_Y + 2, z + 1, Material.PINK_WOOL);
        }

        w.box(midX + 14, GROUND_Y + 1, midZ + 18, midX + 14, GROUND_Y + 7, midZ + 18,
                Material.SMOOTH_QUARTZ);
        w.ellipsoid(midX + 14, GROUND_Y + 8, midZ + 18, 5, 1, 5, Material.PINK_CONCRETE);

        poolHouse(c, w);
    }

    private void poolHouse(Cell c, Writer w) {
        int ax = c.cx() * CELL - 27;
        int az = c.cz() * CELL - 27;
        int bx = ax + 12;
        int bz = az + 10;
        w.box(ax, GROUND_Y, az, bx, GROUND_Y, bz, Material.LIGHT_BLUE_GLAZED_TERRACOTTA);
        w.box(ax, GROUND_Y + 1, az, bx, 69, az, Material.WHITE_CONCRETE);
        w.box(ax, GROUND_Y + 1, bz, bx, 69, bz, Material.WHITE_CONCRETE);
        w.box(ax, GROUND_Y + 1, az, ax, 69, bz, Material.WHITE_CONCRETE);
        w.box(bx, GROUND_Y + 1, az, bx, 69, bz, Material.WHITE_CONCRETE);
        w.box(ax, 70, az, bx, 70, bz, Material.LIGHT_GRAY_CONCRETE);
        w.box(ax + 5, GROUND_Y + 1, bz, ax + 7, GROUND_Y + 4, bz, Material.AIR);
        w.box(ax + 2, GROUND_Y + 2, az, ax + 4, GROUND_Y + 4, az, Material.GLASS);
        w.box(ax + 1, GROUND_Y + 1, az + 1, ax + 3, GROUND_Y + 4, az + 1,
                Material.LIGHT_GRAY_CONCRETE);
    }

    // ----------------------------------------------------------------- clouds

    private void cloud(Cell c, Writer w) {
        Random r = rng(c.hash() ^ 0x0C10DDL);
        int midX = c.cx() * CELL;
        int midZ = c.cz() * CELL;

        // Cross-shaped stepping path. Every arm ends at the middle of a cell edge,
        // and the neighbour writes the mirror half there, so cloud cells (and the
        // solid ground next to them) always join up.
        int step = 5;
        w.box(midX - 1, GROUND_Y, midZ - 1, midX + 1, GROUND_Y, midZ + 1,
                Material.WHITE_WOOL);
        for (int d = step; d <= 30; d += step) {
            Material m = ((d / step) & 1) == 0 ? Material.WHITE_WOOL : Material.LIGHT_GRAY_WOOL;
            w.box(midX + d - 1, GROUND_Y, midZ - 1, midX + d + 1, GROUND_Y, midZ + 1, m);
            w.box(midX - d - 1, GROUND_Y, midZ - 1, midX - d + 1, GROUND_Y, midZ + 1, m);
            w.box(midX - 1, GROUND_Y, midZ + d - 1, midX + 1, GROUND_Y, midZ + d + 1, m);
            w.box(midX - 1, GROUND_Y, midZ - d - 1, midX + 1, GROUND_Y, midZ - d + 1, m);
        }
        w.box(midX + 30, GROUND_Y, midZ - 1, midX + 32, GROUND_Y, midZ + 1,
                Material.WHITE_WOOL);
        w.box(midX - 33, GROUND_Y, midZ - 1, midX - 31, GROUND_Y, midZ + 1,
                Material.WHITE_WOOL);
        w.box(midX - 1, GROUND_Y, midZ + 30, midX + 1, GROUND_Y, midZ + 32,
                Material.WHITE_WOOL);
        w.box(midX - 1, GROUND_Y, midZ - 33, midX + 1, GROUND_Y, midZ - 31,
                Material.WHITE_WOOL);

        int islands = 2 + r.nextInt(2);
        for (int i = 0; i < islands; i++) {
            int ix = midX + r.nextInt(31) - 15;
            int iz = midZ + r.nextInt(31) - 15;
            int baseY = 78 + r.nextInt(34);
            int radius = 5 + r.nextInt(6);
            int top = island(w, ix, baseY, iz, radius, r);
            islandDecor(w, ix, top + 1, iz, radius, r);
        }

        for (int i = 0; i < 4; i++) {
            int ix = midX + r.nextInt(49) - 24;
            int iz = midZ + r.nextInt(49) - 24;
            int iy = 48 + r.nextInt(10);
            int radius = 5 + r.nextInt(5);
            w.ellipsoid(ix, iy, iz, radius, 2 + r.nextInt(2), radius,
                    r.nextBoolean() ? Material.WHITE_WOOL : Material.LIGHT_GRAY_WOOL);
        }
    }

    private int island(Writer w, int centerX, int baseY, int centerZ, int radius, Random r) {
        int rx = radius;
        int rz = radius + r.nextInt(3) - 1;
        int x0 = Math.max(centerX - rx, w.minX());
        int x1 = Math.min(centerX + rx, w.maxX());
        int z0 = Math.max(centerZ - rz, w.minZ());
        int z1 = Math.min(centerZ + rz, w.maxZ());
        int centerTop = baseY;

        for (int x = x0; x <= x1; x++) {
            for (int z = z0; z <= z1; z++) {
                double dx = (x - centerX) / (double) rx;
                double dz = (z - centerZ) / (double) rz;
                double d = Math.sqrt(dx * dx + dz * dz);
                if (d > 1.0) {
                    continue;
                }
                double n = unit(hash(x, z, 0x15A1DL));
                int top = baseY + (int) Math.round((1.0 - d) * 4.0 + n * 2.0);
                int bottom = baseY - (int) Math.round((1.0 - d) * 9.0) - 2;
                for (int y = bottom; y <= top; y++) {
                    Material m;
                    if (y == top) {
                        m = n > 0.25 ? Material.GRASS_BLOCK : Material.MOSS_BLOCK;
                    } else if (y >= top - 2) {
                        m = Material.DIRT;
                    } else {
                        m = (((x + y + z) & 3) == 0) ? Material.MOSS_BLOCK : Material.STONE;
                    }
                    w.put(x, y, z, m);
                }
                if (d > 0.8) {
                    int length = 1 + (int) (n * 4);
                    for (int y = bottom - length; y < bottom; y++) {
                        w.put(x, y, z, Material.VINE);
                    }
                }
                if (x == centerX && z == centerZ) {
                    centerTop = top;
                }
            }
        }
        return centerTop;
    }

    private void islandDecor(Writer w, int x, int top, int z, int radius, Random r) {
        int kind = r.nextInt(3);
        if (kind == 0) {
            cherryTree(w, x, top, z, r);
        } else if (kind == 1) {
            w.box(x - 3, top, z - 1, x - 3, top + 6, z + 1, Material.SMOOTH_QUARTZ);
            w.box(x + 3, top, z - 1, x + 3, top + 6, z + 1, Material.SMOOTH_QUARTZ);
            w.box(x - 3, top + 6, z - 1, x + 3, top + 7, z + 1, Material.SMOOTH_QUARTZ);
            w.box(x - 2, top, z, x + 2, top + 5, z, Material.DARK_OAK_PLANKS);
        } else {
            lamp(w, x, top, z);
            bench(w, x + 2, top, z);
        }
        int wx = x + radius - 2;
        for (int y = top - 1; y >= top - 8; y--) {
            w.put(wx, y, z, Material.WATER);
        }
    }

    // --------------------------------------------------------------- world rim

    private void rimCloud(Writer w, int wx, int wz) {
        int min = -halfChunks * 16;
        int max = halfChunks * 16 - 1;
        int d = Math.min(Math.min(wx - min, max - wx), Math.min(wz - min, max - wz));
        if (d < 0) {
            return;
        }
        if (d < 6) {
            double n = fbm(wx, wz, 0.10, 777L);
            int top = 60 + (int) (n * 18);
            for (int y = 56; y <= top; y++) {
                Material m = (((wx + wz + y) & 5) == 0)
                        ? Material.LIGHT_GRAY_WOOL : Material.WHITE_WOOL;
                w.put(wx, y, wz, m);
            }
        } else if (d < 12 && ((wx & 7) == 0) && ((wz & 7) == 0)
                && vnoise(wx * 0.2, wz * 0.2, 778L) > 0.55) {
            w.ellipsoid(wx, 66, wz, 4, 3, 4,
                    vnoise(wx * 0.3, wz * 0.3, 779L) > 0.5
                            ? Material.WHITE_WOOL : Material.LIGHT_GRAY_WOOL);
        }
    }

    // ----------------------------------------------------------------- spawn

    private void spawnLandmark(Writer w) {
        if (w.maxX() < -20 || w.minX() > 20 || w.maxZ() < -20 || w.minZ() > 20) {
            return;
        }
        for (int dx = -18; dx <= 18; dx++) {
            for (int dz = -18; dz <= 18; dz++) {
                if (dx * dx + dz * dz > 18 * 18) {
                    continue;
                }
                for (int y = GROUND_Y + 1; y <= 100; y++) {
                    w.put(dx, y, dz, Material.AIR);
                }
            }
        }
        for (int dx = -17; dx <= 17; dx++) {
            for (int dz = -17; dz <= 17; dz++) {
                if (dx * dx + dz * dz > 17 * 17) {
                    continue;
                }
                boolean check = ((Math.floorDiv(dx, 2) + Math.floorDiv(dz, 2)) & 1) == 0;
                w.put(dx, GROUND_Y, dz, check
                        ? Material.WHITE_CONCRETE : Material.SMOOTH_QUARTZ);
                w.put(dx, GROUND_Y - 1, dz, Material.SMOOTH_SANDSTONE);
                w.put(dx, GROUND_Y - 2, dz, Material.SMOOTH_SANDSTONE);
                w.put(dx, GROUND_Y - 3, dz, Material.LIGHT_GRAY_CONCRETE);
            }
        }
        w.box(-1, GROUND_Y + 1, 2, 1, GROUND_Y + 1, 14, Material.PINK_CARPET);
        w.box(-7, GROUND_Y + 1, -9, -5, GROUND_Y + 15, -7, Material.SMOOTH_QUARTZ);
        w.box(5, GROUND_Y + 1, -9, 7, GROUND_Y + 15, -7, Material.SMOOTH_QUARTZ);
        w.box(-7, GROUND_Y + 15, -9, 7, GROUND_Y + 17, -7, Material.SMOOTH_QUARTZ);
        w.box(-7, GROUND_Y + 14, -9, 7, GROUND_Y + 14, -7, Material.PINK_CONCRETE);
        w.box(-4, GROUND_Y + 14, -9, 4, GROUND_Y + 14, -9, Material.SEA_LANTERN);
        w.put(0, GROUND_Y + 15, -8, Material.END_ROD);
        for (int sx = -1; sx <= 1; sx += 2) {
            for (int sz = -1; sz <= 1; sz += 2) {
                lamp(w, sx * 12, GROUND_Y + 1, sz * 12);
            }
        }
        for (int i = 0; i < 8; i++) {
            int x = -12 + i * 3;
            w.put(x, GROUND_Y + 1, 13, Material.PINK_PETALS);
        }
    }

    // ------------------------------------------------------------------ utils

    private static final class Writer {
        private final ChunkData data;
        private final int minX;
        private final int maxX;
        private final int minZ;
        private final int maxZ;

        private Writer(ChunkData data, int chunkX, int chunkZ) {
            this.data = data;
            this.minX = chunkX * 16;
            this.maxX = minX + 15;
            this.minZ = chunkZ * 16;
            this.maxZ = minZ + 15;
        }

        private int minX() {
            return minX;
        }

        private int maxX() {
            return maxX;
        }

        private int minZ() {
            return minZ;
        }

        private int maxZ() {
            return maxZ;
        }

        private void local(int lx, int y, int lz, Material m) {
            if (y < MIN_Y || y > MAX_Y) {
                return;
            }
            data.setBlock(lx, y, lz, m);
        }

        private void put(int x, int y, int z, Material m) {
            if (x < minX || x > maxX || z < minZ || z > maxZ || y < MIN_Y || y > MAX_Y) {
                return;
            }
            data.setBlock(x - minX, y, z - minZ, m);
        }

        private Material get(int x, int y, int z) {
            if (x < minX || x > maxX || z < minZ || z > maxZ || y < MIN_Y || y > MAX_Y) {
                return Material.AIR;
            }
            return data.getType(x - minX, y, z - minZ);
        }

        private void box(int x0, int y0, int z0, int x1, int y1, int z1, Material m) {
            int ax = Math.max(Math.min(x0, x1), minX);
            int bx = Math.min(Math.max(x0, x1), maxX);
            int ay = Math.max(Math.min(y0, y1), MIN_Y);
            int by = Math.min(Math.max(y0, y1), MAX_Y);
            int az = Math.max(Math.min(z0, z1), minZ);
            int bz = Math.min(Math.max(z0, z1), maxZ);
            for (int x = ax; x <= bx; x++) {
                for (int y = ay; y <= by; y++) {
                    for (int z = az; z <= bz; z++) {
                        data.setBlock(x - minX, y, z - minZ, m);
                    }
                }
            }
        }

        private void ellipsoid(int cx, int cy, int cz, int rx, int ry, int rz, Material m) {
            if (rx <= 0 || ry <= 0 || rz <= 0) {
                return;
            }
            int x0 = Math.max(cx - rx, minX);
            int x1 = Math.min(cx + rx, maxX);
            int z0 = Math.max(cz - rz, minZ);
            int z1 = Math.min(cz + rz, maxZ);
            int y0 = Math.max(cy - ry, MIN_Y);
            int y1 = Math.min(cy + ry, MAX_Y);
            for (int x = x0; x <= x1; x++) {
                double dx = (x - cx) / (double) rx;
                for (int z = z0; z <= z1; z++) {
                    double dz = (z - cz) / (double) rz;
                    double flat = 1.0 - dx * dx - dz * dz;
                    if (flat <= 0) {
                        continue;
                    }
                    int limit = (int) Math.floor(ry * Math.sqrt(flat));
                    int ya = Math.max(cy - limit, y0);
                    int yb = Math.min(cy + limit, y1);
                    for (int y = ya; y <= yb; y++) {
                        data.setBlock(x - minX, y, z - minZ, m);
                    }
                }
            }
        }
    }

    // --------------------------------------------------------------- overrides

    @Override
    public Location getFixedSpawnLocation(World world, Random random) {
        return new Location(world, 0.5, GROUND_Y + 1, 8.5);
    }

    @Override
    public boolean canSpawn(World world, int x, int z) {
        return true;
    }

    @Override
    public boolean shouldGenerateNoise() {
        return false;
    }

    @Override
    public boolean shouldGenerateSurface() {
        return false;
    }

    @Override
    public boolean shouldGenerateBedrock() {
        return false;
    }

    @Override
    public boolean shouldGenerateCaves() {
        return false;
    }

    @Override
    public boolean shouldGenerateDecorations() {
        return false;
    }

    @Override
    public boolean shouldGenerateMobs() {
        return false;
    }

    @Override
    public boolean shouldGenerateStructures() {
        return false;
    }
}
