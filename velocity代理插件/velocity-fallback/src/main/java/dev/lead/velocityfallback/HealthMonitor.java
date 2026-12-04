package dev.lead.velocityfallback;

import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.scheduler.ScheduledTask;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;

/**
 * Periodically probes the direct address of every managed route and caches the result.
 *
 * <p>All probe I/O happens on a private daemon executor. Event handlers only read the cached
 * flag, except for the initial-server event, which may wait for a single bounded probe.</p>
 */
public final class HealthMonitor {

    private final ProxyServer proxy;
    private final RouteRegistry routes;
    private final Logger logger;
    private final long intervalMillis;
    private final long timeoutMillis;
    private final int failureThreshold;
    private final int recoveryThreshold;
    private final Map<String, RouteHealth> states = new ConcurrentHashMap<>();
    private final ExecutorService probeExecutor;
    private final Object plugin;
    private volatile ScheduledTask task;
    private volatile boolean stopped;

    public HealthMonitor(ProxyServer proxy, RouteRegistry routes, FallbackConfig config,
            Logger logger, Object plugin) {
        this.proxy = proxy;
        this.routes = routes;
        this.logger = logger;
        this.intervalMillis = config.healthCheckIntervalMillis();
        this.timeoutMillis = config.probeTimeoutMillis();
        this.failureThreshold = config.failureThreshold();
        this.recoveryThreshold = config.recoveryThreshold();
        this.plugin = plugin;
        this.probeExecutor = Executors.newFixedThreadPool(
                Math.max(2, Math.min(8, routes.size())), runnable -> {
                    Thread thread = new Thread(runnable, "VelocityFallback-Probe");
                    thread.setDaemon(true);
                    return thread;
                });
        for (RouteRegistry.Route route : routes.routes()) {
            states.put(route.name(), new RouteHealth());
        }
    }

    public void start() {
        long interval = Math.max(500L, intervalMillis);
        task = proxy.getScheduler()
                .buildTask(plugin, this::tick)
                .delay(0L, TimeUnit.MILLISECONDS)
                .repeat(interval, TimeUnit.MILLISECONDS)
                .schedule();
        logger.info("Direct-address health checks started (interval {} ms, timeout {} ms).",
                interval, timeoutMillis);
    }

    public void stop() {
        stopped = true;
        ScheduledTask current = task;
        if (current != null) {
            current.cancel();
        }
        probeExecutor.shutdownNow();
        try {
            probeExecutor.awaitTermination(1L, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public boolean isHealthy(String routeName) {
        RouteHealth state = states.get(routeName);
        return state == null || state.healthy;
    }

    public boolean isFresh(String routeName) {
        RouteHealth state = states.get(routeName);
        if (state == null) {
            return true;
        }
        long last = state.lastProbeNanos;
        return last != 0L && System.nanoTime() - last < TimeUnit.MILLISECONDS.toNanos(intervalMillis);
    }

    /**
     * Runs a single probe now. Used by the login path when the cached result is stale. The caller
     * gets {@code false} on failure or timeout; a timeout does not permanently mark the route down.
     */
    public CompletableFuture<Boolean> probeNow(String routeName) {
        RouteRegistry.Route route = routes.route(routeName);
        RouteHealth state = states.get(routeName);
        if (route == null || state == null) {
            return CompletableFuture.completedFuture(true);
        }
        if (stopped || !beginProbe(state)) {
            return CompletableFuture.completedFuture(state.healthy);
        }

        CompletableFuture<Boolean> result = new CompletableFuture<>();
        probeExecutor.execute(() -> {
            boolean healthy = false;
            try {
                healthy = probe(route, state);
            } finally {
                record(route, state, healthy);
                endProbe(state);
                result.complete(healthy);
            }
        });
        return result.orTimeout(timeoutMillis + 500L, TimeUnit.MILLISECONDS)
                .exceptionally(throwable -> false);
    }

    /**
     * Reports a real connection failure from {@code KickedFromServerEvent}. This is stronger
     * evidence than a single probe, so the route is marked down immediately.
     */
    public void reportConnectionFailure(String routeName) {
        RouteHealth state = states.get(routeName);
        RouteRegistry.Route route = routes.route(routeName);
        if (state == null || route == null) {
            return;
        }
        synchronized (state) {
            state.consecutiveSuccesses = 0;
            state.consecutiveFailures++;
            state.lastError = "connection failed";
            if (state.healthy) {
                state.healthy = false;
                logger.warn("Direct route {} ({}) failed during connection; new players will use "
                                + "the hidden fallback {}.", route.name(),
                        format(route.directAddress()), format(route.fallbackAddress()));
            }
        }
    }

    private void tick() {
        if (stopped) {
            return;
        }
        for (RouteRegistry.Route route : routes.routes()) {
            if (!isFresh(route.name())) {
                probeAsync(route);
            }
        }
    }

    private void probeAsync(RouteRegistry.Route route) {
        RouteHealth state = states.get(route.name());
        if (state == null || stopped || !beginProbe(state)) {
            return;
        }
        probeExecutor.execute(() -> {
            boolean healthy = false;
            try {
                healthy = probe(route, state);
            } finally {
                record(route, state, healthy);
                endProbe(state);
            }
        });
    }

    private boolean probe(RouteRegistry.Route route, RouteHealth state) {
        InetSocketAddress address = route.directAddress();
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(address.getHostString(), address.getPort()),
                    (int) timeoutMillis);
            state.lastError = "";
            return true;
        } catch (IOException e) {
            String message = e.getMessage();
            state.lastError = e.getClass().getSimpleName()
                    + (message == null || message.isBlank() ? "" : ": " + message);
            return false;
        }
    }

    private void record(RouteRegistry.Route route, RouteHealth state, boolean healthy) {
        synchronized (state) {
            if (healthy) {
                state.consecutiveFailures = 0;
                state.consecutiveSuccesses++;
                if (!state.healthy && state.consecutiveSuccesses >= recoveryThreshold) {
                    state.healthy = true;
                    state.lastError = "";
                    logger.info("Direct route {} ({}) is healthy again; new players will use the "
                                    + "direct address.", route.name(), format(route.directAddress()));
                }
            } else {
                state.consecutiveSuccesses = 0;
                state.consecutiveFailures++;
                if (state.healthy && state.consecutiveFailures >= failureThreshold) {
                    state.healthy = false;
                    logger.warn("Direct route {} ({}) is unavailable ({}); new players will use the "
                                    + "hidden fallback {}.", route.name(),
                            format(route.directAddress()), state.lastError,
                            format(route.fallbackAddress()));
                }
            }
        }
    }

    private boolean beginProbe(RouteHealth state) {
        synchronized (state) {
            if (state.probing) {
                return false;
            }
            state.probing = true;
            state.lastProbeNanos = System.nanoTime();
            return true;
        }
    }

    private void endProbe(RouteHealth state) {
        synchronized (state) {
            state.probing = false;
        }
    }

    private static String format(InetSocketAddress address) {
        return address.getHostString() + ":" + address.getPort();
    }

    private static final class RouteHealth {
        // Read without the state monitor from event threads; the probe thread writes these
        // under the monitor, so they must be volatile for cross-thread visibility.
        private volatile boolean healthy = true;
        private boolean probing;
        private int consecutiveFailures;
        private int consecutiveSuccesses;
        private volatile long lastProbeNanos;
        private String lastError = "not probed yet";
    }
}
