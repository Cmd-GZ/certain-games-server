package com.disaster.util;


import java.util.List;
import java.util.random.RandomGenerator;

public final class RoundUtil {

    private RoundUtil() {
    }

    public static int pickWeighted(RandomGenerator random, List<Integer> weights) {
        int total = 0;
        for (int w : weights) {
            total += Math.max(1, w);
        }
        int roll = random.nextInt(total);
        for (int i = 0; i < weights.size(); i++) {
            roll -= Math.max(1, weights.get(i));
            if (roll < 0) {
                return i;
            }
        }
        return weights.size() - 1;
    }

    public static String clock(long seconds) {
        long s = Math.max(0, seconds);
        return String.format("%d:%02d", s / 60, s % 60);
    }

}
