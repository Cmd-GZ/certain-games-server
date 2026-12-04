package com.npcmenu.data;

import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 一个 NPC 的全部数据。
 */
public class NpcData {

    public String id;
    public String name = "";
    public String world = "world";
    public double x;
    public double y;
    public double z;
    public float yaw;
    public float pitch;

    /** 正版名，用于自动拉取皮肤并缓存。 */
    public String skinName = "";
    public String skinValue = "";
    public String skinSignature = "";

    /** 右键打开的菜单 id；为空表示不打开菜单。 */
    public String menu = "";
    /** 右键执行的指令（无论是否绑定菜单都会执行）。 */
    public List<String> commands = new ArrayList<String>();
    /** 左键执行的指令。 */
    public List<String> leftCommands = new ArrayList<String>();

    public String permission = "";
    public long cooldown = 0L;
    public boolean lookClose = true;
    public List<String> hologram = new ArrayList<String>();

    /** 引用文件里的 key，默认等于 id。 */
    private String key;

    public NpcData(String id) {
        this.id = id;
        this.key = id;
    }

    public String key() {
        return key == null ? id : key;
    }

    public void setKey(String key) {
        this.key = key;
    }

    public UUID uuid() {
        return UUID.nameUUIDFromBytes(("NpcMenu:" + id).getBytes(java.nio.charset.Charset.forName("UTF-8")));
    }

    /** 给头颅物品用的干净档案名（只用于本地头颅，不影响头顶显示）。 */
    public String profileName() {
        String base = id.replaceAll("[^A-Za-z0-9_]", "");
        if (base.isEmpty()) {
            base = "Npc";
        }
        if (base.length() > 16) {
            base = base.substring(0, 16);
        }
        return base;
    }

    /** 头顶显示的名字：优先配置的 name，空时回退 id。 */
    public String displayName() {
        if (name == null || name.trim().isEmpty()) {
            return id;
        }
        return name.trim();
    }

    /**
     * 发包用的实体档案名（带颜色代码）。
     * 1.8 客户端的玩家实体头顶名字取自 PlayerInfo 里的 GameProfile 名，对玩家实体
     * setCustomName 不生效，所以这里必须用显示名。
     * 客户端读档案名的上限是 16 个字符（超出会断线），因此截断，且不留下半截颜色代码。
     */
    public String displayProfileName() {
        String base = displayName().replace('&', '\u00a7');
        if (base.length() > 16) {
            base = base.substring(0, 16);
        }
        while (base.endsWith("\u00a7")) {
            base = base.substring(0, base.length() - 1);
        }
        if (!base.isEmpty() && Character.isHighSurrogate(base.charAt(base.length() - 1))) {
            base = base.substring(0, base.length() - 1);
        }
        if (visibleLength(base) == 0) {
            return profileName();
        }
        return base;
    }

    /** 显示名是否因为超过 16 个字符被截断。 */
    public boolean nameTrimmed() {
        return displayName().replace('&', '\u00a7').length() > 16;
    }

    private static int visibleLength(String text) {
        int visible = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\u00a7') {
                i++;
                continue;
            }
            if (c != ' ') {
                visible++;
            }
        }
        return visible;
    }

    public boolean hasSkin() {
        return (skinValue != null && !skinValue.isEmpty()) || (skinName != null && !skinName.isEmpty());
    }

    public Location toLocation() {
        org.bukkit.World w = org.bukkit.Bukkit.getWorld(world);
        if (w == null) {
            return null;
        }
        return new Location(w, x, y, z, yaw, pitch);
    }

    public void setLocation(Location location) {
        if (location == null || location.getWorld() == null) {
            return;
        }
        this.world = location.getWorld().getName();
        this.x = location.getX();
        this.y = location.getY();
        this.z = location.getZ();
        this.yaw = location.getYaw();
        this.pitch = location.getPitch();
    }

    public NpcData copy() {
        NpcData copy = new NpcData(id);
        copy.key = key;
        copy.name = name;
        copy.world = world;
        copy.x = x;
        copy.y = y;
        copy.z = z;
        copy.yaw = yaw;
        copy.pitch = pitch;
        copy.skinName = skinName;
        copy.skinValue = skinValue;
        copy.skinSignature = skinSignature;
        copy.menu = menu;
        copy.commands = new ArrayList<String>(commands);
        copy.leftCommands = new ArrayList<String>(leftCommands);
        copy.permission = permission;
        copy.cooldown = cooldown;
        copy.lookClose = lookClose;
        copy.hologram = new ArrayList<String>(hologram);
        return copy;
    }

    public Map<String, Object> serialize() {
        Map<String, Object> map = new LinkedHashMap<String, Object>();
        map.put("id", id);
        map.put("name", name);
        map.put("world", world);
        map.put("x", x);
        map.put("y", y);
        map.put("z", z);
        map.put("yaw", (double) yaw);
        map.put("pitch", (double) pitch);
        if (!skinName.isEmpty()) {
            map.put("skin-name", skinName);
        }
        if (!skinValue.isEmpty()) {
            map.put("skin-value", skinValue);
        }
        if (!skinSignature.isEmpty()) {
            map.put("skin-signature", skinSignature);
        }
        if (!menu.isEmpty()) {
            map.put("menu", menu);
        }
        if (!commands.isEmpty()) {
            map.put("commands", new ArrayList<String>(commands));
        }
        if (!leftCommands.isEmpty()) {
            map.put("left-commands", new ArrayList<String>(leftCommands));
        }
        if (!permission.isEmpty()) {
            map.put("permission", permission);
        }
        if (cooldown > 0) {
            map.put("cooldown", cooldown);
        }
        map.put("look-close", lookClose);
        if (!hologram.isEmpty()) {
            map.put("hologram", new ArrayList<String>(hologram));
        }
        return map;
    }

    public static NpcData deserialize(String key, ConfigurationSection section) {
        String id = section.getString("id", key);
        NpcData npc = new NpcData(id);
        npc.setKey(key);
        npc.name = section.getString("name", id);
        npc.world = section.getString("world", "world");
        npc.x = section.getDouble("x", 0);
        npc.y = section.getDouble("y", 0);
        npc.z = section.getDouble("z", 0);
        npc.yaw = (float) section.getDouble("yaw", 0);
        npc.pitch = (float) section.getDouble("pitch", 0);
        npc.skinName = section.getString("skin-name", "");
        npc.skinValue = section.getString("skin-value", "");
        npc.skinSignature = section.getString("skin-signature", "");
        npc.menu = section.getString("menu", "");
        npc.commands = new ArrayList<String>(section.getStringList("commands"));
        npc.leftCommands = new ArrayList<String>(section.getStringList("left-commands"));
        npc.permission = section.getString("permission", "");
        npc.cooldown = section.getLong("cooldown", 0L);
        npc.lookClose = section.getBoolean("look-close", true);
        npc.hologram = new ArrayList<String>(section.getStringList("hologram"));
        return npc;
    }
}
