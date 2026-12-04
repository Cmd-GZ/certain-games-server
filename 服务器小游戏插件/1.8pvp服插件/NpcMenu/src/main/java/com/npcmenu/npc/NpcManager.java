package com.npcmenu.npc;

import com.npcmenu.NpcMenuPlugin;
import com.npcmenu.data.NpcData;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * NPC 的增删改查、点击处理、冷却。
 */
public class NpcManager {

    private final NpcMenuPlugin plugin;
    /** key（文件里的节点名，通常就是 id） -> 数据 */
    private final Map<String, NpcData> npcs = new LinkedHashMap<String, NpcData>();
    /** 玩家 -> NPC -> 上次点击时间 */
    private final Map<UUID, Map<String, Long>> cooldowns = new HashMap<UUID, Map<String, Long>>();

    public NpcManager(NpcMenuPlugin plugin) {
        this.plugin = plugin;
    }

    public void load() {
        npcs.clear();
        for (NpcData npc : plugin.getStorage().loadNpcs()) {
            npcs.put(npc.key(), npc);
        }
        plugin.debug("已加载 " + npcs.size() + " 个 NPC");
    }

    public Collection<NpcData> all() {
        return npcs.values();
    }

    public Collection<String> keys() {
        return npcs.keySet();
    }

    public NpcData byKey(String key) {
        return key == null ? null : npcs.get(key);
    }

    /** 按 id 查找，忽略大小写。 */
    public NpcData byId(String id) {
        if (id == null) {
            return null;
        }
        NpcData direct = npcs.get(id);
        if (direct != null) {
            return direct;
        }
        for (NpcData npc : npcs.values()) {
            if (npc.id.equalsIgnoreCase(id)) {
                return npc;
            }
        }
        return null;
    }

    public boolean exists(String id) {
        return byId(id) != null;
    }

    public NpcData create(String id, Location location) {
        NpcData npc = new NpcData(id);
        npc.name = id;
        npc.setLocation(location);
        npc.setKey(uniqueKey(id));
        npcs.put(npc.key(), npc);
        save();
        plugin.getNpcRenderer().refresh(npc);
        return npc;
    }

    private String uniqueKey(String base) {
        String key = base;
        int i = 1;
        while (npcs.containsKey(key)) {
            key = base + "-" + (++i);
        }
        return key;
    }

    public void delete(NpcData npc) {
        if (npc == null) {
            return;
        }
        plugin.getNpcRenderer().invalidate(npc);
        npcs.remove(npc.key());
        save();
    }

    /** 修改后调用：重新渲染 + 保存。 */
    public void changed(NpcData npc) {
        if (npc == null) {
            return;
        }
        save();
        plugin.getNpcRenderer().refresh(npc);
    }

    public void save() {
        plugin.getStorage().saveNpcs();
    }

    public void refreshAll() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            plugin.getNpcRenderer().refresh(player);
        }
    }

    /** 处理一次点击（已经在主线程）。 */
    public void handleClick(Player player, NpcData npc, boolean rightClick) {
        if (player == null || npc == null) {
            return;
        }
        if (!npc.permission.isEmpty() && !player.hasPermission(npc.permission)) {
            plugin.getMsg().send(player, "menu-no-permission");
            return;
        }
        if (!checkCooldown(player, npc)) {
            return;
        }
        if (rightClick) {
            ActionRunner.run(plugin, player, npc.commands, placeholders(player, npc));
            if (!npc.menu.isEmpty()) {
                plugin.getMenuService().open(player, npc.menu, npc);
            }
        } else {
            ActionRunner.run(plugin, player, npc.leftCommands, placeholders(player, npc));
        }
    }

    private boolean checkCooldown(Player player, NpcData npc) {
        if (npc.cooldown <= 0L) {
            return true;
        }
        long now = System.currentTimeMillis();
        Map<String, Long> map = cooldowns.get(player.getUniqueId());
        if (map == null) {
            map = new HashMap<String, Long>();
            cooldowns.put(player.getUniqueId(), map);
        }
        Long last = map.get(npc.key());
        if (last != null && now - last < npc.cooldown) {
            double seconds = Math.ceil((npc.cooldown - (now - last)) / 100.0D) / 10.0D;
            plugin.getMsg().send(player, "npc-click-cooldown", "seconds", String.valueOf(seconds));
            return false;
        }
        map.put(npc.key(), now);
        return true;
    }

    public Map<String, String> placeholders(Player player, NpcData npc) {
        Map<String, String> map = new HashMap<String, String>();
        map.put("player", player == null ? "" : player.getName());
        map.put("world", player == null || player.getWorld() == null ? "" : player.getWorld().getName());
        map.put("npc", npc == null ? "" : npc.id);
        map.put("npc_name", npc == null ? "" : npc.name);
        if (npc != null) {
            map.put("npc_world", npc.world);
            map.put("npc_x", String.valueOf((int) npc.x));
            map.put("npc_y", String.valueOf((int) npc.y));
            map.put("npc_z", String.valueOf((int) npc.z));
        }
        return map;
    }

    public void onQuit(Player player) {
        cooldowns.remove(player.getUniqueId());
    }

    /** 给指令输出用的简短描述。 */
    public static String describe(NpcData npc) {
        return npc.id + " (" + npc.world + " " + Math.round(npc.x) + ", " + Math.round(npc.y) + ", "
                + Math.round(npc.z) + ")";
    }

    public List<String> ids() {
        List<String> list = new ArrayList<String>();
        for (NpcData npc : npcs.values()) {
            list.add(npc.id);
        }
        return list;
    }

    public NpcData byName(String name) {
        if (name == null) {
            return null;
        }
        String needle = name.toLowerCase(Locale.ROOT);
        for (NpcData npc : npcs.values()) {
            if (npc.id.toLowerCase(Locale.ROOT).equals(needle)) {
                return npc;
            }
        }
        return null;
    }
}
