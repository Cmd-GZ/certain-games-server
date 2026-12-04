package dev.lead.velocityfallback;

import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.player.ServerPostConnectEvent;
import com.velocitypowered.api.network.ProtocolVersion;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ServerConnection;
import java.net.InetSocketAddress;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;

/**
 * After a campus player has joined through the FRP entry, asks the client to reconnect to the
 * direct campus entry. The transfer packet is only understood by Minecraft 1.20.5 and newer.
 */
public final class IpTransferListener {

    private final FallbackConfig.IpRoutingConfig config;
    private final Logger logger;
    private final Map<UUID, Long> lastTransfer = new ConcurrentHashMap<>();

    public IpTransferListener(FallbackConfig.IpRoutingConfig config, Logger logger) {
        this.config = config;
        this.logger = logger;
    }

    @Subscribe(priority = -100)
    public void onServerPostConnect(ServerPostConnectEvent event) {
        if (!config.enabled() || event.getPreviousServer() != null) {
            return;
        }

        Player player = event.getPlayer();
        if (player.getProtocolVersion().getProtocol()
                < ProtocolVersion.MINECRAFT_1_20_5.getProtocol()) {
            return;
        }

        String currentServer = player.getCurrentServer()
                .map(ServerConnection::getServerInfo)
                .map(info -> info.getName())
                .orElse("");
        if (!config.serverName().equalsIgnoreCase(currentServer)) {
            return;
        }

        InetSocketAddress remote = player.getRemoteAddress();
        if (remote == null || !config.contains(remote.getAddress())) {
            return;
        }

        // A client that already entered through the direct IP must not be transferred to itself.
        if (isDirectEntry(player)) {
            return;
        }

        long now = System.currentTimeMillis();
        UUID playerId = player.getUniqueId();
        Long previous = lastTransfer.get(playerId);
        if (previous != null && previous > now) {
            return;
        }

        lastTransfer.entrySet().removeIf(entry -> entry.getValue() <= now);
        lastTransfer.put(playerId, now + config.cooldownSeconds() * 1000L);
        try {
            player.transferToHost(config.directAddress());
            logger.info("Transferring campus player {} ({}) from the FRP entry to direct entry {}:{}.",
                    player.getUsername(), remote,
                    config.directAddress().getHostString(), config.directAddress().getPort());
        } catch (RuntimeException e) {
            lastTransfer.remove(playerId);
            logger.warn("Could not transfer campus player {} ({}) to direct entry {}:{}.",
                    player.getUsername(), remote,
                    config.directAddress().getHostString(), config.directAddress().getPort(), e);
        }
    }

    private boolean isDirectEntry(Player player) {
        Optional<InetSocketAddress> virtualHost = player.getVirtualHost();
        if (virtualHost.isPresent()) {
            InetSocketAddress host = virtualHost.get();
            if (config.isDirectHost(host.getHostString())) {
                return true;
            }
            if (host.getHostString().equalsIgnoreCase(config.directAddress().getHostString())) {
                return true;
            }
        }
        return config.isDirectHost(player.getRawVirtualHost().orElse(null));
    }
}
