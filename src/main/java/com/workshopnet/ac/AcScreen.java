package com.workshopnet.ac;

import com.workshopnet.ac.AcCore.*;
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
import java.util.*;
import java.util.function.Function;

/**
 * Panels shared by the three A/C service screens (CSS prefix {@code p}): work orders, vehicle database,
 * service program, running process with manometers, technician decisions (leak, bad refrigerant,
 * performance), machine stock / maintenance, printout, log and protocol.
 */
public abstract class AcScreen {

    protected final AcCore core;
    protected final String p;
    protected final BorderPane root = new BorderPane();
    protected final StackPane content = new StackPane();
    protected final VBox toasts = new VBox(8);
    protected final Label vehicle = new Label();
    protected final List<Runnable> live = new ArrayList<>();
    protected boolean showingOrders = true;

    protected AcScreen(AcCore core, String prefix) {
        this.core = core;
        this.p = prefix;
        core.setNotifier(this::toast);
        toasts.setPickOnBounds(false);
        toasts.setAlignment(Pos.TOP_RIGHT);
        toasts.setPadding(new Insets(12));
        core.tick.addListener((o, a, b) -> { if (b.intValue() % 3 == 0) for (Runnable r : List.copyOf(live)) r.run(); });
        core.rev.addListener((o, a, b) -> { if (core.phase.get() != Phase.IDLE) showingOrders = false; renderVehicle(); refreshCenter(); });
        core.job.addListener((o, a, b) -> { renderVehicle(); if (b == null && !core.withoutOrder.get()) { showingOrders = true; refreshCenter(); } });
    }

    public BorderPane getRoot() { return root; }

    protected abstract void refreshCenter();

    protected boolean ordersShown() { return showingOrders || core.phase.get() == Phase.IDLE; }

    /** Enter / F12 continue · F2 pause · Esc stop. */
    public boolean handleKey(KeyEvent e) {
        if (e.getTarget() instanceof TextInputControl) return false;
        switch (e.getCode()) {
            case ENTER, F12 -> primary();
            case F2, SPACE -> core.pause();
            case ESCAPE -> { if (core.busy()) core.abort(); else core.cancel(); }
            default -> { return false; }
        }
        return true;
    }

    protected void primary() {
        switch (core.phase.get()) {
            case SETUP -> core.startService();
            case RESULT -> core.post(null);
            case DECISION -> { if (core.decision.get() == Decision.LEAK) core.leakRepaired(); }
            default -> { }
        }
    }

    protected void renderVehicle() {
        OilJob j = core.job.get();
        if (core.spec == null) { vehicle.setText(""); return; }
        vehicle.setText((j == null ? "NO WORK ORDER" : nz(j.plate())) + "  ·  " + core.spec.make() + " " + core.spec.model() + "  ·  " + core.spec.refrigerant() + " " + core.setCharge + " g");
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

    protected Label clock(String cls, String pattern) {
        Label clock = new Label(LocalTime.now().format(DateTimeFormatter.ofPattern(pattern)));
        clock.getStyleClass().add(cls);
        clock.setMinWidth(Region.USE_PREF_SIZE);
        Timeline t = new Timeline(new KeyFrame(Duration.seconds(1), e -> clock.setText(LocalTime.now().format(DateTimeFormatter.ofPattern(pattern)))));
        t.setCycleCount(Timeline.INDEFINITE);
        t.play();
        return clock;
    }

    // ------------------------------------------------------------------ orders

    protected Node ordersTable(String title, Runnable afterSelect) {
        TableView<OilJob> t = new TableView<>(core.jobs);
        t.getStyleClass().add(p + "-table");
        JobSelection.keep(t.getSelectionModel(), core.jobs);
        t.getColumns().add(col("Order", OilJob::orderNo, 100));
        t.getColumns().add(col("Job", j -> j.description() == null || j.description().isBlank() ? "AC Service" : j.description(), 140));
        t.getColumns().add(col("Licence plate", OilJob::plate, 110));
        t.getColumns().add(col("Vehicle", OilJob::model, 200));
        t.getColumns().add(col("VIN", OilJob::vin, 170));
        t.getColumns().add(col("Customer", OilJob::owner, 170));
        t.getColumns().add(col("Date", OilJob::date, 95));
        t.getColumns().add(col("Status", j -> switch (j.state()) {
            case NEW -> "waiting";
            case MINE -> "on this unit";
            case TAKEN -> "on " + nz(j.takenBy());
            case DONE -> "done (" + nz(j.takenBy()) + ")";
        }, 140));
        t.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        t.setPlaceholder(new Label("No A/C service jobs in the work orders"));
        VBox.setVgrow(t, Priority.ALWAYS);
        Button go = btn("Start A/C service  ▶", p + "-primary", () -> {
            OilJob j = t.getSelectionModel().getSelectedItem();
            if (j == null) { toast("Select a work order"); return; }
            if (core.select(j) && afterSelect != null) afterSelect.run();
        });
        t.setRowFactory(tv -> {
            TableRow<OilJob> row = new TableRow<>();
            row.setOnMouseClicked(e -> { if (e.getClickCount() == 2 && !row.isEmpty()) go.fire(); });
            return row;
        });
        Button manual = btn("Service without order", p + "-ghost", () -> { core.manual(); if (afterSelect != null) afterSelect.run(); });
        Button refresh = btn("Refresh", p + "-ghost", core::refreshNow);
        HBox bar = new HBox(10, h(title), grow(), refresh, manual, go);
        bar.setAlignment(Pos.CENTER_LEFT);
        return new VBox(12, bar, t);
    }

    // ------------------------------------------------------------------ vehicle / program

    protected Node vehiclePanel(boolean editable) {
        VehicleSpec s = core.spec;
        GridPane g = grid();
        int r = 0;
        g.addRow(r++, key("Vehicle"), td(s.make() + " " + s.model()));
        g.addRow(r++, key("VIN / model year"), td(core.vin + " · " + core.year));
        g.addRow(r++, key("Refrigerant"), td(s.refrigerant() + "  (unit: " + core.machineRefrigerant + ")"));
        g.addRow(r++, key("Nominal quantity (database)"), td(s.charge() + " g"));
        g.addRow(r++, key("Compressor oil"), td(s.oil() + " · system " + s.oilTotal() + " ml"));
        g.addRow(r++, key("Service ports"), td(s.ports()));
        if (s.hybrid()) {
            Label w = td("Hybrid / electric compressor: POE only, no UV dye, hoses flushed against PAG contamination");
            w.getStyleClass().add(p + "-warn");
            g.addRow(r++, key("Note"), w);
        }
        if (editable) {
            Spinner<Integer> ch = new Spinner<>(10, 3000, core.setCharge, 5);
            ch.setEditable(true);
            ch.setPrefWidth(110);
            ch.valueProperty().addListener((o, a, b) -> core.setCharge(b));
            g.addRow(r++, key("Quantity to charge [g]"), ch);
            ToggleGroup tg = new ToggleGroup();
            HBox hs = new HBox(8);
            for (Hoses h : Hoses.values()) {
                RadioButton rb = new RadioButton(h.label);
                rb.setToggleGroup(tg);
                rb.getStyleClass().add(p + "-radio");
                rb.setMinWidth(Region.USE_PREF_SIZE);
                rb.setSelected(core.hoses == h);
                rb.setOnAction(e -> core.setHoses(h));
                hs.getChildren().add(rb);
            }
            g.addRow(r++, key("Connection"), hs);
        } else {
            g.addRow(r++, key("Quantity to charge"), td(core.setCharge + " g"));
            g.addRow(r++, key("Connection"), td(core.hoses.label));
        }
        return new VBox(12, h("Vehicle data"), g);
    }

    protected Node programPanel() {
        VBox v = new VBox(10, h("Service program"));
        FlowPane modes = new FlowPane(8, 8, btn("Automatic", p + "-ghost", () -> core.program("AUTO")), btn("Recovery only", p + "-ghost", () -> core.program("RECOVER")),
                btn("Vacuum only", p + "-ghost", () -> core.program("VACUUM")), btn("Charge only", p + "-ghost", () -> core.program("CHARGE")),
                btn("Performance test", p + "-ghost", () -> core.program("PERF")));
        v.getChildren().add(modes);
        GridPane g = grid();
        int r = 0;
        for (Step s : Step.values()) {
            CheckBox cb = new CheckBox(s.label);
            cb.getStyleClass().add(p + "-check");
            cb.setMinWidth(Region.USE_PREF_SIZE);
            cb.setSelected(core.selected.contains(s));
            cb.setDisable(core.spec.hybrid() && s == Step.UV);
            cb.selectedProperty().addListener((o, a, b) -> core.toggle(s, b));
            Node param = switch (s) {
                case VACUUM -> spin(1, 120, core.setVacuumMin, 1, core::setVacuum, "min");
                case LEAK -> spin(1, 60, core.setLeakMin, 1, core::setLeak, "min");
                case OIL -> oilBox();
                case UV -> spin(0, 15, core.setUv, 1, core::setUvMl, "ml");
                case CHARGE -> key(core.setCharge + " g " + core.spec.refrigerant());
                case IDENT -> key("purity ≥ 95 %");
                case RISE -> key("rise check");
                default -> key("");
            };
            g.addRow(r++, cb, param);
        }
        Label t = key("Planned machine time ≈ " + AcCore.mmss(core.plannedSeconds()) + " min:s");
        v.getChildren().addAll(g, t);
        return v;
    }

    private Node oilBox() {
        CheckBox auto = new CheckBox("same as drained");
        auto.getStyleClass().add(p + "-check");
        auto.setMinWidth(Region.USE_PREF_SIZE);
        auto.setSelected(core.setOil < 0);
        Spinner<Integer> s = new Spinner<>(0, 150, Math.max(0, core.setOil < 0 ? 10 : core.setOil), 1);
        s.setPrefWidth(80);
        s.setDisable(core.setOil < 0);
        auto.selectedProperty().addListener((o, a, b) -> core.setOil(b ? -1 : s.getValue()));
        s.valueProperty().addListener((o, a, b) -> { if (!auto.isSelected()) core.setOil(b); });
        HBox h = new HBox(8, auto, s, key("ml"));
        h.setAlignment(Pos.CENTER_LEFT);
        return h;
    }

    private Node spin(int min, int max, int val, int step, java.util.function.IntConsumer set, String unit) {
        Spinner<Integer> s = new Spinner<>(min, max, val, step);
        s.setPrefWidth(80);
        s.valueProperty().addListener((o, a, b) -> set.accept(b));
        HBox h = new HBox(6, s, key(unit));
        h.setAlignment(Pos.CENTER_LEFT);
        return h;
    }

    // ------------------------------------------------------------------ process

    /** Step list with state, result and the current step highlighted. */
    protected Node stepList() {
        GridPane g = grid();
        g.setVgap(4);
        int r = 0;
        for (Step s : Step.values()) {
            StepRun run = core.runs.get(s);
            String icon = switch (run.state) {
                case DONE -> "✔";
                case FAILED -> "✘";
                case RUNNING -> "▶";
                case SKIPPED -> "–";
                case ABORTED -> "■";
                default -> "○";
            };
            Label i = new Label(icon);
            i.getStyleClass().add(p + "-step-icon");
            Label n = td(s.label);
            Label res = key(run.state == StepState.RUNNING ? "running…" : run.result);
            String cls = switch (run.state) {
                case DONE -> p + "-ok";
                case FAILED, ABORTED -> p + "-bad";
                case RUNNING -> p + "-run";
                default -> p + "-muted";
            };
            i.getStyleClass().add(cls);
            if (run.state == StepState.RUNNING) n.getStyleClass().add(p + "-run");
            if (run.state == StepState.SKIPPED) n.getStyleClass().add(p + "-muted");
            g.addRow(r++, i, n, res);
        }
        return g;
    }

    /** Big value of the running step + progress + elapsed / remaining machine time. */
    protected Node currentStep() {
        Label name = h("");
        Label big = new Label();
        big.getStyleClass().add(p + "-big");
        Label sub = key("");
        ProgressBar pb = new ProgressBar();
        pb.setMaxWidth(Double.MAX_VALUE);
        Label time = key("");
        Runnable u = () -> {
            Step s = core.current.get();
            name.setText(s == null ? (core.phase.get() == Phase.RESULT ? "Service finished" : "Ready") : s.label + (core.paused.get() ? "  (PAUSE)" : ""));
            big.setText(s == null ? "" : bigValue(s));
            sub.setText(s == null ? "" : subValue(s));
            pb.setProgress(s == null ? (core.phase.get() == Phase.RESULT ? 1 : 0) : core.stepProgress);
            time.setText("Step " + AcCore.mmss(core.stepElapsed()) + " / " + AcCore.mmss(core.stepLength()) + "   ·   machine time " + AcCore.mmss(core.machineT)
                    + "   ·   remaining ≈ " + AcCore.mmss(core.remainingSeconds()));
        };
        live.add(u);
        u.run();
        return new VBox(8, name, big, sub, pb, time);
    }

    protected String bigValue(Step s) {
        return switch (s) {
            case IDENT -> core.stepProgress < 1 ? "analysing…" : AcCore.f1(core.purity) + " %";
            case RECOVER -> core.recovered + " g";
            case RISE -> AcCore.f0(core.riseMbar) + " mbar";
            case DRAIN -> core.drained + " ml";
            case VACUUM -> AcCore.f1(core.absMbar) + " mbar";
            case LEAK -> "+" + AcCore.f1(core.holdRise) + " mbar";
            case OIL -> core.oilIn + " ml";
            case UV -> core.uvIn + " ml";
            case CHARGE -> core.charged + " / " + core.setCharge + " g";
            case HOSES -> core.hoseRecovered + " g";
            case PERF -> AcCore.f1(core.vent) + " °C";
        };
    }

    protected String subValue(Step s) {
        return switch (s) {
            case IDENT -> "Refrigerant purity (limit 95 %)";
            case RECOVER -> "recovered · nominal " + core.spec.charge() + " g · 30 kg/h";
            case RISE -> "pressure rise after recovery";
            case DRAIN -> "used oil (scale ±1 g)";
            case VACUUM -> "absolute pressure · " + AcCore.f1(core.vacuumMin) + " / " + core.setVacuumMin + " min";
            case LEAK -> "pressure rise in " + core.setLeakMin + " min (limit 10 mbar)";
            case OIL -> (core.spec.hybrid() ? "POE" : "PAG") + " oil injected";
            case UV -> "UV dye injected";
            case CHARGE -> core.spec.refrigerant() + " charged (accuracy ±10 g)";
            case HOSES -> "recovered from the service hoses";
            case PERF -> "vent outlet temperature · LP " + AcCore.f1(core.lp) + " bar · HP " + AcCore.f1(core.hp) + " bar";
        };
    }

    protected HBox gauges(Color ring, Color face, Color ink, double size) {
        Manometer lpG = new Manometer("LP", -1, 10, Color.web("#1f5fbf"), face, ink, () -> core.lp);
        Manometer hpG = new Manometer("HP", -1, 30, Color.web("#c62828"), face, ink, () -> core.hp);
        lpG.setPrefSize(size, size);
        hpG.setPrefSize(size, size);
        live.add(lpG::draw);
        live.add(hpG::draw);
        HBox h = new HBox(14, lpG, hpG);
        h.setAlignment(Pos.CENTER);
        return h;
    }

    /** Buttons and text for a pending technician decision. */
    protected Node decisionPanel() {
        VBox v = new VBox(10);
        v.getStyleClass().add(p + "-alert");
        Decision d = core.decision.get();
        if (d == Decision.NONE) return v;
        v.getChildren().addListener((javafx.collections.ListChangeListener<Node>) c -> { for (Node n : v.getChildren()) if (n instanceof Label l) l.setWrapText(true); });
        switch (d) {
            case LEAK -> {
                v.getChildren().addAll(h("⚠ A/C system leakage!"), td("Vacuum rise " + AcCore.f0(core.holdRise) + " mbar in " + core.setLeakMin + " min (limit 10 mbar)."));
                if (!core.leakFound.isBlank()) {
                    Label f = td("Leak located: " + core.leakFound);
                    f.getStyleClass().add(p + "-bad");
                    v.getChildren().add(f);
                }
                v.getChildren().add(new HBox(10, btn("Leak search (UV lamp / forming gas N₂H₂)", p + "-ghost", core::searchLeak),
                        btn("Repair carried out → repeat vacuum + leak test", p + "-primary", core::leakRepaired),
                        btn("Carry on (charge anyway)", p + "-ghost", core::carryOn), btn("Stop service", p + "-ghost", core::abort)));
            }
            case BAD_REFRIGERANT -> v.getChildren().addAll(h("⚠ Bad refrigerant! Read user manual!"), td(core.identResult),
                    key("Purity below 95 % — the unit refuses to recover contaminated refrigerant. Recover with a dedicated recovery unit and dispose of it."),
                    btn("Stop service", p + "-primary", core::abort));
            case PERF_FAIL -> v.getChildren().addAll(h("⚠ Performance test NOT OK"), td(core.perfVerdict),
                    new HBox(10, btn("Repair carried out → repeat test", p + "-primary", core::perfRepaired), btn("Accept result (NOT OK)", p + "-ghost", core::carryOn)));
            case NO_VACUUM -> v.getChildren().addAll(h("⚠ Not enough vacuum! Carry on?"), new HBox(10, btn("Carry on", p + "-ghost", core::carryOn), btn("Stop", p + "-primary", core::abort)));
            case LOW_TANK -> {
                Spinner<Integer> q = new Spinner<>(500, 12000, 5000, 500);
                q.setPrefWidth(110);
                v.getChildren().addAll(h("⚠ Internal vessel too low"), td("Content " + AcCore.f0(core.tankG) + " g — fill from an external " + core.machineRefrigerant + " bottle."),
                        new HBox(10, key("Quantity [g]"), q, btn("Int. vessel filling", p + "-primary", () -> core.fillTank(q.getValue())), btn("Back", p + "-ghost", core::carryOn)));
            }
            default -> { }
        }
        return v;
    }

    // ------------------------------------------------------------------ machine / printout / protocol

    protected Node machinePanel() {
        GridPane g = grid();
        int r = 0;
        g.addRow(r++, th("Stock"), th("Content"), th(""));
        r = stock(g, r, "Internal vessel " + core.machineRefrigerant, AcCore.f0(core.tankG) + " g", core.tankG / 16000, core.tankG < 3000, null);
        r = stock(g, r, "Fresh oil PAG", AcCore.f0(core.pagMl) + " ml", core.pagMl / 250, core.pagMl < 40, "PAG");
        r = stock(g, r, "Fresh oil POE (hybrid)", AcCore.f0(core.poeMl) + " ml", core.poeMl / 250, core.poeMl < 40, "POE");
        r = stock(g, r, "UV dye", AcCore.f0(core.uvMl) + " ml", core.uvMl / 250, core.uvMl < 20, "UV");
        r = stock(g, r, "Used oil bottle", AcCore.f0(core.usedOilMl) + " ml", core.usedOilMl / 250, core.usedOilMl > 150, "USED");
        g.addRow(r++, th("Maintenance"), th("Counter"), th(""));
        r = stock(g, r, "Vacuum pump oil", AcCore.f1(core.pumpOilH) + " / 60 h", core.pumpOilH / 60, core.pumpOilH > 60, "PUMP");
        r = stock(g, r, "Dryer filter", AcCore.f1(core.filterKg) + " / 150 kg", core.filterKg / 150, core.filterKg > 150, "FILTER");
        g.addRow(r, key("Services performed"), td(String.valueOf(core.services)));
        Spinner<Integer> q = new Spinner<>(500, 12000, 4000, 500);
        q.setPrefWidth(110);
        HBox fill = new HBox(10, key("Int. vessel filling [g]"), q, btn("Fill", p + "-ghost", () -> core.fillTank(q.getValue())));
        fill.setAlignment(Pos.CENTER_LEFT);
        fill.setDisable(core.busy());
        return new VBox(12, h("Service unit"), g, fill);
    }

    private int stock(GridPane g, int r, String name, String val, double frac, boolean warn, String action) {
        ProgressBar pb = new ProgressBar(Math.max(0, Math.min(1, frac)));
        pb.setPrefWidth(140);
        Label v = td(val);
        if (warn) v.getStyleClass().add(p + "-bad");
        Node a = action == null ? key("") : btn(switch (action) {
            case "USED" -> "Empty";
            case "PUMP" -> "Oil changed";
            case "FILTER" -> "Filter changed";
            default -> "New bottle";
        }, p + "-ghost", () -> core.refillOil(action));
        g.addRow(r, key(name), new HBox(8, pb, v), a);
        return r + 1;
    }

    protected Node printoutPanel() {
        ListView<String> lv = new ListView<>(core.printout);
        lv.getStyleClass().add(p + "-paper");
        lv.setPrefHeight(420);
        lv.setPrefWidth(330);
        return new VBox(8, h("Printout"), lv);
    }

    protected Node logPanel() {
        ListView<String> lv = new ListView<>(core.log);
        lv.getStyleClass().add(p + "-log");
        lv.setPrefHeight(220);
        return new VBox(8, h("Service log"), lv);
    }

    protected Node protocolPanel() {
        boolean ok = core.passed();
        Label verdict = new Label(ok ? "✔  A/C service OK" : "✘  A/C service NOT OK");
        verdict.getStyleClass().addAll(p + "-verdict", ok ? p + "-verdict-ok" : p + "-verdict-bad");
        verdict.setMaxWidth(Double.MAX_VALUE);
        GridPane g = grid();
        g.addRow(0, th("Step"), th("State"), th("Result"));
        int r = 1;
        for (Step s : Step.values()) {
            StepRun run = core.runs.get(s);
            Label st = td(switch (run.state) {
                case DONE -> "OK";
                case FAILED -> "NOT OK";
                case SKIPPED -> "deselected";
                case ABORTED -> "not performed";
                default -> run.state.name().toLowerCase();
            });
            st.getStyleClass().add(run.state == StepState.DONE ? p + "-ok" : run.state == StepState.SKIPPED ? p + "-muted" : p + "-bad");
            g.addRow(r++, td(s.label), st, key(run.result));
        }
        boolean noOrder = core.job.get() == null;
        Button send = btn(noOrder ? "Finish (no work order)" : "Send protocol to DMS", p + "-primary", () -> core.post(null));
        Button discard = btn("Discard", p + "-ghost", core::cancel);
        VBox v = new VBox(14, verdict, g, new HBox(10, send, discard));
        if (noOrder) {
            Label n = new Label("Service without work order — the protocol is not sent to the DMS.");
            n.getStyleClass().add(p + "-bad");
            v.getChildren().add(1, n);
        }
        return v;
    }

    /** Pressure / temperature diagnosis table used by the performance test. */
    protected Node perfPanel() {
        GridPane g = grid();
        g.addRow(0, th("Value"), th("Measured"), th("Normal"));
        g.addRow(1, td("Low pressure LP"), value(AcCore.f2(core.perfLp > 0 ? core.perfLp : core.lp) + " bar"), key("1.0 … 3.5 bar"));
        g.addRow(2, td("High pressure HP"), value(AcCore.f2(core.perfHp > 0 ? core.perfHp : core.hp) + " bar"), key("8 … 18 bar"));
        g.addRow(3, td("Vent outlet temperature"), value(AcCore.f1(core.perfVent > 0 ? core.perfVent : core.vent) + " °C"), key("2 … 10 °C"));
        g.addRow(4, td("Ambient temperature"), value(AcCore.f1(core.ambient) + " °C"), key("10 … 45 °C"));
        GridPane d = grid();
        d.addRow(0, th("Pattern"), th("Likely cause"));
        d.getColumnConstraints().addAll(new ColumnConstraints(170), new ColumnConstraints());
        d.addRow(1, key("LP low · HP low"), td("Undercharge / leak"));
        d.addRow(2, key("LP high · HP high"), td("Overcharge, condenser fan,\ncondenser blocked"));
        d.addRow(3, key("LP high · HP low"), td("Compressor / control valve"));
        d.addRow(4, key("LP very low · HP normal"), td("Expansion valve / restriction,\niced evaporator"));
        Label v = td(core.perfVerdict.isBlank() ? "Run the performance test to get a verdict." : core.perfVerdict);
        v.setWrapText(true);
        return new VBox(12, h("Performance test / A/C diagnosis"), g, v, section("Diagnosis guide"), d);
    }

    // ------------------------------------------------------------------ small helpers

    protected GridPane grid() {
        GridPane g = new GridPane();
        g.setHgap(16);
        g.setVgap(6);
        return g;
    }

    protected Region grow() {
        Region r = new Region();
        HBox.setHgrow(r, Priority.ALWAYS);
        return r;
    }

    protected ScrollPane scroll(Node n) {
        ScrollPane sc = new ScrollPane(n);
        sc.setFitToWidth(true);
        sc.getStyleClass().add(p + "-scroll");
        return sc;
    }

    protected Label h(String s) { return lbl(s, "-h"); }

    protected Label section(String s) { return lbl(s, "-section"); }

    protected Label th(String s) { return lbl(s, "-th"); }

    protected Label td(String s) { return lbl(s, "-td"); }

    protected Label key(String s) { return lbl(s, "-muted"); }

    protected Label value(String s) { return lbl(s, "-value"); }

    private Label lbl(String s, String cls) {
        Label l = new Label(s);
        l.getStyleClass().add(p + cls);
        return l;
    }

    protected Button btn(String t, String cls, Runnable r) {
        Button b = new Button(t);
        for (String c : cls.split(" ")) b.getStyleClass().add(c);
        b.setOnAction(e -> r.run());
        b.setMinWidth(Region.USE_PREF_SIZE);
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

    protected static String nz(String s) { return s == null || s.isBlank() ? "—" : s; }
}
