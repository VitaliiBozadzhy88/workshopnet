package com.workshopnet.aligner;

import com.workshopnet.model.ConnectionConfig;
import com.workshopnet.model.NetEvent;
import com.workshopnet.model.Order;
import com.workshopnet.model.OrderPosition;
import com.workshopnet.model.OrderStatus;
import com.workshopnet.protocol.WorkshopNetXmlBuilder;
import com.workshopnet.protocol.WorkshopNetXmlParser;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Keeps one wheel-alignment station in step with NETMAN and the other stations:
 * <ul>
 *   <li>{@link #fetch()} — which alignment jobs this station may show (New, sent to everybody or
 *       to this DLoc, or already in work here) and which were taken by another station;</li>
 *   <li>{@link #claim(String)} — takes a job into work; the first station wins;</li>
 *   <li>{@link #heartbeat(String)} — ServiceLogin, so NETMAN and the DMS see the station online;</li>
 *   <li>{@link #watchEvents(Runnable)} — long-polls GetEvents and triggers a refresh the moment
 *       another station takes a job or the DMS sends a new one.</li>
 * </ul>
 */
public class StationSync {

    public static final String DID = "AWNTXWA000";
    private static final String FAMILY = "AWNTXWA";

    public enum ClaimState { TAKEN, REJECTED, OFFLINE }

    public record Claim(ClaimState state, String takenBy, String status) {}

    /** Result of one ListOrder: jobs to show, jobs taken elsewhere (order → DLoc), jobs finished. */
    public record Snapshot(List<AlignOrder> available, Map<String, String> takenBy, Set<String> closed) {}

    private final AlignerPrefs prefs;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private final WorkshopNetXmlParser parser = new WorkshopNetXmlParser();
    private final Map<String, Integer> positions = new ConcurrentHashMap<>();
    private volatile Thread watcher;
    private volatile boolean watching;

    public StationSync(AlignerPrefs prefs) {
        this.prefs = prefs;
    }

    private WorkshopNetXmlBuilder builder() {
        ConnectionConfig cc = new ConnectionConfig();
        cc.setNetmanHost(prefs.host);
        cc.setNetmanPort(prefs.port);
        cc.setDLoc(prefs.dLoc);
        return new WorkshopNetXmlBuilder(cc);
    }

    private String send(String xml, int timeoutSec) throws Exception {
        HttpRequest r = HttpRequest.newBuilder()
                .uri(URI.create("http://" + prefs.host + ":" + prefs.port + "/WorkshopOrder.bb"))
                .header("Content-Type", "application/xml; charset=UTF-8")
                .POST(HttpRequest.BodyPublishers.ofString(xml))
                .timeout(Duration.ofSeconds(timeoutSec))
                .build();
        HttpResponse<String> resp = http.send(r, HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() / 100 != 2) throw new IllegalStateException("HTTP " + resp.statusCode());
        return resp.body();
    }

    /** Position number of the alignment work in an order (60 by default). */
    public int positionOf(String orderNo) {
        return positions.getOrDefault(orderNo, 60);
    }

    public Snapshot fetch() throws Exception {
        String xml = send(builder().buildListOpenOrdersRequest(), 10);
        String err = parser.parseError(xml);
        if (err != null) throw new IllegalStateException(err);
        List<AlignOrder> available = new ArrayList<>();
        Map<String, String> takenBy = new HashMap<>();
        Set<String> closed = new HashSet<>();
        for (Order o : parser.parseOrderList(xml)) {
            if (o.getOrderNo() == null) continue;
            OrderPosition p = alignmentPosition(o);
            if (p == null) continue;
            positions.put(o.getOrderNo(), p.getPositionNumber());
            OrderStatus st = p.getStatus() == null ? OrderStatus.NEW : p.getStatus();
            String owner = p.getStartedBy();
            String assigned = p.getAssignedTo();
            boolean forMe = assigned == null || assigned.isBlank() || assigned.equalsIgnoreCase(prefs.dLoc);
            switch (st) {
                case NEW, INTERRUPTED -> {
                    if (forMe) available.add(toJob(o));
                    else takenBy.put(o.getOrderNo(), assigned);
                }
                case ACTIVE -> {
                    if (owner != null && owner.equalsIgnoreCase(prefs.dLoc)) available.add(toJob(o));
                    else takenBy.put(o.getOrderNo(), owner == null ? "another station" : owner);
                }
                default -> closed.add(o.getOrderNo());
            }
        }
        return new Snapshot(available, takenBy, closed);
    }

    private static OrderPosition alignmentPosition(Order o) {
        OrderPosition best = null;
        for (OrderPosition p : o.getPositions()) {
            if (p.getDId() != null && p.getDId().startsWith(FAMILY)) {
                if (best == null || p.getPositionNumber() == 60) best = p;
            }
        }
        return best;
    }

    private static AlignOrder toJob(Order o) {
        return new AlignOrder(o.getOrderNo(), o.getVehicleModel(), o.getLicensePlate(),
                o.getOwnerName(), o.getVehicleRef(), true);
    }

    /** Takes the alignment position of the order into work for this station. */
    public Claim claim(String orderNo) {
        try {
            String xml = send(builder().buildClaimRequest(orderNo, positionOf(orderNo)), 5);
            if (parser.parseError(xml) == null) return new Claim(ClaimState.TAKEN, prefs.dLoc, "Active");
            String code = parser.errorAttribute(xml, "CODE");
            if ("ALREADY_TAKEN".equals(code)) {
                return new Claim(ClaimState.REJECTED, parser.errorAttribute(xml, "STARTED_BY"),
                        parser.errorAttribute(xml, "STATUS"));
            }
            return new Claim(ClaimState.REJECTED, null, parser.parseError(xml));
        } catch (Exception e) {
            return new Claim(ClaimState.OFFLINE, null, e.getMessage());
        }
    }

    /** Gives the job back (New) or marks it Interrupted. */
    public void release(String orderNo, OrderStatus status) {
        try {
            send(builder().buildUpdateOrderStatusRequest(orderNo, positionOf(orderNo), status), 5);
        } catch (Exception ignored) {
        }
    }

    public void heartbeat(String info) {
        try {
            send(builder().buildServiceLoginRequest(DID, info), 3);
        } catch (Exception ignored) {
        }
    }

    public void logout() {
        try {
            send(builder().buildServiceLogoutRequest(DID), 2);
        } catch (Exception ignored) {
        }
    }

    /** Starts a daemon thread that runs {@code onChange} whenever NETMAN reports an order change. */
    public synchronized void watchEvents(Runnable onChange) {
        if (watching) return;
        watching = true;
        watcher = new Thread(() -> {
            long since = -1;
            while (watching) {
                try {
                    if (since < 0) {
                        since = parser.parseLastEvent(send(builder().buildGetEventsRequest(-1, 0, 1), 5));
                        continue;
                    }
                    String xml = send(builder().buildGetEventsRequest(since, 20_000, 200), 30);
                    boolean changed = false;
                    for (NetEvent e : parser.parseEvents(xml)) {
                        since = Math.max(since, e.seq());
                        if (e.touchesOrders() && (e.dId() == null || e.dId().startsWith(FAMILY))) changed = true;
                    }
                    since = Math.max(since, parser.parseLastEvent(xml));
                    if (changed) onChange.run();
                } catch (Exception e) {
                    since = -1;
                    try { Thread.sleep(3000); } catch (InterruptedException ie) { return; }
                }
            }
        }, "netman-events");
        watcher.setDaemon(true);
        watcher.start();
    }

    public synchronized void stop() {
        watching = false;
        if (watcher != null) watcher.interrupt();
    }
}
