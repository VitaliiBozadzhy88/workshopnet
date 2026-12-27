package com.workshopnet.suspension;

import com.workshopnet.suspension.SuspensionCore.*;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.css.PseudoClass;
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
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Beissbarth SA 640 suspension tester in the ICperform software style: dark touch UI with
 * cyan accent, vertical step guide (order → front axle → rear axle → result), column meters
 * for left / right adhesion (EUSAMA), adhesion curve over frequency, value tiles and large
 * tablet-style action buttons.
 */
public class Sa640View extends SuspScreen {

    private static final String[] STEPS = {"Order", "Front axle", "Rear axle", "Result"};
    private static final Color BG = Color.web("#1b2026"), GRID = Color.web("#2a323b"), TEXT = Color.web("#cfd8e0"),
            L = Color.web("#00a6e0"), R = Color.web("#f5a623");

    private final BorderPane root = new BorderPane();
    private final StackPane content = new StackPane();
    private final VBox stepper = new VBox(6);
    private final Label vehicle = new Label();
    private final Label prompt = new Label();
    private final Map<String, Label> tiles = new LinkedHashMap<>();
    private final ResponseChart chart = new ResponseChart(core, BG, GRID, TEXT, L, R);
    private final ScopeChart scope = new ScopeChart(core, Color.web("#0f1216"), GRID, Color.web("#8a96a3"), L, R);
    private final Button driveOn = new Button("Drive on  ▶");
    private Node orderPage, testPage;
    private boolean showingOrders = true;

    public Sa640View(SuspensionCore core) {
        super(core, "sa");
        build();
        core.tick.addListener((o, a, b) -> live());
        core.phase.addListener((o, a, b) -> { if (b != Phase.IDLE) showingOrders = false; renderStepper(); refreshCenter(); });
        core.axle.addListener((o, a, b) -> renderStepper());
        core.job.addListener((o, a, b) -> { renderVehicle(); if (b == null && !core.withoutOrder.get()) { showingOrders = true; refreshCenter(); } });
        core.dossier.addListener((o, a, b) -> renderVehicle());
        core.withoutOrder.addListener((o, a, b) -> { renderVehicle(); if (!b && core.job.get() == null) { showingOrders = true; refreshCenter(); } });
        renderStepper();
        renderVehicle();
        refreshCenter();
    }

    public BorderPane getRoot() { return root; }

    private void build() {
        root.getStyleClass().add("sa-root");
        Label brand = new Label("BEISSBARTH");
        brand.getStyleClass().add("sa-brand");
        Label chip = new Label(core.model);
        chip.getStyleClass().add("sa-chip");
        Label app = new Label("ICperform · Suspension");
        app.getStyleClass().add("sa-app");
        vehicle.getStyleClass().add("sa-vehicle");
        Label net = new Label();
        net.textProperty().bind(core.status);
        net.getStyleClass().add("sa-net");
        core.online.addListener((o, a, b) -> net.pseudoClassStateChanged(PseudoClass.getPseudoClass("off"), !b));
        ComboBox<Technician> tech = new ComboBox<>(javafx.collections.FXCollections.observableArrayList(core.technicians));
        tech.valueProperty().bindBidirectional(core.technician);
        tech.setConverter(new javafx.util.StringConverter<>() {
            public String toString(Technician t) { return t == null ? "" : t.name(); }
            public Technician fromString(String s) { return null; }
        });
        Label clock = new Label();
        clock.getStyleClass().add("sa-clock");
        Timeline t = new Timeline(new KeyFrame(Duration.seconds(1), e -> clock.setText(LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm")))));
        t.setCycleCount(Timeline.INDEFINITE);
        t.play();
        Region s = new Region();
        HBox.setHgrow(s, Priority.ALWAYS);
        HBox top = new HBox(14, brand, chip, app, vehicle, s, net, tech, clock);
        top.setAlignment(Pos.CENTER_LEFT);
        top.getStyleClass().add("sa-top");
        root.setTop(top);

        stepper.getStyleClass().add("sa-stepper");
        stepper.setPrefWidth(220);
        root.setLeft(stepper);

        prompt.textProperty().bind(core.prompt);
        prompt.getStyleClass().add("sa-prompt");
        prompt.setMaxWidth(Double.MAX_VALUE);
        prompt.setWrapText(true);

        for (String k : new String[]{"Axle load", "Wheel load L / R", "Frequency", "Phase", "Difference"}) {
            Label v = new Label("—");
            v.getStyleClass().add("sa-tile-v");
            Label n = new Label(k);
            n.getStyleClass().add("sa-muted");
            VBox tile = new VBox(2, n, v);
            tile.getStyleClass().add("sa-tile");
            HBox.setHgrow(tile, Priority.ALWAYS);
            tile.setMaxWidth(Double.MAX_VALUE);
            tiles.put(k, v);
        }

        Meter ml = new Meter(Side.LEFT, BG, Color.web("#0f1216"), Color.web("#eef2f5"), L);
        Meter mr = new Meter(Side.RIGHT, BG, Color.web("#0f1216"), Color.web("#eef2f5"), R);
        Label ct = new Label("Adhesion over frequency (EUSAMA)");
        ct.getStyleClass().add("sa-card-title");
        VBox.setVgrow(chart, Priority.ALWAYS);
        VBox.setVgrow(scope, Priority.SOMETIMES);
        scope.setPrefHeight(130);
        VBox chartBox = new VBox(8, ct, chart, scope);
        HBox.setHgrow(chartBox, Priority.ALWAYS);
        HBox meters = new HBox(14, ml, chartBox, mr);
        meters.getStyleClass().add("sa-card");
        VBox.setVgrow(meters, Priority.ALWAYS);
        HBox tileRow = new HBox(12, tiles.values().stream().map(l -> (Node) l.getParent()).toArray(Node[]::new));

        driveOn.getStyleClass().addAll("sa-btn-big", "sa-btn-primary");
        driveOn.setOnAction(e -> continueOrSend());
        Button repeat = new Button("Repeat axle");
        repeat.getStyleClass().addAll("sa-btn-big", "sa-btn");
        repeat.setOnAction(e -> core.repeatAxle());
        Button cancel = new Button("Cancel");
        cancel.getStyleClass().addAll("sa-btn-big", "sa-btn-danger");
        cancel.setOnAction(e -> core.cancel());
        Slider sp = new Slider(0.5, 4, core.speed.get());
        sp.valueProperty().bindBidirectional(core.speed);
        sp.setPrefWidth(140);
        Label spl = new Label("Simulation");
        spl.getStyleClass().add("sa-muted");
        Region s2 = new Region();
        HBox.setHgrow(s2, Priority.ALWAYS);
        HBox actions = new HBox(12, cancel, repeat, s2, spl, sp, driveOn);
        actions.setAlignment(Pos.CENTER_LEFT);

        testPage = new VBox(14, prompt, meters, tileRow, actions);
        ((VBox) testPage).setPadding(new Insets(18));
        orderPage = new VBox(ordersTable(() -> { showingOrders = false; refreshCenter(); }));
        ((VBox) orderPage).setPadding(new Insets(18));
        VBox.setVgrow(((VBox) orderPage).getChildren().getFirst(), Priority.ALWAYS);
        root.setCenter(new StackPane(content, toasts));
    }

    @Override
    protected void refreshCenter() {
        Node n;
        if (showingOrders || (core.job.get() == null && !core.withoutOrder.get())) n = orderPage;
        else if (core.phase.get() == Phase.RESULT) {
            ScrollPane sc = new ScrollPane(new VBox(16, protocolPanel(null)));
            sc.setFitToWidth(true);
            sc.getStyleClass().add("sa-scroll");
            ((VBox) sc.getContent()).setPadding(new Insets(22));
            ((VBox) sc.getContent()).getStyleClass().add("sa-card");
            VBox wrap = new VBox(sc);
            wrap.setPadding(new Insets(18));
            n = wrap;
        } else n = testPage;
        content.getChildren().setAll(n);
        driveOn.setText(switch (core.phase.get()) {
            case AXLE_DONE -> core.results.size() >= 2 ? "Result  ▶" : "Drive on rear axle  ▶";
            case WEIGHING, SPIN_UP, MEASURING -> "Measuring…";
            default -> "Drive on  ▶";
        });
        driveOn.setDisable(core.running());
        renderStepper();
    }

    private void renderStepper() {
        stepper.getChildren().clear();
        int active = showingOrders || core.job.get() == null && !core.withoutOrder.get() ? 0
                : core.phase.get() == Phase.RESULT ? 3 : core.axle.get() == Axle.FRONT && core.results.isEmpty() ? 1 : 2;
        for (int i = 0; i < STEPS.length; i++) {
            Label num = new Label(i < active ? "✓" : String.valueOf(i + 1));
            num.getStyleClass().add("sa-step-num");
            Label tx = new Label(STEPS[i]);
            tx.getStyleClass().add("sa-step-text");
            HBox h = new HBox(12, num, tx);
            h.setAlignment(Pos.CENTER_LEFT);
            h.getStyleClass().add("sa-step");
            if (i == active) h.getStyleClass().add("sa-step-active");
            if (i < active) h.getStyleClass().add("sa-step-done");
            int idx = i;
            h.setOnMouseClicked(e -> { if (idx == 0 && !core.running()) { showingOrders = true; refreshCenter(); } });
            stepper.getChildren().add(h);
        }
        Region s = new Region();
        VBox.setVgrow(s, Priority.ALWAYS);
        Label info = new Label("EUSAMA · 25 → 3 Hz\nstroke 6 mm · L then R\nLimit ≥ 20 %, good ≥ 40 %\nDifference ≤ 20 %");
        info.getStyleClass().add("sa-muted");
        stepper.getChildren().addAll(s, info);
    }

    private void renderVehicle() { vehicle.setText(vehicleText()); }

    private void live() {
        if (content.getChildren().isEmpty() || content.getChildren().getFirst() != testPage) return;
        tiles.get("Axle load").setText(core.weightL.get() + core.weightR.get() > 1 ? SuspensionCore.f0(core.weightL.get() + core.weightR.get()) + " kg" : "—");
        tiles.get("Wheel load L / R").setText(core.weightL.get() > 1 ? SuspensionCore.f0(core.weightL.get()) + " / " + SuspensionCore.f0(core.weightR.get()) + " kg" : "—");
        tiles.get("Frequency").setText(core.frequency.get() > 0.1 ? SuspensionCore.f1(core.frequency.get()) + " Hz" : "—");
        tiles.get("Phase").setText(phaseText() + (core.side.get() != null ? " · " + core.side.get().code : "")
                + (core.phase.get() == Phase.WEIGHING ? " " + (int) Math.ceil(3 - core.hourglass.get() * 3) + " s" : ""));
        AxleResult last = core.phase.get() == Phase.AXLE_DONE && !core.results.isEmpty() ? core.results.getLast() : null;
        Label d = tiles.get("Difference");
        d.setText(last == null ? "—" : SuspensionCore.f0(last.diff(core.method)) + " %");
        d.pseudoClassStateChanged(PseudoClass.getPseudoClass("bad"), last != null && last.diff(core.method) > core.diffLimit());
        if (last != null) chart.show(last.left().curve(), last.right().curve());
        else chart.show(core.curveL, core.curveR);
        scope.draw();
        driveOn.setDisable(core.running());
    }

    @Override
    public boolean handleKey(KeyEvent e) {
        if (e.getEventType() == KeyEvent.KEY_PRESSED && e.getCode() == KeyCode.F5 && !core.running()) {
            showingOrders = true;
            refreshCenter();
            return true;
        }
        return super.handleKey(e);
    }
}
