package com.bridge.npc;

import com.bridge.BridgePlugin;
import com.bridge.util.Text;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import net.minecraft.server.v1_8_R3.EntityArmorStand;
import net.minecraft.server.v1_8_R3.EntityPlayer;
import net.minecraft.server.v1_8_R3.MinecraftServer;
import net.minecraft.server.v1_8_R3.Packet;
import net.minecraft.server.v1_8_R3.PacketPlayOutEntity;
import net.minecraft.server.v1_8_R3.PacketPlayOutEntityDestroy;
import net.minecraft.server.v1_8_R3.PacketPlayOutEntityHeadRotation;
import net.minecraft.server.v1_8_R3.PacketPlayOutEntityMetadata;
import net.minecraft.server.v1_8_R3.PacketPlayOutNamedEntitySpawn;
import net.minecraft.server.v1_8_R3.PacketPlayOutPlayerInfo;
import net.minecraft.server.v1_8_R3.PacketPlayOutSpawnEntityLiving;
import net.minecraft.server.v1_8_R3.PlayerInteractManager;
import net.minecraft.server.v1_8_R3.WorldServer;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.craftbukkit.v1_8_R3.CraftWorld;
import org.bukkit.craftbukkit.v1_8_R3.entity.CraftPlayer;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 用发包实现的大厅 NPC：不需要任何前置插件。
 * <p>
 * 每个 NPC 会生成一个服务端的假 {@link EntityPlayer}（带皮肤），头顶浮字用隐形的盔甲架。
 */
public class NpcRenderer {

    private final BridgePlugin plugin;
    private final Map<String, Rendered> rendered = new HashMap<String, Rendered>();
    private final Map<UUID, Map<String, Integer>> viewers = new HashMap<UUID, Map<String, Integer>>();
    private final Map<Integer, String> ids = new ConcurrentHashMap<Integer, String>();
    private final Map<String, float[]> look = new HashMap<String, float[]>();

    public NpcRenderer(BridgePlugin plugin) {
        this.plugin = plugin;
    }

    private static final class Rendered {
        final Npc npc;
        final EntityPlayer entity;
        final int npcId;
        final EntityArmorStand[] lines;

        Rendered(Npc npc, EntityPlayer entity, EntityArmorStand[] lines) {
            this.npc = npc;
            this.entity = entity;
            this.npcId = entity.getId();
            this.lines = lines;
        }

        int[] allIds() {
            int[] result = new int[lines.length + 1];
            result[0] = npcId;
            for (int i = 0; i < lines.length; i++) {
                result[i + 1] = lines[i].getId();
            }
            return result;
        }
    }

    public void render(Npc npc) {
        remove(npc.getId());
        if (npc.getLocation() == null) {
            return;
        }
        World world = Bukkit.getWorld(npc.getLocation().world);
        if (world == null) {
            plugin.debug("NPC " + npc.getId() + " 所在世界不存在: " + npc.getLocation().world);
            return;
        }
        try {
            WorldServer worldServer = ((CraftWorld) world).getHandle();
            GameProfile profile = profile(npc);
            EntityPlayer entity = new EntityPlayer(MinecraftServer.getServer(), worldServer, profile,
                    new PlayerInteractManager(worldServer));
            entity.setLocation(npc.getLocation().x, npc.getLocation().y, npc.getLocation().z, npc.getYaw(), 0.0F);
            // 开启皮肤外层
            entity.getDataWatcher().watch(10, Byte.valueOf((byte) 0x7F));

            List<String> lines = npc.hologramLines();
            EntityArmorStand[] stands = new EntityArmorStand[lines.size()];
            double top = npc.getLocation().y + 0.1D + lines.size() * 0.27D;
            for (int i = 0; i < lines.size(); i++) {
                EntityArmorStand stand = new EntityArmorStand(worldServer);
                stand.setLocation(npc.getLocation().x, top - i * 0.27D, npc.getLocation().z, 0.0F, 0.0F);
                stand.setInvisible(true);
                stand.setSmall(true);
                stand.setGravity(false);
                stand.setBasePlate(false);
                stand.setArms(false);
                stand.setCustomName(lines.get(i));
                stand.setCustomNameVisible(true);
                stands[i] = stand;
            }
            Rendered r = new Rendered(npc, entity, stands);
            rendered.put(npc.getId(), r);
            ids.put(r.npcId, npc.getId());
            for (int id : r.allIds()) {
                ids.put(id, npc.getId());
            }
            refreshAll();
        } catch (Throwable t) {
            plugin.getLogger().warning("生成 NPC 失败 " + npc.getId() + ": " + t);
        }
    }

    public void remove(String npcId) {
        Rendered r = rendered.remove(npcId);
        if (r == null) {
            return;
        }
        for (int id : r.allIds()) {
            ids.remove(id);
        }
        for (Player player : Bukkit.getOnlinePlayers()) {
            send(player, new PacketPlayOutEntityDestroy(r.allIds()));
        }
        for (Map<String, Integer> perPlayer : viewers.values()) {
            perPlayer.remove(npcId);
        }
    }

    public void clear() {
        for (String id : new ArrayList<String>(rendered.keySet())) {
            remove(id);
        }
        rendered.clear();
        ids.clear();
        viewers.clear();
    }

    /** 玩家进场/换世界/重生后重新渲染可见的 NPC。 */
    public void refresh(Player player) {
        Map<String, Integer> shown = viewers.get(player.getUniqueId());
        if (shown != null) {
            Rendered[] list = rendered.values().toArray(new Rendered[0]);
            for (Rendered r : list) {
                hide(player, r);
            }
        }
        if (!player.isOnline()) {
            return;
        }
        for (Rendered r : new ArrayList<Rendered>(rendered.values())) {
            if (visible(player, r)) {
                show(player, r);
            }
        }
    }

    public void refreshAll() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            refresh(player);
        }
    }

    public void forget(Player player) {
        viewers.remove(player.getUniqueId());
    }

    public String npcAt(int entityId) {
        return ids.get(entityId);
    }

    public Map<String, Npc> npcs() {
        Map<String, Npc> map = new HashMap<String, Npc>();
        for (Rendered r : rendered.values()) {
            map.put(r.npc.getId(), r.npc);
        }
        return map;
    }

    /** 每秒调用一次：视野剔除。 */
    public void tick() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            Map<String, Integer> shown = viewers.get(player.getUniqueId());
            for (Rendered r : new ArrayList<Rendered>(rendered.values())) {
                boolean isShown = shown != null && shown.containsKey(r.npc.getId());
                if (visible(player, r)) {
                    if (!isShown) {
                        show(player, r);
                    }
                } else if (isShown) {
                    hide(player, r);
                }
            }
        }
        Iterator<Map.Entry<UUID, Map<String, Integer>>> it = viewers.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, Map<String, Integer>> entry = it.next();
            Player player = Bukkit.getPlayer(entry.getKey());
            if (player == null || !player.isOnline()) {
                it.remove();
            }
        }
    }

    /** 每 2 tick 调用一次：让 NPC 看着最近的玩家。 */
    public void tickLook() {
        for (String npcId : new ArrayList<String>(rendered.keySet())) {
            Rendered r = rendered.get(npcId);
            if (r == null) {
                continue;
            }
            Location at = new Location(r.entity.getWorld().getWorld(), r.entity.locX, r.entity.locY, r.entity.locZ);
            World world = at.getWorld();
            if (world == null) {
                continue;
            }
            Player target = null;
            double best = plugin.config().npcLookRange * plugin.config().npcLookRange;
            for (Player player : world.getPlayers()) {
                double d = player.getLocation().distanceSquared(at);
                if (d <= best) {
                    best = d;
                    target = player;
                }
            }
            if (target == null) {
                continue;
            }
            Location eye = target.getEyeLocation();
            double dx = eye.getX() - at.getX();
            double dy = eye.getY() - (at.getY() + 1.62D);
            double dz = eye.getZ() - at.getZ();
            double horizontal = Math.sqrt(dx * dx + dz * dz);
            float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
            float pitch = (float) -Math.toDegrees(Math.atan2(dy, horizontal));
            float[] last = look.get(npcId);
            if (last != null && Math.abs(last[0] - yaw) < 1.0F && Math.abs(last[1] - pitch) < 1.0F) {
                continue;
            }
            look.put(npcId, new float[]{yaw, pitch});
            for (Player player : Bukkit.getOnlinePlayers()) {
                Map<String, Integer> map = viewers.get(player.getUniqueId());
                if (map != null && map.containsKey(npcId)) {
                    send(player, new PacketPlayOutEntityHeadRotation(r.entity, angleToByte(yaw)));
                    send(player, new PacketPlayOutEntity.PacketPlayOutEntityLook(r.npcId,
                            angleToByte(yaw), angleToByte(pitch), true));
                }
            }
            r.entity.yaw = yaw;
            r.entity.pitch = pitch;
        }
    }

    private void show(Player player, Rendered r) {
        Map<String, Integer> shown = viewers.get(player.getUniqueId());
        if (shown == null) {
            shown = new HashMap<String, Integer>();
            viewers.put(player.getUniqueId(), shown);
        }
        if (shown.containsKey(r.npc.getId())) {
            return;
        }
        shown.put(r.npc.getId(), r.npcId);
        send(player, new PacketPlayOutPlayerInfo(PacketPlayOutPlayerInfo.EnumPlayerInfoAction.ADD_PLAYER, r.entity));
        send(player, new PacketPlayOutNamedEntitySpawn(r.entity));
        for (EntityArmorStand stand : r.lines) {
            send(player, new PacketPlayOutSpawnEntityLiving(stand));
        }
        send(player, new PacketPlayOutEntityMetadata(r.npcId, r.entity.getDataWatcher(), true));
        send(player, new PacketPlayOutEntityHeadRotation(r.entity, angleToByte(r.entity.yaw)));
        send(player, new PacketPlayOutEntity.PacketPlayOutEntityLook(r.npcId,
                angleToByte(r.entity.yaw), angleToByte(r.entity.pitch), true));
        // 5 tick 后把它从 TAB 列表里移除（皮肤已经下载完，还在），避免玩家列表里出现 NPC
        final Player viewer = player;
        final int npcId = r.npcId;
        final UUID uuid = player.getUniqueId();
        Bukkit.getScheduler().runTaskLater(plugin, new Runnable() {
            @Override
            public void run() {
                if (!viewer.isOnline()) {
                    return;
                }
                Map<String, Integer> map = viewers.get(uuid);
                if (map == null || !map.containsKey(r.npc.getId())) {
                    return;
                }
                send(viewer, new PacketPlayOutPlayerInfo(PacketPlayOutPlayerInfo.EnumPlayerInfoAction.REMOVE_PLAYER,
                        r.entity));
            }
        }, 5L);
    }

    private void hide(Player player, Rendered r) {
        Map<String, Integer> shown = viewers.get(player.getUniqueId());
        if (shown == null) {
            return;
        }
        if (shown.remove(r.npc.getId()) == null) {
            return;
        }
        send(player, new PacketPlayOutEntityDestroy(r.allIds()));
        send(player, new PacketPlayOutPlayerInfo(PacketPlayOutPlayerInfo.EnumPlayerInfoAction.REMOVE_PLAYER, r.entity));
    }

    private boolean visible(Player player, Rendered r) {
        if (r.npc.getLocation() == null) {
            return false;
        }
        if (player.getWorld() == null || !player.getWorld().getName().equals(r.npc.getLocation().world)) {
            return false;
        }
        double max = plugin.config().npcViewDistance;
        return player.getLocation().distanceSquared(
                new Location(player.getWorld(), r.npc.getLocation().x, r.npc.getLocation().y, r.npc.getLocation().z)) <= max * max;
    }

    private GameProfile profile(Npc npc) {
        String name = Text.strip(npc.coloredName());
        // 1.8 的 GameProfile 名字只适合 ASCII，中文名会导致皮肤拉取失败
        name = name.replaceAll("[^A-Za-z0-9_]", "");
        if (name.length() > 16) {
            name = name.substring(0, 16);
        }
        if (name.trim().isEmpty()) {
            name = "Steve";
        }
        UUID uuid = UUID.nameUUIDFromBytes(("BridgeNpc:" + npc.getId()).getBytes());
        GameProfile profile = new GameProfile(uuid, name);
        String skin = npc.getSkinName();
        if (skin == null || skin.trim().isEmpty()) {
            skin = name;
        }
        try {
            Property property = plugin.skins().getSkin(skin);
            if (property != null) {
                profile.getProperties().put("textures", property);
            }
        } catch (Throwable ignored) {
        }
        return profile;
    }

    static byte angleToByte(float angle) {
        return (byte) (int) (angle * 256.0F / 360.0F);
    }

    private void send(Player player, Packet<?> packet) {
        try {
            ((CraftPlayer) player).getHandle().playerConnection.sendPacket(packet);
        } catch (Throwable ignored) {
        }
    }
}
