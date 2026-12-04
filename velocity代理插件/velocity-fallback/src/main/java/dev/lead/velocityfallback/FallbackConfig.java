package dev.lead.velocityfallback;

import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.tomlj.Toml;
import org.tomlj.TomlArray;
import org.tomlj.TomlParseResult;
import org.tomlj.TomlTable;

/**
 * Parsed {@code plugins/velocityfallback/config.toml}.
 */
public final class FallbackConfig {

    public static final String FILE_NAME = "config.toml";

    private static final String DEFAULT_CONFIG = """
            # Velocity Fallback configuration.
            #
            # Each [servers.<name>] entry adds a hidden fallback route for a server
            # that is already declared in velocity.toml [servers].
            #
            # <name> must exactly match the logical server name in velocity.toml.
            # fallback-address is the intranet-penetration (frp / other tunnel)
            # address of the SAME backend server. It is never registered with
            # Velocity, so players cannot see it in /server or the server list.
            #
            # Example:
            # [servers.minigame]
            # fallback-address = "frp.example.com:25566"
            #
            # [servers.lobby]
            # fallback-address = "frp.example.com:25567"

            enabled = true

            # How often the direct address is probed, in milliseconds.
            health-check-interval-millis = 3000

            # TCP connect timeout for each probe, in milliseconds.
            probe-timeout-millis = 800

            # Consecutive failed probes before the direct route is considered down.
            failure-threshold = 2

            # Consecutive successful probes before a down direct route is restored.
            recovery-threshold = 1

            # Experimental: after a player logs in through the FRP entry, send a
            # Minecraft transfer packet that makes the client reconnect to the direct
            # entry. This only works for clients 1.20.5 or newer.
            #
            # Keep this disabled behind campus NAT. FRP only sees the public egress
            # IP, not the private 10.x address, so campus-cidrs must contain public
            # campus egress ranges. Misclassification sends external players to an
            # unreachable private address.
            #
            # Recommended instead:
            #   external players -> xyx.gtmc.top (SRV -> FRP)
            #   campus players   -> direct.xyx.gtmc.top or 10.204.2.28:25560
            #
            # [ip-routing]
            # enabled = false
            # server = "minigame"
            # direct-address = "10.204.2.28:25560"
            # campus-cidrs = ["198.51.100.0/24"]
            # cooldown-seconds = 120
            # direct-hosts = ["10.204.2.28"]

            [servers]
            """;

    private final boolean enabled;
    private final long healthCheckIntervalMillis;
    private final long probeTimeoutMillis;
    private final int failureThreshold;
    private final int recoveryThreshold;
    private final Map<String, RouteConfig> routes;
    private final IpRoutingConfig ipRouting;

    private FallbackConfig(boolean enabled, long healthCheckIntervalMillis, long probeTimeoutMillis,
            int failureThreshold, int recoveryThreshold, Map<String, RouteConfig> routes,
            IpRoutingConfig ipRouting) {
        this.enabled = enabled;
        this.healthCheckIntervalMillis = healthCheckIntervalMillis;
        this.probeTimeoutMillis = probeTimeoutMillis;
        this.failureThreshold = failureThreshold;
        this.recoveryThreshold = recoveryThreshold;
        this.routes = Collections.unmodifiableMap(new LinkedHashMap<>(routes));
        this.ipRouting = Objects.requireNonNull(ipRouting, "ipRouting");
    }

    public static FallbackConfig load(Path dataDirectory, ProxyServer proxy, Logger logger)
            throws IOException {
        Objects.requireNonNull(dataDirectory, "dataDirectory");
        Objects.requireNonNull(proxy, "proxy");
        Objects.requireNonNull(logger, "logger");

        Files.createDirectories(dataDirectory);
        Path file = dataDirectory.resolve(FILE_NAME);
        if (Files.notExists(file)) {
            Files.writeString(file, DEFAULT_CONFIG, StandardCharsets.UTF_8);
            logger.info("Created default configuration at {}. Add [servers.*] routes and restart.",
                    file);
        }

        TomlParseResult parsed = Toml.parse(file);
        if (parsed.hasErrors()) {
            String errors = parsed.errors().stream()
                    .map(Object::toString)
                    .collect(Collectors.joining("\n"));
            throw new IllegalArgumentException("Invalid " + file + ":\n" + errors);
        }

        boolean enabled = booleanValue(parsed, "enabled", true);
        long interval = longValue(parsed, "health-check-interval-millis", 3000L);
        long timeout = longValue(parsed, "probe-timeout-millis", 800L);
        int failureThreshold = intValue(parsed, "failure-threshold", 2);
        int recoveryThreshold = intValue(parsed, "recovery-threshold", 1);

        if (interval < 500L) {
            throw new IllegalArgumentException("health-check-interval-millis must be >= 500");
        }
        if (timeout < 100L || timeout > 30_000L) {
            throw new IllegalArgumentException("probe-timeout-millis must be between 100 and 30000");
        }
        if (failureThreshold < 1) {
            throw new IllegalArgumentException("failure-threshold must be >= 1");
        }
        if (recoveryThreshold < 1) {
            throw new IllegalArgumentException("recovery-threshold must be >= 1");
        }

        Map<String, RouteConfig> routes = new LinkedHashMap<>();
        if (enabled) {
            TomlTable servers = parsed.getTable("servers");
            if (servers != null) {
                for (String name : servers.keySet()) {
                    TomlTable entry = servers.getTable(name);
                    if (entry == null) {
                        throw new IllegalArgumentException(
                                "servers." + name + " must be a table containing fallback-address");
                    }
                    String fallbackText = entry.getString("fallback-address");
                    if (fallbackText == null || fallbackText.isBlank()) {
                        throw new IllegalArgumentException(
                                "servers." + name + ".fallback-address is required");
                    }

                    InetSocketAddress fallbackAddress;
                    try {
                        fallbackAddress = AddressParser.parse(fallbackText);
                    } catch (IllegalArgumentException e) {
                        throw new IllegalArgumentException(
                                "servers." + name + ".fallback-address: " + e.getMessage(), e);
                    }

                    RegisteredServer direct = proxy.getServer(name).orElseThrow(
                            () -> new IllegalArgumentException("servers." + name
                                    + " does not exist in velocity.toml [servers]"));
                    if (sameAddress(direct.getServerInfo().getAddress(), fallbackAddress)) {
                        throw new IllegalArgumentException("servers." + name
                                + " fallback-address is identical to its velocity.toml address");
                    }

                    String hiddenName = name + RouteRegistry.FALLBACK_SUFFIX;
                    if (proxy.getServer(hiddenName).isPresent()) {
                        throw new IllegalArgumentException("velocity.toml already contains a server named "
                                + hiddenName + ", which is reserved for the hidden fallback");
                    }

                    routes.put(name, new RouteConfig(name, fallbackAddress));
                }
            }
        }

        IpRoutingConfig ipRouting = loadIpRouting(parsed, proxy);
        return new FallbackConfig(enabled, interval, timeout, failureThreshold,
                recoveryThreshold, routes, ipRouting);
    }

    private static IpRoutingConfig loadIpRouting(TomlParseResult parsed, ProxyServer proxy) {
        TomlTable table = parsed.getTable("ip-routing");
        if (table == null || !booleanValue(table, "enabled", false)) {
            return IpRoutingConfig.disabled();
        }

        String directText = table.getString("direct-address");
        if (directText == null || directText.isBlank()) {
            throw new IllegalArgumentException("ip-routing.direct-address is required");
        }
        InetSocketAddress directAddress;
        try {
            directAddress = AddressParser.parse(directText);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("ip-routing.direct-address: " + e.getMessage(), e);
        }

        String serverName = stringValue(table, "server", "minigame");
        if (proxy.getServer(serverName).isEmpty()) {
            throw new IllegalArgumentException("ip-routing.server '" + serverName
                    + "' does not exist in velocity.toml [servers]");
        }

        TomlArray cidrArray = table.getArray("campus-cidrs");
        if (cidrArray == null || cidrArray.isEmpty()) {
            throw new IllegalArgumentException("ip-routing.campus-cidrs must contain at least one CIDR");
        }
        List<Ipv4Cidr> campusCidrs = new ArrayList<>();
        for (int i = 0; i < cidrArray.size(); i++) {
            String text = cidrArray.getString(i);
            if (text == null || text.isBlank()) {
                throw new IllegalArgumentException("ip-routing.campus-cidrs[" + i + "] is empty");
            }
            try {
                campusCidrs.add(Ipv4Cidr.parse(text));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("ip-routing.campus-cidrs[" + i + "]: "
                        + e.getMessage(), e);
            }
        }

        long cooldown = longValue(table, "cooldown-seconds", 120L);
        if (cooldown < 10L || cooldown > 3600L) {
            throw new IllegalArgumentException("ip-routing.cooldown-seconds must be between 10 and 3600");
        }

        Set<String> directHosts = new LinkedHashSet<>();
        TomlArray hostsArray = table.getArray("direct-hosts");
        if (hostsArray != null) {
            for (int i = 0; i < hostsArray.size(); i++) {
                String host = hostsArray.getString(i);
                if (host != null && !host.isBlank()) {
                    directHosts.add(normalizeHost(host));
                }
            }
        }
        if (directHosts.isEmpty()) {
            directHosts.add(normalizeHost(directAddress.getHostString()));
        }

        // Resolve once so the transfer target is a real address and logs are readable.
        InetAddress resolvedDirect;
        try {
            resolvedDirect = InetAddress.getByName(directAddress.getHostString());
        } catch (UnknownHostException e) {
            throw new IllegalArgumentException("ip-routing.direct-address cannot be resolved: "
                    + directText, e);
        }
        directAddress = new InetSocketAddress(resolvedDirect, directAddress.getPort());

        return new IpRoutingConfig(true, serverName, directAddress, List.copyOf(campusCidrs),
                Set.copyOf(directHosts), cooldown);
    }

    private static String stringValue(TomlTable table, String key, String fallback) {
        String value = table.getString(key);
        return value == null ? fallback : value;
    }

    private static String normalizeHost(String host) {
        String value = host.trim().toLowerCase(Locale.ROOT);
        if (value.startsWith("[")) {
            int closing = value.indexOf(']');
            if (closing > 0) {
                return value.substring(1, closing);
            }
        }
        int firstColon = value.indexOf(':');
        if (firstColon > 0 && firstColon == value.lastIndexOf(':')) {
            return value.substring(0, firstColon);
        }
        return value;
    }

    private static boolean sameAddress(InetSocketAddress first, InetSocketAddress second) {
        return first.getPort() == second.getPort()
                && first.getHostString().equalsIgnoreCase(second.getHostString());
    }

    private static boolean booleanValue(TomlTable table, String key, boolean fallback) {
        Boolean value = table.getBoolean(key);
        return value == null ? fallback : value;
    }

    private static long longValue(TomlTable table, String key, long fallback) {
        Long value = table.getLong(key);
        return value == null ? fallback : value;
    }

    private static int intValue(TomlTable table, String key, int fallback) {
        Long value = table.getLong(key);
        if (value == null) {
            return fallback;
        }
        if (value < Integer.MIN_VALUE || value > Integer.MAX_VALUE) {
            throw new IllegalArgumentException(key + " is out of range");
        }
        return value.intValue();
    }

    public boolean enabled() {
        return enabled;
    }

    public long healthCheckIntervalMillis() {
        return healthCheckIntervalMillis;
    }

    public long probeTimeoutMillis() {
        return probeTimeoutMillis;
    }

    public int failureThreshold() {
        return failureThreshold;
    }

    public int recoveryThreshold() {
        return recoveryThreshold;
    }

    public Map<String, RouteConfig> routes() {
        return routes;
    }

    public IpRoutingConfig ipRouting() {
        return ipRouting;
    }

    public record RouteConfig(String name, InetSocketAddress fallbackAddress) {
        public RouteConfig {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(fallbackAddress, "fallbackAddress");
        }
    }

    /**
     * Optional post-login transfer from the FRP entry to the direct campus entry.
     */
    public record IpRoutingConfig(boolean enabled, String serverName, InetSocketAddress directAddress,
            List<Ipv4Cidr> campusCidrs, Set<String> directHosts, long cooldownSeconds) {

        public IpRoutingConfig {
            Objects.requireNonNull(serverName, "serverName");
            Objects.requireNonNull(directAddress, "directAddress");
            Objects.requireNonNull(campusCidrs, "campusCidrs");
            Objects.requireNonNull(directHosts, "directHosts");
        }

        public static IpRoutingConfig disabled() {
            return new IpRoutingConfig(false, "minigame",
                    InetSocketAddress.createUnresolved("127.0.0.1", 25565),
                    List.of(), Set.of(), 120L);
        }

        public boolean contains(InetAddress address) {
            if (!enabled || address == null) {
                return false;
            }
            for (Ipv4Cidr cidr : campusCidrs) {
                if (cidr.contains(address)) {
                    return true;
                }
            }
            return false;
        }

        public boolean isDirectHost(String host) {
            return enabled && host != null
                    && directHosts.contains(FallbackConfig.normalizeHost(host));
        }
    }
}
