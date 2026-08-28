package com.strillos.cyclemc.api;

import com.strillos.cyclemc.CyclePlugin;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Level;

/**
 * Read-only JSON endpoint over the JDK's built-in HTTP server.
 *
 * Deliberately read-only: writes go through RCON, which already has command
 * dispatch, permissions and an audit trail. A second write path here would be
 * another thing to secure for no capability gained.
 *
 * Routes (GET only):
 * <pre>
 *   /health   liveness - no token, touches no Bukkit state, so it answers
 *             even while the server is still starting up
 *   /stats    TPS, MSPT, memory, per-world counts
 *   /players  online player detail
 *   /cycle    CycleMC state
 * </pre>
 *
 * Everything but /health requires: Authorization: Bearer TOKEN
 */
public final class ApiServer {

    private final CyclePlugin plugin;
    private final Snapshots snapshots;

    private HttpServer server;
    private ThreadPoolExecutor executor;
    private BukkitTask refreshTask;
    private String token;

    public ApiServer(CyclePlugin plugin) {
        this.plugin = plugin;
        this.snapshots = new Snapshots(plugin);
    }

    /**
     * Starts the endpoint if configured. Never throws: a misconfigured or
     * already-taken port must not take the rest of the plugin down with it,
     * since cycle management is why the plugin exists and this is a bolt-on.
     */
    public void start() {
        FileConfiguration cfg = plugin.getConfig();

        if (!cfg.getBoolean("api.enabled", false)) {
            plugin.getLogger().info("HTTP API disabled (api.enabled: false).");
            return;
        }

        token = cfg.getString("api.token", "");
        if (token == null || token.isBlank()) {
            plugin.getLogger().warning(
                "HTTP API is enabled but api.token is empty - refusing to start it. "
                + "Set a long random api.token in CycleMC/config.yml, then /cycle reload.");
            return;
        }

        String bind = cfg.getString("api.bind", "0.0.0.0");
        int port    = cfg.getInt("api.port", 8123);
        int period  = Math.max(1, cfg.getInt("api.refresh-ticks", 20));

        try {
            server = HttpServer.create(new InetSocketAddress(bind, port), 0);
        } catch (IOException | IllegalArgumentException e) {
            plugin.getLogger().log(Level.WARNING,
                "HTTP API could not bind " + bind + ":" + port + " - endpoint disabled, "
                + "the rest of CycleMC is unaffected.", e);
            server = null;
            return;
        }

        server.createContext("/health",  ex -> handle(ex, this::health,       false));
        server.createContext("/stats",   ex -> handle(ex, snapshots::stats,   true));
        server.createContext("/players", ex -> handle(ex, snapshots::players, true));
        server.createContext("/cycle",   ex -> handle(ex, snapshots::cycle,   true));

        // Daemon threads so a missed shutdown can never wedge JVM exit. Two is
        // plenty for a dashboard poller - handlers only copy a cached string.
        AtomicInteger n = new AtomicInteger();
        executor = (ThreadPoolExecutor) Executors.newFixedThreadPool(2, r -> {
            Thread t = new Thread(r, "CycleMC-api-" + n.incrementAndGet());
            t.setDaemon(true);
            return t;
        });
        server.setExecutor(executor);
        server.start();

        refreshTask = new BukkitRunnable() {
            @Override public void run() { snapshots.refresh(); }
        }.runTaskTimer(plugin, 1L, period);

        plugin.getLogger().info("HTTP API listening on " + bind + ":" + port
            + " (refresh every " + period + " ticks).");
    }

    /** Idempotent - safe to call when start() bailed out early. */
    public void stop() {
        if (refreshTask != null) {
            refreshTask.cancel();
            refreshTask = null;
        }
        if (server != null) {
            server.stop(0);
            server = null;
        }
        if (executor != null) {
            executor.shutdownNow();
            try {
                executor.awaitTermination(2, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            executor = null;
        }
    }

    // -----------------------------------------------------------------------
    // Request handling
    // -----------------------------------------------------------------------

    private interface Payload {
        String get();
    }

    private void handle(HttpExchange ex, Payload payload, boolean requireAuth) throws IOException {
        try {
            if (!"GET".equalsIgnoreCase(ex.getRequestMethod())) {
                send(ex, 405, error("Only GET is supported."));
                return;
            }
            if (requireAuth && !authorised(ex)) {
                // No WWW-Authenticate header on purpose: this is a token check,
                // not a browser login, and that header only raises a password
                // prompt no one can satisfy.
                send(ex, 401, error("Missing or invalid bearer token."));
                return;
            }

            String body = payload.get();
            if (body == null) {
                send(ex, 503, error("Snapshot not ready yet - retry shortly."));
                return;
            }
            send(ex, 200, body);
        } catch (Exception e) {
            plugin.getLogger().log(Level.WARNING, "HTTP API handler failed", e);
            try {
                send(ex, 500, error("Internal error."));
            } catch (IOException ignored) {
                // Client already gone; nothing useful left to do.
            }
        } finally {
            ex.close();
        }
    }

    private boolean authorised(HttpExchange ex) {
        String header = ex.getRequestHeaders().getFirst("Authorization");
        if (header == null) return false;
        header = header.trim();
        if (!header.regionMatches(true, 0, "Bearer ", 0, 7)) return false;
        String presented = header.substring(7).trim();

        // Constant-time: a plain equals() leaks the shared secret prefix to
        // anyone patient enough to time a few thousand requests.
        return MessageDigest.isEqual(
            presented.getBytes(StandardCharsets.UTF_8),
            token.getBytes(StandardCharsets.UTF_8));
    }

    private String health() {
        return Json.obj()
            .put("status", "ok")
            .put("plugin", plugin.getName())
            .put("version", plugin.getPluginMeta().getVersion())
            .endObj();
    }

    private static String error(String message) {
        return Json.obj().put("error", message).endObj();
    }

    private static void send(HttpExchange ex, int code, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(code, bytes.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(bytes);
        }
    }
}
