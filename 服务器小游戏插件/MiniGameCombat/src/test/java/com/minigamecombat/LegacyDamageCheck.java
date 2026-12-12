package com.minigamecombat;

import java.util.Random;

/** 旧服数值样本。只依赖 JDK，tools/selfcheck.sh 会直接运行。 */
public final class LegacyDamageCheck {
    private static void equal(double expected, double actual) {
        if (!(Math.abs(expected - actual) < 1e-6)) {
            throw new AssertionError("预期 " + expected + "，实际 " + actual);
        }
    }

    public static void main(String[] args) {
        equal(5, LegacyDamage.withEffects(5, 0, 0));
        equal(11.5, LegacyDamage.withEffects(5, 1, 0));
        equal(28.8, LegacyDamage.withEffects(8, 2, 0));
        equal(4, LegacyDamage.withEffects(5, 0, 2));
        equal(10.35, LegacyDamage.withEffects(5, 1, 1));
        equal(0, LegacyDamage.withEffects(1, 1, 3));
        // 两个起床房实测的木剑 + 整套皮甲。格挡先于护甲，1 点以下不能负减伤。
        double guarded = 5 - LegacyDamage.block(5);
        equal(3, guarded);
        equal(3.6, 5 - LegacyDamage.armor(5, 7));
        equal(2.16, guarded - LegacyDamage.armor(guarded, 7));
        equal(0, LegacyDamage.block(0.5));
        equal(8, LegacyDamage.armor(10, 40));
        equal(0, LegacyDamage.armor(10, -1));
        double afterArmor = 5 - LegacyDamage.armor(5, 7);
        equal(2.88, afterArmor - LegacyDamage.resistance(afterArmor, 1));
        equal(2.16, afterArmor - LegacyDamage.resistance(afterArmor, 2));
        equal(0, afterArmor - LegacyDamage.resistance(afterArmor, 6));
        int[][] protection = {{0, 1, 2, 3, 5}, {0, 2, 4, 6, 9}, {0, 5, 8, 12, 18},
                {0, 3, 5, 7, 11}, {0, 3, 5, 7, 11}};
        for (var kind : LegacyDamage.Protection.values()) {
            for (int level = 0; level <= 4; level++) {
                equal(protection[kind.ordinal()][level], kind.points(level));
            }
        }
        Random random = new Random(8);
        for (int points : new int[] {0, 1, 4, 5, 20, 25, 80}) {
            var observed = new java.util.IntSummaryStatistics();
            for (int sample = 0; sample < 500; sample++) {
                observed.accept(LegacyDamage.rolledProtection(points, random));
            }
            equal((Math.min(25, points) + 1) / 2, observed.getMin());
            equal(Math.min(20, points), observed.getMax());
        }
        System.out.println("✔ 旧版力量、虚弱、格挡、护甲、抗性和五类保护附魔");
    }
}
