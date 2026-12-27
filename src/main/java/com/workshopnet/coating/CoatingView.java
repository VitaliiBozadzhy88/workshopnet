package com.workshopnet.coating;

import com.workshopnet.coating.CoatingCore.*;
import com.workshopnet.oil.JobSelection;
import com.workshopnet.oil.OilJob;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.css.PseudoClass;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.geometry.VPos;
import javafx.scene.Node;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.control.*;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.scene.text.TextAlignment;
import javafx.util.Duration;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * Generic Workshop-Net Coating Gauge — paint thickness survey workstation.
 * Layout: header, prompt, step navigation (Orders, Vehicle, Calibration, Measurement, Body map, Log, Gauge),
 * the gauge on the right (display µm, substrate Fe / NFe / Fe+Zn, mode, point counter) and the action bar.
 * The body map is an unfolded car (left side, bonnet-roof-boot, right side) coloured by assessment.
 */
public class CoatingView {

    enum Page { ORDERS, VEHICLE, CALIBRATION, MEASURE, MAP, LOG, GAUGE }

    private static final String[][] NAV = {{"ORDERS", "Orders"}, {"VEHICLE", "Vehicle & panels"}, {"CALIBRATION", "Zero & verify"}, {"MEASURE", "Measurement"},
            {"MAP", "Body map & report"}, {"LOG", "Log"}, {"GAUGE", "Gauge settings"}};
    static final Color C_ORIG = Color.web("#2fa35a"), C_THIN = Color.web("#5aa9e6"), C_REPAINT = Color.web("#f2b134"), C_FILLER = Color.web("#e8590c"),
            C_HEAVY = Color.web("#c92a2a"), C_REPL = Color.web("#9c36b5"), C_NONE = Color.web("#d3dae1"), C_NA = Color.web("#adb5bd"), INK = Color.web("#1d2733");

    private final CoatingCore core;
    private final BorderPane root = new BorderPane();
    private final StackPane content = new StackPane();
    private final VBox toasts = new VBox(8);
    private final VBox nav = new VBox(2);
    private final Label vehicle = new Label();
    private final Button action = new Button();
    private final List<Runnable> live = new ArrayList<>();
    private Page page = Page.ORDERS;
    private Phase lastPhase = Phase.IDLE;
    private Canvas gauge;

    public CoatingView(CoatingCore core) {
        this.core = core;
        core.setNotifier(this::toast);
        toasts.setPickOnBounds(false);
        toasts.setAlignment(Pos.TOP_RIGHT);
        toasts.setPadding(new Insets(12));
        build();
        core.tick.addListener((o, a, b) -> { if (b.intValue() % 2 == 0) { drawGauge(); for (Runnable r : List.copyOf(live)) r.run(); } });
        core.rev.addListener((o, a, b) -> { renderVehicle(); refresh(); });
        renderVehicle();
        refresh();
    }

    public BorderPane getRoot() { return root; }

    static Color color(Verdict v) {
        return switch (v) {
            case ORIGINAL -> C_ORIG; case THIN -> C_THIN; case REPAINT -> C_REPAINT; case FILLER -> C_FILLER; case HEAVY -> C_HEAVY; case REPLACED -> C_REPL;
            case NA -> C_NA; case NONE -> C_NONE;
        };
    }

    // ------------------------------------------------------------------ frame

    private void build() {
        root.getStyleClass().add("ctg-root");
        Label brand = new Label("WorkshopNet");
        brand.getStyleClass().add("ctg-brand");
        brand.setMinWidth(Region.USE_PREF_SIZE);
        Label chip = new Label("Coating Gauge");
        chip.getStyleClass().add("ctg-chip");
        chip.setMinWidth(Region.USE_PREF_SIZE);
        vehicle.getStyleClass().add("ctg-vehicle");
        vehicle.setMinWidth(0);
        Label net = new Label();
        net.textProperty().bind(core.status);
        net.getStyleClass().add("ctg-net");
        net.setMinWidth(Region.USE_PREF_SIZE);
        core.online.addListener((o, a, b) -> net.pseudoClassStateChanged(PseudoClass.getPseudoClass("off"), !b));
        ComboBox<Technician> tech = new ComboBox<>(FXCollections.observableArrayList(core.technicians));
        tech.valueProperty().bindBidirectional(core.technician);
        tech.setConverter(conv(Technician::name));
        tech.setMinWidth(Region.USE_PREF_SIZE);
        Label clock = new Label(LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm")));
        clock.getStyleClass().add("ctg-clock");
        clock.setMinWidth(Region.USE_PREF_SIZE);
        Timeline t = new Timeline(new KeyFrame(Duration.seconds(1), e -> clock.setText(LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm")))));
        t.setCycleCount(Timeline.INDEFINITE);
        t.play();
        HBox top = new HBox(14, brand, chip, vehicle, grow(), net, tech, clock);
        top.setAlignment(Pos.CENTER_LEFT);
        top.getStyleClass().add("ctg-top");
        Label prompt = new Label();
        prompt.textProperty().bind(core.prompt);
        prompt.getStyleClass().add("ctg-prompt");
        prompt.setMaxWidth(Double.MAX_VALUE);
        prompt.setWrapText(true);
        root.setTop(new VBox(top, prompt));
        nav.getStyleClass().add("ctg-nav");
        nav.setPrefWidth(200);
        root.setLeft(nav);
        content.setPadding(new Insets(14));
        root.setCenter(new StackPane(content, toasts));
        gauge = new Canvas(260, 520);
        VBox right = new VBox(8, small("COATING THICKNESS GAUGE · Fe / NFe"), gauge);
        right.getStyleClass().add("ctg-right");
        right.setPadding(new Insets(12));
        root.setRight(right);
        action.getStyleClass().add("ctg-primary");
        action.setOnAction(e -> primary());
        action.setMinWidth(Region.USE_PREF_SIZE);
        HBox bar = new HBox(10, btn("Cancel job", "ctg-ghost", core::cancel), key("Keys: Space measure point · P measure panel · ←/→ previous / next panel · Enter next step"), grow(), action);
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.getStyleClass().add("ctg-bottom");
        root.setBottom(bar);
    }

    private void renderVehicle() {
        OilJob j = core.job.get();
        if (core.phase.get() == Phase.IDLE) { vehicle.setText(""); return; }
        vehicle.setText((j == null ? "NO WORK ORDER" : nz(core.plate)) + "  ·  " + core.make + " " + core.variant + "  ·  " + core.year + "  ·  " + core.color);
    }

    private void renderNav() {
        nav.getChildren().clear();
        Label h = small("PAINT SURVEY");
        h.setPadding(new Insets(0, 6, 6, 6));
        nav.getChildren().add(h);
        for (String[] n : NAV) {
            Page p = Page.valueOf(n[0]);
            if (p == Page.LOG) nav.getChildren().add(new Separator());
            String mark = switch (p) {
                case CALIBRATION -> core.calibrated() ? "  ✔" : "";
                case MEASURE -> core.panels.isEmpty() ? "" : "  " + core.panels.stream().filter(Panel::done).count() + "/" + core.panels.size();
                default -> "";
            };
            Button b = btn(n[1] + mark, "ctg-nav-item", () -> go(p));
            b.setMaxWidth(Double.MAX_VALUE);
            b.setAlignment(Pos.CENTER_LEFT);
            if (p == page) b.getStyleClass().add("ctg-nav-active");
            nav.getChildren().add(b);
        }
    }

    private void go(Page p) {
        if (core.phase.get() == Phase.IDLE && p != Page.ORDERS && p != Page.LOG && p != Page.GAUGE) { toast("Select a work order first"); return; }
        page = p;
        refresh();
    }

    public String nextLabel() {
        return switch (core.phase.get()) {
            case IDLE -> "Select order";
            case SETUP -> "Zero & verify ▶";
            case CALIBRATE -> !core.zeroFe ? "Zero on Fe ▶" : !core.zeroNfe ? "Zero on NFe ▶" : !core.foilFe ? "Verify foil on Fe ▶" : !core.foilNfe ? "Verify foil on NFe ▶" : "Start measuring ▶";
            case MEASURE -> core.allDone() ? "Finish survey ▶" : "Measure " + (core.current == null ? "panel" : core.current.name) + " ▶";
            case DECISION -> "Confirm ▶";
            case RESULT -> core.job.get() == null ? "Finish" : "Send to DMS ▶";
        };
    }

    public void primary() {
        switch (core.phase.get()) {
            case SETUP -> core.begin();
            case CALIBRATE -> {
                if (!core.zeroFe) core.zero(Substrate.FE);
                else if (!core.zeroNfe) core.zero(Substrate.NFE);
                else if (!core.foilFe) core.verifyFoil(Substrate.FE);
                else if (!core.foilNfe) core.verifyFoil(Substrate.NFE);
                else { core.startMeasuring(); page = Page.MEASURE; }
            }
            case MEASURE -> { if (core.allDone()) core.finish(); else core.measurePanel(); }
            case DECISION -> {
                switch (core.decision.get()) {
                    case CAL_FAIL -> core.adjust();
                    case OUTLIER -> core.acceptOutlier();
                    case SUBSTRATE -> core.confirmSubstrate(true);
                    default -> { }
                }
            }
            case RESULT -> core.post(null);
            default -> { }
        }
        refresh();
    }

    public boolean handleKey(KeyEvent e) {
        if (e.getTarget() instanceof TextInputControl) return false;
        switch (e.getCode()) {
            case SPACE -> core.measurePoint();
            case P -> core.measurePanel();
            case LEFT, RIGHT -> {
                int i = core.panels.indexOf(core.current), n = core.panels.size();
                if (i >= 0) core.choose(core.panels.get((i + (e.getCode() == javafx.scene.input.KeyCode.LEFT ? n - 1 : 1)) % n));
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
                case IDLE -> { if (page != Page.LOG && page != Page.GAUGE) page = Page.ORDERS; }
                case SETUP -> page = Page.VEHICLE;
                case CALIBRATE -> page = Page.CALIBRATION;
                case MEASURE -> { if (lastPhase != Phase.DECISION) page = Page.MEASURE; }
                case RESULT -> page = Page.MAP;
                case DECISION -> page = core.decision.get() == Decision.CAL_FAIL ? Page.CALIBRATION : Page.MEASURE;
            }
        }
        if (ph == Phase.IDLE && page != Page.LOG && page != Page.GAUGE) page = Page.ORDERS;
        lastPhase = ph;
        Node n = switch (page) {
            case ORDERS -> card(orders());
            case VEHICLE -> scroll(new HBox(14, card(vehiclePanel()), card(materialsPanel())));
            case CALIBRATION -> scroll(calibration());
            case MEASURE -> scroll(measure());
            case MAP -> scroll(report());
            case LOG -> card(new VBox(10, h("Log"), logList(640)));
            case GAUGE -> scroll(card(gaugePage()));
        };
        content.getChildren().setAll(n);
        renderNav();
        action.setText(nextLabel());
        action.setDisable(ph == Phase.IDLE || !core.task.isEmpty());
        drawGauge();
    }

    // ------------------------------------------------------------------ gauge device

    private void drawGauge() {
        if (gauge == null) return;
        GraphicsContext g = gauge.getGraphicsContext2D();
        double w = gauge.getWidth(), h = gauge.getHeight();
        g.clearRect(0, 0, w, h);
        g.setFill(Color.web("#e9ecef"));
        g.fillRoundRect(20, 0, w - 40, h - 120, 36, 36);
        g.setFill(Color.web("#495057"));
        g.fillRoundRect(28, 8, w - 56, h - 136, 30, 30);
        // display
        double sx = 42, sy = 26, sw = w - 84, sh = 210;
        g.setFill(Color.web("#d8e6d0"));
        g.fillRoundRect(sx, sy, sw, sh, 8, 8);
        g.setFill(INK);
        g.setFont(Font.font("Monospaced", FontWeight.BOLD, 11));
        g.setTextAlign(TextAlignment.LEFT);
        g.fillText(core.mode.label.toUpperCase(), sx + 8, sy + 16);
        g.setTextAlign(TextAlignment.RIGHT);
        g.fillText(core.liveSub == null ? "AUTO" : core.liveSub == Substrate.FE ? "Fe" : core.liveSub == Substrate.NFE ? "NFe" : "Fe+Zn", sx + sw - 8, sy + 16);
        g.setFont(Font.font("Monospaced", FontWeight.BOLD, 42));
        g.fillText(Double.isNaN(core.live) ? "----" : CoatingCore.f1(core.live), sx + sw - 30, sy + 92);
        g.setFont(Font.font("Monospaced", FontWeight.BOLD, 14));
        g.fillText("µm", sx + sw - 6, sy + 92);
        Panel p = core.current;
        g.setFont(Font.font("Monospaced", 11));
        g.setTextAlign(TextAlignment.LEFT);
        if (p != null) {
            g.fillText(p.name.length() > 22 ? p.name.substring(0, 22) : p.name, sx + 8, sy + 120);
            g.fillText("PT " + Math.min(CoatingCore.POINTS, p.measured + (p.measured < CoatingCore.POINTS ? 1 : 0)) + "/5  AVG " + CoatingCore.f0(p.avg()), sx + 8, sy + 136);
            g.fillText("MAX " + CoatingCore.f0(p.max()) + "  MIN " + CoatingCore.f0(p.min()), sx + 8, sy + 152);
        }
        g.fillText("REF " + CoatingCore.f0(core.refMin) + "-" + CoatingCore.f0(core.refMax) + " µm", sx + 8, sy + 172);
        // class bar
        Verdict v = p == null ? Verdict.NONE : core.verdict(p);
        g.setFill(color(v));
        g.fillRoundRect(sx + 8, sy + 182, sw - 16, 18, 6, 6);
        g.setFill(Color.WHITE);
        g.setFont(Font.font("Arial", FontWeight.BOLD, 11));
        g.setTextAlign(TextAlignment.CENTER);
        g.fillText(v == Verdict.NONE ? "—" : v.label.length() > 30 ? v.label.substring(0, 30) : v.label, sx + sw / 2, sy + 195);
        // keys
        double ky = sy + sh + 30;
        g.setFill(Color.web("#212529"));
        for (int i = 0; i < 3; i++) g.fillRoundRect(sx + i * (sw / 3) + 6, ky, sw / 3 - 12, 30, 8, 8);
        g.setFill(Color.web("#ced4da"));
        g.setFont(Font.font("Arial", FontWeight.BOLD, 11));
        String[] k = {"ZERO", "MODE", "MENU"};
        for (int i = 0; i < 3; i++) g.fillText(k[i], sx + i * (sw / 3) + sw / 6, ky + 19);
        // task progress / probe
        if (!core.task.isEmpty()) {
            g.setFill(Color.web("#ffd43b"));
            g.fillRoundRect(sx, ky + 44, sw * Math.min(1, core.taskT / core.taskDur), 6, 3, 3);
        }
        // probe cable and probe
        g.setStroke(Color.web("#343a40"));
        g.setLineWidth(5);
        g.strokeLine(w / 2, h - 120, w / 2, h - 84);
        g.setFill(Color.web("#343a40"));
        g.fillRoundRect(w / 2 - 22, h - 88, 44, 36, 10, 10);
        g.setFill(core.task.isEmpty() ? Color.web("#868e96") : Color.web("#ffd43b"));
        g.fillOval(w / 2 - 8, h - 58, 16, 16);
        g.setFill(Color.web("#495057"));
        g.setFont(Font.font("Arial", 10));
        g.fillText("dual probe · induction / eddy current", w / 2, h - 16);
        g.fillText("accuracy ±(3 % + 2 µm)", w / 2, h - 3);
    }

    // ------------------------------------------------------------------ pages

    private Node orders() {
        TableView<OilJob> t = new TableView<>(core.jobs);
        t.getStyleClass().add("ctg-table");
        JobSelection.keep(t.getSelectionModel(), core.jobs);
        t.getColumns().add(col("Order", OilJob::orderNo, 95));
        t.getColumns().add(col("Job", j -> j.description() == null || j.description().isBlank() ? "Coating Thickness" : j.description(), 130));
        t.getColumns().add(col("Licence plate", OilJob::plate, 100));
        t.getColumns().add(col("Vehicle", OilJob::model, 160));
        t.getColumns().add(col("VIN", OilJob::vin, 160));
        t.getColumns().add(col("Customer", OilJob::owner, 150));
        t.getColumns().add(col("Date", OilJob::date, 90));
        t.getColumns().add(col("Status", j -> switch (j.state()) {
            case NEW -> "waiting"; case MINE -> "on this station"; case TAKEN -> "on " + nz(j.takenBy()); case DONE -> "done (" + nz(j.takenBy()) + ")";
        }, 120));
        t.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        t.setPlaceholder(new Label("No coating-thickness jobs in the work orders"));
        VBox.setVgrow(t, Priority.ALWAYS);
        Button go = btn("Start paint survey ▶", "ctg-primary", () -> {
            OilJob j = t.getSelectionModel().getSelectedItem();
            if (j == null) { toast("Select a work order"); return; }
            core.select(j);
        });
        t.setRowFactory(tv -> {
            TableRow<OilJob> row = new TableRow<>();
            row.setOnMouseClicked(e -> { if (e.getClickCount() == 2 && !row.isEmpty()) go.fire(); });
            return row;
        });
        HBox bar = new HBox(10, h("Work orders · Coating Thickness (AWNTXCT000)"), grow(), btn("Refresh", "ctg-ghost", core::refreshNow), btn("Without order", "ctg-ghost", core::manual), go);
        bar.setAlignment(Pos.CENTER_LEFT);
        return new VBox(12, bar, t);
    }

    private Node vehiclePanel() {
        GridPane g = grid();
        int r = 0;
        g.addRow(r++, key("Vehicle"), td(core.make + " " + core.variant));
        g.addRow(r++, key("First registration"), td(core.year));
        g.addRow(r++, key("Colour"), td(core.color));
        g.addRow(r++, key("Mileage"), td(core.mileage.isBlank() ? "—" : core.mileage + " km"));
        g.addRow(r++, key("VIN"), td(core.vin));
        boolean edit = core.phase.get() == Phase.SETUP || core.phase.get() == Phase.CALIBRATE;
        Spinner<Double> mn = spin(30, 300, core.refMin, 5, edit), mx = spin(60, 500, core.refMax, 5, edit);
        mn.valueProperty().addListener((o, a, b) -> core.setReference(b, mx.getValue()));
        mx.valueProperty().addListener((o, a, b) -> core.setReference(mn.getValue(), b));
        g.addRow(r, key("Factory paint band"), new HBox(8, mn, key("…"), mx, key("µm")));
        VBox cls = new VBox(5, section("Assessment classes"));
        cls.getChildren().addAll(legend(C_THIN, "Thin: average < 75 % of the band minimum (" + CoatingCore.f0(core.refMin * 0.75) + " µm) — polished, clear coat worn"),
                legend(C_ORIG, "Original: within the factory band " + CoatingCore.f0(core.refMin) + "–" + CoatingCore.f0(core.refMax) + " µm"),
                legend(C_REPAINT, "Repainted: average > 130 % of the band maximum (" + CoatingCore.f0(core.refMax * 1.3) + " µm), all points < 300 µm"),
                legend(C_FILLER, "Filler: any point 300–1000 µm"), legend(C_HEAVY, "Heavy filler / major repair: any point > 1000 µm"),
                legend(C_REPL, "Replaced: substrate differs from the database (e.g. Fe+Zn on a steel panel)"), legend(C_NA, "Plastic: not measurable with Fe/NFe probes"));
        return new VBox(12, h("Vehicle & reference"), g, cls);
    }

    private Node materialsPanel() {
        GridPane g = grid();
        g.addRow(0, th("Panel"), th("Material (database)"), th("Probe"));
        int r = 1;
        for (Panel p : core.panels) g.addRow(r++, td(p.name), td(p.material.label), td(p.material == Substrate.FE ? "magnetic induction" : p.material == Substrate.NFE ? "eddy current" : "—"));
        return new VBox(12, h("Panels & substrates (on-tool database)"), g);
    }

    private Node calibration() {
        VBox v = new VBox(12);
        if (core.decision.get() == Decision.CAL_FAIL) v.getChildren().add(decisionPanel());
        GridPane g = grid();
        g.addRow(0, th("Step"), th("Reading"), th("Tolerance"), th(""), th(""));
        g.addRow(1, td("Zero on Fe plate"), td(core.zeroFe ? "0.0 µm" : "—"), td("0"), okBad(core.zeroFe, core.zeroFe ? "✔" : "open"), btn("Zero Fe", "ctg-ghost", () -> core.zero(Substrate.FE)));
        g.addRow(2, td("Zero on NFe plate"), td(core.zeroNfe ? "0.0 µm" : "—"), td("0"), okBad(core.zeroNfe, core.zeroNfe ? "✔" : "open"), btn("Zero NFe", "ctg-ghost", () -> core.zero(Substrate.NFE)));
        boolean fe = core.foilFe && Math.abs(core.foilFeRead - CoatingCore.FOIL) <= CoatingCore.tol(CoatingCore.FOIL);
        boolean nfe = core.foilNfe && Math.abs(core.foilNfeRead - CoatingCore.FOIL) <= CoatingCore.tol(CoatingCore.FOIL);
        g.addRow(3, td("Foil " + CoatingCore.f0(CoatingCore.FOIL) + " µm on Fe"), td(core.foilFe ? CoatingCore.f1(core.foilFeRead) + " µm" : "—"), td("±" + CoatingCore.f1(CoatingCore.tol(CoatingCore.FOIL)) + " µm"),
                okBad(fe, !core.foilFe ? "open" : fe ? "✔" : "✘"), btn("Verify Fe", "ctg-ghost", () -> core.verifyFoil(Substrate.FE)));
        g.addRow(4, td("Foil " + CoatingCore.f0(CoatingCore.FOIL) + " µm on NFe"), td(core.foilNfe ? CoatingCore.f1(core.foilNfeRead) + " µm" : "—"), td("±" + CoatingCore.f1(CoatingCore.tol(CoatingCore.FOIL)) + " µm"),
                okBad(nfe, !core.foilNfe ? "open" : nfe ? "✔" : "✘"), btn("Verify NFe", "ctg-ghost", () -> core.verifyFoil(Substrate.NFE)));
        Canvas c = new Canvas(520, 170);
        drawCalibration(c);
        v.getChildren().addAll(card(new VBox(12, h("Zero & verify the gauge"), wrapKey("Zero the probe on the uncoated steel (Fe) and aluminium (NFe) zero plates, then place the certified " + CoatingCore.f0(CoatingCore.FOIL)
                + " µm foil on each plate. The reading must be within the gauge accuracy ±(3 % + 2 µm)."), g, btn("Start measuring ▶", "ctg-primary", () -> { core.startMeasuring(); page = Page.MEASURE; refresh(); }))), card(c));
        return v;
    }

    private void drawCalibration(Canvas c) {
        GraphicsContext g = c.getGraphicsContext2D();
        g.setFill(Color.WHITE);
        g.fillRect(0, 0, c.getWidth(), c.getHeight());
        String[] names = {"Fe zero plate", "NFe zero plate", CoatingCore.f0(CoatingCore.FOIL) + " µm foil"};
        Color[] cols = {Color.web("#868e96"), Color.web("#ced4da"), Color.web("#fff3bf")};
        for (int i = 0; i < 3; i++) {
            double x = 20 + i * 170;
            g.setFill(cols[i]);
            g.fillRoundRect(x, 40, 140, 80, 10, 10);
            g.setFill(INK);
            g.setFont(Font.font("Arial", FontWeight.BOLD, 12));
            g.setTextAlign(TextAlignment.CENTER);
            g.fillText(names[i], x + 70, 140);
        }
        g.setFill(Color.web("#343a40"));
        double px = !core.zeroFe ? 90 : !core.zeroNfe ? 260 : 430;
        g.fillRoundRect(px - 18, 20, 36, 40, 8, 8);
        g.setFont(Font.font("Arial", 11));
        g.setFill(Color.web("#6c757d"));
        g.fillText("probe", px, 14);
    }

    private Node measure() {
        VBox v = new VBox(12);
        if (core.decision.get() == Decision.OUTLIER || core.decision.get() == Decision.SUBSTRATE) v.getChildren().add(decisionPanel());
        v.getChildren().add(card(new VBox(8, new HBox(10, h("Vehicle · click a point to measure that panel"), grow(), key(core.summary())), car3d(true), panelButtons())));
        Panel p = core.current;
        if (p != null) {
            Canvas pc = new Canvas(300, 170);
            Runnable dp = () -> drawPanel(pc, p);
            live.add(dp);
            dp.run();
            GridPane g = grid();
            for (int i = 0; i < CoatingCore.POINTS; i++)
                g.addRow(i, td("P" + (i + 1) + " · " + CoatingCore.pointName(i)), i < p.measured ? value(CoatingCore.f1(p.points[i]) + " µm") : key("—"), i < p.measured ? key(p.sub[i].label) : key(""));
            Verdict vd = core.verdict(p);
            Label vl = new Label(vd.label);
            vl.setStyle("-fx-background-color: " + hex(color(vd)) + "; -fx-text-fill: white; -fx-padding: 4 10; -fx-background-radius: 6; -fx-font-weight: bold;");
            VBox det = new VBox(10, h(p.name), key("Material: " + p.material.label + (p.note.isBlank() ? "" : " · " + p.note)), g,
                    new HBox(10, key("Average " + CoatingCore.f0(p.avg()) + " µm · max " + CoatingCore.f0(p.max()) + " µm · min " + CoatingCore.f0(p.min()) + " µm")), vl,
                    new HBox(8, btn("Measure point (Space)", "ctg-primary", core::measurePoint), btn("Measure panel (P)", "ctg-ghost", core::measurePanel), btn("Clear panel", "ctg-ghost", () -> core.clearPanel(p))));
            HBox.setHgrow(det, Priority.ALWAYS);
            v.getChildren().add(card(new HBox(20, pc, det)));
        }
        return v;
    }

    private final com.workshopnet.wn.CarPanel car3d = new com.workshopnet.wn.CarPanel(900, 420);
    private String car3dState = "";

    /** Vehicle photo: every measured panel as a point in its assessment colour; a click selects the panel for measuring. */
    private Node car3d(boolean select) {
        if (car3d.vehicle(core.make, core.variant + "|" + core.year, core.vBody, core.vWheelbase, core.vColor.isBlank() ? core.color : core.vColor, 1)) car3dState = "";
        paint3d();
        live.add(this::paint3d);
        car3d.setOnMarkerClick(id -> {
            if (!select || !id.startsWith("P")) return;
            for (Panel p : core.panels) if (p.id.equals(id.substring(1))) { core.choose(p); return; }
        });
        car3d.legend("original", C_ORIG, "thin", C_THIN, "repaint", C_REPAINT, "filler", C_FILLER, "heavy filler", C_HEAVY, "replaced", C_REPL, "next / selected", Color.web("#f2df2a"));
        car3d.setPrefHeight(460);
        return car3d;
    }

    private void paint3d() {
        StringBuilder st = new StringBuilder(core.current == null ? "-" : core.current.id);
        for (Panel p : core.panels) st.append(p.id).append(p.measured).append(core.verdict(p));
        if (st.toString().equals(car3dState)) return;
        car3dState = st.toString();
        car3d.clearMarkers();
        for (Panel p : core.panels) {
            if (!p.measurable()) continue;
            Verdict vd = core.verdict(p);
            boolean cur = p == core.current;
            boolean has = p.measured > 0;
            Color c = cur && !p.done() ? Color.web("#f2df2a") : has ? color(vd) : Color.web("#b9bec8");
            String txt = has ? shortName(p) + " · " + CoatingCore.f0(p.max()) + " µm" : cur ? shortName(p) + " · measure now" : shortName(p);
            car3d.marker("P" + p.id, p.id, c, txt, cur || has && vd != Verdict.ORIGINAL && vd != Verdict.THIN);
        }
    }

    private Node report() {
        boolean ok = core.passed();
        Label verdict = new Label(ok ? "✔  No repair indications" : "✘  Repair indications found");
        verdict.getStyleClass().addAll("ctg-verdict", ok ? "ctg-verdict-ok" : "ctg-verdict-bad");
        verdict.setMaxWidth(Double.MAX_VALUE);
        HBox b = new HBox(10);
        if (core.phase.get() == Phase.RESULT)
            b.getChildren().addAll(btn(core.job.get() == null ? "Finish (no work order)" : "Send protocol to DMS", "ctg-primary", () -> core.post(null)),
                    btn("Print", "ctg-ghost", () -> toast("Paint survey printed")), btn("Discard", "ctg-ghost", core::cancel));
        else b.getChildren().add(btn("Finish survey", "ctg-primary", core::finish));
        GridPane g = grid();
        g.addRow(0, th("Panel"), th("P1"), th("P2"), th("P3"), th("P4"), th("P5"), th("Avg"), th("Max"), th("Assessment"));
        int r = 1;
        for (Panel p : core.panels) {
            Node[] row = new Node[9];
            row[0] = td(p.name);
            for (int i = 0; i < 5; i++) row[i + 1] = td(p.measurable() && i < p.measured ? CoatingCore.f0(p.points[i]) : "—");
            row[6] = td(p.measurable() ? CoatingCore.f0(p.avg()) : "—");
            row[7] = td(p.measurable() ? CoatingCore.f0(p.max()) : "—");
            Verdict vd = core.verdict(p);
            Label vl = new Label(vd.label + (p.note.isBlank() ? "" : " · " + p.note));
            vl.setStyle("-fx-text-fill: " + hex(color(vd).darker()) + "; -fx-font-weight: bold;");
            row[8] = vl;
            g.addRow(r++, row);
        }
        Label dg = wrap(core.diagnosis());
        return new VBox(14, card(new VBox(12, verdict, b, key(core.summary()), dg)), card(new VBox(8, h("Vehicle · paint survey"), car3d(false))), card(new VBox(10, h("Readings (µm)"), g)));
    }

    private Node gaugePage() {
        GridPane g = grid();
        int r = 0;
        g.addRow(r++, key("Gauge"), td("Workshop-Net CTG-2 · dual probe Fe / NFe · auto substrate (Fe / NFe / Fe+Zn)"));
        g.addRow(r++, key("Range / resolution"), td("0 … 1500 µm · 0.1 µm (< 100 µm), 1 µm above"));
        g.addRow(r++, key("Accuracy"), td("±(3 % + 2 µm)"));
        g.addRow(r++, key("Reference set"), td("Fe and NFe zero plates · " + CoatingCore.f0(CoatingCore.FOIL) + " µm certified foil"));
        ComboBox<Mode> m = new ComboBox<>(FXCollections.observableArrayList(Mode.values()));
        m.setValue(core.mode);
        m.setConverter(conv(x -> x.label));
        m.valueProperty().addListener((o, a, b) -> { if (b != null) core.setMode(b); });
        g.addRow(r++, key("Measuring mode"), m);
        g.addRow(r++, key("Station"), td(core.sync.dLoc() + " · " + core.model));
        g.addRow(r++, key("Surveys on this gauge"), td(String.valueOf(core.surveys)));
        Slider s = new Slider(0.5, 6, core.speed.get());
        s.setPrefWidth(200);
        s.setOnMouseReleased(e -> core.speed.set(Math.round(s.getValue() * 2) / 2.0));
        g.addRow(r, key("Simulation speed"), s);
        return new VBox(12, h("Gauge settings"), g);
    }

    // ------------------------------------------------------------------ drawings

    void drawMap(Canvas c, boolean interactive) {
        GraphicsContext g = c.getGraphicsContext2D();
        double W = c.getWidth(), H = c.getHeight();
        g.setFill(Color.WHITE);
        g.fillRect(0, 0, W, H);
        g.setFont(Font.font("Arial", 10));
        g.setFill(Color.web("#868e96"));
        g.setTextAlign(TextAlignment.LEFT);
        g.fillText("LEFT SIDE", 6, 12);
        g.fillText("RIGHT SIDE", 6, H - 4);
        g.fillText("◀ front", W * 0.02, H * 0.33);
        g.setTextAlign(TextAlignment.RIGHT);
        g.fillText("rear ▶", W * 0.98, H * 0.33);
        for (Panel p : core.panels) {
            double x = p.x * W, y = p.y * H, w = p.w * W, h = p.h * H;
            Verdict v = core.verdict(p);
            g.setFill(v == Verdict.NONE ? Color.web("#f1f3f5") : color(v).deriveColor(0, 1, 1, 0.85));
            g.fillRoundRect(x, y, w, h, 10, 10);
            g.setStroke(interactive && p == core.current ? INK : Color.web("#adb5bd"));
            g.setLineWidth(interactive && p == core.current ? 3 : 1);
            g.strokeRoundRect(x, y, w, h, 10, 10);
            g.setFill(v == Verdict.NONE || v == Verdict.NA ? INK : Color.WHITE);
            g.setTextAlign(TextAlignment.CENTER);
            g.setTextBaseline(VPos.CENTER);
            if (h > 30) {
                g.setFont(Font.font("Arial", FontWeight.BOLD, 11));
                g.fillText(shortName(p), x + w / 2, y + h / 2 - 9);
                g.setFont(Font.font("Arial", 11));
                g.fillText(!p.measurable() ? "plastic" : p.measured == 0 ? "—" : "Ø " + CoatingCore.f0(p.avg()) + " · max " + CoatingCore.f0(p.max()), x + w / 2, y + h / 2 + 8);
            } else {
                g.setFont(Font.font("Arial", FontWeight.BOLD, 10));
                g.fillText(shortName(p) + (p.measured == 0 ? "" : "  Ø " + CoatingCore.f0(p.avg()) + " · max " + CoatingCore.f0(p.max())), x + w / 2, y + h / 2);
            }
            g.setTextBaseline(VPos.BASELINE);
            // point dots
            if (p.measurable() && h > 30) for (int i = 0; i < p.measured; i++) {
                double[] pt = pointPos(i);
                g.setFill(Color.web("#212529"));
                g.fillOval(x + pt[0] * w - 2.5, y + pt[1] * h - 2.5, 5, 5);
            }
        }
    }

    private static String shortName(Panel p) {
        return switch (p.id) {
            case "FB" -> "Front bumper"; case "RB" -> "Rear bumper"; case "FLW" -> "FL wing"; case "FLD" -> "FL door"; case "RLD" -> "RL door"; case "RLQ" -> "RL quarter";
            case "FRW" -> "FR wing"; case "FRD" -> "FR door"; case "RRD" -> "RR door"; case "RRQ" -> "RR quarter"; case "LS" -> "Left sill"; case "RS" -> "Right sill";
            default -> p.name;
        };
    }

    static double[] pointPos(int i) {
        return switch (i) { case 0 -> new double[]{0.15, 0.2}; case 1 -> new double[]{0.85, 0.2}; case 2 -> new double[]{0.5, 0.5}; case 3 -> new double[]{0.15, 0.8}; default -> new double[]{0.85, 0.8}; };
    }

    private void drawPanel(Canvas c, Panel p) {
        GraphicsContext g = c.getGraphicsContext2D();
        double W = c.getWidth(), H = c.getHeight();
        g.setFill(Color.WHITE);
        g.fillRect(0, 0, W, H);
        Verdict v = core.verdict(p);
        g.setFill(v == Verdict.NONE ? Color.web("#f1f3f5") : color(v).deriveColor(0, 0.6, 1.1, 0.5));
        g.fillRoundRect(10, 10, W - 20, H - 20, 16, 16);
        g.setStroke(Color.web("#868e96"));
        g.strokeRoundRect(10, 10, W - 20, H - 20, 16, 16);
        for (int i = 0; i < CoatingCore.POINTS; i++) {
            double[] pt = pointPos(i);
            double x = 10 + pt[0] * (W - 20), y = 10 + pt[1] * (H - 20);
            boolean done = i < p.measured, next = i == p.measured;
            g.setFill(done ? INK : next ? Color.web("#ffd43b") : Color.web("#dee2e6"));
            g.fillOval(x - 9, y - 9, 18, 18);
            g.setFill(done ? Color.WHITE : INK);
            g.setFont(Font.font("Arial", FontWeight.BOLD, 10));
            g.setTextAlign(TextAlignment.CENTER);
            g.fillText(String.valueOf(i + 1), x, y + 4);
            if (done) { g.setFill(INK); g.setFont(Font.font("Arial", 11)); g.fillText(CoatingCore.f0(p.points[i]), x, y + 24); }
        }
    }

    // ------------------------------------------------------------------ decisions

    private Node decisionPanel() {
        VBox v = new VBox(8);
        v.getStyleClass().add("ctg-alert");
        switch (core.decision.get()) {
            case CAL_FAIL -> v.getChildren().addAll(h("⚠ Verification outside tolerance"), wrap(core.prompt.get()), btn("2-point calibration (0 / " + CoatingCore.f0(CoatingCore.FOIL) + " µm) — adjust", "ctg-primary", core::adjust));
            case OUTLIER -> v.getChildren().addAll(h("⚠ Point far above the panel median"), wrap(core.prompt.get()),
                    new HBox(10, btn("Repeat point", "ctg-ghost", core::repeatPoint), btn("Accept (local filler)", "ctg-primary", core::acceptOutlier)));
            case SUBSTRATE -> v.getChildren().addAll(h("⚠ Substrate differs from the database"), wrap(core.prompt.get()),
                    new HBox(10, btn("Mark as replaced panel", "ctg-primary", () -> core.confirmSubstrate(true)), btn("Database wrong — accept", "ctg-ghost", () -> core.confirmSubstrate(false))));
            default -> { }
        }
        return v;
    }

    // ------------------------------------------------------------------ helpers

    /** All panels as equal-size buttons in their assessment colour (select the panel to measure). */
    private Node panelButtons() {
        FlowPane f = new FlowPane(6, 6);
        for (Panel p : core.panels) {
            Button b = new Button(shortName(p) + (p.measured > 0 ? "  " + CoatingCore.f0(p.max()) : ""));
            b.getStyleClass().add("ctg-panel-btn");
            b.setPrefWidth(150);
            b.setMinWidth(150);
            Color c = !p.measurable() ? C_NA : p.measured > 0 ? color(core.verdict(p)) : Color.web("#c9ccd6");
            b.setStyle("-fx-border-color: " + hex(c) + " #8f93a3 #8f93a3 #8f93a3; -fx-border-width: 0 0 0 6;" + (p == core.current ? " -fx-background-color: linear-gradient(to bottom, #f7f5e2, #dcdacb);" : ""));
            b.setDisable(!p.measurable());
            b.setOnAction(e -> core.choose(p));
            f.getChildren().add(b);
        }
        return f;
    }


    private Node legendRow() {
        HBox b = new HBox(12, legend(C_THIN, "thin"), legend(C_ORIG, "original"), legend(C_REPAINT, "repainted"), legend(C_FILLER, "filler"), legend(C_HEAVY, "heavy filler"),
                legend(C_REPL, "replaced"), legend(C_NA, "plastic"));
        b.setAlignment(Pos.CENTER_LEFT);
        return b;
    }

    private Node legend(Color c, String t) {
        Region r = new Region();
        r.setMinSize(14, 14);
        r.setMaxSize(14, 14);
        r.setBackground(new Background(new BackgroundFill(c, new CornerRadii(3), null)));
        HBox b = new HBox(6, r, td(t));
        b.setAlignment(Pos.CENTER_LEFT);
        return b;
    }

    static String hex(Color c) { return String.format("#%02x%02x%02x", (int) (c.getRed() * 255), (int) (c.getGreen() * 255), (int) (c.getBlue() * 255)); }

    private Label okBad(boolean ok, String t) { Label l = new Label(t); l.getStyleClass().add(ok ? "ctg-ok" : "ctg-bad"); return l; }

    private Spinner<Double> spin(double min, double max, double val, double step, boolean enabled) {
        Spinner<Double> s = new Spinner<>(min, max, val, step);
        s.setEditable(true);
        s.setPrefWidth(90);
        s.setDisable(!enabled);
        return s;
    }

    private ListView<String> logList(double h) { ListView<String> lv = new ListView<>(core.log); lv.getStyleClass().add("ctg-log"); lv.setPrefHeight(h); return lv; }

    private VBox card(Node n) { VBox v = new VBox(n); v.getStyleClass().add("ctg-card"); VBox.setVgrow(n, Priority.ALWAYS); return v; }

    private <T> javafx.util.StringConverter<T> conv(Function<T, String> f) {
        return new javafx.util.StringConverter<>() {
            public String toString(T t) { return t == null ? "" : f.apply(t); }
            public T fromString(String s) { return null; }
        };
    }

    private Label wrap(String s) { Label l = td(s); l.setWrapText(true); l.setMaxWidth(720); return l; }

    private Label wrapKey(String s) { Label l = key(s); l.setWrapText(true); l.setMaxWidth(720); return l; }

    private GridPane grid() { GridPane g = new GridPane(); g.setHgap(14); g.setVgap(6); return g; }

    private Region grow() { Region r = new Region(); HBox.setHgrow(r, Priority.ALWAYS); return r; }

    private ScrollPane scroll(Node n) { ScrollPane sc = new ScrollPane(n); sc.setFitToWidth(true); sc.getStyleClass().add("ctg-scroll"); return sc; }

    private Label h(String s) { return lbl(s, "ctg-h"); }

    private Label section(String s) { return lbl(s, "ctg-section"); }

    private Label th(String s) { return lbl(s, "ctg-th"); }

    private Label td(String s) { return lbl(s, "ctg-td"); }

    private Label key(String s) { return lbl(s, "ctg-muted"); }

    private Label small(String s) { return lbl(s, "ctg-small"); }

    private Label value(String s) { return lbl(s, "ctg-value"); }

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
        l.getStyleClass().add("ctg-toast");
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
