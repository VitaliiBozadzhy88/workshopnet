package com.workshopnet.oil;

import com.workshopnet.model.ConnectionConfig;
import com.workshopnet.model.Dossier;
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
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * NETMAN link of a Workshop-Net station (oil management AWNTXOM by default, any DId family): work list, claim (first station
 * wins), release, StoreResult with the dispense record, vehicle dossier, heartbeat and live events.
 */
public class OilSync {

    public static final String DID = "AWNTXOM000";
    public static final String FAMILY = "AWNTXOM";

    public enum ClaimState { TAKEN, REJECTED, OFFLINE }

    public record Claim(ClaimState state, String takenBy) {}

    private final String family;
    private final String did;
    private final String host;
    private final int port;
    private final String dLoc;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private final WorkshopNetXmlParser parser = new WorkshopNetXmlParser();
    private volatile boolean watching;
    private volatile Thread watcher;

    public OilSync(String host, int port, String dLoc) {
        this(host, port, dLoc, FAMILY, DID);
    }

    /** Link for any Workshop-Net device family (e.g. AWNTXBR / AWNTXBR000 for brake testers). */
    public OilSync(String host, int port, String dLoc, String family, String did) {
        this.family = family;
        this.did = did;
        this.host = host;
        this.port = port;
        this.dLoc = dLoc;
    }

    public String dLoc() { return dLoc; }

    public String did() { return did; }

    public String endpoint() { return host + ":" + port; }

    private WorkshopNetXmlBuilder builder() {
        ConnectionConfig cc = new ConnectionConfig();
        cc.setNetmanHost(host);
        cc.setNetmanPort(port);
        cc.setDLoc(dLoc);
        return new WorkshopNetXmlBuilder(cc);
    }

    private String send(String xml, int timeoutSec) throws Exception {
        HttpRequest r = HttpRequest.newBuilder()
                .uri(URI.create("http://" + host + ":" + port + "/WorkshopOrder.bb"))
                .header("Content-Type", "application/xml; charset=UTF-8")
                .POST(HttpRequest.BodyPublishers.ofString(xml))
                .timeout(Duration.ofSeconds(timeoutSec))
                .build();
        HttpResponse<String> resp = http.send(r, HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() / 100 != 2) throw new IllegalStateException("HTTP " + resp.statusCode());
        return resp.body();
    }

    /** Oil jobs of open orders (and of orders finished in the last two days). */
    public List<OilJob> fetch() throws Exception {
        String xml = send(builder().buildListOpenOrdersRequest(), 10);
        String err = parser.parseError(xml);
        if (err != null) throw new IllegalStateException(err);
        List<OilJob> jobs = new ArrayList<>();
        for (Order o : parser.parseOrderList(xml)) {
            if (o.getOrderNo() == null) continue;
            for (OrderPosition p : o.getPositions()) {
                if (p.getDId() == null || !p.getDId().startsWith(family)) continue;
                OrderStatus st = p.getStatus() == null ? OrderStatus.NEW : p.getStatus();
                String assigned = p.getAssignedTo();
                boolean forMe = assigned == null || assigned.isBlank() || assigned.equalsIgnoreCase(dLoc);
                OilJob.State state;
                String by = null;
                switch (st) {
                    case NEW, INTERRUPTED -> {
                        state = forMe ? OilJob.State.NEW : OilJob.State.TAKEN;
                        by = forMe ? null : assigned;
                    }
                    case ACTIVE -> {
                        boolean mine = dLoc.equalsIgnoreCase(p.getStartedBy());
                        state = mine ? OilJob.State.MINE : OilJob.State.TAKEN;
                        by = p.getStartedBy();
                    }
                    default -> {
                        state = OilJob.State.DONE;
                        by = p.getStartedBy();
                    }
                }
                jobs.add(new OilJob(o.getOrderNo(), p.getPositionNumber(), p.getDId(), p.getDescription(), o.getLicensePlate(),
                        o.getVehicleModel(), o.getOwnerName(), o.getVehicleRef(), o.getServiceAdvisor(),
                        o.getDate() == null ? "" : o.getDate().toString(), state, by));
            }
        }
        return jobs;
    }

    public Dossier dossier(String orderNo) throws Exception {
        String xml = send(builder().buildGetDossierRequest(orderNo, null), 10);
        String err = parser.parseError(xml);
        if (err != null) throw new IllegalStateException(err);
        return parser.parseDossier(xml);
    }

    public Claim claim(OilJob j) {
        try {
            String xml = send(builder().buildClaimRequest(j.orderNo(), j.position()), 5);
            if (parser.parseError(xml) == null) return new Claim(ClaimState.TAKEN, dLoc);
            return new Claim(ClaimState.REJECTED, parser.errorAttribute(xml, "STARTED_BY"));
        } catch (Exception e) {
            return new Claim(ClaimState.OFFLINE, null);
        }
    }

    public void release(OilJob j, OrderStatus status) {
        try {
            send(builder().buildUpdateOrderStatusRequest(j.orderNo(), j.position(), status), 5);
        } catch (Exception ignored) {
        }
    }

    /** Posts the dispense record to the work order (closes the position). */
    public void storeResult(OilJob j, boolean ok, String measurementsXml) throws Exception {
        String id = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"));
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<MESSAGE DTD=\"XMLMSG\" VERSION=\"1.4.0.0\"><COMMAND>"
                + "<REQUEST NAME=\"StoreResult\" DTD=\"WorkshopOrder\" VERSION=\"1.4.1.0\" ID=\"" + id + "\">"
                + "<PARAM NAME=\"ORDER_NO\" VALUE=\"" + j.orderNo() + "\"/>"
                + "<PARAM NAME=\"POSITION\" VALUE=\"" + j.position() + "\"/>"
                + "<PARAM NAME=\"DID\" VALUE=\"" + (j.dId() == null ? did : j.dId()) + "\"/>"
                + "<PARAM NAME=\"DLOC\" VALUE=\"" + dLoc + "\"/>"
                + "<PARAM NAME=\"RESULT\" VALUE=\"" + (ok ? "OK" : "NOT_OK") + "\"/>"
                + "<DATA>" + measurementsXml + "</DATA>"
                + "</REQUEST></COMMAND></MESSAGE>";
        String resp = send(xml, 8);
        String err = parser.parseError(resp);
        if (err != null) throw new IllegalStateException(err);
    }

    public void heartbeat(String info) {
        try {
            send(builder().buildServiceLoginRequest(did, info), 3);
        } catch (Exception ignored) {
        }
    }

    public void logout() {
        try {
            send(builder().buildServiceLogoutRequest(did), 2);
        } catch (Exception ignored) {
        }
    }

    /** Long-polls GetEvents; runs {@code onChange} when an oil job or a new order changed. */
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
                        if (e.touchesOrders() && (e.dId() == null || e.dId().startsWith(family))) changed = true;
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
