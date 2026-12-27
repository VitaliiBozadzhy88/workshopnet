package com.workshopnet.emission;

import com.workshopnet.emission.EmissionCore.*;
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
import javafx.util.Duration;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * MAHA MET 6.3 / EUROSYSTEM style screen: blue frame with yellow accent, test progress as a
 * chevron bar on top, measured values as large bar meters with limit marks on a dark measuring
 * panel, the step panel on the right and big function keys (F2 gas pedal, F9 abort, F10 continue).
 */
public class MahaView extends EmissionScreen {

    private final BorderPane root = new BorderPane();
    private final HBox chevrons = new HBox(0);
    private final HBox meters = new HBox(14);
    private final VBox side = new VBox(14);
    private final StackPane body = new StackPane();
    private final Label vehicle = new Label();
    private final Label prompt = new Label();
    private final Map<String, Node[]> bars = new HashMap<>();
    private final Button gas = new Button("F2  GAS PEDAL (hold)");
    private boolean showingOrders = true;

    public MahaView(EmissionCore core) {
        super(core, "mh", true);
        build();
        core.step.addListener((o, a, b) -> { showingOrders = false; renderVehicle(); refreshCenter(); });
        core.states.values().forEach(s -> s.addListener((o, a, b) -> { renderVehicle(); renderChevrons(); if (core.step.get() == Step.RESULT || core.step.get() == Step.OBD) refreshCenter(); }));
        core.job.addListener((o, a, b) -> { renderVehicle(); if (b == null) { showingOrders = true; refreshCenter(); } });
        core.dossier.addListener((o, a, b) -> { renderVehicle(); if (core.step.get() == Step.ID) refreshCenter(); });
        core.fuel.addListener((o, a, b) -> refreshCenter());
        core.tick.addListener((o, a, b) -> live());
        renderVehicle();
        refreshCenter();
    }

    public BorderPane getRoot() { return root; }

    private void build() {
        root.getStyleClass().add("mh-root");
        Label brand = new Label("MAHA");
        brand.getStyleClass().add("mh-brand");
        brand.setMinWidth(Region.USE_PREF_SIZE);
        Label sys = new Label("EUROSYSTEM · " + core.model);
        sys.getStyleClass().add("mh-sys");
        sys.setMinWidth(Region.USE_PREF_SIZE);
        vehicle.getStyleClass().add("mh-vehicle");
        vehicle.setMaxWidth(560);
        Label net = new Label();
        net.textProperty().bind(core.status);
        net.getStyleClass().add("mh-net");
        net.setMinWidth(Region.USE_PREF_SIZE);
        core.online.addListener((o, a, b) -> net.pseudoClassStateChanged(javafx.css.PseudoClass.getPseudoClass("off"), !b));
        ComboBox<Technician> tech = new ComboBox<>();
        tech.getItems().setAll(core.technicians);
        tech.valueProperty().bindBidirectional(core.technician);
        tech.setConverter(new javafx.util.StringConverter<>() {
            public String toString(Technician t) { return t == null ? "" : t.name(); }
            public Technician fromString(String s) { return null; }
        });
        tech.setMinWidth(170);
        Label clock = new Label();
        clock.getStyleClass().add("mh-clock");
        clock.setMinWidth(Region.USE_PREF_SIZE);
        Timeline t = new Timeline(new KeyFrame(Duration.seconds(1), e -> clock.setText(LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss")))));
        t.setCycleCount(Timeline.INDEFINITE);
        t.play();
        Label dl = new Label(core.sync.dLoc());
        dl.getStyleClass().add("mh-dloc");
        dl.setMinWidth(Region.USE_PREF_SIZE);
        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);
        HBox head = new HBox(16, brand, sys, vehicle, sp, net, tech, dl, clock);
        head.setAlignment(Pos.CENTER_LEFT);
        head.getStyleClass().add("mh-head");
        chevrons.getStyleClass().add("mh-chevrons");
        root.setTop(new VBox(head, chevrons));

        prompt.getStyleClass().add("mh-prompt");
        prompt.textProperty().bind(core.prompt);
        prompt.setMaxWidth(Double.MAX_VALUE);
        prompt.setWrapText(true);
        VBox main = new VBox(12, prompt, body);
        VBox.setVgrow(body, Priority.ALWAYS);
        main.setPadding(new Insets(14));
        root.setCenter(new StackPane(main, toasts));

        gas.getStyleClass().addAll("mh-fkey", "mh-gas");
        gas.setOnMousePressed(e -> core.throttle(true));
        gas.setOnMouseReleased(e -> core.throttle(false));
        gas.setFocusTraversable(false);
        Button orders = new Button("F5  Job list");
        orders.getStyleClass().add("mh-fkey");
        orders.setOnAction(e -> { showingOrders = true; refreshCenter(); });
        Button abort = new Button("F9  Abort");
        abort.getStyleClass().addAll("mh-fkey", "mh-abort");
        abort.setOnAction(e -> core.cancel());
        Button next = new Button("F10  Continue ▶");
        next.getStyleClass().addAll("mh-fkey", "mh-next");
        next.setOnAction(e -> continueOrSend());
        for (Button b : List.of(orders, abort, next)) b.setFocusTraversable(false);
        Slider speed = new Slider(1, 5, core.speed.get());
        speed.valueProperty().bindBidirectional(core.speed);
        speed.setPrefWidth(110);
        Label sl = new Label("simulation");
        sl.getStyleClass().add("mh-muted");
        Region s2 = new Region();
        HBox.setHgrow(s2, Priority.ALWAYS);
        HBox fbar = new HBox(10, gas, orders, s2, sl, speed, abort, next);
        fbar.setAlignment(Pos.CENTER_LEFT);
        fbar.getStyleClass().add("mh-fbar");
        root.setBottom(fbar);
    }

    @Override
    public boolean handleKey(KeyEvent e) {
        KeyCode c = e.getCode();
        boolean pressed = e.getEventType() == KeyEvent.KEY_PRESSED;
        if (c == KeyCode.F2) { core.throttle(pressed); return true; }
        if (pressed && c == KeyCode.F10) { continueOrSend(); return true; }
        if (pressed && c == KeyCode.F9) { core.cancel(); return true; }
        if (pressed && c == KeyCode.F5) { showingOrders = true; refreshCenter(); return true; }
        return super.handleKey(e);
    }

    private void renderChevrons() {
        chevrons.getChildren().clear();
        if (core.job.get() == null && core.states.get(Step.ID).get() == State.OPEN) {
            Label l = new Label("Job list — select a vehicle for the emission test");
            l.getStyleClass().add("mh-chev-empty");
            chevrons.getChildren().add(l);
            return;
        }
        for (Step s : core.sequence()) {
            State st = core.states.get(s).get();
            Label l = new Label((st == State.PASSED ? "✔ " : st == State.FAILED ? "✘ " : "") + shortName(s));
            l.getStyleClass().addAll("mh-chev", st.name().toLowerCase(Locale.ROOT));
            if (s == core.step.get()) l.getStyleClass().add("current");
            chevrons.getChildren().add(l);
        }
    }

    private static String shortName(Step s) {
        return switch (s) {
            case ID -> "Vehicle";
            case VISUAL -> "Visual";
            case PREP -> "Device";
            case TEMP -> "Temperature";
            case OBD -> "OBD";
            case IDLE -> "Idle";
            case HIGH_IDLE -> "Gas analysis";
            case CUTOFF -> "Cut-off";
            case FREE_ACC -> "Opacity";
            case PN -> "PN";
            case RESULT -> "Result";
        };
    }

    private void renderVehicle() {
        OilJob j = core.job.get();
        var d = core.dossier.get();
        vehicle.setText(j == null ? (core.step.get() == Step.ID && core.states.get(Step.ID).get() == State.OPEN ? "" : "TEST WITHOUT WORK ORDER  ·  " + core.fuel.get() + "  ·  " + core.euro.get()) : nz(j.plate()) + "  ·  " + (d == null ? nz(j.model()) : nz(d.v("make")) + " " + nz(d.v("variant"))) + "  ·  " + core.euro.get());
    }

    @Override
    protected void refreshCenter() {
        renderChevrons();
        bars.clear();
        Step s = core.step.get();
        boolean noTest = core.job.get() == null && core.states.get(Step.ID).get() == State.OPEN;
        if (showingOrders || noTest) {
            Node t = ordersTable(() -> { showingOrders = false; refreshCenter(); });
            VBox box = new VBox(t);
            VBox.setVgrow(t, Priority.ALWAYS);
            box.getStyleClass().add("mh-box");
            body.getChildren().setAll(box);
            gas.setDisable(true);
            return;
        }
        Node stepPanel = switch (s) {
            case ID -> vehiclePanel();
            case VISUAL -> visualPanel();
            case OBD -> obdPanel();
            case FREE_ACC -> box("Free accelerations", accelerationTable());
            case RESULT -> protocolPanel(() -> { showingOrders = true; refreshCenter(); });
            default -> box(s.label, info(s));
        };
        if (s == Step.ID || s == Step.VISUAL || s == Step.RESULT) {
            ScrollPane sp = new ScrollPane(stepPanel);
            sp.setFitToWidth(true);
            sp.getStyleClass().add("mh-scroll");
            body.getChildren().setAll(sp);
        } else {
            meters.getChildren().clear();
            for (Value v : values()) meters.getChildren().add(meter(v));
            meters.setAlignment(Pos.BOTTOM_LEFT);
            VBox panel = new VBox(12, meters, trend);
            panel.getStyleClass().add("mh-measure");
            trend.setPrefHeight(200);
            VBox.setVgrow(meters, Priority.ALWAYS);
            side.getChildren().setAll(stepPanel);
            side.setPrefWidth(400);
            side.setMinWidth(360);
            HBox h = new HBox(14, panel, side);
            HBox.setHgrow(panel, Priority.ALWAYS);
            body.getChildren().setAll(h);
            live();
        }
        gas.setDisable(!(s == Step.TEMP || s == Step.HIGH_IDLE || s == Step.CUTOFF || s == Step.FREE_ACC));
    }

    private Node info(Step s) {
        Limits l = core.limits.get();
        GridPane g = grid();
        int r = 0;
        switch (s) {
            case PREP -> {
                r = row(g, r, "Zero calibration", "ambient air");
                r = row(g, r, "Leak test", "probe closed");
                r = row(g, r, core.fuel.get() == Fuel.PETROL ? "HC residue" : "Opacimeter", core.fuel.get() == Fuel.PETROL ? "< 20 ppm" : "measuring cell heat-up");
            }
            case TEMP -> r = row(g, r, "Required", "≥ " + (int) l.oilMin() + " °C (oil, dipstick probe)");
            case IDLE -> r = row(g, r, "Idle speed", (int) l.idleMin() + " – " + (int) l.idleMax() + " rpm");
            case HIGH_IDLE -> {
                r = row(g, r, "Engine speed", (int) l.hiMin() + " – " + (int) l.hiMax() + " rpm, 10 s stable");
                r = row(g, r, "CO", "≤ " + EmissionCore.f2(l.coMax()) + " %vol");
                r = row(g, r, "Lambda", EmissionCore.f2(l.lambdaMin()) + " – " + EmissionCore.f2(l.lambdaMax()));
            }
            case CUTOFF -> r = row(g, r, "Cut-off speed", (int) l.cutMin() + " – " + (int) l.cutMax() + " rpm");
            case PN -> r = row(g, r, "Particle number", "≤ 250 000 #/cm³ at idle (Euro 6)");
            default -> { }
        }
        Label stable = new Label();
        stable.getStyleClass().add("mh-muted");
        bars.put("_stable", new Node[]{stable});
        return new VBox(10, g, stable);
    }

    /** Vertical bar meter with limit mark and big digital value. */
    private Node meter(Value v) {
        Label name = new Label(v.name());
        name.getStyleClass().add("mh-m-name");
        Label val = new Label("—");
        val.getStyleClass().add("mh-m-val");
        Label unit = new Label(v.unit().isEmpty() ? " " : v.unit());
        unit.getStyleClass().add("mh-m-unit");
        StackPane track = new StackPane();
        track.getStyleClass().add("mh-m-track");
        track.setPrefSize(64, 220);
        track.setMinHeight(120);
        Region fill = new Region();
        fill.getStyleClass().add("mh-m-fill");
        fill.setMaxHeight(0);
        StackPane.setAlignment(fill, Pos.BOTTOM_CENTER);
        track.getChildren().add(fill);
        String lt = v.limitText().apply(core);
        Label lim = new Label(lt.isEmpty() ? " " : lt);
        lim.getStyleClass().add("mh-m-lim");
        VBox box = new VBox(6, name, val, unit, track, lim);
        box.setAlignment(Pos.BOTTOM_CENTER);
        box.getStyleClass().add("mh-meter");
        VBox.setVgrow(track, Priority.ALWAYS);
        HBox.setHgrow(box, Priority.ALWAYS);
        box.setMaxWidth(170);
        bars.put(v.key(), new Node[]{val, fill, track, box});
        return box;
    }

    private void live() {
        if (bars.isEmpty()) return;
        for (Value v : values()) {
            Node[] n = bars.get(v.key());
            if (n == null) continue;
            double x = v.get().apply(core);
            ((Label) n[0]).setText(v.key().equals("lambda") && x == 0 ? "—" : fmt(x, v.decimals()));
            double h = ((Region) n[2]).getHeight() <= 0 ? 220 : ((Region) n[2]).getHeight();
            double frac = Math.min(1, Math.max(0, v.key().equals("lambda") ? (x - 0.8) / 0.4 : x / v.max().apply(core)));
            ((Region) n[1]).setMaxHeight(h * frac);
            ((Region) n[1]).setPrefHeight(h * frac);
            Boolean ok = v.ok().apply(core);
            n[3].pseudoClassStateChanged(javafx.css.PseudoClass.getPseudoClass("ok"), Boolean.TRUE.equals(ok));
            n[3].pseudoClassStateChanged(javafx.css.PseudoClass.getPseudoClass("bad"), Boolean.FALSE.equals(ok));
        }
        Node[] st = bars.get("_stable");
        if (st != null) ((Label) st[0]).setText(core.step.get() == Step.HIGH_IDLE
                ? String.format(Locale.US, "Stable: %.0f / 10 s", Math.min(10, core.stableSeconds.get())) : "");
        trend.set(core.trend, series());
    }
}
