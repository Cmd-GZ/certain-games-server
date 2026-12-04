package dev.lead.velocityfallback;

import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import com.velocitypowered.api.proxy.server.ServerInfo;
import java.net.InetSocketAddress;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;

/**
 * Resolves the logical servers configured in {@code velocity.toml} to their hidden fallback
 * {@link RegisteredServer} instances.
 */
public final class RouteRegistry {

    /**
     * Reserved suffix for the hidden fallback server. The raw server is deliberately not
     * registered in Velocity's server map, so it never appears in {@code /server}.
     */
    public static final String FALLBACK_SUFFIX = "__fallback";

    private final Map<String, Route> routes;
    private final Set<String> hiddenNames;

    public RouteRegistry(ProxyServer proxy, FallbackConfig config, Logger logger) {
        Map<String, Route> built = new LinkedHashMap<>();
        Set<String> hidden = new LinkedHashSet<>();

        for (FallbackConfig.RouteConfig configured : config.routes().values()) {
            RegisteredServer direct = proxy.getServer(configured.name()).orElseThrow(
                    () -> new IllegalStateException("Server disappeared: " + configured.name()));
            InetSocketAddress directAddress = direct.getServerInfo().getAddress();
            InetSocketAddress fallbackAddress = configured.fallbackAddress();

            String fallbackName = configured.name() + FALLBACK_SUFFIX;
            RegisteredServer fallback = proxy.createRawRegisteredServer(
                    new ServerInfo(fallbackName, fallbackAddress));

            built.put(configured.name(), new Route(configured.name(), direct, fallback,
                    directAddress, fallbackAddress));
            hidden.add(fallbackName);
            logger.info("Route {}: direct {} -> hidden fallback {}", configured.name(),
                    format(directAddress), format(fallbackAddress));
        }

        this.routes = Collections.unmodifiableMap(built);
        this.hiddenNames = Collections.unmodifiableSet(hidden);
    }

    /**
     * Returns the route when {@code server} is the real, registered direct server for a route.
     * The hidden fallback deliberately does not resolve to a route, which prevents redirect loops.
     */
    public Route routeFor(RegisteredServer server) {
        Route route = routes.get(server.getServerInfo().getName());
        if (route != null && route.direct().getServerInfo().equals(server.getServerInfo())) {
            return route;
        }
        return null;
    }

    public Route route(String name) {
        return routes.get(name);
    }

    public Collection<Route> routes() {
        return routes.values();
    }

    public Set<String> hiddenNames() {
        return hiddenNames;
    }

    public boolean isHiddenName(String name) {
        for (String hiddenName : hiddenNames) {
            if (hiddenName.equalsIgnoreCase(name)) {
                return true;
            }
        }
        return false;
    }

    public int size() {
        return routes.size();
    }

    public String describe() {
        return routes.values().stream()
                .map(route -> route.name() + "=" + format(route.directAddress()) + "/"
                        + format(route.fallbackAddress()))
                .collect(Collectors.joining(", "));
    }

    private static String format(InetSocketAddress address) {
        return address.getHostString() + ":" + address.getPort();
    }

    public record Route(String name, RegisteredServer direct, RegisteredServer fallback,
            InetSocketAddress directAddress, InetSocketAddress fallbackAddress) {
    }
}
