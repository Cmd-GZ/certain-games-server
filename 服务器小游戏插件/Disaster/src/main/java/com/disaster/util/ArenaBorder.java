package com.disaster.util;

import com.disaster.DisasterArena;
import org.bukkit.Bukkit;
import org.bukkit.WorldBorder;
import org.bukkit.entity.Player;

/** 每个玩家单独渲染的场地边界（不会改变其他房间或大厅的边界）。 */
public final class ArenaBorder {

    private ArenaBorder() {
    }

    public static void apply(Player player, DisasterArena arena) {
        if (player == null || arena == null || arena.getPos1() == null || arena.getPos2() == null) {
            return;
        }
        double centerX = (arena.getMinX() + arena.getMaxX() + 1) / 2.0;
        double centerZ = (arena.getMinZ() + arena.getMaxZ() + 1) / 2.0;
        // 边界贴住地图最外圈方块的边缘，不再向外多罩一格
        double size = Math.max(3, Math.max(arena.getMaxX() - arena.getMinX() + 1,
                arena.getMaxZ() - arena.getMinZ() + 1));
        apply(player, centerX, centerZ, size);
    }

    /** 按指定中心/边长套边界（缩圈用）。 */
    public static void apply(Player player, double centerX, double centerZ, double size) {
        if (player == null) {
            return;
        }
        player.setWorldBorder(create(centerX, centerZ, size));
    }

    /** 新建一个独立的世界边界对象；缩圈时保留同一个对象做平滑缩放。 */
    public static WorldBorder create(double centerX, double centerZ, double size) {
        WorldBorder border = Bukkit.createWorldBorder();
        border.setCenter(centerX, centerZ);
        border.setSize(Math.max(3.0, size));
        border.setWarningDistance(0);
        border.setDamageAmount(0.0);
        border.setDamageBuffer(0.0);
        return border;
    }

    public static void apply(Player player, WorldBorder border) {
        if (player != null) {
            player.setWorldBorder(border);
        }
    }

    public static void clear(Player player) {
        if (player != null) {
            player.setWorldBorder(null);
        }
    }
}
