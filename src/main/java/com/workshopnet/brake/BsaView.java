package com.workshopnet.brake;

import com.workshopnet.brake.BrakeCore.*;
import com.workshopnet.model.Dossier;
import com.workshopnet.oil.OilJob;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.util.Duration;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * Bosch BSA 43xx style brake system analyser screen: light Bosch frame, program tabs, the
 * analogue display unit with left/right dials, drag pointers and LCD readouts, difference bar,
 * axle sequence and the infrared remote control (START, pedal, S = store, NEXT, repeat, STOP).
 */
public class BsaView {

    private final BrakeCore core;
    private final BorderPane root = new BorderPane();
    private final StackPane pages = new StackPane();
    private final Map<String, Node> pageMap = new LinkedHashMap<>();
    private final Map<String, Button> tabs = new LinkedHashMap<>();
    private final VBox toasts = new VBox(8);
    private BrakeGauge left, right;
    private final Label vehicle = new Label("No vehicle selected");
    private final HBox steps = new HBox(8);
    private final Region diffFill = new Region();
    private final Label diffLabel = new Label("0 %");
    private final Label prompt = new Label();
    private final Label speedL = new Label(), pedalL = new Label();
    private final Label[] sideVals = new Label[6];
    private final VBox resultBox = new VBox(12);
    private final TableView<AxleResult> axleTable = new TableView<>();
    private final Button pedalBtn = new Button("BRAKE PEDAL");

    public BsaView(BrakeCore core) {
        this.core = core;
        core.setNotifier(this::toast);
        left = new BrakeGauge("LEFT", core.scaleKn, false, Color.web("#005691"));
        right = new BrakeGauge("RIGHT", core.scaleKn, false, Color.web("#005691"));
        build();
        core.tick.addListener((o, a, b) -> live());
        core.phase.addListener((o, a, b) -> { renderSteps(); if (b == Phase.RESULT) { renderResult(); show("Result"); } });
        core.axle.addListener((o, a, b) -> renderSteps());
        core.autoPedal.addListener((o, a, b) -> renderSteps());
        core.job.addListener((o, a, b) -> renderVehicle());
        core.dossier.addListener((o, a, b) -> renderVehicle());
        core.results.addListener((javafx.collections.ListChangeListener<AxleResult>) c -> axleTable.refresh());
        renderSteps();
        renderVehicle();
    }

    public BorderPane getRoot() { return root; }

    private void build() {
        root.getStyleClass().add("bsa-root");
        Label brand = new Label("BOSCH");
        brand.getStyleClass().add("bsa-brand");
        Label modelL = new Label(core.model + "  ·  Brake system analyser");
        modelL.getStyleClass().add("bsa-model");
        vehicle.getStyleClass().add("bsa-vehicle");
        Label net = new Label();
        net.textProperty().bind(core.status);
        net.getStyleClass().add("bsa-net");
        core.online.addListener((o, a, b) -> net.pseudoClassStateChanged(javafx.css.PseudoClass.getPseudoClass("off"), !b));
        ComboBox<Technician> tech = new ComboBox<>();
        tech.getItems().setAll(core.technicians);
        tech.valueProperty().bindBidirectional(core.technician);
        tech.setConverter(new javafx.util.StringConverter<>() {
            public String toString(Technician t) { return t == null ? "" : t.name(); }
            public Technician fromString(String s) { return null; }
        });
        Label clock = new Label();
        clock.getStyleClass().add("bsa-clock");
        Timeline t = new Timeline(new KeyFrame(Duration.seconds(1), e -> clock.setText(LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm")))));
        t.setCycleCount(Timeline.INDEFINITE);
        t.play();
        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);
        vehicle.setMinWidth(120);
        vehicle.setMaxWidth(620);
        Label dl = new Label(core.sync.dLoc());
        dl.setMinWidth(Region.USE_PREF_SIZE);
        clock.setMinWidth(Region.USE_PREF_SIZE);
        net.setMinWidth(Region.USE_PREF_SIZE);
        modelL.setMinWidth(Region.USE_PREF_SIZE);
        tech.setMinWidth(170);
        HBox head = new HBox(18, new VBox(0, brand, modelL), vehicle, sp, net, tech, dl, clock);
        head.setAlignment(Pos.CENTER_LEFT);
        head.getStyleClass().add("bsa-header");

        HBox tabBar = new HBox(2);
        tabBar.getStyleClass().add("bsa-tabs");
        for (String n : List.of("Order", "Brake test", "Result", "Settings")) {
            Button b = new Button(n);
            b.getStyleClass().add("bsa-tab");
            b.setOnAction(e -> show(n));
            tabs.put(n, b);
            tabBar.getChildren().add(b);
        }
        root.setTop(new VBox(head, tabBar));

        pageMap.put("Order", orderPage());
        pageMap.put("Brake test", testPage());
        pageMap.put("Result", resultPage());
        pageMap.put("Settings", settingsPage());
        toasts.setPickOnBounds(false);
        toasts.setAlignment(Pos.TOP_RIGHT);
        toasts.setPadding(new Insets(12));
        root.setCenter(new StackPane(pages, toasts));
        show("Order");
    }

    private void show(String n) {
        pages.getChildren().setAll(pageMap.get(n));
        tabs.forEach((k, b) -> { b.getStyleClass().remove("bsa-tab-active"); if (k.equals(n)) b.getStyleClass().add("bsa-tab-active"); });
    }

    // ------------------------------------------------------------------ order

    private Node orderPage() {
        TableView<OilJob> t = new TableView<>(core.jobs);
        com.workshopnet.oil.JobSelection.keep(t.getSelectionModel(), core.jobs);
        t.getStyleClass().add("bsa-table");
        t.getColumns().add(col("Order", OilJob::orderNo, 100));
        t.getColumns().add(col("Pos", j -> String.valueOf(j.position()), 50));
        t.getColumns().add(col("Licence plate", OilJob::plate, 120));
        t.getColumns().add(col("Vehicle", OilJob::model, 220));
        t.getColumns().add(col("Customer", OilJob::owner, 200));
        t.getColumns().add(col("Date", OilJob::date, 100));
        t.getColumns().add(col("Status", j -> switch (j.state()) {
            case NEW -> "waiting";
            case MINE -> "on this tester";
            case TAKEN -> "on " + nz(j.takenBy());
            case DONE -> "tested by " + nz(j.takenBy());
        }, 170));
        t.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        t.setPlaceholder(new Label("No brake tests in the work orders"));
        Button take = new Button("Load vehicle  ▶");
        take.getStyleClass().add("bsa-primary");
        take.setOnAction(e -> {
            OilJob j = t.getSelectionModel().getSelectedItem();
            if (j == null) { toast("Select an order"); return; }
            if (j.state() == OilJob.State.TAKEN || j.state() == OilJob.State.DONE) { toast("Order " + j.orderNo() + " is not available here"); return; }
            core.select(j);
            show("Brake test");
        });
        t.setRowFactory(tv -> {
            TableRow<OilJob> row = new TableRow<>();
            row.setOnMouseClicked(e -> { if (e.getClickCount() == 2) take.fire(); });
            return row;
        });
        Button free = new Button("Test without order");
        free.getStyleClass().add("bsa-ghost");
        free.setOnAction(e -> { core.job.set(null); show("Brake test"); });
        Button refresh = new Button("Refresh");
        refresh.getStyleClass().add("bsa-ghost");
        refresh.setOnAction(e -> core.refreshNow());
        Label h = new Label("Work orders with brake test (Workshop-Net DId " + BrakeCore.DID + ")");
        h.getStyleClass().add("bsa-h2");
        Region s = new Region();
        HBox.setHgrow(s, Priority.ALWAYS);
        VBox v = new VBox(12, new HBox(10, h, s, refresh, free, take), t);
        VBox.setVgrow(t, Priority.ALWAYS);
        v.setPadding(new Insets(16));
        return v;
    }

    // ------------------------------------------------------------------ test

    private Node testPage() {
        steps.setAlignment(Pos.CENTER_LEFT);
        prompt.getStyleClass().add("bsa-prompt");
        prompt.textProperty().bind(core.prompt);
        prompt.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(prompt, Priority.ALWAYS);
        HBox top = new HBox(16, steps, prompt);
        top.setAlignment(Pos.CENTER_LEFT);
        top.getStyleClass().add("bsa-stepbar");

        // display unit: two dials + centre column
        VBox centre = new VBox(10);
        centre.setAlignment(Pos.TOP_CENTER);
        centre.setPrefWidth(170);
        Label dh = new Label("ΔF");
        dh.getStyleClass().add("bsa-du-h");
        StackPane bar = new StackPane();
        bar.getStyleClass().add("bsa-diffbar");
        bar.setPrefSize(46, 240);
        bar.setMaxSize(46, 240);
        diffFill.getStyleClass().add("bsa-difffill");
        diffFill.setMaxHeight(0);
        StackPane.setAlignment(diffFill, Pos.BOTTOM_CENTER);
        Region limit = new Region();
        limit.getStyleClass().add("bsa-difflimit");
        limit.setMaxHeight(2);
        StackPane.setAlignment(limit, Pos.BOTTOM_CENTER);
        StackPane.setMargin(limit, new Insets(0, 0, 240 * BrakeCore.DIFF_LIMIT / 40 - 1, 0));
        bar.getChildren().addAll(diffFill, limit);
        diffLabel.getStyleClass().add("bsa-du-v");
        Label limitL = new Label("limit " + (int) BrakeCore.DIFF_LIMIT + " %");
        limitL.getStyleClass().add("bsa-du-s");
        speedL.getStyleClass().add("bsa-du-s");
        pedalL.getStyleClass().add("bsa-du-s");
        centre.getChildren().addAll(dh, bar, diffLabel, limitL, new Separator(), pedalL, speedL);

        GridPane sideGrid = new GridPane();
        String[] keys = {"Weight", "Rolling resistance", "Ovality"};
        for (int i = 0; i < 6; i++) {
            sideVals[i] = new Label("—");
            sideVals[i].getStyleClass().add("bsa-lcd");
        }
        VBox lBox = new VBox(6), rBox = new VBox(6);
        for (int i = 0; i < 3; i++) {
            Label k1 = new Label(keys[i]);
            k1.getStyleClass().add("bsa-du-s");
            Label k2 = new Label(keys[i]);
            k2.getStyleClass().add("bsa-du-s");
            lBox.getChildren().add(new HBox(8, k1, spacer(), sideVals[i]));
            rBox.getChildren().add(new HBox(8, k2, spacer(), sideVals[3 + i]));
        }
        VBox leftCol = new VBox(8, left, lBox);
        VBox rightCol = new VBox(8, right, rBox);
        HBox.setHgrow(leftCol, Priority.ALWAYS);
        HBox.setHgrow(rightCol, Priority.ALWAYS);
        VBox.setVgrow(left, Priority.ALWAYS);
        VBox.setVgrow(right, Priority.ALWAYS);
        HBox unit = new HBox(18, leftCol, centre, rightCol);
        unit.getStyleClass().add("bsa-unit");
        VBox.setVgrow(unit, Priority.ALWAYS);

        // remote control
        Button start = rc("▶  START", "bsa-rc-green");
        start.setOnAction(e -> core.startAxle());
        pedalBtn.getStyleClass().addAll("bsa-rc", "bsa-rc-pedal");
        pedalBtn.setOnMousePressed(e -> core.pedal(true));
        pedalBtn.setOnMouseReleased(e -> core.pedal(false));
        Button store = rc("S  STORE", null);
        store.setOnAction(e -> core.store());
        Button next = rc("NEXT  ▶▶", "bsa-rc-blue");
        next.setOnAction(e -> core.next());
        Button repeat = rc("↺  REPEAT", null);
        repeat.setOnAction(e -> core.repeat());
        Button stop = rc("■  STOP", "bsa-rc-red");
        stop.setOnAction(e -> core.cancel());
        CheckBox auto = new CheckBox("Automatic mode (pedal profile)");
        auto.selectedProperty().bindBidirectional(core.autoPedal);
        CheckBox awd = new CheckBox("4WD vehicle");
        awd.selectedProperty().bindBidirectional(core.fourWd);
        Label hint = new Label("Keys: Enter = START · hold Space = pedal · S = store · N = next · Esc = stop");
        hint.getStyleClass().add("bsa-muted");
        HBox rcRow = new HBox(10, start, pedalBtn, store, next, repeat, stop);
        rcRow.setAlignment(Pos.CENTER_LEFT);
        VBox remote = new VBox(8, new HBox(14, new Label("Remote control"), auto, awd), rcRow, hint);
        remote.getStyleClass().add("bsa-remote");

        axleTable.setItems(core.results);
        axleTable.getStyleClass().add("bsa-table");
        axleTable.getColumns().add(rcol("Axle", r -> r.axle().label, 110));
        axleTable.getColumns().add(rcol("Weight kg", r -> BrakeCore.f0(r.weightL() + r.weightR()), 80));
        axleTable.getColumns().add(rcol("F left kN", r -> BrakeCore.f2(r.maxL()), 80));
        axleTable.getColumns().add(rcol("F right kN", r -> BrakeCore.f2(r.maxR()), 80));
        axleTable.getColumns().add(rcol("ΔF %", r -> BrakeCore.f0(r.diff()), 60));
        axleTable.getColumns().add(rcol("Ovality L/R %", r -> r.axle() == Axle.PARKING ? "—" : BrakeCore.f0(r.ovalL()) + " / " + BrakeCore.f0(r.ovalR()), 100));
        axleTable.getColumns().add(rcol("Roll. res. kN", r -> BrakeCore.f2(r.rollL()) + " / " + BrakeCore.f2(r.rollR()), 100));
        axleTable.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        axleTable.setPrefHeight(150);
        axleTable.setPlaceholder(new Label("No axle measured yet"));

        HBox bottom = new HBox(12, remote, axleTable);
        HBox.setHgrow(axleTable, Priority.ALWAYS);
        VBox v = new VBox(12, top, unit, bottom);
        v.setPadding(new Insets(12, 16, 14, 16));
        return v;
    }

    private Button rc(String text, String cls) {
        Button b = new Button(text);
        b.getStyleClass().add("bsa-rc");
        if (cls != null) b.getStyleClass().add(cls);
        b.setFocusTraversable(false);
        return b;
    }

    private void renderSteps() {
        steps.getChildren().clear();
        Phase p = core.phase.get();
        Axle cur = core.axle.get();
        for (Axle a : Axle.values()) {
            Label l = new Label(a.label);
            l.getStyleClass().add("bsa-step");
            boolean done = core.result(a).isPresent() && !(a == cur && p != Phase.AXLE_DONE && p != Phase.PEAK && p != Phase.RESULT);
            if (a == cur && p != Phase.IDLE && p != Phase.RESULT) l.getStyleClass().add("bsa-step-active");
            else if (done) l.getStyleClass().add("bsa-step-done");
            steps.getChildren().add(l);
        }
        Label r = new Label("Result");
        r.getStyleClass().addAll("bsa-step", p == Phase.RESULT ? "bsa-step-active" : "x");
        steps.getChildren().add(r);
        pedalBtn.setDisable(core.autoPedal.get() || !(p == Phase.READY || p == Phase.BRAKING));
    }

    private void live() {
        boolean hold = core.phase.get() == Phase.PEAK || core.phase.get() == Phase.AXLE_DONE;
        left.set(core.forceL.get(), core.maxL.get(), core.slipL.get(), hold);
        right.set(core.forceR.get(), core.maxR.get(), core.slipR.get(), hold);
        double d = Math.min(40, core.diff.get());
        diffFill.setMaxHeight(240 * d / 40);
        diffFill.setPrefHeight(240 * d / 40);
        diffFill.getStyleClass().removeAll("warn", "bad");
        if (core.diff.get() > BrakeCore.DIFF_LIMIT) diffFill.getStyleClass().add("bad");
        else if (core.diff.get() > BrakeCore.DIFF_WARN) diffFill.getStyleClass().add("warn");
        diffLabel.setText(BrakeCore.f0(core.diff.get()) + " %");
        pedalL.setText("Pedal force  " + BrakeCore.f0(core.pedalN.get()) + " N");
        speedL.setText("Test speed  " + String.format(Locale.US, "%.1f", core.rollerSpeed.get()) + " km/h");
        sideVals[0].setText(BrakeCore.f0(core.weightL.get()) + " kg");
        sideVals[1].setText(BrakeCore.f2(core.rollL.get()) + " kN");
        sideVals[2].setText(BrakeCore.f0(core.ovalL.get()) + " %");
        sideVals[3].setText(BrakeCore.f0(core.weightR.get()) + " kg");
        sideVals[4].setText(BrakeCore.f2(core.rollR.get()) + " kN");
        sideVals[5].setText(BrakeCore.f0(core.ovalR.get()) + " %");
        boolean ovalBad = core.ovalL.get() > BrakeCore.OVAL_LIMIT;
        sideVals[2].pseudoClassStateChanged(javafx.css.PseudoClass.getPseudoClass("bad"), ovalBad);
        sideVals[5].pseudoClassStateChanged(javafx.css.PseudoClass.getPseudoClass("bad"), core.ovalR.get() > BrakeCore.OVAL_LIMIT);
        sideVals[1].pseudoClassStateChanged(javafx.css.PseudoClass.getPseudoClass("bad"), core.rollL.get() > BrakeCore.ROLL_LIMIT);
        sideVals[4].pseudoClassStateChanged(javafx.css.PseudoClass.getPseudoClass("bad"), core.rollR.get() > BrakeCore.ROLL_LIMIT);
    }

    private void renderVehicle() {
        OilJob j = core.job.get();
        Dossier d = core.dossier.get();
        if (j == null) { vehicle.setText("No vehicle selected"); return; }
        vehicle.setText(nz(j.plate()) + "   " + (d == null ? nz(j.model()) : nz(d.v("make")) + " " + nz(d.v("variant"))) + "   · " + j.orderNo());
    }

    // ------------------------------------------------------------------ result

    private Node resultPage() {
        ScrollPane sp = new ScrollPane(resultBox);
        sp.setFitToWidth(true);
        sp.getStyleClass().add("bsa-scroll");
        resultBox.setPadding(new Insets(16));
        renderResult();
        return sp;
    }

    private void renderResult() {
        resultBox.getChildren().clear();
        if (core.results.isEmpty()) {
            resultBox.getChildren().add(new Label("No test result yet — run the brake test first."));
            return;
        }
        boolean ok = core.passed();
        Label verdict = new Label(ok ? "✔  BRAKE TEST PASSED" : "✘  BRAKE TEST NOT OK");
        verdict.getStyleClass().addAll("bsa-verdict", ok ? "ok" : "bad");
        GridPane g = new GridPane();
        g.getStyleClass().add("bsa-resgrid");
        g.setHgap(28);
        g.setVgap(8);
        String[] head = {"", "Weight kg", "Brake force L kN", "Brake force R kN", "Difference %", "Ovality L / R %", "Rolling res. L / R kN"};
        for (int i = 0; i < head.length; i++) {
            Label h = new Label(head[i]);
            h.getStyleClass().add("bsa-th");
            g.add(h, i, 0);
        }
        int row = 1;
        for (AxleResult r : core.results) {
            g.add(bold(r.axle().label), 0, row);
            g.add(td(r.axle() == Axle.PARKING ? "—" : BrakeCore.f0(r.weightL() + r.weightR())), 1, row);
            g.add(td(BrakeCore.f2(r.maxL())), 2, row);
            g.add(td(BrakeCore.f2(r.maxR())), 3, row);
            g.add(flag(BrakeCore.f0(r.diff()), r.axle() == Axle.PARKING || r.diff() <= BrakeCore.DIFF_LIMIT), 4, row);
            g.add(flag(r.axle() == Axle.PARKING ? "—" : BrakeCore.f0(r.ovalL()) + " / " + BrakeCore.f0(r.ovalR()),
                    Math.max(r.ovalL(), r.ovalR()) <= BrakeCore.OVAL_LIMIT), 5, row);
            g.add(flag(BrakeCore.f2(r.rollL()) + " / " + BrakeCore.f2(r.rollR()), Math.max(r.rollL(), r.rollR()) <= BrakeCore.ROLL_LIMIT), 6, row);
            row++;
        }
        HBox eff = new HBox(20,
                effBox("Service brake efficiency", core.serviceEfficiency(), BrakeCore.SERVICE_MIN),
                effBox("Parking brake efficiency", core.parkingEfficiency(), BrakeCore.PARKING_MIN),
                effBox("Test weight", core.totalWeightKg(), -1));
        Button send = new Button("Send result to DMS");
        send.getStyleClass().add("bsa-primary");
        send.setDisable(core.phase.get() != Phase.RESULT);
        send.setOnAction(e -> core.post(() -> { renderResult(); show("Order"); }));
        Button again = new Button("Repeat test");
        again.getStyleClass().add("bsa-ghost");
        again.setOnAction(e -> { OilJob j = core.job.get(); core.cancel(); if (j != null) core.select(j); show("Brake test"); });
        VBox panel = new VBox(16, verdict, g, eff, new HBox(10, send, again));
        panel.getStyleClass().add("bsa-panel");
        resultBox.getChildren().add(panel);
    }

    private Node effBox(String title, double v, double min) {
        Label t = new Label(title);
        t.getStyleClass().add("bsa-muted");
        Label val = new Label(min < 0 ? BrakeCore.f0(v) + " kg" : BrakeCore.f0(v) + " %");
        val.getStyleClass().add("bsa-eff");
        if (min >= 0) val.pseudoClassStateChanged(javafx.css.PseudoClass.getPseudoClass("bad"), v < min);
        Label lim = new Label(min < 0 ? "front + rear axle" : "minimum " + (int) min + " %");
        lim.getStyleClass().add("bsa-muted");
        VBox b = new VBox(4, t, val, lim);
        b.getStyleClass().add("bsa-effbox");
        return b;
    }

    // ------------------------------------------------------------------ settings

    private Node settingsPage() {
        Slider sp = new Slider(1, 4, core.speed.get());
        sp.setShowTickLabels(true);
        sp.setMajorTickUnit(1);
        sp.setPrefWidth(300);
        sp.valueProperty().bindBidirectional(core.speed);
        GridPane g = new GridPane();
        g.setHgap(20);
        g.setVgap(10);
        String[][] rows = {{"Device", core.model}, {"Station (DLoc)", core.sync.dLoc()}, {"Workshop-Net DId", BrakeCore.DID},
                {"NETMAN", core.sync.endpoint()}, {"Test speed", String.format(Locale.US, "%.1f km/h", core.testSpeed)},
                {"Display range", "0 – " + (int) core.scaleKn + " kN"},
                {"Limits", "ΔF ≤ " + (int) BrakeCore.DIFF_LIMIT + " % · ovality ≤ " + (int) BrakeCore.OVAL_LIMIT + " % · rolling res. ≤ "
                        + BrakeCore.ROLL_LIMIT + " kN · service ≥ " + (int) BrakeCore.SERVICE_MIN + " % · parking ≥ " + (int) BrakeCore.PARKING_MIN + " %"}};
        for (int i = 0; i < rows.length; i++) {
            Label k = new Label(rows[i][0]);
            k.getStyleClass().add("bsa-muted");
            g.add(k, 0, i);
            g.add(new Label(rows[i][1]), 1, i);
        }
        g.add(new Label("Simulation speed"), 0, rows.length);
        g.add(sp, 1, rows.length);
        VBox v = new VBox(14, new Label("Settings"), g);
        v.getStyleClass().add("bsa-panel");
        VBox w = new VBox(v);
        w.setPadding(new Insets(16));
        w.setMaxWidth(900);
        return w;
    }

    // ------------------------------------------------------------------ helpers

    public boolean handleKey(KeyEvent e) {
        if (e.getTarget() instanceof TextInputControl) return false;
        KeyCode c = e.getCode();
        boolean pressed = e.getEventType() == KeyEvent.KEY_PRESSED;
        if (c == KeyCode.SPACE) { core.pedal(pressed); return true; }
        if (!pressed) return false;
        switch (c) {
            case ENTER -> core.startAxle();
            case S -> core.store();
            case N -> core.next();
            case ESCAPE -> core.cancel();
            default -> { return false; }
        }
        return true;
    }

    private static Region spacer() {
        Region r = new Region();
        HBox.setHgrow(r, Priority.ALWAYS);
        return r;
    }

    private static Label bold(String s) {
        Label l = td(s);
        l.setStyle("-fx-font-weight: bold;");
        return l;
    }

    private static Label td(String s) {
        Label l = new Label(s);
        l.getStyleClass().add("bsa-td");
        return l;
    }

    private static Label flag(String s, boolean ok) {
        Label l = new Label(s);
        l.getStyleClass().add(ok ? "bsa-ok" : "bsa-bad");
        return l;
    }

    private void toast(String m) {
        Label l = new Label(m);
        l.getStyleClass().add("bsa-toast");
        l.setWrapText(true);
        l.setMaxWidth(420);
        toasts.getChildren().add(0, l);
        new Timeline(new KeyFrame(Duration.seconds(5), e -> toasts.getChildren().remove(l))).play();
    }

    private static TableColumn<OilJob, String> col(String n, java.util.function.Function<OilJob, String> f, double w) {
        TableColumn<OilJob, String> c = new TableColumn<>(n);
        c.setCellValueFactory(d -> new javafx.beans.property.SimpleStringProperty(nz(f.apply(d.getValue()))));
        c.setPrefWidth(w);
        return c;
    }

    private static TableColumn<AxleResult, String> rcol(String n, java.util.function.Function<AxleResult, String> f, double w) {
        TableColumn<AxleResult, String> c = new TableColumn<>(n);
        c.setCellValueFactory(d -> new javafx.beans.property.SimpleStringProperty(f.apply(d.getValue())));
        c.setPrefWidth(w);
        return c;
    }

    static String nz(String s) { return s == null || s.isBlank() ? "—" : s; }
}
