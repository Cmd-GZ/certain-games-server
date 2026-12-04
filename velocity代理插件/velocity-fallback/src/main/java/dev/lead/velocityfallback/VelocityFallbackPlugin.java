package dev.lead.velocityfallback;

import com.google.inject.Inject;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.event.proxy.ProxyShutdownEvent;
import com.velocitypowered.api.plugin.Plugin;
import com.velocitypowered.api.plugin.annotation.DataDirectory;
import com.velocitypowered.api.proxy.ProxyServer;
import java.nio.file.Path;
import org.slf4j.Logger;

@Plugin(
        id = "velocityfallback",
        name = "Velocity Fallback",
        version = "1.0.0",
        description = "Direct-first backend routing with a hidden fallback address.",
        authors = {"lead"}
)
public final class VelocityFallbackPlugin {

    private final ProxyServer proxy;
    private final Logger logger;
    private final Path dataDirectory;

    private FallbackConfig config;
    private RouteRegistry routes;
    private HealthMonitor health;

    @Inject
    public VelocityFallbackPlugin(ProxyServer proxy, Logger logger,
            @DataDirectory Path dataDirectory) {
        this.proxy = proxy;
        this.logger = logger;
        this.dataDirectory = dataDirectory;
    }

    @Subscribe
    public void onProxyInitialize(ProxyInitializeEvent event) {
        try {
            config = FallbackConfig.load(dataDirectory, proxy, logger);

            if (config.ipRouting().enabled()) {
                proxy.getEventManager().register(this,
                        new IpTransferListener(config.ipRouting(), logger));
                logger.info("IP routing enabled: {} -> {}:{} for server {}.",
                        config.ipRouting().campusCidrs(),
                        config.ipRouting().directAddress().getHostString(),
                        config.ipRouting().directAddress().getPort(),
                        config.ipRouting().serverName());
            }

            if (!config.enabled()) {
                logger.info("Velocity Fallback is disabled by config.toml.");
                return;
            }

            routes = new RouteRegistry(proxy, config, logger);
            if (routes.size() == 0) {
                logger.warn("No [servers.*] routes are configured. Add entries to {} and restart.",
                        dataDirectory.resolve(FallbackConfig.FILE_NAME));
                return;
            }

            health = new HealthMonitor(proxy, routes, config, logger, this);
            health.start();
            proxy.getEventManager().register(this,
                    new RoutingListener(routes, health, logger));
            logger.info("Velocity Fallback enabled for {} route(s): {}",
                    routes.size(), routes.describe());
        } catch (Exception e) {
            logger.error("Velocity Fallback could not start. Check {}.",
                    dataDirectory.resolve(FallbackConfig.FILE_NAME), e);
        }
    }

    @Subscribe
    public void onProxyShutdown(ProxyShutdownEvent event) {
        if (health != null) {
            health.stop();
        }
    }
}
