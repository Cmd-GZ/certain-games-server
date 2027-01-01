package com.blockedcombat;

import com.blockedcombat.MineLayout.Box;

/** 不加载 Paper，覆盖负坐标、非正方形蓝本、缩放极值和出生口袋。 */
public final class MineLayoutCheck {
    private static void check(boolean condition, String what) {
        if (!condition) throw new AssertionError(what);
    }

    private static void verify(Box box, int players, int groups, int inset, double y, int w, int d) {
        var layout = MineLayout.layout(box, players, groups, 24, 4, 64, inset, y);
        Box play = layout.play();
        check(play.width() == w && play.depth() == d && play.height() == box.height(), "尺寸");
        check(Math.abs((play.x1() - box.x1()) - (box.x2() - play.x2())) <= 1, "X 居中");
        check(Math.abs((play.z1() - box.z1()) - (box.z2() - play.z2())) <= 1, "Z 居中");
        var ring = layout.spawns();
        check(ring.size() == groups, "出生组数");
        if (groups == 1) {
            check(Math.abs(2 * ring.getFirst().x() - play.x1() - play.x2()) <= 1
                    && Math.abs(2 * ring.getFirst().z() - play.z1() - play.z2()) <= 1, "单人场地居中");
        }
        for (var a : ring) {
            check(a.y() >= play.y1() + 2 && a.y() <= play.y2() - 2, "顶底");
            check(a.x() >= play.x1() + 2 && a.x() <= play.x2() - 2
                    && a.z() >= play.z1() + 2 && a.z() <= play.z2() - 2, "外壳");
            for (var b : ring) {
                if (a != b) check(Math.max(Math.abs(a.x() - b.x()), Math.abs(a.z() - b.z())) >= 3, "重叠");
            }
        }
    }

    public static void main(String[] args) {
        var square = new Box(-32, -60, -32, 31, -52, 31);
        for (int n : new int[]{1, 2, 4, 8, 12, 16, 32}) {
            int size = Math.clamp(24 + (n - 2) * 4, 24, 64);
            verify(square, n, n, 5, 0.5, size, size);
            verify(square, n, Math.min(n, 4), 5, 0.5, size, size);
        }
        verify(new Box(-5, 80, 1, 74, 84, 40), 4, 4, 12, 1, 32, 16);
        verify(new Box(-20, 0, 0, 8, 7, 27), 8, 8, 0, -2, 29, 28);
        verify(new Box(0, 0, 0, 7, 4, 7), 2, 2, 5, Double.NaN, 8, 8);
        try {
            MineLayout.layout(new Box(0, 0, 0, 7, 4, 7), 8, 8, 24, 4, 64, 5, 0.5);
            throw new AssertionError("出生点重叠仍允许开局");
        } catch (IllegalArgumentException expected) {
            check(expected.getMessage().contains("出生"), "失败提示");
        }
        System.out.println("惊天矿工团的场地缩放与出生口袋检查通过");
    }
}
