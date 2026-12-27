package com.workshopnet.tpms;

import com.workshopnet.oil.JobSelection;
import com.workshopnet.oil.OilJob;
import com.workshopnet.tpms.TpmsCore.*;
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
 * Generic Workshop-Net TPMS — technician workstation for the handheld TPMS tool with OBD VCI.
 * Layout: header, prompt bar, step navigation (Orders, Vehicle &amp; system, Check sensors, OBD / ECU, Program sensor,
 * Relearn, Pressure, Final check, Result, Log, Tool), the handheld tool on the right (screen with the last sensor
 * telegram, task progress, status LED) and the action bar with the guided "next step" button.
 */
public class TpmsView {

    enum Page { ORDERS, VEHICLE, CHECK, OBD, PROGRAM, RELEARN, PRESSURE, FINAL, RESULT, LOG, TOOL }

    private static final String[][] NAV = {{"ORDERS", "Orders"}, {"VEHICLE", "Vehicle & system"}, {"CHECK", "Check sensors"}, {"OBD", "OBD / ECU"},
            {"PROGRAM", "Program sensor"}, {"RELEARN", "Relearn"}, {"PRESSURE", "Tyre pressure"}, {"FINAL", "Final check"}, {"RESULT", "Result"},
            {"LOG", "Log"}, {"TOOL", "Tool settings"}};
    private static final Color NAVY = Color.web("#14325c"), AMBER = Color.web("#f5a623"), GREEN = Color.web("#2e9d4f"), RED = Color.web("#d63a3a"),
            GREY = Color.web("#9aa7b4"), INK = Color.web("#1b2633");

    private final TpmsCore core;
    private final BorderPane root = new BorderPane();
    private final StackPane content = new StackPane();
    private final VBox toasts = new VBox(8);
    private final VBox nav = new VBox(2);
    private final Label vehicle = new Label();
    private final Button action = new Button();
    private final List<Runnable> live = new ArrayList<>();
    private Page page = Page.ORDERS;
    private Phase lastPhase = Phase.IDLE;
    private Canvas tool;

    public TpmsView(TpmsCore core) {
        this.core = core;
        core.setNotifier(this::toast);
        toasts.setPickOnBounds(false);
        toasts.setAlignment(Pos.TOP_RIGHT);
        toasts.setPadding(new Insets(12));
        build();
        core.tick.addListener((o, a, b) -> { if (b.intValue() % 2 == 0) { drawTool(); for (Runnable r : List.copyOf(live)) r.run(); } });
        core.rev.addListener((o, a, b) -> { renderVehicle(); refresh(); });
        renderVehicle();
        refresh();
    }

    public BorderPane getRoot() { return root; }

    // ------------------------------------------------------------------ frame

    private void build() {
        root.getStyleClass().add("tpm-root");
        Label brand = new Label("WorkshopNet");
        brand.getStyleClass().add("tpm-brand");
        brand.setMinWidth(Region.USE_PREF_SIZE);
        Label chip = new Label("TPMS Service");
        chip.getStyleClass().add("tpm-chip");
        chip.setMinWidth(Region.USE_PREF_SIZE);
        vehicle.getStyleClass().add("tpm-vehicle");
        vehicle.setMinWidth(0);
        Label net = new Label();
        net.textProperty().bind(core.status);
        net.getStyleClass().add("tpm-net");
        net.setMinWidth(Region.USE_PREF_SIZE);
        core.online.addListener((o, a, b) -> net.pseudoClassStateChanged(PseudoClass.getPseudoClass("off"), !b));
        ComboBox<Technician> tech = new ComboBox<>(FXCollections.observableArrayList(core.technicians));
        tech.valueProperty().bindBidirectional(core.technician);
        tech.setConverter(conv(Technician::name));
        tech.setMinWidth(Region.USE_PREF_SIZE);
        Label clock = new Label(LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm")));
        clock.getStyleClass().add("tpm-clock");
        clock.setMinWidth(Region.USE_PREF_SIZE);
        Timeline t = new Timeline(new KeyFrame(Duration.seconds(1), e -> clock.setText(LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm")))));
        t.setCycleCount(Timeline.INDEFINITE);
        t.play();
        HBox top = new HBox(14, brand, chip, vehicle, grow(), net, tech, clock);
        top.setAlignment(Pos.CENTER_LEFT);
        top.getStyleClass().add("tpm-top");
        Label prompt = new Label();
        prompt.textProperty().bind(core.prompt);
        prompt.getStyleClass().add("tpm-prompt");
        prompt.setMaxWidth(Double.MAX_VALUE);
        prompt.setWrapText(true);
        root.setTop(new VBox(top, prompt));
        nav.getStyleClass().add("tpm-nav");
        nav.setPrefWidth(200);
        root.setLeft(nav);
        content.setPadding(new Insets(14));
        root.setCenter(new StackPane(content, toasts));
        tool = new Canvas(280, 560);
        VBox right = new VBox(8, small("HANDHELD TPMS TOOL · LF 125 kHz / RF 315–433 MHz"), tool);
        right.getStyleClass().add("tpm-right");
        right.setPadding(new Insets(12));
        root.setRight(right);
        action.getStyleClass().add("tpm-primary");
        action.setOnAction(e -> primary());
        action.setMinWidth(Region.USE_PREF_SIZE);
        HBox bar = new HBox(10, btn("Cancel job", "tpm-ghost", core::cancel), key("Keys: T trigger focused wheel · 1–4 select wheel FL/FR/RR/RL · Enter next step"), grow(), action);
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.getStyleClass().add("tpm-bottom");
        root.setBottom(bar);
    }

    private void renderVehicle() {
        OilJob j = core.job.get();
        if (core.phase.get() == Phase.IDLE) { vehicle.setText(""); return; }
        vehicle.setText((j == null ? "NO WORK ORDER" : nz(core.plate)) + "  ·  " + core.make + " " + core.variant + "  ·  " + core.year + "  ·  " + core.system.label);
    }

    private void renderNav() {
        nav.getChildren().clear();
        Label h = small("TPMS SERVICE");
        h.setPadding(new Insets(0, 6, 6, 6));
        nav.getChildren().add(h);
        for (String[] n : NAV) {
            Page p = Page.valueOf(n[0]);
            if (p == Page.LOG) nav.getChildren().add(new Separator());
            Button b = btn(n[1] + mark(p), "tpm-nav-item", () -> go(p));
            b.setMaxWidth(Double.MAX_VALUE);
            b.setAlignment(Pos.CENTER_LEFT);
            if (p == page) b.getStyleClass().add("tpm-nav-active");
            boolean na = core.system != SystemType.DIRECT && (p == Page.CHECK || p == Page.PROGRAM) || core.system == SystemType.NONE && (p == Page.OBD || p == Page.RELEARN);
            if (na && core.phase.get() != Phase.IDLE) b.getStyleClass().add("tpm-nav-na");
            nav.getChildren().add(b);
        }
    }

    private String mark(Page p) {
        if (core.phase.get() == Phase.IDLE) return "";
        return switch (p) {
            case CHECK -> core.last.size() == 4 ? "  ✔" : core.last.isEmpty() ? "" : "  " + core.last.size() + "/4";
            case OBD -> core.ecuReadDone ? "  ✔" : "";
            case PROGRAM -> core.programmed > 0 ? "  " + core.programmed + "×" : "";
            case RELEARN -> core.relearnDone || core.calibrated ? "  ✔" : core.relearnNeeded() && core.ecuReadDone ? "  !" : "";
            case PRESSURE -> core.pressuresOk() ? "  ✔" : "";
            case FINAL -> core.finalDone ? "  ✔" : "";
            default -> "";
        };
    }

    private void go(Page p) {
        if (core.phase.get() == Phase.IDLE && p != Page.ORDERS && p != Page.LOG && p != Page.TOOL) { toast("Select a work order first"); return; }
        page = p;
        refresh();
    }

    private Page pageFor(Step s) {
        return switch (s) {
            case BEGIN -> Page.VEHICLE;
            case CHECK -> Page.CHECK;
            case OBD, CLEAR -> Page.OBD;
            case PROGRAM -> Page.PROGRAM;
            case RELEARN, INIT, CALIBRATE -> core.system == SystemType.INDIRECT ? Page.PRESSURE : Page.RELEARN;
            case PRESSURE -> Page.PRESSURE;
            case FINAL -> Page.FINAL;
            case SEND -> Page.RESULT;
            default -> page;
        };
    }

    private void primary() {
        Step s = core.nextStep();
        if (s != Step.DECIDE && s != Step.WAIT && s != Step.BEGIN) page = pageFor(s);
        core.next();
        if (s == Step.BEGIN) page = pageFor(core.nextStep());
        refresh();
    }

    public boolean handleKey(KeyEvent e) {
        if (e.getTarget() instanceof TextInputControl) return false;
        switch (e.getCode()) {
            case DIGIT1 -> core.focus = Wheel.FL;
            case DIGIT2 -> core.focus = Wheel.FR;
            case DIGIT3 -> core.focus = Wheel.RR;
            case DIGIT4 -> core.focus = Wheel.RL;
            case T -> core.trigger(core.focus);
            case ENTER, F10 -> primary();
            default -> { return false; }
        }
        drawTool();
        return true;
    }

    private void refresh() {
        live.clear();
        Phase ph = core.phase.get();
        if (ph != lastPhase) {
            switch (ph) {
                case IDLE -> { if (page != Page.LOG && page != Page.TOOL) page = Page.ORDERS; }
                case SETUP -> page = Page.VEHICLE;
                case RESULT -> page = Page.RESULT;
                default -> { }
            }
        }
        if (ph == Phase.DECISION) {
            switch (core.decision.get()) {
                case NO_RESPONSE -> page = core.finalPhase ? Page.FINAL : Page.CHECK;
                case ID_MISMATCH -> page = Page.OBD;
                case INSTALL -> page = Page.PROGRAM;
                case LEARN_MODE -> page = Page.RELEARN;
                default -> { }
            }
        }
        if (ph == Phase.IDLE && page != Page.LOG && page != Page.TOOL) page = Page.ORDERS;
        lastPhase = ph;
        Node n = switch (page) {
            case ORDERS -> card(orders());
            case VEHICLE -> scroll(new HBox(14, card(vehiclePanel()), card(systemPanel())));
            case CHECK -> scroll(checkPage());
            case OBD -> scroll(obdPage());
            case PROGRAM -> scroll(programPage());
            case RELEARN -> scroll(relearnPage());
            case PRESSURE -> scroll(pressurePage());
            case FINAL -> scroll(finalPage());
            case RESULT -> scroll(result());
            case LOG -> card(new VBox(10, h("Log"), logList(640)));
            case TOOL -> scroll(card(toolPage()));
        };
        content.getChildren().setAll(n);
        renderNav();
        action.setText(core.nextLabel());
        action.setDisable(core.nextStep() == Step.WAIT || ph == Phase.IDLE);
        drawTool();
    }

    // ------------------------------------------------------------------ handheld tool

    private void drawTool() {
        if (tool == null) return;
        GraphicsContext g = tool.getGraphicsContext2D();
        double w = tool.getWidth(), h = tool.getHeight();
        g.clearRect(0, 0, w, h);
        g.setFill(Color.web("#2a2f36"));
        g.fillRoundRect(10, 0, w - 20, h - 10, 40, 40);
        g.setFill(Color.web("#f5a623"));
        g.fillRoundRect(10, 0, w - 20, 26, 26, 26);
        g.fillRect(10, 14, w - 20, 12);
        g.setFill(INK);
        g.setFont(Font.font("Arial", FontWeight.BOLD, 12));
        g.setTextAlign(TextAlignment.CENTER);
        g.fillText("WN-TPMS 56", w / 2, 18);
        // screen
        double sx = 26, sy = 40, sw = w - 52, sh = 270;
        g.setFill(Color.web("#0d1b2a"));
        g.fillRoundRect(sx, sy, sw, sh, 10, 10);
        g.setFill(Color.web("#1e3a5f"));
        g.fillRect(sx, sy, sw, 22);
        g.setFill(Color.WHITE);
        g.setFont(Font.font("Arial", FontWeight.BOLD, 11));
        g.setTextAlign(TextAlignment.LEFT);
        g.fillText(core.phase.get() == Phase.IDLE ? "MAIN MENU" : core.system == SystemType.DIRECT ? "CHECK SENSOR · " + core.freq : core.system == SystemType.INDIRECT ? "INDIRECT TPMS" : "NO TPMS", sx + 8, sy + 15);
        g.setTextAlign(TextAlignment.RIGHT);
        g.fillText(core.obd ? "OBD ●" : "OBD ○", sx + sw - 8, sy + 15);
        // wheel list (sensor status per position)
        double wy0 = sy + 44;
        for (Wheel wh : Wheel.values()) {
            double wy = wy0 + wh.ordinal() * 34;
            boolean f = wh == core.focus && core.phase.get() != Phase.IDLE;
            if (f) { g.setFill(Color.web("#1e3a5f")); g.fillRoundRect(sx + 6, wy - 16, sw - 12, 28, 6, 6); }
            g.setFill(wheelColor(wh));
            g.fillRoundRect(sx + 14, wy - 9, 16, 16, 4, 4);
            g.setFill(Color.WHITE);
            g.setFont(Font.font("Monospaced", FontWeight.BOLD, 13));
            g.setTextAlign(TextAlignment.LEFT);
            Reading rw = core.last.get(wh);
            g.fillText(wh.name(), sx + 40, wy + 4);
            g.setTextAlign(TextAlignment.RIGHT);
            g.fillText(rw != null ? TpmsCore.f2(rw.pressure() * core.unit.k) + " " + core.unit.label : core.defective.getOrDefault(wh, false) ? "NO RESP." : "---", sx + sw - 14, wy + 4);
        }
        // telegram
        g.setTextAlign(TextAlignment.LEFT);
        g.setFont(Font.font("Monospaced", FontWeight.BOLD, 11));
        g.setFill(Color.web("#9fd3ff"));
        Reading rd = core.last.get(core.focus);
        double ty = sy + 196;
        if (rd != null) {
            g.fillText("ID   " + rd.id(), sx + 10, ty);
            g.fillText("P    " + core.fmtP(rd.pressure()), sx + 10, ty + 15);
            g.fillText("T    " + TpmsCore.f0(rd.temp()) + " °C   BAT " + rd.battery() + "%", sx + 10, ty + 30);
            g.fillText("MODE " + rd.mode() + "  " + rd.freq(), sx + 10, ty + 45);
        } else g.fillText(core.focus + ": " + (core.defective.getOrDefault(core.focus, false) ? "NO RESPONSE" : "not triggered"), sx + 10, ty);
        // task progress
        if (!core.task.isEmpty() || core.driving) {
            double f = core.driving ? core.driveMin / (core.system == SystemType.INDIRECT ? 12 : 10) : core.taskT / core.taskDur;
            g.setFill(Color.web("#1e3a5f"));
            g.fillRect(sx + 10, sy + sh - 16, sw - 20, 8);
            g.setFill(AMBER);
            g.fillRect(sx + 10, sy + sh - 16, (sw - 20) * Math.min(1, f), 8);
        }
        // LEDs
        double ly = sy + sh + 24;
        boolean busy = !core.task.isEmpty() || core.driving;
        Reading fr = core.last.get(core.focus);
        Color led = busy ? AMBER : core.defective.getOrDefault(core.focus, false) ? RED : fr != null ? GREEN : Color.web("#3a4048");
        g.setFill(led);
        g.fillOval(w / 2 - 50, ly, 16, 16);
        g.setFill(Color.web("#b0bac5"));
        g.setFont(Font.font("Arial", 10));
        g.fillText(busy ? core.task.isEmpty() ? "driving" : "busy" : fr != null ? "sensor OK" : "ready", w / 2 - 28, ly + 12);
        // keys
        double ky = ly + 40;
        g.setFill(Color.web("#3a4048"));
        g.fillOval(w / 2 - 36, ky, 72, 72);
        g.setFill(AMBER);
        g.fillOval(w / 2 - 26, ky + 10, 52, 52);
        g.setFill(INK);
        g.setFont(Font.font("Arial", FontWeight.BOLD, 13));
        g.setTextAlign(TextAlignment.CENTER);
        g.fillText("TEST", w / 2, ky + 41);
        g.setFill(Color.web("#3a4048"));
        g.fillRoundRect(32, ky + 18, 44, 30, 10, 10);
        g.fillRoundRect(w - 76, ky + 18, 44, 30, 10, 10);
        g.setFill(Color.web("#b0bac5"));
        g.setFont(Font.font("Arial", 11));
        g.fillText("◀", 54, ky + 38);
        g.fillText("▶", w - 54, ky + 38);
        g.setFont(Font.font("Arial", 10));
        g.fillText("antenna · hold against the sidewall above the valve", w / 2, h - 22);
    }

    private Color wheelColor(Wheel wh) {
        if (core.system != SystemType.DIRECT) return core.tyreP.containsKey(wh) && core.pressureOk(wh) ? GREEN : core.tyreP.containsKey(wh) ? AMBER : GREY;
        if (core.defective.getOrDefault(wh, false) && core.replaced.get(wh) == null) return RED;
        Reading rd = core.last.get(wh);
        if (rd == null) return GREY;
        if (core.ecuReadDone && !rd.id().equals(core.ecuIds.get(wh))) return RED;
        if (rd.lowBattery() || !core.pressureOk(wh)) return AMBER;
        return GREEN;
    }

    // ------------------------------------------------------------------ pages

    private Node orders() {
        TableView<OilJob> t = new TableView<>(core.jobs);
        t.getStyleClass().add("tpm-table");
        JobSelection.keep(t.getSelectionModel(), core.jobs);
        t.getColumns().add(col("Order", OilJob::orderNo, 95));
        t.getColumns().add(col("Job", j -> j.description() == null || j.description().isBlank() ? "Tyre Pressure" : j.description(), 110));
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
        t.setPlaceholder(new Label("No tyre-pressure jobs in the work orders"));
        VBox.setVgrow(t, Priority.ALWAYS);
        Button go = btn("Start TPMS service ▶", "tpm-primary", () -> {
            OilJob j = t.getSelectionModel().getSelectedItem();
            if (j == null) { toast("Select a work order"); return; }
            core.select(j);
        });
        t.setRowFactory(tv -> {
            TableRow<OilJob> row = new TableRow<>();
            row.setOnMouseClicked(e -> { if (e.getClickCount() == 2 && !row.isEmpty()) go.fire(); });
            return row;
        });
        HBox bar = new HBox(10, h("Work orders · Tyre Pressure / TPMS (AWNTXTP000)"), grow(), btn("Refresh", "tpm-ghost", core::refreshNow), btn("Without order", "tpm-ghost", core::manual), go);
        bar.setAlignment(Pos.CENTER_LEFT);
        return new VBox(12, bar, t);
    }

    private Node vehiclePanel() {
        GridPane g = grid();
        int r = 0;
        g.addRow(r++, key("Make / model"), td(core.make + " " + core.variant));
        g.addRow(r++, key("First registration"), td(core.year + (Integer.parseInt(core.year) >= 2014 ? "  (TPMS mandatory for new cars from 11/2014)" : "  (before the TPMS requirement)")));
        g.addRow(r++, key("VIN"), td(core.vin));
        g.addRow(r++, key("Tyres"), td(core.tyreSize));
        boolean edit = core.phase.get() == Phase.SETUP;
        Spinner<Double> f = spin(1.0, 4.5, core.placardFront, 0.1, edit), rr = spin(1.0, 4.5, core.placardRear, 0.1, edit);
        f.valueProperty().addListener((o, a, b) -> core.setPlacard(b, rr.getValue()));
        rr.valueProperty().addListener((o, a, b) -> core.setPlacard(f.getValue(), b));
        g.addRow(r++, key("Placard front (cold)"), new HBox(8, f, key("bar")));
        g.addRow(r++, key("Placard rear (cold)"), new HBox(8, rr, key("bar · door pillar / fuel flap, normal load")));
        ComboBox<Unit> u = new ComboBox<>(FXCollections.observableArrayList(Unit.values()));
        u.setValue(core.unit);
        u.setConverter(conv(x -> x.label));
        u.valueProperty().addListener((o, a, b) -> { if (b != null) core.setUnit(b); });
        g.addRow(r, key("Pressure unit"), u);
        return new VBox(12, h("Vehicle selection (VIN / make · model · year)"), g);
    }

    private Node systemPanel() {
        GridPane g = grid();
        int r = 0;
        Label sys = new Label(core.system.label);
        sys.getStyleClass().addAll("tpm-badge", core.system == SystemType.DIRECT ? "tpm-badge-direct" : core.system == SystemType.INDIRECT ? "tpm-badge-indirect" : "tpm-badge-none");
        g.addRow(r++, key("TPMS system"), sys);
        if (core.system == SystemType.DIRECT) {
            g.addRow(r++, key("RF frequency"), td(core.freq));
            g.addRow(r++, key("OE sensor"), td(core.oeSensor));
            g.addRow(r++, key("Valve"), td(core.valve));
            g.addRow(r++, key("Tightening torque"), td(core.nutTorque));
        }
        if (core.system != SystemType.NONE) {
            g.addRow(r++, key("Control unit"), td(core.ecuName));
            g.addRow(r++, key("Relearn procedure"), td(core.relearn.label));
            g.addRow(r++, key("OBD connector"), td(core.obdLocation));
        }
        VBox steps = new VBox(4, section("Service procedure for this vehicle"));
        String[] list = switch (core.system) {
            case DIRECT -> new String[]{"1  Check sensors FL → FR → RR → RL (ID, pressure, temperature, battery)", "2  OBD: read ECU sensor IDs and DTCs, compare",
                    "3  Program a universal sensor for defective / low-battery sensors", "4  Relearn: " + core.relearn.label, "5  Clear DTCs, set pressures to the placard",
                    "6  Final check: trigger all wheels, DTCs, warning lamp"};
            case INDIRECT -> new String[]{"1  OBD: read DTCs of the ABS / deflation detection", "2  Set all tyres to the placard pressure (cold)",
                    "3  Store the pressures (initialise)", "4  Calibration drive", "5  Final check: DTCs and warning lamp"};
            case NONE -> new String[]{"1  Check all tyre pressures", "2  Set to the placard values (cold)", "3  Final check"};
        };
        for (String s : list) steps.getChildren().add(td(s));
        return new VBox(12, h("TPMS system data (on-tool database)"), g, steps);
    }

    private Node checkPage() {
        VBox v = new VBox(12);
        if (core.decision.get() == Decision.NO_RESPONSE) v.getChildren().add(decisionPanel());
        HBox bar = new HBox(10, h("Check sensors"), grow(), btn("Check all  FL → FR → RR → RL", "tpm-primary", core::checkAll),
                btn("Trigger " + core.focus, "tpm-ghost", () -> core.trigger(core.focus)));
        bar.setAlignment(Pos.CENTER_LEFT);
        v.getChildren().addAll(card(new VBox(10, bar, wrapKey("Hold the tool against the tyre sidewall right above the valve / sensor. The tool sends a 125 kHz wake-up signal; the sensor answers on " + core.freq + " with its ID, pressure, temperature and battery status. Up to 3 attempts per wheel."))),
                board("check"));
        return v;
    }

    private Node obdPage() {
        VBox v = new VBox(12);
        if (core.decision.get() == Decision.ID_MISMATCH) v.getChildren().add(decisionPanel());
        HBox bar = new HBox(10, h("OBD / TPMS control unit"), grow(), btn(core.obd ? "Read ECU again" : "Connect VCI & read ECU", "tpm-primary", core::connectObd),
                btn("Clear DTCs", "tpm-ghost", core::clearDtcs));
        bar.setAlignment(Pos.CENTER_LEFT);
        GridPane g = grid();
        g.addRow(0, key("VCI"), td(core.obd ? "connected · " + core.obdLocation : "not connected · " + core.obdLocation));
        g.addRow(1, key("Control unit"), td(core.ecuName));
        Label lamp = new Label(core.lampOn() ? "⚠ TPMS warning lamp ON" : "TPMS warning lamp off");
        lamp.getStyleClass().add(core.lampOn() ? "tpm-bad" : "tpm-ok");
        g.addRow(2, key("Warning lamp"), lamp);
        VBox ids = new VBox(6, section("Sensor IDs — activated vs. stored in the ECU"));
        if (core.system == SystemType.DIRECT) {
            GridPane t = grid();
            t.addRow(0, th("Position"), th("Activated ID"), th("ECU ID"), th("Status"));
            int r = 1;
            for (Wheel w : Wheel.values()) {
                Reading rd = core.last.get(w);
                String ecu = core.ecuReadDone ? core.ecuIds.get(w) : "not read";
                Label st;
                if (!core.ecuReadDone || rd == null) st = keyL(rd == null ? (core.defective.get(w) ? "no response" : "not triggered") : "ECU not read");
                else if (rd.id().equals(core.ecuIds.get(w))) st = okL("✔ match");
                else if (core.ecuIds.containsValue(rd.id())) st = badL("✘ stored at another position");
                else st = badL("✘ unknown to the ECU");
                t.addRow(r++, td(w + " · " + w.label), mono(rd == null ? "—" : rd.id()), mono(ecu), st);
            }
            ids.getChildren().add(t);
        } else ids.getChildren().add(td(core.system == SystemType.INDIRECT ? "Indirect system — no sensor IDs; deflation detection in the ABS control unit" : "No TPMS control unit"));
        VBox dt = new VBox(6, section("Diagnostic trouble codes"));
        if (!core.dtcRead) dt.getChildren().add(key("not read"));
        else if (core.dtcs.isEmpty()) dt.getChildren().add(okL("No DTCs stored"));
        else for (Dtc d : core.dtcs) dt.getChildren().add(new HBox(10, mono(d.code()), td(d.text())));
        v.getChildren().addAll(card(new VBox(12, bar, g)), card(ids), card(dt));
        return v;
    }

    private Node programPage() {
        VBox v = new VBox(12);
        if (core.decision.get() == Decision.INSTALL) v.getChildren().add(decisionPanel());
        ComboBox<Wheel> wh = new ComboBox<>(FXCollections.observableArrayList(Wheel.values()));
        wh.setValue(core.progWheel);
        wh.setConverter(conv(w -> w + " · " + w.label + (core.defective.get(w) ? " (defective)" : "")));
        ToggleGroup tg = new ToggleGroup();
        VBox methods = new VBox(8);
        TextField id = new TextField(core.manualId);
        id.setPromptText("8-digit hex ID");
        id.setPrefColumnCount(10);
        for (Method m : Method.values()) {
            RadioButton rb = new RadioButton(m.label);
            rb.setToggleGroup(tg);
            rb.setUserData(m);
            rb.setSelected(m == core.method);
            rb.setMinWidth(Region.USE_PREF_SIZE);
            String hint = switch (m) {
                case COPY_ACTIVATION -> "Original sensor still transmits: its ID is copied — no relearn needed";
                case COPY_OBD -> "Original sensor dead: the ID is read from the TPMS ECU via OBD — no relearn needed";
                case MANUAL -> "ID known (label, history, old sensor): typed in — no relearn if it is the original ID";
                case AUTO_CREATE -> "Tool creates a new ID — the relearn procedure is required";
            };
            methods.getChildren().add(new VBox(2, rb, wrapKey(hint)));
        }
        methods.getChildren().add(new HBox(8, key("Manual ID"), id));
        Runnable sync = () -> core.setProg(wh.getValue(), tg.getSelectedToggle() == null ? Method.COPY_OBD : (Method) tg.getSelectedToggle().getUserData(), id.getText());
        wh.valueProperty().addListener((o, a, b) -> sync.run());
        tg.selectedToggleProperty().addListener((o, a, b) -> sync.run());
        id.textProperty().addListener((o, a, b) -> core.manualId = b.toUpperCase());
        Button go = btn("Program sensor", "tpm-primary", () -> { sync.run(); core.program(); });
        GridPane info = grid();
        info.addRow(0, key("Programmable sensor"), td("Workshop-Net uni-sensor · 315 / 433 MHz · clamp-in valve"));
        info.addRow(1, key("Target protocol"), td(core.oeSensor));
        info.addRow(2, key("Installation"), td(core.nutTorque));
        VBox left = card(new VBox(12, h("Program universal sensor"), new HBox(10, key("Position"), wh), methods, go));
        left.setPrefWidth(560);
        VBox right = new VBox(10, h("Sensor data"), info, section("Programmed in this job"));
        for (Wheel w : Wheel.values()) if (core.replaced.containsKey(w)) right.getChildren().add(td(w + " · " + core.replaced.get(w) + " · ID " + core.sensors.get(w).id));
        if (core.replaced.isEmpty()) right.getChildren().add(key("none"));
        if (!core.task.isEmpty() && core.task.startsWith("Programming")) {
            ProgressBar pb = new ProgressBar(0);
            pb.setPrefWidth(300);
            live.add(() -> pb.setProgress(core.task.isEmpty() ? 1 : core.taskT / core.taskDur));
            right.getChildren().addAll(section("Programming…"), pb, key("Place the new sensor on the tool antenna"));
        }
        VBox rc = card(right);
        HBox.setHgrow(rc, Priority.ALWAYS);
        v.getChildren().add(new HBox(14, left, rc));
        return v;
    }

    private Node relearnPage() {
        VBox v = new VBox(12);
        if (core.decision.get() == Decision.LEARN_MODE) v.getChildren().add(decisionPanel());
        if (core.system != SystemType.DIRECT) { v.getChildren().add(card(new VBox(8, h("Relearn"), td(core.system == SystemType.INDIRECT ? "Indirect system: store the pressures and drive — see Tyre pressure" : "No TPMS — no relearn")))); return v; }
        GridPane g = grid();
        g.addRow(0, key("Procedure for this vehicle"), td(core.relearn.label));
        g.addRow(1, key("Relearn needed"), core.relearnNeeded() ? badL(core.ecuReadDone ? "yes — sensor IDs differ from the ECU" : "unknown — read the ECU first") : okL("no — ECU IDs match the sensors"));
        g.addRow(2, key("Status"), td(core.relearnDone ? "done · " + core.relearnUsed : "not done"));
        HBox buttons = new HBox(10, btn("OBD relearn", core.relearn == Relearn.OBD ? "tpm-primary" : "tpm-ghost", core::relearnObd),
                btn("Stationary relearn", core.relearn == Relearn.STATIONARY ? "tpm-primary" : "tpm-ghost", core::startLearnMode),
                btn("Automatic relearn (drive)", core.relearn == Relearn.AUTO ? "tpm-primary" : "tpm-ghost", core::startDrive));
        VBox top = card(new VBox(12, h("Relearn sensor positions"), g, buttons,
                wrapKey("OBD: the tool writes the four IDs into the ECU. Stationary: ECU in learn mode, trigger FL → FR → RR → RL, the horn confirms each wheel. Automatic: drive above 25 km/h until the ECU has learned all positions.")));
        v.getChildren().add(top);
        if (core.learnMode || core.relearnUsed.equals("Stationary relearn")) {
            HBox ws = new HBox(10);
            for (Wheel w : Wheel.values()) {
                Label l = new Label(w + (core.learned.contains(w) ? "  ✔ horn" : "  …"));
                l.getStyleClass().addAll("tpm-learn", core.learned.contains(w) ? "tpm-learn-ok" : "tpm-learn-wait");
                ws.getChildren().add(new VBox(6, l, btn("Trigger " + w, "tpm-ghost", () -> core.trigger(w))));
            }
            v.getChildren().add(card(new VBox(10, h("Learn mode"), ws)));
        }
        v.getChildren().add(card(driveCard()));
        return v;
    }

    private Node driveCard() {
        Canvas c = new Canvas(640, 150);
        Runnable draw = () -> {
            GraphicsContext g = c.getGraphicsContext2D();
            g.setFill(Color.WHITE);
            g.fillRect(0, 0, c.getWidth(), c.getHeight());
            double need = core.system == SystemType.INDIRECT ? 12 : 10;
            g.setFill(INK);
            g.setFont(Font.font("Arial", FontWeight.BOLD, 13));
            g.setTextAlign(TextAlignment.LEFT);
            g.fillText(core.system == SystemType.INDIRECT ? "Calibration drive" : "Relearn drive", 10, 20);
            g.setFont(Font.font("Monospaced", FontWeight.BOLD, 40));
            g.fillText(TpmsCore.f0(core.driveKmh), 10, 80);
            g.setFont(Font.font("Arial", 13));
            g.fillText("km/h", 100, 80);
            g.setFill(Color.web("#e3e9ef"));
            g.fillRoundRect(180, 50, 430, 22, 10, 10);
            g.setFill(core.driveKmh > 25 ? GREEN : AMBER);
            g.fillRoundRect(180, 50, 430 * Math.min(1, core.driveMin / need), 22, 10, 10);
            g.setFill(INK);
            g.fillText(TpmsCore.f1(core.driveMin) + " / " + TpmsCore.f0(need) + " min above 25 km/h", 180, 95);
            g.fillText(core.driving ? "driving…" : core.relearnDone && core.system == SystemType.DIRECT || core.calibrated ? "completed" : "not started", 180, 118);
        };
        live.add(draw);
        draw.run();
        return new VBox(8, c);
    }

    private Node pressurePage() {
        VBox v = new VBox(12);
        HBox bar = new HBox(10, h("Tyre pressure (cold) · tolerance ±" + TpmsCore.f1(TpmsCore.TOL) + " bar"), grow(), btn("Set all to placard", "tpm-primary", core::inflateAll));
        if (core.system == SystemType.INDIRECT) bar.getChildren().addAll(btn("Store pressures (initialise)", "tpm-ghost", core::initialise), btn("Calibration drive", "tpm-ghost", core::startDrive));
        bar.setAlignment(Pos.CENTER_LEFT);
        v.getChildren().addAll(card(bar), board("pressure"));
        if (core.system == SystemType.INDIRECT) {
            GridPane g = grid();
            g.addRow(0, key("Pressures stored"), core.initDone ? okL("✔ done") : badL("not done"));
            g.addRow(1, key("Calibration"), core.calibrated ? okL("✔ calibrated") : badL("required"));
            v.getChildren().addAll(card(new VBox(8, h("Indirect TPMS"), g, wrapKey("The ABS control unit compares the wheel speeds: after correcting the pressures the reference must be stored and learned while driving."))), card(driveCard()));
        }
        return v;
    }

    private Node finalPage() {
        VBox v = new VBox(12);
        if (core.decision.get() == Decision.NO_RESPONSE) v.getChildren().add(decisionPanel());
        HBox bar = new HBox(10, h("Final check before vehicle release"), grow(), btn("Start final check", "tpm-primary", core::finalCheck));
        bar.setAlignment(Pos.CENTER_LEFT);
        GridPane g = grid();
        g.addRow(0, key("Sensors triggered"), td(core.system == SystemType.DIRECT ? core.finalRead.size() + " / 4" : "not applicable"));
        g.addRow(1, key("IDs learned by the ECU"), core.system != SystemType.DIRECT ? td("not applicable") : core.idsMatch() ? okL("✔ 4 / 4") : badL("✘ mismatch"));
        g.addRow(2, key("Pressures"), core.pressuresOk() ? okL("✔ all at placard ±0.1 bar") : badL("✘ out of tolerance"));
        g.addRow(3, key("DTCs"), td(core.system == SystemType.NONE ? "not applicable" : core.dtcs.size() + ""));
        g.addRow(4, key("Warning lamp"), core.lampOn() ? badL("ON") : okL("off"));
        v.getChildren().addAll(card(new VBox(10, bar, g)), board("final"));
        return v;
    }

    private Node result() {
        boolean ok = core.passed();
        Label verdict = new Label(ok ? "✔  TPMS service OK" : "✘  TPMS service NOT OK");
        verdict.getStyleClass().addAll("tpm-verdict", ok ? "tpm-verdict-ok" : "tpm-verdict-bad");
        verdict.setMaxWidth(Double.MAX_VALUE);
        HBox b = new HBox(10, btn(core.job.get() == null ? "Finish (no work order)" : "Send protocol to DMS", "tpm-primary", () -> core.post(null)),
                btn("Print", "tpm-ghost", () -> toast("Protocol printed")), btn("Discard", "tpm-ghost", core::cancel));
        GridPane g = grid();
        g.addRow(0, th("Wheel"), th("Pressure before"), th("Pressure after"), th("Placard"), th("Sensor ID"), th("Battery"), th("Sensor"));
        int r = 1;
        for (Wheel w : Wheel.values()) {
            Reading fr = core.finalRead.get(w);
            g.addRow(r++, td(w + " · " + w.label), td(core.fmtP(core.pBefore.get(w))), core.pressureOk(w) ? okL(core.fmtP(core.tyreP.get(w))) : badL(core.fmtP(core.tyreP.get(w))),
                    td(core.fmtP(core.placard(w))), mono(core.system != SystemType.DIRECT ? "—" : fr == null ? "no response" : fr.id()),
                    td(core.system != SystemType.DIRECT || fr == null ? "—" : fr.battery() + " %"),
                    td(core.system != SystemType.DIRECT ? "—" : core.replaced.containsKey(w) ? "replaced · " + core.replaced.get(w) : "OE"));
        }
        GridPane s = grid();
        s.addRow(0, key("System"), td(core.system.label));
        if (core.system != SystemType.NONE) {
            s.addRow(1, key("Relearn / calibration"), td(core.relearnUsed.isBlank() ? "not required" : core.relearnUsed));
            s.addRow(2, key("DTCs before / after"), td(core.dtcsBefore.size() + " / " + core.dtcs.size()));
            s.addRow(3, key("Warning lamp before / after"), td((core.lampBefore ? "on" : "off") + " / " + (core.lampOn() ? "on" : "off")));
        }
        Label dg = wrap(core.diagnosis());
        s.addRow(4, key("Diagnosis"), dg);
        return new VBox(14, card(new VBox(14, verdict, b)), card(new VBox(10, h("Result sheet"), g)), card(s));
    }

    private Node toolPage() {
        GridPane g = grid();
        int r = 0;
        g.addRow(r++, key("Tool"), td("Workshop-Net WN-TPMS 56 · LF 125 kHz trigger · RF receiver 315 / 433.92 MHz"));
        g.addRow(r++, key("VCI"), td("OBD-II module (ISO 15765-4 CAN / K-line) · cable 1.5 m"));
        g.addRow(r++, key("Database"), td("v2026.11 · 3 200+ relearn procedures · OE sensor part numbers"));
        g.addRow(r++, key("Programmable sensors"), td("Workshop-Net uni-sensor (315 / 433 MHz) · copy by activation / OBD / manual / auto create"));
        g.addRow(r++, key("Station"), td(core.sync.dLoc() + " · " + core.model));
        g.addRow(r++, key("Services on this tool"), td(String.valueOf(core.services)));
        ComboBox<Unit> u = new ComboBox<>(FXCollections.observableArrayList(Unit.values()));
        u.setValue(core.unit);
        u.setConverter(conv(x -> x.label));
        u.valueProperty().addListener((o, a, b) -> { if (b != null) core.setUnit(b); });
        g.addRow(r++, key("Pressure unit"), u);
        Slider s = new Slider(0.5, 6, core.speed.get());
        s.setPrefWidth(200);
        s.setOnMouseReleased(e -> core.speed.set(Math.round(s.getValue() * 2) / 2.0));
        g.addRow(r, key("Simulation speed"), s);
        return new VBox(12, h("Tool settings"), g);
    }

    // ------------------------------------------------------------------ wheel board

    private Node board(String mode) {
        GridPane gp = new GridPane();
        gp.setHgap(14);
        gp.setVgap(14);
        gp.add(wheelCard(Wheel.FL, mode), 0, 0);
        gp.add(wheelCard(Wheel.RL, mode), 0, 1);
        gp.add(car3d(mode), 1, 0, 1, 2);
        gp.add(wheelCard(Wheel.FR, mode), 2, 0);
        gp.add(wheelCard(Wheel.RR, mode), 2, 1);
        ColumnConstraints c0 = new ColumnConstraints(), c2 = new ColumnConstraints();
        c0.setHgrow(Priority.ALWAYS);
        c2.setHgrow(Priority.ALWAYS);
        gp.getColumnConstraints().addAll(c0, new ColumnConstraints(), c2);
        return card(gp);
    }

    private final com.workshopnet.wn.CarPanel car3d = new com.workshopnet.wn.CarPanel(560, 400);

    /** Vehicle photo with the four wheel positions coloured by sensor / pressure status. */
    private Node car3d(String mode) {
        car3d.vehicle(core.make, core.variant + "|" + core.year, core.vBody, core.vWheelbase, core.vColor, 1);
        car3d.clearMarkers();
        boolean direct = core.system == SystemType.DIRECT;
        for (Wheel w : Wheel.values()) {
            String txt;
            if (mode.equals("pressure")) txt = w + "  " + core.fmtP(core.tyreP.get(w));
            else {
                Reading rd = mode.equals("final") ? core.finalRead.get(w) : core.last.get(w);
                txt = !direct ? w + "  " + core.fmtP(core.tyreP.get(w)) : rd != null ? w + "  " + core.fmtP(rd.pressure()) + (rd.lowBattery() ? " · bat " + rd.battery() + "%" : "")
                        : core.defective.getOrDefault(w, false) ? w + "  no response" : w + "  not triggered";
            }
            Color col = wheelColor(w);
            car3d.marker("W" + w, "VALVE_" + w, col, txt, col.equals(RED) || col.equals(AMBER));
        }
        car3d.legend("OK", GREEN, "warning", AMBER, "fault", RED, "not checked", GREY);
        car3d.setPrefWidth(560);
        return car3d;
    }


    private Node wheelCard(Wheel w, String mode) {
        VBox v = new VBox(6);
        v.getStyleClass().add("tpm-wheel");
        Color c = wheelColor(w);
        v.setStyle("-fx-border-color: " + toHex(c) + ";");
        Label title = new Label(w + " · " + w.label);
        title.getStyleClass().add("tpm-wheel-title");
        v.getChildren().add(title);
        boolean direct = core.system == SystemType.DIRECT;
        switch (mode) {
            case "pressure" -> {
                double p = core.tyreP.get(w), pl = core.placard(w);
                Label big = new Label(core.fmtP(p));
                big.getStyleClass().addAll("tpm-big", core.pressureOk(w) ? "tpm-ok" : "tpm-bad");
                v.getChildren().addAll(big, td("placard " + core.fmtP(pl) + " · deviation " + String.format("%+.2f bar", p - pl)),
                        td("before " + core.fmtP(core.pBefore.get(w)) + (direct && core.last.containsKey(w) ? " · sensor " + core.fmtP(core.last.get(w).pressure()) : "")),
                        new HBox(6, btn("−0.1", "tpm-ghost", () -> core.nudge(w, -0.1)), btn("+0.1", "tpm-ghost", () -> core.nudge(w, 0.1)), btn("Set to placard", "tpm-ghost", () -> core.inflate(w))));
            }
            default -> {
                Reading rd = mode.equals("final") ? core.finalRead.get(w) : core.last.get(w);
                if (!direct) {
                    v.getChildren().addAll(td(core.system == SystemType.INDIRECT ? "Indirect system — no sensor" : "No TPMS sensor"), td("Pressure " + core.fmtP(core.tyreP.get(w))));
                } else if (rd == null) {
                    boolean def = core.defective.getOrDefault(w, false);
                    int at = core.attempts.getOrDefault(w, 0);
                    v.getChildren().addAll(def ? badL("✘ No response — sensor defective") : keyL(at > 0 ? "no response (attempt " + at + "/3)" : "not triggered"),
                            btn("Trigger " + w, "tpm-ghost", () -> { core.focus = w; core.trigger(w); }));
                } else {
                    Label big = new Label(core.fmtP(rd.pressure()));
                    big.getStyleClass().addAll("tpm-big", core.pressureOk(w) ? "tpm-ok" : rd.pressure() < core.placard(w) * 0.8 ? "tpm-bad" : "tpm-warn");
                    ProgressBar bat = new ProgressBar(rd.battery() / 100.0);
                    bat.setPrefWidth(120);
                    bat.getStyleClass().add(rd.lowBattery() ? "tpm-bat-low" : "tpm-bat-ok");
                    HBox idl = new HBox(8, key("ID"), mono(rd.id()));
                    if (core.ecuReadDone) idl.getChildren().add(rd.id().equals(core.ecuIds.get(w)) ? okL("✔ ECU") : badL("✘ ECU"));
                    v.getChildren().addAll(big, idl, td(TpmsCore.f0(rd.temp()) + " °C · " + rd.mode() + " · " + rd.freq()), new HBox(8, key("Battery"), bat, rd.lowBattery() ? badL(rd.battery() + " % LOW") : td(rd.battery() + " %")),
                            key(rd.maker() + " · " + rd.time()), btn("Trigger " + w, "tpm-ghost", () -> { core.focus = w; core.trigger(w); }));
                }
                if (core.taskWheel == w && !core.task.isEmpty()) {
                    ProgressBar pb = new ProgressBar(0);
                    pb.setPrefWidth(180);
                    live.add(() -> pb.setProgress(core.task.isEmpty() ? 1 : core.taskT / core.taskDur));
                    v.getChildren().add(new HBox(8, pb, key("triggering…")));
                }
            }
        }
        v.setMinWidth(250);
        v.setOnMouseClicked(e -> { core.focus = w; drawTool(); });
        return v;
    }

    // ------------------------------------------------------------------ decisions

    private Node decisionPanel() {
        VBox v = new VBox(8);
        v.getStyleClass().add("tpm-alert");
        switch (core.decision.get()) {
            case NO_RESPONSE -> v.getChildren().addAll(h("⚠ Sensor does not respond"), wrap(core.prompt.get()),
                    wrap("Check: tool against the sidewall directly above the valve; sensor type supported; wheel without sensor (steel winter wheel?)."),
                    new HBox(10, btn("Retry", "tpm-ghost", core::retry), btn("Mark defective → replace", "tpm-primary", core::markDefective)));
            case ID_MISMATCH -> v.getChildren().addAll(h("⚠ Sensor IDs do not match the ECU"), wrap(core.prompt.get()), new HBox(10, btn("Continue to relearn", "tpm-primary", core::mismatchOk)));
            case INSTALL -> v.getChildren().addAll(h("Install programmed sensor"), wrap(core.prompt.get()), new HBox(10, btn("Sensor installed", "tpm-primary", core::installed)));
            case LEARN_MODE -> v.getChildren().addAll(h("Activate learn mode"), wrap(core.prompt.get()), new HBox(10, btn("Learn mode active (horn ×2)", "tpm-primary", core::learnModeActive)));
            default -> { }
        }
        return v;
    }

    // ------------------------------------------------------------------ helpers

    private static String toHex(Color c) { return String.format("#%02x%02x%02x", (int) (c.getRed() * 255), (int) (c.getGreen() * 255), (int) (c.getBlue() * 255)); }

    private Spinner<Double> spin(double min, double max, double val, double step, boolean enabled) {
        Spinner<Double> s = new Spinner<>(min, max, val, step);
        s.setEditable(true);
        s.setPrefWidth(100);
        s.setDisable(!enabled);
        return s;
    }

    private ListView<String> logList(double h) {
        ListView<String> lv = new ListView<>(core.log);
        lv.getStyleClass().add("tpm-log");
        lv.setPrefHeight(h);
        return lv;
    }

    private VBox card(Node n) {
        VBox v = new VBox(n);
        v.getStyleClass().add("tpm-card");
        VBox.setVgrow(n, Priority.ALWAYS);
        return v;
    }

    private <T> javafx.util.StringConverter<T> conv(Function<T, String> f) {
        return new javafx.util.StringConverter<>() {
            public String toString(T t) { return t == null ? "" : f.apply(t); }
            public T fromString(String s) { return null; }
        };
    }

    private Label wrap(String s) { Label l = td(s); l.setMinWidth(Region.USE_COMPUTED_SIZE); l.setWrapText(true); l.setMaxWidth(620); return l; }

    private Label wrapKey(String s) { Label l = key(s); l.setMinWidth(Region.USE_COMPUTED_SIZE); l.setWrapText(true); l.setMaxWidth(640); return l; }

    private GridPane grid() { GridPane g = new GridPane(); g.setHgap(14); g.setVgap(7); return g; }

    private Region grow() { Region r = new Region(); HBox.setHgrow(r, Priority.ALWAYS); return r; }

    private ScrollPane scroll(Node n) { ScrollPane sc = new ScrollPane(n); sc.setFitToWidth(true); sc.getStyleClass().add("tpm-scroll"); return sc; }

    private Label h(String s) { return lbl(s, "tpm-h"); }

    private Label section(String s) { return lbl(s, "tpm-section"); }

    private Label th(String s) { return lbl(s, "tpm-th"); }

    private Label td(String s) { return lbl(s, "tpm-td"); }

    private Label key(String s) { return lbl(s, "tpm-muted"); }

    private Label keyL(String s) { return lbl(s, "tpm-muted"); }

    private Label small(String s) { return lbl(s, "tpm-small"); }

    private Label mono(String s) { return lbl(s, "tpm-mono"); }

    private Label okL(String s) { return lbl(s, "tpm-ok"); }

    private Label badL(String s) { return lbl(s, "tpm-bad"); }

    private Label lbl(String s, String c) { Label l = new Label(s); l.getStyleClass().add(c); l.setMinWidth(Region.USE_PREF_SIZE); return l; }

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
        l.getStyleClass().add("tpm-toast");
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
