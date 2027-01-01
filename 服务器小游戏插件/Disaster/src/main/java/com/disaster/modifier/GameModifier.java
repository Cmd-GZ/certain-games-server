package com.disaster.modifier;

import com.disaster.DisasterArena;

/** 开局投票胜出后整局生效的规则修正。 */
public interface GameModifier {

    String id();

    void apply(DisasterArena arena);

    default void tick(DisasterArena arena, int second) {
    }

    default void revert(DisasterArena arena) {
    }
}
