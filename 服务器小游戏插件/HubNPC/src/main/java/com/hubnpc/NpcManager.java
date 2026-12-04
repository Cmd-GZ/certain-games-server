package com.hubnpc;

import com.destroystokyo.paper.SkinParts;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** NPC 的生成、持久化、皮肤与右键指令。 */
final class NpcManager {

    private static final long CLICK_COOLDOWN_MS = 400L;
    private static final String PROXY_CHANNEL = "BungeeCord";
    /** 与 JoinQuitBroadcast 约定的元数据 key（字符串必须一致）。 */
    private static final String TRANSFER_METADATA = "hubnpc:transferring";
    private static final long TRANSFER_TTL_TICKS = 20L * 15;

    private final HubNPCPlugin plugin;
    private final NamespacedKey keyId;
    private final File file;
    private final Map<String, NpcData> npcs = new LinkedHashMap<>();
    private final Map<UUID, String> idByEntity = new HashMap<>();
    private final Map<UUID, Map<String, Long>> clickCooldown = new HashMap<>();

    NpcManager(HubNPCPlugin plugin) {
        this.plugin = plugin;
        this.keyId = new NamespacedKey(plugin, "npc-id");
        this.file = new File(plugin.getDataFolder(), "npcs.yml");
    }

    // ---------------------------------------------------------------- 持久化

    void load() {
        if (!file.exists()) {
            return;
        }
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection root = yaml.getConfigurationSection("npcs");
        if (root == null) {
            return;
        }
        for (String id : root.getKeys(false)) {
            ConfigurationSection section = root.getConfigurationSection(id);
            if (section == null) {
                continue;
            }
            NpcData data = readNpc(id, section);
            if (data == null) {
                plugin.getLogger().warning("NPC 数据损坏，已跳过：" + id);
                continue;
            }
            npcs.put(id, data);
            idByEntity.put(data.entityId, id);
        }
    }

    private static NpcData readNpc(String id, ConfigurationSection section) {
        String uuidText = section.getString("entity");
        if (uuidText == null) {
            return null;
        }
        NpcData data = new NpcData(id);
        try {
            data.entityId = UUID.fromString(uuidText);
        } catch (IllegalArgumentException ex) {
            return null;
        }
        data.world = section.getString("world", "world");
        data.x = section.getDouble("x");
        data.y = section.getDouble("y");
        data.z = section.getDouble("z");
        data.yaw = (float) section.getDouble("yaw");
        data.pitch = (float) section.getDouble("pitch");
        data.displayName = section.getString("name", id);
        data.description = normalizeDescription(section.getString("description"));
        data.skinName = section.getString("skin-name");
        data.skinValue = section.getString("skin-value");
        data.skinSignature = section.getString("skin-signature");
        data.commands.addAll(section.getStringList("commands"));
        return data;
    }

    void save() {
        YamlConfiguration yaml = new YamlConfiguration();
        ConfigurationSection root = yaml.createSection("npcs");
        for (NpcData data : npcs.values()) {
            ConfigurationSection section = root.createSection(data.id);
            section.set("entity", data.entityId.toString());
            section.set("world", data.world);
            section.set("x", data.x);
            section.set("y", data.y);
            section.set("z", data.z);
            section.set("yaw", data.yaw);
            section.set("pitch", data.pitch);
            section.set("name", data.displayName);
            section.set("description", data.description);
            section.set("skin-name", data.skinName);
            section.set("skin-value", data.skinValue);
            section.set("skin-signature", data.skinSignature);
            section.set("commands", data.commands);
        }
        try {
            yaml.save(file);
        } catch (IOException ex) {
            plugin.getLogger().warning("保存 npcs.yml 失败：" + ex.getMessage());
        }
    }

    // ---------------------------------------------------------------- 查询

    NpcData get(String id) {
        return npcs.get(id);
    }

    Collection<NpcData> all() {
        return npcs.values();
    }

    Collection<String> ids() {
        return npcs.keySet();
    }

    int size() {
        return npcs.size();
    }

    /** NPC 实体的业务 id；不是本插件生成的 NPC 时返回 null。 */
    String idOf(Entity entity) {
        if (entity == null) {
            return null;
        }
        String id = idByEntity.get(entity.getUniqueId());
        if (id != null) {
            return id;
        }
        id = entity.getPersistentDataContainer().get(keyId, PersistentDataType.STRING);
        if (id != null) {
            idByEntity.put(entity.getUniqueId(), id);
        }
        return id;
    }

    boolean isNpc(Entity entity) {
        return idOf(entity) != null;
    }

    Mannequin entity(NpcData data) {
        return entity(data, false);
    }

    Mannequin entity(NpcData data, boolean loadChunk) {
        World world = Bukkit.getWorld(data.world);
        if (world == null) {
            return null;
        }
        Entity entity = world.getEntity(data.entityId);
        if (entity instanceof Mannequin mannequin) {
            return mannequin;
        }
        if (!loadChunk) {
            return null;
        }
        int chunkX = Location.locToBlock(data.x) >> 4;
        int chunkZ = Location.locToBlock(data.z) >> 4;
        if (!world.isChunkLoaded(chunkX, chunkZ)) {
            try {
                world.getChunkAt(chunkX, chunkZ).load();
            } catch (Throwable t) {
                return null;
            }
        }
        entity = world.getEntity(data.entityId);
        return entity instanceof Mannequin mannequin ? mannequin : null;
    }

    // ---------------------------------------------------------------- 生成 / 修改

    NpcData create(String id, String displayName, Location location) {
        NpcData data = new NpcData(id);
        data.displayName = displayName;
        data.updateLocation(location);

        Mannequin mannequin = location.getWorld().spawn(
                location, Mannequin.class, CreatureSpawnEvent.SpawnReason.CUSTOM);
        data.entityId = mannequin.getUniqueId();
        apply(mannequin, data);

        npcs.put(id, data);
        idByEntity.put(data.entityId, id);
        save();
        return data;
    }

    void apply(Mannequin mannequin, NpcData data) {
        mannequin.setPersistent(true);
        mannequin.setRemoveWhenFarAway(false);
        mannequin.setInvulnerable(true);
        mannequin.setSilent(true);
        mannequin.setGravity(false);
        mannequin.setCollidable(false);
        mannequin.setAI(false);
        mannequin.setImmovable(true);
        mannequin.setSkinParts(SkinParts.allParts());
        // 传 null 才会隐藏描述行；Component.empty() 仍然会渲染成一整行空白。
        mannequin.setDescription(data.description == null ? null : Text.parse(data.description));
        mannequin.customName(Text.parse(data.displayName));
        mannequin.setCustomNameVisible(true);
        mannequin.getPersistentDataContainer().set(keyId, PersistentDataType.STRING, data.id);
        if (data.hasSkinData()) {
            try {
                mannequin.setProfile(
                        SkinService.profile(data.skinName, data.skinValue, data.skinSignature));
            } catch (Throwable t) {
                plugin.getLogger().warning("应用 NPC 皮肤失败（" + data.id + "）：" + t.getMessage());
            }
        }
    }

    boolean remove(String id) {
        NpcData data = npcs.remove(id);
        if (data == null) {
            return false;
        }
        idByEntity.remove(data.entityId);
        Mannequin mannequin = entity(data, true);
        if (mannequin != null) {
            mannequin.remove();
        }
        save();
        return true;
    }

    void rename(NpcData data, String displayName) {
        data.displayName = displayName;
        Mannequin mannequin = entity(data);
        if (mannequin != null) {
            mannequin.customName(Text.parse(displayName));
        }
        save();
    }

    /** 设置副标题；null / 空白表示清除（传 null 才不渲染那一行）。 */
    void setDescription(NpcData data, String description) {
        data.description = normalizeDescription(description);
        Mannequin mannequin = entity(data);
        if (mannequin != null) {
            mannequin.setDescription(data.description == null ? null : Text.parse(data.description));
        }
        save();
    }

    private static String normalizeDescription(String description) {
        return description == null || description.isBlank() ? null : description;
    }

    void move(NpcData data, Location location) {
        data.updateLocation(location);
        Mannequin mannequin = entity(data, true);
        if (mannequin != null) {
            mannequin.teleport(location);
            mannequin.setRotation(location.getYaw(), location.getPitch());
            mannequin.setBodyYaw(location.getYaw());
        }
        save();
    }

    // ---------------------------------------------------------------- 朝向玩家

    private double gazeRange;
    private int gazeInterval;
    private BukkitTask gazeTask;

    /** 玩家进入 range 格时 NPC 转身看他；range <= 0 表示关闭。 */
    void startGaze(double range, int intervalTicks) {
        if (gazeTask != null) {
            gazeTask.cancel();
            gazeTask = null;
        }
        gazeRange = range;
        gazeInterval = Math.max(1, intervalTicks);
        if (range <= 0) {
            return;
        }
        gazeTask = Bukkit.getScheduler().runTaskTimer(
                plugin, this::updateGaze, gazeInterval, gazeInterval);
    }

    double gazeRange() {
        return gazeRange;
    }

    int gazeInterval() {
        return gazeInterval;
    }

    private void updateGaze() {
        if (npcs.isEmpty()) {
            return;
        }
        double rangeSq = gazeRange * gazeRange;
        for (NpcData data : npcs.values()) {
            Mannequin mannequin = entity(data);
            if (mannequin == null) {
                continue;
            }
            Player target = nearestPlayer(mannequin, rangeSq);
            if (target == null) {
                face(mannequin, data.yaw, data.pitch);
            } else {
                faceToward(mannequin, target);
            }
        }
    }

    private static Player nearestPlayer(Mannequin mannequin, double rangeSq) {
        Player nearest = null;
        double best = rangeSq;
        Location at = mannequin.getLocation();
        for (Player player : mannequin.getWorld().getPlayers()) {
            if (player.getGameMode() == GameMode.SPECTATOR) {
                continue;
            }
            double distance = player.getLocation().distanceSquared(at);
            if (distance <= best) {
                best = distance;
                nearest = player;
            }
        }
        return nearest;
    }

    private static void faceToward(Mannequin mannequin, Player player) {
        double dx = player.getX() - mannequin.getX();
        double dz = player.getZ() - mannequin.getZ();
        double dy = player.getEyeLocation().getY() - mannequin.getEyeLocation().getY();
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz)));
        face(mannequin, yaw, pitch);
    }

    /** 角度没变就不写，省掉每轮无意义的实体元数据包。 */
    private static void face(Mannequin mannequin, float yaw, float pitch) {
        boolean same = Math.abs(wrapDegrees(mannequin.getYaw() - yaw)) < 0.5f
                && Math.abs(mannequin.getPitch() - pitch) < 0.5f
                && Math.abs(wrapDegrees(mannequin.getBodyYaw() - yaw)) < 0.5f;
        if (same) {
            return;
        }
        mannequin.setRotation(yaw, pitch);
        mannequin.setBodyYaw(yaw);
    }

    private static float wrapDegrees(float angle) {
        angle %= 360f;
        if (angle >= 180f) {
            angle -= 360f;
        } else if (angle < -180f) {
            angle += 360f;
        }
        return angle;
    }

    void setSkin(NpcData data, String playerName, SkinService.SkinData skin) {
        data.skinName = playerName;
        data.skinValue = skin.value();
        data.skinSignature = skin.signature();
        Mannequin mannequin = entity(data);
        if (mannequin != null) {
            mannequin.setProfile(SkinService.profile(skin));
        }
        save();
    }

    void resetSkin(NpcData data) {
        data.skinName = null;
        data.skinValue = null;
        data.skinSignature = null;
        Mannequin mannequin = entity(data);
        if (mannequin != null) {
            mannequin.setProfile(Mannequin.defaultProfile());
        }
        save();
    }

    void addCommand(NpcData data, String command) {
        data.commands.add(command);
        save();
    }

    boolean removeCommand(NpcData data, int index) {
        if (index < 1 || index > data.commands.size()) {
            return false;
        }
        data.commands.remove(index - 1);
        save();
        return true;
    }

    void clearCommands(NpcData data) {
        data.commands.clear();
        save();
    }

    // ---------------------------------------------------------------- 右键

    /** 处理右键；返回 false 表示这个实体不是本插件的 NPC。 */
    boolean handleClick(Player player, Entity entity) {
        String id = idOf(entity);
        if (id == null) {
            return false;
        }
        NpcData data = npcs.get(id);
        if (data == null) {
            return true;
        }

        long now = System.currentTimeMillis();
        Map<String, Long> timestamps =
                clickCooldown.computeIfAbsent(player.getUniqueId(), key -> new HashMap<>());
        Long last = timestamps.get(id);
        if (last != null && now - last < CLICK_COOLDOWN_MS) {
            return true;
        }
        timestamps.put(id, now);

        for (String raw : data.commands) {
            runCommand(player, data, raw);
        }
        return true;
    }

    private void runCommand(Player player, NpcData data, String raw) {
        String command = raw
                .replace("{player}", player.getName())
                .replace("{npc}", data.id)
                .replace("{world}", player.getWorld().getName());
        if (command.regionMatches(true, 0, "console:", 0, "console:".length())) {
            String body = clean(command.substring("console:".length()));
            if (serverTarget(body) != null) {
                plugin.getLogger().warning("NPC 指令 server 需要玩家身份，console: 下无法切服");
                return;
            }
            dispatch(Bukkit.getConsoleSender(), body);
            return;
        }
        String body = clean(command.regionMatches(true, 0, "player:", 0, "player:".length())
                ? command.substring("player:".length())
                : command);
        if (body.isEmpty()) {
            return;
        }
        String server = serverTarget(body);
        if (server != null) {
            sendConnect(player, server);
            return;
        }
        dispatch(player, body);
    }

    /** `server <子服名>` → 子服名；其他指令返回 null。 */
    private static String serverTarget(String command) {
        String[] parts = command.split("\\s+");
        if (parts.length != 2 || !parts[0].equalsIgnoreCase("server")) {
            return null;
        }
        return parts[1];
    }

    /**
     * /server 是代理端（Velocity/BungeeCord）的命令，本服命令表里没有，
     * 用 dispatchCommand 永远执行不到；改发 BungeeCord 通道的 Connect，让代理端切服。
     * Velocity 的 Connect 只读一个字段（目标服名），玩家名要带就得用 ConnectOther，
     * 多写一个玩家名会让它把玩家名当服名、静默忽略。
     */
    private void sendConnect(Player player, String server) {
        Set<String> channels = player.getListeningPluginChannels();
        if (!channels.contains(PROXY_CHANNEL)) {
            plugin.getLogger().warning("切服失败：" + player.getName() + " -> " + server
                    + "，该玩家的连接上没有 BungeeCord 插件消息通道。已注册通道：" + channels
                    + "。请确认玩家是经代理（Velocity）进服，且 velocity.toml 的 "
                    + "bungee-plugin-message-channel = true（改完要重启代理）。");
            return;
        }
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(buffer)) {
            out.writeUTF("Connect");
            out.writeUTF(server);
        } catch (IOException ex) {
            plugin.getLogger().warning("发送切服消息失败：" + ex.getMessage());
            return;
        }
        player.sendPluginMessage(plugin, PROXY_CHANNEL, buffer.toByteArray());
        markTransferring(player);
        plugin.getLogger().info("NPC 切服：" + player.getName() + " -> " + server);
    }

    /**
     * 转服时后端只看到一次普通退出，JoinQuitBroadcast 靠这个元数据把「退出服务器」播报按掉。
     * 15 秒后自动清除，防止切服失败（服名写错等）后被误判成转服。
     */
    private void markTransferring(Player player) {
        player.setMetadata(TRANSFER_METADATA, new FixedMetadataValue(plugin, System.currentTimeMillis()));
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (player.isOnline()) {
                player.removeMetadata(TRANSFER_METADATA, plugin);
            }
        }, TRANSFER_TTL_TICKS);
    }

    private static String clean(String command) {
        String clean = command.trim();
        if (clean.startsWith("/")) {
            clean = clean.substring(1).trim();
        }
        return clean;
    }

    private void dispatch(CommandSender sender, String command) {
        if (command.isEmpty()) {
            return;
        }
        try {
            Bukkit.dispatchCommand(sender, command);
        } catch (Throwable t) {
            plugin.getLogger().warning("NPC 指令执行失败：/" + command + " - " + t.getMessage());
        }
    }

    void clearCooldowns(UUID playerId) {
        clickCooldown.remove(playerId);
    }

    // ---------------------------------------------------------------- 副本清理

    /**
     * 带本插件标签、但不是 npcs.yml 里登记的那只实体（复制粘贴区块、回档等留下的副本）。
     * 只能看到已加载区块里的实体。
     */
    List<Mannequin> findOrphans() {
        List<Mannequin> orphans = new ArrayList<>();
        for (World world : Bukkit.getWorlds()) {
            for (Entity entity : world.getEntities()) {
                if (!(entity instanceof Mannequin mannequin)) {
                    continue;
                }
                String id = mannequin.getPersistentDataContainer()
                        .get(keyId, PersistentDataType.STRING);
                if (id == null) {
                    continue;
                }
                NpcData data = npcs.get(id);
                if (data != null && data.entityId.equals(mannequin.getUniqueId())) {
                    continue;
                }
                orphans.add(mannequin);
            }
        }
        return orphans;
    }

    int removeAll(Collection<Mannequin> entities) {
        int removed = 0;
        for (Mannequin mannequin : entities) {
            if (!mannequin.isValid()) {
                continue;
            }
            mannequin.remove();
            removed++;
        }
        return removed;
    }

    // ---------------------------------------------------------------- 区块加载

    void onEntitiesLoaded(Collection<Entity> entities) {
        for (Entity entity : entities) {
            if (entity instanceof Mannequin mannequin) {
                String id = mannequin.getPersistentDataContainer()
                        .get(keyId, PersistentDataType.STRING);
                if (id == null) {
                    continue;
                }
                NpcData data = npcs.get(id);
                if (data != null) {
                    idByEntity.put(entity.getUniqueId(), id);
                    apply(mannequin, data);
                }
            }
        }
    }

    /** 插件启用时把已经加载的 NPC 再套一遍设置（防止旧实体缺标记）。 */
    void reapplyLoaded() {
        List<Entity> loaded = new ArrayList<>();
        for (World world : Bukkit.getWorlds()) {
            loaded.addAll(world.getEntities());
        }
        onEntitiesLoaded(loaded);
    }
}
