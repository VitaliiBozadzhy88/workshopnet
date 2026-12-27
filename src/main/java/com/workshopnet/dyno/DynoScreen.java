package com.workshopnet.dyno;

import com.workshopnet.dyno.DynoCore.*;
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
import javafx.scene.control.*;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.util.Duration;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * Panels shared by the dyno screens (CSS prefix {@code p}): orders, vehicle / nominal data, test programme,
 * safety checklist, ambient + correction, dials, driver controls, decisions, load simulation, curves,
 * result tables and log.
 */
public abstract class DynoScreen {

    protected final DynoCore core;
    protected final String p;
    protected final BorderPane root = new BorderPane();
    protected final StackPane content = new StackPane();
    protected final VBox toasts = new VBox(8);
    protected final Label vehicle = new Label();
    protected final List<Runnable> live = new ArrayList<>();
    protected final Color[] dialColors;

    protected DynoScreen(DynoCore core, String prefix, Color... dialColors) {
        this.core = core;
        this.p = prefix;
        this.dialColors = dialColors;
        core.setNotifier(this::toast);
        toasts.setPickOnBounds(false);
        toasts.setAlignment(Pos.TOP_RIGHT);
        toasts.setPadding(new Insets(12));
        core.tick.addListener((o, a, b) -> { if (b.intValue() % 3 == 0) for (Runnable r : List.copyOf(live)) r.run(); });
        core.rev.addListener((o, a, b) -> { renderVehicle(); refreshCenter(); });
    }

    public BorderPane getRoot() { return root; }

    protected abstract void refreshCenter();

    /** ↑/↓ throttle · 0–6 gear (0 = N) · Enter continue · Esc stop · Space assist. */
    public boolean handleKey(KeyEvent e) {
        if (e.getTarget() instanceof TextInputControl) return false;
        switch (e.getCode()) {
            case UP -> core.setThrottle(core.throttle + 0.1);
            case DOWN -> core.setThrottle(core.throttle - 0.1);
            case PAGE_UP -> core.setThrottle(1);
            case PAGE_DOWN -> core.setThrottle(0);
            case DIGIT0, NUMPAD0, N -> core.setGear(0);
            case DIGIT1, NUMPAD1 -> core.setGear(1);
            case DIGIT2, NUMPAD2 -> core.setGear(2);
            case DIGIT3, NUMPAD3 -> core.setGear(3);
            case DIGIT4, NUMPAD4 -> core.setGear(4);
            case DIGIT5, NUMPAD5 -> core.setGear(5);
            case DIGIT6, NUMPAD6 -> core.setGear(6);
            case ENTER, F10 -> primary();
            case ESCAPE -> { if (core.busy()) core.abort(); else core.cancel(); }
            default -> { return false; }
        }
        return true;
    }

    protected void primary() {
        switch (core.phase.get()) {
            case SETUP -> core.prepare();
            case PREP -> core.startTests();
            case DECISION -> {
                switch (core.decision.get()) {
                    case AWD -> core.awdConfirmed();
                    case OIL_COLD -> core.warmUp();
                    case SPEEDO_ENTRY -> core.enterIndicated(core.obdSpeedo());
                    case SLIP, THROTTLE -> core.throttleOk();
                    default -> { }
                }
            }
            case RESULT -> core.post(null);
            default -> { }
        }
    }

    protected void renderVehicle() {
        OilJob j = core.job.get();
        if (core.phase.get() == Phase.IDLE) { vehicle.setText(""); return; }
        vehicle.setText((j == null ? "NO WORK ORDER" : nz(core.plate)) + "  ·  " + core.make + " " + core.variant + "  ·  " + DynoCore.f0(core.ratedKw) + " kW");
    }

    // ------------------------------------------------------------------ header helpers

    protected Label netLabel(String cls) {
        Label net = new Label();
        net.textProperty().bind(core.status);
        net.getStyleClass().add(cls);
        net.setMinWidth(Region.USE_PREF_SIZE);
        core.online.addListener((o, a, b) -> net.pseudoClassStateChanged(PseudoClass.getPseudoClass("off"), !b));
        return net;
    }

    protected ComboBox<Technician> techBox() {
        ComboBox<Technician> tech = new ComboBox<>(FXCollections.observableArrayList(core.technicians));
        tech.valueProperty().bindBidirectional(core.technician);
        tech.setConverter(new javafx.util.StringConverter<>() {
            public String toString(Technician t) { return t == null ? "" : t.name(); }
            public Technician fromString(String s) { return null; }
        });
        tech.setMinWidth(Region.USE_PREF_SIZE);
        return tech;
    }

    protected Label clock(String cls) {
        Label clock = new Label(LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm")));
        clock.getStyleClass().add(cls);
        clock.setMinWidth(Region.USE_PREF_SIZE);
        Timeline t = new Timeline(new KeyFrame(Duration.seconds(1), e -> clock.setText(LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm")))));
        t.setCycleCount(Timeline.INDEFINITE);
        t.play();
        return clock;
    }

    // ------------------------------------------------------------------ orders / vehicle / programme

    protected Node ordersTable(String title, Runnable afterSelect) {
        TableView<OilJob> t = new TableView<>(core.jobs);
        t.getStyleClass().add(p + "-table");
        JobSelection.keep(t.getSelectionModel(), core.jobs);
        t.getColumns().add(col("Order", OilJob::orderNo, 100));
        t.getColumns().add(col("Job", j -> j.description() == null || j.description().isBlank() ? "Power Test" : j.description(), 120));
        t.getColumns().add(col("Licence plate", OilJob::plate, 110));
        t.getColumns().add(col("Vehicle", OilJob::model, 200));
        t.getColumns().add(col("VIN", OilJob::vin, 170));
        t.getColumns().add(col("Customer", OilJob::owner, 170));
        t.getColumns().add(col("Date", OilJob::date, 95));
        t.getColumns().add(col("Status", j -> switch (j.state()) {
            case NEW -> "waiting";
            case MINE -> "on this dyno";
            case TAKEN -> "on " + nz(j.takenBy());
            case DONE -> "done (" + nz(j.takenBy()) + ")";
        }, 140));
        t.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        t.setPlaceholder(new Label("No power-test jobs in the work orders"));
        VBox.setVgrow(t, Priority.ALWAYS);
        Button go = btn("Start power test ▶", p + "-primary", () -> {
            OilJob j = t.getSelectionModel().getSelectedItem();
            if (j == null) { toast("Select a work order"); return; }
            if (core.select(j) && afterSelect != null) afterSelect.run();
        });
        t.setRowFactory(tv -> {
            TableRow<OilJob> row = new TableRow<>();
            row.setOnMouseClicked(e -> { if (e.getClickCount() == 2 && !row.isEmpty()) go.fire(); });
            return row;
        });
        HBox bar = new HBox(10, h(title), grow(), btn("Refresh", p + "-ghost", core::refreshNow),
                btn("Without order", p + "-ghost", () -> { core.manual(); if (afterSelect != null) afterSelect.run(); }), go);
        bar.setAlignment(Pos.CENTER_LEFT);
        return new VBox(12, bar, t);
    }

    protected Node vehiclePanel() {
        boolean edit = core.phase.get() == Phase.SETUP;
        GridPane g = grid();
        int r = 0;
        g.addRow(r++, key("Vehicle"), td(core.make + " " + core.variant + " · " + core.year));
        g.addRow(r++, key("VIN"), td(core.vin));
        g.addRow(r++, key("Fuel / aspiration"), td(core.fuel + (core.turbo ? " · turbo" : " · naturally aspirated")));
        g.addRow(r++, key("Drive"), td(core.drive + (core.awd && !core.fourWdDyno ? "  ⚠ AWD on 2WD dyno" : "")));
        Spinner<Double> kw = new Spinner<>(20.0, 800.0, core.ratedKw, 1.0);
        kw.setEditable(true);
        kw.setPrefWidth(100);
        kw.setDisable(!edit);
        Spinner<Double> rr = new Spinner<>(2500.0, 9000.0, core.ratedRpm, 100.0);
        rr.setEditable(true);
        rr.setPrefWidth(100);
        rr.setDisable(!edit);
        kw.valueProperty().addListener((o, a, b) -> core.setNominal(b, rr.getValue()));
        rr.valueProperty().addListener((o, a, b) -> core.setNominal(kw.getValue(), b));
        g.addRow(r++, key("Nominal power (manufacturer)"), new HBox(8, kw, key("kW at"), rr, key("rpm")));
        g.addRow(r++, key("Nominal torque (calculated)"), td(DynoCore.f0(core.nominalNm) + " Nm"));
        g.addRow(r++, key("Gearbox"), td(core.gears + "-speed · final drive " + DynoCore.f2(core.finalDrive)));
        ComboBox<Integer> mg = new ComboBox<>(FXCollections.observableArrayList());
        for (int i = 2; i <= core.gears; i++) mg.getItems().add(i);
        mg.setValue(core.measGear);
        mg.valueProperty().addListener((o, a, b) -> { if (b != null) core.setMeasGear(b); });
        g.addRow(r++, key("Measuring gear (ratio ≈ 1:1)"), mg);
        ComboBox<RpmSource> rs = new ComboBox<>(FXCollections.observableArrayList(RpmSource.values()));
        rs.setValue(core.rpmSource);
        rs.setConverter(conv(RpmSource::toString, x -> x.label));
        rs.valueProperty().addListener((o, a, b) -> { if (b != null) core.setRpmSource(b); });
        g.addRow(r, key("RPM source"), rs);
        return new VBox(12, h("Vehicle data"), g);
    }

    protected Node programPanel() {
        GridPane g = grid();
        int r = 0;
        for (Test t : Test.values()) {
            CheckBox cb = new CheckBox(t.label);
            cb.setMinWidth(Region.USE_PREF_SIZE);
            cb.setSelected(core.selected.contains(t));
            cb.selectedProperty().addListener((o, a, b) -> core.toggle(t, b));
            g.addRow(r++, cb, key(switch (t) {
                case POWER -> "dynamic or static run + coast-down (drag power)";
                case FLEX -> core.flexGear + ". gear, road-load simulation";
                case SPEEDO -> "50 / 80 / 100 km/h · ECE R39";
            }));
        }
        ToggleGroup tg = new ToggleGroup();
        HBox meth = new HBox(10);
        for (Method m : Method.values()) {
            RadioButton rb = new RadioButton(m.label);
            rb.setToggleGroup(tg);
            rb.setMinWidth(Region.USE_PREF_SIZE);
            rb.setSelected(core.method == m);
            rb.setOnAction(e -> core.setMethod(m));
            meth.getChildren().add(rb);
        }
        g.addRow(r++, key("Power measurement"), meth);
        Slider acc = new Slider(0.5, 6, core.accelRate);
        acc.setPrefWidth(200);
        acc.setMajorTickUnit(1);
        acc.setShowTickMarks(true);
        acc.setOnMouseReleased(e -> core.setAccel(Math.round(acc.getValue() * 2) / 2.0));
        g.addRow(r++, key("Acceleration (continuous)"), new HBox(8, acc, value(DynoCore.f1(core.accelRate) + " km/h/s")));
        ComboBox<Standard> st = new ComboBox<>(FXCollections.observableArrayList(Standard.values()));
        st.setValue(core.standard);
        st.setConverter(conv(Standard::toString, x -> x.label));
        st.valueProperty().addListener((o, a, b) -> { if (b != null) core.setStandard(b); });
        g.addRow(r, key("Power correction"), st);
        return new VBox(12, h("Test programme"), g);
    }

    protected Node ambientPanel() {
        GridPane g = grid();
        g.addRow(0, key("Ambient temperature"), value(DynoCore.f1(core.ambientC) + " °C"));
        g.addRow(1, key("Air pressure"), value(DynoCore.f0(core.pressureHpa) + " hPa"));
        g.addRow(2, key("Relative humidity"), value(DynoCore.f0(core.humidity) + " %"));
        g.addRow(3, key("Correction " + core.standard.label), value(String.format(java.util.Locale.US, "%.3f", core.correction(core.standard))));
        GridPane all = grid();
        int r = 0;
        for (Standard s : Standard.values()) if (s != Standard.NONE) all.addRow(r++, key(s.label), td(String.format(java.util.Locale.US, "%.3f", core.correction(s))));
        return new VBox(10, h("Ambient data (interface box)"), g, section("Correction factors"), all);
    }

    protected Node checklist() {
        VBox v = new VBox(6, h("Safety / preparation"));
        String[][] items = {{"lift", "Lifting beam lowered, rollers released"}, {"strap", "Vehicle secured with straps / wheel chocks"},
                {"fan", "Cooling fan in front of the radiator, ON"}, {"extraction", "Exhaust extraction connected"},
                {"tyres", "Tyre pressure checked (+0.5 bar on driven axle)"}, {"zone", "No persons in the danger zone"}};
        boolean[] state = {core.liftDown, core.strapped, core.fan, core.extraction, core.tyres, core.zoneClear};
        for (int i = 0; i < items.length; i++) {
            CheckBox cb = new CheckBox(items[i][1]);
            cb.setMinWidth(Region.USE_PREF_SIZE);
            cb.setSelected(state[i]);
            String k = items[i][0];
            cb.setDisable(core.phase.get() != Phase.PREP);
            cb.selectedProperty().addListener((o, a, b) -> core.check(k, b));
            v.getChildren().add(cb);
        }
        Label oil = td("Engine oil " + DynoCore.f0(core.oilC) + " °C (≥ 80 °C for power)");
        oil.getStyleClass().add(core.oilC >= 80 ? p + "-ok" : p + "-warn");
        live.add(() -> { oil.setText("Engine oil " + DynoCore.f0(core.oilC) + " °C (≥ 80 °C for power)"); });
        v.getChildren().add(oil);
        return v;
    }

    // ------------------------------------------------------------------ live

    protected HBox dials(double size) {
        Color face = dialColors[0], ink = dialColors[1], arc = dialColors[2], track = dialColors[3];
        Dial pw = new Dial("Wheel power", "kW", Math.ceil(core.ratedKw * 1.2 / 50) * 50, 1e9, 1, face, ink, arc, track, () -> core.wheelKw);
        Dial rp = new Dial("Engine speed", "rpm", Math.ceil(core.maxRpm() / 1000) * 1000 + 1000, core.ratedRpm * 1.05, 0, face, ink, arc, track, () -> core.rpm);
        Dial sp = new Dial("Roller speed", "km/h", 260, 1e9, 0, face, ink, arc, track, () -> core.v);
        Dial tf = new Dial("Tractive force", "N", 6000, 1e9, 0, face, ink, arc, track, () -> core.force);
        for (Dial d : new Dial[]{pw, rp, sp, tf}) { d.setPrefSize(size, size); live.add(d::draw); }
        HBox h = new HBox(12, pw, rp, sp, tf);
        h.setAlignment(Pos.CENTER);
        return h;
    }

    /** Throttle bar, gear selector, engine, assist — the technician's driving controls. */
    private static Label minW(Label l) { l.setMinWidth(Region.USE_PREF_SIZE); return l; }

    protected Node driverPanel() {
        ProgressBar thr = new ProgressBar(core.throttle);
        thr.setPrefWidth(170);
        Label thv = value("");
        thv.setMinWidth(60);
        Label gearL = new Label();
        gearL.getStyleClass().add(p + "-gear");
        Label stg = key("");
        Runnable u = () -> {
            thr.setProgress(core.throttle);
            thv.setText(DynoCore.f0(core.throttle * 100) + " %");
            gearL.setText(core.gear == 0 ? "N" : String.valueOf(core.gear));
            stg.setText("Stage: " + core.stage.get().name() + (core.test.get() != null ? " · " + core.test.get().label : ""));
        };
        live.add(u);
        u.run();
        HBox gears = new HBox(4);
        Button n = btn("N", p + "-ghost", () -> core.setGear(0));
        gears.getChildren().add(n);
        for (int i = 1; i <= core.gears; i++) { int g = i; gears.getChildren().add(btn(String.valueOf(i), p + "-ghost", () -> core.setGear(g))); }
        CheckBox as = new CheckBox("Driver assist (follows the prompts)");
        as.setMinWidth(Region.USE_PREF_SIZE);
        as.setSelected(core.assist.get());
        as.selectedProperty().addListener((o, a, b) -> core.setAssist(b));
        Button eng = btn(core.engineOn ? "Engine running" : "Start engine", p + "-ghost", core::startEngine);
        eng.setDisable(core.engineOn);
        Label thrK = key("Throttle");
        thrK.setMinWidth(Region.USE_PREF_SIZE);
        HBox thrBox = new HBox(8, thrK, thr, thv, btn("0 %", p + "-ghost", () -> core.setThrottle(0)), btn("50 %", p + "-ghost", () -> core.setThrottle(0.5)),
                btn("100 %", p + "-ghost", () -> core.setThrottle(1)));
        thrBox.setAlignment(Pos.CENTER_LEFT);
        HBox gearBox = new HBox(8, minW(key("Gear")), gearL, gears, grow(), eng);
        gearBox.setAlignment(Pos.CENTER_LEFT);
        return new VBox(8, h("Driver"), thrBox, gearBox, as, stg, key("Keys: ↑ / ↓ throttle, PgUp full, PgDn off, 1–6 gear, 0 / N neutral"));
    }

    protected Node liveValues() {
        GridPane g = grid();
        Label[] l = new Label[8];
        for (int i = 0; i < l.length; i++) l[i] = value("");
        g.addRow(0, key("Wheel power"), l[0], key("Drag power"), l[1]);
        g.addRow(1, key("Engine speed"), l[2], key("Roller speed"), l[3]);
        g.addRow(2, key("Tractive force"), l[4], key("Engine oil"), l[5]);
        g.addRow(3, key("Engine power (est.)"), l[6], key("Torque (est.)"), l[7]);
        Runnable u = () -> {
            l[0].setText(DynoCore.f1(core.wheelKw) + " kW");
            l[1].setText(DynoCore.f1(core.dragKw) + " kW");
            l[2].setText(DynoCore.f0(core.rpm) + " rpm");
            l[3].setText(DynoCore.f1(core.v) + " km/h");
            l[4].setText(DynoCore.f0(core.force) + " N");
            l[5].setText(DynoCore.f0(core.oilC) + " °C");
            double pe = (core.wheelKw + core.dragKw) * core.cf;
            l[6].setText(DynoCore.f1(pe) + " kW");
            l[7].setText(core.rpm > 900 ? DynoCore.f0(pe * 9549 / core.rpm) + " Nm" : "0 Nm");
        };
        live.add(u);
        u.run();
        return g;
    }

    protected Node loadSimPanel() {
        VBox v = new VBox(8, h("Load simulation"));
        ComboBox<LoadMode> m = new ComboBox<>(FXCollections.observableArrayList(LoadMode.SPEED, LoadMode.FORCE, LoadMode.RPM));
        m.setValue(core.loadMode == LoadMode.NONE ? LoadMode.SPEED : core.loadMode);
        m.setConverter(conv(LoadMode::toString, x -> x.label));
        Spinner<Double> t = new Spinner<>(0.0, 8000.0, core.loadTarget, 5.0);
        t.setEditable(true);
        t.setPrefWidth(100);
        boolean on = core.stage.get() == Stage.LOADSIM;
        HBox row = new HBox(8, m, t, key("km/h · N · rpm"), btn(on ? "Apply" : "Start", p + "-ghost", () -> core.setLoad(m.getValue(), t.getValue())),
                btn("Record point", p + "-ghost", core::recordLoadPoint), btn("End", p + "-ghost", core::endLoadSim));
        row.setAlignment(Pos.CENTER_LEFT);
        v.getChildren().add(row);
        for (String r : core.loadRecords) v.getChildren().add(key("• " + r));
        return v;
    }

    protected Node decisionPanel() {
        VBox v = new VBox(10);
        v.getStyleClass().add(p + "-alert");
        switch (core.decision.get()) {
            case AWD -> v.getChildren().addAll(h("⚠ All-wheel drive"), wrap(core.prompt.get()),
                    new HBox(10, btn("✔ Dyno mode activated", p + "-primary", core::awdConfirmed), btn("Cancel", p + "-ghost", core::cancel)));
            case OIL_COLD -> v.getChildren().addAll(h("⚠ Engine not at operating temperature"), wrap(core.prompt.get()),
                    new HBox(10, btn("Warm up (load simulation 80 km/h)", p + "-primary", core::warmUp), btn("Stop", p + "-ghost", core::abort)));
            case THROTTLE, SLIP -> v.getChildren().addAll(h(core.decision.get() == Decision.SLIP ? "⚠ Tyre slip" : "⚠ Throttle released"), wrap(core.prompt.get()),
                    new HBox(10, btn("Repeat measurement", p + "-primary", core::throttleOk), btn("Skip this test", p + "-ghost", core::skipTest)));
            case SPEEDO_ENTRY -> {
                Spinner<Integer> ind = new Spinner<>(0, 300, (int) Math.round(core.v), 1);
                ind.setEditable(true);
                ind.setPrefWidth(90);
                v.getChildren().addAll(h("Speedometer at " + DynoCore.f0(core.v) + " km/h roller speed"),
                        new HBox(10, key("Indicated"), ind, key("km/h"), btn("Accept", p + "-primary", () -> core.enterIndicated(ind.getValue())),
                                btn("Read via OBD (" + DynoCore.f0(core.obdSpeedo()) + ")", p + "-ghost", () -> core.enterIndicated(core.obdSpeedo()))),
                        key("ECE R39: indicated speed never below the true speed, at most 10 % + 4 km/h above."));
            }
            default -> { }
        }
        return v;
    }

    protected Node resultTable() {
        GridPane g = grid();
        int r = 0;
        g.addRow(r++, th("Value"), th("Measured"), th("Nominal / limit"));
        Point mp = core.maxPower, mt = core.maxTorque;
        if (mp != null) {
            Label pw = value(DynoCore.f1(mp.corrected()) + " kW (" + (core.deviation() >= 0 ? "+" : "") + DynoCore.f1(core.deviation()) + " %)");
            pw.getStyleClass().add(core.powerOk() ? p + "-ok" : p + "-bad");
            g.addRow(r++, key("Engine power " + core.standard.label), pw, td(DynoCore.f0(core.ratedKw) + " kW ±10 %"));
            g.addRow(r++, key("  at"), td(DynoCore.f0(mp.rpm()) + " rpm · " + DynoCore.f0(mp.speed()) + " km/h"), td(DynoCore.f0(core.ratedRpm) + " rpm"));
            g.addRow(r++, key("Wheel power / drag power"), td(DynoCore.f1(mp.wheel()) + " / " + DynoCore.f1(mp.drag()) + " kW"), td(""));
            g.addRow(r++, key("Engine power uncorrected"), td(DynoCore.f1(mp.engine()) + " kW × " + String.format(java.util.Locale.US, "%.3f", core.cf)), td(""));
            g.addRow(r++, key("Max. torque"), value(DynoCore.f0(mt.torque()) + " Nm @ " + DynoCore.f0(mt.rpm())), td(DynoCore.f0(core.nominalNm) + " Nm"));
            { Label dg = wrap(core.diagnosis()); dg.setMaxWidth(280); dg.setPrefWidth(280); g.addRow(r++, key("Diagnosis"), dg, td("")); }
        } else g.addRow(r++, key("Engine power"), td(core.results.getOrDefault(Test.POWER, core.selected.contains(Test.POWER) ? "not measured" : "deselected")), td(""));
        if (core.flexTime > 0) g.addRow(r++, key("Flexibility 60–100 km/h"), value(DynoCore.f1(core.flexTime) + " s"), td(core.flexGear + ". gear"));
        for (SpeedoPoint sp : core.speedo) {
            Label l = td(DynoCore.f0(sp.indicated()) + " km/h (" + (sp.deviation() >= 0 ? "+" : "") + DynoCore.f1(sp.deviation()) + " %)");
            l.getStyleClass().add(sp.ok() ? p + "-ok" : p + "-bad");
            g.addRow(r++, key("Speedometer at " + DynoCore.f0(sp.actual()) + " km/h"), l, td("0 … +" + DynoCore.f0(sp.actual() * 0.1 + 4) + " km/h"));
        }
        return g;
    }

    protected Node curveTable() {
        TableView<Point> t = new TableView<>(FXCollections.observableArrayList(core.curve));
        t.getStyleClass().add(p + "-table");
        t.getColumns().add(pcol("rpm", x -> DynoCore.f0(x.rpm())));
        t.getColumns().add(pcol("km/h", x -> DynoCore.f0(x.speed())));
        t.getColumns().add(pcol("Wheel kW", x -> DynoCore.f1(x.wheel())));
        t.getColumns().add(pcol("Drag kW", x -> DynoCore.f1(x.drag())));
        t.getColumns().add(pcol("Engine kW", x -> DynoCore.f1(x.engine())));
        t.getColumns().add(pcol("Corrected kW", x -> DynoCore.f1(x.corrected())));
        t.getColumns().add(pcol("Torque Nm", x -> DynoCore.f0(x.torque())));
        t.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        t.setPrefHeight(260);
        t.setPlaceholder(new Label("No curve"));
        return t;
    }

    protected Node logList(double h) {
        ListView<String> lv = new ListView<>(core.log);
        lv.getStyleClass().add(p + "-log");
        lv.setPrefHeight(h);
        return lv;
    }

    protected Node sendBar() {
        boolean noOrder = core.job.get() == null;
        boolean ok = core.passed();
        Label verdict = new Label(ok ? "✔  Power test OK" : "✘  Power test NOT OK");
        verdict.getStyleClass().addAll(p + "-verdict", ok ? p + "-verdict-ok" : p + "-verdict-bad");
        verdict.setMaxWidth(Double.MAX_VALUE);
        HBox b = new HBox(10, btn(noOrder ? "Finish (no work order)" : "Send protocol to DMS", p + "-primary", () -> core.post(null)), btn("Discard", p + "-ghost", core::cancel));
        VBox v = new VBox(10, verdict, b);
        if (noOrder) { Label n = new Label("Test without work order — the protocol is not sent to the DMS."); n.getStyleClass().add(p + "-bad"); v.getChildren().add(1, n); }
        return v;
    }

    // ------------------------------------------------------------------ helpers

    protected <T> javafx.util.StringConverter<T> conv(Function<T, String> unused, Function<T, String> f) {
        return new javafx.util.StringConverter<>() {
            public String toString(T t) { return t == null ? "" : f.apply(t); }
            public T fromString(String s) { return null; }
        };
    }

    protected Label wrap(String s) { Label l = td(s); l.setWrapText(true); l.setMaxWidth(560); return l; }

    protected GridPane grid() { GridPane g = new GridPane(); g.setHgap(14); g.setVgap(6); return g; }

    protected Region grow() { Region r = new Region(); HBox.setHgrow(r, Priority.ALWAYS); return r; }

    protected ScrollPane scroll(Node n) { ScrollPane sc = new ScrollPane(n); sc.setFitToWidth(true); sc.getStyleClass().add(p + "-scroll"); return sc; }

    protected Label h(String s) { return lbl(s, "-h"); }

    protected Label section(String s) { return lbl(s, "-section"); }

    protected Label th(String s) { return lbl(s, "-th"); }

    protected Label td(String s) { return lbl(s, "-td"); }

    protected Label key(String s) { return lbl(s, "-muted"); }

    protected Label value(String s) { return lbl(s, "-value"); }

    private Label lbl(String s, String c) { Label l = new Label(s); l.getStyleClass().add(p + c); return l; }

    protected Button btn(String t, String cls, Runnable r) {
        Button b = new Button(t);
        for (String c : cls.split(" ")) b.getStyleClass().add(c);
        b.setOnAction(e -> r.run());
        b.setMinWidth(Region.USE_PREF_SIZE);
        b.setFocusTraversable(false);
        return b;
    }

    protected void toast(String m) {
        Label l = new Label(m);
        l.getStyleClass().add(p + "-toast");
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

    private static TableColumn<Point, String> pcol(String n, Function<Point, String> f) {
        TableColumn<Point, String> c = new TableColumn<>(n);
        c.setCellValueFactory(d -> new SimpleStringProperty(f.apply(d.getValue())));
        return c;
    }

    protected static String nz(String s) { return s == null || s.isBlank() ? "—" : s; }
}
