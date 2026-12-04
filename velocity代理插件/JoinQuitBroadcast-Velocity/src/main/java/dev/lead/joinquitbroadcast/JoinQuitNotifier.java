package dev.lead.joinquitbroadcast;

import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.player.ServerConnectedEvent;
import com.velocitypowered.api.event.player.ServerPostConnectEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;

/**
 * Detects network-wide joins and quits.
 *
 * <p>A {@link ServerConnectedEvent} without a previous server is the player's first server on
 * this proxy, i.e. a network join. A {@link ServerConnectedEvent} with a previous server is a
 * {@code /server} switch: it sends a control event so backends cancel local fallbacks, but it is
 * never displayed. A {@link DisconnectEvent} is a network quit only if the player had previously
 * completed a join; failed logins therefore never produce a quit message.
 *
 * <p><strong>Why the announcement waits for {@link ServerPostConnectEvent}.</strong> Plugin
 * messages from the proxy travel through the player's own connection and are handed to the
 * backend by the client. On Minecraft 1.20.2+ (Paper 1.20.2+ / 26.x) the client only joins the
 * backend's <em>play</em> phase after a configuration phase, and packets received while the
 * connection is still configuring — including custom payloads — are not delivered to plugins.
 * {@link ServerConnectedEvent} fires before that configuration phase completes, so a join event
 * announced there was dropped by modern backends; their {@code JoinQuitDisplay} then fell back
 * to its delayed local message and reported the per-server player count instead of the network
 * count. {@link ServerPostConnectEvent} fires once the player is actually in the play phase
 * (immediately after {@link ServerConnectedEvent} on pre-1.20.2 backends), which is the earliest
 * point at which a plugin message is guaranteed to reach the backend.
 */
final class JoinQuitNotifier {

    private final ProxyServer proxy;
    private final EventSender sender;
    private final Set<UUID> joinedPlayers = ConcurrentHashMap.newKeySet();

    /**
     * Announcements waiting for the player's play phase, keyed by player. At most one entry per
     * player: a network join always wins over a switch that happens before the announcement
     * could be delivered.
     */
    private final Map<UUID, EventType> pendingAnnouncements = new ConcurrentHashMap<>();

    JoinQuitNotifier(ProxyServer proxy, Logger logger) {
        this.proxy = proxy;
        this.sender = new EventSender(proxy, logger);
    }

    @Subscribe
    public void onServerConnected(ServerConnectedEvent event) {
        Player player = event.getPlayer();
        UUID playerId = player.getUniqueId();

        if (event.getPreviousServer().isPresent()) {
            // A /server switch is not a network join/quit. Tell every backend to cancel its
            // delayed local fallback; the display plugin does not print anything for SWITCH.
            // Keep a pending JOIN: the player is already part of the network.
            pendingAnnouncements.putIfAbsent(playerId, EventType.SWITCH);
            return;
        }

        if (joinedPlayers.contains(playerId)) {
            return;
        }
        pendingAnnouncements.putIfAbsent(playerId, EventType.JOIN);
    }

    @Subscribe
    public void onServerPostConnect(ServerPostConnectEvent event) {
        UUID playerId = event.getPlayer().getUniqueId();
        EventType type = pendingAnnouncements.remove(playerId);
        if (type == null) {
            return;
        }

        Optional<Player> online = proxy.getPlayer(playerId);
        if (online.isEmpty()) {
            return;
        }

        if (type == EventType.JOIN) {
            joinedPlayers.add(playerId);
        }
        sender.send(type, online.get(), onlineCount(online.get(), false));
    }

    @Subscribe
    public void onDisconnect(DisconnectEvent event) {
        Player player = event.getPlayer();
        UUID playerId = player.getUniqueId();
        pendingAnnouncements.remove(playerId);
        if (!joinedPlayers.remove(playerId)) {
            return;
        }

        sender.send(EventType.QUIT, player, onlineCount(player, true));
    }

    /**
     * Mirrors the old display logic: the proxy's player count includes the player on join and
     * excludes them on quit. The presence check makes the count robust if Velocity changes that
     * ordering (or if the event is fired slightly before/after the registry update).
     */
    private int onlineCount(Player player, boolean leaving) {
        int online = proxy.getPlayerCount();
        boolean listed = proxy.getPlayer(player.getUniqueId()).isPresent();
        if (leaving ? listed : !listed) {
            online += leaving ? -1 : 1;
        }
        return Math.max(0, online);
    }
}
