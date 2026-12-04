package com.npcmenu.data;

import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 单个菜单道具：外观 + 点击后执行的内容。
 */
public class MenuItemData {

    public int slot;
    public String material = "STONE";
    public int data = 0;
    public int amount = 1;
    public String name = "";
    public List<String> lore = new ArrayList<String>();
    public List<String> commands = new ArrayList<String>();
    public String permission = "";
    public boolean close = false;
    public boolean glow = false;
    public String sound = "";

    public MenuItemData() {
    }

    public MenuItemData(int slot) {
        this.slot = slot;
    }

    public MenuItemData copy() {
        MenuItemData copy = new MenuItemData(slot);
        copy.material = material;
        copy.data = data;
        copy.amount = amount;
        copy.name = name;
        copy.lore = new ArrayList<String>(lore);
        copy.commands = new ArrayList<String>(commands);
        copy.permission = permission;
        copy.close = close;
        copy.glow = glow;
        copy.sound = sound;
        return copy;
    }

    public Map<String, Object> serialize() {
        Map<String, Object> map = new LinkedHashMap<String, Object>();
        map.put("slot", slot);
        map.put("material", material);
        if (data != 0) {
            map.put("data", data);
        }
        map.put("amount", amount);
        map.put("name", name);
        if (!lore.isEmpty()) {
            map.put("lore", new ArrayList<String>(lore));
        }
        map.put("commands", new ArrayList<String>(commands));
        if (!permission.isEmpty()) {
            map.put("permission", permission);
        }
        if (close) {
            map.put("close", true);
        }
        if (glow) {
            map.put("glow", true);
        }
        if (!sound.isEmpty()) {
            map.put("sound", sound);
        }
        return map;
    }

    @SuppressWarnings("unchecked")
    public static MenuItemData deserialize(int slot, ConfigurationSection section) {
        MenuItemData item = new MenuItemData(slot);
        if (section == null) {
            return item;
        }
        item.material = section.getString("material", "STONE");
        item.data = section.getInt("data", 0);
        item.amount = section.getInt("amount", 1);
        item.name = section.getString("name", "");
        item.lore = new ArrayList<String>(section.getStringList("lore"));
        item.commands = new ArrayList<String>(section.getStringList("commands"));
        item.permission = section.getString("permission", "");
        item.close = section.getBoolean("close", false);
        item.glow = section.getBoolean("glow", false);
        item.sound = section.getString("sound", "");
        return item;
    }

    /** 用于 GUI 里展示用的简短材质说明。 */
    public String shortMaterial() {
        return data == 0 ? material : material + ":" + data;
    }
}
