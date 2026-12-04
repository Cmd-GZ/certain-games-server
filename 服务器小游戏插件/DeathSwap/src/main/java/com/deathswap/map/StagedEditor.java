package com.deathswap.map;

import org.bukkit.block.data.BlockData;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * 分帧方块编辑器：把大批 setBlock 摊到多个 tick，避免生成/清理岛屿时卡服。
 */
public final class StagedEditor {

    /** 同一方块类型的 BlockData 只建一次（只读复用，setBlockData 会自行复制）。 */
    private static final Map<Material, BlockData> DATA_CACHE = new EnumMap<>(Material.class);

    /** 一条方块修改：坐标 + 目标方块数据。 */
    public record Edit(int x, int y, int z, BlockData data) {
        public Edit(int x, int y, int z, Material material) {
            this(x, y, z, dataOf(material));
        }

        private static BlockData dataOf(Material material) {
            synchronized (DATA_CACHE) {
                return DATA_CACHE.computeIfAbsent(material, Material::createBlockData);
            }
        }
    }

    private final Plugin plugin;
    private final World world;
    private final int perTick;

    private List<Edit> pending;
    private int cursor;
    private Runnable done;
    private BukkitTask task;

    public StagedEditor(Plugin plugin, World world, int perTick) {
        this.plugin = plugin;
        this.world = world;
        this.perTick = Math.max(1000, perTick);
    }

    public boolean isRunning() {
        return task != null;
    }

    public void apply(List<Edit> edits, Runnable onDone) {
        cancel();
        this.pending = edits;
        this.cursor = 0;
        this.done = onDone;
        this.task = org.bukkit.Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
    }

    private void tick() {
        List<Edit> edits = pending;
        if (edits == null) {
            finish();
            return;
        }
        int end = Math.min(cursor + perTick, edits.size());
        for (int i = cursor; i < end; i++) {
            Edit edit = edits.get(i);
            world.getBlockAt(edit.x(), edit.y(), edit.z()).setBlockData(edit.data(), false);
        }
        cursor = end;
        if (cursor >= edits.size()) {
            finish();
        }
    }

    private void finish() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        pending = null;
        Runnable callback = done;
        done = null;
        if (callback != null) {
            callback.run();
        }
    }

    public void cancel() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        pending = null;
        done = null;
    }
}
