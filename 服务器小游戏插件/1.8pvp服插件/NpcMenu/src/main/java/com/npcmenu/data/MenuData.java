package com.npcmenu.data;

import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 一个菜单：标题 + 大小 + 每个格子的道具。
 */
public class MenuData {

    public static final int MIN_SIZE = 9;
    public static final int MAX_SIZE = 54;

    public String id;
    public String title = "&8菜单";
    public int size = 27;
    public String permission = "";
    public final Map<Integer, MenuItemData> items = new TreeMap<Integer, MenuItemData>();

    public MenuData() {
    }

    public MenuData(String id) {
        this.id = id;
        this.title = "&8" + id;
    }

    public void normalize() {
        if (size < MIN_SIZE) {
            size = MIN_SIZE;
        }
        if (size > MAX_SIZE) {
            size = MAX_SIZE;
        }
        int rows = (size + 8) / 9;
        size = Math.max(MIN_SIZE, Math.min(MAX_SIZE, rows * 9));
        java.util.Iterator<Map.Entry<Integer, MenuItemData>> it = items.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Integer, MenuItemData> entry = it.next();
            if (entry.getKey() == null || entry.getKey() < 0 || entry.getKey() >= size) {
                it.remove();
            } else {
                entry.getValue().slot = entry.getKey();
            }
        }
    }

    public MenuItemData get(int slot) {
        return items.get(slot);
    }

    public void put(MenuItemData item) {
        if (item == null) {
            return;
        }
        if (item.slot < 0 || item.slot >= size) {
            return;
        }
        items.put(item.slot, item);
    }

    public void remove(int slot) {
        items.remove(slot);
    }

    public Map<String, Object> serialize() {
        Map<String, Object> map = new LinkedHashMap<String, Object>();
        map.put("title", title);
        map.put("size", size);
        if (!permission.isEmpty()) {
            map.put("permission", permission);
        }
        List<Map<String, Object>> list = new ArrayList<Map<String, Object>>();
        for (MenuItemData item : items.values()) {
            list.add(item.serialize());
        }
        map.put("items", list);
        return map;
    }

    @SuppressWarnings("unchecked")
    public static MenuData deserialize(String id, ConfigurationSection section) {
        MenuData menu = new MenuData(id);
        if (section == null) {
            return menu;
        }
        menu.title = section.getString("title", menu.title);
        menu.size = section.getInt("size", 27);
        menu.permission = section.getString("permission", "");
        if (section.isList("items")) {
            for (Map<?, ?> raw : section.getMapList("items")) {
                int slot = raw.get("slot") instanceof Number ? ((Number) raw.get("slot")).intValue() : -1;
                if (slot < 0) {
                    continue;
                }
                MenuItemData item = new MenuItemData(slot);
                item.material = raw.get("material") == null ? "STONE" : String.valueOf(raw.get("material"));
                item.data = raw.get("data") instanceof Number ? ((Number) raw.get("data")).intValue() : 0;
                item.amount = raw.get("amount") instanceof Number ? ((Number) raw.get("amount")).intValue() : 1;
                item.name = raw.get("name") == null ? "" : String.valueOf(raw.get("name"));
                item.lore = toStringList(raw.get("lore"));
                item.commands = toStringList(raw.get("commands"));
                item.permission = raw.get("permission") == null ? "" : String.valueOf(raw.get("permission"));
                item.close = Boolean.TRUE.equals(raw.get("close"));
                item.glow = Boolean.TRUE.equals(raw.get("glow"));
                item.sound = raw.get("sound") == null ? "" : String.valueOf(raw.get("sound"));
                menu.items.put(slot, item);
            }
        }
        menu.normalize();
        return menu;
    }

    private static List<String> toStringList(Object raw) {
        List<String> list = new ArrayList<String>();
        if (raw instanceof List) {
            for (Object o : (List<?>) raw) {
                if (o != null) {
                    list.add(String.valueOf(o));
                }
            }
        }
        return list;
    }
}
