package com.npcmenu.npc;

import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import com.npcmenu.NpcMenuPlugin;
import com.npcmenu.data.NpcData;
import com.npcmenu.util.Text;
import net.minecraft.server.v1_8_R3.EntityArmorStand;
import net.minecraft.server.v1_8_R3.EntityPlayer;
import net.minecraft.server.v1_8_R3.MinecraftServer;
import net.minecraft.server.v1_8_R3.Packet;
import net.minecraft.server.v1_8_R3.PacketPlayOutEntity;
import net.minecraft.server.v1_8_R3.PacketPlayOutEntity.PacketPlayOutEntityLook;
import net.minecraft.server.v1_8_R3.PacketPlayOutEntityDestroy;
import net.minecraft.server.v1_8_R3.PacketPlayOutEntityHeadRotation;
import net.minecraft.server.v1_8_R3.PacketPlayOutEntityMetadata;
import net.minecraft.server.v1_8_R3.PacketPlayOutNamedEntitySpawn;
import net.minecraft.server.v1_8_R3.PacketPlayOutPlayerInfo;
import net.minecraft.server.v1_8_R3.PacketPlayOutPlayerInfo.EnumPlayerInfoAction;
import net.minecraft.server.v1_8_R3.PacketPlayOutSpawnEntityLiving;
import net.minecraft.server.v1_8_R3.PlayerConnection;
import net.minecraft.server.v1_8_R3.PlayerInteractManager;
import net.minecraft.server.v1_8_R3.WorldServer;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.craftbukkit.v1_8_R3.CraftWorld;
import org.bukkit.craftbukkit.v1_8_R3.entity.CraftPlayer;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 纯发包的玩家 NPC 渲染器（1.8.8 / v1_8_R3），不需要 ProtocolLib。
 * <p>
 * 每个 NPC 对应一个“假”的 EntityPlayer（缓存复用），对看得见的玩家：
 * ADD_PLAYER -> NamedEntitySpawn -> 数 tick 后 REMOVE_PLAYER（从 tab 里消失但保留皮肤）。
 */
public class NpcRenderer {

    private final NpcMenuPlugin plugin;
    /** npc uuid -> 假实体（主线程访问） */
    private final Map<UUID, Fake> fakes = new HashMap<UUID, Fake>();
    /** 玩家 uuid -> (npc 引用 -> 客户端视角) */
    private final Map<UUID, Map<String, View>> views = new HashMap<UUID, Map<String, View>>();
    /** 玩家 uuid -> (客户端实体 id -> npc 引用)，供 netty 线程安全读取 */
    private final Map<UUID, Map<Integer, String>> shownIds = new java.util.concurrent.ConcurrentHashMap<UUID, Map<Integer, String>>();

    public NpcRenderer(NpcMenuPlugin plugin) {
        this.plugin = plugin;
    }

    private static final class Fake {
        final EntityPlayer entity;
        final EntityArmorStand[] lines;
        final float baseYaw;
        final float basePitch;

        Fake(EntityPlayer entity, EntityArmorStand[] lines, float baseYaw, float basePitch) {
            this.entity = entity;
            this.lines = lines;
            this.baseYaw = baseYaw;
            this.basePitch = basePitch;
        }
    }

    private static final class View {
        final int entityId;
        final int[] lineIds;
        float yaw;
        float pitch;

        View(int entityId, int[] lineIds, float yaw, float pitch) {
            this.entityId = entityId;
            this.lineIds = lineIds;
            this.yaw = yaw;
            this.pitch = pitch;
        }
    }

    // ---------------------------------------------------------------- 对外接口

    /**
     * 由客户端实体 id 反查 NPC 的 key（只做并发安全的数据读取，可被 netty 线程调用）。
     */
    public String resolveKey(Player player, int entityId) {
        Map<Integer, String> ids = shownIds.get(player.getUniqueId());
        return ids == null ? null : ids.get(entityId);
    }

    public boolean isVisible(Player player, NpcData npc) {
        Map<String, View> map = views.get(player.getUniqueId());
        return map != null && map.containsKey(npc.key());
    }

    public Collection<Player> viewers(NpcData npc) {
        List<Player> list = new ArrayList<Player>();
        for (Map.Entry<UUID, Map<String, View>> entry : views.entrySet()) {
            if (entry.getValue().containsKey(npc.key())) {
                Player player = Bukkit.getPlayer(entry.getKey());
                if (player != null && player.isOnline()) {
                    list.add(player);
                }
            }
        }
        return list;
    }

    /** 每个 tick 组调用：按世界与距离显示/隐藏。 */
    public void tick() {
        double viewDistance = plugin.getConfig().getDouble("settings.view-distance", 48.0D);
        if (viewDistance < 1) {
            viewDistance = 48.0D;
        }
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (!player.isOnline()) {
                continue;
            }
            for (NpcData npc : plugin.getNpcManager().all()) {
                if (shouldSee(player, npc, viewDistance)) {
                    if (!isVisible(player, npc)) {
                        show(player, npc);
                    }
                } else if (isVisible(player, npc)) {
                    hide(player, npc);
                }
            }
        }
    }

    /** 每 2 tick 调用：视线跟随 + 角度同步。 */
    public void tickLook() {
        double range = plugin.getConfig().getDouble("settings.look-close-range", 8.0D);
        for (Player player : Bukkit.getOnlinePlayers()) {
            Map<String, View> map = views.get(player.getUniqueId());
            if (map == null || map.isEmpty()) {
                continue;
            }
            for (Map.Entry<String, View> entry : new ArrayList<Map.Entry<String, View>>(map.entrySet())) {
                NpcData npc = plugin.getNpcManager().byKey(entry.getKey());
                if (npc == null) {
                    continue;
                }
                Fake fake = fakes.get(npc.uuid());
                if (fake == null) {
                    continue;
                }
                float targetYaw = fake.baseYaw;
                float targetPitch = fake.basePitch;
                Location loc = npc.toLocation();
                if (npc.lookClose && loc != null && player.getWorld() != null
                        && player.getWorld().getName().equals(npc.world)
                        && loc.distance(player.getLocation()) <= range) {
                    Location eye = player.getLocation().add(0, 1.62D, 0);
                    double dx = eye.getX() - npc.x;
                    double dz = eye.getZ() - npc.z;
                    double dy = eye.getY() - (npc.y + 1.62D);
                    double horizontal = Math.sqrt(dx * dx + dz * dz);
                    targetYaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
                    targetPitch = (float) -Math.toDegrees(Math.atan2(dy, horizontal));
                }
                View view = entry.getValue();
                if (Math.abs(angleDiff(view.yaw, targetYaw)) < 1.5F
                        && Math.abs(view.pitch - targetPitch) < 1.5F) {
                    continue;
                }
                view.yaw = targetYaw;
                view.pitch = targetPitch;
                fake.entity.setLocation(npc.x, npc.y, npc.z, targetYaw, targetPitch);
                byte yaw = angleToByte(targetYaw);
                byte pitch = angleToByte(targetPitch);
                PlayerConnection connection = ((CraftPlayer) player).getHandle().playerConnection;
                connection.sendPacket(new PacketPlayOutEntityHeadRotation(fake.entity, yaw));
                connection.sendPacket(new PacketPlayOutEntityLook(fake.entity.getId(), yaw, pitch, false));
            }
        }
    }

    /** 新 NPC 建立或数据变化后调用。 */
    public void refresh(NpcData npc) {
        List<Player> viewers = new ArrayList<Player>(viewers(npc));
        for (Player player : viewers) {
            hide(player, npc);
        }
        fakes.remove(npc.uuid());
        double viewDistance = plugin.getConfig().getDouble("settings.view-distance", 48.0D);
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (shouldSee(player, npc, viewDistance)) {
                show(player, npc);
            }
        }
    }

    /** 让某个玩家重新加载全部 NPC（进服 / 换世界 / 皮肤更新后）。 */
    public void refresh(Player player) {
        hideAll(player);
        double viewDistance = plugin.getConfig().getDouble("settings.view-distance", 48.0D);
        for (NpcData npc : plugin.getNpcManager().all()) {
            if (shouldSee(player, npc, viewDistance)) {
                show(player, npc);
            }
        }
    }

    public void hideAll(Player player) {
        Map<String, View> map = views.get(player.getUniqueId());
        if (map == null) {
            return;
        }
        PlayerConnection connection = connection(player);
        if (connection == null) {
            return;
        }
        for (View view : map.values()) {
            destroy(connection, view);
        }
        map.clear();
        Map<Integer, String> ids = shownIds.get(player.getUniqueId());
        if (ids != null) {
            ids.clear();
        }
    }

    /** 删除 NPC 后清理假实体缓存。 */
    public void invalidate(NpcData npc) {
        for (Player player : new ArrayList<Player>(viewers(npc))) {
            hide(player, npc);
        }
        fakes.remove(npc.uuid());
    }

    public void clearAll() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            hideAll(player);
        }
        views.clear();
        fakes.clear();
    }

    public void onQuit(Player player) {
        views.remove(player.getUniqueId());
        shownIds.remove(player.getUniqueId());
    }

    // ---------------------------------------------------------------- 内部实现

    private boolean shouldSee(Player player, NpcData npc, double viewDistance) {
        if (player == null || !player.isOnline() || player.getWorld() == null) {
            return false;
        }
        if (!player.getWorld().getName().equals(npc.world)) {
            return false;
        }
        Location loc = npc.toLocation();
        if (loc == null) {
            return false;
        }
        return loc.distanceSquared(player.getLocation()) <= viewDistance * viewDistance;
    }

    private void show(final Player player, final NpcData npc) {
        if (player == null || !player.isOnline() || isVisible(player, npc)) {
            return;
        }
        PlayerConnection connection = connection(player);
        if (connection == null) {
            return;
        }
        Fake fake = fake(npc);
        if (fake == null) {
            return;
        }
        final EntityPlayer entity = fake.entity;
        int[] lineIds = new int[fake.lines.length];
        for (int i = 0; i < fake.lines.length; i++) {
            lineIds[i] = fake.lines[i].getId();
        }
        views.computeIfAbsent(player.getUniqueId(), k -> new HashMap<String, View>())
                .put(npc.key(), new View(entity.getId(), lineIds, fake.baseYaw, fake.basePitch));
        Map<Integer, String> ids = shownIds.computeIfAbsent(player.getUniqueId(),
                k -> new java.util.concurrent.ConcurrentHashMap<Integer, String>());
        ids.put(entity.getId(), npc.key());
        for (int lineId : lineIds) {
            ids.put(lineId, npc.key());
        }

        connection.sendPacket(new PacketPlayOutPlayerInfo(EnumPlayerInfoAction.ADD_PLAYER, entity));
        connection.sendPacket(new PacketPlayOutNamedEntitySpawn(entity));
        if (fake.lines.length > 0) {
            for (EntityArmorStand line : fake.lines) {
                connection.sendPacket(new PacketPlayOutSpawnEntityLiving(line));
            }
        }
        connection.sendPacket(new PacketPlayOutEntityMetadata(entity.getId(), entity.getDataWatcher(), true));
        connection.sendPacket(new PacketPlayOutEntityHeadRotation(entity, angleToByte(fake.baseYaw)));
        connection.sendPacket(new PacketPlayOutEntityLook(entity.getId(),
                angleToByte(fake.baseYaw), angleToByte(fake.basePitch), true));

        // 皮肤靠 ADD_PLAYER 提供，几 tick 后把条目从 tab 列表里移除
        final UUID playerId = player.getUniqueId();
        final String key = npc.key();
        Bukkit.getScheduler().runTaskLater(plugin, new Runnable() {
            @Override
            public void run() {
                Player online = Bukkit.getPlayer(playerId);
                if (online == null || !online.isOnline()) {
                    return;
                }
                Map<String, View> map = views.get(playerId);
                if (map == null || !map.containsKey(key)) {
                    return;
                }
                PlayerConnection conn = connection(online);
                if (conn != null) {
                    conn.sendPacket(new PacketPlayOutPlayerInfo(EnumPlayerInfoAction.REMOVE_PLAYER, entity));
                }
            }
        }, 5L);
    }

    private void hide(Player player, NpcData npc) {
        Map<String, View> map = views.get(player.getUniqueId());
        if (map == null) {
            return;
        }
        View view = map.remove(npc.key());
        if (view == null) {
            return;
        }
        Map<Integer, String> ids = shownIds.get(player.getUniqueId());
        if (ids != null) {
            ids.remove(view.entityId);
            for (int lineId : view.lineIds) {
                ids.remove(lineId);
            }
        }
        PlayerConnection connection = connection(player);
        if (connection != null) {
            destroy(connection, view);
        }
    }

    private void destroy(PlayerConnection connection, View view) {
        int[] ids = new int[1 + view.lineIds.length];
        ids[0] = view.entityId;
        System.arraycopy(view.lineIds, 0, ids, 1, view.lineIds.length);
        connection.sendPacket(new PacketPlayOutEntityDestroy(ids));
    }

    private PlayerConnection connection(Player player) {
        if (!(player instanceof CraftPlayer)) {
            return null;
        }
        return ((CraftPlayer) player).getHandle().playerConnection;
    }

    private Fake fake(NpcData npc) {
        Fake cached = fakes.get(npc.uuid());
        if (cached != null) {
            return cached;
        }
        World world = Bukkit.getWorld(npc.world);
        if (world == null) {
            plugin.debug("NPC " + npc.id + " 所在世界 " + npc.world + " 未加载");
            return null;
        }
        WorldServer worldServer = ((CraftWorld) world).getHandle();
        GameProfile profile = profile(npc);
        EntityPlayer entity;
        try {
            entity = new EntityPlayer(MinecraftServer.getServer(), worldServer, profile,
                    new PlayerInteractManager(worldServer));
        } catch (Throwable t) {
            plugin.getLogger().warning("创建 NPC 实体失败 " + npc.id + ": " + t);
            return null;
        }
        entity.setLocation(npc.x, npc.y, npc.z, npc.yaw, npc.pitch);
        /*
         * 1.8 客户端按 DataWatcher 下标 10 的位掩码决定画不画皮肤外层
         * （0x01 披风、0x02 外套、0x04 左袖、0x08 右袖、0x10 左裤腿、0x20 右裤腿、0x40 帽子）。
         * 真玩家这个值来自客户端的 ClientSettings 包，而假玩家永远收不到，EntityHuman
         * 构造时默认写的是 0，也就是外层全部隐藏——所以 NPC 看起来“皮肤少了一层”。
         * 这里显式全开。
         */
        entity.getDataWatcher().watch(10, Byte.valueOf((byte) 0x7F));
        // 玩家实体的头顶名字由 GameProfile 决定（见 profile()），setCustomName 在 1.8 客户端不显示
        EntityArmorStand[] lines = hologram(worldServer, npc);
        Fake fake = new Fake(entity, lines, npc.yaw, npc.pitch);
        fakes.put(npc.uuid(), fake);
        return fake;
    }

    private GameProfile profile(NpcData npc) {
        String value = npc.skinValue;
        String signature = npc.skinSignature;
        if ((value == null || value.isEmpty()) && npc.skinName != null && !npc.skinName.isEmpty()) {
            Skin skin = plugin.getSkinFetcher().cached(npc.skinName);
            if (skin != null) {
                value = skin.value;
                signature = skin.signature;
            }
        }
        GameProfile profile = new GameProfile(npc.uuid(), npc.displayProfileName());
        if (value != null && !value.isEmpty()) {
            Property property = (signature == null || signature.isEmpty())
                    ? new Property("textures", value)
                    : new Property("textures", value, signature);
            profile.getProperties().put("textures", property);
        }
        return profile;
    }

    private EntityArmorStand[] hologram(WorldServer worldServer, NpcData npc) {
        if (npc.hologram == null || npc.hologram.isEmpty()) {
            return new EntityArmorStand[0];
        }
        List<String> lines = new ArrayList<String>();
        for (String line : npc.hologram) {
            if (line != null) {
                lines.add(line);
            }
        }
        EntityArmorStand[] array = new EntityArmorStand[lines.size()];
        double lineHeight = 0.27D;
        double top = npc.y + 0.3D + (lines.size() - 1) * lineHeight;
        for (int i = 0; i < lines.size(); i++) {
            double y = top - i * lineHeight;
            EntityArmorStand stand = new EntityArmorStand(worldServer, npc.x, y, npc.z);
            stand.setInvisible(true);
            stand.setSmall(true);
            stand.setGravity(false);
            stand.setBasePlate(false);
            stand.setArms(false);
            stand.setCustomName(Text.color(lines.get(i)));
            stand.setCustomNameVisible(true);
            stand.setLocation(npc.x, y, npc.z, 0.0F, 0.0F);
            array[i] = stand;
        }
        return array;
    }

    private static float angleDiff(float a, float b) {
        float diff = (a - b) % 360.0F;
        if (diff < -180.0F) {
            diff += 360.0F;
        } else if (diff >= 180.0F) {
            diff -= 360.0F;
        }
        return diff;
    }

    public static byte angleToByte(float angle) {
        return (byte) ((int) (angle * 256.0F / 360.0F));
    }

    @SuppressWarnings("unused")
    private static void send(PlayerConnection connection, Packet<?> packet) {
        connection.sendPacket(packet);
    }
}
