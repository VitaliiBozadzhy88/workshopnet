package com.workshopnet.ui.controllers;

import com.workshopnet.aligner.StationLauncher;
import com.workshopnet.equipment.EquipmentType;
import com.workshopnet.model.*;
import com.workshopnet.ui.*;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Locale;

/**
 * Equipment Management: one card per station with its icon (type in the tooltip), live state
 * from NETMAN (Free / Busy / Offline), the order in work, its queue and actions.
 */
public class EquipmentController {

    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault());

    private final LiveData live;
    private final Notifier notifier;
    private final Navigator nav;
    private final VBox view = new VBox(15);
    private final TilePane cards = new TilePane(15, 15);
    private final Label stats = Ui.muted("");
    private final ToggleGroup filter = new ToggleGroup();
    private final TextField search = new TextField();

    public EquipmentController(LiveData live, Notifier notifier, Navigator nav) {
        this.live = live;
        this.notifier = notifier;
        this.nav = nav;
        build();
        Runnable redraw = Ui.whenShown(view, this::render);
        live.onStations(redraw);
        live.onOrders(redraw);
        render();
    }

    private void build() {
        view.setPadding(new Insets(5));
        Button add = new Button("+ Add Equipment");
        add.getStyleClass().add("accent");
        add.setOnAction(e -> addWizard());
        Button scan = new Button("Scan Network");
        scan.setOnAction(e -> {
            live.refreshStations();
            notifier.info("Network scan", "Asked NETMAN for the registered stations.");
        });
        HBox toggles = new HBox();
        toggles.getStyleClass().add("segmented");
        for (String s : List.of("All", "Free", "Busy", "Offline")) {
            ToggleButton b = new ToggleButton(s);
            b.setUserData(s);
            b.setToggleGroup(filter);
            if (s.equals("All")) b.setSelected(true);
            toggles.getChildren().add(b);
        }
        filter.selectedToggleProperty().addListener((o, a, b) -> { if (b == null) a.setSelected(true); else render(); });
        search.setPromptText("Search DLoc, model, IP");
        search.setPrefWidth(240);
        search.textProperty().addListener((o, a, b) -> render());
        HBox bar = new HBox(10, add, scan, new Separator(javafx.geometry.Orientation.VERTICAL), toggles, Ui.spacer(), search);
        bar.setAlignment(Pos.CENTER_LEFT);

        cards.setPrefColumns(4);
        cards.setPrefTileWidth(272);
        cards.setTileAlignment(Pos.TOP_LEFT);

        HBox header = new HBox(15, Ui.title("Equipment Management"), Ui.spacer(), stats);
        header.setAlignment(Pos.CENTER_LEFT);
        view.getChildren().addAll(header, bar, cards);
    }

    private void render() {
        List<EquipmentEntry> all = live.equipment();
        String f = filter.getSelectedToggle() == null ? "All" : (String) filter.getSelectedToggle().getUserData();
        String q = search.getText() == null ? "" : search.getText().toLowerCase(Locale.ROOT);
        long free = 0, busy = 0, off = 0;
        List<Node> shown = new java.util.ArrayList<>();
        java.util.Set<String> present = new java.util.HashSet<>();
        for (EquipmentEntry e : all) {
            present.add(e.dLoc());
            String st = live.stationStatus(e.dLoc());
            switch (st) { case "Free" -> free++; case "Busy" -> busy++; default -> off++; }
            if (!"All".equals(f) && !f.equals(st)) continue;
            String hay = (e.dLoc() + " " + e.model() + " " + e.ip() + " " + e.bay() + " " + e.name()).toLowerCase(Locale.ROOT);
            if (!q.isBlank() && !hay.contains(q)) continue;
            shown.add(cardFor(e, st));
        }
        cardCache.keySet().retainAll(present);
        // same cards in the same order: leave the scene graph alone (no CSS or layout pass for the page)
        if (!sameNodes(cards.getChildren(), shown)) cards.getChildren().setAll(shown);
        stats.setText("Online: " + (free + busy) + " of " + all.size() + " | Busy: " + busy + " | Free: " + free + " | Offline: " + off);
    }

    /** A built card, kept while what it shows stays the same; only its heartbeat clock is updated in place. */
    private record CardRef(String signature, Node node, Label heartbeat) {}
    private final Map<String, CardRef> cardCache = new HashMap<>();
    private Label builtHeartbeat;

    private Node cardFor(EquipmentEntry e, String st) {
        StationInfo si = live.station(e.dLoc());
        String hb = si != null && si.lastSeenMs() > 0 ? CLOCK.format(Instant.ofEpochMilli(si.lastSeenMs())) : "—";
        boolean online = si != null && si.online();
        String plate = si != null && si.busy() ? live.order(si.busyOrderNo()).map(Order::getLicensePlate).orElse("") : "";
        String sig = e + "|" + st + "|" + live.queueFor(e).size() + "|" + stats(e) + "|" + calState(Ui.nz(e.calibrationDue())) + "|"
                + (si == null ? "-" : si.online() + "," + si.busyOrderNo() + "," + si.busyPosition() + "," + si.busyDId() + "," + si.busySince() + "," + si.dId() + "," + si.info())
                + "|" + plate + "|" + (online ? "" : hb);
        CardRef ref = cardCache.get(e.dLoc());
        if (ref != null && ref.signature().equals(sig)) {
            if (ref.heartbeat() != null && !hb.equals(ref.heartbeat().getText())) ref.heartbeat().setText(hb);
            return ref.node();
        }
        builtHeartbeat = null;
        Node n = card(e, st);
        cardCache.put(e.dLoc(), new CardRef(sig, n, builtHeartbeat));
        return n;
    }

    private static boolean sameNodes(List<Node> current, List<Node> next) {
        if (current.size() != next.size()) return false;
        for (int i = 0; i < next.size(); i++) if (current.get(i) != next.get(i)) return false;
        return true;
    }

    private Node card(EquipmentEntry e, String st) {
        StationInfo si = live.station(e.dLoc());
        Label dloc = new Label(e.dLoc());
        dloc.setStyle("-fx-font-size: 15px; -fx-font-weight: bold;");
        HBox stLabel = Ui.statusLabel(st);
        HBox head = new HBox(12, Icons.tile(e.dId(), st, 48, e.dLoc() + " · " + e.model() + "\n" + e.name()),
                new VBox(2, dloc, Ui.muted(e.bay())), Ui.spacer(), stLabel);
        head.setAlignment(Pos.CENTER_LEFT);

        int queue = live.queueFor(e).size();
        String hb = si != null && si.lastSeenMs() > 0 ? CLOCK.format(Instant.ofEpochMilli(si.lastSeenMs())) : "—";
        GridPane g = new GridPane();
        g.setHgap(12);
        g.setVgap(5);
        Stats sx = stats(e);
        String cal = Ui.nz(e.calibrationDue());
        String calState = calState(cal);
        String[][] rows = {{"Model", e.model()}, {"Maker", e.manufacturer()}, {"Serial", e.serial()}, {"Firmware", e.firmware()},
                {"IP", e.ip() == null || e.ip().isBlank() ? "-" : e.ip() + ":" + e.port()}, {"DId", e.dId()},
                {"Installed", e.installed()}, {"Calibration", cal.isEmpty() ? "-" : cal + calState},
                {"Queue", queue + " waiting"}, {"Jobs", sx.today + " today · " + sx.total + " total"},
                {"Results", sx.results == 0 ? "-" : sx.results + " (" + sx.notOk + " Not OK)"},
                {"Avg. duration", sx.avgMin < 0 ? "-" : sx.avgMin + " min"}, {"Last result", sx.last == null ? "-" : sx.last},
                {"Heartbeat", hb}};
        for (int i = 0; i < rows.length; i++) {
            Label key = Ui.muted(rows[i][0]);
            key.setMinWidth(Region.USE_PREF_SIZE);
            g.add(key, 0, i);
            Label v = new Label(rows[i][1] == null || rows[i][1].isBlank() ? "-" : rows[i][1]);
            v.setWrapText(true);
            if (rows[i][0].equals("Calibration") && calState.contains("overdue")) v.getStyleClass().add("warn-text");
            if (rows[i][0].equals("Calibration") && calState.contains("due in")) v.setStyle("-fx-text-fill: #EBCB8B;");
            if (rows[i][0].equals("Heartbeat")) builtHeartbeat = v;
            g.add(v, 1, i);
        }

        Node job;
        if (si != null && si.busy()) {
            Order o = live.order(si.busyOrderNo()).orElse(null);
            Label l = new Label(si.busyOrderNo() + " · pos " + si.busyPosition() + (o != null ? " · " + Ui.nz(o.getLicensePlate()) : ""));
            l.setStyle("-fx-font-weight: bold;");
            VBox t = new VBox(2, l, Ui.muted("since " + Ui.nz(si.busySince())));
            Button open = new Button("Open");
            open.getStyleClass().add("small");
            open.setOnAction(ev -> OrderDossierDialog.showOrder(si.busyOrderNo(), live, notifier));
            HBox h = new HBox(10, Icons.tile(si.busyDId(), "Active", 30), t, Ui.spacer(), open);
            if (!si.online()) {
                Label held = new Label("Held by offline station — returned to the queue after "
                        + com.workshopnet.server.NetworkManager.STALE_HOLD_MS / 60_000 + " min without heartbeat");
                held.setWrapText(true);
                held.getStyleClass().add("warn-text");
                t.getChildren().add(held);
                Button release = new Button("Release");
                release.getStyleClass().add("small");
                release.setOnAction(ev -> releaseHeld(e.dLoc(), si.busyOrderNo(), si.busyPosition()));
                h.getChildren().add(release);
            }
            h.setAlignment(Pos.CENTER_LEFT);
            h.getStyleClass().add("job-box");
            job = h;
        } else if ("Free".equals(st)) {
            job = Ui.muted("Free — waiting for orders");
        } else {
            Label l = new Label("No heartbeat" + (si != null && si.lastSeenMs() > 0 ? " since " + hb : " — station app not running"));
            l.getStyleClass().add("warn-text");
            job = l;
        }

        FlowPane actions = new FlowPane(6, 6);
        Button send = new Button("Send Order");
        send.getStyleClass().add("accent");
        send.setOnAction(ev -> sendOrder(e));
        actions.getChildren().add(send);
        String mdl = e.model() == null ? "" : e.model().toLowerCase();
        if ("AWNTXWA".equals(e.family())
                || ("AWNTXOM".equals(e.family()) && (mdl.startsWith("graco") || mdl.startsWith("samoa")))
                || ("AWNTXBR".equals(e.family()) && (mdl.startsWith("bosch bsa") || mdl.startsWith("beissbarth bd")))
                || ("AWNTXEM".equals(e.family()) && (mdl.startsWith("bosch bea") || mdl.startsWith("maha met")))
                || ("AWNTXCT".equals(e.family()) && mdl.contains("coating gauge"))
                || ("AWNTXVI".equals(e.family()) && mdl.contains("workshop-net visual inspection"))
                || ("AWNTXTP".equals(e.family()) && mdl.contains("workshop-net tpms"))
                || ("AWNTXNL".equals(e.family()) && mdl.contains("noise meter"))
                || ("AWNTXPT".equals(e.family()) && (mdl.startsWith("maha lps") || mdl.contains("workshop-net dyno")))
                || ("AWNTXTF".equals(e.family()) && mdl.contains("atf unit"))
                || ("AWNTXAC".equals(e.family()) && (mdl.startsWith("bosch acs") || mdl.contains("waeco asc") || mdl.startsWith("beissbarth acsafe")))
                || ("AWNTXDG".equals(e.family()) && (mdl.startsWith("hella gutmann mega macs") || mdl.startsWith("bosch kts") || mdl.startsWith("beissbarth")))
                || ("AWNTXWB".equals(e.family()) && (mdl.startsWith("hofmann geodyna") || mdl.startsWith("beissbarth g") || mdl.startsWith("hunter")))
                || ("AWNTXHL".equals(e.family()) && (mdl.startsWith("hella gutmann seg") || mdl.startsWith("beissbarth mld") || mdl.startsWith("bosch htd")))
                || ("AWNTXSS".equals(e.family()) && (mdl.startsWith("beissbarth st") || mdl.startsWith("bosch sdl 41")))
                || ("AWNTXSP".equals(e.family()) && (mdl.startsWith("beissbarth sa") || mdl.startsWith("bosch sdl") || mdl.startsWith("maha msd")))) {
            Button openStation = new Button("Open Station");
            openStation.setOnAction(ev -> {
                try {
                    StationLauncher.launch(e.model(), e.dLoc());
                    notifier.info("Starting station", e.model() + " · " + e.dLoc());
                } catch (Exception ex) {
                    notifier.error("Station not started", ex.getMessage());
                }
            });
            actions.getChildren().add(openStation);
        }
        Button config = new Button("Configure");
        config.setOnAction(ev -> editWizard(e));
        Button remove = new Button("Remove");
        remove.setOnAction(ev -> {
            try {
                live.service().deleteEquipment(e.dLoc());
                notifier.info("Equipment removed", e.dLoc());
                render();
            } catch (Exception ex) {
                notifier.error("Not removed", ex.getMessage());
            }
        });
        actions.getChildren().addAll(config, remove);

        VBox card = new VBox(12, head, g, job, actions);
        card.getStyleClass().add("equipment-card");
        card.setPadding(new Insets(15));
        card.setPrefWidth(300);
        return card;
    }

    private record Stats(int today, int total, int results, int notOk, long avgMin, String last) {}

    private static final Stats NO_STATS = new Stats(0, 0, 0, 0, -1, null);
    private List<Order> statsOrders;
    private List<TestResult> statsResults;
    private String statsDay;
    private Map<String, Stats> statsByDLoc = Map.of();

    /** Jobs, results and average duration of one station from orders and NETMAN results (all stations in one pass per data change). */
    private Stats stats(EquipmentEntry e) {
        String today = java.time.LocalDate.now().toString();
        if (statsOrders != live.orders() || statsResults != live.results() || !today.equals(statsDay)) {
            statsOrders = live.orders();
            statsResults = live.results();
            statsDay = today;
            statsByDLoc = buildStats(statsOrders, statsResults, today);
        }
        return statsByDLoc.getOrDefault(e.dLoc(), NO_STATS);
    }

    private static Map<String, Stats> buildStats(List<Order> orders, List<TestResult> results, String today) {
        final class Acc { int today, total, results, notOk; long sum, n; TestResult last; }
        Map<String, Acc> acc = new HashMap<>();
        for (Order o : orders) {
            for (OrderPosition p : o.getPositions()) {
                if (p.getStartedBy() == null) continue;
                Acc x = acc.computeIfAbsent(p.getStartedBy(), k -> new Acc());
                x.total++;
                if (Ui.nz(p.getStartedAt()).startsWith(today)) x.today++;
                if (p.getStartedAt() != null && p.getFinishedAt() != null) {
                    try {
                        var a = java.time.LocalDateTime.parse(p.getStartedAt().substring(0, 19).replace(' ', 'T'));
                        var b = java.time.LocalDateTime.parse(p.getFinishedAt().substring(0, 19).replace(' ', 'T'));
                        x.sum += java.time.Duration.between(a, b).toMinutes();
                        x.n++;
                    } catch (Exception ignored) { }
                }
            }
        }
        for (TestResult r : results) {
            if (r.dLoc() == null) continue;
            Acc x = acc.computeIfAbsent(r.dLoc(), k -> new Acc());
            x.results++;
            if (!r.ok()) x.notOk++;
            if (x.last == null || Ui.nz(r.time()).compareTo(Ui.nz(x.last.time())) > 0) x.last = r;
        }
        Map<String, Stats> out = new HashMap<>();
        acc.forEach((dLoc, x) -> out.put(dLoc, new Stats(x.today, x.total, x.results, x.notOk, x.n == 0 ? -1 : x.sum / x.n,
                x.last == null ? null : (x.last.ok() ? "OK" : "Not OK") + " · " + x.last.orderNo() + " · " + Ui.nz(x.last.time()))));
        return out;
    }

    private static String calState(String date) {
        try {
            long days = java.time.temporal.ChronoUnit.DAYS.between(java.time.LocalDate.now(), java.time.LocalDate.parse(date));
            return days < 0 ? " · overdue" : days <= 30 ? " · due in " + days + " d" : "";
        } catch (Exception ex) {
            return "";
        }
    }

    /** Gives the position of an offline station back to the queue so another station can take it. */
    private void releaseHeld(String dLoc, String orderNo, int position) {
        live.service().releasePosition(orderNo, position, dLoc).whenComplete((r, ex) -> javafx.application.Platform.runLater(() -> {
            if (ex != null) notifier.error("Release failed", ex.getCause() != null ? ex.getCause().getMessage() : ex.getMessage());
            else notifier.info("Position released", orderNo + " · pos " + position + " is back in the queue");
            live.refreshStations();
            live.refreshOrder(orderNo);
        }));
    }

    private void sendOrder(EquipmentEntry e) {
        List<Order> queue = live.queueFor(e);
        if (queue.isEmpty()) {
            notifier.info("No open orders", "No order has an open " + Icons.name(e.dId()) + " position.");
            return;
        }
        ChoiceDialog<Order> d = new ChoiceDialog<>(queue.getFirst(), queue);
        d.setTitle("Send Order to " + e.dLoc());
        d.setHeaderText("Select the order for " + e.model());
        d.getDialogPane().getStylesheets().add(EquipmentController.class.getResource("/css/app.css").toExternalForm());
        d.showAndWait().ifPresent(o -> {
            OrderPosition p = o.getPositions().stream().filter(x -> x.getDId() != null && x.getDId().startsWith(e.family())).findFirst().orElse(null);
            if (p == null) return;
            live.track(live.service().startOrderOnEquipment(o.getOrderNo(), p.getPositionNumber(), e.dLoc()))
                    .thenAccept(r -> Platform.runLater(() -> {
                        notifier.success("Order " + o.getOrderNo() + " sent", Icons.name(p.getDId()) + " → " + e.dLoc());
                        live.refreshOrders();
                    }))
                    .exceptionally(ex -> {
                        Platform.runLater(() -> notifier.error("Not sent", ex.getCause() != null ? ex.getCause().getMessage() : ex.getMessage()));
                        return null;
                    });
        });
    }

    private void addWizard() { wizard(null); }

    private void editWizard(EquipmentEntry e) { wizard(e); }

    /** Add / configure equipment: type (with icon), manufacturer & model, DLoc, bay, IP, port. */
    private void wizard(EquipmentEntry existing) {
        Dialog<ButtonType> d = new Dialog<>();
        d.setTitle(existing == null ? "Add Equipment — Connection Wizard" : "Configure " + existing.dLoc());
        d.setHeaderText(existing == null ? "Step 1: Select Equipment Type" : "Equipment settings");
        d.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        d.getDialogPane().getStylesheets().add(EquipmentController.class.getResource("/css/app.css").toExternalForm());

        ComboBox<EquipmentType> type = new ComboBox<>();
        type.getItems().addAll(EquipmentType.values());
        type.setCellFactory(lv -> typeCell());
        type.setButtonCell(typeCell());
        ComboBox<String> model = new ComboBox<>();
        model.setEditable(true);
        type.setOnAction(ev -> {
            model.getItems().setAll(type.getValue().getKnownModels());
            model.setValue(model.getItems().isEmpty() ? "" : model.getItems().getFirst());
        });
        TextField dloc = new TextField(), name = new TextField(), bay = new TextField(), ip = new TextField(), port = new TextField("81");
        TextField serial = new TextField(), firmware = new TextField();
        DatePicker calibration = new DatePicker(), installed = new DatePicker(java.time.LocalDate.now());
        dloc.setPromptText("e.g. ALIGN02");
        name.setPromptText("e.g. Bay 9 - Wheel Aligner");
        bay.setPromptText("e.g. Bay 9");
        ip.setPromptText("e.g. 192.168.1.20");
        if (existing != null) {
            type.setValue(EquipmentType.fromDId(existing.dId()));
            if (type.getValue() != null) model.getItems().setAll(type.getValue().getKnownModels());
            model.setValue(existing.model());
            dloc.setText(existing.dLoc());
            dloc.setDisable(true);
            name.setText(existing.name());
            bay.setText(existing.bay());
            ip.setText(existing.ip());
            port.setText(String.valueOf(existing.port()));
            serial.setText(existing.serial());
            firmware.setText(existing.firmware());
            try { calibration.setValue(java.time.LocalDate.parse(existing.calibrationDue())); } catch (Exception ignored) { }
            try { installed.setValue(java.time.LocalDate.parse(existing.installed())); } catch (Exception ignored) { installed.setValue(null); }
        } else {
            type.getSelectionModel().selectFirst();
            type.getOnAction().handle(null);
        }
        GridPane g = new GridPane();
        g.setHgap(12);
        g.setVgap(10);
        String[] labels = {"Type", "Manufacturer & Model", "DLoc", "Name", "Bay", "IP", "Port", "Serial number", "Firmware",
                "Calibration due", "Installed"};
        Node[] fields = {type, model, dloc, name, bay, ip, port, serial, firmware, calibration, installed};
        for (int i = 0; i < labels.length; i++) {
            g.add(Ui.muted(labels[i]), 0, i);
            g.add(fields[i], 1, i);
            if (fields[i] instanceof Region r) { r.setPrefWidth(320); }
        }
        g.setPadding(new Insets(14));
        d.getDialogPane().setContent(g);
        d.showAndWait().filter(b -> b == ButtonType.OK).ifPresent(b -> {
            if (dloc.getText().isBlank() || type.getValue() == null) {
                notifier.warn("Not saved", "Type and DLoc are required.");
                return;
            }
            int p = 81;
            try { p = Integer.parseInt(port.getText().trim()); } catch (Exception ignored) { }
            EquipmentEntry entry = new EquipmentEntry(dloc.getText().trim().toUpperCase(),
                    name.getText().isBlank() ? model.getValue() : name.getText().trim(),
                    bay.getText().isBlank() ? "-" : bay.getText().trim(), type.getValue().getDId(),
                    model.getValue() == null ? "" : model.getValue(), ip.getText().trim(), p, serial.getText().trim(),
                    firmware.getText().trim(), calibration.getValue() == null ? null : calibration.getValue().toString(),
                    installed.getValue() == null ? null : installed.getValue().toString());
            try {
                live.service().saveEquipment(entry);
                notifier.success(existing == null ? "Equipment added" : "Equipment saved", entry.dLoc() + " · " + entry.model());
                render();
            } catch (Exception ex) {
                notifier.error("Not saved", ex.getMessage());
            }
        });
    }

    private static ListCell<EquipmentType> typeCell() {
        return new ListCell<>() {
            @Override
            protected void updateItem(EquipmentType t, boolean empty) {
                super.updateItem(t, empty);
                if (empty || t == null) { setGraphic(null); setText(null); return; }
                HBox h = new HBox(8, Icons.tile(t.getDId(), null, 24), new Label(t.getLabel()));
                h.setAlignment(Pos.CENTER_LEFT);
                setGraphic(h);
                setText(null);
            }
        };
    }

    public Node getView() { return view; }
}
