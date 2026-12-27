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
 * Beissbarth BD series with ICperform style software: dark touch UI with cyan accent, vertical
 * step guide (order → front axle → rear axle → parking brake → result), column display for left and
 * right brake force with peak markers, brake force curves, value tiles (axle weight, rolling
 * resistance, runout, difference, pedal force) and large tablet-style action buttons.
 */
public class IcPerformView {

    private static final String[] STEPS = {"Order", "Front axle", "Rear axle", "Parking brake", "Result"};

    private final BrakeCore core;
    private final BorderPane root = new BorderPane();
    private final StackPane content = new StackPane();
    private final VBox stepper = new VBox(6);
    private final VBox toasts = new VBox(8);
    private final Label vehicle = new Label("No vehicle");
    private final Column colL = new Column("L"), colR = new Column("R");
    private final BrakeCurve curve = new BrakeCurve(true, Color.web("#00a6e0"), Color.web("#f5a623"));
    private final Map<String, Label> tiles = new LinkedHashMap<>();
    private final Label prompt = new Label();
    private final Button pedalBtn = new Button("PEDAL");
    private final VBox resultBox = new VBox(16);
    private Node orderPage, testPage, resultPage;
    private int shown = 0;

    public IcPerformView(BrakeCore core) {
        this.core = core;
        core.setNotifier(this::toast);
        build();
        core.tick.addListener((o, a, b) -> live());
        core.phase.addListener((o, a, b) -> { renderStepper(); if (b == Phase.RESULT) showStep(4); });
        core.axle.addListener((o, a, b) -> renderStepper());
        core.job.addListener((o, a, b) -> renderVehicle());
        core.dossier.addListener((o, a, b) -> renderVehicle());
        core.autoPedal.addListener((o, a, b) -> renderStepper());
        renderStepper();
        renderVehicle();
    }

    public BorderPane getRoot() { return root; }

    private void build() {
        root.getStyleClass().add("ic-root");
        Label brand = new Label("BEISSBARTH");
        brand.getStyleClass().add("ic-brand");
        Label chip = new Label(core.model);
        chip.getStyleClass().add("ic-chip");
        Label app = new Label("ICperform");
        app.getStyleClass().add("ic-app");
        vehicle.getStyleClass().add("ic-vehicle");
        Label net = new Label();
        net.textProperty().bind(core.status);
        net.getStyleClass().add("ic-net");
        core.online.addListener((o, a, b) -> net.pseudoClassStateChanged(javafx.css.PseudoClass.getPseudoClass("off"), !b));
        Label clock = new Label();
        clock.getStyleClass().add("ic-clock");
        Timeline t = new Timeline(new KeyFrame(Duration.seconds(1), e -> clock.setText(LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm")))));
        t.setCycleCount(Timeline.INDEFINITE);
        t.play();
        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);
        HBox top = new HBox(14, brand, chip, app, vehicle, sp, net, new Label(core.sync.dLoc()), clock);
        top.setAlignment(Pos.CENTER_LEFT);
        top.getStyleClass().add("ic-top");
        root.setTop(top);

        stepper.getStyleClass().add("ic-stepper");
        stepper.setPrefWidth(230);
        root.setLeft(stepper);

        orderPage = orderPage();
        testPage = testPage();
        resultPage = resultPage();
        toasts.setPickOnBounds(false);
        toasts.setAlignment(Pos.TOP_RIGHT);
        toasts.setPadding(new Insets(14));
        root.setCenter(new StackPane(content, toasts));
        showStep(0);
    }

    private void showStep(int i) {
        shown = i;
        content.getChildren().setAll(i == 0 ? orderPage : i == 4 ? resultPage : testPage);
        if (i == 4) renderResult();
        renderStepper();
    }

    private void renderStepper() {
        stepper.getChildren().clear();
        Phase p = core.phase.get();
        int active = p == Phase.RESULT ? 4 : p == Phase.IDLE ? (shown == 0 ? 0 : 1) : core.axle.get().ordinal() + 1;
        for (int i = 0; i < STEPS.length; i++) {
            Label num = new Label(String.valueOf(i + 1));
            num.getStyleClass().add("ic-step-num");
            Label txt = new Label(STEPS[i]);
            txt.getStyleClass().add("ic-step-text");
            HBox row = new HBox(12, num, txt);
            row.setAlignment(Pos.CENTER_LEFT);
            row.getStyleClass().add("ic-step");
            boolean done = i < active || (i >= 1 && i <= 3 && core.result(Axle.values()[i - 1]).isPresent() && i != active);
            if (i == active) row.getStyleClass().add("ic-step-active");
            else if (done) { row.getStyleClass().add("ic-step-done"); num.setText("✓"); }
            int idx = i;
            row.setOnMouseClicked(e -> showStep(idx == 0 ? 0 : idx == 4 ? 4 : 1));
            stepper.getChildren().add(row);
        }
        Region s = new Region();
        VBox.setVgrow(s, Priority.ALWAYS);
        CheckBox auto = new CheckBox("Automatic pedal profile");
        auto.getStyleClass().add("ic-check");
        auto.selectedProperty().bindBidirectional(core.autoPedal);
        ComboBox<Technician> tech = new ComboBox<>();
        tech.getItems().setAll(core.technicians);
        tech.valueProperty().bindBidirectional(core.technician);
        tech.setConverter(new javafx.util.StringConverter<>() {
            public String toString(Technician t) { return t == null ? "" : t.name(); }
            public Technician fromString(String s2) { return null; }
        });
        tech.setMaxWidth(Double.MAX_VALUE);
        Slider sp = new Slider(1, 4, core.speed.get());
        sp.valueProperty().bindBidirectional(core.speed);
        Label spL = new Label("Simulation speed");
        spL.getStyleClass().add("ic-muted");
        Label st = new Label("Station " + core.sync.dLoc() + " · " + String.format(Locale.US, "%.1f km/h", core.testSpeed));
        st.getStyleClass().add("ic-muted");
        stepper.getChildren().addAll(s, new Label("Technician"), tech, auto, spL, sp, st);
        pedalBtn.setDisable(core.autoPedal.get() || !(p == Phase.READY || p == Phase.BRAKING));
    }

    // ------------------------------------------------------------------ order

    private Node orderPage() {
        ListView<OilJob> list = new ListView<>(core.jobs);
        com.workshopnet.oil.JobSelection.keep(list.getSelectionModel(), core.jobs);
        list.getStyleClass().add("ic-list");
        list.setCellFactory(lv -> new ListCell<>() {
            @Override
            protected void updateItem(OilJob j, boolean empty) {
                super.updateItem(j, empty);
                if (empty || j == null) { setGraphic(null); return; }
                Label no = new Label(j.orderNo());
                no.getStyleClass().add("ic-strong");
                Label plate = new Label(BsaView.nz(j.plate()));
                plate.getStyleClass().add("ic-plate");
                Label st = new Label(switch (j.state()) {
                    case NEW -> "waiting";
                    case MINE -> "on this tester";
                    case TAKEN -> "on " + BsaView.nz(j.takenBy());
                    case DONE -> "tested";
                });
                st.getStyleClass().addAll("ic-tag", "ic-tag-" + j.state().name().toLowerCase(Locale.ROOT));
                Region s = new Region();
                HBox.setHgrow(s, Priority.ALWAYS);
                Label veh = new Label(BsaView.nz(j.model()) + " · " + BsaView.nz(j.owner()) + " · " + BsaView.nz(j.date()));
                veh.getStyleClass().add("ic-muted");
                VBox v = new VBox(4, new HBox(12, plate, no, s, st), veh);
                v.getStyleClass().add("ic-card-row");
                setGraphic(v);
            }
        });
        Button go = big("Start test  ▶", "ic-btn-primary");
        go.setOnAction(e -> {
            OilJob j = list.getSelectionModel().getSelectedItem();
            if (j == null) { toast("Select an order"); return; }
            if (j.state() == OilJob.State.TAKEN || j.state() == OilJob.State.DONE) { toast("Order " + j.orderNo() + " is not available"); return; }
            core.select(j);
            showStep(1);
        });
        list.setOnMouseClicked(e -> { if (e.getClickCount() == 2) go.fire(); });
        Button free = big("Without order", "ic-btn");
        free.setOnAction(e -> { core.job.set(null); showStep(1); });
        Button refresh = big("Refresh", "ic-btn");
        refresh.setOnAction(e -> core.refreshNow());
        Label h = new Label("Job management");
        h.getStyleClass().add("ic-h1");
        Label sub = new Label("Brake tests from the work orders (DMS / NETMAN)");
        sub.getStyleClass().add("ic-muted");
        VBox v = new VBox(14, h, sub, list, new HBox(12, go, free, refresh));
        VBox.setVgrow(list, Priority.ALWAYS);
        v.setPadding(new Insets(22));
        return v;
    }

    // ------------------------------------------------------------------ test

    private Node testPage() {
        prompt.getStyleClass().add("ic-prompt");
        prompt.textProperty().bind(core.prompt);
        prompt.setMaxWidth(Double.MAX_VALUE);
        prompt.setWrapText(true);

        Label scaleTop = new Label((int) core.scaleKn + " kN");
        scaleTop.getStyleClass().add("ic-muted");
        HBox columns = new HBox(26, colL, colR);
        columns.setAlignment(Pos.BOTTOM_CENTER);
        VBox colBox = new VBox(8, title("Brake force"), columns);
        colBox.getStyleClass().add("ic-card");
        colBox.setPrefWidth(330);
        VBox.setVgrow(columns, Priority.ALWAYS);

        VBox curveBox = new VBox(8, title("Brake force curve"), curve);
        VBox.setVgrow(curve, Priority.ALWAYS);
        curveBox.getStyleClass().add("ic-card");
        HBox.setHgrow(curveBox, Priority.ALWAYS);

        FlowPane tileRow = new FlowPane(12, 12);
        for (String k : List.of("Axle weight", "Rolling resistance", "Runout (ovality)", "Brake force difference", "Pedal force", "Test speed")) {
            Label v = new Label("—");
            v.getStyleClass().add("ic-tile-v");
            Label n = new Label(k);
            n.getStyleClass().add("ic-muted");
            VBox tile = new VBox(4, n, v);
            tile.getStyleClass().add("ic-tile");
            tile.setPrefWidth(190);
            tiles.put(k, v);
            tileRow.getChildren().add(tile);
        }

        Button start = big("▶  START", "ic-btn-primary");
        start.setOnAction(e -> core.startAxle());
        pedalBtn.getStyleClass().addAll("ic-btn-big", "ic-btn-pedal");
        pedalBtn.setOnMousePressed(e -> core.pedal(true));
        pedalBtn.setOnMouseReleased(e -> core.pedal(false));
        pedalBtn.setFocusTraversable(false);
        Button store = big("STORE", "ic-btn");
        store.setOnAction(e -> core.store());
        Button next = big("NEXT  ▶▶", "ic-btn-primary");
        next.setOnAction(e -> core.next());
        Button repeat = big("↺  REPEAT", "ic-btn");
        repeat.setOnAction(e -> core.repeat());
        Button cancel = big("CANCEL", "ic-btn-danger");
        cancel.setOnAction(e -> { core.cancel(); showStep(0); });
        HBox actions = new HBox(12, start, pedalBtn, store, next, repeat, cancel);
        actions.getStyleClass().add("ic-actions");

        HBox upper = new HBox(14, colBox, curveBox);
        VBox.setVgrow(upper, Priority.ALWAYS);
        VBox v = new VBox(14, prompt, upper, tileRow, actions);
        v.setPadding(new Insets(18));
        return v;
    }

    private void live() {
        colL.set(core.forceL.get(), core.maxL.get(), core.scaleKn, core.slipL.get());
        colR.set(core.forceR.get(), core.maxR.get(), core.scaleKn, core.slipR.get());
        curve.set(core.curve, core.scaleKn, core.phase.get() == Phase.IDLE ? 0 : core.slipLimit());
        tiles.get("Axle weight").setText(BrakeCore.f0(core.weightL.get()) + " | " + BrakeCore.f0(core.weightR.get()) + " kg");
        tiles.get("Rolling resistance").setText(BrakeCore.f2(core.rollL.get()) + " | " + BrakeCore.f2(core.rollR.get()) + " kN");
        tiles.get("Runout (ovality)").setText(BrakeCore.f0(core.ovalL.get()) + " | " + BrakeCore.f0(core.ovalR.get()) + " %");
        tiles.get("Brake force difference").setText(BrakeCore.f0(core.diff.get()) + " %");
        tiles.get("Pedal force").setText(BrakeCore.f0(core.pedalN.get()) + " N");
        tiles.get("Test speed").setText(String.format(Locale.US, "%.1f km/h", core.rollerSpeed.get()));
        flag(tiles.get("Brake force difference"), core.diff.get() > BrakeCore.DIFF_LIMIT);
        flag(tiles.get("Runout (ovality)"), Math.max(core.ovalL.get(), core.ovalR.get()) > BrakeCore.OVAL_LIMIT);
        flag(tiles.get("Rolling resistance"), Math.max(core.rollL.get(), core.rollR.get()) > BrakeCore.ROLL_LIMIT);
    }

    private static void flag(Label l, boolean bad) {
        l.pseudoClassStateChanged(javafx.css.PseudoClass.getPseudoClass("bad"), bad);
    }

    private void renderVehicle() {
        OilJob j = core.job.get();
        Dossier d = core.dossier.get();
        vehicle.setText(j == null ? "No vehicle" : BsaView.nz(j.plate()) + "  ·  " + (d == null ? BsaView.nz(j.model()) : BsaView.nz(d.v("make")) + " " + BsaView.nz(d.v("variant"))));
    }

    // ------------------------------------------------------------------ result

    private Node resultPage() {
        ScrollPane sp = new ScrollPane(resultBox);
        sp.setFitToWidth(true);
        sp.getStyleClass().add("ic-scroll");
        resultBox.setPadding(new Insets(22));
        return sp;
    }

    private void renderResult() {
        resultBox.getChildren().clear();
        Label h = new Label("Test result");
        h.getStyleClass().add("ic-h1");
        if (core.results.isEmpty()) {
            resultBox.getChildren().addAll(h, new Label("No measurement yet."));
            return;
        }
        boolean ok = core.passed();
        Label verdict = new Label(ok ? "PASSED" : "NOT OK");
        verdict.getStyleClass().addAll("ic-verdict", ok ? "ok" : "bad");
        HBox cards = new HBox(14);
        for (AxleResult r : core.results) {
            VBox c = new VBox(8, title(r.axle().label));
            c.getStyleClass().add("ic-card");
            c.setPrefWidth(300);
            c.getChildren().add(kv("Brake force L | R", BrakeCore.f2(r.maxL()) + " | " + BrakeCore.f2(r.maxR()) + " kN", false));
            c.getChildren().add(kv("Difference", BrakeCore.f0(r.diff()) + " %", r.axle() != Axle.PARKING && r.diff() > BrakeCore.DIFF_LIMIT));
            if (r.axle() != Axle.PARKING) {
                c.getChildren().add(kv("Axle weight", BrakeCore.f0(r.weightL() + r.weightR()) + " kg", false));
                c.getChildren().add(kv("Runout L | R", BrakeCore.f0(r.ovalL()) + " | " + BrakeCore.f0(r.ovalR()) + " %", Math.max(r.ovalL(), r.ovalR()) > BrakeCore.OVAL_LIMIT));
                c.getChildren().add(kv("Rolling resistance", BrakeCore.f2(r.rollL()) + " | " + BrakeCore.f2(r.rollR()) + " kN", Math.max(r.rollL(), r.rollR()) > BrakeCore.ROLL_LIMIT));
            }
            c.getChildren().add(kv("Pedal / lever force", BrakeCore.f0(r.pedalN()) + " N", false));
            c.getChildren().add(kv("Lock-up", r.slip() ? "yes (slip)" : "no", false));
            cards.getChildren().add(c);
        }
        HBox eff = new HBox(14, effCard("Service brake efficiency", core.serviceEfficiency(), BrakeCore.SERVICE_MIN),
                effCard("Parking brake efficiency", core.parkingEfficiency(), BrakeCore.PARKING_MIN));
        Button send = big("Send to DMS", "ic-btn-primary");
        send.setDisable(core.phase.get() != Phase.RESULT);
        send.setOnAction(e -> core.post(() -> showStep(0)));
        Button again = big("Repeat test", "ic-btn");
        again.setOnAction(e -> { OilJob j = core.job.get(); core.cancel(); if (j != null) core.select(j); showStep(1); });
        resultBox.getChildren().addAll(new HBox(16, h, verdict), cards, eff, new HBox(12, send, again));
    }

    private Node effCard(String title, double v, double min) {
        ProgressBar pb = new ProgressBar(Math.min(1, v / 100));
        pb.setPrefWidth(320);
        pb.getStyleClass().add(v >= min ? "ic-bar-ok" : "ic-bar-bad");
        Label val = new Label(BrakeCore.f0(v) + " %");
        val.getStyleClass().add("ic-tile-v");
        flag(val, v < min);
        Label lim = new Label("minimum " + (int) min + " %");
        lim.getStyleClass().add("ic-muted");
        VBox c = new VBox(8, title(title), val, pb, lim);
        c.getStyleClass().add("ic-card");
        return c;
    }

    private static Node kv(String k, String v, boolean bad) {
        Label a = new Label(k);
        a.getStyleClass().add("ic-muted");
        Label b = new Label(v);
        b.getStyleClass().add("ic-strong");
        flag(b, bad);
        Region s = new Region();
        HBox.setHgrow(s, Priority.ALWAYS);
        return new HBox(8, a, s, b);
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

    private static Label title(String s) {
        Label l = new Label(s);
        l.getStyleClass().add("ic-card-title");
        return l;
    }

    private static Button big(String text, String cls) {
        Button b = new Button(text);
        b.getStyleClass().addAll("ic-btn-big", cls);
        b.setFocusTraversable(false);
        return b;
    }

    private void toast(String m) {
        Label l = new Label(m);
        l.getStyleClass().add("ic-toast");
        l.setWrapText(true);
        l.setMaxWidth(420);
        toasts.getChildren().add(0, l);
        new Timeline(new KeyFrame(Duration.seconds(5), e -> toasts.getChildren().remove(l))).play();
    }

    /** Vertical column with live value, peak marker and readout. */
    private static final class Column extends VBox {
        private final Region fill = new Region();
        private final Region peak = new Region();
        private final Label value = new Label("0.00");
        private final StackPane track = new StackPane();

        Column(String side) {
            track.getStyleClass().add("ic-col-track");
            track.setPrefSize(96, 360);
            track.setMinHeight(200);
            fill.getStyleClass().add("ic-col-fill");
            fill.setMaxHeight(0);
            peak.getStyleClass().add("ic-col-peak");
            peak.setMaxHeight(4);
            StackPane.setAlignment(fill, Pos.BOTTOM_CENTER);
            StackPane.setAlignment(peak, Pos.BOTTOM_CENTER);
            track.getChildren().addAll(fill, peak);
            value.getStyleClass().add("ic-col-v");
            Label s = new Label(side);
            s.getStyleClass().add("ic-col-side");
            setAlignment(Pos.BOTTOM_CENTER);
            setSpacing(6);
            getChildren().addAll(value, track, s);
            VBox.setVgrow(track, Priority.ALWAYS);
        }

        void set(double v, double max, double scale, boolean slip) {
            double h = track.getHeight() <= 0 ? 360 : track.getHeight();
            fill.setMaxHeight(h * Math.min(1, v / scale));
            fill.setPrefHeight(h * Math.min(1, v / scale));
            StackPane.setMargin(peak, new Insets(0, 0, Math.max(0, h * Math.min(1, max / scale) - 2), 0));
            peak.setVisible(max > 0.05);
            value.setText(String.format(Locale.US, "%.2f", Math.max(v, slip ? max : v)));
            fill.pseudoClassStateChanged(javafx.css.PseudoClass.getPseudoClass("slip"), slip);
        }
    }
}
