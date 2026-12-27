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
 * MAHA MSD 3000 axle damping tester in the EUROSYSTEM style: blue frame with yellow MAHA badge,
 * chevron progress (vehicle → front axle → rear axle → result), dark measuring panel with the
 * amplitude response of both sides (sweep 10 → 5 Hz, measured simultaneously), Lehr damping
 * values per wheel and the EUROSYSTEM function key bar.
 */
public class MsdView extends SuspScreen {

    private static final String[] CHEVRONS = {"Vehicle", "Front axle", "Rear axle", "Result"};
    private static final Color BG = Color.web("#0c1a2c"), GRID = Color.web("#1c3150"), TEXT = Color.web("#9fb8d6"),
            L = Color.web("#33aaff"), R = Color.web("#ffcc00");

    private final BorderPane root = new BorderPane();
    private final StackPane content = new StackPane();
    private final HBox chevrons = new HBox(2);
    private final Label vehicle = new Label();
    private final ResponseChart chart = new ResponseChart(core, BG, GRID, TEXT, L, R);
    private final ScopeChart scope = new ScopeChart(core, Color.web("#07111e"), GRID, TEXT, L, R);
    private final Map<String, Label> info = new LinkedHashMap<>();
    private final VBox axleBox = new VBox(6);
    private final Button next = new Button("F10  Continue ▶");
    private Node orderPage, testPage;
    private boolean showingOrders = true;

    public MsdView(SuspensionCore core) {
        super(core, "msd");
        build();
        core.tick.addListener((o, a, b) -> live());
        core.phase.addListener((o, a, b) -> { if (b != Phase.IDLE) showingOrders = false; refreshCenter(); });
        core.job.addListener((o, a, b) -> { renderVehicle(); if (b == null && !core.withoutOrder.get()) { showingOrders = true; refreshCenter(); } });
        core.dossier.addListener((o, a, b) -> renderVehicle());
        core.withoutOrder.addListener((o, a, b) -> { renderVehicle(); if (!b && core.job.get() == null) { showingOrders = true; refreshCenter(); } });
        core.results.addListener((javafx.collections.ListChangeListener<AxleResult>) c -> renderAxles());
        renderVehicle();
        refreshCenter();
    }

    public BorderPane getRoot() { return root; }

    private void build() {
        root.getStyleClass().add("msd-root");
        Label brand = new Label("MAHA");
        brand.getStyleClass().add("msd-brand");
        brand.setMinWidth(Region.USE_PREF_SIZE);
        Label sys = new Label("EUROSYSTEM · " + core.model);
        sys.getStyleClass().add("msd-sys");
        sys.setMinWidth(Region.USE_PREF_SIZE);
        vehicle.getStyleClass().add("msd-vehicle");
        Label net = new Label();
        net.textProperty().bind(core.status);
        net.getStyleClass().add("msd-net");
        core.online.addListener((o, a, b) -> net.pseudoClassStateChanged(PseudoClass.getPseudoClass("off"), !b));
        ComboBox<Technician> tech = new ComboBox<>(javafx.collections.FXCollections.observableArrayList(core.technicians));
        tech.valueProperty().bindBidirectional(core.technician);
        tech.setConverter(new javafx.util.StringConverter<>() {
            public String toString(Technician t) { return t == null ? "" : t.name(); }
            public Technician fromString(String s) { return null; }
        });
        net.setMinWidth(Region.USE_PREF_SIZE);
        tech.setMinWidth(Region.USE_PREF_SIZE);
        vehicle.setMinWidth(0);
        Label dloc = new Label(core.sync.dLoc());
        dloc.setMinWidth(Region.USE_PREF_SIZE);
        dloc.getStyleClass().add("msd-dloc");
        Label clock = new Label();
        clock.getStyleClass().add("msd-clock");
        clock.setMinWidth(Region.USE_PREF_SIZE);
        Timeline t = new Timeline(new KeyFrame(Duration.seconds(1), e -> clock.setText(LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss")))));
        t.setCycleCount(Timeline.INDEFINITE);
        t.play();
        Region s = new Region();
        HBox.setHgrow(s, Priority.ALWAYS);
        HBox head = new HBox(16, brand, sys, vehicle, s, net, tech, dloc, clock);
        head.setAlignment(Pos.CENTER_LEFT);
        head.getStyleClass().add("msd-head");
        chevrons.getStyleClass().add("msd-chevrons");
        chevrons.setAlignment(Pos.CENTER_LEFT);
        root.setTop(new VBox(head, chevrons));

        Label prompt = new Label();
        prompt.textProperty().bind(core.prompt);
        prompt.getStyleClass().add("msd-prompt");
        prompt.setMaxWidth(Double.MAX_VALUE);
        prompt.setWrapText(true);

        Meter ml = new Meter(Side.LEFT, Color.web("#10243c"), Color.web("#07111e"), Color.WHITE, L);
        Meter mr = new Meter(Side.RIGHT, Color.web("#10243c"), Color.web("#07111e"), Color.WHITE, R);
        Label ct = new Label("Amplitude response  ·  sweep " + SuspensionCore.f0(core.startHz) + " → " + SuspensionCore.f0(core.endHz) + " Hz  ·  left / right simultaneously");
        ct.getStyleClass().add("msd-m-name");
        VBox.setVgrow(chart, Priority.ALWAYS);
        scope.setPrefHeight(120);
        VBox mid = new VBox(8, ct, chart, scope);
        HBox.setHgrow(mid, Priority.ALWAYS);
        HBox measure = new HBox(12, ml, mid, mr);
        measure.getStyleClass().add("msd-measure");
        HBox.setHgrow(measure, Priority.ALWAYS);

        GridPane g = new GridPane();
        g.setHgap(14);
        g.setVgap(8);
        int r = 0;
        for (String k : new String[]{"Axle load", "Plate load L / R", "Frequency", "Status"}) {
            Label v = new Label("—");
            v.getStyleClass().add("msd-val");
            info.put(k, v);
            g.add(key(k), 0, r);
            g.add(v, 1, r++);
        }
        Label ih = new Label("Measuring data");
        ih.getStyleClass().add("msd-boxtitle");
        Label ah = new Label("Damping ratio D (Lehr)");
        ah.getStyleClass().add("msd-boxtitle");
        Label lim = new Label("D ≥ 0.10 OK · 0.08 – 0.10 borderline\n< 0.08 failed · Δ L/R ≤ 25 %\nAuto start: load > 100 kg on both plates");
        lim.getStyleClass().add("msd-muted");
        VBox side = new VBox(12, ih, g, new Separator(), ah, axleBox, new Separator(), lim);
        side.getStyleClass().add("msd-box");
        side.setPrefWidth(330);
        side.setMinWidth(300);

        HBox body = new HBox(12, measure, side);
        VBox.setVgrow(body, Priority.ALWAYS);
        testPage = new VBox(12, prompt, body);
        ((VBox) testPage).setPadding(new Insets(14));

        VBox op = new VBox(ordersTable(() -> { showingOrders = false; refreshCenter(); }));
        op.getStyleClass().add("msd-box");
        VBox.setVgrow(op.getChildren().getFirst(), Priority.ALWAYS);
        StackPane ow = new StackPane(op);
        ow.setPadding(new Insets(14));
        orderPage = ow;

        // function key bar
        Button f3 = fkey("F3  Drive on", null);
        f3.setOnAction(e -> core.driveOn());
        Button f5 = fkey("F5  Job list", null);
        f5.setOnAction(e -> { if (!core.running()) { showingOrders = true; refreshCenter(); } });
        Button f7 = fkey("F7  Repeat axle", null);
        f7.setOnAction(e -> core.repeatAxle());
        Button f9 = fkey("F9  Abort", "msd-abort");
        f9.setOnAction(e -> core.cancel());
        next.getStyleClass().addAll("msd-fkey", "msd-next");
        next.setOnAction(e -> continueOrSend());
        Slider sp = new Slider(0.5, 4, core.speed.get());
        sp.valueProperty().bindBidirectional(core.speed);
        Label spl = new Label("simulation");
        spl.getStyleClass().add("msd-muted");
        Region fs = new Region();
        HBox.setHgrow(fs, Priority.ALWAYS);
        HBox fbar = new HBox(10, f3, f5, f7, fs, spl, sp, f9, next);
        fbar.setAlignment(Pos.CENTER_LEFT);
        fbar.getStyleClass().add("msd-fbar");
        root.setBottom(fbar);
        root.setCenter(new StackPane(content, toasts));
        renderAxles();
    }

    @Override
    protected void refreshCenter() {
        renderChevrons();
        Node n;
        if (showingOrders || (core.job.get() == null && !core.withoutOrder.get())) n = orderPage;
        else if (core.phase.get() == Phase.RESULT) {
            VBox v = new VBox(protocolPanel(null));
            v.getStyleClass().add("msd-box");
            ScrollPane sc = new ScrollPane(v);
            sc.setFitToWidth(true);
            sc.getStyleClass().add("msd-scroll");
            StackPane w = new StackPane(sc);
            w.setPadding(new Insets(14));
            n = w;
        } else n = testPage;
        content.getChildren().setAll(n);
        next.setText(core.phase.get() == Phase.RESULT ? "F10  Send to DMS ▶" : "F10  Continue ▶");
        next.setDisable(core.running());
    }

    private void renderChevrons() {
        chevrons.getChildren().clear();
        int cur = showingOrders || core.job.get() == null && !core.withoutOrder.get() ? 0
                : core.phase.get() == Phase.RESULT ? 3 : core.results.isEmpty() ? 1 : core.results.size() == 1 && core.phase.get() == Phase.AXLE_DONE ? 1 : 2;
        if (core.results.size() >= 2 && core.phase.get() != Phase.RESULT) cur = 2;
        for (int i = 0; i < CHEVRONS.length; i++) {
            Label c = new Label(CHEVRONS[i]);
            c.getStyleClass().add("msd-chev");
            if (i == cur) c.getStyleClass().add("current");
            else if (i < cur || (i == 1 && !core.results.isEmpty()) || (i == 2 && core.results.size() >= 2)) {
                boolean ok = i == 0 || core.result(i == 1 ? Axle.FRONT : Axle.REAR).map(core::axleOk).orElse(true);
                c.getStyleClass().add(ok ? "passed" : "failed");
            }
            chevrons.getChildren().add(c);
        }
    }

    private void renderAxles() {
        axleBox.getChildren().clear();
        for (Axle a : Axle.values()) {
            AxleResult r = core.result(a).orElse(null);
            Label n = new Label(a.label);
            n.getStyleClass().add("msd-item");
            n.setMinWidth(80);
            if (r == null) {
                axleBox.getChildren().add(new HBox(10, n, key("—")));
                continue;
            }
            Label l = gradeLabel(r.left()), rr = gradeLabel(r.right());
            l.setText("L " + SuspensionCore.f2(r.left().damping()));
            rr.setText("R " + SuspensionCore.f2(r.right().damping()));
            Label d = new Label("Δ " + SuspensionCore.f0(r.diff(core.method)) + " %");
            d.getStyleClass().add(r.diff(core.method) <= core.diffLimit() ? "msd-ok" : "msd-bad");
            axleBox.getChildren().add(new HBox(10, n, l, rr, d));
        }
    }

    private void renderVehicle() { vehicle.setText(vehicleText()); }

    private int lastHash = -1;

    private void live() {
        int h = core.phase.get().ordinal();
        if (h != lastHash) { lastHash = h; renderChevrons(); next.setDisable(core.running()); }
        if (content.getChildren().isEmpty() || content.getChildren().getFirst() != testPage) return;
        info.get("Axle load").setText(core.weightL.get() + core.weightR.get() > 1 ? SuspensionCore.f0(core.weightL.get() + core.weightR.get()) + " kg" : "—");
        info.get("Plate load L / R").setText(core.weightL.get() > 1 ? SuspensionCore.f0(core.weightL.get()) + " / " + SuspensionCore.f0(core.weightR.get()) + " kg" : "—");
        info.get("Frequency").setText(core.frequency.get() > 0.1 ? SuspensionCore.f1(core.frequency.get()) + " Hz" : "—");
        info.get("Status").setText(phaseText() + " · " + core.axle.get().label);
        AxleResult last = core.phase.get() == Phase.AXLE_DONE && !core.results.isEmpty() ? core.results.getLast() : null;
        if (last != null) chart.show(last.left().curve(), last.right().curve());
        else chart.show(core.curveL, core.curveR);
        scope.draw();
    }

    private Button fkey(String t, String extra) {
        Button b = new Button(t);
        b.getStyleClass().add("msd-fkey");
        if (extra != null) b.getStyleClass().add(extra);
        return b;
    }

    @Override
    public boolean handleKey(KeyEvent e) {
        if (e.getEventType() == KeyEvent.KEY_PRESSED) {
            KeyCode c = e.getCode();
            if (c == KeyCode.F3) { core.driveOn(); return true; }
            if (c == KeyCode.F5 && !core.running()) { showingOrders = true; refreshCenter(); return true; }
            if (c == KeyCode.F7) { core.repeatAxle(); return true; }
            if (c == KeyCode.F9) { core.cancel(); return true; }
            if (c == KeyCode.F10) { continueOrSend(); return true; }
        }
        return super.handleKey(e);
    }
}
