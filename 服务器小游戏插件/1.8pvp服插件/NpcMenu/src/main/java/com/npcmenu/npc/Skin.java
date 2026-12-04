package com.npcmenu.npc;

import com.npcmenu.data.Storage;

/**
 * 一份解析好的皮肤（textures value + signature）。
 */
public class Skin {

    public final String name;
    public final String value;
    public final String signature;

    public Skin(String name, String value, String signature) {
        this.name = name;
        this.value = value;
        this.signature = signature;
    }

    public static Skin from(Storage.CachedSkin cached) {
        if (cached == null) {
            return null;
        }
        Skin skin = new Skin(cached.name, cached.value, cached.signature);
        return skin.isComplete() ? skin : null;
    }

    public boolean isComplete() {
        return value != null && !value.isEmpty();
    }

    public Storage.CachedSkin toCached(long time) {
        return new Storage.CachedSkin(name, value, signature, time);
    }

    public static Skin empty(String name) {
        return new Skin(name, "", "");
    }
}
