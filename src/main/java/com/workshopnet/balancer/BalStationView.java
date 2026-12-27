package com.workshopnet.balancer;

import com.workshopnet.balancer.BalancerCore.*;
import com.workshopnet.oil.JobSelection;
import com.workshopnet.oil.OilJob;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.collections.FXCollections;
import javafx.css.PseudoClass;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.*;
import javafx.util.Duration;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;

/** Shared layout pieces of the three balancer screens (CSS prefix {@code p}); brand views build the frame. */
public abstract class BalStationView {

    protected final BalancerCore core;
    protected final String p;
    protected final BorderPane root = new BorderPane();
    protected final StackPane content = new StackPane();
    protected final VBox toasts = new VBox(8);
    protected final Label vehicle = new Label();
    protected final Map<String, Label> values = new LinkedHashMap<>();
    protected final Button action = new Button();
    protected WheelGraphic graphic;
    protected Node orderPage;
    protected boolean showingOrders = true;

    protected BalStationView(BalancerCore core, String prefix) {
        this.core = core;
        this.p = prefix;
        core.setNotifier(this::toast);
        toasts.setPickOnBounds(false);
        toasts.setAlignment(Pos.TOP_RIGHT);
        toasts.setPadding(new javafx.geometry.Insets(12));
        core.tick.addListener((o, a, b) -> live());
        core.phase.addListener((o, a, b) -> { if (b != Phase.IDLE) showingOrders = false; refreshCenter(); });
        core.wheel.addListener((o, a, b) -> refreshCenter());
        core.job.addListener((o, a, b) -> { renderVehicle(); if (b == null && !core.withoutOrder.get()) { showingOrders = true; refreshCenter(); } });
        core.dossier.addListener((o, a, b) -> renderVehicle());
        core.withoutOrder.addListener((o, a, b) -> { renderVehicle(); if (!b && core.job.get() == null) { showingOrders = true; refreshCenter(); } });
    }

    public BorderPane getRoot() { return root; }

    protected abstract void refreshCenter();

    protected void continueOrSend() {
        if (core.phase.get() == Phase.RESULT) core.post(null);
        else core.next();
    }

    /** Enter continue · Space spin · ← → turn the wheel (Shift = 15°) · P stop in position · A apply weight · R respin · F5 orders. */
    public boolean handleKey(KeyEvent e) {
        if (e.getTarget() instanceof TextInputControl) return false;
        if (e.getEventType() != KeyEvent.KEY_PRESSED) return false;
        double st = e.isShiftDown() ? 15 : 2;
        switch (e.getCode()) {
            case ENTER, F12 -> continueOrSend();
            case SPACE -> core.spin();
            case LEFT -> core.turn(-st);
            case RIGHT -> core.turn(st);
            case P -> core.position();
            case A -> core.place();
            case R -> core.respin();
            case ESCAPE -> core.cancel();
            case F5 -> { if (core.phase.get() != Phase.SPINNING) { showingOrders = true; refreshCenter(); } }
            default -> { return false; }
        }
        return true;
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

    // ------------------------------------------------------------------ panels

    protected Node ordersTable(Runnable afterSelect) {
        TableView<OilJob> t = new TableView<>(core.jobs);
        t.getStyleClass().add(p + "-table");
        JobSelection.keep(t.getSelectionModel(), core.jobs);
        t.getColumns().add(col("Order", OilJob::orderNo, 100));
        t.getColumns().add(col("Job", j -> j.description() == null || j.description().isBlank() ? "Wheel balancing" : j.description(), 160));
        t.getColumns().add(col("Licence plate", OilJob::plate, 120));
        t.getColumns().add(col("Vehicle", OilJob::model, 220));
        t.getColumns().add(col("Customer", OilJob::owner, 190));
        t.getColumns().add(col("Date", OilJob::date, 100));
        t.getColumns().add(col("Status", j -> switch (j.state()) {
            case NEW -> "waiting";
            case MINE -> "on this balancer";
            case TAKEN -> "on " + nz(j.takenBy());
            case DONE -> "done (" + nz(j.takenBy()) + ")";
        }, 150));
        t.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        t.setPlaceholder(new Label("No wheel balancing jobs in the work orders"));
        VBox.setVgrow(t, Priority.ALWAYS);
        Button go = new Button("Start job  ▶");
        go.getStyleClass().add(p + "-primary");
        go.setOnAction(e -> {
            OilJob j = t.getSelectionModel().getSelectedItem();
            if (j == null) { toast("Select a work order"); return; }
            if (core.select(j) && afterSelect != null) afterSelect.run();
        });
        t.setRowFactory(tv -> {
            TableRow<OilJob> row = new TableRow<>();
            row.setOnMouseClicked(e -> { if (e.getClickCount() == 2 && !row.isEmpty()) go.fire(); });
            return row;
        });
        Button manual = new Button("Job without order");
        manual.getStyleClass().add(p + "-ghost");
        manual.setOnAction(e -> { core.manual(); if (afterSelect != null) afterSelect.run(); });
        Button refresh = new Button("Refresh");
        refresh.getStyleClass().add(p + "-ghost");
        refresh.setOnAction(e -> core.refreshNow());
        Region s = new Region();
        HBox.setHgrow(s, Priority.ALWAYS);
        Label h = new Label("Wheel balancing jobs from the work orders");
        h.getStyleClass().add(p + "-h");
        return new VBox(12, new HBox(10, h, s, refresh, manual, go), t);
    }

    /** Rim data + weight mode + live values. */
    protected VBox valuePanel(String valueCls) {
        VBox box = new VBox(9);
        ComboBox<WeightType> type = new ComboBox<>(FXCollections.observableArrayList(WeightType.values()));
        type.valueProperty().bindBidirectional(core.weightType);
        type.setConverter(new javafx.util.StringConverter<>() {
            public String toString(WeightType t) { return t == null ? "" : t.label; }
            public WeightType fromString(String s) { return null; }
        });
        type.setMaxWidth(Double.MAX_VALUE);
        box.getChildren().add(new VBox(3, key("Weight mode"), type));
        for (String k : new String[]{"Wheel", "Rim  Ø × width", "Distance", "Static / couple", "Next weight", "Weights used"}) {
            Label v = new Label("—");
            v.getStyleClass().add(valueCls);
            values.put(k, v);
            box.getChildren().add(new VBox(2, key(k), v));
        }
        return box;
    }

    /** Four-wheel overview with the state of each wheel. */
    protected HBox wheelStrip(String cellCls) {
        HBox h = new HBox(8);
        for (Wheel w : Wheel.values()) {
            WheelResult r = core.result(w).orElse(null);
            String t = w.name() + "  " + (r == null ? (w == core.wheel.get() && core.phase.get() != Phase.IDLE ? "on shaft" : "open")
                    : (core.wheelOk(r) ? "✔ " : "✘ ") + BalancerCore.f0(r.weightsGrams()) + " g");
            Label l = new Label(t);
            l.getStyleClass().add(cellCls);
            l.pseudoClassStateChanged(PseudoClass.getPseudoClass("current"), w == core.wheel.get() && r == null);
            l.pseudoClassStateChanged(PseudoClass.getPseudoClass("done"), r != null && core.wheelOk(r));
            l.pseudoClassStateChanged(PseudoClass.getPseudoClass("bad"), r != null && !core.wheelOk(r));
            l.setMaxWidth(Double.MAX_VALUE);
            HBox.setHgrow(l, Priority.ALWAYS);
            h.getChildren().add(l);
        }
        return h;
    }

    protected Node resultGrid() {
        GridPane g = new GridPane();
        g.setHgap(20);
        g.setVgap(8);
        String[] head = {"", "Rim", "Inner (before → after)", "Outer (before → after)", "Static / couple", "Weights", ""};
        for (int i = 0; i < head.length; i++) {
            Label l = new Label(head[i]);
            l.getStyleClass().add(p + "-th");
            g.add(l, i, 0);
        }
        int r = 1;
        for (Wheel w : Wheel.values()) {
            WheelResult res = core.result(w).orElse(null);
            g.add(td(w.label), 0, r);
            if (res == null) { g.add(td("not balanced"), 1, r++); continue; }
            g.add(td(BalancerCore.f1(res.diameter()) + "\" × " + BalancerCore.f1(res.width()) + "\""), 1, r);
            g.add(td(BalancerCore.f0(res.inBefore()) + " → " + BalancerCore.f0(res.inAfter()) + " g"), 2, r);
            g.add(td(BalancerCore.f0(res.outBefore()) + " → " + BalancerCore.f0(res.outAfter()) + " g"), 3, r);
            g.add(td(BalancerCore.f0(res.staticAfter()) + " / " + BalancerCore.f0(res.coupleAfter()) + " g"), 4, r);
            g.add(td(res.weightCount() + " × · " + BalancerCore.f0(res.weightsGrams()) + " g"), 5, r);
            Label v = td(core.wheelOk(res) ? "✔ OK" : "✘ NOT OK");
            v.getStyleClass().add(core.wheelOk(res) ? p + "-ok" : p + "-bad");
            g.add(v, 6, r);
            r++;
        }
        return g;
    }

    protected Node protocolPanel() {
        boolean ok = core.passed();
        Label verdict = new Label(ok ? "✔  All four wheels balanced" : "✘  Balancing not completed");
        verdict.getStyleClass().addAll(p + "-verdict", ok ? p + "-verdict-ok" : p + "-verdict-bad");
        verdict.setMaxWidth(Double.MAX_VALUE);
        boolean noOrder = core.job.get() == null;
        Button send = new Button(noOrder ? "Finish (no work order)" : "Send protocol to DMS");
        send.getStyleClass().add(p + "-primary");
        send.setOnAction(e -> core.post(null));
        Button cancel = new Button("Discard");
        cancel.getStyleClass().add(p + "-ghost");
        cancel.setOnAction(e -> core.cancel());
        double saving = Math.max(0, core.classicGrams() - core.usedGrams());
        Label w = new Label("Weights used " + BalancerCore.f0(core.usedGrams()) + " g" + (core.mode == Mode.DYNAMIC ? "" : " · saving " + BalancerCore.f0(saving) + " g against classic two-plane balancing")
                + " · limits: " + switch (core.mode) {
                    case DYNAMIC -> "≤ 5 g per plane";
                    case ONE_PLANE -> "static ≤ 7 g, couple ≤ 20 g";
                    case SMART -> "SmartWeight static ≤ 7 g, couple ≤ 20 g";
                });
        w.getStyleClass().add(p + "-muted");
        w.setWrapText(true);
        VBox v = new VBox(16, verdict, resultGrid(), w, new HBox(10, send, cancel));
        if (noOrder) {
            Label n = new Label("Job without work order — the protocol is not sent to the DMS.");
            n.getStyleClass().add(p + "-bad");
            v.getChildren().add(1, n);
        }
        return v;
    }

    protected String actionText() {
        return switch (core.phase.get()) {
            case IDLE -> "Select order";
            case DATA -> core.autoData ? "Measure rim ▶" : "Gauge arm ▶";
            case READY -> "START ▶";
            case SPINNING -> core.checkSpin.get() ? "Check spin…" : "Measuring…";
            case WEIGHTS -> core.nextWeight() == null ? "Check spin ▶" : core.inPosition() ? "Apply weight ▶" : "Position ▶";
            case CHECKED -> core.wheel.get().ordinal() < 3 ? "Next wheel ▶" : "Result ▶";
            case RESULT -> "Send to DMS ▶";
        };
    }

    protected void live() {
        if (!values.isEmpty()) {
            Wheel w = core.wheel.get();
            values.get("Wheel").setText(core.phase.get() == Phase.IDLE ? "—" : w.label + (core.checkSpin.get() ? " · check" : ""));
            values.get("Rim  Ø × width").setText(core.diameter.get() > 0 ? BalancerCore.f1(core.diameter.get()) + "\" × " + BalancerCore.f1(core.width.get()) + "\"" : "—");
            values.get("Distance").setText(core.offset.get() > 0 ? BalancerCore.f0(core.offset.get()) + " mm" : "—");
            boolean m = core.phase.get() == Phase.WEIGHTS || core.phase.get() == Phase.CHECKED;
            values.get("Static / couple").setText(m ? BalancerCore.f0(core.staticG.get()) + " / " + BalancerCore.f0(core.coupleG.get()) + " g" : "—");
            Weight n = core.nextWeight();
            values.get("Next weight").setText(n == null ? "—" : BalancerCore.f0(n.grams) + " g " + (n.plane == 2 ? "centre" : n.plane == 0 ? "inner" : "outer")
                    + (core.inPosition() ? " · in position" : " · turn " + BalancerCore.f0(Math.abs(core.positionError())) + "°"));
            values.get("Weights used").setText(BalancerCore.f0(core.usedGrams() + core.weights.stream().filter(x -> x.placed && core.phase.get() != Phase.CHECKED).mapToDouble(x -> x.grams).sum()) + " g");
        }
        action.setText(actionText());
        action.setDisable(core.phase.get() == Phase.SPINNING || core.phase.get() == Phase.IDLE);
    }

    protected void renderVehicle() {
        OilJob j = core.job.get();
        var d = core.dossier.get();
        vehicle.setText(j == null ? (core.withoutOrder.get() ? "JOB WITHOUT WORK ORDER" : "")
                : nz(j.plate()) + "  ·  " + (d == null ? nz(j.model()) : nz(d.v("make")) + " " + nz(d.v("variant")) + (d.v("tyres_front") != null ? "  ·  " + d.v("tyres_front") : "")));
    }

    protected boolean ordersShown() { return showingOrders || (core.job.get() == null && !core.withoutOrder.get()); }

    protected Label td(String s) {
        Label l = new Label(s);
        l.getStyleClass().add(p + "-td");
        return l;
    }

    protected Label key(String s) {
        Label l = new Label(s);
        l.getStyleClass().add(p + "-muted");
        return l;
    }

    protected Button btn(String t, String cls, Runnable r) {
        Button b = new Button(t);
        for (String c : cls.split(" ")) b.getStyleClass().add(c);
        b.setOnAction(e -> r.run());
        return b;
    }

    protected void toast(String m) {
        Label l = new Label(m);
        l.getStyleClass().add(p + "-toast");
        l.setWrapText(true);
        l.setMaxWidth(420);
        toasts.getChildren().add(0, l);
        new Timeline(new KeyFrame(Duration.seconds(5), e -> toasts.getChildren().remove(l))).play();
    }

    private static TableColumn<OilJob, String> col(String n, Function<OilJob, String> f, double w) {
        TableColumn<OilJob, String> c = new TableColumn<>(n);
        c.setCellValueFactory(d -> new javafx.beans.property.SimpleStringProperty(nz(f.apply(d.getValue()))));
        c.setPrefWidth(w);
        return c;
    }

    protected static String nz(String s) { return s == null || s.isBlank() ? "—" : s; }
}
