package com.blockedcombat;

import java.util.ArrayList;
import java.util.List;

/** 坐标均为含端点的方块坐标。蓝本大小固定，内场仅在开局人数确定后计算一次。 */
record MineLayout(Box play, List<Spawn> spawns) {
    record Box(int x1, int y1, int z1, int x2, int y2, int z2) {
        int width() { return x2 - x1 + 1; }
        int height() { return y2 - y1 + 1; }
        int depth() { return z2 - z1 + 1; }
        long volume() { return (long) width() * height() * depth(); }
    }

    record Spawn(int x, int y, int z) {}

    static MineLayout layout(Box zone, int players, int groups, int base, int perPlayer,
                             int limit, int inset, double elevation) {
        if (zone.width() < 8 || zone.depth() < 8 || zone.height() < 5 || groups < 1 || groups > players) {
            throw new IllegalArgumentException("蓝本至少需要 8×5×8 格，并且每组至少有一名玩家");
        }
        int longest = Math.max(zone.width(), zone.depth());
        long target = Math.max(8, base) + (long) Math.max(0, perPlayer) * Math.max(0, players - 2);
        double factor = (double) Math.min(Math.min(Math.max(8, limit), longest), target) / longest;
        int width = Math.max(8, (int) Math.round(zone.width() * factor));
        int depth = Math.max(8, (int) Math.round(zone.depth() * factor));
        int x = zone.x1() + (zone.width() - width) / 2;
        int z = zone.z1() + (zone.depth() - depth) / 2;
        Box play = new Box(x, zone.y1(), z, x + width - 1, zone.y2(), z + depth - 1);
        double ratio = Math.clamp(Double.isFinite(elevation) ? elevation : 0.5, 0.05, 0.95);
        int y = zone.y1() + Math.clamp(Math.round(ratio * zone.height()), 2, zone.height() - 3);

        if (groups == 1) {
            return new MineLayout(play, List.of(new Spawn(x + (width - 1) / 2, y, z + (depth - 1) / 2)));
        }

        // 小蓝本先缩小内缩量，绝不把两组挤进同一个 3×3 出生口袋，也不挖穿外壳。
        for (int gap = Math.clamp(inset, 2, 12); gap >= 2; --gap) {
            if (width <= 2 * gap || depth <= 2 * gap) {
                continue;
            }
            List<Spawn> ring = new ArrayList<>(groups);
            for (int i = 0; i < groups; ++i) {
                double angle = 2 * Math.PI * i / groups;
                int px = axis(x, width, gap, Math.cos(angle));
                int pz = axis(z, depth, gap, Math.sin(angle));
                if (ring.stream().anyMatch(p -> Math.abs(p.x - px) < 3 && Math.abs(p.z - pz) < 3)) {
                    break;
                }
                ring.add(new Spawn(px, y, pz));
            }
            if (ring.size() == groups) {
                return new MineLayout(play, List.copyOf(ring));
            }
        }
        throw new IllegalArgumentException("当前尺寸无法容纳 " + groups + " 个互不重叠的出生口袋，请扩大蓝本或调整边长");
    }

    private static int axis(int low, int length, int gap, double direction) {
        int center = (length - 1) / 2;
        double radius = Math.max(2, (length - 1) / 2.0 - gap);
        return low + Math.clamp(Math.round(center + radius * direction), gap, length - 1 - gap);
    }
}
