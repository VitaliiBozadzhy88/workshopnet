package com.workshopnet.noise;

import com.workshopnet.noise.NoiseCore.*;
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
import javafx.scene.input.KeyCode;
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
import java.util.Locale;
import java.util.function.Function;

/**
 * Generic Workshop-Net Noise Meter — technician workstation for the stationary noise test.
 * Layout: header (brand, vehicle, NETMAN, technician, clock), step navigation on the left (Orders, Vehicle &amp;
 * reference, Set-up, Measurement, Spectrum, Horn, Result, Log, Instrument), the docked sound level meter on
 * the right (LCD with LAF, MAX, bargraph 30–130 dB, engine speed with the ±5 % target band) and the action bar.
 */
public class NoiseView {

    enum Page { ORDERS, VEHICLE, SETUP, MEASURE, SPECTRUM, HORN, RESULT, LOG, INSTRUMENT }

    private static final String[][] NAV = {{"ORDERS", "1  Orders"}, {"VEHICLE", "2  Vehicle & U.1"}, {"SETUP", "3  Set-up & calibration"},
            {"MEASURE", "4  Measurement"}, {"SPECTRUM", "5  Spectrum"}, {"HORN", "6  Horn (R28)"}, {"RESULT", "7  Result"},
            {"LOG", "Log"}, {"INSTRUMENT", "Instrument"}};
    private static final Color TEAL = Color.web("#00897b"), INK = Color.web("#1f2d33"), GRID = Color.web("#dfe6e8"), RED = Color.web("#d32f2f"),
            AMBER = Color.web("#f29d0a"), BLUE = Color.web("#1e6fd9"), LCD = Color.web("#c9d8b6"), LCD_INK = Color.web("#1d2a12");

    private final NoiseCore core;
    private final BorderPane root = new BorderPane();
    private final StackPane content = new StackPane();
    private final VBox toasts = new VBox(8);
    private final VBox nav = new VBox(2);
    private final Label vehicle = new Label();
    private final Button action = new Button();
    private final List<Runnable> live = new ArrayList<>();
    private Page page = Page.ORDERS;
    private Phase lastPhase = Phase.IDLE;
    private Canvas meter;

    public NoiseView(NoiseCore core) {
        this.core = core;
        core.setNotifier(this::toast);
        toasts.setPickOnBounds(false);
        toasts.setAlignment(Pos.TOP_RIGHT);
        toasts.setPadding(new Insets(12));
        build();
        core.tick.addListener((o, a, b) -> {
            if (b.intValue() % 2 == 0) { drawMeter(); for (Runnable r : List.copyOf(live)) r.run(); }
        });
        core.rev.addListener((o, a, b) -> { renderVehicle(); refresh(); });
        renderVehicle();
        refresh();
    }

    public BorderPane getRoot() { return root; }

    // ------------------------------------------------------------------ frame

    private void build() {
        root.getStyleClass().add("nlm-root");
        Label brand = new Label("WorkshopNet");
        brand.getStyleClass().add("nlm-brand");
        brand.setMinWidth(Region.USE_PREF_SIZE);
        Label chip = new Label("Noise Meter");
        chip.getStyleClass().add("nlm-chip");
        chip.setMinWidth(Region.USE_PREF_SIZE);
        vehicle.getStyleClass().add("nlm-vehicle");
        vehicle.setMinWidth(0);
        Label net = new Label();
        net.textProperty().bind(core.status);
        net.getStyleClass().add("nlm-net");
        net.setMinWidth(Region.USE_PREF_SIZE);
        core.online.addListener((o, a, b) -> net.pseudoClassStateChanged(PseudoClass.getPseudoClass("off"), !b));
        ComboBox<Technician> tech = new ComboBox<>(FXCollections.observableArrayList(core.technicians));
        tech.valueProperty().bindBidirectional(core.technician);
        tech.setConverter(conv(Technician::name));
        tech.setMinWidth(Region.USE_PREF_SIZE);
        Label clock = new Label(LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm")));
        clock.getStyleClass().add("nlm-clock");
        clock.setMinWidth(Region.USE_PREF_SIZE);
        Timeline t = new Timeline(new KeyFrame(Duration.seconds(1), e -> clock.setText(LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm")))));
        t.setCycleCount(Timeline.INDEFINITE);
        t.play();
        HBox top = new HBox(14, brand, chip, vehicle, grow(), net, tech, clock);
        top.setAlignment(Pos.CENTER_LEFT);
        top.getStyleClass().add("nlm-top");
        Label prompt = new Label();
        prompt.textProperty().bind(core.prompt);
        prompt.getStyleClass().add("nlm-prompt");
        prompt.setMaxWidth(Double.MAX_VALUE);
        prompt.setWrapText(true);
        root.setTop(new VBox(top, prompt));

        nav.getStyleClass().add("nlm-nav");
        nav.setPrefWidth(210);
        root.setLeft(nav);
        StackPane center = new StackPane(content, toasts);
        content.setPadding(new Insets(14));
        root.setCenter(center);
        root.setRight(meterPanel());

        action.getStyleClass().add("nlm-primary");
        action.setOnAction(e -> primary());
        action.setMinWidth(Region.USE_PREF_SIZE);
        CheckBox as = new CheckBox("Engine-speed assist");
        as.setSelected(core.assist.get());
        as.selectedProperty().addListener((o, a, b) -> core.setAssist(b));
        as.setMinWidth(Region.USE_PREF_SIZE);
        HBox bar = new HBox(10, btn("■ STOP", "nlm-stop", this::stop), as, key("Keys: ↑/↓ throttle · Space release · H horn · E engine · Enter next"), grow(), action);
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.getStyleClass().add("nlm-bottom");
        root.setBottom(bar);
    }

    private void stop() {
        core.setThrottle(0);
        if (core.phase.get() == Phase.RUN || core.phase.get() == Phase.DECISION) core.abort();
    }

    private void renderVehicle() {
        OilJob j = core.job.get();
        if (core.phase.get() == Phase.IDLE) { vehicle.setText(""); return; }
        vehicle.setText((j == null ? "NO WORK ORDER" : nz(core.plate)) + "  ·  " + core.make + " " + core.variant + "  ·  U.1 " + NoiseCore.f0(core.refLevel) + " dB(A)");
    }

    private void renderNav() {
        nav.getChildren().clear();
        Label h = new Label("TEST STEPS");
        h.getStyleClass().add("nlm-nav-head");
        nav.getChildren().add(h);
        for (String[] n : NAV) {
            Page p = Page.valueOf(n[0]);
            Button b = btn(n[1] + status(p), "nlm-nav-item", () -> go(p));
            b.setMaxWidth(Double.MAX_VALUE);
            b.setAlignment(Pos.CENTER_LEFT);
            if (p == page) b.getStyleClass().add("nlm-nav-active");
            if (p == Page.LOG) nav.getChildren().add(new Separator());
            nav.getChildren().add(b);
        }
    }

    private String status(Page p) {
        return switch (p) {
            case VEHICLE -> core.phase.get().ordinal() > Phase.SETUP.ordinal() ? "  ✔" : "";
            case SETUP -> core.prepared() && core.phase.get() != Phase.PREP ? "  ✔" : "";
            case MEASURE -> core.phase.get() == Phase.RESULT ? "  ✔" : "";
            case HORN -> !core.hornTest ? "  (off)" : Double.isNaN(core.hornLmax) ? "" : core.hornOk() ? "  ✔" : "  ✘";
            default -> "";
        };
    }

    private void go(Page p) {
        if (core.phase.get() == Phase.IDLE && p != Page.ORDERS && p != Page.LOG && p != Page.INSTRUMENT) { toast("Select a work order first"); return; }
        page = p;
        refresh();
    }

    private void primary() {
        switch (core.phase.get()) {
            case SETUP -> { core.prepare(); if (core.phase.get() == Phase.PREP) page = Page.SETUP; }
            case PREP -> {
                if (Double.isNaN(core.calStart) || Math.abs(core.calStart - NoiseCore.CAL_LEVEL) > 0.5) core.calibrate();
                else if (Double.isNaN(core.bgLevel) || !core.bgAccepted) core.measureBackground();
                else { core.startMeasurement(); if (core.phase.get() == Phase.RUN) page = Page.MEASURE; }
            }
            case DECISION -> core.confirm();
            case RESULT -> core.post(null);
            default -> { }
        }
        refresh();
    }

    public boolean handleKey(KeyEvent e) {
        if (e.getTarget() instanceof TextInputControl) return false;
        boolean press = e.getEventType() == KeyEvent.KEY_PRESSED;
        KeyCode k = e.getCode();
        if (k == KeyCode.H) { if (press) { core.sound(true); } else core.sound(false); return true; }
        if (!press) return false;
        switch (k) {
            case UP -> core.setThrottle(core.throttle + 0.04);
            case DOWN -> core.setThrottle(core.throttle - 0.04);
            case PAGE_DOWN -> core.setThrottle(0);
            case SPACE -> core.release();
            case E -> core.startEngine();
            case ENTER, F10 -> primary();
            case ESCAPE -> stop();
            default -> { return false; }
        }
        return true;
    }

    private void refresh() {
        live.clear();
        Phase ph = core.phase.get();
        if (ph != lastPhase) {
            switch (ph) {
                case IDLE -> { if (page != Page.LOG && page != Page.INSTRUMENT) page = Page.ORDERS; }
                case SETUP -> page = Page.VEHICLE;
                case PREP -> { if (lastPhase != Phase.DECISION) page = Page.SETUP; }
                case RESULT -> page = Page.RESULT;
                default -> { }
            }
        }
        if (ph == Phase.RUN || ph == Phase.DECISION) {
            Stage s = core.stage.get();
            Decision d = core.decision.get();
            if (d == Decision.HORN_POS || s == Stage.HORN) { if (page != Page.SPECTRUM) page = Page.HORN; }
            else if (d == Decision.CAL_DRIFT || d == Decision.BACKGROUND || s == Stage.CAL_END) page = Page.SETUP;
            else if (page != Page.SPECTRUM && page != Page.LOG) page = Page.MEASURE;
        }
        if (ph == Phase.IDLE && page != Page.LOG && page != Page.INSTRUMENT) page = Page.ORDERS;
        lastPhase = ph;
        Node n = switch (page) {
            case ORDERS -> card(orders());
            case VEHICLE -> scroll(card(new HBox(30, vehiclePanel(), referencePanel())));
            case SETUP -> scroll(setup());
            case MEASURE -> scroll(measure());
            case SPECTRUM -> scroll(card(spectrumPage()));
            case HORN -> scroll(card(hornPage()));
            case RESULT -> scroll(result());
            case LOG -> card(new VBox(10, h("Log"), logList(640)));
            case INSTRUMENT -> scroll(card(instrument()));
        };
        content.getChildren().setAll(n);
        renderNav();
        action.setText(switch (ph) {
            case IDLE -> "Select order";
            case SETUP -> "Set-up ▶";
            case PREP -> Double.isNaN(core.calStart) || Math.abs(core.calStart - NoiseCore.CAL_LEVEL) > 0.5 ? "Calibrate ▶"
                    : Double.isNaN(core.bgLevel) || !core.bgAccepted ? "Measure background ▶" : "▶ Start measurement";
            case RUN -> "measuring…";
            case DECISION -> "Confirm ▶";
            case RESULT -> core.job.get() == null ? "Finish" : "Send to DMS ▶";
        });
        action.setDisable(ph == Phase.IDLE || ph == Phase.RUN || core.busy() && ph == Phase.PREP);
        drawMeter();
    }

    // ------------------------------------------------------------------ docked sound level meter

    private Node meterPanel() {
        meter = new Canvas(300, 520);
        Label t = new Label("SOUND LEVEL METER");
        t.getStyleClass().add("nlm-nav-head");
        Label sub = new Label("Class 1 · A-weighted · time weighting F");
        sub.getStyleClass().add("nlm-muted");
        VBox v = new VBox(8, t, sub, meter);
        v.getStyleClass().add("nlm-meter");
        v.setPadding(new Insets(12));
        return v;
    }

    private void drawMeter() {
        if (meter == null) return;
        GraphicsContext g = meter.getGraphicsContext2D();
        double w = meter.getWidth(), h = meter.getHeight();
        g.setFill(Color.web("#263238"));
        g.fillRoundRect(0, 0, w, h, 22, 22);
        // LCD
        g.setFill(LCD);
        g.fillRoundRect(14, 14, w - 28, 196, 10, 10);
        g.setFill(LCD_INK);
        g.setFont(Font.font("Monospaced", FontWeight.BOLD, 11));
        g.setTextAlign(TextAlignment.LEFT);
        String mode = switch (core.stage.get()) {
            case CAL, CAL_END -> "CAL 94.0dB 1kHz";
            case BGN -> "BGN  10s  MAX";
            case HOLD -> "HOLD  MAX";
            case RELEASE -> "MAX HOLD";
            case HORN -> "HORN 7m MAX";
            default -> "LAF";
        };
        g.fillText("A  F  " + mode, 24, 32);
        g.setTextAlign(TextAlignment.RIGHT);
        g.fillText(core.laf > 130 ? "OVER" : core.laf < 30 ? "UNDER" : "30-130dB", w - 24, 32);
        g.setFont(Font.font("Monospaced", FontWeight.BOLD, 64));
        g.fillText(String.format(Locale.US, "%.1f", Math.max(30, core.laf)), w - 40, 104);
        g.setFont(Font.font("Monospaced", FontWeight.BOLD, 14));
        g.fillText("dB", w - 22, 104);
        // bargraph 30..130
        double bx = 24, by = 120, bw = w - 48, bh = 14;
        g.setStroke(LCD_INK);
        g.setLineWidth(1);
        g.strokeRect(bx, by, bw, bh);
        double frac = Math.max(0, Math.min(1, (core.laf - 30) / 100));
        for (int i = 0; i < (int) (frac * 50); i++) g.fillRect(bx + 2 + i * (bw - 4) / 50.0, by + 2, (bw - 4) / 50.0 - 1.2, bh - 4);
        g.setFont(Font.font("Monospaced", 9));
        g.setTextAlign(TextAlignment.CENTER);
        for (int d = 30; d <= 130; d += 20) g.fillText(String.valueOf(d), bx + (d - 30) / 100.0 * bw, by + bh + 11);
        // limit marker
        double lx = bx + (core.limit() - 30) / 100.0 * bw;
        if (core.phase.get() != Phase.IDLE) { g.setFill(Color.web("#8b1a1a")); g.fillPolygon(new double[]{lx - 4, lx + 4, lx}, new double[]{by - 6, by - 6, by}, 3); }
        g.setFill(LCD_INK);
        g.setFont(Font.font("Monospaced", FontWeight.BOLD, 13));
        g.setTextAlign(TextAlignment.LEFT);
        double mx = core.stage.get() == Stage.HOLD || core.stage.get() == Stage.RELEASE || core.stage.get() == Stage.HORN ? core.lmaxRun : core.runs.isEmpty() ? Double.NaN : core.runs.get(core.runs.size() - 1).lmax();
        g.fillText("MAX " + (Double.isNaN(mx) || mx <= 0 ? " --.-" : String.format(Locale.US, "%5.1f", mx)), 24, 168);
        g.setTextAlign(TextAlignment.RIGHT);
        g.fillText("LIM " + (core.phase.get() == Phase.IDLE ? "--" : NoiseCore.f0(core.limit())), w - 24, 168);
        g.setTextAlign(TextAlignment.LEFT);
        g.setFont(Font.font("Monospaced", 11));
        g.fillText("CAL " + (Double.isNaN(core.calStart) ? "--.-" : NoiseCore.f1(core.calStart)) + "  BGN " + (Double.isNaN(core.bgLevel) ? "--.-" : NoiseCore.f1(core.bgLevel)), 24, 194);
        // rpm
        double ry = 230;
        g.setFill(Color.web("#b0bec5"));
        g.setFont(Font.font("Arial", FontWeight.BOLD, 11));
        g.fillText("ENGINE SPEED · " + core.rpmSource.label.toUpperCase(), 16, ry);
        g.setFill(Color.WHITE);
        g.setFont(Font.font("Monospaced", FontWeight.BOLD, 40));
        g.setTextAlign(TextAlignment.RIGHT);
        g.fillText(NoiseCore.f0(core.rpm), w - 64, ry + 46);
        g.setFont(Font.font("Arial", 13));
        g.fillText("rpm", w - 22, ry + 46);
        double tx = 16, ty = ry + 62, tw = w - 32, th = 20, max = Math.max(core.ratedRpm * 1.15, 1000);
        g.setFill(Color.web("#37474f"));
        g.fillRoundRect(tx, ty, tw, th, 6, 6);
        if (core.phase.get() != Phase.IDLE) {
            double lo = core.target() * 0.95 / max * tw, hi = core.target() * 1.05 / max * tw;
            g.setFill(Color.web("#2e7d32"));
            g.fillRect(tx + lo, ty, hi - lo, th);
        }
        g.setFill(core.stage.get() == Stage.HOLD ? Color.web("#69f0ae") : Color.web("#ffb74d"));
        g.fillRoundRect(tx, ty + 6, Math.min(tw, core.rpm / max * tw), th - 12, 4, 4);
        g.setFill(Color.web("#b0bec5"));
        g.setFont(Font.font("Arial", 11));
        g.setTextAlign(TextAlignment.LEFT);
        g.fillText("target " + (core.phase.get() == Phase.IDLE ? "—" : NoiseCore.f0(core.target()) + " ±5 %") + "   throttle " + NoiseCore.f0(core.throttle * 100) + " %", tx, ty + th + 16);
        // stage + hold timer
        double sy = ry + 128;
        g.setFill(Color.WHITE);
        g.setFont(Font.font("Arial", FontWeight.BOLD, 15));
        g.fillText(switch (core.stage.get()) {
            case READY -> core.engineOn ? "Engine idling" : "Ready";
            case CAL -> "Calibration…";
            case BGN -> "Background " + NoiseCore.f0(Math.max(0, Math.min(10, core.stageT - 1.5))) + " / 10 s";
            case SETTLE -> "Idle — outlet " + core.outlet + " · reading " + core.runNo;
            case APPROACH -> "Raise engine speed";
            case HOLD -> "HOLD " + String.format(Locale.US, "%.1f", core.holdT) + " s";
            case RELEASE -> "Release — max hold";
            case PAUSE -> "Back to idle";
            case HORN -> core.horn ? "HORN" : "Sound the horn (H)";
            case CAL_END -> "Final calibration…";
            case DONE -> "Series finished";
        }, 16, sy);
        g.setFont(Font.font("Arial", 12));
        g.setFill(Color.web("#b0bec5"));
        g.fillText("Outlet " + core.outlet + "/" + core.outlets + " · valid readings " + core.valid(core.outlet).size() + "/" + core.runsPerOutlet, 16, sy + 22);
        double hb = Math.min(1, core.holdT / 1.0);
        g.setFill(Color.web("#37474f"));
        g.fillRoundRect(16, sy + 34, w - 32, 10, 5, 5);
        g.setFill(hb >= 1 ? Color.web("#69f0ae") : Color.web("#ffb74d"));
        if (core.stage.get() == Stage.HOLD) g.fillRoundRect(16, sy + 34, (w - 32) * hb, 10, 5, 5);
        g.setFill(Color.web("#78909c"));
        g.setFont(Font.font("Arial", 10));
        g.fillText("hold ≥ 1 s within ±5 %, then release rapidly", 16, sy + 60);
    }

    // ------------------------------------------------------------------ pages

    private Node orders() {
        TableView<OilJob> t = new TableView<>(core.jobs);
        t.getStyleClass().add("nlm-table");
        JobSelection.keep(t.getSelectionModel(), core.jobs);
        t.getColumns().add(col("Order", OilJob::orderNo, 95));
        t.getColumns().add(col("Job", j -> j.description() == null || j.description().isBlank() ? "Noise Level" : j.description(), 110));
        t.getColumns().add(col("Licence plate", OilJob::plate, 100));
        t.getColumns().add(col("Vehicle", OilJob::model, 160));
        t.getColumns().add(col("VIN", OilJob::vin, 160));
        t.getColumns().add(col("Customer", OilJob::owner, 150));
        t.getColumns().add(col("Date", OilJob::date, 90));
        t.getColumns().add(col("Status", j -> switch (j.state()) {
            case NEW -> "waiting";
            case MINE -> "on this station";
            case TAKEN -> "on " + nz(j.takenBy());
            case DONE -> "done (" + nz(j.takenBy()) + ")";
        }, 120));
        t.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        t.setPlaceholder(new Label("No noise-test jobs in the work orders"));
        VBox.setVgrow(t, Priority.ALWAYS);
        Button go = btn("Start noise test ▶", "nlm-primary", () -> {
            OilJob j = t.getSelectionModel().getSelectedItem();
            if (j == null) { toast("Select a work order"); return; }
            core.select(j);
        });
        t.setRowFactory(tv -> {
            TableRow<OilJob> row = new TableRow<>();
            row.setOnMouseClicked(e -> { if (e.getClickCount() == 2 && !row.isEmpty()) go.fire(); });
            return row;
        });
        HBox bar = new HBox(10, h("Work orders · Noise Level (AWNTXNL000)"), grow(), btn("Refresh", "nlm-ghost", core::refreshNow),
                btn("Without order", "nlm-ghost", core::manual), go);
        bar.setAlignment(Pos.CENTER_LEFT);
        return new VBox(12, bar, t);
    }

    private Node vehiclePanel() {
        GridPane g = grid();
        int r = 0;
        g.addRow(r++, key("Vehicle"), td(core.make + " " + core.variant + " · " + core.year));
        g.addRow(r++, key("VIN"), td(core.vin));
        g.addRow(r++, key("Engine"), td(core.fuel + (core.turbo && !core.diesel ? " turbo" : "") + " · " + core.cylinders + " cyl." + (core.engineCode.isBlank() ? "" : " · " + core.engineCode)
                + " · " + NoiseCore.f0(core.ratedKw) + " kW"));
        g.addRow(r++, key("Idle speed"), td(NoiseCore.f0(core.idleRpm) + " rpm"));
        boolean edit = core.phase.get() == Phase.SETUP;
        Spinner<Double> s = spin(2500, 9500, core.ratedRpm, 100, edit);
        s.valueProperty().addListener((o, a, b) -> core.setRated(b));
        g.addRow(r++, key("Rated engine speed S"), new HBox(8, s, key("rpm (speed at max. power)")));
        ComboBox<Integer> out = new ComboBox<>(FXCollections.observableArrayList(1, 2));
        out.setValue(core.outlets);
        out.setDisable(!edit);
        out.valueProperty().addListener((o, a, b) -> { if (b != null) core.setOutlets(b); });
        g.addRow(r++, key("Exhaust outlets"), new HBox(8, out, key("2 = separate outlets > 0.3 m apart, each is measured")));
        ComboBox<Outlet> ot = new ComboBox<>(FXCollections.observableArrayList(Outlet.values()));
        ot.setValue(core.outletType);
        ot.setConverter(conv(x -> x.label));
        ot.setDisable(!edit);
        ot.valueProperty().addListener((o, a, b) -> { if (b != null) core.setOutletType(b); });
        g.addRow(r++, key("Outlet direction"), ot);
        Spinner<Double> oh = spin(0.1, 3.5, core.outletHeight, 0.01, edit);
        oh.valueProperty().addListener((o, a, b) -> core.setOutletHeight(b));
        g.addRow(r++, key("Outlet height"), new HBox(8, oh, key("m (microphone at outlet height, ≥ 0.2 m)")));
        ComboBox<RpmSource> rs = new ComboBox<>(FXCollections.observableArrayList(RpmSource.values()));
        rs.setValue(core.rpmSource);
        rs.setConverter(conv(x -> x.label));
        rs.valueProperty().addListener((o, a, b) -> { if (b != null) core.setRpmSource(b); });
        g.addRow(r, key("Engine speed source"), rs);
        return new VBox(12, h("Vehicle data"), g);
    }

    private Node referencePanel() {
        boolean edit = core.phase.get() == Phase.SETUP;
        GridPane g = grid();
        int r = 0;
        CheckBox papers = new CheckBox("Reference from the registration certificate (fields U.1 / U.2)");
        papers.setSelected(core.refFromPapers);
        papers.setDisable(!edit);
        papers.setMinWidth(Region.USE_PREF_SIZE);
        papers.selectedProperty().addListener((o, a, b) -> core.setRefFromPapers(b));
        Spinner<Double> u1 = spin(50, 120, core.refLevel, 1, edit);
        Spinner<Double> u2 = spin(600, 9000, core.refRpm, 50, edit && core.refFromPapers);
        u1.valueProperty().addListener((o, a, b) -> core.setReference(b, u2.getValue()));
        u2.valueProperty().addListener((o, a, b) -> core.setReference(u1.getValue(), b));
        g.addRow(r++, key("U.1  stationary noise"), new HBox(8, u1, key("dB(A)")));
        g.addRow(r++, key("U.2  at engine speed"), new HBox(8, u2, key("rpm")));
        g.addRow(r++, key("Target engine speed"), value(NoiseCore.f0(core.target()) + " rpm  (±5 %:  " + NoiseCore.f0(core.target() * 0.95) + " … " + NoiseCore.f0(core.target() * 1.05) + ")"));
        g.addRow(r++, key("Limit"), value("U.1 + 5 dB(A) = " + NoiseCore.f0(core.limit()) + " dB(A)"));
        g.addRow(r, key("Background must be ≤"), value(NoiseCore.f0(core.refLevel - 10) + " dB(A)  (≥ 10 dB below U.1)"));
        CheckBox horn = new CheckBox("Horn check (UN R28: 93 … 112 dB(A) at 7 m)");
        horn.setSelected(core.hornTest);
        horn.setMinWidth(Region.USE_PREF_SIZE);
        horn.selectedProperty().addListener((o, a, b) -> core.setHornTest(b));
        VBox rule = new VBox(4, section("Target engine speed rule (M / N vehicles)"),
                td("S ≤ 5000 rpm  →  ¾ · S"), td("5000 < S < 7500 rpm  →  3750 rpm"), td("S ≥ 7500 rpm  →  ½ · S"),
                key("Without U.2 the target is calculated from S = " + NoiseCore.f0(core.ratedRpm) + " rpm → " + NoiseCore.f0(NoiseCore.targetRpm(core.ratedRpm)) + " rpm"));
        return new VBox(12, h("Reference values & programme"), papers, g, rule, section("Programme"), td("✔  Stationary exhaust noise (near field 0.5 m) · " + core.runsPerOutlet
                + " readings per outlet"), horn);
    }

    private Node setup() {
        VBox cal = new VBox(8, h("Field calibration"), wrapKey("Acoustic calibrator 94.0 dB · 1 kHz on the microphone (before and after the series)"));
        GridPane cg = grid();
        cg.addRow(0, key("Reading before series"), okValue(core.calStart, Math.abs(core.calStart - NoiseCore.CAL_LEVEL) <= 0.5, " dB"));
        cg.addRow(1, key("Reading after series"), Double.isNaN(core.calEnd) ? td("after the measurement") : okValue(core.calEnd, core.calValid(), " dB"));
        cg.addRow(2, key("Allowed deviation"), td("±0.5 dB (before) · ≤ 0.5 dB drift (after)"));
        cal.getChildren().addAll(cg, new HBox(10, btn("Calibrate", "nlm-ghost", core::calibrate), core.calAdjusted ? okLabel("sensitivity adjusted") : new Label()));
        if (core.decision.get() == Decision.CAL_DRIFT) cal.getChildren().add(1, decisionPanel());

        VBox bgn = new VBox(8, h("Background noise"), key("10 s, engine off, same microphone position — maximum LAF"));
        GridPane bg = grid();
        bg.addRow(0, key("Background"), Double.isNaN(core.bgLevel) ? td("not measured") : okValue(core.bgLevel, core.bgDiff() >= 10, " dB(A)"));
        bg.addRow(1, key("Below U.1"), td(Double.isNaN(core.bgLevel) ? "≥ 10 dB required" : NoiseCore.f1(core.bgDiff()) + " dB" + (core.bgIndicative ? "  (accepted — indicative)" : "")));
        bg.addRow(2, key("Correction"), td(Double.isNaN(core.bgLevel) ? "—" : NoiseCore.f1(NoiseCore.correction(core.bgDiff())) + " dB"));
        GridPane tab = grid();
        tab.addRow(0, th("Difference dB"), th("10"), th("11"), th("12"), th("13"), th("14"), th("≥ 15"));
        tab.addRow(1, th("Correction dB"), td("0.5"), td("0.4"), td("0.3"), td("0.2"), td("0.1"), td("0.0"));
        bgn.getChildren().addAll(bg, tab, btn("Measure background", "nlm-ghost", core::measureBackground));
        if (core.decision.get() == Decision.BACKGROUND) bgn.getChildren().add(1, decisionPanel());
        Label bgLive = value("");
        live.add(() -> bgLive.setText(core.stage.get() == Stage.BGN ? "measuring " + NoiseCore.f0(Math.max(0, core.stageT - 1.5)) + " / 10 s · LAF " + NoiseCore.f1(core.laf) + " dB(A)" : ""));
        bgn.getChildren().add(bgLive);

        VBox chk = new VBox(6, h("Preparation checklist"));
        chk.getChildren().addAll(cb("warm", "Engine at operating temperature", core.warm), cb("neutral", "Neutral / P, parking brake applied, wheels chocked", core.neutral),
                cb("aux", "Auxiliaries off (A/C, blower, radio); bonnet closed", core.auxOff),
                cb("mic", "Microphone 0.5 m from the outlet, 45° to the flow axis, at outlet height", core.micPlaced),
                cb("windscreen", "Wind screen on the microphone", core.windscreen),
                cb("zone", "No reflecting objects / persons within 3 m (operator behind the microphone)", core.clearZone));
        VBox left = new VBox(14, card(cal), card(bgn), card(chk));
        if (core.stage.get() == Stage.CAL_END) left.getChildren().add(0, card(new VBox(6, h("Final calibration check"), td("Calibrator on the microphone — reading …"))));
        left.setPrefWidth(500);
        left.setMinWidth(500);
        VBox right = new VBox(10, h("Set-up · microphone at the exhaust outlet"), car3d(), wrapKey("Distance 0.5 m · angle 45° ±5° to the outlet axis · height = outlet height (≥ 0.2 m)"),
                wrapKey("Side exit: 45° to the outlet axis, away from the vehicle; vertical outlet: microphone at outlet height, 0.5 m"));
        HBox.setHgrow(right, Priority.ALWAYS);
        return new HBox(14, left, card(right));
    }

    private Node measure() {
        VBox v = new VBox(12);
        if (core.decision.get() != Decision.NONE) v.getChildren().add(card(decisionPanel()));
        Canvas c = new Canvas(610, 280);
        Runnable draw = () -> drawHistory(c);
        live.add(draw);
        draw.run();
        VBox chart = card(new VBox(8, new HBox(10, h("Level / engine speed · last 20 s"), grow(), legend(TEAL, "LAF dB(A)"), legend(AMBER, "Engine speed")), c));
        VBox drv = card(driver());
        drv.setPrefWidth(330);
        drv.setMinWidth(330);
        v.getChildren().addAll(new HBox(12, chart, drv), card(new VBox(8, h("Live level at the outlet"), car3d())), card(readings()));
        return v;
    }

    private final com.workshopnet.wn.CarPanel car3d = new com.workshopnet.wn.CarPanel(430, 330);

    /** Vehicle photo from behind: exhaust outlet(s) with the live level, microphone 0.5 m / 45° at outlet height. */
    private Node car3d() {
        car3d.vehicle(core.make, core.variant + "|" + core.year, core.vBody, core.vWheelbase, core.vColor, core.outlets);
        car3d.clearMarkers();
        for (int o = 0; o < core.outlets; o++) car3d.marker("EX" + o, o == 0 ? "EXHAUST" : "EXHAUST_2", TEAL, "Outlet " + (o + 1), false);
        car3d.setMicrophone(true, core.micPlaced);
        Runnable upd = () -> {
            for (int o = 0; o < core.outlets; o++) {
                boolean run = core.phase.get() == Phase.RUN || core.phase.get() == Phase.DECISION;
                double mx = core.outletMax(o + 1);
                String t = run && o + 1 == core.outlet ? String.format(java.util.Locale.US, "Outlet %d · LAF %.1f dB(A) · %.0f 1/min", o + 1, core.laf, core.rpm)
                        : !Double.isNaN(mx) ? String.format(java.util.Locale.US, "Outlet %d · max %.1f dB(A)", o + 1, mx) : "Outlet " + (o + 1);
                car3d.markerText("EX" + o, t);
                car3d.markerColor("EX" + o, !Double.isNaN(mx) ? (mx - core.corr() <= core.limit() ? GREEN_OK : RED) : run ? TEAL : GREY_N);
            }
            car3d.setMicrophone(true, core.micPlaced);
        };
        upd.run();
        live.add(upd);
        car3d.legend("within limit", GREEN_OK, "over limit", RED, "measuring", TEAL, "microphone not confirmed", AMBER);
        return car3d;
    }

    private static final Color GREEN_OK = Color.web("#2f9e44"), GREY_N = Color.web("#9aa7b4");

    private Node driver() {
        ProgressBar thr = new ProgressBar(core.throttle);
        thr.setPrefWidth(160);
        Label thv = value("");
        live.add(() -> { thr.setProgress(core.throttle); thv.setText(NoiseCore.f0(core.throttle * 100) + " %"); });
        HBox tb = new HBox(8, key("Throttle"), thr, thv);
        tb.setAlignment(Pos.CENTER_LEFT);
        Button eng = btn(core.engineOn ? "Engine running" : "Start engine (E)", "nlm-ghost", core::startEngine);
        eng.setDisable(core.engineOn);
        HBox b = new HBox(8, btn("−", "nlm-ghost", () -> core.setThrottle(core.throttle - 0.05)), btn("+", "nlm-ghost", () -> core.setThrottle(core.throttle + 0.05)),
                btn("Release (Space)", "nlm-ghost", core::release));
        Label st = key("");
        live.add(() -> st.setText("Stage: " + core.stage.get() + (core.assist.get() ? " · assist drives the throttle" : " · manual throttle")));
        return new VBox(10, h("Engine control"), tb, b, eng, st,
                narrow("Procedure: idle → raise to the target speed → hold ≥ 1 s within ±5 % → release the throttle rapidly. The maximum LAF during hold and deceleration is the reading."));
    }

    private Node readings() {
        VBox v = new VBox(8, h("Readings"));
        GridPane g = grid();
        g.addRow(0, th("Outlet"), th("Reading"), th("Engine speed during hold"), th("Hold"), th("LAFmax"), th("Status"));
        int r = 1;
        for (Run x : core.runs) {
            Label st = new Label(x.valid() ? "valid" : "invalid — " + x.note());
            st.getStyleClass().add(x.valid() ? "nlm-ok" : "nlm-bad");
            g.addRow(r++, td(String.valueOf(x.outlet())), td(String.valueOf(x.no())), td(NoiseCore.f0(x.rpmMin()) + " … " + NoiseCore.f0(x.rpmMax()) + " rpm"),
                    td(String.format(Locale.US, "%.1f s", x.holdS())), x.valid() ? value(NoiseCore.f1(x.lmax()) + " dB(A)") : td(x.lmax() > 0 ? NoiseCore.f1(x.lmax()) : "—"), st);
        }
        if (core.runs.isEmpty()) g.addRow(1, key("No readings yet"));
        v.getChildren().add(g);
        for (int o = 1; o <= core.outlets; o++) {
            List<Run> acc = core.accepted(o);
            if (acc.isEmpty()) continue;
            double sp = NoiseCore.spread(acc);
            Label l = new Label("Outlet " + o + ": accepted " + acc.size() + " · highest " + NoiseCore.f1(core.outletMax(o)) + " dB(A) · spread " + NoiseCore.f1(sp) + " dB "
                    + (sp <= 2 ? "(≤ 2 dB)" : "(> 2 dB — additional reading)"));
            l.getStyleClass().add(sp <= 2 ? "nlm-ok" : "nlm-warn");
            v.getChildren().add(l);
        }
        return v;
    }

    private Node spectrumPage() {
        Canvas c = new Canvas(900, 380);
        Runnable draw = () -> drawSpectrum(c);
        live.add(draw);
        draw.run();
        Label dom = value("");
        live.add(() -> dom.setText("Dominant band " + fmtHz(core.dominantBand()) + " · LAF " + NoiseCore.f1(core.laf) + " dB(A) · firing frequency "
                + NoiseCore.f0(core.rpm / 60 * core.cylinders / 2) + " Hz"));
        GridPane g = grid();
        g.addRow(0, th("Pattern"), th("Typical cause"));
        g.addRow(1, td("Peak at firing frequency and 2nd / 3rd harmonic"), td("Normal exhaust pulsation"));
        g.addRow(2, td("Raised 63 … 250 Hz (boom)"), td("Rear silencer defective, absorption packing blown out"));
        g.addRow(3, td("Raised 2 … 6 kHz (hiss)"), td("Exhaust leak at joints, gaskets, flex pipe, cracked manifold"));
        g.addRow(4, td("Raised 80 … 400 Hz"), td("Sport / aftermarket silencer"));
        return new VBox(12, new HBox(10, h("1/3-octave spectrum · A-weighted · live"), grow(), dom), c, section("Diagnosis guide"), g);
    }

    private Node hornPage() {
        VBox v = new VBox(12, h("Horn check · UN R28"));
        if (core.decision.get() == Decision.HORN_POS) v.getChildren().add(decisionPanel());
        Canvas c = new Canvas(700, 220);
        drawHornDiagram(c);
        GridPane g = grid();
        g.addRow(0, key("Microphone"), td("7 m in front of the vehicle, height 0.5 … 1.5 m, axis towards the vehicle"));
        g.addRow(1, key("Required"), td("93 … 112 dB(A) (maximum LAF while the horn sounds)"));
        g.addRow(2, key("Measured"), Double.isNaN(core.hornLmax) ? td(core.hornTest ? "pending" : "deselected") : okValue(core.hornLmax, core.hornOk(), " dB(A)"));
        Button hb = new Button("Hold to sound the horn (H)");
        hb.getStyleClass().add("nlm-primary");
        hb.setOnMousePressed(e -> core.sound(true));
        hb.setOnMouseReleased(e -> core.sound(false));
        hb.setFocusTraversable(false);
        hb.setDisable(core.stage.get() != Stage.HORN);
        v.getChildren().addAll(c, g, new HBox(10, hb, btn("Skip horn check", "nlm-ghost", core::skipHorn)));
        return v;
    }

    private Node result() {
        boolean ok = core.passed();
        Label verdict = new Label(ok ? "✔  Noise test OK" : "✘  Noise test NOT OK");
        verdict.getStyleClass().addAll("nlm-verdict", ok ? "nlm-verdict-ok" : "nlm-verdict-bad");
        verdict.setMaxWidth(Double.MAX_VALUE);
        boolean noOrder = core.job.get() == null;
        HBox b = new HBox(10, btn(noOrder ? "Finish (no work order)" : "Send protocol to DMS", "nlm-primary", () -> core.post(null)),
                btn("Print", "nlm-ghost", () -> toast("Protocol printed (" + core.runs.size() + " readings)")), btn("Discard", "nlm-ghost", core::cancel));
        GridPane g = grid();
        int r = 0;
        g.addRow(r++, th("Value"), th("Measured"), th("Reference / limit"));
        g.addRow(r++, key("Stationary noise (corrected)"), okValue(core.result(), core.noiseOk(), " dB(A)"), td("U.1 " + NoiseCore.f0(core.refLevel) + " + 5 = " + NoiseCore.f0(core.limit()) + " dB(A)"));
        g.addRow(r++, key("Highest reading / correction"), td(NoiseCore.f1(core.measured()) + " dB(A) − " + NoiseCore.f1(core.corr()) + " dB"), td("background " + NoiseCore.f1(core.bgLevel) + " dB(A)"));
        g.addRow(r++, key("Engine speed"), td(NoiseCore.f0(core.target()) + " rpm ±5 %"), td("U.2 " + NoiseCore.f0(core.refRpm) + " rpm"));
        for (int o = 1; o <= core.outlets; o++)
            g.addRow(r++, key("Outlet " + o), td(core.accepted(o).stream().map(x -> NoiseCore.f1(x.lmax())).reduce((a, x) -> a + " · " + x).orElse("—")),
                    td("spread " + NoiseCore.f1(NoiseCore.spread(core.accepted(o))) + " dB (≤ 2)"));
        g.addRow(r++, key("Calibration"), okLabel2(NoiseCore.f1(core.calStart) + " → " + NoiseCore.f1(core.calEnd) + " dB", core.calValid()), td("drift ≤ 0.5 dB"));
        if (core.hornTest) g.addRow(r++, key("Horn at 7 m"), okValue(core.hornLmax, core.hornOk(), " dB(A)"), td("93 … 112 dB(A)"));
        g.addRow(r++, key("Dominant band (hold)"), td(fmtHz(core.lastDominant)), td(""));
        Label dg = wrap(core.diagnosis());
        dg.setMaxWidth(520);
        g.addRow(r, key("Diagnosis"), dg, td(""));
        VBox top = card(new VBox(14, verdict, b, h("Result sheet"), g));
        Canvas c = new Canvas(420, 280);
        drawResultBars(c);
        VBox chart = card(new VBox(10, h("Readings vs limit"), c));
        chart.setMinWidth(450);
        chart.setMaxWidth(480);
        return new VBox(14, top, card(readings()), chart);
    }

    private Node instrument() {
        GridPane g = grid();
        int r = 0;
        g.addRow(r++, key("Sound level meter"), td("Workshop-Net SLM-1 · " + core.slm));
        g.addRow(r++, key("Measuring range"), td("30 … 130 dB(A) · F / S / I · Lmax hold · 1/3-octave 25 Hz … 10 kHz"));
        g.addRow(r++, key("Microphone"), td("½\" prepolarised free-field · S/N 24117 · wind screen 90 mm"));
        g.addRow(r++, key("Calibrator"), td("Class 1 · 94.0 / 114.0 dB at 1 kHz · S/N C-30981"));
        g.addRow(r++, key("Lab verification"), td("2026-03-12 · next 2027-03 (annual)"));
        g.addRow(r++, key("Engine speed"), td(core.rpmSource.label + " · accuracy ±2 %"));
        g.addRow(r++, key("Station"), td(core.sync.dLoc() + " · " + core.model));
        g.addRow(r++, key("Test series on this station"), td(String.valueOf(core.series)));
        Slider s = new Slider(0.5, 4, core.speed.get());
        s.setPrefWidth(200);
        s.setOnMouseReleased(e -> core.speed.set(Math.round(s.getValue() * 2) / 2.0));
        g.addRow(r, key("Simulation speed"), s);
        return new VBox(12, h("Instrument & station"), g);
    }

    // ------------------------------------------------------------------ decisions

    private Node decisionPanel() {
        VBox v = new VBox(8);
        v.getStyleClass().add("nlm-alert");
        switch (core.decision.get()) {
            case CAL_DRIFT -> v.getChildren().addAll(h("⚠ Calibration deviation"), wrap(core.prompt.get()),
                    new HBox(10, btn("Adjust sensitivity and repeat", "nlm-primary", core::adjustSensitivity)));
            case BACKGROUND -> v.getChildren().addAll(h("⚠ Background noise too high"), wrap(core.prompt.get()),
                    wrap("Typical sources: compressor, impact wrench, running engines, open hall door / traffic."),
                    new HBox(10, btn("Noise source off — repeat", "nlm-primary", core::repeatBackground), btn("Continue (indicative result)", "nlm-ghost", core::acceptBackground)));
            case RPM_OUT -> v.getChildren().addAll(h("⚠ Reading invalid"), wrap(core.prompt.get()), new HBox(10, btn("Repeat reading", "nlm-primary", core::confirm)));
            case SPREAD -> v.getChildren().addAll(h("⚠ Readings differ by more than 2 dB"), wrap(core.prompt.get()),
                    wrap("Check for rattling heat shields / loose parts, keep the microphone and the operator position unchanged."),
                    new HBox(10, btn("Additional reading", "nlm-primary", core::confirm)));
            case MIC_MOVE -> v.getChildren().addAll(h("Next exhaust outlet"), wrap(core.prompt.get()), new HBox(10, btn("Microphone positioned", "nlm-primary", core::confirm)));
            case HORN_POS -> v.getChildren().addAll(h("Horn check"), wrap(core.prompt.get()),
                    new HBox(10, btn("Microphone at 7 m", "nlm-primary", core::confirm), btn("Skip horn check", "nlm-ghost", core::skipHorn)));
            default -> { }
        }
        return v;
    }

    // ------------------------------------------------------------------ drawings

    private void drawHistory(Canvas c) {
        GraphicsContext g = c.getGraphicsContext2D();
        double w = c.getWidth(), h = c.getHeight(), l = 46, rgt = 56, t = 10, b = 26, pw = w - l - rgt, ph = h - t - b;
        g.setFill(Color.WHITE);
        g.fillRect(0, 0, w, h);
        double lo = 40, hi = 110, rmax = Math.max(core.ratedRpm * 1.15, 1000);
        g.setStroke(GRID);
        g.setLineWidth(1);
        g.setFont(Font.font("Arial", 10));
        for (int d = 40; d <= 110; d += 10) {
            double y = t + ph - (d - lo) / (hi - lo) * ph;
            g.strokeLine(l, y, l + pw, y);
            g.setFill(TEAL);
            g.setTextAlign(TextAlignment.RIGHT);
            g.fillText(String.valueOf(d), l - 6, y + 3);
        }
        g.setFill(AMBER);
        g.setTextAlign(TextAlignment.LEFT);
        for (int k = 0; k <= 4; k++) g.fillText(NoiseCore.f0(rmax * k / 4), l + pw + 6, t + ph - k / 4.0 * ph + 3);
        g.setFill(Color.web("#78909c"));
        g.setTextAlign(TextAlignment.CENTER);
        for (int s = 0; s <= 20; s += 5) g.fillText("-" + (20 - s) + " s", l + s / 20.0 * pw, h - 8);
        if (core.phase.get() != Phase.IDLE) {
            double y1 = t + ph - core.target() * 1.05 / rmax * ph, y2 = t + ph - core.target() * 0.95 / rmax * ph;
            g.setFill(Color.web("#fff3e0"));
            g.fillRect(l, y1, pw, y2 - y1);
            double ly = t + ph - (core.limit() - lo) / (hi - lo) * ph;
            g.setStroke(RED);
            g.setLineDashes(6, 4);
            g.strokeLine(l, ly, l + pw, ly);
            g.setLineDashes();
            g.setFill(RED);
            g.setTextAlign(TextAlignment.LEFT);
            g.fillText("limit U.1+5 = " + NoiseCore.f0(core.limit()) + " dB(A)", l + 6, ly - 4);
            if (!Double.isNaN(core.bgLevel)) {
                double by = t + ph - (core.bgLevel - lo) / (hi - lo) * ph;
                g.setStroke(Color.web("#90a4ae"));
                g.setLineDashes(2, 4);
                g.strokeLine(l, by, l + pw, by);
                g.setLineDashes();
                g.setFill(Color.web("#78909c"));
                g.fillText("background " + NoiseCore.f1(core.bgLevel), l + 6, by - 4);
            }
        }
        List<double[]> hs = List.copyOf(core.history);
        if (hs.size() < 2) return;
        double t0 = core.simT - 20;
        g.setLineWidth(2);
        g.setStroke(AMBER);
        g.beginPath();
        boolean first = true;
        for (double[] p : hs) {
            double x = l + (p[0] - t0) / 20 * pw, y = t + ph - Math.min(1, p[2] / rmax) * ph;
            if (first) { g.moveTo(x, y); first = false; } else g.lineTo(x, y);
        }
        g.stroke();
        g.setStroke(TEAL);
        g.beginPath();
        first = true;
        for (double[] p : hs) {
            double x = l + (p[0] - t0) / 20 * pw, y = t + ph - Math.max(0, Math.min(1, (p[1] - lo) / (hi - lo))) * ph;
            if (first) { g.moveTo(x, y); first = false; } else g.lineTo(x, y);
        }
        g.stroke();
        if (core.lmaxRun > 0 && (core.stage.get() == Stage.HOLD || core.stage.get() == Stage.RELEASE)) {
            double my = t + ph - (core.lmaxRun - lo) / (hi - lo) * ph;
            g.setFill(TEAL);
            g.fillText("MAX " + NoiseCore.f1(core.lmaxRun), l + pw - 70, my - 5);
            g.fillOval(l + pw - 4, my - 4, 8, 8);
        }
    }

    private void drawSpectrum(Canvas c) {
        GraphicsContext g = c.getGraphicsContext2D();
        double w = c.getWidth(), h = c.getHeight(), l = 46, t = 14, b = 40, pw = w - l - 14, ph = h - t - b;
        g.setFill(Color.WHITE);
        g.fillRect(0, 0, w, h);
        double lo = 10, hi = 110;
        g.setStroke(GRID);
        g.setFont(Font.font("Arial", 10));
        for (int d = 10; d <= 110; d += 10) {
            double y = t + ph - (d - lo) / (hi - lo) * ph;
            g.strokeLine(l, y, l + pw, y);
            g.setFill(Color.web("#78909c"));
            g.setTextAlign(TextAlignment.RIGHT);
            g.fillText(String.valueOf(d), l - 6, y + 3);
        }
        double[] s = core.spectrum();
        int n = s.length;
        double bw = pw / (n + 1);
        double fire = core.rpm / 60 * core.cylinders / 2;
        int dom = 0;
        for (int i = 1; i < n; i++) if (s[i] > s[dom]) dom = i;
        for (int i = 0; i < n; i++) {
            double x = l + i * bw + 3, y = t + ph - Math.max(0, (s[i] - lo) / (hi - lo)) * ph;
            double f = NoiseCore.BANDS[i];
            g.setFill(f >= 1600 && f <= 6300 ? Color.web("#26a69a") : f >= 50 && f <= 250 ? Color.web("#00796b") : TEAL);
            if (i == dom) g.setFill(Color.web("#ef6c00"));
            g.fillRect(x, y, bw - 4, t + ph - y);
            g.setFill(Color.web("#546e7a"));
            g.setTextAlign(TextAlignment.CENTER);
            g.save();
            g.translate(x + bw / 2 - 2, h - b + 14);
            g.fillText(fmtHz(f).replace(" Hz", "").replace(" kHz", "k"), 0, 0);
            g.restore();
        }
        // overall A
        double y = t + ph - (core.laf - lo) / (hi - lo) * ph;
        g.setFill(INK);
        g.fillRect(l + n * bw + 4, y, bw - 6, t + ph - y);
        g.setTextAlign(TextAlignment.CENTER);
        g.fillText("A", l + n * bw + bw / 2, h - b + 14);
        if (fire > 20) {
            double fx = l + (Math.log(fire / 25) / Math.log(2) * 3) * bw + bw / 2;
            g.setStroke(RED);
            g.setLineDashes(4, 4);
            g.strokeLine(fx, t, fx, t + ph);
            g.setLineDashes();
            g.setFill(RED);
            g.setTextAlign(TextAlignment.LEFT);
            g.fillText("firing " + NoiseCore.f0(fire) + " Hz", fx + 4, t + 12);
        }
        g.setFill(Color.web("#546e7a"));
        g.setTextAlign(TextAlignment.LEFT);
        g.setTextBaseline(VPos.BASELINE);
        g.fillText("dB(A) per 1/3-octave band · Hz", l, h - 6);
    }

    private Canvas micDiagram(double w, double h) {
        Canvas c = new Canvas(w, h);
        GraphicsContext g = c.getGraphicsContext2D();
        g.setFill(Color.web("#f5f8f9"));
        g.fillRect(0, 0, w, h);
        // car rear (top view): body
        double cx = w / 2, bodyW = 210, bodyTop = 20, bodyBottom = 190;
        g.setFill(Color.web("#cfd8dc"));
        g.fillRoundRect(cx - bodyW / 2, bodyTop, bodyW, bodyBottom - bodyTop, 40, 40);
        g.setFill(Color.web("#90a4ae"));
        g.fillRoundRect(cx - bodyW / 2 + 30, bodyTop + 40, bodyW - 60, 70, 20, 20);
        g.setFill(INK);
        g.setFont(Font.font("Arial", FontWeight.BOLD, 12));
        g.setTextAlign(TextAlignment.CENTER);
        g.fillText("VEHICLE (rear)", cx, bodyTop + 135);
        // 3 m clear zone arc (scaled 0.5 m = 90 px -> 3 m would be too big; indicate text)
        double scale = 160; // px per metre
        int n = core.outlets;
        for (int o = 1; o <= n; o++) {
            double ox = n == 1 ? cx - 20 : (o == 1 ? cx - 70 : cx + 70), oy = bodyBottom;
            boolean act = o == core.outlet;
            g.setFill(act ? Color.web("#455a64") : Color.web("#90a4ae"));
            g.fillRoundRect(ox - 12, oy - 10, 24, 24, 8, 8);
            // flow axis
            g.setStroke(Color.web("#90a4ae"));
            g.setLineDashes(5, 5);
            g.strokeLine(ox, oy + 14, ox, oy + 0.75 * scale + 30);
            g.setLineDashes();
            if (act) {
                double sgn = n == 2 && o == 1 ? -1 : 1;
                double mx = ox + sgn * Math.sin(Math.toRadians(45)) * 0.5 * scale, my = oy + 14 + Math.cos(Math.toRadians(45)) * 0.5 * scale;
                g.setStroke(TEAL);
                g.setLineWidth(2);
                g.strokeLine(ox, oy + 14, mx, my);
                g.setLineWidth(1);
                g.strokeArc(ox - 40, oy + 14 - 40, 80, 80, sgn > 0 ? 270 : 225, 45, javafx.scene.shape.ArcType.OPEN);
                g.setFill(TEAL);
                g.fillOval(mx - 9, my - 9, 18, 18);
                g.setFill(Color.WHITE);
                g.fillOval(mx - 4, my - 4, 8, 8);
                g.setFill(INK);
                g.setFont(Font.font("Arial", 12));
                g.setTextAlign(sgn > 0 ? TextAlignment.LEFT : TextAlignment.RIGHT);
                g.fillText("microphone", mx + sgn * 14, my + 4);
                g.fillText("0.5 m", (ox + mx) / 2 + sgn * 10, (oy + my) / 2 + 10);
                g.fillText("45°", ox + sgn * 26, oy + 62);
                g.fillText("h = " + NoiseCore.f2(core.outletHeight) + " m", mx + sgn * 14, my + 20);
            }
            g.setFill(INK);
            g.setTextAlign(TextAlignment.CENTER);
            g.fillText("outlet " + o, ox, oy - 16);
        }
        g.setStroke(Color.web("#b0bec5"));
        g.setLineDashes(3, 6);
        g.strokeOval(cx - 200, bodyBottom - 130, 400, 400);
        g.setLineDashes();
        g.setFill(Color.web("#78909c"));
        g.setTextAlign(TextAlignment.LEFT);
        g.fillText("keep free of reflecting objects (≥ 3 m)", 12, h - 12);
        return c;
    }

    private void drawHornDiagram(Canvas c) {
        GraphicsContext g = c.getGraphicsContext2D();
        double w = c.getWidth(), h = c.getHeight();
        g.setFill(Color.web("#f5f8f9"));
        g.fillRect(0, 0, w, h);
        g.setFill(Color.web("#cfd8dc"));
        g.fillRoundRect(30, h / 2 - 45, 180, 90, 30, 30);
        g.setFill(INK);
        g.setFont(Font.font("Arial", FontWeight.BOLD, 12));
        g.setTextAlign(TextAlignment.CENTER);
        g.fillText("VEHICLE", 120, h / 2 + 4);
        double mx = w - 80;
        g.setStroke(TEAL);
        g.setLineDashes(6, 5);
        g.strokeLine(210, h / 2, mx, h / 2);
        g.setLineDashes();
        g.setFill(TEAL);
        g.fillOval(mx - 10, h / 2 - 10, 20, 20);
        g.setFill(INK);
        g.fillText("7 m", (210 + mx) / 2, h / 2 - 10);
        g.fillText("microphone · 0.5 … 1.5 m high", mx - 20, h / 2 + 30);
        if (core.horn) {
            g.setStroke(AMBER);
            for (int i = 1; i <= 3; i++) g.strokeArc(200 - i * 10, h / 2 - i * 14, i * 28, i * 28, -50, 100, javafx.scene.shape.ArcType.OPEN);
        }
    }

    private void drawResultBars(Canvas c) {
        GraphicsContext g = c.getGraphicsContext2D();
        double w = c.getWidth(), h = c.getHeight(), l = 40, t = 16, b = 30, pw = w - l - 10, ph = h - t - b;
        g.setFill(Color.WHITE);
        g.fillRect(0, 0, w, h);
        double lo = 60, hi = 105;
        g.setStroke(GRID);
        g.setFont(Font.font("Arial", 10));
        for (int d = 60; d <= 105; d += 5) {
            double y = t + ph - (d - lo) / (hi - lo) * ph;
            g.strokeLine(l, y, l + pw, y);
            g.setFill(Color.web("#78909c"));
            g.setTextAlign(TextAlignment.RIGHT);
            g.fillText(String.valueOf(d), l - 6, y + 3);
        }
        List<Run> all = core.runs.stream().filter(Run::valid).toList();
        double bw = pw / Math.max(4, all.size() + 1);
        for (int i = 0; i < all.size(); i++) {
            Run r = all.get(i);
            double y = t + ph - Math.max(0, (r.lmax() - lo) / (hi - lo)) * ph;
            g.setFill(r.lmax() - core.corr() > core.limit() ? RED : TEAL);
            g.fillRect(l + i * bw + 6, y, bw - 12, t + ph - y);
            g.setFill(INK);
            g.setTextAlign(TextAlignment.CENTER);
            g.fillText(NoiseCore.f1(r.lmax()), l + i * bw + bw / 2, y - 4);
            g.fillText("O" + r.outlet() + "·" + r.no(), l + i * bw + bw / 2, h - 12);
        }
        double ly = t + ph - (core.limit() - lo) / (hi - lo) * ph, uy = t + ph - (core.refLevel - lo) / (hi - lo) * ph;
        g.setStroke(RED);
        g.setLineDashes(6, 4);
        g.strokeLine(l, ly, l + pw, ly);
        g.setStroke(BLUE);
        g.strokeLine(l, uy, l + pw, uy);
        g.setLineDashes();
        g.setTextAlign(TextAlignment.RIGHT);
        g.setFill(RED);
        g.fillText("limit " + NoiseCore.f0(core.limit()), l + pw, ly - 4);
        g.setFill(BLUE);
        g.fillText("U.1 " + NoiseCore.f0(core.refLevel), l + pw, uy + 12);
    }

    // ------------------------------------------------------------------ helpers

    private CheckBox cb(String id, String text, boolean val) {
        CheckBox c = new CheckBox(text);
        c.setSelected(val);
        c.setMinWidth(Region.USE_PREF_SIZE);
        c.setDisable(core.phase.get() != Phase.PREP);
        c.selectedProperty().addListener((o, a, b) -> core.check(id, b));
        return c;
    }

    private Spinner<Double> spin(double min, double max, double val, double step, boolean enabled) {
        Spinner<Double> s = new Spinner<>(min, max, val, step);
        s.setEditable(true);
        s.setPrefWidth(110);
        s.setDisable(!enabled);
        return s;
    }

    private Node legend(Color c, String t) {
        Region r = new Region();
        r.setMinSize(14, 4);
        r.setMaxSize(14, 4);
        r.setBackground(new Background(new BackgroundFill(c, null, null)));
        HBox b = new HBox(6, r, key(t));
        b.setAlignment(Pos.CENTER_LEFT);
        return b;
    }

    private Node okValue(double v, boolean ok, String unit) {
        Label l = new Label(Double.isNaN(v) ? "not measured" : NoiseCore.f1(v) + unit);
        l.getStyleClass().addAll("nlm-value", Double.isNaN(v) ? "nlm-muted" : ok ? "nlm-ok" : "nlm-bad");
        return l;
    }

    private Label okLabel(String t) { Label l = new Label("✔ " + t); l.getStyleClass().add("nlm-ok"); return l; }

    private Label okLabel2(String t, boolean ok) { Label l = new Label(t); l.getStyleClass().addAll("nlm-value", ok ? "nlm-ok" : "nlm-bad"); return l; }

    private static String fmtHz(double f) { return f >= 1000 ? (f % 1000 == 0 ? NoiseCore.f0(f / 1000) : NoiseCore.f1(f / 1000)) + " kHz" : (f == Math.rint(f) ? NoiseCore.f0(f) : NoiseCore.f1(f)) + " Hz"; }

    private ListView<String> logList(double h) {
        ListView<String> lv = new ListView<>(core.log);
        lv.getStyleClass().add("nlm-log");
        lv.setPrefHeight(h);
        return lv;
    }

    private VBox card(Node n) {
        VBox v = new VBox(n);
        v.getStyleClass().add("nlm-card");
        VBox.setVgrow(n, Priority.ALWAYS);
        return v;
    }

    private <T> javafx.util.StringConverter<T> conv(Function<T, String> f) {
        return new javafx.util.StringConverter<>() {
            public String toString(T t) { return t == null ? "" : f.apply(t); }
            public T fromString(String s) { return null; }
        };
    }

    private Label narrow(String s) { Label l = td(s); l.setWrapText(true); l.setMaxWidth(290); return l; }

    private Label wrapKey(String s) { Label l = key(s); l.setWrapText(true); l.setMaxWidth(470); return l; }

    private Label wrap(String s) { Label l = td(s); l.setWrapText(true); l.setMaxWidth(560); return l; }

    private GridPane grid() { GridPane g = new GridPane(); g.setHgap(14); g.setVgap(6); return g; }

    private Region grow() { Region r = new Region(); HBox.setHgrow(r, Priority.ALWAYS); return r; }

    private ScrollPane scroll(Node n) { ScrollPane sc = new ScrollPane(n); sc.setFitToWidth(true); sc.getStyleClass().add("nlm-scroll"); return sc; }

    private Label h(String s) { return lbl(s, "nlm-h"); }

    private Label section(String s) { return lbl(s, "nlm-section"); }

    private Label th(String s) { return lbl(s, "nlm-th"); }

    private Label td(String s) { return lbl(s, "nlm-td"); }

    private Label key(String s) { return lbl(s, "nlm-muted"); }

    private Label value(String s) { return lbl(s, "nlm-value"); }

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
        l.getStyleClass().add("nlm-toast");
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
