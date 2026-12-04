package com.bridge.npc;

import com.bridge.BridgePlugin;
import com.bridge.model.Format;
import com.bridge.model.Point;
import com.bridge.util.Text;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;

/**
 * 大厅 NPC。type 为 {@code menu} 时打开模式菜单，为 {@code join:1v1} 时直接进入对应模式的队列。
 */
public class Npc {

    private final BridgePlugin plugin;
    private String id;
    private String typeId;
    private String displayName;
    private List<String> lines = new ArrayList<String>();
    private String skinName;
    private Point location;
    private float yaw;

    public Npc(BridgePlugin plugin, String id, String typeId) {
        this.plugin = plugin;
        this.id = id;
        this.typeId = typeId == null || typeId.trim().isEmpty() ? "menu" : typeId.trim().toLowerCase();
    }

    public String getId() {
        return id;
    }

    /** 由 NpcManager 分配稳定的存档 id。 */
    public void setId(String id) {
        this.id = id;
    }

    public String getTypeId() {
        return typeId;
    }

    public void setTypeId(String typeId) {
        this.typeId = typeId;
    }

    public boolean isMenu() {
        return !typeId.startsWith("join:");
    }

    /** 点击后要加入的模式；菜单 NPC 返回 null。 */
    public Format getFormat() {
        if (isMenu()) {
            return null;
        }
        return Format.fromId(typeId.substring("join:".length()));
    }

    public String getDisplayName() {
        return displayName;
    }

    public void setDisplayName(String displayName) {
        this.displayName = displayName;
    }

    public List<String> getLines() {
        return lines;
    }

    public void setLines(List<String> lines) {
        this.lines = lines == null ? new ArrayList<String>() : lines;
    }

    public String getSkinName() {
        return skinName;
    }

    public void setSkinName(String skinName) {
        this.skinName = skinName;
    }

    public Point getLocation() {
        return location;
    }

    public void setLocation(Point location) {
        this.location = location;
    }

    public float getYaw() {
        return yaw;
    }

    public void setYaw(float yaw) {
        this.yaw = yaw;
    }

    /** 头顶显示内容，最后一行是 NPC 本人的名字。 */
    public List<String> hologramLines() {
        List<String> result = new ArrayList<String>();
        for (String line : lines) {
            result.add(Text.color(line));
        }
        if (lines.isEmpty()) {
            result.add("");
        }
        result.add(Text.color(displayName == null ? id : displayName));
        return result;
    }

    public void interact(Player player) {
        Format format = getFormat();
        if (format == null) {
            plugin.menu().open(player);
            return;
        }
        plugin.games().joinQueue(player, format);
    }

    public void write(ConfigurationSection section) {
        section.set("type", typeId);
        section.set("name", displayName);
        section.set("skin", skinName);
        section.set("lines", lines);
        if (location != null) {
            section.set("world", location.world);
            section.set("x", location.x);
            section.set("y", location.y);
            section.set("z", location.z);
        }
        section.set("yaw", yaw);
    }

    public static Npc read(BridgePlugin plugin, String id, ConfigurationSection section) {
        Npc npc = new Npc(plugin, id, section.getString("type", "menu"));
        npc.displayName = section.getString("name", "&b" + id);
        npc.skinName = section.getString("skin", null);
        npc.lines = new ArrayList<String>(section.getStringList("lines"));
        if (npc.lines.isEmpty()) {
            npc.lines.add("&b&l战桥");
        }
        String world = section.getString("world");
        if (world != null) {
            npc.location = new Point(world, section.getDouble("x"), section.getDouble("y"),
                    section.getDouble("z"), (float) section.getDouble("yaw", 180.0D), 0.0F);
        }
        npc.yaw = (float) section.getDouble("yaw", 180.0D);
        return npc;
    }

    public static Npc create(BridgePlugin plugin, Location location, String typeId, String displayName, String skinName) {
        Npc npc = new Npc(plugin, "npc-" + System.currentTimeMillis() % 100000, typeId);
        npc.displayName = displayName;
        npc.skinName = skinName;
        if (location != null) {
            npc.location = Point.of(location);
            npc.yaw = location.getYaw();
        }
        if (npc.isMenu()) {
            npc.lines.add("&b&l模式选择");
            npc.lines.add("&7右键打开菜单");
        } else {
            Format format = npc.getFormat();
            npc.lines.add("&b&l" + (format == null ? "战桥" : format.display()));
            npc.lines.add("&7右键快速加入");
        }
        return npc;
    }

    /** 方便给菜单按钮复用：头顶名字来自 displayName。 */
    public String coloredName() {
        return Text.color(displayName == null ? id : displayName);
    }
}
