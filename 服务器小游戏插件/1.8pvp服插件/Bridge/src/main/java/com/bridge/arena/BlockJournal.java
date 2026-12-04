package com.bridge.arena;

import com.bridge.BridgePlugin;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.block.Block;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * 方块改动日志(自动重置地图的核心)。
 * <p>
 * 玩家每放/破一个方块，就把该位置“原来的方块”记下来；回合结束(进球/开新局)时
 * 按日志把地图还原。这样不用保存整张地图，也不用依赖 MyWorlds。
 * <p>
 * 只记录并还原 typeId:data，够 1.8 使用；不要在地图里用带文字/物品的方块(告示牌、箱子)当装饰。
 */
public class BlockJournal {

    private final BridgePlugin plugin;
    private final File file;
    /** key = "world:x:y:z" -> "typeId:data" */
    private final Map<String, String> originals = new HashMap<String, String>();

    public BlockJournal(BridgePlugin plugin, String arenaId) {
        this.plugin = plugin;
        this.file = new File(new File(plugin.getDataFolder(), "journals"), arenaId + ".journal");
    }

    public static String key(Block block) {
        return block.getWorld().getName() + ":" + block.getX() + ":" + block.getY() + ":" + block.getZ();
    }

    /** 该位置是否被玩家动过(用于“只能破坏玩家放下的方块”规则)。 */
    public boolean contains(Block block) {
        return originals.containsKey(key(block));
    }

    /**
     * 记录某个位置“被改动之前”的原始方块。
     * <p>
     * 必须传入改动前的 typeId/data：BlockPlaceEvent 触发时方块已经放下，
     * 直接读 block.getType() 记下的会是新方块，还原时等于什么都没做。
     */
    public void record(Block block, int typeId, byte data) {
        String key = key(block);
        if (originals.containsKey(key)) {
            return;
        }
        originals.put(key, typeId + ":" + data);
    }

    public int size() {
        return originals.size();
    }

    public boolean isEmpty() {
        return originals.isEmpty();
    }

    /** 还原所有被改动的位置，并清空日志。 */
    public int restore() {
        int restored = 0;
        for (Map.Entry<String, String> entry : originals.entrySet()) {
            try {
                String[] parts = entry.getKey().split(":");
                if (parts.length < 4) {
                    continue;
                }
                World world = Bukkit.getWorld(parts[0]);
                if (world == null) {
                    continue;
                }
                int x = Integer.parseInt(parts[1]);
                int y = Integer.parseInt(parts[2]);
                int z = Integer.parseInt(parts[3]);
                if (y < 0 || y > world.getMaxHeight()) {
                    continue;
                }
                String[] value = entry.getValue().split(":");
                int typeId = Integer.parseInt(value[0]);
                byte data = Byte.parseByte(value[1]);
                Block block = world.getBlockAt(x, y, z);
                block.setTypeIdAndData(typeId, data, false);
                restored++;
            } catch (Throwable t) {
                plugin.debug("还原方块失败 " + entry.getKey() + ": " + t);
            }
        }
        originals.clear();
        deleteFile();
        return restored;
    }

    public void clear() {
        originals.clear();
        deleteFile();
    }

    /** 把日志写到磁盘(用于服务器重启后还能还原地图)。 */
    public void save() {
        if (originals.isEmpty()) {
            deleteFile();
            return;
        }
        File parent = file.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            return;
        }
        try {
            DataOutputStream out = new DataOutputStream(new BufferedOutputStream(
                    new GZIPOutputStream(new FileOutputStream(file))));
            try {
                out.writeInt(originals.size());
                for (Map.Entry<String, String> entry : originals.entrySet()) {
                    String[] key = entry.getKey().split(":");
                    String[] value = entry.getValue().split(":");
                    out.writeUTF(key[0]);
                    out.writeInt(Integer.parseInt(key[1]));
                    out.writeInt(Integer.parseInt(key[2]));
                    out.writeInt(Integer.parseInt(key[3]));
                    out.writeInt(Integer.parseInt(value[0]));
                    out.writeByte(Byte.parseByte(value[1]));
                }
            } finally {
                out.close();
            }
        } catch (Throwable t) {
            plugin.getLogger().warning("保存方块日志失败 " + file.getName() + ": " + t);
        }
    }

    /** 从磁盘读回日志(不立即还原)。 */
    public boolean load() {
        originals.clear();
        if (!file.exists()) {
            return false;
        }
        try {
            DataInputStream in = new DataInputStream(new BufferedInputStream(
                    new GZIPInputStream(new FileInputStream(file))));
            try {
                int count = in.readInt();
                for (int i = 0; i < count; i++) {
                    String world = in.readUTF();
                    int x = in.readInt();
                    int y = in.readInt();
                    int z = in.readInt();
                    int typeId = in.readInt();
                    byte data = in.readByte();
                    originals.put(world + ":" + x + ":" + y + ":" + z, typeId + ":" + data);
                }
            } finally {
                in.close();
            }
            return !originals.isEmpty();
        } catch (Throwable t) {
            plugin.getLogger().warning("读取方块日志失败 " + file.getName() + ": " + t);
            return false;
        }
    }

    private void deleteFile() {
        if (file.exists() && !file.delete()) {
            plugin.getLogger().warning("无法删除方块日志 " + file.getName());
        }
    }
}
