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

/**
 * Bosch SDL 430 suspension tester in the BSA software style: light Bosch frame with red line,
 * tabs (Order / Test / Result), step bar per axle (drive on → weighing → left wheel → right wheel →
 * drive off), dark display unit with axle load, frequency and hour-glass, EUSAMA meters and curve,
 * and the remote control keys on the right.
 */
public class SdlView extends SuspScreen {

    private static final String[] STEPS = {"Drive on", "Weighing", "Left wheel", "Right wheel", "Drive off"};
    private static final Color L = Color.web("#005691"), R = Color.web("#e20015");

    private final BorderPane root = new BorderPane();
    private final StackPane content = new StackPane();
    private final HBox tabs = new HBox();
    private final HBox stepbar = new HBox(8);
    private final Label vehicle = new Label();
    private final Label axleLbl = new Label();
    private final Label lcdLoad = lcd(), lcdL = lcd(), lcdR = lcd(), lcdF = lcd();
    private final ProgressBar hourglass = new ProgressBar(0);
    private final ResponseChart chart = new ResponseChart(core, Color.WHITE, Color.web("#e3e8ee"), Color.web("#46525e"), L, R);
    private final ScopeChart scope = new ScopeChart(core, Color.web("#f4f6f8"), Color.web("#e3e8ee"), Color.web("#5b6875"), L, R);
    private final Button go = new Button("▶  Continue");
    private Node orderPage, testPage;
    private int tab = 0;

    public SdlView(SuspensionCore core) {
        super(core, "sdl");
        build();
        core.tick.addListener((o, a, b) -> live());
        core.phase.addListener((o, a, b) -> { if (b == Phase.RESULT) tab = 2; else if (b != Phase.IDLE) tab = 1; refreshCenter(); });
        core.axle.addListener((o, a, b) -> renderSteps());
        core.job.addListener((o, a, b) -> { renderVehicle(); if (b == null && !core.withoutOrder.get()) { tab = 0; refreshCenter(); } });
        core.dossier.addListener((o, a, b) -> renderVehicle());
        core.withoutOrder.addListener((o, a, b) -> { renderVehicle(); if (!b && core.job.get() == null) { tab = 0; refreshCenter(); } });
        renderVehicle();
        refreshCenter();
    }

    public BorderPane getRoot() { return root; }

    private void build() {
        root.getStyleClass().add("sdl-root");
        Label brand = new Label("BOSCH");
        brand.getStyleClass().add("sdl-brand");
        Label model = new Label("BSA  ·  " + core.model + "  ·  Suspension tester (EUSAMA)");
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
        axleLbl.getStyleClass().add("sdl-axle");
        stepbar.setAlignment(Pos.CENTER_LEFT);
        HBox stepRow = new HBox(14, axleLbl, stepbar);
        stepRow.setAlignment(Pos.CENTER_LEFT);

        // display unit
        Label du = new Label("SDL");
        du.getStyleClass().add("sdl-du-h");
        hourglass.setMaxWidth(Double.MAX_VALUE);
        hourglass.getStyleClass().add("sdl-hourglass");
        GridPane lcds = new GridPane();
        lcds.setHgap(10);
        lcds.setVgap(8);
        lcds.addRow(0, duKey("Axle load"), lcdLoad);
        lcds.addRow(1, duKey("Wheel load L"), lcdL);
        lcds.addRow(2, duKey("Wheel load R"), lcdR);
        lcds.addRow(3, duKey("Frequency"), lcdF);
        Meter ml = new Meter(Side.LEFT, Color.web("#232a33"), Color.web("#11161c"), Color.WHITE, Color.web("#4da3e0"));
        Meter mr = new Meter(Side.RIGHT, Color.web("#232a33"), Color.web("#11161c"), Color.WHITE, Color.web("#ff5a5a"));
        HBox.setHgrow(ml, Priority.ALWAYS);
        HBox.setHgrow(mr, Priority.ALWAYS);
        HBox meters = new HBox(8, ml, mr);
        VBox.setVgrow(meters, Priority.ALWAYS);
        Label hg = duKey("⧗  Hour-glass");
        VBox unit = new VBox(10, du, lcds, hg, hourglass, meters);
        unit.getStyleClass().add("sdl-unit");
        unit.setPrefWidth(380);
        unit.setMinWidth(340);

        Label ch = new Label("EUSAMA adhesion  ·  left (blue) / right (red)");
        ch.getStyleClass().add("sdl-h");
        VBox.setVgrow(chart, Priority.ALWAYS);
        scope.setPrefHeight(120);
        VBox mid = new VBox(10, ch, chart, scope);
        mid.getStyleClass().add("sdl-panel");
        HBox.setHgrow(mid, Priority.ALWAYS);

        // remote control
        go.getStyleClass().addAll("sdl-rc", "sdl-rc-green");
        go.setMaxWidth(Double.MAX_VALUE);
        go.setOnAction(e -> continueOrSend());
        Button rep = rc("↻  Repeat axle", "sdl-rc-blue");
        rep.setOnAction(e -> core.repeatAxle());
        Button stop = rc("■  Stop", "sdl-rc-red");
        stop.setOnAction(e -> core.cancel());
        Button orders = rc("F5  Orders", null);
        orders.setOnAction(e -> { if (!core.running()) { tab = 0; refreshCenter(); } });
        Slider sp = new Slider(0.5, 4, core.speed.get());
        sp.valueProperty().bindBidirectional(core.speed);
        Label spl = new Label("Simulation speed");
        spl.getStyleClass().add("sdl-muted");
        Label rcH = new Label("Remote control");
        rcH.getStyleClass().add("sdl-h");
        Region rs = new Region();
        VBox.setVgrow(rs, Priority.ALWAYS);
        Label lim = new Label("EUSAMA limits\n≥ 40 %  good\n20 – 39 %  sufficient\n< 20 %  poor\nΔ L/R ≤ 20 %");
        lim.getStyleClass().add("sdl-muted");
        VBox remote = new VBox(10, rcH, go, rep, stop, orders, rs, lim, spl, sp);
        remote.getStyleClass().add("sdl-remote");
        remote.setPrefWidth(190);

        HBox body = new HBox(14, unit, mid, remote);
        VBox.setVgrow(body, Priority.ALWAYS);
        testPage = new VBox(10, stepRow, prompt, body);
        ((VBox) testPage).setPadding(new Insets(14));

        orderPage = new VBox(ordersTable(() -> { tab = 1; refreshCenter(); }));
        orderPage.getStyleClass().add("sdl-panel");
        VBox.setVgrow(((VBox) orderPage).getChildren().getFirst(), Priority.ALWAYS);
        StackPane op = new StackPane(orderPage);
        op.setPadding(new Insets(14));
        orderPage = op;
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
            default -> "▶  Drive on";
        });
        go.setDisable(core.running());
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
                if (core.running()) return;
                if (idx == 0 || (idx == 1 && (core.job.get() != null || core.withoutOrder.get())) || (idx == 2 && core.phase.get() == Phase.RESULT)) {
                    tab = idx;
                    refreshCenter();
                }
            });
            tabs.getChildren().add(b);
        }
    }

    private void renderSteps() {
        axleLbl.setText(core.axle.get().label);
        stepbar.getChildren().clear();
        int a = switch (core.phase.get()) {
            case IDLE, DRIVE_ON -> 0;
            case WEIGHING -> 1;
            case SPIN_UP, MEASURING -> core.side.get() == Side.RIGHT ? 3 : 2;
            case AXLE_DONE, RESULT -> 4;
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

    private int lastPhaseHash;

    private void live() {
        if (content.getChildren().isEmpty() || content.getChildren().getFirst() != testPage) return;
        lcdLoad.setText(core.weightL.get() + core.weightR.get() > 1 ? SuspensionCore.f0(core.weightL.get() + core.weightR.get()) + " kg" : "---- kg");
        lcdL.setText(core.weightL.get() > 1 ? SuspensionCore.f0(core.weightL.get()) + " kg" : "---- kg");
        lcdR.setText(core.weightR.get() > 1 ? SuspensionCore.f0(core.weightR.get()) + " kg" : "---- kg");
        lcdF.setText(core.frequency.get() > 0.1 ? SuspensionCore.f1(core.frequency.get()) + " Hz" : "--.- Hz");
        hourglass.setProgress(core.phase.get() == Phase.WEIGHING ? core.hourglass.get() : core.running() || core.phase.get() == Phase.AXLE_DONE ? 1 : 0);
        AxleResult last = core.phase.get() == Phase.AXLE_DONE && !core.results.isEmpty() ? core.results.getLast() : null;
        if (last != null) chart.show(last.left().curve(), last.right().curve());
        else chart.show(core.curveL, core.curveR);
        scope.draw();
        int h = core.phase.get().ordinal() * 10 + (core.side.get() == null ? 0 : core.side.get().ordinal() + 1);
        if (h != lastPhaseHash) { lastPhaseHash = h; renderSteps(); }
        go.setDisable(core.running());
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
        if (e.getEventType() == KeyEvent.KEY_PRESSED && e.getCode() == KeyCode.F5 && !core.running()) {
            tab = 0;
            refreshCenter();
            return true;
        }
        return super.handleKey(e);
    }
}
