package com.disaster.modifier.impl;

import com.disaster.DisasterArena;
import com.disaster.modifier.GameModifier;

public class PvpModifier implements GameModifier {

    @Override
    public String id() {
        return "pvp";
    }

    @Override
    public void apply(DisasterArena arena) {
        arena.setPvpEnabled(true);
        arena.broadcast("&c本局开启 PvP。");
    }

    @Override
    public void revert(DisasterArena arena) {
        arena.setPvpEnabled(false);
    }
}
