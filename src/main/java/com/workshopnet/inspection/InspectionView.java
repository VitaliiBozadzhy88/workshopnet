package com.workshopnet.inspection;

import com.workshopnet.inspection.InspectionCore.*;
import com.workshopnet.oil.JobSelection;
import com.workshopnet.oil.OilJob;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.css.PseudoClass;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.control.*;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.*;
import javafx.scene.paint.*;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.scene.text.TextAlignment;
import javafx.util.Duration;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

/**
 * Generic Workshop-Net Visual Inspection — digital vehicle inspection on the workshop tablet / bay screen.
 * Layout: header, prompt, navigation (Orders, Check-in, the six inspection sections with red / amber / green counters,
 * Summary &amp; approval, Photos, Log, Settings), work area (item list with traffic-light rating + detail with
 * thresholds, note and photos) and the vehicle card on the right (progress ring, counters, lift state, estimate).
 */
public class InspectionView {

    enum Page { ORDERS, CHECKIN, SECTION, SUMMARY, PHOTOS, LOG, SETTINGS }

    static final Color GREEN = Color.web("#2f9e44"), AMBER = Color.web("#f59f00"), RED = Color.web("#e03131"), GREY = Color.web("#adb5bd"), NA = Color.web("#ced4da"),
            INK = Color.web("#1e2a36"), BLUE = Color.web("#1c7ed6");

    private final InspectionCore core;
    private final BorderPane root = new BorderPane();
    private final StackPane content = new StackPane();
    private final VBox toasts = new VBox(8);
    private final VBox nav = new VBox(2);
    private final Label vehicle = new Label();
    private final Button action = new Button();
    private final List<Runnable> live = new ArrayList<>();
    private Page page = Page.ORDERS;
    private Phase lastPhase = Phase.IDLE;
    private Canvas card;
    private String pinType = "Scratch";

    public InspectionView(InspectionCore core) {
        this.core = core;
        core.setNotifier(this::toast);
        toasts.setPickOnBounds(false);
        toasts.setAlignment(Pos.TOP_RIGHT);
        toasts.setPadding(new Insets(12));
        build();
        core.tick.addListener((o, a, b) -> { if (b.intValue() % 3 == 0) { drawCard(); for (Runnable r : List.copyOf(live)) r.run(); } });
        core.rev.addListener((o, a, b) -> { renderVehicle(); refresh(); });
        renderVehicle();
        refresh();
    }

    public BorderPane getRoot() { return root; }

    static Color color(Status s) { return switch (s) { case GREEN -> GREEN; case AMBER -> AMBER; case RED -> RED; case NA -> NA; case OPEN -> GREY; }; }

    // ------------------------------------------------------------------ frame

    private void build() {
        root.getStyleClass().add("vis-root");
        Label brand = new Label("WorkshopNet");
        brand.getStyleClass().add("vis-brand");
        brand.setMinWidth(Region.USE_PREF_SIZE);
        Label chip = new Label("Visual Inspection");
        chip.getStyleClass().add("vis-chip");
        chip.setMinWidth(Region.USE_PREF_SIZE);
        vehicle.getStyleClass().add("vis-vehicle");
        vehicle.setMinWidth(0);
        Label net = new Label();
        net.textProperty().bind(core.status);
        net.getStyleClass().add("vis-net");
        net.setMinWidth(Region.USE_PREF_SIZE);
        core.online.addListener((o, a, b) -> net.pseudoClassStateChanged(PseudoClass.getPseudoClass("off"), !b));
        ComboBox<Technician> tech = new ComboBox<>(FXCollections.observableArrayList(core.technicians));
        tech.valueProperty().bindBidirectional(core.technician);
        tech.setConverter(conv(Technician::name));
        tech.setMinWidth(Region.USE_PREF_SIZE);
        Label clock = new Label(LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm")));
        clock.getStyleClass().add("vis-clock");
        clock.setMinWidth(Region.USE_PREF_SIZE);
        Timeline t = new Timeline(new KeyFrame(Duration.seconds(1), e -> clock.setText(LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm")))));
        t.setCycleCount(Timeline.INDEFINITE);
        t.play();
        HBox top = new HBox(14, brand, chip, vehicle, grow(), net, tech, clock);
        top.setAlignment(Pos.CENTER_LEFT);
        top.getStyleClass().add("vis-top");
        Label prompt = new Label();
        prompt.textProperty().bind(core.prompt);
        prompt.getStyleClass().add("vis-prompt");
        prompt.setMaxWidth(Double.MAX_VALUE);
        prompt.setWrapText(true);
        root.setTop(new VBox(top, prompt));
        nav.getStyleClass().add("vis-nav");
        nav.setPrefWidth(250);
        root.setLeft(nav);
        content.setPadding(new Insets(14));
        root.setCenter(new StackPane(content, toasts));
        card = new Canvas(250, 356);
        side.setCompact(true);
        side.setPrefSize(250, 190);
        side.setMaxWidth(250);
        liftLbl.setStyle("-fx-font-weight: bold; -fx-font-size: 12px;");
        VBox right = new VBox(8, small("VEHICLE"), card, side, liftLbl);
        right.getStyleClass().add("vis-right");
        right.setPadding(new Insets(12));
        root.setRight(right);
        action.getStyleClass().add("vis-primary");
        action.setOnAction(e -> primary());
        action.setMinWidth(Region.USE_PREF_SIZE);
        HBox bar = new HBox(10, btn("Cancel job", "vis-ghost", core::cancel), key("Keys: G / A / R / N rate item · ↑/↓ previous / next item · F photo · I inspect item · Enter next step"), grow(), action);
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.getStyleClass().add("vis-bottom");
        root.setBottom(bar);
    }

    private void renderVehicle() {
        OilJob j = core.job.get();
        if (core.phase.get() == Phase.IDLE) { vehicle.setText(""); return; }
        vehicle.setText((j == null ? "NO WORK ORDER" : nz(core.plate)) + "  ·  " + core.make + " " + core.variant + "  ·  " + core.year);
    }

    private void renderNav() {
        nav.getChildren().clear();
        nav.getChildren().add(navBtn(Page.ORDERS, null, "Orders"));
        nav.getChildren().add(navBtn(Page.CHECKIN, null, "Check-in" + (core.checkinDone() ? "  ✔" : "")));
        Label h = small("INSPECTION");
        h.setPadding(new Insets(8, 6, 4, 6));
        nav.getChildren().add(h);
        for (Section s : Section.values()) nav.getChildren().add(navBtn(Page.SECTION, s, s.label));
        nav.getChildren().add(new Separator());
        nav.getChildren().add(navBtn(Page.SUMMARY, null, "Summary & approval"));
        nav.getChildren().add(navBtn(Page.PHOTOS, null, "Photos (" + core.items.stream().mapToInt(i -> i.photos.size()).sum() + ")"));
        nav.getChildren().add(navBtn(Page.LOG, null, "Log"));
        nav.getChildren().add(navBtn(Page.SETTINGS, null, "Settings"));
    }

    private Node navBtn(Page p, Section s, String text) {
        HBox row = new HBox(6);
        row.setAlignment(Pos.CENTER_LEFT);
        Label l = new Label(text + (s != null && s.lift ? "  ⇧" : ""));
        l.getStyleClass().add("vis-nav-text");
        row.getChildren().add(l);
        row.setSpacing(9);
        if (s != null && !core.items.isEmpty()) {
            row.getChildren().add(grow());
            long r = core.items(s).stream().filter(i -> i.status == Status.RED).count(), a = core.items(s).stream().filter(i -> i.status == Status.AMBER).count(),
                    o = core.items(s).stream().filter(i -> i.status == Status.OPEN).count();
            if (r > 0) row.getChildren().add(badge(String.valueOf(r), RED));
            if (a > 0) row.getChildren().add(badge(String.valueOf(a), AMBER));
            row.getChildren().add(o == 0 ? badge("✔", GREEN) : badge(String.valueOf(o), GREY));
        }
        Button b = new Button();
        b.setGraphic(row);
        b.getStyleClass().add("vis-nav-item");
        b.setMaxWidth(Double.MAX_VALUE);
        b.setFocusTraversable(false);
        boolean active = page == p && (s == null || core.section == s);
        if (active) b.getStyleClass().add("vis-nav-active");
        b.setOnAction(e -> {
            if (core.phase.get() == Phase.IDLE && p != Page.ORDERS && p != Page.LOG && p != Page.SETTINGS) { toast("Select a work order first"); return; }
            if (s != null) { if (core.phase.get() == Phase.INSPECT) core.choose(s); else core.section = s; }
            page = p;
            refresh();
        });
        return b;
    }

    private Label badge(String t, Color c) {
        Label l = new Label(t);
        l.setStyle("-fx-background-color: " + hex(c) + "; -fx-text-fill: white; -fx-font-size: 11px; -fx-font-weight: bold; -fx-padding: 1 6; -fx-background-radius: 9;");
        l.setMinWidth(Region.USE_PREF_SIZE);
        return l;
    }

    public String nextLabel() {
        return switch (core.phase.get()) {
            case IDLE -> "Select order";
            case CHECKIN -> !core.lampsChecked ? "Read cluster ▶" : !core.walkDone ? "Walk-around ▶" : "Start inspection ▶";
            case INSPECT -> core.openCount() == 0 ? "Finish inspection ▶" : core.items(core.section).stream().anyMatch(i -> i.status == Status.OPEN) ? "Inspect " + core.section.label + " ▶" : "Next section ▶";
            case DECISION -> "Confirm ▶";
            case RESULT -> core.findings().stream().anyMatch(i -> i.approval == Approval.NONE) ? "Customer decision needed" : !core.signed ? "Sign off ▶" : core.job.get() == null ? "Finish" : "Send to DMS ▶";
        };
    }

    public void primary() {
        switch (core.phase.get()) {
            case CHECKIN -> { if (!core.lampsChecked) core.readCluster(); else if (!core.walkDone) core.walkAround(); else { core.startInspection(); page = Page.SECTION; } }
            case INSPECT -> {
                page = Page.SECTION;
                if (core.openCount() == 0) core.finish();
                else if (core.items(core.section).stream().anyMatch(i -> i.status == Status.OPEN)) core.inspectSection();
                else for (Section s : Section.values()) if (core.items(s).stream().anyMatch(i -> i.status == Status.OPEN)) { core.choose(s); if (core.phase.get() == Phase.INSPECT) core.inspectSection(); break; }
            }
            case DECISION -> { if (core.decision.get() == Decision.LIFT_UP) { core.liftConfirmed(); } else core.takeMissingPhotos(); }
            case RESULT -> {
                page = Page.SUMMARY;
                if (core.findings().stream().anyMatch(i -> i.approval == Approval.NONE)) toast("Approve or decline every finding with the customer");
                else if (!core.signed) core.sign(true);
                else core.post(null);
            }
            default -> { }
        }
        refresh();
    }

    public boolean handleKey(KeyEvent e) {
        if (e.getTarget() instanceof TextInputControl) return false;
        Item it = core.current;
        if (core.phase.get() != Phase.INSPECT) { if (e.getCode() == javafx.scene.input.KeyCode.ENTER) { primary(); return true; } return false; }
        switch (e.getCode()) {
            case G -> { if (it != null) core.setStatus(it, Status.GREEN); }
            case A -> { if (it != null) core.setStatus(it, Status.AMBER); }
            case R -> { if (it != null) core.setStatus(it, Status.RED); }
            case N -> { if (it != null) core.setStatus(it, Status.NA); }
            case F -> { if (it != null) core.takePhoto(it); }
            case I -> { if (it != null) core.inspect(it); }
            case UP, DOWN -> {
                List<Item> l = core.items(core.section);
                int i = l.indexOf(it);
                core.choose(l.get(Math.max(0, Math.min(l.size() - 1, i + (e.getCode() == javafx.scene.input.KeyCode.UP ? -1 : 1)))));
            }
            case ENTER, F10 -> primary();
            default -> { return false; }
        }
        return true;
    }

    private void refresh() {
        live.clear();
        Phase ph = core.phase.get();
        if (ph != lastPhase) {
            switch (ph) {
                case IDLE -> { if (page != Page.LOG && page != Page.SETTINGS) page = Page.ORDERS; }
                case CHECKIN -> page = Page.CHECKIN;
                case INSPECT -> { if (lastPhase == Phase.CHECKIN) page = Page.SECTION; }
                case RESULT -> page = Page.SUMMARY;
                default -> { }
            }
        }
        if (ph == Phase.IDLE && page != Page.LOG && page != Page.SETTINGS) page = Page.ORDERS;
        lastPhase = ph;
        Node n = switch (page) {
            case ORDERS -> box(orders());
            case CHECKIN -> scroll(checkin());
            case SECTION -> scroll(sectionPage());
            case SUMMARY -> scroll(summary());
            case PHOTOS -> scroll(box(photos()));
            case LOG -> box(new VBox(10, h("Log"), logList(640)));
            case SETTINGS -> scroll(box(settings()));
        };
        if (core.decision.get() != Decision.NONE) n = new VBox(12, decisionPanel(), n);
        content.getChildren().setAll(n);
        renderNav();
        action.setText(nextLabel());
        action.setDisable(ph == Phase.IDLE || !core.task.isEmpty());
        drawCard();
    }

    // ------------------------------------------------------------------ vehicle card

    private final com.workshopnet.wn.CarPanel side = new com.workshopnet.wn.CarPanel(250, 170);
    private final Label liftLbl = new Label();
    private String sideState = "";

    /** Compact vehicle photo in the side bar: lift position and all urgent findings. */
    private void drawSide() {
        StringBuilder st = new StringBuilder(core.make + core.variant + core.liftUp);
        for (Item it : core.items) if (it.status == Status.RED) st.append(it.id);
        if (st.toString().equals(sideState)) return;
        sideState = st.toString();
        side.vehicle(core.make, core.variant + "|" + core.year, core.vBody, core.vWheelbase, core.vColor, 1);
        side.clearMarkers();
        for (Item it : core.items) if (it.status == Status.RED) side.marker("I" + it.id, anchor(it), RED, it.name, true);
        side.setLift(core.liftUp);
        liftLbl.setText(core.liftUp ? "LIFT RAISED · locks engaged" : "Vehicle on the ground");
        liftLbl.setTextFill(core.liftUp ? AMBER : Color.web("#5a6075"));
    }

    private void drawCard() {
        drawSide();
        if (card == null) return;
        GraphicsContext g = card.getGraphicsContext2D();
        double w = card.getWidth(), h = card.getHeight();
        g.clearRect(0, 0, w, h);
        g.setFill(Color.WHITE);
        g.fillRoundRect(0, 0, w, h, 16, 16);
        // progress ring
        int total = Math.max(1, core.items.size());
        long done = core.items.stream().filter(i -> i.status != Status.OPEN).count();
        double cx = w / 2, cy = 90, r = 62;
        g.setStroke(Color.web("#e9ecef"));
        g.setLineWidth(14);
        g.strokeOval(cx - r, cy - r, 2 * r, 2 * r);
        double a0 = 90;
        for (Status s : new Status[]{Status.RED, Status.AMBER, Status.GREEN, Status.NA}) {
            double ext = 360.0 * core.count(s) / total;
            g.setStroke(color(s));
            if (ext > 0) g.strokeArc(cx - r, cy - r, 2 * r, 2 * r, a0, -ext, javafx.scene.shape.ArcType.OPEN);
            a0 -= ext;
        }
        g.setFill(INK);
        g.setTextAlign(TextAlignment.CENTER);
        g.setFont(Font.font("Arial", FontWeight.BOLD, 26));
        g.fillText(core.items.isEmpty() ? "—" : done + "/" + total, cx, cy + 6);
        g.setFont(Font.font("Arial", 11));
        g.setFill(Color.web("#868e96"));
        g.fillText("items rated", cx, cy + 24);
        // counters
        double ty = 180;
        Status[] st = {Status.RED, Status.AMBER, Status.GREEN};
        String[] lb = {"urgent", "soon", "OK"};
        for (int i = 0; i < 3; i++) {
            double x = 12 + i * ((w - 24) / 3);
            g.setFill(color(st[i]));
            g.fillRoundRect(x + 3, ty, (w - 24) / 3 - 6, 58, 10, 10);
            g.setFill(Color.WHITE);
            g.setFont(Font.font("Arial", FontWeight.BOLD, 24));
            g.fillText(String.valueOf(core.count(st[i])), x + (w - 24) / 6, ty + 32);
            g.setFont(Font.font("Arial", 11));
            g.fillText(lb[i], x + (w - 24) / 6, ty + 50);
        }
        // estimate
        g.setFill(INK);
        g.setFont(Font.font("Arial", FontWeight.BOLD, 13));
        g.fillText("Recommended work", cx, 284);
        g.setFont(Font.font("Arial", FontWeight.BOLD, 22));
        g.fillText(String.format(Locale.US, "%.0f €", core.estimate()), cx, 310);
        g.setFont(Font.font("Arial", 11));
        g.setFill(Color.web("#868e96"));
        g.fillText("approved " + String.format(Locale.US, "%.0f €", core.approvedTotal()) + " · photos " + core.photoNo, cx, 330);
        if (!core.task.isEmpty()) {
            g.setFill(BLUE);
            g.fillRoundRect(12, 344, (w - 24) * Math.min(1, core.taskT / core.taskDur), 6, 3, 3);
        }
    }

    // ------------------------------------------------------------------ pages

    private Node orders() {
        TableView<OilJob> t = new TableView<>(core.jobs);
        t.getStyleClass().add("vis-table");
        JobSelection.keep(t.getSelectionModel(), core.jobs);
        t.getColumns().add(col("Order", OilJob::orderNo, 95));
        t.getColumns().add(col("Job", j -> j.description() == null || j.description().isBlank() ? "Visual Inspection" : j.description(), 130));
        t.getColumns().add(col("Licence plate", OilJob::plate, 100));
        t.getColumns().add(col("Vehicle", OilJob::model, 160));
        t.getColumns().add(col("Customer", OilJob::owner, 150));
        t.getColumns().add(col("Advisor", OilJob::advisor, 70));
        t.getColumns().add(col("Date", OilJob::date, 90));
        t.getColumns().add(col("Status", j -> switch (j.state()) {
            case NEW -> "waiting"; case MINE -> "on this station"; case TAKEN -> "on " + nz(j.takenBy()); case DONE -> "done (" + nz(j.takenBy()) + ")";
        }, 120));
        t.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        t.setPlaceholder(new Label("No inspection jobs in the work orders"));
        VBox.setVgrow(t, Priority.ALWAYS);
        Button go = btn("Start inspection ▶", "vis-primary", () -> {
            OilJob j = t.getSelectionModel().getSelectedItem();
            if (j == null) { toast("Select a work order"); return; }
            core.select(j);
        });
        t.setRowFactory(tv -> {
            TableRow<OilJob> row = new TableRow<>();
            row.setOnMouseClicked(e -> { if (e.getClickCount() == 2 && !row.isEmpty()) go.fire(); });
            return row;
        });
        HBox bar = new HBox(10, h("Work orders · Visual Inspection (AWNTXVI000)"), grow(), btn("Refresh", "vis-ghost", core::refreshNow), btn("Without order", "vis-ghost", core::manual), go);
        bar.setAlignment(Pos.CENTER_LEFT);
        return new VBox(12, bar, t);
    }

    private Node checkin() {
        GridPane g = grid();
        int r = 0;
        g.addRow(r++, key("Vehicle"), td(core.make + " " + core.variant + " · " + core.year));
        g.addRow(r++, key("VIN"), td(core.vin));
        g.addRow(r++, key("Customer / advisor"), td(nz(core.owner) + " · " + nz(core.advisor)));
        g.addRow(r++, key("Customer concern"), wrap(core.concern));
        Spinner<Integer> km = new Spinner<>(0, 999999, core.mileageEntered, 100);
        km.setEditable(true);
        km.setPrefWidth(120);
        km.valueProperty().addListener((o, a, b) -> core.enterMileage(b));
        g.addRow(r++, key("Mileage"), new HBox(8, km, key("km")));
        Slider fuel = new Slider(0, 8, Math.max(0, core.fuel));
        fuel.setMajorTickUnit(1);
        fuel.setSnapToTicks(true);
        fuel.setShowTickMarks(true);
        fuel.setPrefWidth(200);
        fuel.setOnMouseReleased(e -> core.setFuel((int) Math.round(fuel.getValue())));
        g.addRow(r++, key("Fuel level"), new HBox(8, fuel, td(core.fuel < 0 ? "—" : core.fuel + "/8")));
        g.addRow(r++, key("Warning lamps"), core.lampsChecked ? (core.lampsFound.isBlank() ? okL("none after engine start") : badL(core.lampsFound)) : key("not checked"));
        VBox left = box(new VBox(12, h("Check-in"), g, new HBox(10, btn("Read cluster (ignition on)", "vis-ghost", core::readCluster), btn("Walk-around", "vis-ghost", core::walkAround))));
        left.setPrefWidth(470);
        Node c = pinPanel();
        ToggleGroup tg = new ToggleGroup();
        HBox types = new HBox(8, key("Mark:"));
        for (String tp : new String[]{"Scratch", "Dent", "Stone chip", "Scuff"}) {
            ToggleButton b = new ToggleButton(tp);
            b.setToggleGroup(tg);
            b.setSelected(tp.equals(pinType));
            b.setOnAction(e -> pinType = tp);
            b.getStyleClass().add("vis-toggle");
            types.getChildren().add(b);
        }
        types.setAlignment(Pos.CENTER_LEFT);
        VBox list = new VBox(3);
        int i = 1;
        for (Pin p : core.pins) list.getChildren().add(td((i++) + "  " + p.type() + " · " + zone(p)));
        VBox right = box(new VBox(10, h("Damage walk-around (existing damage)"), types, c, key("Click to add a mark, click a mark to remove it"), list));
        HBox.setHgrow(right, Priority.ALWAYS);
        return new HBox(14, left, right);
    }

    private static String zone(Pin p) {
        String fb = p.x() < 0.33 ? "front" : p.x() < 0.66 ? "middle" : "rear";
        String side = p.y() < 0.35 ? "left side" : p.y() > 0.65 ? "right side" : "top";
        return fb + " " + side;
    }

    private final com.workshopnet.wn.CarPanel pins = new com.workshopnet.wn.CarPanel(520, 330);

    /** Existing damage on the vehicle photo: click the body to add a pin, click a pin to remove it. */
    private Node pinPanel() {
        pins.vehicle(core.make, core.variant + "|" + core.year, core.vBody, core.vWheelbase, core.vColor, 1);
        pins.clearMarkers();
        int i = 1;
        java.util.List<Pin> list = new java.util.ArrayList<>(core.pins);
        for (Pin pin : list)
            pins.marker("D" + i, String.format(Locale.US, "PIN:%.3f,%.3f", pin.x(), pin.y()), pinColor(pin.type()), (i++) + " " + pin.type(), false);
        pins.setOnPhotoClick((u, v) -> core.addPin(u, v, pinType));
        pins.setOnMarkerClick(id -> { int k = Integer.parseInt(id.substring(1)) - 1; if (k >= 0 && k < list.size()) core.removePin(list.get(k)); });
        pins.legend("Scratch", RED, "Dent", Color.web("#7048e8"), "Stone chip", Color.web("#1c7ed6"), "Scuff", Color.web("#f08c00"));
        return pins;
    }

    private static Color pinColor(String t) { return switch (t) { case "Dent" -> Color.web("#7048e8"); case "Stone chip" -> Color.web("#1c7ed6"); case "Scuff" -> Color.web("#f08c00"); default -> RED; }; }

    private void drawDamage(Canvas c) {
        GraphicsContext g = c.getGraphicsContext2D();
        double W = c.getWidth(), H = c.getHeight();
        g.setFill(Color.web("#f8f9fa"));
        g.fillRect(0, 0, W, H);
        g.setFill(Color.web("#dee2e6"));
        g.fillRoundRect(W * 0.08, H * 0.14, W * 0.84, H * 0.72, 90, 90);
        g.setFill(Color.web("#c5ccd3"));
        g.fillRoundRect(W * 0.32, H * 0.24, W * 0.36, H * 0.52, 30, 30);
        g.setFill(Color.web("#495057"));
        for (double[] wpos : new double[][]{{0.2, 0.08}, {0.2, 0.86}, {0.75, 0.08}, {0.75, 0.86}}) g.fillRoundRect(wpos[0] * W, wpos[1] * H, 60, 20, 8, 8);
        g.setFill(Color.web("#868e96"));
        g.setFont(Font.font("Arial", 11));
        g.setTextAlign(TextAlignment.CENTER);
        g.fillText("◀ FRONT", W * 0.1, H * 0.5);
        g.fillText("REAR ▶", W * 0.9, H * 0.5);
        g.fillText("left side", W * 0.5, 12);
        g.fillText("right side", W * 0.5, H - 4);
        int i = 1;
        for (Pin p : core.pins) {
            double x = p.x() * W, y = p.y() * H;
            g.setFill(switch (p.type()) { case "Dent" -> Color.web("#7048e8"); case "Stone chip" -> Color.web("#1c7ed6"); case "Scuff" -> Color.web("#f08c00"); default -> RED; });
            g.fillOval(x - 9, y - 9, 18, 18);
            g.setFill(Color.WHITE);
            g.setFont(Font.font("Arial", FontWeight.BOLD, 10));
            g.fillText(String.valueOf(i++), x, y + 4);
        }
    }

    private Node sectionPage() {
        Section s = core.section;
        VBox list = new VBox(6);
        HBox head = new HBox(10, h(s.label), grow(), btn("Inspect section", "vis-primary", core::inspectSection), btn("Inspect all", "vis-ghost", core::inspectAll));
        if (s.lift) head.getChildren().add(core.liftUp ? btn("Lower vehicle", "vis-ghost", core::lower) : btn("Raise vehicle", "vis-ghost", () -> core.choose(s)));
        head.setAlignment(Pos.CENTER_LEFT);
        list.getChildren().add(head);
        for (Item it : core.items(s)) list.getChildren().add(itemRow(it));
        VBox l = box(list);
        l.setPrefWidth(570);
        l.setMinWidth(570);
        Node d = core.current != null && core.current.section == s ? box(detail(core.current)) : box(key("Select an item"));
        VBox rightCol = new VBox(14, d, box(new VBox(8, h("Vehicle · findings"), car3d(s))));
        HBox.setHgrow(rightCol, Priority.ALWAYS);
        return new HBox(14, l, rightCol);
    }

    private final com.workshopnet.wn.CarPanel car3d = new com.workshopnet.wn.CarPanel(420, 340);

    static String anchor(Item it) {
        return switch (it.id) {
            case "HEAD", "IND", "FOG" -> "HEADLIGHTS";
            case "BRL", "PLATE" -> "TAILLIGHTS";
            case "HORN", "OIL", "COOL", "COOLF", "WASHF", "AUXB", "HOSE", "LEAKT" -> "ENGINE";
            case "BFL", "BFW", "BATT" -> "BATTERY";
            case "WIPER", "WASH", "SCREEN" -> "WINDSCREEN";
            case "MIRROR" -> "MIRROR_L";
            case "TFL", "DOT", "TYRED" -> "WHEEL_FL";
            case "TFR" -> "WHEEL_FR";
            case "TRR" -> "WHEEL_RR";
            case "TRL" -> "WHEEL_RL";
            case "SPARE" -> "SPARE";
            case "PADF", "DISCF" -> "BRAKE_FL";
            case "PADR", "DISCR" -> "BRAKE_RL";
            case "BHOSE" -> "BRAKE_FR";
            case "TIE", "ARMS", "CV" -> "UNDER_FRONT";
            case "SHOCK", "SPRING" -> "UNDER_REAR";
            case "EXH" -> "EXHAUST";
            case "CORR" -> "UNDER_MID";
            case "FUEL" -> "FUEL";
            case "LEAKB" -> "GEARBOX";
            default -> it.section == Section.INTERIOR ? "INTERIOR" : "ROOF";
        };
    }

    /** Vehicle photo: findings (amber / red), the selected item, existing damage pins and the lift. */
    private Node car3d(Section focus) {
        car3d.vehicle(core.make, core.variant + "|" + core.year, core.vBody, core.vWheelbase, core.vColor, 1);
        car3d.clearMarkers();
        for (Item it : core.items) {
            boolean sel = it == core.current;
            if (!sel && it.status != Status.RED && it.status != Status.AMBER) continue;
            String txt = it.name + (Double.isNaN(it.value) ? "" : " · " + InspectionCore.fmt(it));
            car3d.marker("I" + it.id, anchor(it), sel && it.status == Status.OPEN ? Color.web("#f2df2a") : color(it.status), txt, it.status == Status.RED || sel);
        }
        int i = 1;
        for (Pin pin : core.pins) car3d.marker("D" + i, String.format(java.util.Locale.US, "PIN:%.3f,%.3f", pin.x(), pin.y()), Color.web("#7048e8"), (i++) + " " + pin.type(), false);
        car3d.setLift(core.liftUp);
        car3d.legend("urgent", RED, "soon", AMBER, "selected", Color.web("#f2df2a"), "existing damage", Color.web("#7048e8"));
        return car3d;
    }

    private Node itemRow(Item it) {
        Region dot = new Region();
        dot.setMinSize(14, 14);
        dot.setMaxSize(14, 14);
        dot.setBackground(new Background(new BackgroundFill(color(it.status), new CornerRadii(7), null)));
        Label name = new Label(it.name);
        name.getStyleClass().add("vis-item-name");
        name.setMinWidth(200);
        name.setMaxWidth(200);
        Label val = new Label(it.measured() ? (Double.isNaN(it.value) ? "— " + it.unit : InspectionCore.fmt(it)) : "");
        val.getStyleClass().add("vis-value");
        val.setMinWidth(74);
        val.setPrefWidth(74);
        HBox rate = new HBox(4);
        for (Status st : new Status[]{Status.GREEN, Status.AMBER, Status.RED, Status.NA}) {
            Button b = new Button(st == Status.GREEN ? "OK" : st == Status.AMBER ? "Soon" : st == Status.RED ? "Urgent" : "n/a");
            b.getStyleClass().add("vis-rate");
            b.setMinWidth(Region.USE_PREF_SIZE);
            if (it.status == st) b.setStyle("-fx-background-color: " + hex(color(st)) + "; -fx-text-fill: white;");
            b.setFocusTraversable(false);
            b.setOnAction(e -> { core.choose(it); core.setStatus(it, st); });
            rate.getChildren().add(b);
        }
        Label ph = new Label(it.photos.isEmpty() ? "" : "📷 " + it.photos.size());
        ph.getStyleClass().add("vis-muted");
        ph.setMinWidth(36);
        HBox row = new HBox(10, dot, name, val, rate, ph);
        row.setAlignment(Pos.CENTER_LEFT);
        row.getStyleClass().add("vis-row");
        if (it == core.current) row.getStyleClass().add("vis-row-active");
        row.setOnMouseClicked(e -> core.choose(it));
        VBox v = new VBox(2, row);
        if (!it.note.isBlank()) { Label n = key("    " + it.note); n.setPadding(new Insets(0, 0, 0, 24)); v.getChildren().add(n); }
        return v;
    }

    private Node detail(Item it) {
        Label info = key(it.section.label + " · recommended work if needed: " + it.work + " · approx. " + String.format(Locale.US, "%.0f €", it.price));
        info.setWrapText(true);
        info.setMaxWidth(300);
        VBox v = new VBox(10, h(it.name), info);
        Label st = new Label(it.status.label);
        st.setStyle("-fx-background-color: " + hex(color(it.status)) + "; -fx-text-fill: white; -fx-padding: 4 12; -fx-background-radius: 12; -fx-font-weight: bold;");
        v.getChildren().add(st);
        if (it.measured()) {
            GridPane g = grid();
            Spinner<Double> sp = new Spinner<>(-60.0, 200.0, Double.isNaN(it.value) ? 0 : it.value, it.unit.equals("mm") ? 0.1 : 1);
            sp.setEditable(true);
            sp.setPrefWidth(110);
            sp.valueProperty().addListener((o, a, b) -> core.setValue(it, b));
            g.addRow(0, key("Measured"), new HBox(8, sp, key(it.unit)));
            if (it.kind == Kind.LOW_BAD) {
                g.addRow(1, key("Green"), td("≥ " + InspectionCore.fmtN(it.amber) + " " + it.unit));
                g.addRow(2, key("Amber"), td(InspectionCore.fmtN(it.red) + " … " + InspectionCore.fmtN(it.amber) + " " + it.unit));
                g.addRow(3, key("Red"), td("< " + InspectionCore.fmtN(it.red) + " " + it.unit + (it.id.startsWith("T") && !it.id.equals("TYRED") ? " (legal minimum)" : "")));
            } else {
                g.addRow(1, key("Green"), td("< " + InspectionCore.fmtN(it.amber) + " " + it.unit));
                g.addRow(2, key("Amber"), td(InspectionCore.fmtN(it.amber) + " … " + InspectionCore.fmtN(it.red) + " " + it.unit));
                g.addRow(3, key("Red"), td("≥ " + InspectionCore.fmtN(it.red) + " " + it.unit));
            }
            Canvas gauge = new Canvas(360, 46);
            drawScale(gauge, it);
            v.getChildren().addAll(g, gauge);
        }
        TextArea note = new TextArea(it.note);
        note.setPrefRowCount(2);
        note.setWrapText(true);
        note.setPromptText("Note for the customer report");
        note.textProperty().addListener((o, a, b) -> core.setNote(it, b));
        v.getChildren().addAll(section("Note"), note, new HBox(10, btn("Inspect (I)", "vis-ghost", () -> core.inspect(it)), btn("📷 Take photo (F)", "vis-ghost", () -> core.takePhoto(it))));
        if (!it.photos.isEmpty()) {
            FlowPane fp = new FlowPane(8, 8);
            for (Photo p : it.photos) fp.getChildren().add(photo(it, p, 150, 100));
            v.getChildren().addAll(section("Photos"), fp);
        }
        return v;
    }

    private void drawScale(Canvas c, Item it) {
        GraphicsContext g = c.getGraphicsContext2D();
        double W = c.getWidth();
        double lo, hi;
        if (it.kind == Kind.LOW_BAD) { lo = 0; hi = it.unit.equals("%") ? 100 : it.amber * 3; } else if (it.unit.equals("°C")) { lo = -45; hi = 0; } else { lo = 0; hi = it.red * 1.6; }
        double xr = (it.red - lo) / (hi - lo) * W, xa = (it.amber - lo) / (hi - lo) * W;
        g.setFill(it.kind == Kind.LOW_BAD ? RED : GREEN);
        g.fillRect(0, 10, Math.min(xr, xa), 14);
        g.setFill(AMBER);
        g.fillRect(Math.min(xr, xa), 10, Math.abs(xa - xr), 14);
        g.setFill(it.kind == Kind.LOW_BAD ? GREEN : RED);
        g.fillRect(Math.max(xr, xa), 10, W - Math.max(xr, xa), 14);
        if (!Double.isNaN(it.value)) {
            double x = Math.max(0, Math.min(W, (it.value - lo) / (hi - lo) * W));
            g.setFill(INK);
            g.fillPolygon(new double[]{x - 6, x + 6, x}, new double[]{2, 2, 12}, 3);
            g.setFont(Font.font("Arial", FontWeight.BOLD, 11));
            g.setTextAlign(TextAlignment.CENTER);
            g.fillText(InspectionCore.fmtN(it.value), x, 40);
        }
    }

    /** Synthetic workshop photo (illustration + overlay) for an item. */
    private Node photo(Item it, Photo p, double w, double h) {
        Canvas c = new Canvas(w, h);
        GraphicsContext g = c.getGraphicsContext2D();
        g.setFill(new LinearGradient(0, 0, 1, 1, true, CycleMethod.NO_CYCLE, new Stop(0, Color.web("#343a40")), new Stop(1, Color.web("#868e96"))));
        g.fillRect(0, 0, w, h);
        g.setStroke(Color.web("#dee2e6"));
        g.setLineWidth(3);
        double cx = w / 2, cy = h / 2 - 6;
        switch (it.section) {
            case TYRES -> { g.strokeOval(cx - 30, cy - 30, 60, 60); g.strokeOval(cx - 14, cy - 14, 28, 28); for (int i = 0; i < 6; i++) { double a = i * Math.PI / 3; g.strokeLine(cx + Math.cos(a) * 18, cy + Math.sin(a) * 18, cx + Math.cos(a) * 30, cy + Math.sin(a) * 30); } }
            case BRAKES -> { g.strokeOval(cx - 30, cy - 30, 60, 60); g.setFill(Color.web("#e03131")); g.fillRoundRect(cx + 14, cy - 22, 18, 44, 6, 6); }
            case ENGINE -> { g.strokeRect(cx - 34, cy - 20, 68, 40); g.strokeLine(cx - 20, cy - 20, cx - 20, cy - 32); g.strokeLine(cx + 20, cy - 20, cx + 20, cy - 32); }
            case UNDER -> { g.strokeLine(cx - 50, cy, cx + 50, cy); g.strokeOval(cx - 40, cy - 10, 20, 20); g.strokeOval(cx + 20, cy - 10, 20, 20); g.strokeLine(cx - 20, cy, cx - 5, cy - 18); }
            case INTERIOR -> { g.strokeArc(cx - 30, cy - 30, 60, 60, 0, 180, javafx.scene.shape.ArcType.OPEN); g.strokeLine(cx, cy, cx + 18, cy - 20); }
            default -> { g.strokeRoundRect(cx - 40, cy - 16, 80, 32, 16, 16); g.strokeOval(cx - 30, cy + 8, 16, 16); g.strokeOval(cx + 14, cy + 8, 16, 16); }
        }
        g.setFill(Color.color(0, 0, 0, 0.55));
        g.fillRect(0, h - 26, w, 26);
        g.setFill(Color.WHITE);
        g.setFont(Font.font("Arial", FontWeight.BOLD, 10));
        g.setTextAlign(TextAlignment.LEFT);
        String n = it.name.length() > 24 ? it.name.substring(0, 24) : it.name;
        g.fillText(n, 6, h - 14);
        g.setFont(Font.font("Arial", 9));
        g.fillText("#" + p.no() + " · " + p.time(), 6, h - 3);
        g.setStroke(color(it.status));
        g.setLineWidth(5);
        g.strokeRect(2.5, 2.5, w - 5, h - 5);
        return c;
    }

    private Node summary() {
        VBox v = new VBox(12);
        HBox tiles = new HBox(12, tile("Urgent", core.count(Status.RED), RED), tile("Soon", core.count(Status.AMBER), AMBER), tile("OK", core.count(Status.GREEN), GREEN),
                tile("n/a", core.count(Status.NA), NA), tile("Open", core.openCount(), GREY));
        v.getChildren().add(tiles);
        v.getChildren().add(box(new VBox(8, h("Vehicle · all findings and existing damage"), car3d(null))));
        GridPane g = grid();
        g.addRow(0, th(""), th("Finding"), th("Note"), th("Recommended work"), th("Price"), th("Photos"), th("Customer"));
        int r = 1;
        boolean res = core.phase.get() == Phase.RESULT;
        for (Item it : core.findings()) {
            Region dot = new Region();
            dot.setMinSize(12, 12);
            dot.setBackground(new Background(new BackgroundFill(color(it.status), new CornerRadii(6), null)));
            HBox ap = new HBox(4);
            for (Approval a : new Approval[]{Approval.APPROVED, Approval.DECLINED}) {
                Button b = new Button(a == Approval.APPROVED ? "Approve" : "Decline");
                b.getStyleClass().add("vis-rate");
                if (it.approval == a) b.setStyle("-fx-background-color: " + (a == Approval.APPROVED ? "#2f9e44" : "#868e96") + "; -fx-text-fill: white;");
                b.setDisable(!res);
                b.setFocusTraversable(false);
                b.setOnAction(e -> core.approve(it, a));
                ap.getChildren().add(b);
            }
            Label note = key(it.note.isBlank() ? (it.measured() ? InspectionCore.fmt(it) : "") : it.note + (it.measured() ? " · " + InspectionCore.fmt(it) : ""));
            note.setMaxWidth(260);
            note.setWrapText(true);
            g.addRow(r++, dot, td(it.name), note, td(it.work), td(String.format(Locale.US, "%.0f €", it.price)), td(String.valueOf(it.photos.size())), ap);
        }
        if (core.findings().isEmpty()) g.addRow(1, okL("No findings"));
        HBox totals = new HBox(20, value("Estimate " + String.format(Locale.US, "%.0f €", core.estimate())), value("Approved " + String.format(Locale.US, "%.0f €", core.approvedTotal())), grow(),
                btn("Approve urgent, decline soon", "vis-ghost", () -> core.approveAll(true)), btn("Approve all", "vis-ghost", () -> core.approveAll(false)));
        totals.setAlignment(Pos.CENTER_LEFT);
        v.getChildren().add(box(new VBox(10, h("Findings & customer decision"), g, totals)));
        Canvas sig = new Canvas(360, 90);
        drawSignature(sig);
        CheckBox sign = new CheckBox("I confirm the inspection results — " + core.technician.get().name());
        sign.setSelected(core.signed);
        sign.setDisable(!res);
        sign.selectedProperty().addListener((o, a, b) -> core.sign(b));
        boolean ok = core.passed();
        Label verdict = new Label(core.phase.get() != Phase.RESULT ? "Inspection in progress" : ok ? "✔  No urgent findings" : "✘  Urgent findings — vehicle not roadworthy without repair");
        verdict.getStyleClass().addAll("vis-verdict", core.phase.get() != Phase.RESULT ? "vis-verdict-open" : ok ? "vis-verdict-ok" : "vis-verdict-bad");
        verdict.setMaxWidth(Double.MAX_VALUE);
        HBox send = new HBox(10, btn(core.job.get() == null ? "Finish (no work order)" : "Send report to DMS", "vis-primary", () -> core.post(null)), btn("Print customer report", "vis-ghost", () -> toast("Customer report printed (" + core.photoNo + " photos)")),
                btn("Discard", "vis-ghost", core::cancel));
        if (!res) send.getChildren().setAll(btn("Finish inspection", "vis-primary", core::finish));
        v.getChildren().add(box(new VBox(10, verdict, wrap(core.diagnosis()), new HBox(20, new VBox(8, h("Technician sign-off"), sign, sig), grow()), send)));
        return v;
    }

    private void drawSignature(Canvas c) {
        GraphicsContext g = c.getGraphicsContext2D();
        g.setFill(Color.web("#f8f9fa"));
        g.fillRect(0, 0, c.getWidth(), c.getHeight());
        g.setStroke(Color.web("#adb5bd"));
        g.strokeLine(10, c.getHeight() - 20, c.getWidth() - 10, c.getHeight() - 20);
        if (!core.signed) return;
        g.setStroke(Color.web("#1c3d8f"));
        g.setLineWidth(2);
        g.beginPath();
        g.moveTo(20, 55);
        for (int i = 0; i < 60; i++) { double x = 20 + i * 4.5; g.lineTo(x, 50 - Math.sin(i * 0.7) * 14 - Math.cos(i * 0.31) * 6); }
        g.stroke();
        g.setFill(Color.web("#868e96"));
        g.setFont(Font.font("Arial", 10));
        g.fillText(core.technician.get().name() + " · " + LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm")), 12, c.getHeight() - 6);
    }

    private Node tile(String t, long n, Color c) {
        Label a = new Label(String.valueOf(n));
        a.setStyle("-fx-font-size: 30px; -fx-font-weight: bold; -fx-text-fill: white;");
        Label b = new Label(t);
        b.setStyle("-fx-text-fill: white; -fx-font-weight: bold;");
        VBox v = new VBox(2, a, b);
        v.setAlignment(Pos.CENTER);
        v.setPrefSize(130, 80);
        v.setStyle("-fx-background-color: " + hex(c) + "; -fx-background-radius: 10;");
        return v;
    }

    private Node photos() {
        FlowPane fp = new FlowPane(12, 12);
        for (Item it : core.items) for (Photo p : it.photos) fp.getChildren().add(new VBox(4, photo(it, p, 200, 134), key(it.status.label + (it.note.isBlank() ? "" : " · " + (it.note.length() > 30 ? it.note.substring(0, 30) + "…" : it.note)))));
        if (fp.getChildren().isEmpty()) fp.getChildren().add(key("No photos yet"));
        return new VBox(12, h("Photos"), fp);
    }

    private Node settings() {
        GridPane g = grid();
        int r = 0;
        g.addRow(r++, key("Station"), td(core.sync.dLoc() + " · " + core.model + " · lift bay"));
        g.addRow(r++, key("Checklist"), td("Workshop-Net multi-point inspection · " + core.items.size() + " items · 6 sections"));
        g.addRow(r++, key("Rating"), td("green = OK · amber = attention soon · red = urgent / safety relevant"));
        g.addRow(r++, key("Thresholds"), td("tread red < 1.6 mm, amber < 3 mm · pads red < 3 mm, amber < 5 mm · brake fluid water red ≥ 3 %"));
        g.addRow(r++, key("Inspections on this station"), td(String.valueOf(core.inspections)));
        CheckBox ap = new CheckBox("Photo automatically for every amber / red finding");
        ap.setSelected(core.autoPhoto);
        ap.selectedProperty().addListener((o, a, b) -> core.autoPhoto = b);
        g.addRow(r++, key("Photos"), ap);
        Slider s = new Slider(0.5, 6, core.speed.get());
        s.setPrefWidth(200);
        s.setOnMouseReleased(e -> core.speed.set(Math.round(s.getValue() * 2) / 2.0));
        g.addRow(r, key("Simulation speed"), s);
        return new VBox(12, h("Settings"), g);
    }

    private Node decisionPanel() {
        VBox v = new VBox(8);
        v.getStyleClass().add("vis-alert");
        switch (core.decision.get()) {
            case LIFT_UP -> v.getChildren().addAll(h("⇧ Raise the vehicle"), wrap(core.prompt.get()), btn("Lift pads placed — raise and lock", "vis-primary", core::liftConfirmed));
            case PHOTO_MISSING -> {
                v.getChildren().addAll(h("📷 Photo evidence missing"), wrap(core.prompt.get()));
                for (Item it : core.missingPhotos()) v.getChildren().add(td("• " + it.name + " (" + it.status.label + ")"));
                v.getChildren().add(new HBox(10, btn("Take the missing photos", "vis-primary", core::takeMissingPhotos), btn("Finish without photos", "vis-ghost", core::finishWithoutPhotos)));
            }
            default -> { }
        }
        return v;
    }

    // ------------------------------------------------------------------ helpers

    static String hex(Color c) { return String.format("#%02x%02x%02x", (int) (c.getRed() * 255), (int) (c.getGreen() * 255), (int) (c.getBlue() * 255)); }

    private ListView<String> logList(double h) { ListView<String> lv = new ListView<>(core.log); lv.getStyleClass().add("vis-log"); lv.setPrefHeight(h); return lv; }

    private VBox box(Node n) { VBox v = new VBox(n); v.getStyleClass().add("vis-card"); VBox.setVgrow(n, Priority.ALWAYS); return v; }

    private <T> javafx.util.StringConverter<T> conv(Function<T, String> f) {
        return new javafx.util.StringConverter<>() {
            public String toString(T t) { return t == null ? "" : f.apply(t); }
            public T fromString(String s) { return null; }
        };
    }

    private Label wrap(String s) { Label l = td(s); l.setWrapText(true); l.setMaxWidth(760); return l; }

    private GridPane grid() { GridPane g = new GridPane(); g.setHgap(14); g.setVgap(7); return g; }

    private Region grow() { Region r = new Region(); HBox.setHgrow(r, Priority.ALWAYS); return r; }

    private ScrollPane scroll(Node n) { ScrollPane sc = new ScrollPane(n); sc.setFitToWidth(true); sc.getStyleClass().add("vis-scroll"); return sc; }

    private Label h(String s) { return lbl(s, "vis-h"); }

    private Label section(String s) { return lbl(s, "vis-section"); }

    private Label th(String s) { return lbl(s, "vis-th"); }

    private Label td(String s) { return lbl(s, "vis-td"); }

    private Label key(String s) { return lbl(s, "vis-muted"); }

    private Label small(String s) { return lbl(s, "vis-small"); }

    private Label value(String s) { return lbl(s, "vis-value"); }

    private Label okL(String s) { return lbl(s, "vis-ok"); }

    private Label badL(String s) { return lbl(s, "vis-bad"); }

    private Label lbl(String s, String c) { Label l = new Label(s); l.getStyleClass().add(c); return l; }

    private Button btn(String t, String cls, Runnable r) {
        Button b = new Button(t);
        b.getStyleClass().add(cls);
        b.setOnAction(e -> r.run());
        b.setMinWidth(Region.USE_PREF_SIZE);
        b.setFocusTraversable(false);
        return b;
    }

    private void toast(String m) {
        Label l = new Label(m);
        l.getStyleClass().add("vis-toast");
        l.setWrapText(true);
        l.setMaxWidth(440);
        toasts.getChildren().add(0, l);
        new Timeline(new KeyFrame(Duration.seconds(5), e -> toasts.getChildren().remove(l))).play();
    }

    private static TableColumn<OilJob, String> col(String n, Function<OilJob, String> f, double w) {
        TableColumn<OilJob, String> c = new TableColumn<>(n);
        c.setCellValueFactory(d -> new SimpleStringProperty(nz(f.apply(d.getValue()))));
        c.setPrefWidth(w);
        return c;
    }

    private static String nz(String s) { return s == null || s.isBlank() ? "—" : s; }
}
