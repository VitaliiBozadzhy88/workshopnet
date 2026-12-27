package com.workshopnet.aligner;

import com.workshopnet.model.ConnectionConfig;
import com.workshopnet.model.Order;
import com.workshopnet.model.OrderPosition;
import com.workshopnet.model.OrderStatus;
import com.workshopnet.protocol.WorkshopNetClient;
import com.workshopnet.protocol.WorkshopNetXmlBuilder;
import com.workshopnet.protocol.WorkshopNetXmlParser;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.print.PageLayout;
import javafx.print.Printer;
import javafx.print.PrinterJob;
import javafx.scene.Node;
import javafx.scene.image.ImageView;
import javafx.scene.image.WritableImage;
import javafx.stage.Window;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Shared, UI-independent part of a wheel alignment station: NETMAN connection, work-order queue,
 * the alignment session, StoreResult / UpdateOrderStatus messages, report saving and printing.
 * Used by the Beissbarth and Bosch station apps.
 */
public class StationCore {

    private static final DateTimeFormatter FILE_TS = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss");

    public final AlignerPrefs prefs;
    public final AlignmentSession session = new AlignmentSession();
    public final ObservableList<AlignOrder> orders = FXCollections.observableArrayList();
    private final Set<String> knownOrderNos = ConcurrentHashMap.newKeySet();
    private final String did = "AWNTXWA000";

    private WorkshopNetClient client;
    private WorkshopNetXmlBuilder xmlBuilder;
    private final WorkshopNetXmlParser xmlParser = new WorkshopNetXmlParser();
    private ScheduledExecutorService poller;
    private ScheduledFuture<?> pollTask;
    private volatile boolean online;
    private final StationSync sync;

    /** Shows a short message to the user (set by the UI). */
    private Consumer<String> notifier = System.out::println;
    /** Called on the FX thread when new orders arrived. */
    private Runnable onOrdersChanged = () -> { };

    public StationCore(AlignerPrefs prefs) {
        this.prefs = prefs;
        this.sync = new StationSync(prefs);
        configure();
    }

    public void setNotifier(Consumer<String> n) { notifier = n; }
    public void setOnOrdersChanged(Runnable r) { onOrdersChanged = r; }

    public void configure() {
        ConnectionConfig cc = new ConnectionConfig();
        cc.setNetmanHost(prefs.host);
        cc.setNetmanPort(prefs.port);
        cc.setDLoc(prefs.dLoc);
        client = new WorkshopNetClient(cc);
        xmlBuilder = new WorkshopNetXmlBuilder(cc);
    }

    public String netmanAddress() { return prefs.host + ":" + prefs.port; }
    public boolean isOnline() { return online; }

    // ------------------------------------------------------------------ polling

    public void startPolling() {
        if (poller == null) {
            poller = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "netman-poller");
                t.setDaemon(true);
                return t;
            });
        }
        if (pollTask != null) pollTask.cancel(false);
        pollTask = poller.scheduleWithFixedDelay(() -> poll(false), 1, prefs.pollSeconds, TimeUnit.SECONDS);
        sync.watchEvents(() -> poller.execute(() -> poll(false)));
    }

    /** Re-applies connection preferences and restarts polling. */
    public void reconnect() {
        configure();
        if (poller != null) startPolling();
    }

    public void refreshNow() {
        notifier.accept("Refreshing work orders from NETMAN " + netmanAddress() + "…");
        Thread t = new Thread(() -> poll(true), "netman-refresh");
        t.setDaemon(true);
        t.start();
    }

    private void poll(boolean report) {
        try {
            sync.heartbeat(prefs.model);
            StationSync.Snapshot snap = sync.fetch();
            online = true;
            Platform.runLater(() -> apply(snap, report));
        } catch (Exception e) {
            online = false;
            if (report) Platform.runLater(() -> notifier.accept("NETMAN not reachable at " + netmanAddress() + "."));
        }
    }

    /** Adds jobs offered to this station and removes jobs another station took into work. */
    private void apply(StationSync.Snapshot snap, boolean report) {
        List<AlignOrder> fresh = new ArrayList<>();
        for (AlignOrder o : snap.available()) {
            if (knownOrderNos.add(o.orderNo())) fresh.add(o);
        }
        List<AlignOrder> gone = new ArrayList<>();
        for (AlignOrder o : orders) {
            if (!o.fromNetman() || o.status() != AlignOrder.Status.NEW) continue;
            if (session.isLoaded() && session.order() == o) continue;
            if (snap.takenBy().containsKey(o.orderNo()) || snap.closed().contains(o.orderNo())) gone.add(o);
        }
        orders.removeAll(gone);
        for (AlignOrder o : gone) knownOrderNos.remove(o.orderNo());
        orders.addAll(fresh);
        if (!gone.isEmpty()) {
            AlignOrder g = gone.getFirst();
            String by = snap.takenBy().get(g.orderNo());
            notifier.accept("Order #" + g.orderNo() + (by != null ? " taken into work by " + by : " closed")
                    + (gone.size() > 1 ? " (+" + (gone.size() - 1) + " more)" : "") + " — removed from the list.");
        } else if (!fresh.isEmpty()) {
            notifier.accept(fresh.size() + " new alignment order(s) received from DMS.");
        } else if (report) {
            notifier.accept("No new alignment orders.");
        }
        onOrdersChanged.run();
    }

    // ------------------------------------------------------------------ orders

    public AlignOrder newDemoOrder(VehicleSpec sp) {
        int n = 1;
        String no;
        do { no = "DEMO" + String.format("%03d", n++); } while (knownOrderNos.contains(no));
        knownOrderNos.add(no);
        AlignOrder o = new AlignOrder(no, sp.make() + " " + sp.model(), "M AB " + (1000 + n), "Demo Customer",
                "WDB" + String.format("%014d", 9000 + n), false);
        orders.add(o);
        return o;
    }

    /** Loads an order into the session and tells NETMAN the position is active. */
    public boolean start(AlignOrder o, VehicleSpec spec) {
        if (o.fromNetman()) {
            StationSync.Claim c = sync.claim(o.orderNo());
            if (c.state() == StationSync.ClaimState.REJECTED) {
                orders.remove(o);
                knownOrderNos.remove(o.orderNo());
                notifier.accept("Order #" + o.orderNo() + " is already "
                        + (c.takenBy() != null && !"-".equals(c.takenBy()) ? "taken into work by " + c.takenBy() : "closed")
                        + " — removed from the list.");
                onOrdersChanged.run();
                return false;
            }
            if (c.state() == StationSync.ClaimState.OFFLINE) {
                notifier.accept("NETMAN not reachable — job started offline, the DMS is updated when the result is sent.");
            }
        }
        session.load(o, spec);
        o.setStatus(AlignOrder.Status.IN_PROGRESS);
        return true;
    }

    public void sendStatus(AlignOrder o, OrderStatus status) {
        if (o == null || !o.fromNetman()) return;
        async("netman-status", () -> client.sendRequest(xmlBuilder.buildUpdateOrderStatusRequest(o.orderNo(), sync.positionOf(o.orderNo()), status)), null);
    }

    /** Marks the job complete, sends StoreResult and returns the result text (OK / NOT_OK). */
    public String finish() {
        AlignOrder o = session.order();
        if (!session.hasAfter()) session.captureAfter();
        boolean ok = session.allInSpec();
        o.setResult(ok ? "OK" : "NOT_OK");
        o.setStatus(AlignOrder.Status.COMPLETE);
        if (o.fromNetman()) {
            String xml = resultXml(o.orderNo(), ok);
            async("netman-result", () -> client.sendRequest(xml),
                    "Result for order #" + o.orderNo() + " sent to DMS (" + (ok ? "OK" : "NOT_OK") + ").");
        } else {
            notifier.accept("Demo order — result kept locally (" + (ok ? "OK" : "NOT_OK") + ").");
        }
        return ok ? "OK" : "NOT_OK";
    }

    private String resultXml(String orderNo, boolean ok) {
        String id = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"));
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<MESSAGE DTD=\"XMLMSG\" VERSION=\"1.4.0.0\"><COMMAND>"
                + "<REQUEST NAME=\"StoreResult\" DTD=\"WorkshopOrder\" VERSION=\"1.4.1.0\" ID=\"" + id + "\">"
                + "<PARAM NAME=\"ORDER_NO\" VALUE=\"" + orderNo + "\"/>"
                + "<PARAM NAME=\"POSITION\" VALUE=\"" + sync.positionOf(orderNo) + "\"/>"
                + "<PARAM NAME=\"DID\" VALUE=\"" + did + "\"/>"
                + "<PARAM NAME=\"DLOC\" VALUE=\"" + prefs.dLoc + "\"/>"
                + "<PARAM NAME=\"RESULT\" VALUE=\"" + (ok ? "OK" : "NOT_OK") + "\"/>"
                + "<DATA>" + ResultPayload.build(session, prefs, prefs.model) + "</DATA>"
                + "</REQUEST></COMMAND></MESSAGE>";
    }

    private interface Call { Object run() throws Exception; }

    private void async(String name, Call c, String okMsg) {
        Thread t = new Thread(() -> {
            try {
                c.run();
                if (okMsg != null) Platform.runLater(() -> notifier.accept(okMsg));
            } catch (Exception e) {
                Platform.runLater(() -> notifier.accept("NETMAN: " + e.getMessage()));
            }
        }, name);
        t.setDaemon(true);
        t.start();
    }

    // ------------------------------------------------------------------ reports & printing

    public Path saveReport(ReportFactory.Type type, String stationHtml, String suffix) {
        try {
            Path dir = Path.of(System.getProperty("user.home"), "WorkshopNetAligner", "reports");
            Files.createDirectories(dir);
            String name = (session.order() != null ? session.order().orderNo() : "report") + "_" + suffix + "_"
                    + LocalDateTime.now().format(FILE_TS) + ".html";
            Path p = dir.resolve(name);
            Files.writeString(p, ReportFactory.buildHtml(session, type, prefs, stationHtml), StandardCharsets.UTF_8);
            return p;
        } catch (IOException e) {
            notifier.accept("Could not save report: " + e.getMessage());
            return null;
        }
    }

    /** Prints a snapshot of the node; reports what happened through the notifier. */
    public void print(Node node, Window owner) {
        if (com.workshopnet.Demo.blocked("Printing")) return;
        Printer printer = Printer.getDefaultPrinter();
        if (printer == null) {
            notifier.accept("No printer installed — the report is saved as HTML in ~/WorkshopNetAligner/reports.");
            return;
        }
        PrinterJob job = PrinterJob.createPrinterJob(printer);
        if (job == null) {
            notifier.accept("Printer is not available.");
            return;
        }
        if (!job.showPrintDialog(owner)) {
            job.cancelJob();
            return;
        }
        WritableImage img = node.snapshot(null, null);
        ImageView iv = new ImageView(img);
        PageLayout pl = job.getJobSettings().getPageLayout();
        iv.setPreserveRatio(true);
        iv.setFitWidth(pl.getPrintableWidth());
        iv.setFitHeight(pl.getPrintableHeight());
        if (job.printPage(iv)) {
            job.endJob();
            notifier.accept("Sent to printer " + printer.getName() + ".");
        } else {
            notifier.accept("Printing failed.");
        }
    }

    public void shutdown() {
        sync.stop();
        Thread t = new Thread(sync::logout, "netman-logout");
        t.start();
        try { t.join(1500); } catch (InterruptedException ignored) { }
        if (poller != null) poller.shutdownNow();
    }
}
