package com.gtmc.tabsync;

import com.google.inject.Inject;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.connection.PostLoginEvent;
import com.velocitypowered.api.event.player.ServerPostConnectEvent;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.plugin.Plugin;
import com.velocitypowered.api.plugin.annotation.DataDirectory;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.messages.ChannelIdentifier;
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier;
import com.velocitypowered.api.proxy.player.TabList;
import com.velocitypowered.api.proxy.player.TabListEntry;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import com.velocitypowered.api.scheduler.ScheduledTask;
import com.velocitypowered.api.util.GameProfile;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.slf4j.Logger;

/**
 * GtmcTab - 让每个玩家在自己服的 TAB 列表里额外看到"其它服"在线玩家，
 * 并把整个 Velocity 的在线人数广播给子服（供后端的 tab 头部/底部显示全服人数）。
 *
 * <p>只用 Velocity 公开 API：Player#getTabList() / TabListEntry#builder()。
 * Velocity 自带按客户端协议版本编码（1.8~26.x），因此不需要自己写协议包。</p>
 *
 * <p>规则（每 refresh-interval-ms 对账一次，另外在登录/切服/退出的时机立刻触发）：
 * <ul>
 *   <li>本服玩家的条目由后端服务端自己维护，插件绝不删除；</li>
 *   <li>其它服玩家：列表里没有就补上（带皮肤属性 + 服务器标签前缀）；</li>
 *   <li>列表里有、但既不在本服也不在其它服的条目（例如切服后残留）→ 删除。</li>
 * </ul></p>
 *
 * <p>配置见数据目录下的 config.yml，改完执行 /gtmctab reload 立即生效。</p>
 */
@Plugin(
        id = "gtmctab",
        name = "GtmcTab",
        version = "1.1.0",
        description = "TAB 列表跨服互通，并向子服广播全网在线人数（带配置文件）",
        authors = {"GTMC"})
public final class GtmcTab {

    private static final String VERSION = "1.1.0";
    private static final String PERMISSION = "gtmctab.admin";

    private final ProxyServer server;
    private final Logger logger;
    private final Path dataDirectory;

    private volatile TabConfig config = TabConfig.defaults();
    private ScheduledTask refreshTask;
    private ScheduledTask broadcastTask;

    @Inject
    public GtmcTab(ProxyServer server, Logger logger, @DataDirectory Path dataDirectory) {
        this.server = server;
        this.logger = logger;
        this.dataDirectory = dataDirectory;
    }

    @Subscribe
    public void onProxyInitialize(ProxyInitializeEvent event) {
        reload();
        registerCommand();
        this.logger.info("GtmcTab {} enabled - cross-server tab list sync + network player-count broadcast", VERSION);
    }

    private void registerCommand() {
        try {
            this.server.getCommandManager().register(
                    this.server.getCommandManager().metaBuilder("gtmctab").plugin(this).build(),
                    new ReloadCommand());
        } catch (RuntimeException e) {
            this.logger.warn("注册 /gtmctab 命令失败：{}", e.toString());
        }
    }

    /** 重新读 config.yml 并按新配置重排任务。 */
    public synchronized void reload() {
        this.config = TabConfig.load(this.dataDirectory, this.logger);
        if (this.refreshTask != null) {
            this.refreshTask.cancel();
            this.refreshTask = null;
        }
        if (this.broadcastTask != null) {
            this.broadcastTask.cancel();
            this.broadcastTask = null;
        }
        TabConfig cfg = this.config;
        if (cfg.enabled) {
            Duration interval = Duration.ofMillis(cfg.refreshIntervalMs);
            this.refreshTask = this.server.getScheduler()
                    .buildTask(this, this::refreshAll)
                    .delay(interval)
                    .repeat(interval)
                    .schedule();
        }
        if (cfg.enabled && cfg.broadcastEnabled) {
            Duration interval = Duration.ofMillis(cfg.broadcastIntervalMs);
            this.broadcastTask = this.server.getScheduler()
                    .buildTask(this, this::broadcastOnline)
                    .delay(interval)
                    .repeat(interval)
                    .schedule();
        }
        this.logger.info("GtmcTab 配置已加载：跨服列表同步={}（每 {}ms），全网人数广播={}（频道 {}，每 {}ms）",
                cfg.enabled, cfg.refreshIntervalMs, cfg.broadcastEnabled, cfg.broadcastChannel, cfg.broadcastIntervalMs);
    }

    @Subscribe
    public void onPostLogin(PostLoginEvent event) {
        scheduleRefresh(this.config.postLoginDelayMs);
    }

    @Subscribe
    public void onServerPostConnect(ServerPostConnectEvent event) {
        // 切服后 Velocity 会清空列表，后端紧接着会重新下发本服名单，稍等一下再对账
        scheduleRefresh(this.config.postConnectDelayMs);
    }

    @Subscribe
    public void onDisconnect(DisconnectEvent event) {
        scheduleRefresh(this.config.disconnectDelayMs);
    }

    private void scheduleRefresh(int delayMs) {
        TabConfig cfg = this.config;
        if (!cfg.enabled || delayMs < 0) {
            return;
        }
        this.server.getScheduler()
                .buildTask(this, this::refreshAll)
                .delay(Duration.ofMillis(delayMs))
                .schedule();
    }

    private void refreshAll() {
        Collection<Player> players = this.server.getAllPlayers();
        for (Player viewer : players) {
            try {
                refresh(viewer, players);
            } catch (Throwable t) {
                this.logger.warn("刷新 {} 的 TAB 列表失败: {}", viewer.getUsername(), t.toString());
            }
        }
    }

    private void refresh(Player viewer, Collection<Player> players) {
        Optional<ServerConnection> viewerServer = viewer.getCurrentServer();
        if (viewerServer.isEmpty()) {
            return;
        }
        String myServer = viewerServer.get().getServerInfo().getName();
        TabConfig cfg = this.config;

        Set<UUID> local = new HashSet<>();
        Map<UUID, Player> remote = new LinkedHashMap<>();
        for (Player other : players) {
            Optional<ServerConnection> connection = other.getCurrentServer();
            if (connection.isEmpty()) {
                continue;
            }
            if (myServer.equals(connection.get().getServerInfo().getName())) {
                local.add(other.getUniqueId());
            } else {
                remote.put(other.getUniqueId(), other);
            }
        }

        TabList tabList = viewer.getTabList();

        // 1) 清理：既不在本服、也不在其它服的残留条目
        for (TabListEntry entry : new ArrayList<>(tabList.getEntries())) {
            UUID id = entry.getProfile().getId();
            if (id.equals(viewer.getUniqueId()) || local.contains(id) || remote.containsKey(id)) {
                continue;
            }
            tabList.removeEntry(id);
        }

        // 2) 补齐：其它服玩家
        for (Map.Entry<UUID, Player> en : remote.entrySet()) {
            UUID id = en.getKey();
            Player other = en.getValue();
            int ping = latencyOf(other);

            Optional<TabListEntry> existing = tabList.getEntry(id);
            if (existing.isPresent()) {
                TabListEntry entry = existing.get();
                if (entry.getLatency() != ping) {
                    entry.setLatency(ping);
                }
                // 配置改过 / 玩家换了子服时，标签要跟着更新（/gtmctab reload 后立即生效）
                Component wanted = displayName(other, cfg);
                if (wanted != null && !entry.getDisplayNameComponent().map(wanted::equals).orElse(false)) {
                    entry.setDisplayName(wanted);
                }
                continue;
            }

            GameProfile profile = other.getGameProfile();
            TabListEntry entry =
                    TabListEntry.builder()
                            .tabList(tabList)
                            .profile(profile)
                            .displayName(displayName(other, cfg))
                            .latency(ping)
                            .gameMode(0)
                            .listed(true)
                            .build();
            tabList.addEntry(entry);
        }
    }

    private static int latencyOf(Player player) {
        long ping = player.getPing();
        if (ping < 0) {
            return 0;
        }
        return (int) Math.min(ping, Integer.MAX_VALUE);
    }

    /** TAB 里显示的名字：前面加一个所属服标签，方便区分跨服玩家。 */
    private Component displayName(Player player, TabConfig cfg) {
        String server = player.getCurrentServer()
                .map(connection -> connection.getServerInfo().getName())
                .orElse("?");
        TabConfig.Label label = cfg.labelFor(server);
        String text = label.text().replace("{server}", server);

        List<Component> parts = new ArrayList<>();
        parts.add(Component.text("[", NamedTextColor.DARK_GRAY));
        parts.add(Component.text(text, label.color()));
        parts.add(Component.text("] ", NamedTextColor.DARK_GRAY));
        parts.add(Component.text(player.getUsername(), cfg.nameColor));
        return Component.text().append(parts).build();
    }

    /**
     * 把整个 Velocity 的在线人数发给所有子服。
     *
     * <p>载荷：大端 4 字节在线人数；online-broadcast.include-max=true 时再跟 4 字节上限。
     * 后端插件（HubCore）注册同名 incoming channel 即可拿到。</p>
     */
    private void broadcastOnline() {
        TabConfig cfg = this.config;
        if (!cfg.broadcastEnabled) {
            return;
        }
        ChannelIdentifier channel;
        try {
            channel = MinecraftChannelIdentifier.from(cfg.broadcastChannel);
        } catch (RuntimeException e) {
            this.logger.warn("online-broadcast.channel 不是合法的通道名：{}", cfg.broadcastChannel);
            return;
        }
        int online = Math.max(0, this.server.getPlayerCount());
        int max = Math.max(0, this.server.getConfiguration().getShowMaxPlayers());
        ByteBuffer buffer = ByteBuffer.allocate(cfg.broadcastIncludeMax ? 8 : 4);
        buffer.putInt(online);
        if (cfg.broadcastIncludeMax) {
            buffer.putInt(max);
        }
        byte[] payload = buffer.array();
        for (RegisteredServer registered : this.server.getAllServers()) {
            try {
                registered.sendPluginMessage(channel, payload);
            } catch (Throwable t) {
                this.logger.debug("向 {} 广播在线人数失败：{}", registered.getServerInfo().getName(), t.toString());
            }
        }
    }

    /** /gtmctab reload */
    private final class ReloadCommand implements SimpleCommand {

        @Override
        public void execute(SimpleCommand.Invocation invocation) {
            CommandSource source = invocation.source();
            if (!source.hasPermission(PERMISSION)) {
                source.sendMessage(Component.text("你没有权限执行这个命令。", NamedTextColor.RED));
                return;
            }
            reload();
            TabConfig cfg = config;
            source.sendMessage(Component.text("GtmcTab 配置已重载：", NamedTextColor.GREEN)
                    .append(Component.text("跨服列表同步=" + cfg.enabled
                            + "，全网人数广播=" + cfg.broadcastEnabled
                            + "（频道 " + cfg.broadcastChannel + "）", NamedTextColor.GRAY)));
        }
    }
}
