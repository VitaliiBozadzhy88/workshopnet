package com.workshopnet.sideslip;

import com.workshopnet.sideslip.SideSlipCore.*;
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
 * Beissbarth ST 600 side slip tester in the ICperform style: dark touch UI with cyan accent,
 * vertical step guide (order → front axle → rear axle → result), large side slip scale with
 * toe-in / toe-out zones, lateral plate travel curve, value tiles and big action buttons.
 */
public class St600View extends SlipScreen {

    private static final String[] STEPS = {"Order", "Front axle", "Rear axle", "Result"};
    private static final Color F = Color.web("#00a6e0"), R = Color.web("#f5a623");

    private final BorderPane root = new BorderPane();
    private final StackPane content = new StackPane();
    private final VBox stepper = new VBox(6);
    private final Label vehicle = new Label();
    private final Map<String, Label> tiles = new LinkedHashMap<>();
    private final SlipGauge gauge = new SlipGauge(Color.web("#1b2026"), Color.web("#eef2f5"), Color.web("#00c3ff"));
    private final TravelChart chart;
    private final Button drive = new Button("Drive over  ▶");
    private final Label speedLbl = new Label();
    private Node orderPage, testPage;
    private boolean showingOrders = true;

    public St600View(SideSlipCore core) {
        super(core, "sa");
        chart = new TravelChart(core.plateLength, Color.web("#1b2026"), Color.web("#2a323b"), Color.web("#8a96a3"), F, "cyan", R, "orange");
        build();
        core.tick.addListener((o, a, b) -> live());
        core.phase.addListener((o, a, b) -> { if (b != Phase.IDLE) showingOrders = false; refreshCenter(); });
        core.axle.addListener((o, a, b) -> renderStepper());
        core.job.addListener((o, a, b) -> { renderVehicle(); if (b == null && !core.withoutOrder.get()) { showingOrders = true; refreshCenter(); } });
        core.dossier.addListener((o, a, b) -> renderVehicle());
        core.withoutOrder.addListener((o, a, b) -> { renderVehicle(); if (!b && core.job.get() == null) { showingOrders = true; refreshCenter(); } });
        core.driveSpeed.addListener((o, a, b) -> speedLbl.setText("Crawl speed " + SideSlipCore.f1(b.doubleValue()) + " km/h"));
        speedLbl.setText("Crawl speed " + SideSlipCore.f1(core.driveSpeed.get()) + " km/h");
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
        Label app = new Label("ICperform · Side slip");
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

        Label prompt = new Label();
        prompt.textProperty().bind(core.prompt);
        prompt.getStyleClass().add("sa-prompt");
        prompt.setMaxWidth(Double.MAX_VALUE);
        prompt.setWrapText(true);

        Label gt = new Label("Side slip  [m/km]");
        gt.getStyleClass().add("sa-card-title");
        gauge.setPrefHeight(190);
        VBox gaugeCard = new VBox(6, gt, gauge);
        gaugeCard.getStyleClass().add("sa-card");
        chart.setPrefHeight(240);
        VBox chartCard = new VBox(chart);
        chartCard.getStyleClass().add("sa-card");
        VBox.setVgrow(chartCard, Priority.ALWAYS);
        VBox.setVgrow(chart, Priority.ALWAYS);

        for (String k : new String[]{"Axle", "Speed", "Plate travel", "Toe equivalent", "Rejected runs"}) {
            Label v = new Label("—");
            v.getStyleClass().add("sa-tile-v");
            Label n = new Label(k);
            n.getStyleClass().add("sa-muted");
            VBox tile = new VBox(2, n, v);
            tile.getStyleClass().add("sa-tile");
            tile.setMaxWidth(Double.MAX_VALUE);
            HBox.setHgrow(tile, Priority.ALWAYS);
            tiles.put(k, v);
        }
        HBox tileRow = new HBox(12, tiles.values().stream().map(l -> (Node) l.getParent()).toArray(Node[]::new));

        drive.getStyleClass().addAll("sa-btn-big", "sa-btn-primary");
        drive.setOnAction(e -> continueOrSend());
        Button repeat = new Button("Repeat axle");
        repeat.getStyleClass().addAll("sa-btn-big", "sa-btn");
        repeat.setOnAction(e -> core.repeat());
        Button cancel = new Button("Cancel");
        cancel.getStyleClass().addAll("sa-btn-big", "sa-btn-danger");
        cancel.setOnAction(e -> core.cancel());
        Slider sp = new Slider(2, 12, core.driveSpeed.get());
        sp.valueProperty().bindBidirectional(core.driveSpeed);
        sp.setPrefWidth(180);
        sp.setMajorTickUnit(1);
        sp.setSnapToTicks(false);
        speedLbl.getStyleClass().add("sa-muted");
        Region s2 = new Region();
        HBox.setHgrow(s2, Priority.ALWAYS);
        HBox actions = new HBox(12, cancel, repeat, s2, new VBox(4, speedLbl, sp), drive);
        actions.setAlignment(Pos.CENTER_LEFT);

        testPage = new VBox(14, prompt, gaugeCard, chartCard, tileRow, actions);
        ((VBox) testPage).setPadding(new Insets(18));
        VBox op = new VBox(ordersTable(() -> { showingOrders = false; refreshCenter(); }));
        op.setPadding(new Insets(18));
        VBox.setVgrow(op.getChildren().getFirst(), Priority.ALWAYS);
        orderPage = op;
        root.setCenter(new StackPane(content, toasts));
    }

    @Override
    protected void refreshCenter() {
        Node n;
        if (showingOrders || (core.job.get() == null && !core.withoutOrder.get())) n = orderPage;
        else if (core.phase.get() == Phase.RESULT) {
            VBox v = new VBox(protocolPanel(null));
            v.getStyleClass().add("sa-card");
            v.setPadding(new Insets(22));
            ScrollPane sc = new ScrollPane(v);
            sc.setFitToWidth(true);
            sc.getStyleClass().add("sa-scroll");
            VBox wrap = new VBox(sc);
            wrap.setPadding(new Insets(18));
            n = wrap;
        } else n = testPage;
        content.getChildren().setAll(n);
        drive.setText(switch (core.phase.get()) {
            case AXLE_DONE -> core.results.size() >= 2 ? "Result  ▶" : "Drive over rear axle  ▶";
            case CROSSING -> "Measuring…";
            default -> core.axle.get() == Axle.REAR ? "Drive over rear axle  ▶" : "Drive over front axle  ▶";
        });
        drive.setDisable(core.phase.get() == Phase.CROSSING);
        renderStepper();
        live();
    }

    private void renderStepper() {
        stepper.getChildren().clear();
        int active = showingOrders || core.job.get() == null && !core.withoutOrder.get() ? 0
                : core.phase.get() == Phase.RESULT ? 3 : core.axle.get() == Axle.FRONT ? 1 : 2;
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
            h.setOnMouseClicked(e -> { if (idx == 0 && core.phase.get() != Phase.CROSSING) { showingOrders = true; refreshCenter(); } });
            stepper.getChildren().add(h);
        }
        Region s = new Region();
        VBox.setVgrow(s, Priority.ALWAYS);
        Label info = new Label("ST 600 · plate " + SideSlipCore.f2(core.plateLength) + " m\nDrive-over 5–7 km/h\n|s| ≤ 5 m/km good\n≤ 7 m/km acceptable\n↑ / ↓ crawl speed");
        info.getStyleClass().add("sa-muted");
        stepper.getChildren().addAll(s, info);
    }

    private void renderVehicle() { vehicle.setText(vehicleText()); }

    private void live() {
        if (content.getChildren().isEmpty() || content.getChildren().getFirst() != testPage) return;
        boolean crossing = core.phase.get() == Phase.CROSSING;
        AxleResult last = core.results.isEmpty() ? null : core.results.getLast();
        boolean showLast = !crossing && core.phase.get() == Phase.AXLE_DONE && last != null;
        double v = crossing ? core.slip.get() : showLast ? last.slip() : 0;
        gauge.set(v, showLast ? last.slip() : Double.NaN, crossing || showLast ? SideSlipCore.signed(v) + " m/km  " + SideSlipCore.direction(v) : "ready");
        chart.show(core.result(Axle.FRONT).map(AxleResult::trace).orElse(core.axle.get() == Axle.FRONT ? core.trace : null),
                core.result(Axle.REAR).map(AxleResult::trace).orElse(core.axle.get() == Axle.REAR ? core.trace : null));
        tiles.get("Axle").setText(core.axle.get().label);
        tiles.get("Speed").setText(crossing ? SideSlipCore.f1(core.speedNow.get()) + " km/h" : showLast ? SideSlipCore.f1(last.speedKmh()) + " km/h" : SideSlipCore.f1(core.driveSpeed.get()) + " km/h");
        tiles.get("Plate travel").setText(crossing ? SideSlipCore.signed(core.travel.get()) + " mm" : showLast ? SideSlipCore.signed(last.travelMm()) + " mm" : "0.0 mm");
        tiles.get("Toe equivalent").setText(SideSlipCore.f2(Math.toDegrees(v / 1000.0)) + " °");
        tiles.get("Rejected runs").setText(String.valueOf(core.rejected.get()));
        drive.setDisable(crossing);
    }

    @Override
    public boolean handleKey(KeyEvent e) {
        if (e.getEventType() == KeyEvent.KEY_PRESSED && e.getCode() == KeyCode.F5 && core.phase.get() != Phase.CROSSING) {
            showingOrders = true;
            refreshCenter();
            return true;
        }
        return super.handleKey(e);
    }
}
