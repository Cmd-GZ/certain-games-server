package com.buildbattle.gtb.voice;

import com.hub.diagnostics.Failures;
import de.maxhenkel.voicechat.api.BukkitVoicechatService;
import de.maxhenkel.voicechat.api.Group;
import de.maxhenkel.voicechat.api.VoicechatApi;
import de.maxhenkel.voicechat.api.VoicechatConnection;
import de.maxhenkel.voicechat.api.VoicechatPlugin;
import de.maxhenkel.voicechat.api.VoicechatServerApi;
import de.maxhenkel.voicechat.api.events.CreateGroupEvent;
import de.maxhenkel.voicechat.api.events.Event;
import de.maxhenkel.voicechat.api.events.EventRegistration;
import de.maxhenkel.voicechat.api.events.JoinGroupEvent;
import de.maxhenkel.voicechat.api.events.LeaveGroupEvent;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Simple Voice Chat 真实实现：一局游戏 = 一个语音频道。
 *
 * <ul>
 *   <li>开局：创建（或复用）一个隐藏、不持久、隔离的频道，把全员拉进去 —— 组内语音不受距离限制；</li>
 *   <li>中途加入：立即进频道；退出/断线：离开频道；</li>
 *   <li>结束：所有人退出并删除频道（不会残留到下一局）；</li>
 *   <li>锁死（voice.lock）：游戏内取消玩家自行退组/建组/进别组的事件。</li>
 * </ul>
 *
 * <p>只在确认服务器装了 SVC 之后由 {@link VoiceChatBridge#create(Plugin)} 反射加载，
 * 所以没装 SVC 的服务器不会因为缺少 SVC 类而报 NoClassDefFoundError。</p>
 */
public final class VoiceChatHook implements VoiceChatBridge, VoicechatPlugin {

    /** 本插件的语音 ID（SVC 用来区分各插件的注册）。 */
    private static final String PLUGIN_ID = "guessthebuild";

    private final Plugin plugin;
    private final Map<UUID, UUID> memberships = new ConcurrentHashMap<>();
    private final Set<UUID> channels = ConcurrentHashMap.newKeySet();

    private volatile VoicechatServerApi api;
    private volatile Settings settings = new Settings(false, true, true, "建筑猜猜乐");
    private boolean registered;
    private BukkitTask keepTask;

    public VoiceChatHook(Plugin plugin) {
        this.plugin = plugin;
    }

    // ---------- VoicechatPlugin ----------

    @Override
    public String getPluginId() {
        return PLUGIN_ID;
    }

    @Override
    public void initialize(VoicechatApi voicechatApi) {
        if (voicechatApi instanceof VoicechatServerApi serverApi) {
            this.api = serverApi;
        }
    }

    @Override
    public void registerEvents(EventRegistration registration) {
        registration.registerEvent(CreateGroupEvent.class, this::onCreateGroup);
        registration.registerEvent(JoinGroupEvent.class, this::onJoinGroup);
        registration.registerEvent(LeaveGroupEvent.class, this::onLeaveGroup);
    }

    // ---------- VoiceChatBridge ----------

    @Override
    public void load(Settings newSettings) {
        this.settings = newSettings;
        if (!newSettings.enabled()) {
            stopKeepTask();
            memberships.forEach(this::release);
            List.copyOf(channels).forEach(this::removeChannel);
            return;
        }
        register();
        if (!memberships.isEmpty()) {
            channels.addAll(memberships.values());
            startKeepTask();
        }
    }

    @Override
    public void enter(String roomKey, Player p) {
        UUID channel = channelId(roomKey);
        memberships.put(p.getUniqueId(), channel);
        if (settings.enabled()) {
            channels.add(channel);
            assign(p.getUniqueId(), channel);
            startKeepTask();
        }
    }

    @Override
    public void exit(String roomKey, Player p) {
        exit(p.getUniqueId(), channelId(roomKey));
    }

    @Override
    public void disband(String roomKey) {
        UUID channel = channelId(roomKey);
        memberships.forEach((id, joined) -> {
            if (channel.equals(joined)) {
                exit(id, channel);
            }
        });
        removeChannel(channel);
    }

    @Override
    public void disbandAll() {
        stopKeepTask();
        memberships.forEach(this::exit);
        List.copyOf(channels).forEach(this::removeChannel);
    }

    private static UUID channelId(String roomKey) {
        return UUID.nameUUIDFromBytes((PLUGIN_ID + ":" + roomKey).getBytes(StandardCharsets.UTF_8));
    }

    private void exit(UUID id, UUID channel) {
        // 退组回调先读玩家归属，摘掉本局归属后再调用 SVC。
        if (memberships.remove(id, channel)) {
            release(id, channel);
        }
    }

    private void removeChannel(UUID channel) {
        VoicechatServerApi a = api;
        if (!channels.remove(channel) || a == null) {
            return;
        }
        try {
            if (findGroup(a, channel) != null) {
                a.removeGroup(channel);
            }
        } catch (RuntimeException ex) {
            Failures.recordAndWarn("gtb.移除语音频道", ex);
        }
    }

    private void register() {
        if (registered) {
            return;
        }
        Object loaded = Bukkit.getServicesManager().load(BukkitVoicechatService.class);
        if (!(loaded instanceof BukkitVoicechatService service)) {
            plugin.getLogger().warning("未找到 Simple Voice Chat 服务，语音频道暂不可用。");
            return;
        }
        service.registerPlugin(this);
        registered = true;
        plugin.getLogger().info("已接入 Simple Voice Chat：游戏开始后全员进入频道「"
                + settings.channelName() + "」（锁死=" + settings.lock() + "）。");
    }

    private void assign(UUID id, UUID channel) {
        VoicechatServerApi a = api;
        if (a == null || !settings.enabled()) {
            return;
        }
        VoicechatConnection connection = a.getConnectionOf(id);
        if (connection == null) {
            return;  // 语音客户端连接后由 keepAlive 补入。
        }
        try {
            if (channel.equals(groupId(connection.getGroup()))) {
                return;
            }
            Group target = findGroup(a, channel);
            if (target == null) {
                target = a.groupBuilder()
                        .setId(channel)
                        .setName(settings.channelName())
                        .setPersistent(false)
                        .setHidden(true)
                        .setType(settings.isolated() ? Group.Type.ISOLATED : Group.Type.NORMAL)
                        .build();
            }
            connection.setGroup(target);
        } catch (RuntimeException ex) {
            Failures.record("gtb.加入语音频道", ex);
        }
    }

    private void release(UUID id, UUID channel) {
        VoicechatServerApi a = api;
        if (a == null) {
            return;
        }
        try {
            VoicechatConnection connection = a.getConnectionOf(id);
            if (connection != null && channel.equals(groupId(connection.getGroup()))) {
                connection.setGroup(null);
            }
        } catch (RuntimeException ex) {
            Failures.recordAndWarn("gtb.退出语音频道", ex);
        }
    }

    private synchronized void startKeepTask() {
        if (keepTask != null || api == null || !settings.enabled()) {
            return;
        }
        // 每 2 秒兜底一次：语音连接晚到的玩家、被 SVC 踢出频道的玩家都能自动补回
        keepTask = Bukkit.getScheduler().runTaskTimer(plugin, this::keepAlive, 20L, 40L);
    }

    private synchronized void stopKeepTask() {
        if (keepTask != null) {
            keepTask.cancel();
            keepTask = null;
        }
    }

    private void keepAlive() {
        if (!settings.enabled() || memberships.isEmpty()) {
            stopKeepTask();
            return;
        }
        memberships.forEach((id, channel) -> {
            if (Bukkit.getPlayer(id) == null) {
                exit(id, channel);
            } else {
                assign(id, channel);
            }
        });
    }

    /** SVC 2.6.25 的 getGroup 在组不存在时仍可能返回空包装，直接查询组表。 */
    private static Group findGroup(VoicechatServerApi api, UUID channel) {
        for (Group group : api.getGroups()) {
            if (channel.equals(groupId(group))) {
                return group;
            }
        }
        return null;
    }

    private void onCreateGroup(CreateGroupEvent event) {
        if (settings.enabled() && settings.lock() && expectedChannel(event.getConnection()) != null) {
            deny(event);
        }
    }

    private void onJoinGroup(JoinGroupEvent event) {
        UUID requested = groupId(event.getGroup());
        UUID expected = expectedChannel(event.getConnection());
        if (requested == null || requested.equals(expected)) {
            return;
        }
        if (channels.contains(requested) || expected != null && settings.enabled() && settings.lock()) {
            deny(event);
        }
    }

    private void onLeaveGroup(LeaveGroupEvent event) {
        UUID current = groupId(event.getGroup());
        if (settings.enabled() && settings.lock() && current != null
                && current.equals(expectedChannel(event.getConnection()))) {
            deny(event);
        }
    }

    private UUID expectedChannel(VoicechatConnection connection) {
        UUID id = playerId(connection);
        return id == null ? null : memberships.get(id);
    }

    private static UUID playerId(VoicechatConnection connection) {
        if (connection == null || connection.getPlayer() == null) {
            return null;
        }
        return connection.getPlayer().getUuid();
    }

    private static UUID groupId(Group group) {
        return group == null ? null : group.getId();
    }

    private static void deny(Event event) {
        if (event.isCancellable()) {
            event.cancel();
        }
    }
}
