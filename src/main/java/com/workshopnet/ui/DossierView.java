package com.workshopnet.ui;

import com.workshopnet.model.*;
import com.workshopnet.ui.controllers.ReportDialog;
import com.workshopnet.ui.controllers.SendToEquipmentDialog;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * Full detail of an order and its vehicle: current order (positions, stations, times, amounts, timeline),
 * vehicle specification and equipment, customer with contacts, comments and ownership history,
 * every order of the vehicle, all results with reports and the complete event timeline.
 */
public class DossierView {

    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final LiveData live;
    private final Notifier notifier;
    private final Consumer<String> openOrder;
    private final Runnable reload;

    public DossierView(LiveData live, Notifier notifier, Consumer<String> openOrder, Runnable reload) {
        this.live = live;
        this.notifier = notifier;
        this.openOrder = openOrder;
        this.reload = reload;
    }

    /** Header + tabs for the whole dossier. */
    public Node build(Dossier d, boolean orderFocus) {
        TabPane tabs = new TabPane();
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        if (d.order() != null && orderFocus) tabs.getTabs().add(tab("Current order", currentOrder(d)));
        tabs.getTabs().add(tab("Vehicle", vehicle(d)));
        tabs.getTabs().add(tab("Customer", customer(d)));
        tabs.getTabs().add(tab("Order history (" + d.history().size() + ")", history(d)));
        tabs.getTabs().add(tab("Results & reports (" + d.results().size() + ")", results(d)));
        tabs.getTabs().add(tab("Timeline (" + d.events().size() + ")", timeline(d)));
        VBox root = new VBox(14, header(d, orderFocus), tabs);
        VBox.setVgrow(tabs, Priority.ALWAYS);
        return root;
    }

    private static Tab tab(String title, Node content) {
        ScrollPane sp = new ScrollPane(content);
        sp.setFitToWidth(true);
        sp.getStyleClass().add("bare-scroll");
        VBox.setMargin(content, new Insets(12));
        Tab t = new Tab(title, sp);
        return t;
    }

    // --------------------------------------------------------------------------------- header

    private Node header(Dossier d, boolean orderFocus) {
        Order o = d.order();
        Label title = new Label(orderFocus && o != null ? "Order " + o.getOrderNo() : Ui.nz(d.v("make")) + " " + Ui.nz(d.v("variant")));
        title.setStyle("-fx-font-size: 22px; -fx-font-weight: bold;");
        HBox line1 = new HBox(12, title);
        line1.setAlignment(Pos.CENTER_LEFT);
        if (orderFocus && o != null) {
            line1.getChildren().addAll(Ui.badge(o.getStatus()), chip(Ui.typeWord(o.getOrderType())),
                    Ui.muted(o.getDate() != null ? o.getDate().toString() : ""), Ui.spacer());
            Label amount = new Label(Ui.money(o));
            amount.setStyle("-fx-font-size: 18px; -fx-font-weight: bold;");
            Button send = new Button("Send to Equipment");
            send.getStyleClass().add("accent");
            send.setOnAction(e -> SendToEquipmentDialog.show(o, live, notifier));
            Button refresh = new Button("Refresh");
            refresh.setOnAction(e -> reload.run());
            line1.getChildren().addAll(amount, send, refresh);
        } else {
            line1.getChildren().add(Ui.spacer());
        }
        String veh = String.join(" · ", nonNull(join(d.v("make"), d.v("variant")), plate(d, o), "VIN " + Ui.nz(d.v("vin") != null ? d.v("vin") : o != null ? o.getVehicleRef() : ""),
                d.v("mileage") != null ? km(d.v("mileage")) : null, d.v("first_registration") != null ? "first reg. " + d.v("first_registration") : null));
        String cust = String.join(" · ", nonNull(d.c("company") != null ? d.c("company") : d.c("name"), d.c("contact_person"),
                d.c("mobile") != null ? d.c("mobile") : d.c("phone"), d.c("email"), d.c("customer_ref") != null ? "Customer " + d.c("customer_ref") : null));
        Node vIcon = Icons.tile("AWNTXCM000", null, 40, "Vehicle");
        HBox l2 = new HBox(10, vIcon, new Label(veh));
        l2.setAlignment(Pos.CENTER_LEFT);
        HBox l3 = new HBox(10, Icons.tile("AWNTXVI000", null, 40, "Customer"), new Label(cust.isBlank() ? "Customer data not on file" : cust));
        l3.setAlignment(Pos.CENTER_LEFT);
        VBox box = new VBox(10, line1, l2, l3);
        box.getStyleClass().addAll("panel", "dossier-head");
        box.setPadding(new Insets(16, 18, 16, 18));
        return box;
    }

    // --------------------------------------------------------------------------------- current order

    private Node currentOrder(Dossier d) {
        Order o = d.order();
        int total = o.getPositions().size(), done = Ui.done(o);
        long active = o.getPositions().stream().filter(p -> p.getStatus() == OrderStatus.ACTIVE).count();
        long waiting = o.getPositions().stream().filter(p -> p.getStatus() == OrderStatus.NEW || p.getStatus() == null).count();
        long interrupted = o.getPositions().stream().filter(p -> p.getStatus() == OrderStatus.INTERRUPTED).count();
        String started = o.getPositions().stream().map(OrderPosition::getStartedAt).filter(Objects::nonNull).sorted().findFirst().orElse(null);
        String finished = done == total && total > 0 ? o.getPositions().stream().map(OrderPosition::getFinishedAt).filter(Objects::nonNull)
                .max(String::compareTo).orElse(null) : null;

        HBox kpis = new HBox(12,
                kpi("Positions", String.valueOf(total), null),
                kpi("Done", done + " of " + total, "Closed"),
                kpi("In work", String.valueOf(active), "Active"),
                kpi("Waiting", String.valueOf(waiting), "New"),
                kpi("Interrupted", String.valueOf(interrupted), "Interrupted"),
                kpi("Started", started == null ? "—" : started.substring(Math.min(11, started.length())), null),
                kpi(finished != null ? "Lead time" : "Elapsed", started == null ? "—" : elapsed(started, finished), null));
        kpis.getChildren().forEach(n -> HBox.setHgrow(n, Priority.ALWAYS));

        ProgressBar pb = new ProgressBar(total == 0 ? 0 : done / (double) total);
        pb.setMaxWidth(Double.MAX_VALUE);
        pb.getStyleClass().add("big-progress");

        // positions: one row per position, fixed columns, small icons, even spacing
        VBox g = new VBox(0);
        g.getStyleClass().add("pos-grid");
        double[] cw = {34, 46, 210, 105, 95, 175, 120, 120, 70, 70, 100};
        String[] heads = {"", "Pos", "Work", "DId", "Status", "Station", "Started", "Finished", "Duration", "Result", ""};
        HBox head = new HBox(10);
        head.getStyleClass().add("pos-head");
        for (int i = 0; i < heads.length; i++) {
            Label h = new Label(heads[i]);
            h.getStyleClass().add("grid-head");
            head.getChildren().add(cell(h, cw[i]));
        }
        g.getChildren().add(head);
        int r = 0;
        for (OrderPosition p : o.getPositions()) {
            String st = p.getStatus() == null ? "New" : p.getStatus().getLabel();
            TestResult res = d.results().stream().filter(x -> x.orderNo().equals(o.getOrderNo()) && x.position() == p.getPositionNumber())
                    .reduce((a, b2) -> b2).orElse(null);
            Label did = new Label(Ui.nz(p.getDId()));
            did.getStyleClass().add("mono");
            Node action;
            if (res != null) {
                Button rep = new Button("Open report");
                rep.getStyleClass().add("small");
                rep.setOnAction(e -> ReportDialog.show(res, live, notifier));
                action = rep;
            } else {
                action = new Label();
            }
            Node[] cells = {Icons.tile(p.getDId(), st, 26, "Position " + p.getPositionNumber()), new Label(String.valueOf(p.getPositionNumber())),
                    new Label(Icons.name(p.getDId())), did, Ui.statusLabel(st), stationCell(p.getStartedBy(), p.getDId(), p.getAssignedTo()),
                    new Label(shortTs(p.getStartedAt())), new Label(shortTs(p.getFinishedAt())),
                    new Label(p.getStartedAt() == null ? "—" : elapsed(p.getStartedAt(), p.getFinishedAt())),
                    res == null ? Ui.muted("—") : Ui.resultBadge(res.ok()), action};
            HBox row = new HBox(10);
            row.setAlignment(Pos.CENTER_LEFT);
            row.setMinHeight(44);
            row.getStyleClass().add("pos-row");
            if (r++ % 2 == 1) row.getStyleClass().add("odd");
            for (int i = 0; i < cells.length; i++) row.getChildren().add(cell(cells[i], cw[i]));
            g.getChildren().add(row);
        }

        // money
        OrderValue v = o.getOrderValue();
        GridPane money = kvGrid(new String[][]{
                {"Gross", Ui.money(o)},
                {"Tax", v == null ? "-" : fmt(v.getTaxAmount()) + (v.getTaxCode() != null ? " (" + v.getTaxCode() + " %)" : "")},
                {"Wages (net)", v == null ? "-" : fmt(v.getWagesAmount())},
                {"Material (net)", v == null ? "-" : fmt(v.getMaterialAmount())},
                {"Agency goods", v == null ? "-" : fmt(v.getAgencyGoodsAmount())}});
        GridPane info = kvGrid(new String[][]{
                {"Order #", o.getOrderNo()}, {"Type", Ui.typeWord(o.getOrderType())}, {"Date", o.getDate() == null ? "-" : o.getDate().toString()},
                {"Service advisor", o.getServiceAdvisor()}, {"Customer ref", o.getCustomerRef()}, {"Dealer", o.getDealer()},
                {"Brand", o.getBrandId()}, {"Country", o.getCountryCode()}});

        List<NetEvent> evs = d.events().stream().filter(e -> o.getOrderNo().equals(e.orderNo())).toList();
        VBox tl = timelineList(evs, 12);

        HBox bottom = new HBox(14, Ui.panel(Ui.section("Order data"), info), Ui.panel(Ui.section("Amounts"), money),
                Ui.panel(Ui.section("Timeline of this order"), tl));
        bottom.getChildren().forEach(n -> HBox.setHgrow(n, Priority.ALWAYS));

        return new VBox(14, kpis, pb, Ui.panel(Ui.section("Work positions"), g), bottom);
    }

    private Node stationCell(String dLoc, String dId, String assigned) {
        if (dLoc == null || dLoc.isBlank()) {
            return Ui.muted(assigned != null && !assigned.isBlank() ? "Sent to " + assigned : "Any matching station");
        }
        EquipmentEntry e = live.equipment(dLoc).orElse(null);
        String tip = dLoc + (e != null ? " · " + e.model() + " · " + e.bay() + (e.serial() != null ? " · S/N " + e.serial() : "") : "");
        HBox h = new HBox(8, Icons.tile(e != null ? e.dId() : dId, null, 26, tip),
                new VBox(1, new Label(dLoc), Ui.muted(e != null ? e.model() : "")));
        h.setAlignment(Pos.CENTER_LEFT);
        return h;
    }

    // --------------------------------------------------------------------------------- vehicle

    private Node vehicle(Dossier d) {
        GridPane ident = kvGrid(new String[][]{
                {"Make", d.v("make")}, {"Model / variant", d.v("variant") != null ? d.v("variant") : d.v("model")},
                {"Body", join(d.v("body"), d.v("doors") != null ? d.v("doors") + " doors" : null, d.v("seats") != null ? d.v("seats") + " seats" : null)},
                {"VIN", d.v("vin")}, {"License plate", d.v("license_plate")}, {"Colour", d.v("color")},
                {"First registration", d.v("first_registration")}, {"Mileage", d.v("mileage") == null ? null : km(d.v("mileage"))},
                {"Next inspection (HU/AU)", d.v("next_inspection")}, {"Origin", d.v("origin")}});
        GridPane tech = kvGrid(new String[][]{
                {"Engine code", d.v("engine_code")}, {"Displacement", d.v("displacement")},
                {"Power", d.v("power_kw") == null ? null : d.v("power_kw") + " kW / " + Math.round(Double.parseDouble(d.v("power_kw")) * 1.35962) + " PS"},
                {"Fuel", d.v("fuel")}, {"Emission class", d.v("emission_class")}, {"Emission code", d.v("emission_code")},
                {"Transmission", d.v("transmission")}, {"Drive", d.v("drive")}, {"Engine nominal speed", d.v("engine_nominal_speed")}});
        GridPane chassis = kvGrid(new String[][]{
                {"Tyres front", d.v("tyres_front")}, {"Tyres rear", d.v("tyres_rear")}, {"Wheelbase", d.v("wheelbase")},
                {"Curb weight", d.v("curb_weight")}, {"KBA code (HSN/TSN)", d.v("kba_code")}, {"Type key", d.v("type_key")},
                {"Year of manufacture", d.v("year_of_manufacture")}});
        FlowPane eq = new FlowPane(8, 8);
        for (String item : d.equipment()) eq.getChildren().add(chip(item));
        if (d.equipment().isEmpty()) eq.getChildren().add(Ui.muted("No equipment list on file"));

        // vehicle statistics from history
        double spent = d.history().stream().mapToDouble(Ui::amount).sum();
        String first = d.history().stream().map(Order::getDate).filter(Objects::nonNull).min(Comparator.naturalOrder()).map(Object::toString).orElse("—");
        String last = d.history().stream().map(Order::getDate).filter(Objects::nonNull).max(Comparator.naturalOrder()).map(Object::toString).orElse("—");
        long notOk = d.results().stream().filter(r -> !r.ok()).count();
        HBox stats = new HBox(12, kpi("Orders", String.valueOf(d.history().size()), null), kpi("Total spent", fmt(spent), null),
                kpi("First visit", first, null), kpi("Last visit", last, null),
                kpi("Results", d.results().size() + (notOk > 0 ? " (" + notOk + " Not OK)" : ""), notOk > 0 ? "NOT_OK" : null));
        stats.getChildren().forEach(n -> HBox.setHgrow(n, Priority.ALWAYS));

        HBox cols = new HBox(14, Ui.panel(Ui.section("Identification"), ident), Ui.panel(Ui.section("Engine & drivetrain"), tech),
                Ui.panel(Ui.section("Chassis & homologation"), chassis));
        cols.getChildren().forEach(n -> HBox.setHgrow(n, Priority.ALWAYS));
        return new VBox(14, stats, cols, Ui.panel(Ui.section("Equipment (" + d.equipment().size() + ")"), eq));
    }

    // --------------------------------------------------------------------------------- customer

    private Node customer(Dossier d) {
        VBox left;
        if (d.customer() == null || d.customer().isEmpty()) {
            left = Ui.panel(Ui.section("Customer"), Ui.muted("No customer record on file."));
        } else {
            GridPane contact = kvGrid(new String[][]{
                    {"Name", d.c("name")}, {"Type", d.c("type")}, {"Company", d.c("company")}, {"Contact person", d.c("contact_person")},
                    {"Phone", d.c("phone")}, {"Mobile", d.c("mobile")}, {"E-mail", d.c("email")},
                    {"Address", String.join(", ", nonNull(d.c("street"), join(d.c("zip"), d.c("city")), d.c("country")))},
                    {"Customer since", d.c("since")}, {"Customer ref", d.c("customer_ref")},
                    {"Preferred contact", d.c("preferred_contact")}, {"Language", d.c("language")},
                    {"Marketing consent", d.c("marketing_consent")}, {"Payment terms", d.c("payment_terms")}});
            Label notes = new Label(d.c("notes") == null ? "—" : d.c("notes"));
            notes.setWrapText(true);
            VBox vehicles = new VBox(6);
            for (Map<String, String> cv : d.customerVehicles()) {
                vehicles.getChildren().add(new Label(Ui.nz(cv.get("VEHICLE_MODEL")) + " · " + Ui.nz(cv.get("LICENSE_PLATE")) + " · " + Ui.nz(cv.get("VEHICLE_REF"))));
            }
            if (vehicles.getChildren().isEmpty()) vehicles.getChildren().add(Ui.muted("—"));
            left = new VBox(14, Ui.panel(Ui.section("Contact"), contact), Ui.panel(Ui.section("Notes"), notes),
                    Ui.panel(Ui.section("Vehicles of this customer"), vehicles));
        }
        left.setPrefWidth(520);

        // comments
        VBox comments = new VBox(8);
        for (Map<String, String> c : d.comments()) {
            Label head = new Label(Ui.nz(c.get("TS")) + "  ·  " + Ui.nz(c.get("AUTHOR")) + (c.get("ORDER_NO") != null ? "  ·  order " + c.get("ORDER_NO") : ""));
            head.getStyleClass().add("muted");
            Label text = new Label(Ui.nz(c.get("TEXT")));
            text.setWrapText(true);
            VBox item = new VBox(3, head, text);
            item.getStyleClass().add("comment");
            comments.getChildren().add(item);
        }
        if (d.comments().isEmpty()) comments.getChildren().add(Ui.muted("No comments yet"));
        TextArea input = new TextArea();
        input.setPromptText("Add a comment for the customer / vehicle file…");
        input.setPrefRowCount(3);
        input.setWrapText(true);
        Button add = new Button("Add comment");
        add.getStyleClass().add("accent");
        add.setOnAction(e -> {
            if (input.getText().isBlank()) return;
            Loading.button(add, true);
            live.track(live.service().addComment(d.c("customer_ref"), d.v("vin"), d.order() != null ? d.order().getOrderNo() : null, input.getText().trim()))
                    .whenComplete((r, ex) -> Platform.runLater(() -> {
                        Loading.button(add, false);
                        if (ex != null) notifier.error("Comment not saved", ex.getMessage());
                        else { notifier.success("Comment saved", "Added to the customer file"); reload.run(); }
                    }));
        });
        HBox addBar = new HBox(add);
        addBar.setAlignment(Pos.CENTER_RIGHT);

        // ownership
        GridPane owners = new GridPane();
        owners.setHgap(16);
        owners.setVgap(8);
        String[] oh = {"Owner", "From", "To", "Mileage at purchase", "Note"};
        for (int i = 0; i < oh.length; i++) {
            Label l = new Label(oh[i]);
            l.getStyleClass().add("grid-head");
            owners.add(l, i, 0);
        }
        int r = 1;
        for (Map<String, String> o : d.owners()) {
            boolean current = o.get("TO_DATE") == null;
            Label name = new Label(Ui.nz(o.get("OWNER_NAME")) + (current ? "  (current)" : ""));
            if (current) name.setStyle("-fx-font-weight: bold;");
            owners.add(name, 0, r);
            owners.add(new Label(Ui.nz(o.get("FROM_DATE"))), 1, r);
            owners.add(new Label(o.get("TO_DATE") == null ? "—" : o.get("TO_DATE")), 2, r);
            owners.add(new Label(o.get("MILEAGE_AT_PURCHASE") == null ? "—" : km(o.get("MILEAGE_AT_PURCHASE"))), 3, r);
            owners.add(new Label(Ui.nz(o.get("NOTE"))), 4, r);
            r++;
        }
        if (d.owners().isEmpty()) owners.add(Ui.muted("No ownership history on file"), 0, 1, 5, 1);

        VBox right = new VBox(14, Ui.panel(Ui.section("Comments (" + d.comments().size() + ")"), comments, input, addBar),
                Ui.panel(Ui.section("Ownership history (" + d.owners().size() + ")"), owners));
        HBox.setHgrow(right, Priority.ALWAYS);
        return new HBox(14, left, right);
    }

    // --------------------------------------------------------------------------------- history / results / timeline

    private Node history(Dossier d) {
        PagedTable<Order> t = new PagedTable<>("All orders of this vehicle",
                PagedTable.Col.<Order>of("Status", o -> o.getStatus() == null ? "New" : o.getStatus().getLabel())
                        .choices("New", "Active", "Interrupted", "Closed", "Finished", "Cancelled")
                        .graphic(o -> Ui.statusLabel(o.getStatus() == null ? "New" : o.getStatus().getLabel())).width(110),
                PagedTable.Col.<Order>of("Order #", Order::getOrderNo).width(100),
                PagedTable.Col.<Order>of("Date", o -> o.getDate() == null ? "" : o.getDate().toString()).width(100),
                PagedTable.Col.<Order>of("Type", o -> Ui.typeWord(o.getOrderType())).choices("Normal", "Warranty", "Offer", "New equipment").width(100),
                PagedTable.Col.<Order>of("Advisor", o -> Ui.nz(o.getServiceAdvisor())).width(80),
                PagedTable.Col.<Order>of("Works", o -> o.getPositions().stream().map(p -> Icons.name(p.getDId())).collect(Collectors.joining(" ")))
                        .graphic(DossierView::works).noSort().width(250),
                PagedTable.Col.<Order>of("Progress", o -> Ui.done(o) + "/" + o.getPositions().size()).graphic(Ui::progress).noFilter().width(120),
                PagedTable.Col.<Order>of("Done by", Ui::takenBy).width(100),
                PagedTable.Col.<Order>of("Amount", Ui::money).sortBy(Comparator.comparingDouble(Ui::amount)).right().noFilter().width(110),
                PagedTable.Col.<Order>of("", o -> "").graphic(o -> {
                    Button b = new Button("Open");
                    b.getStyleClass().add("small");
                    b.setOnAction(e -> openOrder.accept(o.getOrderNo()));
                    return b;
                }).noSort().noFilter().center().width(80));
        t.setItems(d.history());
        t.sortBy(2, false);
        return t;
    }

    public static Node works(Order o) {
        HBox f = new HBox(5);
        f.setAlignment(Pos.CENTER_LEFT);
        List<OrderPosition> ps = o.getPositions();
        int max = ps.size() > 6 ? 5 : 6;
        for (int i = 0; i < Math.min(max, ps.size()); i++) {
            OrderPosition p = ps.get(i);
            f.getChildren().add(Icons.tile(p.getDId(), p.getStatus() == null ? "New" : p.getStatus().getLabel(), 30,
                    "Position " + p.getPositionNumber() + (p.getStartedBy() != null ? " · station " + p.getStartedBy() : "")));
        }
        if (ps.size() > max) {
            Label more = new Label("+" + (ps.size() - max));
            more.getStyleClass().add("more-chip");
            more.setMinWidth(Region.USE_PREF_SIZE);
            Tooltip.install(more, Ui.tip(ps.subList(max, ps.size()).stream().map(x -> Icons.name(x.getDId())).collect(Collectors.joining("\n"))));
            f.getChildren().add(more);
        }
        return f;
    }

    private Node results(Dossier d) {
        PagedTable<TestResult> t = new PagedTable<>("Results of all orders",
                PagedTable.Col.<TestResult>of("Time", r -> Ui.nz(r.time())).width(150),
                PagedTable.Col.<TestResult>of("Order #", TestResult::orderNo).width(100),
                PagedTable.Col.<TestResult>of("Work", r -> Icons.name(r.dId())).graphic(r -> {
                    HBox h = new HBox(8, Icons.tile(r.dId(), r.ok() ? "OK" : "NOT_OK", 30, "Position " + r.position()), new Label(Icons.name(r.dId())));
                    h.setAlignment(Pos.CENTER_LEFT);
                    return h;
                }).width(220),
                PagedTable.Col.<TestResult>of("Pos", r -> String.valueOf(r.position())).center().noFilter().width(60),
                PagedTable.Col.<TestResult>of("Station", r -> Ui.nz(r.dLoc())).width(100),
                PagedTable.Col.<TestResult>of("Result", r -> r.ok() ? "OK" : "Not OK").choices("OK", "Not OK").graphic(r -> Ui.resultBadge(r.ok())).center().width(90),
                PagedTable.Col.<TestResult>of("", r -> "").graphic(r -> {
                    Button b = new Button("Open report");
                    b.getStyleClass().add("small");
                    b.setOnAction(e -> ReportDialog.show(r, live, notifier));
                    return b;
                }).noSort().noFilter().center().width(120));
        t.setItems(d.results());
        t.sortBy(0, false);
        return t;
    }

    private Node timeline(Dossier d) {
        PagedTable<NetEvent> t = new PagedTable<>("Every event of this vehicle's orders",
                PagedTable.Col.<NetEvent>of("Time", e -> Ui.nz(e.time())).width(150),
                PagedTable.Col.<NetEvent>of("Event", NetEvent::label).graphic(e -> {
                    HBox h = new HBox(6, new javafx.scene.shape.Circle(5, javafx.scene.paint.Color.web(eventColor(e))), new Label(e.label()));
                    h.setAlignment(Pos.CENTER_LEFT);
                    return h;
                }).width(170),
                PagedTable.Col.<NetEvent>of("Order #", e -> Ui.nz(e.orderNo())).width(100),
                PagedTable.Col.<NetEvent>of("Work", e -> e.dId() == null ? "" : Icons.name(e.dId()))
                        .graphic(e -> e.dId() == null ? Ui.muted("—") : Icons.tile(e.dId(), null, 28, "Position " + e.position())).center().width(70),
                PagedTable.Col.<NetEvent>of("Station", e -> Ui.nz(e.dLoc())).width(100),
                PagedTable.Col.<NetEvent>of("Details", e -> Ui.nz(e.details())).grow().width(260));
        t.setItems(d.events());
        t.sortBy(0, false);
        return t;
    }

    public static String eventColor(NetEvent e) {
        return switch (e.type() == null ? "" : e.type()) {
            case "CLAIMED", "ONLINE" -> "#32CD32";
            case "CREATED", "ASSIGNED" -> "#1E90FF";
            case "REJECTED", "RELEASED" -> "#FFA500";
            case "OFFLINE" -> "#FF3B30";
            case "RESULT" -> "OK".equalsIgnoreCase(e.details()) ? "#5E81AC" : "#FF3B30";
            default -> "#8C8C8C";
        };
    }

    private static VBox timelineList(List<NetEvent> evs, int max) {
        VBox v = new VBox(6);
        for (int i = evs.size() - 1, n = 0; i >= 0 && n < max; i--, n++) {
            NetEvent e = evs.get(i);
            HBox row = new HBox(8, new javafx.scene.shape.Circle(4, javafx.scene.paint.Color.web(eventColor(e))),
                    new Label(Ui.nz(e.time())), new Label(e.label() + (e.dLoc() != null ? " · " + e.dLoc() : "")
                    + (e.position() > 0 ? " · pos " + e.position() : "")));
            row.setAlignment(Pos.CENTER_LEFT);
            v.getChildren().add(row);
        }
        if (evs.isEmpty()) v.getChildren().add(Ui.muted("No events recorded for this order yet"));
        return v;
    }

    // --------------------------------------------------------------------------------- helpers

    private static Node kpi(String label, String value, String status) {
        Label l = new Label(label);
        if (status != null) l.setStyle("-fx-text-fill: " + Ui.statusColor(status) + ";");
        else l.getStyleClass().add("muted");
        Label v = new Label(value);
        v.getStyleClass().add("kpi-value-sm");
        VBox b = new VBox(3, l, v);
        b.getStyleClass().add("kpi-tile");
        if (status != null) b.setStyle("-fx-border-color: #3f4757 #3f4757 #3f4757 " + Ui.statusColor(status) + ";");
        b.setPadding(new Insets(10, 12, 10, 12));
        b.setMinWidth(90);
        b.setPrefWidth(140);
        b.setMaxWidth(Double.MAX_VALUE);
        return b;
    }

    private static String shortTs(String ts) {
        return ts == null || ts.isBlank() ? "—" : ts.length() >= 16 ? ts.substring(0, 16) : ts;
    }

    private static Node cell(Node n, double w) {
        HBox box = new HBox(n);
        box.setAlignment(Pos.CENTER_LEFT);
        box.setMinWidth(w);
        box.setPrefWidth(w);
        box.setMaxWidth(w);
        if (n instanceof Label l) l.setTextOverrun(OverrunStyle.ELLIPSIS);
        return box;
    }

    private static GridPane kvGrid(String[][] rows) {
        GridPane g = new GridPane();
        g.setHgap(14);
        g.setVgap(7);
        for (int i = 0; i < rows.length; i++) {
            Label k = new Label(rows[i][0]);
            k.getStyleClass().add("muted");
            k.setMinWidth(Region.USE_PREF_SIZE);
            Label v = new Label(rows[i][1] == null || rows[i][1].isBlank() ? "—" : rows[i][1]);
            v.setWrapText(true);
            g.add(k, 0, i);
            g.add(v, 1, i);
        }
        return g;
    }

    private static Label chip(String text) {
        Label l = new Label(text);
        l.getStyleClass().add("info-chip");
        return l;
    }

    private static String plate(Dossier d, Order o) {
        return d.v("license_plate") != null ? d.v("license_plate") : o != null ? o.getLicensePlate() : null;
    }

    private static String join(String... parts) {
        return Arrays.stream(parts).filter(p -> p != null && !p.isBlank()).collect(Collectors.joining(" "));
    }

    private static String[] nonNull(String... parts) {
        return Arrays.stream(parts).filter(p -> p != null && !p.isBlank()).toArray(String[]::new);
    }

    public static String km(String v) {
        try { return String.format(Locale.GERMANY, "%,d km", Long.parseLong(v.trim())); } catch (Exception e) { return v; }
    }

    private static String fmt(double v) {
        return String.format(Locale.GERMANY, "%,.2f EUR", v);
    }

    public static String elapsed(String from, String to) {
        try {
            LocalDateTime a = LocalDateTime.parse(from.substring(0, 19), TS);
            LocalDateTime b = to == null ? LocalDateTime.now() : LocalDateTime.parse(to.substring(0, 19), TS);
            long m = Math.max(0, Duration.between(a, b).toMinutes());
            return m < 60 ? m + " min" : m < 1440 ? (m / 60) + " h " + (m % 60) + " min" : (m / 1440) + " d " + ((m % 1440) / 60) + " h";
        } catch (Exception e) {
            return "—";
        }
    }
}
