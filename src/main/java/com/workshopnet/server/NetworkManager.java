package com.workshopnet.server;

import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpExchange;

import java.io.*;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

/**
 * Local Workshop-Net Network Manager (NETMAN) implementation.
 *
 * - HTTP server on configurable port (default 8181)
 * - Endpoint: /WorkshopOrder.bb (Borland Web Broker convention)
 * - Protocol: XML POST (XMLMSG DTD 1.4.0.0 / WorkshopOrder 1.4.1.0)
 * - Service registry with heartbeat; stations that stop sending ServiceLogin go offline
 * - Data store: orders, vehicles, results and the event stream (SQLite)
 */
public class NetworkManager {

    private static final Logger LOG = Logger.getLogger(NetworkManager.class.getName());

    private final int port;
    private final DataStore dataStore;
    private final ServiceRegistry serviceRegistry;
    private final RequestHandler requestHandler;
    private HttpServer httpServer;
    private ScheduledExecutorService watchdog;
    private final Set<String> reportedOffline = new HashSet<>();
    private boolean running = false;

    public NetworkManager(int port) {
        this.port = port;
        this.dataStore = new DataStore();
        this.serviceRegistry = new ServiceRegistry();
        this.requestHandler = new RequestHandler(dataStore, serviceRegistry);
    }

    public void start() throws IOException {
        dataStore.initialize();

        httpServer = HttpServer.create(new InetSocketAddress(port), 0);
        // long-polling GetEvents requests hold a thread each, so allow plenty
        httpServer.setExecutor(Executors.newCachedThreadPool());
        httpServer.createContext("/WorkshopOrder.bb", this::handleRequest);
        httpServer.createContext("/", this::handleRoot);
        httpServer.start();

        watchdog = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "netman-watchdog");
            t.setDaemon(true);
            return t;
        });
        watchdog.scheduleWithFixedDelay(this::checkHeartbeats, 10, 10, TimeUnit.SECONDS);

        running = true;
        LOG.info("Workshop-Net Network Manager started on port " + port);
        LOG.info("Endpoint: http://localhost:" + port + "/WorkshopOrder.bb");
    }

    /** A position held by a station without heartbeat for this long goes back to the queue. */
    public static volatile long STALE_HOLD_MS = 15 * 60_000;
    private final long startedMs = System.currentTimeMillis();

    /**
     * Writes an OFFLINE event once for every station whose heartbeat stopped, and gives positions held
     * by a station that is offline for longer than {@link #STALE_HOLD_MS} back to the queue (status New).
     */
    private void checkHeartbeats() {
        try {
            long now = System.currentTimeMillis();
            for (java.util.Map<String, String> p : dataStore.activePositions()) {
                String by = p.get("started_by");
                if (by == null || by.isBlank() || serviceRegistry.isOnline(by)) continue;
                long seen = Math.max(serviceRegistry.lastSeen(by), startedMs);
                if (now - seen < STALE_HOLD_MS) continue;
                int pos = Integer.parseInt(p.getOrDefault("position", "0"));
                if (dataStore.releasePosition(p.get("order_no"), pos, by, "New")) {
                    dataStore.addEvent("RELEASED", p.get("order_no"), pos, p.get("did"), by,
                            "→ New · station offline for more than " + STALE_HOLD_MS / 60_000 + " min, position returned to the queue");
                    LOG.info("Released " + p.get("order_no") + "/" + pos + " held by offline station " + by);
                }
            }
        } catch (Exception e) {
            LOG.warning("Stale position check failed: " + e.getMessage());
        }
        checkOffline();
    }

    private void checkOffline() {
        for (String dLoc : serviceRegistry.getAllLocations()) {
            boolean online = serviceRegistry.isOnline(dLoc);
            synchronized (reportedOffline) {
                if (!online && serviceRegistry.isLocationActive(dLoc) && reportedOffline.add(dLoc)) {
                    dataStore.addEvent("OFFLINE", null, 0, null, dLoc, "No heartbeat for "
                            + ServiceRegistry.ONLINE_WINDOW_MS / 1000 + " s");
                } else if (online) {
                    reportedOffline.remove(dLoc);
                }
            }
        }
    }

    public void stop() {
        if (watchdog != null) watchdog.shutdownNow();
        if (httpServer != null) {
            httpServer.stop(1);
            running = false;
            LOG.info("Network Manager stopped");
        }
    }

    public boolean isRunning() { return running; }
    public int getPort() { return port; }
    public DataStore getDataStore() { return dataStore; }
    public ServiceRegistry getServiceRegistry() { return serviceRegistry; }

    private void handleRoot(HttpExchange exchange) throws IOException {
        String info = """
            <?xml version="1.0" encoding="UTF-8"?>
            <NETMAN>
                <STATUS>RUNNING</STATUS>
                <VERSION>5.1</VERSION>
                <PROTOCOL>XMLMSG 1.4.0.0</PROTOCOL>
                <SERVICES>%d</SERVICES>
                <ORDERS>%d</ORDERS>
                <LAST_EVENT>%d</LAST_EVENT>
            </NETMAN>
            """.formatted(serviceRegistry.getServiceCount(), dataStore.getOrderCount(), dataStore.getLastEventSeq());
        sendResponse(exchange, 200, info);
    }

    private void handleRequest(HttpExchange exchange) throws IOException {
        if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            sendResponse(exchange, 200, "<MESSAGE DTD=\"XMLMSG\" VERSION=\"1.4.0.0\">"
                    + "<RESULT><STATUS>OK</STATUS></RESULT></MESSAGE>");
            return;
        }
        try {
            String requestBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            String response = requestHandler.processRequest(requestBody);
            sendResponse(exchange, 200, response);
        } catch (Exception e) {
            LOG.severe("Error processing request: " + e.getMessage());
            sendResponse(exchange, 200, buildErrorResponse("INTERNAL_ERROR", e.getMessage()));
        }
    }

    private void sendResponse(HttpExchange exchange, int code, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/xml; charset=UTF-8");
        exchange.sendResponseHeaders(code, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    private String buildErrorResponse(String code, String message) {
        return """
            <?xml version="1.0" encoding="UTF-8"?>
            <MESSAGE DTD="XMLMSG" VERSION="1.4.0.0">
                <RESULT>
                    <ERROR CODE="%s">
                        <MESSAGE>%s</MESSAGE>
                    </ERROR>
                </RESULT>
            </MESSAGE>
            """.formatted(code, message != null ? message : "Unknown error");
    }
}
