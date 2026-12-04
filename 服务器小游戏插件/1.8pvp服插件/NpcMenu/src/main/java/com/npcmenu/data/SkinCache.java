package com.npcmenu.data;

import com.npcmenu.NpcMenuPlugin;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 皮肤缓存（skins.yml）。
 */
public class SkinCache {

    private final NpcMenuPlugin plugin;
    private final Map<String, Storage.CachedSkin> cache = new ConcurrentHashMap<String, Storage.CachedSkin>();

    public SkinCache(NpcMenuPlugin plugin) {
        this.plugin = plugin;
    }

    public Map<String, Storage.CachedSkin> cache() {
        return cache;
    }

    public void load() {
        cache.clear();
        plugin.getStorage().loadSkins();
    }

    public void save() {
        plugin.getStorage().saveSkins();
    }

    public int size() {
        return cache.size();
    }

    public void clear() {
        cache.clear();
        save();
    }
}
