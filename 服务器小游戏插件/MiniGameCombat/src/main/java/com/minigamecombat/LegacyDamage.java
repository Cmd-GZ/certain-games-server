package com.minigamecombat;

/** 1.8.8 的药水、格挡、护甲和保护附魔计算。 */
final class LegacyDamage {
    private LegacyDamage() {}

    /** 原服 paper.yml。虚弱先做固定扣减，力量随后按等级叠加乘数。 */
    static double withEffects(double weapon, int strength, int weakness) {
        return Math.max(0, (weapon - 0.5 * weakness) * (1 + 1.3 * strength));
    }

    static double block(double incoming) {
        return Math.max(0, (incoming - 1) * 0.5);
    }

    static double armor(double incoming, double defense) {
        return Math.max(0, incoming) * Math.clamp(defense, 0, 20) / 25;
    }

    static double resistance(double incoming, int level) {
        return Math.max(0, incoming) * Math.clamp(level, 0, 5) / 5;
    }

    /** 1.8.8 EnchantmentProtection.a 先对每件装备的每个附魔取整，再合计并抽取减伤值。 */
    enum Protection {
        GENERAL(0.75F), FIRE(1.25F), FALL(2.5F), BLAST(1.5F), PROJECTILE(1.5F);

        private final float factor;

        Protection(float factor) {
            this.factor = factor;
        }

        int points(int level) {
            return level > 0 ? (int) ((6 + level * level) / 3.0F * factor) : 0;
        }
    }

    static int rolledProtection(int total, java.util.random.RandomGenerator random) {
        int capped = Math.clamp(total, 0, 25);
        return Math.min(20, (capped + 1) / 2 + random.nextInt(capped / 2 + 1));
    }
}
