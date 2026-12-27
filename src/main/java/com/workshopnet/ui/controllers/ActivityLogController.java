package com.workshopnet.ui.controllers;

import com.workshopnet.model.*;
import com.workshopnet.ui.*;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Activity Log: workshop map with every station (Free / Busy / Offline). Clicking a station shows
 * the order it works on (vehicle, positions, start time) and its queue. Below: the NETMAN event log.
 */
public class ActivityLogController {

    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final LiveData live;
    private final Notifier notifier;
    private final Navigator nav;
    private final VBox view = new VBox(15);
    private final HBox summary = new HBox(15);
    private final GridPane floor = new GridPane();
    private final VBox detail = new VBox(12);
    private final PagedTable<NetEvent> events;
    private final CheckBox follow = new CheckBox("Follow live");
    private String selected;
    private boolean userPicked;

    public ActivityLogController(LiveData live, Notifier notifier, Navigator nav) {
        this.live = live;
        this.notifier = notifier;
        this.nav = nav;
        events = new PagedTable<>("Events",
                PagedTable.Col.<NetEvent>of("Event #", e -> String.valueOf(e.seq())).sortBy(Comparator.comparingLong(NetEvent::seq)).noFilter().width(100),
                PagedTable.Col.<NetEvent>of("Time", e -> Ui.nz(e.time())).width(150),
                PagedTable.Col.<NetEvent>of("Event", NetEvent::label)
                        .choices("Order created", "Taken into work", "Hidden on station", "Start rejected", "Sent to equipment",
                                "Released by station", "Status changed", "Result stored", "Equipment online", "Equipment offline")
                        .graphic(e -> {
                            HBox h = new HBox(6, new javafx.scene.shape.Circle(5, javafx.scene.paint.Color.web(eventColor(e))), new Label(e.label()));
                            h.setAlignment(Pos.CENTER_LEFT);
                            return h;
                        }).width(170),
                PagedTable.Col.<NetEvent>of("Order #", e -> Ui.nz(e.orderNo())).graphic(e -> {
                    if (e.orderNo() == null) return Ui.muted("—");
                    Hyperlink l = new Hyperlink(e.orderNo());
                    l.setOnAction(ev -> OrderDossierDialog.showOrder(e.orderNo(), live, notifier));
                    return l;
                }).width(110),
                PagedTable.Col.<NetEvent>of("Pos", e -> e.position() > 0 ? String.valueOf(e.position()) : "").center().noFilter().width(70),
                PagedTable.Col.<NetEvent>of("DLoc", e -> Ui.nz(e.dLoc())).graphic(this::dlocCell).width(140),
                PagedTable.Col.<NetEvent>of("Details", e -> Ui.nz(e.details())).grow().width(240));
        events.sortBy(0, false);
        follow.setSelected(true);
        Button export = new Button("Export CSV");
        export.setOnAction(e -> exportCsv());
        events.addHeaderNodes(follow, export);
        build();
        Runnable redraw = Ui.whenShown(view, this::renderMap);
        live.onStations(redraw);
        live.onOrders(redraw);
        live.service().addEventListener(e -> Platform.runLater(() -> { if (follow.isSelected()) refreshEvents(); }));
        live.service().addLiveListener(on -> Platform.runLater(this::refreshEvents));
        renderMap();
        refreshEvents();
    }

    private static String eventColor(NetEvent e) {
        return switch (e.type()) {
            case "CLAIMED", "ONLINE" -> "#32CD32";
            case "CREATED", "ASSIGNED" -> "#1E90FF";
            case "REJECTED", "RELEASED" -> "#FFA500";
            case "OFFLINE" -> "#FF3B30";
            case "RESULT" -> "OK".equalsIgnoreCase(e.details()) ? "#5E81AC" : "#FF3B30";
            default -> "#8C8C8C";
        };
    }

    private Node dlocCell(NetEvent e) {
        if (e.dLoc() == null) return Ui.muted("—");
        var eq = live.equipment(e.dLoc());
        if (eq.isEmpty()) return new Label(e.dLoc());
        HBox h = new HBox(7, Icons.tile(eq.get().dId(), null, 28, e.dLoc() + " · " + eq.get().model()), new Label(e.dLoc()));
        h.setAlignment(Pos.CENTER_LEFT);
        return h;
    }

    private void build() {
        view.setPadding(new Insets(5));
        HBox header = new HBox(15, Ui.title("Activity Log"), Ui.spacer(), Ui.muted("NETMAN event stream"));
        header.setAlignment(Pos.CENTER_LEFT);

        floor.setHgap(14);
        floor.setVgap(14);
        floor.setPadding(new Insets(16));
        floor.getStyleClass().add("floor");
        for (int i = 0; i < 4; i++) {
            ColumnConstraints c = new ColumnConstraints();
            c.setPercentWidth(25);
            floor.getColumnConstraints().add(c);
        }
        HBox legend = new HBox(14, legend("Free"), legend("Busy"), legend("Offline"));
        HBox mapHead = new HBox(12, Ui.section("Workshop map"), Ui.muted("click a station to see its order and status"), Ui.spacer(), legend);
        mapHead.setAlignment(Pos.CENTER_LEFT);
        VBox map = Ui.panel(mapHead, floor);
        HBox.setHgrow(map, Priority.ALWAYS);

        detail.getStyleClass().add("detail-panel");
        detail.setPadding(new Insets(14));
        detail.setPrefWidth(380);
        detail.setMinWidth(360);
        detail.setMaxWidth(400);

        HBox middle = new HBox(15, map, detail);
        middle.setAlignment(Pos.TOP_LEFT);
        view.getChildren().addAll(header, summary, middle, events);
    }

    private static HBox legend(String st) {
        HBox h = new HBox(5, Ui.dot(st, 5), new Label(st));
        h.setAlignment(Pos.CENTER_LEFT);
        return h;
    }

    private void renderMap() {
        List<EquipmentEntry> eq = live.equipment();
        int free = 0, busy = 0, off = 0;
        floor.getChildren().clear();
        int row = 0, col = 0;
        for (int i = 0; i < eq.size(); i++) {
            EquipmentEntry e = eq.get(i);
            String st = live.stationStatus(e.dLoc());
            switch (st) { case "Free" -> free++; case "Busy" -> busy++; default -> off++; }
            if (i > 0 && i % 4 == 0) {
                row++;
                Label lane = new Label("DRIVE LANE");
                lane.getStyleClass().add("lane");
                lane.setMaxWidth(Double.MAX_VALUE);
                floor.add(lane, 0, row, 4, 1);
                row++;
                col = 0;
            }
            floor.add(bay(e, st), col++, row);
        }
        if (!userPicked && !eq.isEmpty()) {
            selected = eq.stream().filter(e -> "Busy".equals(live.stationStatus(e.dLoc()))).map(EquipmentEntry::dLoc).findFirst().orElse(eq.getFirst().dLoc());
        }
        summary.getChildren().setAll(tile("Equipment", String.valueOf(eq.size()), null), tile("Free", String.valueOf(free), "Free"),
                tile("Busy", String.valueOf(busy), "Busy"), tile("Offline", String.valueOf(off), "Offline"));
        showDetail();
    }

    private Node tile(String label, String value, String status) {
        Label l = new Label(label);
        if (status != null) l.setStyle("-fx-text-fill: " + Ui.statusColor(status) + ";");
        else l.getStyleClass().add("muted");
        Label v = new Label(value);
        v.getStyleClass().add("kpi-value");
        VBox b = new VBox(2, l, v);
        b.getStyleClass().add("panel");
        b.setPadding(new Insets(12, 14, 12, 14));
        HBox.setHgrow(b, Priority.ALWAYS);
        b.setMaxWidth(Double.MAX_VALUE);
        return b;
    }

    private Node bay(EquipmentEntry e, String st) {
        Label bayLabel = new Label(e.bay().toUpperCase());
        bayLabel.getStyleClass().add("bay-label");
        Label dloc = new Label(e.dLoc());
        dloc.setStyle("-fx-font-weight: bold;");
        Label stl = new Label(st);
        stl.setStyle("-fx-text-fill: " + Ui.statusColor(st) + "; -fx-font-weight: bold; -fx-font-size: 11.5px;");
        VBox content = new VBox(6, Icons.tile(e.dId(), st, 52, e.dLoc() + " · " + e.model() + "\n" + st), dloc, stl);
        content.setAlignment(Pos.CENTER);
        StackPane box = new StackPane(content, bayLabel);
        StackPane.setAlignment(bayLabel, Pos.TOP_LEFT);
        Button b = new Button();
        b.setGraphic(box);
        b.setMaxWidth(Double.MAX_VALUE);
        b.setPrefHeight(150);
        b.getStyleClass().add("bay");
        if (e.dLoc().equals(selected)) b.getStyleClass().add("bay-on");
        b.setAccessibleText(e.dLoc() + " " + st);
        b.setOnAction(ev -> { selected = e.dLoc(); userPicked = true; renderMap(); });
        return b;
    }

    private void showDetail() {
        detail.getChildren().clear();
        EquipmentEntry e = selected == null ? null : live.equipment(selected).orElse(null);
        if (e == null) {
            detail.getChildren().add(Ui.muted("No equipment configured."));
            return;
        }
        String st = live.stationStatus(e.dLoc());
        StationInfo si = live.station(e.dLoc());
        Label dloc = new Label(e.dLoc());
        dloc.setStyle("-fx-font-size: 16px; -fx-font-weight: bold;");
        HBox head = new HBox(12, Icons.tile(e.dId(), st, 48, e.dLoc() + " · " + e.model()),
                new VBox(2, dloc, Ui.muted(e.bay() + " · " + e.model())), Ui.spacer(), Ui.statusLabel(st));
        head.setAlignment(Pos.CENTER_LEFT);

        GridPane g = new GridPane();
        g.setHgap(12);
        g.setVgap(5);
        String hb = si != null && si.lastSeenMs() > 0
                ? java.time.Instant.ofEpochMilli(si.lastSeenMs()).atZone(java.time.ZoneId.systemDefault()).toLocalTime().withNano(0).toString() : "—";
        String[][] rows = {{"DId", e.dId()}, {"IP", e.ip() == null || e.ip().isBlank() ? "-" : e.ip()}, {"Heartbeat", hb}};
        for (int i = 0; i < rows.length; i++) { g.add(Ui.muted(rows[i][0]), 0, i); g.add(new Label(rows[i][1]), 1, i); }

        VBox job = new VBox(8);
        if (si != null && si.busy()) {
            Order o = live.order(si.busyOrderNo()).orElse(null);
            Label no = new Label(si.busyOrderNo());
            no.setStyle("-fx-font-size: 15px; -fx-font-weight: bold;");
            Button open = new Button("Open order");
            open.getStyleClass().add("accent");
            open.setOnAction(ev -> OrderDossierDialog.showOrder(si.busyOrderNo(), live, notifier));
            HBox jh = new HBox(10, no, Ui.spacer(), open);
            jh.setAlignment(Pos.CENTER_LEFT);
            GridPane jg = new GridPane();
            jg.setHgap(12);
            jg.setVgap(5);
            String since = Ui.nz(si.busySince());
            String[][] jr = {{"Vehicle", o == null ? "-" : Ui.nz(o.getVehicleModel()) + " · " + Ui.nz(o.getLicensePlate())},
                    {"Owner", o == null ? "-" : Ui.nz(o.getOwnerName())}, {"Started", since}, {"Elapsed", elapsed(since)},
                    {"Status", o == null || o.getStatus() == null ? "-" : o.getStatus().getLabel()}};
            for (int i = 0; i < jr.length; i++) { jg.add(Ui.muted(jr[i][0]), 0, i); jg.add(new Label(jr[i][1]), 1, i); }
            FlowPane icons = new FlowPane(5, 5);
            if (o != null) {
                for (OrderPosition p : o.getPositions()) {
                    icons.getChildren().add(Icons.tile(p.getDId(), p.getStatus() == null ? "New" : p.getStatus().getLabel(), 30,
                            "Position " + p.getPositionNumber() + (p.getStartedBy() != null ? " · station " + p.getStartedBy() : "")));
                }
            }
            job.getChildren().addAll(jh, jg, icons);
            job.getStyleClass().add("job-box");
            job.setPadding(new Insets(12));
        } else {
            job.getChildren().add(Ui.muted("Offline".equals(st) ? "Station offline — no order in work" : "No order in work"));
        }

        VBox queue = new VBox(4);
        List<Order> q = live.queueFor(e);
        for (Order o : q.subList(0, Math.min(6, q.size()))) {
            OrderPosition p = o.getPositions().stream().filter(x -> x.getDId() != null && x.getDId().startsWith(e.family())).findFirst().orElse(null);
            Button open = new Button("Open");
            open.getStyleClass().add("small");
            open.setOnAction(ev -> OrderDossierDialog.showOrder(o.getOrderNo(), live, notifier));
            HBox r = new HBox(10, Icons.tile(p != null ? p.getDId() : e.dId(), "New", 28, "Order " + o.getOrderNo()),
                    new Label(o.getOrderNo() + " · " + Ui.nz(o.getLicensePlate())), Ui.spacer(), open);
            r.setAlignment(Pos.CENTER_LEFT);
            r.setMinHeight(38);
            queue.getChildren().add(r);
        }
        if (q.isEmpty()) queue.getChildren().add(Ui.muted("Queue is empty"));
        else if (q.size() > 6) queue.getChildren().add(Ui.muted("+" + (q.size() - 6) + " more"));

        detail.getChildren().addAll(head, g, new Separator(), Ui.section("Current order"), job,
                Ui.section("Waiting for this equipment (" + q.size() + ")"), queue);
    }

    private static String elapsed(String since) {
        try {
            LocalDateTime t = LocalDateTime.parse(since.length() > 19 ? since.substring(0, 19) : since, TS);
            LocalDateTime now = LocalDateTime.now();
            long m = Duration.between(t, now).toMinutes();
            return m < 60 ? m + " min" : (m / 60) + " h " + (m % 60) + " min";
        } catch (Exception e) {
            return "-";
        }
    }

    private void refreshEvents() {
        events.setItems(new ArrayList<>(live.service().getEventHistory()));
    }

    private void exportCsv() {
        if (com.workshopnet.Demo.blocked("Exporting the event log")) return;
        javafx.stage.FileChooser fc = new javafx.stage.FileChooser();
        fc.setInitialFileName("workshopnet-events.csv");
        var f = fc.showSaveDialog(view.getScene() == null ? null : view.getScene().getWindow());
        if (f == null) return;
        StringBuilder sb = new StringBuilder("seq;time;event;order;position;dloc;details\n");
        for (NetEvent e : events.filteredItems()) {
            sb.append(e.seq()).append(';').append(Ui.nz(e.time())).append(';').append(e.label()).append(';').append(Ui.nz(e.orderNo()))
                    .append(';').append(e.position()).append(';').append(Ui.nz(e.dLoc())).append(';').append(Ui.nz(e.details()).replace(';', ',')).append('\n');
        }
        try {
            java.nio.file.Files.writeString(f.toPath(), sb.toString());
            notifier.success("Exported", events.filteredItems().size() + " events → " + f.getName());
        } catch (Exception ex) {
            notifier.error("Export failed", ex.getMessage());
        }
    }

    public Node getView() { return view; }
}
