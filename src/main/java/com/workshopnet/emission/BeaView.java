package com.workshopnet.emission;

import com.workshopnet.emission.EmissionCore.*;
import com.workshopnet.oil.OilJob;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.util.Duration;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * Bosch BEA PC style screen: light Bosch frame, step-by-step guide on the left with status per
 * step, measured values as large tiles with limits, trend, and the function key bar
 * (THROTTLE, F12 continue, cancel).
 */
public class BeaView extends EmissionScreen {

    private final BorderPane root = new BorderPane();
    private final VBox steps = new VBox(4);
    private final StackPane center = new StackPane();
    private final Label vehicle = new Label();
    private final Label prompt = new Label();
    private final Map<String, Label[]> tiles = new HashMap<>();
    private final Button throttle = new Button("THROTTLE  (hold / Space)");
    private Step shownStep;
    private boolean showingOrders = true;

    public BeaView(EmissionCore core) {
        super(core, "bea", false);
        build();
        core.step.addListener((o, a, b) -> { showingOrders = false; renderVehicle(); refreshCenter(); });
        core.states.values().forEach(s -> s.addListener((o, a, b) -> { renderVehicle(); renderSteps(); if (core.step.get() == Step.RESULT || core.step.get() == Step.OBD) refreshCenter(); }));
        core.job.addListener((o, a, b) -> { renderVehicle(); if (b == null) { showingOrders = true; refreshCenter(); } });
        core.dossier.addListener((o, a, b) -> { renderVehicle(); if (core.step.get() == Step.ID) refreshCenter(); });
        core.fuel.addListener((o, a, b) -> refreshCenter());
        core.tick.addListener((o, a, b) -> live());
        renderSteps();
        renderVehicle();
        refreshCenter();
    }

    public BorderPane getRoot() { return root; }

    private void build() {
        root.getStyleClass().add("bea-root");
        Label brand = new Label("BOSCH");
        brand.getStyleClass().add("bea-brand");
        Label m = new Label(core.model + "  ·  BEA PC Software");
        m.getStyleClass().add("bea-model");
        m.setMinWidth(Region.USE_PREF_SIZE);
        vehicle.getStyleClass().add("bea-vehicle");
        vehicle.setMaxWidth(600);
        Label net = new Label();
        net.textProperty().bind(core.status);
        net.getStyleClass().add("bea-net");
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
        clock.getStyleClass().add("bea-clock");
        clock.setMinWidth(Region.USE_PREF_SIZE);
        Timeline t = new Timeline(new KeyFrame(Duration.seconds(1), e -> clock.setText(LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm")))));
        t.setCycleCount(Timeline.INDEFINITE);
        t.play();
        Label dl = new Label(core.sync.dLoc());
        dl.setMinWidth(Region.USE_PREF_SIZE);
        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);
        HBox head = new HBox(18, new VBox(0, brand, m), vehicle, sp, net, tech, dl, clock);
        head.setAlignment(Pos.CENTER_LEFT);
        head.getStyleClass().add("bea-header");
        root.setTop(head);

        Label stTitle = new Label("AU test steps");
        stTitle.getStyleClass().add("bea-steps-title");
        Button orders = new Button("☰  Work orders");
        orders.getStyleClass().add("bea-ghost");
        orders.setMaxWidth(Double.MAX_VALUE);
        orders.setOnAction(e -> { showingOrders = true; refreshCenter(); });
        VBox left = new VBox(10, stTitle, steps, new Region(), orders);
        VBox.setVgrow(left.getChildren().get(2), Priority.ALWAYS);
        left.getStyleClass().add("bea-left");
        left.setPrefWidth(250);
        root.setLeft(left);

        prompt.getStyleClass().add("bea-prompt");
        prompt.textProperty().bind(core.prompt);
        prompt.setMaxWidth(Double.MAX_VALUE);
        prompt.setWrapText(true);
        VBox main = new VBox(12, prompt, center);
        VBox.setVgrow(center, Priority.ALWAYS);
        main.setPadding(new Insets(14, 16, 10, 16));
        root.setCenter(new StackPane(main, toasts));

        throttle.getStyleClass().addAll("bea-fkey", "bea-throttle");
        throttle.setOnMousePressed(e -> core.throttle(true));
        throttle.setOnMouseReleased(e -> core.throttle(false));
        throttle.setFocusTraversable(false);
        Button next = new Button("F12  Continue ▶");
        next.getStyleClass().addAll("bea-fkey", "bea-next");
        next.setOnAction(e -> continueOrSend());
        next.setFocusTraversable(false);
        Button cancel = new Button("Esc  Cancel AU");
        cancel.getStyleClass().add("bea-fkey");
        cancel.setOnAction(e -> core.cancel());
        cancel.setFocusTraversable(false);
        Slider speed = new Slider(1, 5, core.speed.get());
        speed.valueProperty().bindBidirectional(core.speed);
        speed.setPrefWidth(120);
        Label sl = new Label("sim. speed");
        sl.getStyleClass().add("bea-muted");
        Region s2 = new Region();
        HBox.setHgrow(s2, Priority.ALWAYS);
        HBox fbar = new HBox(10, throttle, s2, sl, speed, cancel, next);
        fbar.setAlignment(Pos.CENTER_LEFT);
        fbar.getStyleClass().add("bea-fbar");
        root.setBottom(fbar);
    }

    private void renderSteps() {
        steps.getChildren().clear();
        if (core.job.get() == null && core.states.get(Step.ID).get() == State.OPEN) {
            Label l = new Label("Select a work order to start the AU");
            l.getStyleClass().add("bea-muted");
            l.setWrapText(true);
            steps.getChildren().add(l);
            return;
        }
        int i = 1;
        for (Step s : core.sequence()) {
            State st = core.states.get(s).get();
            Label icon = new Label(switch (st) { case PASSED -> "✔"; case FAILED -> "✘"; case RUNNING -> "▶"; default -> String.valueOf(i); });
            icon.getStyleClass().addAll("bea-step-icon", st.name().toLowerCase(Locale.ROOT));
            Label t = new Label(s.label);
            t.setWrapText(true);
            HBox row = new HBox(10, icon, t);
            row.setAlignment(Pos.CENTER_LEFT);
            row.getStyleClass().add("bea-step");
            if (s == core.step.get()) row.getStyleClass().add("current");
            steps.getChildren().add(row);
            i++;
        }
    }

    private void renderVehicle() {
        OilJob j = core.job.get();
        var d = core.dossier.get();
        vehicle.setText(j == null ? (core.step.get() == Step.ID && core.states.get(Step.ID).get() == State.OPEN ? "No vehicle" : "Test without work order · " + core.fuel.get() + " · " + core.euro.get()) : nz(j.plate()) + "   " + (d == null ? nz(j.model()) : nz(d.v("make")) + " " + nz(d.v("variant"))));
    }

    @Override
    protected void refreshCenter() {
        renderSteps();
        tiles.clear();
        Step s = core.step.get();
        shownStep = s;
        Node content;
        boolean noTest = core.job.get() == null && core.states.get(Step.ID).get() == State.OPEN;
        if (showingOrders || noTest) content = ordersTable(() -> { showingOrders = false; refreshCenter(); });
        else content = switch (s) {
            case ID -> vehiclePanel();
            case VISUAL -> visualPanel();
            case OBD -> new VBox(14, obdPanel(), measurePanel());
            case FREE_ACC -> new VBox(14, measurePanel(), box("Free accelerations", accelerationTable()));
            case RESULT -> protocolPanel(() -> { showingOrders = true; refreshCenter(); });
            default -> measurePanel();
        };
        ScrollPane sp = new ScrollPane(content);
        sp.setFitToWidth(true);
        sp.setFitToHeight(content instanceof VBox v && v.getChildren().size() == 2 && showingOrders);
        sp.getStyleClass().add("bea-scroll");
        center.getChildren().setAll(sp);
        throttle.setDisable(!(s == Step.TEMP || s == Step.HIGH_IDLE || s == Step.CUTOFF || s == Step.FREE_ACC) || showingOrders);
    }

    private Node measurePanel() {
        FlowPane flow = new FlowPane(12, 12);
        for (Value v : values()) {
            Label name = new Label(v.name());
            name.getStyleClass().add("bea-tile-name");
            Label val = new Label("—");
            val.getStyleClass().add("bea-tile-val");
            Label unit = new Label(v.unit());
            unit.getStyleClass().add("bea-tile-unit");
            Label lim = new Label(v.limitText().apply(core).isEmpty() ? " " : "Limit " + v.limitText().apply(core));
            lim.getStyleClass().add("bea-tile-lim");
            HBox vu = new HBox(6, val, unit);
            vu.setAlignment(Pos.BASELINE_LEFT);
            VBox tile = new VBox(4, name, vu, lim);
            tile.getStyleClass().add("bea-tile");
            tile.setPrefWidth(205);
            tiles.put(v.key(), new Label[]{val, name});
            tile.setUserData(v);
            flow.getChildren().add(tile);
        }
        Label stable = new Label();
        stable.getStyleClass().add("bea-muted");
        tiles.put("_stable", new Label[]{stable});
        trend.setPrefHeight(230);
        VBox tr = new VBox(6, trend, stable);
        VBox v = new VBox(14, flow, box("Trend", tr));
        live();
        return v;
    }

    private void live() {
        if (tiles.isEmpty()) return;
        for (Value v : values()) {
            Label[] l = tiles.get(v.key());
            if (l == null) continue;
            double x = v.get().apply(core);
            l[0].setText(v.key().equals("lambda") && x == 0 ? "—" : fmt(x, v.decimals()));
            Boolean ok = v.ok().apply(core);
            Node tile = l[0].getParent().getParent();
            tile.pseudoClassStateChanged(javafx.css.PseudoClass.getPseudoClass("ok"), Boolean.TRUE.equals(ok));
            tile.pseudoClassStateChanged(javafx.css.PseudoClass.getPseudoClass("bad"), Boolean.FALSE.equals(ok));
        }
        Label[] st = tiles.get("_stable");
        if (st != null) {
            st[0].setText(core.step.get() == Step.HIGH_IDLE ? String.format(Locale.US, "Stable in the rpm window: %.0f / 10 s", Math.min(10, core.stableSeconds.get()))
                    : core.step.get() == Step.FREE_ACC ? core.accelerations.size() + " acceleration(s) — mean of the last 3 is evaluated" : "");
        }
        trend.set(core.trend, series());
    }
}
