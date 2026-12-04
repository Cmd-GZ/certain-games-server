package dev.lead.joinquitdisplay;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.bukkit.ChatColor;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.plugin.messaging.PluginMessageListener;
import org.bukkit.scheduler.BukkitTask;

/**
 * Paper 1.8.8 join/quit display.
 *
 * <p>Three modes are supported:
 *
 * <ul>
 *   <li>{@code proxy} - only events sent by the Velocity JoinQuitBroadcast plugin are shown;
 *       Paper's native join/quit messages are suppressed.</li>
 *   <li>{@code local} - only Paper's own join/quit events are shown. Useful without a proxy.</li>
 *   <li>{@code auto} - show the proxy event when it arrives, otherwise fall back to the local
 *       Paper event after {@code local-delay-ticks}. This is the default so the plugin also works
 *       when only the Paper side is installed.</li>
 * </ul>
 *
 * <p>All state is touched on the main server thread. Plugin messages are decoded on the network
 * thread, then handed to the scheduler before any cache or player API is used.
 */
public final class JoinQuitDisplay extends JavaPlugin
        implements Listener, PluginMessageListener, CommandExecutor, TabCompleter {

    /**
     * 1.8.8's custom-payload packet limits channel names to 20 characters. This is 15.
     */
    static final String CHANNEL = "jqdisplay:event";

    /** A switch event may arrive just before the target backend fires PlayerJoinEvent. */
    private static final long SWITCH_GRACE_MILLIS = 5000L;

    private final Map<UUID, Snapshot> snapshots = new HashMap<UUID, Snapshot>();
    private final Map<String, BukkitTask> pendingLocal = new HashMap<String, BukkitTask>();
    private final Map<UUID, RecentEvent> recentEvents = new HashMap<UUID, RecentEvent>();
    private final Map<UUID, Long> recentSwitches = new HashMap<UUID, Long>();

    private DisplayConfig config;
    private MessageRenderer renderer;
    private Sound joinSound;
    private Sound quitSound;
    private boolean warnedMalformed;
    private boolean warnedSound;

    @Override
    public void onEnable() {
        config = DisplayConfig.load(loadConfigFile());
        renderer = new MessageRenderer();
        resolveSounds();

        getServer().getMessenger().registerIncomingPluginChannel(this, CHANNEL, this);
        getServer().getPluginManager().registerEvents(this, this);

        PluginCommand command = getCommand("jqdisplay");
        if (command != null) {
            command.setExecutor(this);
            command.setTabCompleter(this);
        }

        // Keep cached display names and permission titles fresh for quit messages.
        getServer().getScheduler().runTaskTimer(this, new Runnable() {
            @Override
            public void run() {
                refreshSnapshots();
            }
        }, 100L, 100L);

        getServer().getScheduler().runTaskTimer(this, new Runnable() {
            @Override
            public void run() {
                cleanupCaches();
            }
        }, 1200L, 1200L);

        getLogger().info("JoinQuitDisplay enabled: mode=" + config.mode()
                + ", channel=" + CHANNEL
                + ", join=" + config.joinEnabled()
                + ", quit=" + config.quitEnabled()
                + ", titles=" + config.titlesEnabled()
                + ", suppress-native=" + config.suppressNativeMessages()
                + ", sounds=" + config.soundsEnabled());
    }

    @Override
    public void onDisable() {
        getServer().getScheduler().cancelTasks(this);
        cancelAllPending();
        snapshots.clear();
        recentEvents.clear();
        recentSwitches.clear();
        getServer().getMessenger().unregisterIncomingPluginChannel(this, CHANNEL, this);
    }

    /**
     * Reads config.yml as UTF-8 on every platform.
     *
     * <p>Paper 1.8.8's {@code getConfig()} uses the JVM default charset unless the JVM was started
     * with a UTF-8 file encoding. On a Chinese Windows install that means GBK, which corrupts
     * non-ASCII messages. Reading the file through an explicit UTF-8 reader avoids both the
     * mojibake and the "Default system encoding may have misread config.yml" warning.
     */
    private YamlConfiguration loadConfigFile() {
        File file = new File(getDataFolder(), "config.yml");
        if (!file.isFile()) {
            try {
                saveResource("config.yml", false);
            } catch (RuntimeException e) {
                getLogger().warning("Could not create config.yml: " + e.getMessage());
            }
        }

        if (!file.isFile()) {
            getLogger().warning("config.yml is missing; built-in defaults will be used.");
            return new YamlConfiguration();
        }

        YamlConfiguration loaded = new YamlConfiguration();
        Reader reader = null;
        try {
            reader = new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8);
            loaded.load(reader);
            return loaded;
        } catch (IOException e) {
            getLogger().warning("Could not read config.yml: " + e.getMessage());
        } catch (InvalidConfigurationException e) {
            getLogger().warning("config.yml is not valid YAML: " + e.getMessage());
        } finally {
            if (reader != null) {
                try {
                    reader.close();
                } catch (IOException ignored) {
                    // Nothing useful can be done while closing a read-only file.
                }
            }
        }

        getLogger().warning("Using built-in defaults because config.yml could not be loaded.");
        return new YamlConfiguration();
    }

    @Override
    public void onPluginMessageReceived(String channel, Player carrier, byte[] message) {
        if (!CHANNEL.equals(channel)) {
            return;
        }

        final DisplayEvent event = DisplayEvent.decode(message);
        if (event == null) {
            if (!warnedMalformed) {
                warnedMalformed = true;
                getLogger().warning("Ignoring a malformed join/quit event on " + CHANNEL
                        + " (" + (message == null ? 0 : message.length) + " bytes); "
                        + "further warnings are suppressed.");
            }
            return;
        }

        if (!isEnabled()) {
            return;
        }

        try {
            getServer().getScheduler().runTask(this, new Runnable() {
                @Override
                public void run() {
                    handleProxyEvent(event);
                }
            });
        } catch (RuntimeException e) {
            // The scheduler rejects tasks while the server is shutting down.
            getLogger().fine("Dropped a join/quit event during shutdown: " + e.getMessage());
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPlayerJoin(PlayerJoinEvent event) {
        if (config.suppressNativeMessages()) {
            event.setJoinMessage(null);
        }

        final Player player = event.getPlayer();
        cacheSnapshot(player);
        cancelPending(player.getUniqueId(), DisplayEvent.Type.QUIT);

        // A title plugin may initialize the player's title during the join tick, so refresh once
        // after the event has completed.
        getServer().getScheduler().runTaskLater(this, new Runnable() {
            @Override
            public void run() {
                if (player.isOnline()) {
                    cacheSnapshot(player);
                }
            }
        }, 1L);

        if (config.mode() == DisplayConfig.Mode.AUTO
                && consumeRecentSwitch(player.getUniqueId())) {
            // The proxy switch event can arrive before the target backend fires this join.
            // The proxy already knows about the move, so the local fallback must stay silent.
            return;
        }

        if (config.mode() == DisplayConfig.Mode.LOCAL) {
            if (config.joinEnabled()) {
                scheduleLocal(player, DisplayEvent.Type.JOIN, 1L);
            }
        } else if (config.mode() == DisplayConfig.Mode.AUTO) {
            if (config.joinEnabled()) {
                scheduleLocal(player, DisplayEvent.Type.JOIN, config.localDelayTicks());
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPlayerQuit(PlayerQuitEvent event) {
        if (config.suppressNativeMessages()) {
            event.setQuitMessage(null);
        }

        Player player = event.getPlayer();
        final UUID playerId = player.getUniqueId();
        cacheSnapshot(player);
        cancelPending(playerId, DisplayEvent.Type.JOIN);

        if (config.mode() == DisplayConfig.Mode.LOCAL) {
            if (config.quitEnabled()) {
                scheduleLocal(player, DisplayEvent.Type.QUIT, 1L);
            }
        } else if (config.mode() == DisplayConfig.Mode.AUTO) {
            if (config.quitEnabled()) {
                scheduleLocal(player, DisplayEvent.Type.QUIT, config.localDelayTicks());
            }
        }

        // In proxy mode the proxy's QUIT event needs the cached title. Keep it until the proxy
        // event has had plenty of time to arrive.
        scheduleSnapshotCleanup(playerId, 20L * 60L);
    }

    private void handleProxyEvent(DisplayEvent event) {
        if (!isEnabled() || config.mode() == DisplayConfig.Mode.LOCAL) {
            return;
        }

        UUID playerId = event.playerId();
        cancelPending(playerId, DisplayEvent.Type.JOIN);
        cancelPending(playerId, DisplayEvent.Type.QUIT);

        if (event.type() == DisplayEvent.Type.SWITCH) {
            // A /server switch is not a network join/quit. Cancel the local fallback so AUTO
            // mode does not show a spurious message on the destination server.
            recentSwitches.put(playerId, System.currentTimeMillis() + SWITCH_GRACE_MILLIS);
            return;
        }

        // A real join/quit supersedes any switch marker that is still waiting for a join.
        recentSwitches.remove(playerId);

        if (isDuplicate(playerId, event.type())) {
            return;
        }

        Snapshot snapshot = snapshots.get(playerId);
        if (event.type() == DisplayEvent.Type.JOIN) {
            Player online = getServer().getPlayer(playerId);
            if (online != null) {
                snapshot = cacheSnapshot(online);
            } else if (snapshot == null) {
                snapshot = Snapshot.fromEvent(event);
            }
        } else if (snapshot == null) {
            snapshot = Snapshot.fromEvent(event);
        }

        int serverOnline = getServer().getOnlinePlayers().size();
        if (event.type() == DisplayEvent.Type.JOIN) {
            if (getServer().getPlayer(playerId) == null) {
                // The proxy event can arrive before the backend has added the player to
                // getOnlinePlayers().
                serverOnline++;
            }
            serverOnline = Math.max(1, serverOnline);
        } else if (getServer().getPlayer(playerId) != null) {
            serverOnline--;
        }

        display(event.type(), snapshot, event.online(), Math.max(0, serverOnline), true);

        if (event.type() == DisplayEvent.Type.QUIT) {
            scheduleSnapshotCleanup(playerId, 20L * 60L);
        }
    }

    private void scheduleLocal(final Player player, final DisplayEvent.Type type, long delay) {
        final UUID playerId = player.getUniqueId();
        final String key = pendingKey(playerId, type);
        cancelPending(playerId, type);

        BukkitTask task = getServer().getScheduler().runTaskLater(this, new Runnable() {
            @Override
            public void run() {
                pendingLocal.remove(key);
                if (!isEnabled()) {
                    return;
                }
                if (type == DisplayEvent.Type.JOIN && !player.isOnline()) {
                    return;
                }
                // The proxy event may have arrived after this task was scheduled and already
                // displayed the same transition.
                if (isDuplicate(playerId, type)) {
                    return;
                }
                broadcastLocal(player, type);
            }
        }, Math.max(0L, delay));

        pendingLocal.put(key, task);
    }

    private void broadcastLocal(Player player, DisplayEvent.Type type) {
        UUID playerId = player.getUniqueId();
        Snapshot snapshot = snapshots.get(playerId);

        int online = getServer().getOnlinePlayers().size();
        if (type == DisplayEvent.Type.JOIN) {
            if (player.isOnline()) {
                snapshot = cacheSnapshot(player);
            } else if (snapshot == null) {
                return;
            }
            if (getServer().getPlayer(playerId) == null) {
                // The player is not in the online collection yet on some 1.8.8 builds.
                online++;
            }
            online = Math.max(1, online);
        } else {
            if (snapshot == null) {
                snapshot = Snapshot.fromOffline(player);
            }
            if (getServer().getPlayer(playerId) != null) {
                online--;
            }
            online = Math.max(0, online);
        }

        display(type, snapshot, online, online, true);
    }

    private void display(
            DisplayEvent.Type type,
            Snapshot snapshot,
            int online,
            int serverOnline,
            boolean record) {
        if (snapshot == null) {
            return;
        }

        boolean enabled = type == DisplayEvent.Type.JOIN ? config.joinEnabled() : config.quitEnabled();
        if (!enabled) {
            return;
        }

        String template = type == DisplayEvent.Type.JOIN ? config.joinMessage() : config.quitMessage();
        String message = renderer.render(
                template,
                snapshot.name,
                snapshot.displayName,
                snapshot.title,
                online,
                serverOnline,
                snapshot.world,
                serverName());

        if (message.isEmpty()) {
            return;
        }

        broadcast(message, type);
        if (record) {
            markDisplayed(snapshot.playerId, type);
        }
    }

    private void broadcast(String message, DisplayEvent.Type type) {
        Collection<? extends Player> recipients = getServer().getOnlinePlayers();
        for (Player recipient : recipients) {
            recipient.sendMessage(message);
        }

        if (config.logToConsole()) {
            getLogger().info(MessageRenderer.strip(message));
        }

        playSound(recipients, type);
    }

    private void playSound(Collection<? extends Player> recipients, DisplayEvent.Type type) {
        if (!config.soundsEnabled() || recipients.isEmpty()) {
            return;
        }

        Sound sound = type == DisplayEvent.Type.JOIN ? joinSound : quitSound;
        if (sound == null) {
            return;
        }

        float volume = (float) config.soundVolume();
        float pitch = (float) config.soundPitch();
        for (Player recipient : recipients) {
            recipient.playSound(recipient.getLocation(), sound, volume, pitch);
        }
    }

    private void refreshSnapshots() {
        if (!config.titlesEnabled()) {
            return;
        }

        long now = System.currentTimeMillis();
        for (Player player : getServer().getOnlinePlayers()) {
            UUID playerId = player.getUniqueId();
            Snapshot snapshot = snapshots.get(playerId);
            if (snapshot == null) {
                snapshot = new Snapshot(playerId, player.getName());
                snapshots.put(playerId, snapshot);
            }
            snapshot.displayName = player.getDisplayName();
            snapshot.world = player.getWorld().getName();
            snapshot.title = resolveTitle(player);
            snapshot.lastSeen = now;
        }
    }

    private void cleanupCaches() {
        long now = System.currentTimeMillis();
        long cutoff = now - 5L * 60L * 1000L;

        Iterator<Map.Entry<UUID, Snapshot>> snapshotIterator = snapshots.entrySet().iterator();
        while (snapshotIterator.hasNext()) {
            Map.Entry<UUID, Snapshot> entry = snapshotIterator.next();
            if (getServer().getPlayer(entry.getKey()) == null
                    && entry.getValue().lastSeen < cutoff) {
                snapshotIterator.remove();
            }
        }

        Iterator<Map.Entry<UUID, RecentEvent>> recentIterator = recentEvents.entrySet().iterator();
        while (recentIterator.hasNext()) {
            if (recentIterator.next().getValue().expiresAt < now) {
                recentIterator.remove();
            }
        }

        Iterator<Map.Entry<UUID, Long>> switchIterator = recentSwitches.entrySet().iterator();
        while (switchIterator.hasNext()) {
            if (switchIterator.next().getValue() < now) {
                switchIterator.remove();
            }
        }
    }

    /** Consumes a switch marker left by an early proxy event for this player. */
    private boolean consumeRecentSwitch(UUID playerId) {
        Long expiresAt = recentSwitches.remove(playerId);
        return expiresAt != null && expiresAt >= System.currentTimeMillis();
    }

    private void scheduleSnapshotCleanup(final UUID playerId, long delay) {
        getServer().getScheduler().runTaskLater(this, new Runnable() {
            @Override
            public void run() {
                if (getServer().getPlayer(playerId) == null) {
                    snapshots.remove(playerId);
                }
            }
        }, Math.max(1L, delay));
    }

    private Snapshot cacheSnapshot(Player player) {
        UUID playerId = player.getUniqueId();
        Snapshot snapshot = snapshots.get(playerId);
        if (snapshot == null) {
            snapshot = new Snapshot(playerId, player.getName());
            snapshots.put(playerId, snapshot);
        }

        snapshot.name = player.getName();
        snapshot.displayName = player.getDisplayName();
        snapshot.world = player.getWorld().getName();
        snapshot.title = resolveTitle(player);
        snapshot.lastSeen = System.currentTimeMillis();
        return snapshot;
    }

    private String resolveTitle(Player player) {
        if (!config.titlesEnabled()) {
            return "";
        }

        DisplayConfig.TitleEntry best = null;
        for (DisplayConfig.TitleEntry entry : config.titleEntries()) {
            boolean allowed = entry.permission().isEmpty() || player.hasPermission(entry.permission());
            if (allowed && (best == null || entry.priority() > best.priority())) {
                best = entry;
            }
        }

        String raw = best == null ? config.defaultTitle() : best.text();
        if (raw == null || raw.isEmpty()) {
            return "";
        }

        return renderer.renderTitle(
                raw,
                player.getName(),
                player.getDisplayName(),
                player.getWorld().getName(),
                serverName());
    }

    private String serverName() {
        String configured = config.serverName();
        if (configured != null && !configured.isEmpty()) {
            return configured;
        }
        return getServer().getServerName();
    }

    private String pendingKey(UUID playerId, DisplayEvent.Type type) {
        return playerId.toString() + ':' + type.name();
    }

    private void cancelPending(UUID playerId, DisplayEvent.Type type) {
        BukkitTask task = pendingLocal.remove(pendingKey(playerId, type));
        if (task != null) {
            task.cancel();
        }
    }

    private void cancelAllPending() {
        for (BukkitTask task : pendingLocal.values()) {
            task.cancel();
        }
        pendingLocal.clear();
    }

    private boolean isDuplicate(UUID playerId, DisplayEvent.Type type) {
        if (config.dedupeSeconds() <= 0) {
            return false;
        }

        RecentEvent recent = recentEvents.get(playerId);
        long now = System.currentTimeMillis();
        if (recent == null || recent.expiresAt < now) {
            recentEvents.remove(playerId);
            return false;
        }
        return recent.type == type;
    }

    private void markDisplayed(UUID playerId, DisplayEvent.Type type) {
        if (config.dedupeSeconds() <= 0) {
            recentEvents.remove(playerId);
            return;
        }
        long expiresAt = System.currentTimeMillis() + config.dedupeSeconds() * 1000L;
        recentEvents.put(playerId, new RecentEvent(type, expiresAt));
    }

    private void resolveSounds() {
        joinSound = null;
        quitSound = null;
        warnedSound = false;
        if (!config.soundsEnabled()) {
            return;
        }
        joinSound = parseSound(config.joinSound(), "sounds.join");
        quitSound = parseSound(config.quitSound(), "sounds.quit");
    }

    private Sound parseSound(String name, String path) {
        if (name == null || name.trim().isEmpty()) {
            return null;
        }
        try {
            return Sound.valueOf(name.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            if (!warnedSound) {
                warnedSound = true;
                getLogger().warning("Invalid " + path + " sound '" + name
                        + "' for this 1.8.8 server; sound is disabled. "
                        + "Use a Bukkit Sound enum name such as LEVEL_UP.");
            }
            return null;
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            showStatus(sender);
            return true;
        }

        String subcommand = args[0].toLowerCase(Locale.ROOT);
        if ("status".equals(subcommand)) {
            showStatus(sender);
        } else if ("reload".equals(subcommand)) {
            reload(sender);
        } else if ("test".equals(subcommand)) {
            runTest(sender, args);
        } else if ("title".equals(subcommand)) {
            showTitle(sender, args);
        } else if ("debug".equals(subcommand)) {
            showDebug(sender);
        } else {
            sender.sendMessage(ChatColor.RED + "用法: /" + label
                    + " [status|reload|test|title|debug]");
        }
        return true;
    }

    private void showStatus(CommandSender sender) {
        sender.sendMessage(ChatColor.GOLD + "JoinQuitDisplay " + getDescription().getVersion()
                + ChatColor.GRAY + " (Paper 1.8.8)");
        sender.sendMessage(ChatColor.GRAY + "模式: " + ChatColor.WHITE + config.mode()
                + ChatColor.GRAY + "   通道: " + ChatColor.WHITE + CHANNEL);
        sender.sendMessage(ChatColor.GRAY + "服务器名: " + ChatColor.WHITE + serverName());
        sender.sendMessage(ChatColor.GRAY + "加入播报: " + onOff(config.joinEnabled())
                + ChatColor.GRAY + "   退出播报: " + onOff(config.quitEnabled()));
        sender.sendMessage(ChatColor.GRAY + "称号: " + onOff(config.titlesEnabled())
                + ChatColor.GRAY + "   屏蔽原生消息: " + onOff(config.suppressNativeMessages()));
        sender.sendMessage(ChatColor.GRAY + "音效: " + onOff(config.soundsEnabled())
                + ChatColor.GRAY + "   缓存: " + ChatColor.WHITE + snapshots.size()
                + ChatColor.GRAY + "   延迟任务: " + ChatColor.WHITE + pendingLocal.size());
        sender.sendMessage(ChatColor.GRAY + "通道注册: " + onOff(
                getServer().getMessenger().isIncomingChannelRegistered(this, CHANNEL)));
    }

    private void runTest(CommandSender sender, String[] args) {
        if (args.length < 2
                || (!"join".equalsIgnoreCase(args[1]) && !"quit".equalsIgnoreCase(args[1]))) {
            sender.sendMessage(ChatColor.RED + "用法: /jqdisplay test <join|quit> [player]");
            return;
        }

        boolean join = "join".equalsIgnoreCase(args[1]);
        Player subject;
        if (args.length >= 3) {
            subject = getServer().getPlayerExact(args[2]);
            if (subject == null) {
                sender.sendMessage(ChatColor.RED + "找不到在线玩家: " + args[2]);
                return;
            }
        } else if (sender instanceof Player) {
            subject = (Player) sender;
        } else {
            sender.sendMessage(ChatColor.RED + "控制台必须指定一个在线玩家。");
            return;
        }

        if (join && !config.joinEnabled()) {
            sender.sendMessage(ChatColor.RED + "join.enabled 为 false，未发送测试消息。");
            return;
        }
        if (!join && !config.quitEnabled()) {
            sender.sendMessage(ChatColor.RED + "quit.enabled 为 false，未发送测试消息。");
            return;
        }

        Snapshot snapshot = cacheSnapshot(subject);
        int localOnline = getServer().getOnlinePlayers().size();
        int online = join ? Math.max(1, localOnline) : Math.max(0, localOnline - 1);
        display(join ? DisplayEvent.Type.JOIN : DisplayEvent.Type.QUIT,
                snapshot, online, online, false);

        sender.sendMessage(ChatColor.GREEN + "测试 " + (join ? "加入" : "退出")
                + " 消息已广播到本服。");
    }

    private void showTitle(CommandSender sender, String[] args) {
        if (!config.titlesEnabled()) {
            sender.sendMessage(ChatColor.RED + "titles.enabled 为 false。");
            return;
        }

        Player subject;
        if (args.length >= 2) {
            subject = getServer().getPlayerExact(args[1]);
            if (subject == null) {
                sender.sendMessage(ChatColor.RED + "找不到在线玩家: " + args[1]);
                return;
            }
        } else if (sender instanceof Player) {
            subject = (Player) sender;
        } else {
            sender.sendMessage(ChatColor.RED + "用法: /jqdisplay title <player>");
            return;
        }

        Snapshot snapshot = cacheSnapshot(subject);
        sender.sendMessage(ChatColor.GOLD + "玩家 " + subject.getName() + " 的称号");
        sender.sendMessage(ChatColor.GRAY + "显示: "
                + (snapshot.title.isEmpty() ? ChatColor.DARK_GRAY + "(空)" : snapshot.title));
        sender.sendMessage(ChatColor.GRAY + "纯文本: " + ChatColor.WHITE
                + MessageRenderer.strip(snapshot.title));
        sender.sendMessage(ChatColor.GRAY + "称号规则: " + ChatColor.WHITE
                + config.titleEntries().size() + " 条");
        for (DisplayConfig.TitleEntry entry : config.titleEntries()) {
            String permission = entry.permission().isEmpty() ? "(默认)" : entry.permission();
            sender.sendMessage(ChatColor.DARK_GRAY + " - " + permission
                    + ChatColor.GRAY + " priority=" + entry.priority()
                    + " text=" + ChatColor.WHITE + MessageRenderer.strip(entry.text()));
        }
    }

    private void reload(CommandSender sender) {
        YamlConfiguration loaded = loadConfigFile();
        config = DisplayConfig.load(loaded);
        resolveSounds();
        cancelAllPending();

        if (!config.titlesEnabled()) {
            snapshots.clear();
        } else {
            refreshSnapshots();
        }

        sender.sendMessage(ChatColor.GREEN + "JoinQuitDisplay 配置已重载。");
        showStatus(sender);
    }

    private void showDebug(CommandSender sender) {
        sender.sendMessage(ChatColor.GOLD + "JoinQuitDisplay debug");
        sender.sendMessage(ChatColor.GRAY + "Mode: " + ChatColor.WHITE + config.mode());
        sender.sendMessage(ChatColor.GRAY + "Channel: " + ChatColor.WHITE + CHANNEL
                + ChatColor.GRAY + " registered=" + ChatColor.WHITE
                + getServer().getMessenger().isIncomingChannelRegistered(this, CHANNEL));
        sender.sendMessage(ChatColor.GRAY + "Pending local tasks: " + ChatColor.WHITE
                + pendingLocal.size());
        sender.sendMessage(ChatColor.GRAY + "Snapshots: " + ChatColor.WHITE + snapshots.size()
                + ChatColor.GRAY + " recent=" + ChatColor.WHITE + recentEvents.size());
        sender.sendMessage(ChatColor.GRAY + "Local delay: " + ChatColor.WHITE
                + config.localDelayTicks() + " ticks"
                + ChatColor.GRAY + " dedupe: " + ChatColor.WHITE + config.dedupeSeconds() + "s");
        sender.sendMessage(ChatColor.GRAY + "Incoming channels:");
        for (String channel : getServer().getMessenger().getIncomingChannels()) {
            sender.sendMessage(ChatColor.DARK_GRAY + " - " + channel);
        }
    }

    @Override
    public List<String> onTabComplete(
            CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            return filter(Arrays.asList("status", "reload", "test", "title", "debug"), args[0]);
        }

        if (args.length == 2) {
            String subcommand = args[0].toLowerCase(Locale.ROOT);
            if ("test".equals(subcommand)) {
                return filter(Arrays.asList("join", "quit"), args[1]);
            }
            if ("title".equals(subcommand)) {
                return filter(playerNames(), args[1]);
            }
        }

        if (args.length == 3 && "test".equalsIgnoreCase(args[0])) {
            return filter(playerNames(), args[2]);
        }

        return Collections.emptyList();
    }

    private List<String> playerNames() {
        List<String> names = new ArrayList<String>();
        for (Player player : getServer().getOnlinePlayers()) {
            names.add(player.getName());
        }
        return names;
    }

    private static List<String> filter(Collection<String> values, String prefix) {
        String lowered = prefix == null ? "" : prefix.toLowerCase(Locale.ROOT);
        List<String> matches = new ArrayList<String>();
        for (String value : values) {
            if (value.toLowerCase(Locale.ROOT).startsWith(lowered)) {
                matches.add(value);
            }
        }
        Collections.sort(matches);
        return matches;
    }

    private static String onOff(boolean value) {
        return value ? ChatColor.GREEN + "on" : ChatColor.RED + "off";
    }

    /** Cached values needed after a player has disconnected. */
    private static final class Snapshot {

        private final UUID playerId;
        private String name;
        private String displayName;
        private String title;
        private String world;
        private long lastSeen;

        private Snapshot(UUID playerId, String name) {
            this.playerId = playerId;
            this.name = name;
            this.displayName = name;
            this.title = "";
            this.world = "";
            this.lastSeen = System.currentTimeMillis();
        }

        private static Snapshot fromEvent(DisplayEvent event) {
            Snapshot snapshot = new Snapshot(event.playerId(), event.playerName());
            snapshot.lastSeen = System.currentTimeMillis();
            return snapshot;
        }

        private static Snapshot fromOffline(Player player) {
            Snapshot snapshot = new Snapshot(player.getUniqueId(), player.getName());
            snapshot.displayName = player.getDisplayName();
            snapshot.world = player.getWorld().getName();
            snapshot.lastSeen = System.currentTimeMillis();
            return snapshot;
        }
    }

    private static final class RecentEvent {

        private final DisplayEvent.Type type;
        private final long expiresAt;

        private RecentEvent(DisplayEvent.Type type, long expiresAt) {
            this.type = type;
            this.expiresAt = expiresAt;
        }
    }
}
