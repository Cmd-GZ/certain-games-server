package com.dreamcore;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.ChunkSnapshot;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;

/** Generates every chunk inside the world border in small main-thread batches. */
public final class PregenTask implements Runnable {

    private final DreamCorePlugin plugin;
    private final World world;
    private final int half;
    private final int batch;
    private final int width;
    private final int height;
    private final int[] pixels;
    private final long startedAt = System.currentTimeMillis();

    private int cursorX;
    private int cursorZ;
    private int total;
    private int done;
    private int skipped;
    private boolean finished;
    private BukkitTask task;

    public PregenTask(DreamCorePlugin plugin, World world, int half, int batch) {
        this.plugin = plugin;
        this.world = world;
        this.half = half;
        this.batch = Math.max(1, batch);
        this.width = half * 32;
        this.height = half * 32;
        this.pixels = new int[width * height];
        this.cursorX = -half;
        this.cursorZ = -half;
        this.total = (2 * half) * (2 * half);
    }

    public void start() {
        plugin.getLogger().info("[DreamCore] pregen start half=" + half + " total=" + total);
        task = Bukkit.getScheduler().runTaskTimer(plugin, this, 1L, 1L);
    }

    @Override
    public void run() {
        if (finished) {
            return;
        }
        int processed = 0;
        while (processed < batch && hasNext()) {
            int x = cursorX;
            int z = cursorZ;
            advance();

            boolean existed = world.isChunkGenerated(x, z);
            Chunk chunk = world.getChunkAt(x, z);
            capture(chunk);
            if (world.getPlayersSeeingChunk(x, z).isEmpty()) {
                world.unloadChunk(x, z, true);
            }
            if (existed) {
                skipped++;
            } else {
                done++;
            }
            processed++;
        }

        if (done + skipped > 0 && (done + skipped) % 100 == 0) {
            progressBar();
        }
        if (!hasNext()) {
            finish();
        }
    }

    private boolean hasNext() {
        return cursorX <= half - 1 && cursorZ <= half - 1;
    }

    private void advance() {
        cursorZ++;
        if (cursorZ >= half) {
            cursorZ = -half;
            cursorX++;
        }
    }

    private void capture(Chunk chunk) {
        ChunkSnapshot snap = chunk.getChunkSnapshot(true, false, false);
        int baseX = chunk.getX() * 16;
        int baseZ = chunk.getZ() * 16;
        int offset = half * 16;
        for (int x = 0; x < 16; x++) {
            int px = baseX + x + offset;
            if (px < 0 || px >= width) {
                continue;
            }
            for (int z = 0; z < 16; z++) {
                int pz = baseZ + z + offset;
                if (pz < 0 || pz >= height) {
                    continue;
                }
                int y = snap.getHighestBlockYAt(x, z);
                if (y < DreamChunkGenerator.MIN_Y || y > DreamChunkGenerator.MAX_Y) {
                    pixels[pz * width + px] = 0x101018;
                    continue;
                }
                Material material = snap.getBlockType(x, y, z);
                pixels[pz * width + px] = shade(colorOf(material), y);
            }
        }
    }

    private void progressBar() {
        int seen = done + skipped;
        Component bar = Component.text("[梦核] 预生成 ", NamedTextColor.LIGHT_PURPLE)
                .append(Component.text(seen + "/" + total + " 区块", NamedTextColor.WHITE));
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (player.hasPermission("dreamcore.admin")) {
                player.sendActionBar(bar);
            }
        }
        plugin.getLogger().info("[DreamCore] pregen progress " + seen + "/" + total);
    }

    private void finish() {
        if (finished) {
            return;
        }
        finished = true;
        if (task != null) {
            task.cancel();
        }
        world.save();
        writePreview();
        long seconds = Math.max(1L, (System.currentTimeMillis() - startedAt) / 1000L);
        plugin.getLogger().info("[DreamCore] pregen done chunks=" + done + " skipped=" + skipped
                + " seconds=" + seconds);
        plugin.onPregenFinished(this);
    }

    public void cancel() {
        if (finished) {
            return;
        }
        finished = true;
        if (task != null) {
            task.cancel();
        }
        world.save();
        writePreview();
        plugin.getLogger().info("[DreamCore] pregen stopped " + done + "/" + total);
        plugin.onPregenFinished(this);
    }

    private void writePreview() {
        try {
            File folder = plugin.getDataFolder();
            if (!folder.exists() && !folder.mkdirs()) {
                return;
            }
            BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
            image.setRGB(0, 0, width, height, pixels, 0, width);
            File file = new File(folder, "preview.png");
            ImageIO.write(image, "png", file);
            plugin.getLogger().info("预览图: " + file.getAbsolutePath());
        } catch (IOException ex) {
            plugin.getLogger().warning("预览图写入失败: " + ex.getMessage());
        }
    }

    private static int shade(int rgb, int y) {
        double factor = 0.72 + Math.max(-10, Math.min(60, y - 60)) * 0.007;
        if (factor > 1.18) {
            factor = 1.18;
        }
        int r = (int) Math.min(255, ((rgb >> 16) & 0xFF) * factor);
        int g = (int) Math.min(255, ((rgb >> 8) & 0xFF) * factor);
        int b = (int) Math.min(255, (rgb & 0xFF) * factor);
        return (r << 16) | (g << 8) | b;
    }

    private static int colorOf(Material m) {
        if (m == null) {
            return 0x14141C;
        }
        String n = m.name();
        if (m == Material.AIR || m == Material.CAVE_AIR || m == Material.VOID_AIR) {
            return 0x14141C;
        }
        if (m == Material.WATER) {
            return 0x5BB7D9;
        }
        if (n.contains("CHERRY_LEAVES") || n.contains("PINK")) {
            return 0xF2A9C4;
        }
        if (n.contains("LEAVES") || m == Material.GRASS_BLOCK || m == Material.MOSS_BLOCK
                || n.contains("AZALEA")) {
            return 0x7BB369;
        }
        if (m == Material.SEA_LANTERN || m == Material.GLOWSTONE || m == Material.END_ROD) {
            return 0xFFE9A8;
        }
        if (n.contains("QUARTZ") || n.contains("WHITE_CONCRETE")
                || n.contains("SMOOTH_SANDSTONE") || n.contains("SAND")
                || n.contains("WHITE_TERRACOTTA")) {
            return 0xEFE8DC;
        }
        if (n.contains("LIGHT_GRAY")) {
            return 0xC9C7C4;
        }
        if (n.contains("LIGHT_BLUE") || n.contains("CYAN")) {
            return 0x9BD7E8;
        }
        if (n.contains("RED_WOOL") || n.contains("RED_CARPET") || n.contains("RED_CONCRETE")) {
            return 0xD96B6B;
        }
        if (n.contains("OAK") || n.contains("BIRCH")) {
            return 0xB08A5A;
        }
        if (n.contains("BLACK")) {
            return 0x222222;
        }
        if (n.contains("GLASS")) {
            return 0xBFE6F0;
        }
        if (n.contains("WOOL")) {
            return 0xE8E8E8;
        }
        return 0x9A96A8;
    }
}
