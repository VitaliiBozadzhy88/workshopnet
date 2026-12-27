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

/**
 * Bosch SDL 410 side slip tester in the BSA software style: light Bosch frame with red line, tabs
 * (Order / Test / Result), step bar (drive on → front axle → rear axle → result), dark display unit
 * with digital read-outs and the side slip scale, travel curve and remote control keys.
 */
public class Sdl410View extends SlipScreen {

    private static final String[] STEPS = {"Drive on", "Front axle", "Rear axle", "Result"};
    private static final Color F = Color.web("#005691"), R = Color.web("#e20015");

    private final BorderPane root = new BorderPane();
    private final StackPane content = new StackPane();
    private final HBox tabs = new HBox();
    private final HBox stepbar = new HBox(8);
    private final Label vehicle = new Label();
    private final Label lcdSlip = lcd(), lcdTravel = lcd(), lcdSpeed = lcd(), lcdToe = lcd(), lcdRej = lcd();
    private final Label dir = new Label();
    private final SlipGauge gauge = new SlipGauge(Color.web("#232a33"), Color.WHITE, Color.web("#ffd24a"));
    private final TravelChart chart;
    private final Button go = new Button("▶  Drive over");
    private final Label speedLbl = new Label();
    private Node orderPage, testPage;
    private int tab = 0;

    public Sdl410View(SideSlipCore core) {
        super(core, "sdl");
        chart = new TravelChart(core.plateLength, Color.WHITE, Color.web("#d5dbe2"), Color.web("#46525e"), F, "blue", R, "red");
        build();
        core.tick.addListener((o, a, b) -> live());
        core.phase.addListener((o, a, b) -> { if (b == Phase.RESULT) tab = 2; else if (b != Phase.IDLE) tab = 1; refreshCenter(); });
        core.job.addListener((o, a, b) -> { renderVehicle(); if (b == null && !core.withoutOrder.get()) { tab = 0; refreshCenter(); } });
        core.dossier.addListener((o, a, b) -> renderVehicle());
        core.withoutOrder.addListener((o, a, b) -> { renderVehicle(); if (!b && core.job.get() == null) { tab = 0; refreshCenter(); } });
        core.driveSpeed.addListener((o, a, b) -> speedLbl.setText("Crawl speed " + SideSlipCore.f1(b.doubleValue()) + " km/h"));
        speedLbl.setText("Crawl speed " + SideSlipCore.f1(core.driveSpeed.get()) + " km/h");
        renderVehicle();
        refreshCenter();
    }

    public BorderPane getRoot() { return root; }

    private void build() {
        root.getStyleClass().add("sdl-root");
        Label brand = new Label("BOSCH");
        brand.getStyleClass().add("sdl-brand");
        Label model = new Label("BSA  ·  " + core.model + "  ·  Side slip tester");
        model.getStyleClass().add("sdl-model");
        vehicle.getStyleClass().add("sdl-vehicle");
        Label net = new Label();
        net.textProperty().bind(core.status);
        net.getStyleClass().add("sdl-net");
        core.online.addListener((o, a, b) -> net.pseudoClassStateChanged(PseudoClass.getPseudoClass("off"), !b));
        ComboBox<Technician> tech = new ComboBox<>(javafx.collections.FXCollections.observableArrayList(core.technicians));
        tech.valueProperty().bindBidirectional(core.technician);
        tech.setConverter(new javafx.util.StringConverter<>() {
            public String toString(Technician t) { return t == null ? "" : t.name(); }
            public Technician fromString(String s) { return null; }
        });
        Label clock = new Label();
        clock.getStyleClass().add("sdl-clock");
        Timeline t = new Timeline(new KeyFrame(Duration.seconds(1), e -> clock.setText(LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss")))));
        t.setCycleCount(Timeline.INDEFINITE);
        t.play();
        Region s = new Region();
        HBox.setHgrow(s, Priority.ALWAYS);
        HBox head = new HBox(16, brand, model, vehicle, s, net, tech, clock);
        head.setAlignment(Pos.CENTER_LEFT);
        head.getStyleClass().add("sdl-header");
        tabs.getStyleClass().add("sdl-tabs");
        root.setTop(new VBox(head, tabs));

        Label prompt = new Label();
        prompt.textProperty().bind(core.prompt);
        prompt.getStyleClass().add("sdl-prompt");
        prompt.setMaxWidth(Double.MAX_VALUE);
        prompt.setWrapText(true);
        stepbar.setAlignment(Pos.CENTER_LEFT);

        Label du = new Label("SDL 410");
        du.getStyleClass().add("sdl-du-h");
        dir.getStyleClass().add("sdl-du-h");
        Region ds = new Region();
        HBox.setHgrow(ds, Priority.ALWAYS);
        GridPane lcds = new GridPane();
        lcds.setHgap(10);
        lcds.setVgap(8);
        lcds.addRow(0, duKey("Side slip"), lcdSlip, duKey("Speed"), lcdSpeed);
        lcds.addRow(1, duKey("Plate travel"), lcdTravel, duKey("Toe ≈"), lcdToe);
        lcds.addRow(2, duKey("Rejected runs"), lcdRej);
        gauge.setPrefHeight(170);
        VBox unit = new VBox(12, new HBox(10, du, ds, dir), gauge, lcds);
        unit.getStyleClass().add("sdl-unit");
        HBox.setHgrow(unit, Priority.ALWAYS);

        chart.setPrefHeight(230);
        VBox chartBox = new VBox(chart);
        chartBox.getStyleClass().add("sdl-panel");
        VBox.setVgrow(chart, Priority.ALWAYS);
        VBox left = new VBox(14, unit, chartBox);
        VBox.setVgrow(chartBox, Priority.ALWAYS);
        HBox.setHgrow(left, Priority.ALWAYS);

        go.getStyleClass().addAll("sdl-rc", "sdl-rc-green");
        go.setMaxWidth(Double.MAX_VALUE);
        go.setOnAction(e -> continueOrSend());
        Button rep = rc("↻  Repeat axle", "sdl-rc-blue");
        rep.setOnAction(e -> core.repeat());
        Button stop = rc("■  Stop", "sdl-rc-red");
        stop.setOnAction(e -> core.cancel());
        Button orders = rc("F5  Orders", null);
        orders.setOnAction(e -> { if (core.phase.get() != Phase.CROSSING) { tab = 0; refreshCenter(); } });
        Slider sp = new Slider(2, 12, core.driveSpeed.get());
        sp.valueProperty().bindBidirectional(core.driveSpeed);
        speedLbl.getStyleClass().add("sdl-muted");
        Label rcH = new Label("Remote control");
        rcH.getStyleClass().add("sdl-h");
        Region rs = new Region();
        VBox.setVgrow(rs, Priority.ALWAYS);
        Label lim = new Label("Side slip limits\n|s| ≤ 5 m/km  good\n≤ 7 m/km  acceptable\n> 7 m/km  adjust toe\nDrive-over 5 – 7 km/h\n↑ / ↓ crawl speed");
        lim.getStyleClass().add("sdl-muted");
        VBox remote = new VBox(10, rcH, go, rep, stop, orders, rs, lim, speedLbl, sp);
        remote.getStyleClass().add("sdl-remote");
        remote.setPrefWidth(200);

        HBox body = new HBox(14, left, remote);
        VBox.setVgrow(body, Priority.ALWAYS);
        testPage = new VBox(10, stepbar, prompt, body);
        ((VBox) testPage).setPadding(new Insets(14));

        VBox op = new VBox(ordersTable(() -> { tab = 1; refreshCenter(); }));
        op.getStyleClass().add("sdl-panel");
        VBox.setVgrow(op.getChildren().getFirst(), Priority.ALWAYS);
        StackPane ow = new StackPane(op);
        ow.setPadding(new Insets(14));
        orderPage = ow;
        root.setCenter(new StackPane(content, toasts));
    }

    @Override
    protected void refreshCenter() {
        if (core.job.get() == null && !core.withoutOrder.get()) tab = 0;
        renderTabs();
        renderSteps();
        Node n = switch (tab) {
            case 0 -> orderPage;
            case 2 -> {
                VBox v = new VBox(protocolPanel(null));
                v.getStyleClass().add("sdl-panel");
                ScrollPane sc = new ScrollPane(v);
                sc.setFitToWidth(true);
                sc.getStyleClass().add("sdl-scroll");
                StackPane w = new StackPane(sc);
                w.setPadding(new Insets(14));
                yield w;
            }
            default -> testPage;
        };
        content.getChildren().setAll(n);
        go.setText(switch (core.phase.get()) {
            case AXLE_DONE -> core.results.size() >= 2 ? "▶  Result" : "▶  Rear axle";
            case RESULT -> "▶  Send";
            default -> "▶  Drive over";
        });
        go.setDisable(core.phase.get() == Phase.CROSSING);
        live();
    }

    private void renderTabs() {
        tabs.getChildren().clear();
        String[] names = {"Order", "Test", "Result"};
        for (int i = 0; i < names.length; i++) {
            Button b = new Button(names[i]);
            b.getStyleClass().add("sdl-tab");
            if (i == tab) b.getStyleClass().add("sdl-tab-active");
            int idx = i;
            b.setOnAction(e -> {
                if (core.phase.get() == Phase.CROSSING) return;
                if (idx == 0 || (idx == 1 && (core.job.get() != null || core.withoutOrder.get())) || (idx == 2 && core.phase.get() == Phase.RESULT)) {
                    tab = idx;
                    refreshCenter();
                }
            });
            tabs.getChildren().add(b);
        }
    }

    private void renderSteps() {
        stepbar.getChildren().clear();
        int a = switch (core.phase.get()) {
            case IDLE -> 0;
            case READY, CROSSING -> core.axle.get() == Axle.FRONT ? 1 : 2;
            case AXLE_DONE -> core.results.size() >= 2 ? 3 : 2;
            case RESULT -> 3;
        };
        for (int i = 0; i < STEPS.length; i++) {
            Label l = new Label((i < a ? "✓ " : "") + STEPS[i]);
            l.getStyleClass().add("sdl-step");
            if (i == a) l.getStyleClass().add("sdl-step-active");
            else if (i < a) l.getStyleClass().add("sdl-step-done");
            stepbar.getChildren().add(l);
        }
    }

    private void renderVehicle() { vehicle.setText(vehicleText()); }

    private Phase lastPhase;

    private void live() {
        if (core.phase.get() != lastPhase) { lastPhase = core.phase.get(); renderSteps(); }
        if (content.getChildren().isEmpty() || content.getChildren().getFirst() != testPage) return;
        boolean crossing = core.phase.get() == Phase.CROSSING;
        AxleResult last = core.results.isEmpty() ? null : core.results.getLast();
        boolean showLast = !crossing && core.phase.get() == Phase.AXLE_DONE && last != null;
        double v = crossing ? core.slip.get() : showLast ? last.slip() : 0;
        gauge.set(v, showLast ? last.slip() : Double.NaN, crossing || showLast ? SideSlipCore.signed(v) + " m/km" : "– ready –");
        dir.setText(crossing || showLast ? core.axle.get().label + " · " + SideSlipCore.direction(v) : core.axle.get().label);
        lcdSlip.setText(SideSlipCore.signed(v) + " m/km");
        lcdTravel.setText(SideSlipCore.signed(crossing ? core.travel.get() : showLast ? last.travelMm() : 0) + " mm");
        lcdSpeed.setText(SideSlipCore.f1(crossing ? core.speedNow.get() : showLast ? last.speedKmh() : core.driveSpeed.get()) + " km/h");
        lcdToe.setText(SideSlipCore.f2(Math.toDegrees(v / 1000.0)) + " °");
        lcdRej.setText(String.valueOf(core.rejected.get()));
        lcdSlip.pseudoClassStateChanged(PseudoClass.getPseudoClass("bad"), !SideSlipCore.ok(v));
        chart.show(core.result(Axle.FRONT).map(AxleResult::trace).orElse(core.axle.get() == Axle.FRONT ? core.trace : null),
                core.result(Axle.REAR).map(AxleResult::trace).orElse(core.axle.get() == Axle.REAR ? core.trace : null));
        go.setDisable(crossing);
    }

    private Label lcd() {
        Label l = new Label("----");
        l.getStyleClass().add("sdl-lcd");
        return l;
    }

    private Label duKey(String s) {
        Label l = new Label(s);
        l.getStyleClass().add("sdl-du-s");
        return l;
    }

    private Button rc(String text, String extra) {
        Button b = new Button(text);
        b.getStyleClass().add("sdl-rc");
        if (extra != null) b.getStyleClass().add(extra);
        b.setMaxWidth(Double.MAX_VALUE);
        return b;
    }

    @Override
    public boolean handleKey(KeyEvent e) {
        if (e.getEventType() == KeyEvent.KEY_PRESSED && e.getCode() == KeyCode.F5 && core.phase.get() != Phase.CROSSING) {
            tab = 0;
            refreshCenter();
            return true;
        }
        return super.handleKey(e);
    }
}
