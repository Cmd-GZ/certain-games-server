package dev.lead.joinquitbroadcast;

import com.google.inject.Inject;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.plugin.Plugin;
import com.velocitypowered.api.proxy.ProxyServer;
import org.slf4j.Logger;

/**
 * Velocity-side half of the join/quit display.
 *
 * <p>This plugin deliberately contains no message formatting or player-title logic. It only
 * detects network-wide joins and quits and forwards a small binary event to every backend
 * server. The {@code JoinQuitDisplay} Paper plugin decides how (and whether) to display it.
 */
@Plugin(
        id = "joinquitbroadcast",
        name = "JoinQuitBroadcast",
        version = "3.1.0",
        description = "Forwards network join/quit events to backend servers for display.",
        authors = {"lead"})
public final class JoinQuitBroadcastPlugin {

    private final ProxyServer proxy;
    private final Logger logger;

    @Inject
    public JoinQuitBroadcastPlugin(ProxyServer proxy, Logger logger) {
        this.proxy = proxy;
        this.logger = logger;
    }

    @Subscribe
    public void onProxyInitialize(ProxyInitializeEvent event) {
        proxy.getEventManager().register(this, new JoinQuitNotifier(proxy, logger));
        logger.info(
                "JoinQuitBroadcast enabled: forwarding join/quit events on channel {} (display is handled by JoinQuitDisplay on Paper)",
                EventSender.CHANNEL_ID);
    }
}
