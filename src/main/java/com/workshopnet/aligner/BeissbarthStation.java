package com.workshopnet.aligner;

import com.sun.net.httpserver.HttpServer;
import javafx.animation.AnimationTimer;
import javafx.animation.FadeTransition;
import javafx.animation.KeyFrame;
import javafx.animation.PauseTransition;
import javafx.animation.SequentialTransition;
import javafx.animation.Timeline;
import javafx.application.HostServices;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.geometry.Rectangle2D;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.control.Tooltip;
import javafx.scene.image.ImageView;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.TilePane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.SVGPath;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.scene.text.TextAlignment;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.util.Duration;

import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Beissbarth wheel alignment station — Q.Lign 360, Easy 3D and ML Tech+.
 *
 * Touch-friendly workflow (Job, Vehicle, Targets / compensation, Caster sweep, Measurement, Adjustment, Report):
 * Q.Lign 360 gives instant results after the targets are mounted, Easy 3D uses rolling run-out compensation,
 * ML Tech+ uses an auto-tracking camera beam and shows direction and progress of compensation and caster sweep.
 * SmartTest = quick check with printout. Stream-to-X shows the live values in any browser.
 * Theme-based printouts: standard protocol, customer printout (symptoms), accident report (vehicle dimensions).
 */
public class BeissbarthStation {

    public static final String[] MODELS = {"Beissbarth Q.Lign 360", "Beissbarth Easy 3D", "Beissbarth ML Tech+"};

    enum Step {
        JOB("Job"), VEHICLE("Vehicle"), TARGETS("Targets"), CASTER("Caster sweep"), MEASURE("Measurement"),
        ADJUST("Adjustment"), REPORT("Report");
        final String label;
        Step(String l) { label = l; }
    }

    private final StationCore core;
    private final BorderPane root = new BorderPane();
    private final StackPane content = new StackPane();
    private final StackPane overlay = new StackPane();
    private final Label toast = new Label();
    private SequentialTransition toastAnim;

    private Step step = Step.JOB;
    private boolean smartTest, targetsReady, casterDone, finished, busy;
    private boolean frontAxle;
    private int active;
    private AlignOrder selectedOrder;
    private VehicleSpec selectedSpec;
    private String reportTheme = "Standard protocol";

    private final Label modelChip = new Label();
    private final Label vehicleLabel = new Label();
    private final Label netmanLabel = new Label();
    private final VBox stepper = new VBox(4);
    private final Button backBtn = new Button("◀  Back");
    private final Button nextBtn = new Button("Next  ▶");
    private final Label hintLabel = new Label();
    private final ToggleButton streamBtn = new ToggleButton();

    private final List<ArcGauge> gauges = new ArrayList<>();
    private final List<ArcGauge> adjustGauges = new ArrayList<>();
    private final List<int[]> adjustTargets = new ArrayList<>();
    private final List<Runnable> liveUpdaters = new ArrayList<>();
    private Canvas animCanvas;

    private HttpServer streamServer;
    private int streamPort = 8282;

    private Stage stage;
    private HostServices hostServices;
    private final AnimationTimer timer;

    public BeissbarthStation(String host, int port, String dLoc, String model) {
        AlignerPrefs prefs = new AlignerPrefs("com/workshopnet/aligner/beissbarth", host, port, dLoc, MODELS[0]);
        if (model != null && !model.isBlank()) prefs.model = model;
        if (!List.of(MODELS).contains(prefs.model)) prefs.model = MODELS[0];
        core = new StationCore(prefs);
        core.setNotifier(this::toast);
        core.setOnOrdersChanged(() -> { if (step == Step.JOB) show(); });
        build();
        show();
        timer = new AnimationTimer() {
            long last;
            @Override public void handle(long now) {
                if (now - last < 40_000_000L) return;
                last = now;
                refresh(now);
            }
        };
        timer.start();
    }

    public BorderPane getRoot() { return root; }
    public StationCore core() { return core; }
    public String model() { return core.prefs.model; }
    public Step step() { return step; }
    public boolean isBusy() { return busy; }
    public boolean isSmartTest() { return smartTest; }
    public String lastToast() { return toast.getText(); }
    public void attach(Stage s, HostServices hs) { stage = s; hostServices = hs; }
    public void startPolling() { core.startPolling(); }
    boolean isQLign() { return model().contains("Q.Lign"); }
    boolean isMlTech() { return model().contains("ML Tech"); }
    String shortModel() { return model().replace("Beissbarth ", ""); }

    public void shutdown() {
        timer.stop();
        stopStream();
        core.shutdown();
    }

    // =====================================================================================
    // Layout
    // =====================================================================================

    private void build() {
        root.getStyleClass().add("bb-root");

        Label brand = new Label("BEISSBARTH");
        brand.getStyleClass().add("bb-brand");
        modelChip.getStyleClass().add("bb-model-chip");
        vehicleLabel.getStyleClass().add("bb-vehicle");
        netmanLabel.getStyleClass().add("bb-netman");
        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);

        streamBtn.setId("bb-stream");
        streamBtn.setGraphic(icon("M2 16.1A5 5 0 0 1 5.9 20M2 12.05A9 9 0 0 1 9.95 20M2 8V6a2 2 0 0 1 2-2h16a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2h-6"));
        streamBtn.setText("Stream-to-X");
        streamBtn.getStyleClass().add("bb-top-btn");
        streamBtn.setFocusTraversable(false);
        streamBtn.setOnAction(e -> toggleStream());
        Button settings = topButton("bb-settings", "Settings",
                "M12 15a3 3 0 1 0 0-6 3 3 0 0 0 0 6zM19.4 15a1.7 1.7 0 0 0 .3 1.8l.1.1a2 2 0 1 1-2.8 2.8l-.1-.1a1.7 1.7 0 0 0-1.8-.3 1.7 1.7 0 0 0-1 1.5V21a2 2 0 1 1-4 0v-.1a1.7 1.7 0 0 0-1.1-1.5 1.7 1.7 0 0 0-1.8.3l-.1.1a2 2 0 1 1-2.8-2.8l.1-.1a1.7 1.7 0 0 0 .3-1.8 1.7 1.7 0 0 0-1.5-1H3a2 2 0 1 1 0-4h.1a1.7 1.7 0 0 0 1.5-1.1 1.7 1.7 0 0 0-.3-1.8l-.1-.1a2 2 0 1 1 2.8-2.8l.1.1a1.7 1.7 0 0 0 1.8.3H9a1.7 1.7 0 0 0 1-1.5V3a2 2 0 1 1 4 0v.1a1.7 1.7 0 0 0 1 1.5 1.7 1.7 0 0 0 1.8-.3l.1-.1a2 2 0 1 1 2.8 2.8l-.1.1a1.7 1.7 0 0 0-.3 1.8V9a1.7 1.7 0 0 0 1.5 1H21a2 2 0 1 1 0 4h-.1a1.7 1.7 0 0 0-1.5 1z",
                this::showSettings);
        Button help = topButton("bb-help", "Help", "M12 22a10 10 0 1 0 0-20 10 10 0 0 0 0 20zM9.1 9a3 3 0 0 1 5.8 1c0 2-3 3-3 3M12 17h.01", this::showHelp);
        HBox top = new HBox(16, brand, modelChip, vehicleLabel, sp, netmanLabel, streamBtn, settings, help);
        top.setAlignment(Pos.CENTER_LEFT);
        top.getStyleClass().add("bb-top");
        root.setTop(top);

        stepper.getStyleClass().add("bb-stepper");
        stepper.setPrefWidth(210);
        root.setLeft(stepper);

        content.getStyleClass().add("bb-content");
        toast.getStyleClass().add("bb-toast");
        toast.setVisible(false);
        toast.setMouseTransparent(true);
        StackPane.setAlignment(toast, Pos.BOTTOM_CENTER);
        StackPane.setMargin(toast, new Insets(0, 0, 20, 0));
        overlay.setPickOnBounds(false);
        overlay.getChildren().add(toast);
        root.setCenter(new StackPane(content, overlay));

        backBtn.setId("bb-back");
        nextBtn.setId("bb-next");
        backBtn.getStyleClass().add("bb-back");
        nextBtn.getStyleClass().add("bb-next");
        backBtn.setFocusTraversable(false);
        nextBtn.setFocusTraversable(false);
        backBtn.setOnAction(e -> back());
        nextBtn.setOnAction(e -> next());
        hintLabel.getStyleClass().add("bb-hint");
        hintLabel.setWrapText(true);
        hintLabel.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(hintLabel, Priority.ALWAYS);
        HBox bottom = new HBox(16, backBtn, hintLabel, nextBtn);
        bottom.setAlignment(Pos.CENTER);
        bottom.getStyleClass().add("bb-bottom");
        root.setBottom(bottom);
    }

    private SVGPath icon(String path) {
        SVGPath p = new SVGPath();
        p.setContent(path);
        p.getStyleClass().add("bb-icon");
        return p;
    }

    private Button topButton(String id, String tip, String path, Runnable r) {
        Button b = new Button();
        b.setId(id);
        b.setGraphic(icon(path));
        b.getStyleClass().add("bb-top-btn");
        b.setTooltip(new Tooltip(tip));
        b.setFocusTraversable(false);
        b.setOnAction(e -> r.run());
        return b;
    }

    private List<Step> flow() {
        if (smartTest) return List.of(Step.JOB, Step.VEHICLE, Step.TARGETS, Step.MEASURE, Step.REPORT);
        return List.of(Step.values());
    }

    private void show() {
        gauges.clear();
        adjustGauges.clear();
        adjustTargets.clear();
        liveUpdaters.clear();
        animCanvas = null;
        Node n = switch (step) {
            case JOB -> jobScreen();
            case VEHICLE -> vehicleScreen();
            case TARGETS -> targetsScreen();
            case CASTER -> casterScreen();
            case MEASURE -> measureScreen();
            case ADJUST -> adjustScreen();
            case REPORT -> reportScreen();
        };
        content.getChildren().setAll(n);
        liveUpdaters.forEach(Runnable::run);
        updateChrome();
    }

    private void updateChrome() {
        modelChip.setText(shortModel() + (smartTest ? "  •  SmartTest" : ""));
        AlignmentSession s = core.session;
        vehicleLabel.setText(s.isLoaded() ? s.spec().make() + " " + s.spec().model() + "  •  " + s.order().plate() + "  •  #" + s.order().orderNo() : "");
        stepper.getChildren().clear();
        List<Step> f = flow();
        int cur = f.indexOf(step);
        for (int i = 0; i < f.size(); i++) {
            Step st = f.get(i);
            Label num = new Label(i < cur ? "✓" : String.valueOf(i + 1));
            num.getStyleClass().add("bb-step-num");
            String name = st == Step.TARGETS ? (isQLign() ? "Targets" : "Compensation") : st.label;
            Label txt = new Label(name);
            txt.getStyleClass().add("bb-step-text");
            HBox row = new HBox(12, num, txt);
            row.setAlignment(Pos.CENTER_LEFT);
            row.getStyleClass().add("bb-step");
            row.setId("bb-step-" + st.name().toLowerCase());
            if (i == cur) row.getStyleClass().add("bb-step-active");
            else if (i < cur) row.getStyleClass().add("bb-step-done");
            final Step target = st;
            row.setOnMouseClicked(e -> jump(target));
            stepper.getChildren().add(row);
        }
        Region grow = new Region();
        VBox.setVgrow(grow, Priority.ALWAYS);
        Label station = new Label("Station " + core.prefs.dLoc);
        station.getStyleClass().add("bb-station");
        stepper.getChildren().addAll(grow, station);

        backBtn.setDisable(step == Step.JOB || busy);
        nextBtn.setDisable(busy);
        nextBtn.setText(switch (step) {
            case JOB -> "Select vehicle  ▶";
            case VEHICLE -> "Start  ▶";
            case TARGETS -> targetsReady ? "Next  ▶" : (isQLign() ? "Detect targets  ▶" : "Start compensation  ▶");
            case CASTER -> casterDone ? "Next  ▶" : "Start caster sweep  ▶";
            case MEASURE -> smartTest ? "Printout  ▶" : "Adjust  ▶";
            case ADJUST -> "Report  ▶";
            case REPORT -> finished ? "Next job  ▶" : "Finish & send  ✔";
        });
        hintLabel.setText(hint());
    }

    private String hint() {
        if (busy) return "Measuring — please wait…";
        return switch (step) {
            case JOB -> "Select a job from the DMS or start a SmartTest quick check.";
            case VEHICLE -> "Check the vehicle data from the Beissbarth database.";
            case TARGETS -> isQLign() ? "Mount the Q.Grip clamps with targets — results appear instantly."
                    : isMlTech() ? "The camera beam tracks the targets automatically. Follow the arrow to roll the vehicle."
                    : "Rolling run-out compensation: roll the vehicle back, then forward.";
            case CASTER -> "Follow the arrow: steer left, right and back to straight ahead.";
            case MEASURE -> "Actual values and vehicle dimensions.";
            case ADJUST -> {
                int[] t = activeTarget();
                yield t == null ? "Choose an axle." : "Adjusting " + core.session.sensors[t[0]].getPositionLabel() + " "
                        + WheelSensor.angleName(t[1]).toLowerCase() + "  —  ↑↓ coarse, ←→ fine, Tab next, tap a gauge to select.";
            }
            case REPORT -> finished ? "Job finished and sent to the DMS." : "Choose the printout theme, then finish the job.";
        };
    }

    // =====================================================================================
    // Navigation
    // =====================================================================================

    public void next() {
        if (busy) return;
        switch (step) {
            case JOB -> {
                if (selectedOrder == null) { toast("Select a job first."); return; }
                if (selectedOrder.status() == AlignOrder.Status.COMPLETE) { toast("This job is already complete."); return; }
                selectedSpec = core.session.isLoaded() && core.session.order() == selectedOrder ? core.session.spec() : VehicleSpec.match(selectedOrder.model());
            }
            case VEHICLE -> {
                if (!(core.session.isLoaded() && core.session.order() == selectedOrder)) {
                    if (!core.start(selectedOrder, selectedSpec != null ? selectedSpec : VehicleSpec.match(selectedOrder.model()))) {
                        selectedOrder = null;
                        show();
                        return;
                    }
                    targetsReady = casterDone = finished = false;
                } else if (selectedSpec != null && selectedSpec != core.session.spec()) {
                    core.session.applySpec(selectedSpec);
                }
            }
            case TARGETS -> {
                if (!targetsReady) { runTargets(); return; }
            }
            case CASTER -> {
                if (!casterDone) { runCasterSweep(); return; }
            }
            case MEASURE -> { }
            case ADJUST -> core.session.captureAfter();
            case REPORT -> {
                if (!finished) { finishJob(); return; }
                newJob();
                return;
            }
        }
        List<Step> f = flow();
        int i = f.indexOf(step);
        if (i < f.size() - 1) step = f.get(i + 1);
        show();
    }

    public void back() {
        if (busy) return;
        List<Step> f = flow();
        int i = f.indexOf(step);
        if (i > 0) step = f.get(i - 1);
        show();
    }

    private void jump(Step target) {
        if (busy || target == step) return;
        List<Step> f = flow();
        if (!f.contains(target)) return;
        int ti = f.indexOf(target), ci = f.indexOf(step);
        if (ti > ci) {
            if (!core.session.isLoaded()) { toast("Select a job and vehicle first."); return; }
            if (ti > f.indexOf(Step.TARGETS) && !targetsReady) { toast(isQLign() ? "Detect the targets first." : "Run the compensation first."); return; }
            if (f.contains(Step.CASTER) && ti > f.indexOf(Step.CASTER) && !casterDone) { toast("Run the caster sweep first."); return; }
        }
        step = target;
        show();
    }

    private void newJob() {
        core.session.clear();
        selectedOrder = null;
        selectedSpec = null;
        targetsReady = casterDone = finished = false;
        smartTest = false;
        step = Step.JOB;
        show();
    }

    private void finishJob() {
        if (!core.session.hasAfter()) core.session.captureAfter();
        String res = core.finish();
        saveTheme(false);
        finished = true;
        toast("Job #" + core.session.order().orderNo() + " finished (" + res + ").");
        show();
    }

    // =====================================================================================
    // Screens
    // =====================================================================================

    private VBox page(String title, String sub, Node... children) {
        Label t = new Label(title);
        t.getStyleClass().add("bb-title");
        VBox v = new VBox(14, t);
        if (sub != null) {
            Label s = new Label(sub);
            s.getStyleClass().add("bb-sub");
            s.setWrapText(true);
            v.getChildren().add(s);
        }
        v.getChildren().addAll(children);
        v.setPadding(new Insets(22, 26, 22, 26));
        return v;
    }

    private Node jobScreen() {
        FlowPane cards = new FlowPane(14, 14);
        cards.setPrefWrapLength(900);
        if (core.orders.isEmpty()) {
            Label empty = new Label("No jobs from the DMS yet — waiting for NETMAN " + core.netmanAddress() + ".");
            empty.getStyleClass().add("bb-sub");
            cards.getChildren().add(empty);
        }
        for (AlignOrder o : core.orders) {
            Label no = new Label("#" + o.orderNo());
            no.getStyleClass().add("bb-card-no");
            Label veh = new Label(o.model());
            veh.getStyleClass().add("bb-card-title");
            Label plate = new Label(o.plate() + "   " + o.owner());
            plate.getStyleClass().add("bb-card-sub");
            Label st = new Label(o.statusLabel() + (o.fromNetman() ? "  •  DMS" : "  •  Demo"));
            st.getStyleClass().addAll("bb-card-status", "bb-status-" + o.status().name().toLowerCase());
            VBox card = new VBox(6, no, veh, plate, st);
            card.getStyleClass().add("bb-card");
            card.setId("bb-job-" + o.orderNo());
            if (o == selectedOrder) card.getStyleClass().add("bb-card-selected");
            card.setOnMouseClicked(e -> {
                selectedOrder = o;
                if (e.getClickCount() == 2) next(); else show();
            });
            cards.getChildren().add(card);
        }
        ScrollPane sp = new ScrollPane(cards);
        sp.setFitToWidth(true);
        sp.getStyleClass().add("bb-scroll");
        VBox.setVgrow(sp, Priority.ALWAYS);

        Button smart = tile("bb-smarttest", "SmartTest", "Quick check with printout in under 90 seconds", () -> {
            smartTest = !smartTest;
            toast(smartTest ? "SmartTest mode: quick check without adjustment." : "Full alignment mode.");
            updateChrome();
            show();
        });
        if (smartTest) smart.getStyleClass().add("bb-tile-on");
        Button demo = tile("bb-demo", "Demo vehicle", "Create a job without the DMS", () -> {
            selectedOrder = core.newDemoOrder(VehicleSpec.PRESETS.getFirst());
            show();
        });
        Button refresh = tile("bb-refresh", "Refresh", "Ask NETMAN for new jobs", core::refreshNow);
        VBox side = new VBox(14, smart, demo, refresh);
        side.setPrefWidth(260);
        HBox box = new HBox(20, new VBox(10, sp) {{ HBox.setHgrow(this, Priority.ALWAYS); VBox.setVgrow(sp, Priority.ALWAYS); }}, side);
        VBox.setVgrow(box, Priority.ALWAYS);
        if (selectedOrder == null) {
            for (AlignOrder o : core.orders) if (o.status() != AlignOrder.Status.COMPLETE) { selectedOrder = o; break; }
            if (selectedOrder != null) javafx.application.Platform.runLater(this::show);
        }
        return page("Jobs", "Jobs received from the DMS via NETMAN. Tap a job, then “Select vehicle”.", box);
    }

    private Button tile(String id, String title, String sub, Runnable r) {
        Label t = new Label(title);
        t.getStyleClass().add("bb-tile-title");
        Label s = new Label(sub);
        s.getStyleClass().add("bb-tile-sub");
        s.setWrapText(true);
        s.setPrefWidth(220);
        VBox g = new VBox(4, t, s);
        Button b = new Button();
        b.setId(id);
        b.setGraphic(g);
        b.getStyleClass().add("bb-tile");
        b.setMaxWidth(Double.MAX_VALUE);
        b.setMinHeight(88);
        b.setPrefHeight(88);
        b.setMaxHeight(88);
        b.setFocusTraversable(false);
        b.setOnAction(e -> r.run());
        return b;
    }

    private Node vehicleScreen() {
        AlignOrder o = selectedOrder;
        if (selectedSpec == null && o != null) selectedSpec = VehicleSpec.match(o.model());
        ComboBox<VehicleSpec> specBox = new ComboBox<>(FXCollections.observableArrayList(VehicleSpec.PRESETS));
        specBox.setId("bb-spec");
        specBox.getStyleClass().add("bb-combo");
        specBox.getSelectionModel().select(selectedSpec);
        GridPane specs = new GridPane();
        specs.setHgap(26);
        specs.setVgap(10);
        Runnable fill = () -> {
            specs.getChildren().clear();
            VehicleSpec s = specBox.getValue();
            if (s == null) return;
            String[] head = {"", "Min", "Preferred", "Max"};
            for (int i = 0; i < 4; i++) specs.add(lbl(head[i], "bb-spec-head"), i, 0);
            Object[][] rows = {{"Front camber", s.frontCamber()}, {"Front caster", s.frontCaster()}, {"Front toe", s.frontToe()},
                    {"Rear camber", s.rearCamber()}, {"Rear toe", s.rearToe()}};
            for (int r = 0; r < rows.length; r++) {
                double[] v = (double[]) rows[r][1];
                specs.add(lbl((String) rows[r][0], "bb-spec-name"), 0, r + 1);
                for (int k = 0; k < 3; k++) specs.add(lbl(AlignmentSession.fmt2(v[k]), k == 1 ? "bb-spec-pref" : "bb-spec-val"), k + 1, r + 1);
            }
        };
        specBox.valueProperty().addListener((ob, a, b) -> { selectedSpec = b; fill.run(); });
        fill.run();
        GridPane info = new GridPane();
        info.setHgap(20);
        info.setVgap(8);
        String[][] kv = {{"Job", o != null ? "#" + o.orderNo() : "-"}, {"Vehicle (DMS)", o != null ? o.model() : "-"},
                {"Plate", o != null ? o.plate() : "-"}, {"Customer", o != null ? o.owner() : "-"}, {"VIN", o != null ? o.vin() : "-"}};
        for (int i = 0; i < kv.length; i++) info.addRow(i, lbl(kv[i][0], "bb-spec-name"), lbl(kv[i][1], "bb-spec-val"));
        VBox left = card(new VBox(12, lbl("Job data", "bb-card-title"), info));
        VBox right = card(new VBox(12, lbl("Beissbarth vehicle database", "bb-card-title"), specBox, specs));
        HBox.setHgrow(right, Priority.ALWAYS);
        return page("Vehicle", "OEM specifications — change the vehicle if the DMS model is not exact.", new HBox(18, left, right));
    }

    private Label lbl(String t, String cls) {
        Label l = new Label(t);
        l.getStyleClass().add(cls);
        return l;
    }

    private VBox card(Node n) {
        VBox v = new VBox(n);
        v.getStyleClass().add("bb-panel");
        return v;
    }

    private Node targetsScreen() {
        animCanvas = new Canvas(760, 300);
        drawTargets(targetsReady ? 1 : 0, targetsReady ? (isQLign() ? "All targets detected" : "Compensation complete") : "Ready");
        Button start = new Button(targetsReady ? "Repeat" : isQLign() ? "Detect targets" : "Start compensation");
        start.setId("bb-start-targets");
        start.getStyleClass().add("bb-action");
        start.setOnAction(e -> runTargets());
        String title = isQLign() ? "Targets" : isMlTech() ? "Run-out compensation (auto-tracking)" : "Run-out compensation (rolling)";
        String sub = isQLign() ? "Q.Grip wheel clamps without rim contact — instant results after mounting the targets."
                : isMlTech() ? "The auto-tracking camera beam follows the targets; the arrow shows the rolling direction and progress."
                : "Roll the vehicle back about 30 cm and forward again — can be done by one person.";
        return page(title, sub, animCanvas, start);
    }

    private void drawTargets(double progress, String caption) {
        if (animCanvas == null) return;
        GraphicsContext g = animCanvas.getGraphicsContext2D();
        double w = animCanvas.getWidth(), h = animCanvas.getHeight();
        g.clearRect(0, 0, w, h);
        g.setFill(ArcGauge.BG);
        g.fillRoundRect(0, 0, w, h, 20, 20);
        g.setTextAlign(TextAlignment.CENTER);
        if (isQLign()) {
            String[] n = {"FL", "FR", "RL", "RR"};
            for (int i = 0; i < 4; i++) {
                double x = 100 + i * 180, y = 120;
                boolean ok = progress >= (i + 1) / 4.0 - 1e-6;
                g.setStroke(ok ? ArcGauge.OK : Color.web("#4a5560"));
                g.setLineWidth(5);
                g.strokeRoundRect(x - 55, y - 55, 110, 110, 16, 16);
                g.setFill(ok ? ArcGauge.OK.deriveColor(0, 1, 1, 0.18) : Color.TRANSPARENT);
                g.fillRoundRect(x - 55, y - 55, 110, 110, 16, 16);
                g.setFill(ok ? ArcGauge.OK : Color.web("#7d8995"));
                for (int k = 0; k < 9; k++) g.fillOval(x - 34 + (k % 3) * 28, y - 34 + (k / 3) * 28, 12, 12);
                g.setFont(Font.font("System", FontWeight.BOLD, 20));
                g.fillText(n[i] + (ok ? " ✓" : ""), x, y + 90);
            }
        } else {
            double track = 560, x0 = 100, y = 150;
            g.setStroke(Color.web("#4a5560"));
            g.setLineWidth(10);
            g.strokeLine(x0, y, x0 + track, y);
            // position: 0..0.5 back, 0.5..1 forward
            double pos = progress <= 0.5 ? 0.5 - progress : progress - 0.5;
            double cx = x0 + track / 2 - pos * track * 0.8 + (progress > 0.5 ? 0 : 0);
            if (progress > 0.5) cx = x0 + track / 2 - (1 - progress) * track * 0.8;
            g.setFill(ArcGauge.ACCENT);
            g.fillRoundRect(cx - 70, y - 40, 140, 80, 18, 18);
            g.setFill(Color.web("#0b2733"));
            g.fillOval(cx - 55, y + 22, 30, 30);
            g.fillOval(cx + 25, y + 22, 30, 30);
            boolean backwards = progress < 0.5;
            g.setFill(progress >= 1 ? ArcGauge.OK : Color.WHITE);
            double ax = cx + (backwards ? -110 : 110);
            if (progress < 1) {
                g.fillPolygon(backwards ? new double[]{ax, ax + 30, ax + 30} : new double[]{ax, ax - 30, ax - 30},
                        new double[]{y, y - 22, y + 22}, 3);
            }
            if (isMlTech()) {
                double beam = 30 + 40 * Math.abs(Math.sin(progress * Math.PI * 3));
                g.setStroke(ArcGauge.ACCENT.deriveColor(0, 1, 1, 0.6));
                g.setLineWidth(2);
                g.strokeLine(w / 2, 30, cx, y - 40);
                g.setFill(Color.web("#9aa7b4"));
                g.setFont(Font.font("System", 14));
                g.fillText("camera beam height " + String.format(Locale.US, "%.0f", 600 + beam) + " mm", w / 2, 24);
            }
            g.setFill(Color.web("#333c46"));
            g.fillRoundRect(x0, y + 75, track, 14, 7, 7);
            g.setFill(ArcGauge.OK);
            g.fillRoundRect(x0, y + 75, track * progress, 14, 7, 7);
        }
        g.setFill(Color.WHITE);
        g.setFont(Font.font("System", FontWeight.BOLD, 22));
        g.fillText(caption, w / 2, h - 18);
    }

    private void runTargets() {
        String[] stages = isQLign() ? new String[]{"Detecting FL target…", "Detecting FR target…", "Detecting RL target…", "Detecting RR target…"}
                : new String[]{"Roll the vehicle back ◀", "Roll the vehicle back ◀", "Roll the vehicle forward ▶", "Roll the vehicle forward ▶"};
        animate(isQLign() ? 1600 : 2600, (t, k) -> drawTargets(t, stages[Math.min(3, (int) (t * 4))]), () -> {
            targetsReady = true;
            drawTargets(1, isQLign() ? "All targets detected" : "Compensation complete");
            toast(isQLign() ? "All targets detected — live values available." : "Run-out compensation complete.");
            updateChrome();
            show();
        });
    }

    private Node casterScreen() {
        animCanvas = new Canvas(760, 320);
        drawCaster(casterDone ? 1 : 0);
        Button start = new Button(casterDone ? "Repeat caster sweep" : "Start caster sweep");
        start.setId("bb-start-caster");
        start.getStyleClass().add("bb-action");
        start.setOnAction(e -> runCasterSweep());
        return page("Caster sweep", "Steer to the marks shown — the arrow shows the direction, the ring the progress.", animCanvas, start);
    }

    private void drawCaster(double t) {
        if (animCanvas == null) return;
        GraphicsContext g = animCanvas.getGraphicsContext2D();
        double w = animCanvas.getWidth(), h = animCanvas.getHeight(), cx = w / 2, cy = 170, r = 110;
        g.clearRect(0, 0, w, h);
        g.setFill(ArcGauge.BG);
        g.fillRoundRect(0, 0, w, h, 20, 20);
        double ang = t < 0.33 ? -10 * (t / 0.33) : t < 0.66 ? -10 + 20 * ((t - 0.33) / 0.33) : 10 * (1 - (t - 0.66) / 0.34);
        if (t >= 1) ang = 0;
        g.setStroke(Color.web("#333c46"));
        g.setLineWidth(16);
        g.strokeOval(cx - r, cy - r, 2 * r, 2 * r);
        g.setStroke(ArcGauge.ACCENT);
        g.strokeArc(cx - r, cy - r, 2 * r, 2 * r, 90, -360 * t, javafx.scene.shape.ArcType.OPEN);
        g.save();
        g.translate(cx, cy);
        g.rotate(ang * 3);
        g.setStroke(Color.WHITE);
        g.setLineWidth(10);
        g.strokeOval(-70, -70, 140, 140);
        g.strokeLine(-70, 0, 70, 0);
        g.strokeLine(0, 0, 0, 70);
        g.restore();
        g.setFill(Color.WHITE);
        g.setTextAlign(TextAlignment.CENTER);
        g.setFont(Font.font("System", FontWeight.BOLD, 22));
        String cap = t >= 1 ? "Caster sweep complete ✓" : t < 0.33 ? "◀  Steer left 10°" : t < 0.66 ? "Steer right 10°  ▶" : "Back to straight ahead";
        g.fillText(cap, cx, h - 14);
        g.setFont(Font.font("System", 18));
        g.fillText(String.format(Locale.US, "%.1f°", ang), cx, cy + 6);
    }

    private void runCasterSweep() {
        animate(2700, (t, k) -> drawCaster(t), () -> {
            casterDone = true;
            drawCaster(1);
            toast("Caster sweep complete — caster and SAI calculated.");
            updateChrome();
            show();
        });
    }

    private ArcGauge gauge(String cap, int w, int a) {
        WheelSensor s = core.session.sensors[w];
        ArcGauge gz = new ArcGauge(cap, () -> s.get(a), () -> s.getMin(a), () -> s.getPref(a), () -> s.getMax(a), a == WheelSensor.TOE);
        gauges.add(gz);
        return gz;
    }

    private Node measureScreen() {
        if (!core.session.hasBefore()) core.session.captureBefore();
        AlignmentSession s = core.session;
        GridPane g = new GridPane();
        g.setHgap(14);
        g.setVgap(14);
        // front row
        VBox fl = new VBox(10, lbl("Front left", "bb-wheel"), gauge("Camber", 0, 0), gauge("Caster", 0, 1), gauge("Toe", 0, 2));
        VBox fr = new VBox(10, lbl("Front right", "bb-wheel"), gauge("Camber", 1, 0), gauge("Caster", 1, 1), gauge("Toe", 1, 2));
        VBox rl = new VBox(10, lbl("Rear left", "bb-wheel"), gauge("Camber", 2, 0), gauge("Toe", 2, 2));
        VBox rr = new VBox(10, lbl("Rear right", "bb-wheel"), gauge("Camber", 3, 0), gauge("Toe", 3, 2));
        for (ArcGauge a : gauges) a.setPrefSize(210, 124);

        VBox center = new VBox(12);
        center.setAlignment(Pos.TOP_CENTER);
        center.setPrefWidth(250);
        ImageView car = new ImageView(Assets.img("car_chassis_topdown.png"));
        car.setViewport(new Rectangle2D(185, 195, 430, 205));
        car.setFitWidth(280);
        car.setPreserveRatio(true);
        car.setRotate(90);
        StackPane carBox = new StackPane(car);
        carBox.setPrefHeight(250);
        car.setFitWidth(240);
        Label axle = lbl("", "bb-axle-values");
        Label dims = lbl("", "bb-dims");
        liveUpdaters.add(() -> {
            axle.setText(String.format(Locale.US, "Total toe front  %s%nTotal toe rear   %s%nThrust angle     %s%nCross camber     %s",
                    AlignmentSession.fmt2(s.totalToe(true)), AlignmentSession.fmt2(s.totalToe(false)),
                    AlignmentSession.fmt2(s.thrustAngle()), AlignmentSession.fmt(0, s.crossCamber(true))));
            axle.setStyle("-fx-text-fill:" + (s.thrustInSpec() && s.totalToeInSpec(true) && s.totalToeInSpec(false) ? "#3ddc6a" : "#ff5252") + ";");
        });
        dims.setText(String.format(Locale.US, "Vehicle dimensions%nWheelbase %.0f / %.0f%nTrack     %.0f / %.0f%n%s",
                s.wheelbase(true), s.wheelbase(false), s.track(true), s.track(false),
                s.dimensionsOk() ? "✓ No structural deviation" : "⚠ Wheelbase diff. " + String.format(Locale.US, "%.0f mm", s.wheelbaseDifference())));
        dims.setStyle("-fx-text-fill:" + (s.dimensionsOk() ? "#3ddc6a" : "#ffb020") + ";");
        center.getChildren().addAll(carBox, card(axle), card(dims));

        g.add(fl, 0, 0);
        g.add(rl, 1, 0);
        g.add(center, 2, 0);
        g.add(fr, 3, 0);
        g.add(rr, 4, 0);
        ScrollPane sp = new ScrollPane(page(smartTest ? "SmartTest result" : "Measurement", null, g));
        sp.setFitToWidth(true);
        sp.getStyleClass().add("bb-scroll");
        return sp;
    }

    private Node adjustScreen() {
        ToggleGroup tg = new ToggleGroup();
        ToggleButton rear = new ToggleButton("Rear axle");
        ToggleButton front = new ToggleButton("Front axle");
        rear.setId("bb-axle-rear");
        front.setId("bb-axle-front");
        for (ToggleButton t : new ToggleButton[]{rear, front}) {
            t.setToggleGroup(tg);
            t.getStyleClass().add("bb-segment");
            t.setFocusTraversable(false);
        }
        (frontAxle ? front : rear).setSelected(true);
        rear.setOnAction(e -> { frontAxle = false; active = 0; show(); });
        front.setOnAction(e -> { frontAxle = true; active = 0; show(); });
        HBox seg = new HBox(0, rear, front);

        int l = frontAxle ? 0 : 2, r = frontAxle ? 1 : 3;
        int[] angles = frontAxle ? new int[]{0, 1, 2} : new int[]{0, 2};
        GridPane g = new GridPane();
        g.setHgap(18);
        g.setVgap(16);
        int row = 0;
        for (int a : angles) {
            for (int side = 0; side < 2; side++) {
                int w = side == 0 ? l : r;
                ArcGauge gz = gauge((side == 0 ? "Left " : "Right ") + WheelSensor.angleName(a).toLowerCase(), w, a);
                gz.setPrefSize(330, 200);
                final int idx = adjustGauges.size();
                adjustGauges.add(gz);
                adjustTargets.add(new int[]{w, a});
                gz.setOnMouseClicked(e -> { active = idx; updateChrome(); });
                g.add(gz, side == 0 ? 0 : 2, row);
            }
            Label mid = lbl(WheelSensor.angleName(a), "bb-mid");
            mid.setMinWidth(120);
            mid.setAlignment(Pos.CENTER);
            g.add(mid, 1, row);
            row++;
        }
        AlignmentSession s = core.session;
        Label total = lbl("", "bb-axle-values");
        liveUpdaters.add(() -> {
            boolean ok = s.totalToeInSpec(frontAxle) && (frontAxle || s.thrustInSpec());
            total.setText("Total toe " + AlignmentSession.fmt2(s.totalToe(frontAxle))
                    + (frontAxle ? "    Cross caster " + AlignmentSession.fmt(1, s.crossCaster()) : "    Thrust angle " + AlignmentSession.fmt2(s.thrustAngle())));
            total.setStyle("-fx-text-fill:" + (ok ? "#3ddc6a" : "#ff5252") + ";");
        });
        Button helpBtn = new Button("OEM adjustment help");
        helpBtn.setId("bb-oem-help");
        helpBtn.getStyleClass().add("bb-ghost");
        helpBtn.setOnAction(e -> oemHelp());
        HBox topRow = new HBox(20, seg, total, new Region() {{ HBox.setHgrow(this, Priority.ALWAYS); }}, helpBtn);
        topRow.setAlignment(Pos.CENTER_LEFT);
        if (active >= adjustGauges.size()) active = 0;
        ScrollPane sp = new ScrollPane(page("Adjustment", null, topRow, g));
        sp.setFitToWidth(true);
        sp.getStyleClass().add("bb-scroll");
        return sp;
    }

    private int[] activeTarget() {
        if (step != Step.ADJUST || adjustTargets.isEmpty()) return null;
        return adjustTargets.get(Math.min(active, adjustTargets.size() - 1));
    }

    private void oemHelp() {
        int[] t = activeTarget();
        String what = t == null ? "" : core.session.sensors[t[0]].getPositionLabel() + " " + WheelSensor.angleName(t[1]);
        String text = t == null ? "" : switch (t[1]) {
            case WheelSensor.CAMBER -> "Adjust with the eccentric bolt / strut top mount until the needle is in the green band.";
            case WheelSensor.CASTER -> "Adjust the lower arm / strut rod; re-check camber afterwards.";
            default -> "Turn the tie rod (front) or toe eccentric (rear) until the needle is in the green band. Steering wheel centred and locked.";
        };
        Alert a = new Alert(Alert.AlertType.INFORMATION, text);
        a.setTitle("OEM adjustment help");
        a.setHeaderText(what + " — " + core.session.spec().make() + " " + core.session.spec().model());
        owned(a);
        a.show();
    }

    private Node reportScreen() {
        ToggleGroup tg = new ToggleGroup();
        HBox themes = new HBox(0);
        for (String t : new String[]{"Standard protocol", "Customer printout", "Accident report"}) {
            ToggleButton b = new ToggleButton(t);
            b.setId("bb-theme-" + t.split(" ")[0].toLowerCase());
            b.setToggleGroup(tg);
            b.getStyleClass().add("bb-segment");
            b.setSelected(t.equals(reportTheme));
            b.setFocusTraversable(false);
            b.setOnAction(e -> { reportTheme = t; show(); });
            themes.getChildren().add(b);
        }
        Node preview = themeNode();
        ScrollPane sp = new ScrollPane(preview);
        sp.setFitToWidth(true);
        sp.getStyleClass().add("bb-report-scroll");
        VBox.setVgrow(sp, Priority.ALWAYS);
        Button print = new Button("Print");
        print.setId("bb-print");
        print.getStyleClass().add("bb-ghost");
        print.setOnAction(e -> core.print(preview, stage));
        Button save = new Button("Save HTML");
        save.setId("bb-save");
        save.getStyleClass().add("bb-ghost");
        save.setOnAction(e -> saveTheme(true));
        HBox actions = new HBox(12, themes, new Region() {{ HBox.setHgrow(this, Priority.ALWAYS); }}, print, save);
        actions.setAlignment(Pos.CENTER_LEFT);
        VBox v = page(finished ? "Report — job finished" : "Report",
                "Theme-based printouts: standard protocol, customer printout with symptoms, accident report with vehicle dimensions.", actions, sp);
        return v;
    }

    private Node themeNode() {
        AlignmentSession s = core.session;
        return switch (reportTheme) {
            case "Customer printout" -> ReportFactory.buildNode(s, ReportFactory.Type.SYMPTOM, core.prefs, model());
            case "Accident report" -> {
                VBox page = ReportFactory.buildNode(s, ReportFactory.Type.ANALYSIS, core.prefs, model());
                GridPane d = new GridPane();
                d.setHgap(30);
                d.setVgap(6);
                d.setPadding(new Insets(10));
                d.addRow(0, lbl("Wheelbase left", "report-key"), lbl(String.format(Locale.US, "%.0f mm", s.wheelbase(true)), "report-val"));
                d.addRow(1, lbl("Wheelbase right", "report-key"), lbl(String.format(Locale.US, "%.0f mm", s.wheelbase(false)), "report-val"));
                d.addRow(2, lbl("Wheelbase difference", "report-key"), lbl(String.format(Locale.US, "%.0f mm (limit ±5 mm)", s.wheelbaseDifference()), "report-val"));
                d.addRow(3, lbl("Track width front / rear", "report-key"), lbl(String.format(Locale.US, "%.0f / %.0f mm", s.track(true), s.track(false)), "report-val"));
                d.addRow(4, lbl("Setback front / rear", "report-key"), lbl(AlignmentSession.fmt2(s.setback(true)) + " / " + AlignmentSession.fmt2(s.setback(false)), "report-val"));
                Label verdict = lbl(s.dimensionsOk() ? "✔ No structural deviation detected" : "⚠ Structural deviation — check the vehicle for accident damage",
                        s.dimensionsOk() ? "report-result-ok" : "report-result-bad");
                verdict.setMaxWidth(Double.MAX_VALUE);
                page.getChildren().add(3, new VBox(8, lbl("Vehicle dimensions", "report-subtitle"), d, verdict));
                ((Label) page.getChildren().get(1)).setText("Accident Report");
                yield page;
            }
            default -> ReportFactory.buildNode(s, ReportFactory.Type.ANALYSIS, core.prefs, model());
        };
    }

    private void saveTheme(boolean open) {
        ReportFactory.Type type = reportTheme.equals("Customer printout") ? ReportFactory.Type.SYMPTOM : ReportFactory.Type.ANALYSIS;
        Path p = core.saveReport(type, model(), "beissbarth_" + reportTheme.split(" ")[0].toLowerCase());
        if (p != null && reportTheme.equals("Accident report")) {
            try {
                AlignmentSession s = core.session;
                String html = Files.readString(p).replace("</table><div class=\"res\"", String.format(Locale.US,
                        "</table><h2>Vehicle dimensions</h2><table><tr><td>Wheelbase left / right</td><td>%.0f / %.0f mm</td></tr>"
                                + "<tr><td>Wheelbase difference</td><td>%.0f mm</td></tr><tr><td>Track front / rear</td><td>%.0f / %.0f mm</td></tr></table>"
                                + "<p><b>%s</b></p><div class=\"res\"", s.wheelbase(true), s.wheelbase(false), s.wheelbaseDifference(),
                        s.track(true), s.track(false), s.dimensionsOk() ? "No structural deviation detected" : "Structural deviation - check for accident damage"));
                Files.writeString(p, html);
            } catch (Exception ignored) { }
        }
        if (open && p != null) {
            toast("Saved " + p);
            if (hostServices != null) hostServices.showDocument(p.toUri().toString());
        }
    }

    // =====================================================================================
    // Live refresh, keys
    // =====================================================================================

    private void refresh(long now) {
        boolean show = core.session.isLoaded() && targetsReady;
        for (ArcGauge g : gauges) {
            g.setShowValues(show);
            g.setSelected(false);
        }
        if (step == Step.ADJUST && !adjustGauges.isEmpty()) adjustGauges.get(Math.min(active, adjustGauges.size() - 1)).setSelected(true);
        for (ArcGauge g : gauges) g.draw(now);
        liveUpdaters.forEach(Runnable::run);
        netmanLabel.setText((core.isOnline() ? "● NETMAN " : "○ NETMAN offline ") + core.netmanAddress());
        netmanLabel.setStyle(core.isOnline() ? "-fx-text-fill:#3ddc6a;" : "-fx-text-fill:#ff5252;");
    }

    public boolean handleKey(KeyEvent e) {
        KeyCode c = e.getCode();
        if (c == KeyCode.F3 || c == KeyCode.PAGE_DOWN) { next(); return true; }
        if (c == KeyCode.F2 || c == KeyCode.PAGE_UP) { back(); return true; }
        if (c == KeyCode.F1) { showHelp(); return true; }
        if (step != Step.ADJUST || adjustTargets.isEmpty() || busy) return false;
        double d;
        switch (c) {
            case UP -> d = core.prefs.coarseStep;
            case DOWN -> d = -core.prefs.coarseStep;
            case RIGHT -> d = core.prefs.fineStep;
            case LEFT -> d = -core.prefs.fineStep;
            case TAB -> { active = (active + 1) % adjustTargets.size(); updateChrome(); return true; }
            default -> { return false; }
        }
        int[] t = activeTarget();
        core.session.sensors[t[0]].adjust(t[1], d);
        updateChrome();
        return true;
    }

    // =====================================================================================
    // Stream-to-X
    // =====================================================================================

    private void toggleStream() {
        if (streamServer != null) {
            stopStream();
            streamBtn.setSelected(false);
            toast("Stream-to-X stopped.");
            return;
        }
        try {
            streamServer = HttpServer.create(new InetSocketAddress(streamPort), 0);
            streamServer.createContext("/", ex -> {
                byte[] b = streamHtml().getBytes(StandardCharsets.UTF_8);
                ex.getResponseHeaders().add("Content-Type", "text/html; charset=utf-8");
                ex.sendResponseHeaders(200, b.length);
                try (OutputStream os = ex.getResponseBody()) { os.write(b); }
            });
            streamServer.start();
            streamBtn.setSelected(true);
            String ip;
            try { ip = InetAddress.getLocalHost().getHostAddress(); } catch (Exception ex) { ip = "localhost"; }
            String url = "http://" + ip + ":" + streamPort + "/";
            Alert a = new Alert(Alert.AlertType.INFORMATION, "Open this address on any TV, PC, laptop or smartphone in the workshop network:\n\n" + url
                    + "\n\n(also http://localhost:" + streamPort + "/ on this computer)");
            a.setTitle("Stream-to-X");
            a.setHeaderText("Live values are streamed");
            owned(a);
            a.show();
            if (hostServices != null) hostServices.showDocument("http://localhost:" + streamPort + "/");
        } catch (Exception ex) {
            streamServer = null;
            streamBtn.setSelected(false);
            toast("Stream-to-X could not start: " + ex.getMessage());
        }
    }

    private void stopStream() {
        if (streamServer != null) {
            streamServer.stop(0);
            streamServer = null;
        }
    }

    boolean isStreaming() { return streamServer != null; }

    private String streamHtml() {
        AlignmentSession s = core.session;
        StringBuilder h = new StringBuilder("<!DOCTYPE html><html><head><meta charset='utf-8'><meta http-equiv='refresh' content='1'>"
                + "<meta name='viewport' content='width=device-width,initial-scale=1'><title>" + model() + " — Stream-to-X</title>"
                + "<style>body{background:#14181d;color:#eef2f5;font-family:Helvetica,Arial,sans-serif;margin:20px}"
                + "h1{font-size:22px;color:#00a6e0}.g{display:grid;grid-template-columns:repeat(2,minmax(160px,1fr));gap:12px}"
                + ".c{background:#1e242b;border-radius:14px;padding:12px 16px;border:2px solid #333c46}.c b{display:block;color:#9aa7b4;font-size:13px}"
                + ".v{font-size:34px;font-weight:bold}.ok{color:#3ddc6a}.bad{color:#ff5252}</style></head><body>");
        h.append("<h1>").append(model()).append(" — ").append(s.isLoaded() ? esc(s.spec().displayName()) + " • " + esc(s.order().plate()) : "no vehicle")
                .append("</h1>");
        if (s.isLoaded() && targetsReady) {
            h.append("<div class='g'>");
            for (int w = 0; w < 4; w++) {
                WheelSensor ws = s.sensors[w];
                for (int a = 0; a < 3; a++) {
                    if (!ws.hasAngle(a)) continue;
                    h.append("<div class='c'><b>").append(ws.getPositionLabel()).append(" ").append(WheelSensor.angleName(a))
                            .append("</b><span class='v ").append(ws.isInSpec(a) ? "ok" : "bad").append("'>")
                            .append(AlignmentSession.fmt(a, ws.get(a))).append("</span></div>");
                }
            }
            h.append("<div class='c'><b>Thrust angle</b><span class='v ").append(s.thrustInSpec() ? "ok" : "bad").append("'>")
                    .append(AlignmentSession.fmt2(s.thrustAngle())).append("</span></div></div>");
        } else {
            h.append("<p>Waiting for measurement…</p>");
        }
        h.append("<p style='color:#7d8995'>").append(LocalDateTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss"))).append("</p></body></html>");
        return h.toString();
    }

    private static String esc(String s) { return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;"); }

    // =====================================================================================
    // Dialogs & helpers
    // =====================================================================================

    public void showSettings() {
        Stage d = new Stage();
        d.setTitle("Settings");
        if (stage != null) { d.initOwner(stage); d.initModality(Modality.WINDOW_MODAL); }
        AlignerPrefs p = core.prefs;
        ComboBox<String> model = new ComboBox<>(FXCollections.observableArrayList(MODELS));
        model.setId("bb-settings-model");
        model.getSelectionModel().select(p.model);
        TextField host = new TextField(p.host), port = new TextField(String.valueOf(p.port)), dloc = new TextField(p.dLoc),
                poll = new TextField(String.valueOf(p.pollSeconds)), coarse = new TextField(String.valueOf(p.coarseStep)),
                fine = new TextField(String.valueOf(p.fineStep)), shop = new TextField(p.shopName), tech = new TextField(p.technician),
                stream = new TextField(String.valueOf(streamPort));
        GridPane g = new GridPane();
        g.setHgap(14);
        g.setVgap(10);
        String[] labels = {"Equipment", "NETMAN host", "NETMAN port", "Station DLOC", "Poll interval (s)", "Coarse step",
                "Fine step", "Workshop", "Technician", "Stream-to-X port"};
        Node[] fields = {model, host, port, dloc, poll, coarse, fine, shop, tech, stream};
        for (int i = 0; i < labels.length; i++) g.addRow(i, lbl(labels[i], "bb-spec-name"), fields[i]);
        Button ok = new Button("Save");
        ok.setId("bb-settings-save");
        ok.getStyleClass().add("bb-action");
        ok.setDefaultButton(true);
        Button cancel = new Button("Cancel");
        cancel.setId("bb-settings-cancel");
        cancel.getStyleClass().add("bb-ghost");
        cancel.setOnAction(e -> d.close());
        ok.setOnAction(e -> {
            try {
                boolean modelChanged = !model.getValue().equals(p.model);
                p.model = model.getValue();
                p.host = host.getText().trim();
                p.port = Integer.parseInt(port.getText().trim());
                p.dLoc = dloc.getText().trim();
                p.pollSeconds = Math.max(1, Integer.parseInt(poll.getText().trim()));
                p.coarseStep = Double.parseDouble(coarse.getText().trim().replace(',', '.'));
                p.fineStep = Double.parseDouble(fine.getText().trim().replace(',', '.'));
                p.shopName = shop.getText().trim();
                p.technician = tech.getText().trim();
                streamPort = Integer.parseInt(stream.getText().trim());
                p.save();
                core.reconnect();
                if (modelChanged) targetsReady = casterDone = false;
                if (stage != null) stage.setTitle(model() + " — Wheel alignment | " + p.dLoc);
                d.close();
                toast("Settings saved.");
                show();
            } catch (NumberFormatException ex) {
                toast("Please enter valid numbers.");
            }
        });
        HBox buttons = new HBox(10, cancel, ok);
        buttons.setAlignment(Pos.CENTER_RIGHT);
        VBox box = new VBox(16, g, buttons);
        box.setPadding(new Insets(20));
        box.getStyleClass().add("bb-dialog");
        Scene sc = new Scene(box);
        if (root.getScene() != null) sc.getStylesheets().addAll(root.getScene().getStylesheets());
        d.setScene(sc);
        d.show();
    }

    public void showHelp() {
        Alert a = new Alert(Alert.AlertType.INFORMATION);
        a.setTitle("Help");
        a.setHeaderText(model() + " — workflow");
        a.setContentText("""
                Job → Vehicle → Targets / Compensation → Caster sweep → Measurement → Adjustment → Report
                SmartTest: Job → Vehicle → Targets → Result → Printout (quick check, no adjustment).

                Q.Lign 360: instant results after mounting the targets (no run-out compensation).
                Easy 3D: rolling run-out compensation.  ML Tech+: auto-tracking camera beam.

                Keys: F3 / Page Down = Next, F2 / Page Up = Back, F1 = Help.
                Adjustment: ↑↓ coarse, ←→ fine, Tab next gauge, tap a gauge to select.
                Stream-to-X shows the live values in any browser in the workshop network.
                Finish & send stores the result in the DMS (NETMAN StoreResult).""");
        a.getDialogPane().setPrefWidth(640);
        owned(a);
        a.show();
    }

    private interface Frame { void at(double t, int k); }

    private void animate(long ms, Frame f, Runnable done) {
        busy = true;
        updateChrome();
        Timeline tl = new Timeline();
        int frames = (int) (ms / 40);
        for (int i = 0; i <= frames; i++) {
            final int k = i;
            tl.getKeyFrames().add(new KeyFrame(Duration.millis(40L * i), e -> f.at((double) k / frames, k)));
        }
        tl.setOnFinished(e -> {
            busy = false;
            done.run();
        });
        tl.play();
    }

    public void toast(String msg) {
        toast.setText(msg);
        toast.setVisible(true);
        toast.toFront();
        if (toastAnim != null) toastAnim.stop();
        toast.setOpacity(0);
        FadeTransition in = new FadeTransition(Duration.millis(150), toast);
        in.setToValue(1);
        FadeTransition out = new FadeTransition(Duration.millis(350), toast);
        out.setToValue(0);
        toastAnim = new SequentialTransition(in, new PauseTransition(Duration.millis(2600)), out);
        toastAnim.setOnFinished(e -> toast.setVisible(false));
        toastAnim.play();
    }

    private void owned(javafx.scene.control.Dialog<?> dlg) {
        if (stage != null) dlg.initOwner(stage);
        if (root.getScene() != null) dlg.getDialogPane().getStylesheets().addAll(root.getScene().getStylesheets());
    }
}
