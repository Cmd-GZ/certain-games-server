package dev.lead.velocityfallback;

import com.velocitypowered.api.event.EventTask;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.player.KickedFromServerEvent;
import com.velocitypowered.api.event.player.KickedFromServerEvent.RedirectPlayer;
import com.velocitypowered.api.event.player.PlayerChooseInitialServerEvent;
import com.velocitypowered.api.event.player.ServerPreConnectEvent;
import com.velocitypowered.api.event.player.ServerPreConnectEvent.ServerResult;
import com.velocitypowered.api.event.player.TabCompleteEvent;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import net.kyori.adventure.text.Component;
import org.slf4j.Logger;

/**
 * Routes new connections to the direct address when it is healthy, and to the hidden fallback
 * otherwise. The fallback address is never added to Velocity's server registry.
 */
public final class RoutingListener {

    private final RouteRegistry routes;
    private final HealthMonitor health;
    private final Logger logger;

    public RoutingListener(RouteRegistry routes, HealthMonitor health, Logger logger) {
        this.routes = routes;
        this.health = health;
        this.logger = logger;
    }

    /**
     * Runs late so that plugins which intentionally redirect or deny a connection keep their
     * result. Only a still-allowed connection to the managed direct server is rewritten.
     */
    @Subscribe(async = false, priority = -100)
    public void onServerPreConnect(ServerPreConnectEvent event) {
        RouteRegistry.Route route = routes.routeFor(event.getOriginalServer());
        if (route == null || !event.getResult().isAllowed()) {
            return;
        }

        RegisteredServer planned = event.getResult().getServer().orElse(null);
        if (planned == null
                || !planned.getServerInfo().equals(route.direct().getServerInfo())) {
            return;
        }

        if (!health.isHealthy(route.name())) {
            event.setResult(ServerResult.allowed(route.fallback()));
            logger.debug("Routing {} to the hidden fallback for {}.",
                    event.getPlayer().getUsername(), route.name());
        }
    }

    /**
     * Chooses the fallback before the first connection when the direct address is known to be
     * down, or when the cached probe is stale and a short probe fails.
     */
    @Subscribe(priority = -100)
    public EventTask onChooseInitialServer(PlayerChooseInitialServerEvent event) {
        Optional<RegisteredServer> initial = event.getInitialServer();
        if (initial.isEmpty()) {
            return completed();
        }

        RouteRegistry.Route route = routes.routeFor(initial.get());
        if (route == null) {
            return completed();
        }

        if (!health.isHealthy(route.name())) {
            event.setInitialServer(route.fallback());
            logger.debug("Initial server {} is down; using its hidden fallback.",
                    route.name());
            return completed();
        }

        if (!health.isFresh(route.name())) {
            CompletableFuture<Boolean> probe = health.probeNow(route.name())
                    .exceptionally(throwable -> false)
                    .thenApply(healthy -> {
                        if (!healthy) {
                            event.setInitialServer(route.fallback());
                            logger.debug("Initial probe for {} failed; using its hidden fallback.",
                                    route.name());
                        }
                        return healthy;
                    });
            return EventTask.resumeWhenComplete(probe);
        }

        return completed();
    }

    /**
     * A missing kick reason means the backend could not be reached (TCP failure) or the
     * connection dropped unexpectedly. In both cases the same backend's fallback address is a
     * better target than disconnecting the player. A real backend kick has a reason and is not
     * redirected here.
     */
    @Subscribe(async = false, priority = -100)
    public void onKickedFromServer(KickedFromServerEvent event) {
        if (event.getServerKickReason().isPresent()) {
            return;
        }

        RouteRegistry.Route route = routes.routeFor(event.getServer());
        if (route == null) {
            return;
        }

        health.reportConnectionFailure(route.name());
        event.setResult(RedirectPlayer.create(route.fallback(), Component.empty()));
        logger.debug("Player {} failed to connect to {}; redirected to its hidden fallback.",
                event.getPlayer().getUsername(), route.name());
    }

    /**
     * Legacy clients (1.12.2 and older) use this event for /server completion. Modern clients use
     * Brigadier, but the fallback is a raw server and is never in the registry in either case.
     */
    @Subscribe(async = false, priority = -100)
    public void onTabComplete(TabCompleteEvent event) {
        String message = event.getPartialMessage().toLowerCase(Locale.ROOT);
        if (!message.startsWith("/server ") && !message.startsWith("server ")) {
            return;
        }
        try {
            event.getSuggestions().removeIf(routes::isHiddenName);
        } catch (UnsupportedOperationException ignored) {
            // Another plugin returned an immutable suggestion list; nothing else to do.
        }
    }

    private static EventTask completed() {
        return EventTask.resumeWhenComplete(CompletableFuture.completedFuture(null));
    }
}
