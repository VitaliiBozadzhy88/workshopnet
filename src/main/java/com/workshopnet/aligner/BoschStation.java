package com.workshopnet.aligner;

import javafx.animation.AnimationTimer;
import javafx.animation.FadeTransition;
import javafx.animation.KeyFrame;
import javafx.animation.PauseTransition;
import javafx.animation.SequentialTransition;
import javafx.animation.Timeline;
import javafx.application.HostServices;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.geometry.HPos;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.geometry.Rectangle2D;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.image.ImageView;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.Circle;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.util.Duration;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Bosch FWA 4430 (CCD) / FWA 4630 (3D) wheel alignment station.
 *
 * Follows the FWA program description: programs Preparation, Standard, Quick and Random measurement
 * and Maintenance; function keys F1 Reset measurement, F2 Back, F3 Forwards, F4 Exit, F5 Online help,
 * F6 Print, F7 Measurement raised, F8 Specified values, F9 General view, F10 Additional measurement quantities.
 */
public class BoschStation {

    public static final String[] MODELS = {"Bosch FWA 4630", "Bosch FWA 4430"};

    enum Program {
        PREPARATION("Preparation"), STANDARD("Standard measurement"), QUICK("Quick measurement"),
        RANDOM("Random measurement"), MAINTENANCE("Maintenance");
        final String label;
        Program(String l) { label = l; }
    }

    enum Step {
        VEHICLE("Customer & vehicle"), INSPECTION("Inspection list"), RUNOUT("Run-out compensation"),
        CASTER("Caster swing"), INITIAL("Initial measurement"), DIAGNOSIS("Diagnosis"), REAR("Rear axle"),
        FRONT("Front axle"), SETTING("Setting"), FINAL("Final measurement"), GENERAL("General view"),
        RECORD("Measurement record"), VERSION("Version record / unit status"), SENSORS("Sensor configuration"),
        SETTINGS("System settings");
        final String label;
        Step(String l) { label = l; }
    }

    private static final Map<Program, List<Step>> STEPS = new EnumMap<>(Program.class);
    static {
        STEPS.put(Program.PREPARATION, List.of(Step.VEHICLE, Step.INSPECTION));
        STEPS.put(Program.STANDARD, List.of(Step.RUNOUT, Step.CASTER, Step.INITIAL, Step.REAR, Step.FRONT, Step.FINAL, Step.RECORD));
        STEPS.put(Program.QUICK, List.of(Step.RUNOUT, Step.DIAGNOSIS, Step.SETTING, Step.RECORD));
        STEPS.put(Program.RANDOM, List.of(Step.GENERAL, Step.REAR, Step.FRONT, Step.RECORD));
        STEPS.put(Program.MAINTENANCE, List.of(Step.VERSION, Step.SENSORS, Step.SETTINGS));
    }

    private final StationCore core;
    private final BorderPane root = new BorderPane();
    private final StackPane content = new StackPane();
    private final StackPane overlay = new StackPane();
    private final Label toast = new Label();
    private SequentialTransition toastAnim;

    private Program program = Program.PREPARATION;
    private Program measureProgram = Program.STANDARD;
    private int stepIndex;
    private boolean raised, runoutDone, casterDone, recordDone, busy;
    private final boolean[] wheelCompensated = new boolean[4];
    private int activeBlock;

    // header / bars
    private final Label modelLabel = new Label();
    private final Label vehicleInfo = new Label();
    private final Label raisedBadge = new Label("RAISED");
    private final Circle[] sensorLeds = new Circle[4];
    private final Label netman = new Label();
    private final HBox programTabs = new HBox();
    private final HBox stepBar = new HBox(6);
    private final Map<Integer, Button> fkeys = new java.util.HashMap<>();
    private final Label statusLine = new Label();

    // live screen state
    private final List<BoschValueBlock> live = new ArrayList<>();
    private final List<int[]> adjustTargets = new ArrayList<>();
    private final List<BoschValueBlock> adjustBlocks = new ArrayList<>();
    private TableView<AlignOrder> orderTable;
    private ListView<VehicleSpec> specList;

    private Stage stage;
    private HostServices hostServices;
    private AnimationTimer timer;

    public BoschStation(String host, int port, String dLoc, String model) {
        AlignerPrefs prefs = new AlignerPrefs("com/workshopnet/aligner/bosch", host, port, dLoc, MODELS[0]);
        if (model != null && !model.isBlank()) prefs.model = model;
        if (!List.of(MODELS).contains(prefs.model)) prefs.model = MODELS[0];
        core = new StationCore(prefs);
        core.setNotifier(this::toast);
        core.setOnOrdersChanged(() -> { if (orderTable != null) orderTable.refresh(); selectFirstOpen(); });
        build();
        show();
        timer = new AnimationTimer() {
            long last;
            @Override public void handle(long now) {
                if (now - last < 50_000_000L) return;
                last = now;
                refreshLive();
            }
        };
        timer.start();
    }

    public BorderPane getRoot() { return root; }
    public StationCore core() { return core; }
    public void attach(Stage s, HostServices hs) { stage = s; hostServices = hs; }
    public String model() { return core.prefs.model; }
    boolean is3D() { return model().contains("4630"); }
    public void startPolling() { core.startPolling(); }
    public void shutdown() { timer.stop(); core.shutdown(); }
    public String lastToast() { return toast.getText(); }
    public Program program() { return program; }
    public Step step() { return STEPS.get(program).get(stepIndex); }
    public boolean isBusy() { return busy; }

    // =====================================================================================
    // Layout
    // =====================================================================================

    private void build() {
        root.getStyleClass().add("bosch-root");

        // header
        Label brand = new Label("BOSCH");
        brand.getStyleClass().add("bosch-brand");
        modelLabel.getStyleClass().add("bosch-model");
        VBox titleBox = new VBox(0, brand, modelLabel);
        vehicleInfo.getStyleClass().add("bosch-vehicle");
        raisedBadge.getStyleClass().add("bosch-raised");
        raisedBadge.setVisible(false);
        HBox leds = new HBox(6);
        leds.setAlignment(Pos.CENTER);
        String[] names = {"FL", "FR", "RL", "RR"};
        for (int i = 0; i < 4; i++) {
            sensorLeds[i] = new Circle(6, Color.web("#b9c1ca"));
            Label l = new Label(names[i], sensorLeds[i]);
            l.getStyleClass().add("bosch-led");
            leds.getChildren().add(l);
        }
        netman.getStyleClass().add("bosch-netman");
        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);
        HBox header = new HBox(24, titleBox, vehicleInfo, sp, raisedBadge, leds, netman);
        header.setAlignment(Pos.CENTER_LEFT);
        header.getStyleClass().add("bosch-header");

        programTabs.getStyleClass().add("bosch-program-tabs");
        for (Program p : Program.values()) {
            Button b = new Button(p.label);
            b.setId("bosch-program-" + p.name().toLowerCase());
            b.getStyleClass().add("bosch-program-tab");
            b.setFocusTraversable(false);
            b.setOnAction(e -> selectProgram(p));
            programTabs.getChildren().add(b);
        }
        stepBar.getStyleClass().add("bosch-step-bar");
        root.setTop(new VBox(header, programTabs, stepBar));

        content.getStyleClass().add("bosch-content");
        toast.getStyleClass().add("bosch-toast");
        toast.setVisible(false);
        toast.setMouseTransparent(true);
        StackPane.setAlignment(toast, Pos.BOTTOM_CENTER);
        StackPane.setMargin(toast, new Insets(0, 0, 18, 0));
        overlay.setPickOnBounds(false);
        overlay.getChildren().add(toast);
        root.setCenter(new StackPane(content, overlay));

        // function keys
        HBox fbar = new HBox(4);
        fbar.getStyleClass().add("bosch-fkey-bar");
        String[][] defs = {
                {"1", "↺", "Reset\nmeasurement"}, {"2", "◀", "Back"}, {"3", "▶", "Forwards"},
                {"4", "⏏", "Exit"}, {"5", "?", "Online\nhelp"}, {"6", "⎙", "Print"},
                {"7", "⇧", "Measurement\nraised"}, {"8", "☰", "Specified\nvalues"},
                {"9", "▦", "General\nview"}, {"10", "+", "Additional\nquantities"}};
        for (String[] d : defs) {
            int n = Integer.parseInt(d[0]);
            Label key = new Label("F" + d[0]);
            key.getStyleClass().add("bosch-fkey-num");
            Label icon = new Label(d[1]);
            icon.getStyleClass().add("bosch-fkey-icon");
            Label text = new Label(d[2]);
            text.getStyleClass().add("bosch-fkey-text");
            text.setMinHeight(Region.USE_PREF_SIZE);
            text.setMinWidth(Region.USE_PREF_SIZE);
            VBox g = new VBox(0, key, icon, text);
            g.setAlignment(Pos.CENTER);
            Button b = new Button();
            b.setId("bosch-f" + n);
            b.setPrefWidth(100);
            b.setMinWidth(70);
            b.setGraphic(g);
            b.getStyleClass().add("bosch-fkey");
            b.setMaxWidth(Double.MAX_VALUE);
            b.setMaxHeight(Double.MAX_VALUE);
            b.setFocusTraversable(false);
            HBox.setHgrow(b, Priority.ALWAYS);
            b.setOnAction(e -> functionKey(n));
            fkeys.put(n, b);
            fbar.getChildren().add(b);
        }
        statusLine.getStyleClass().add("bosch-status");
        statusLine.setMaxWidth(Double.MAX_VALUE);
        root.setBottom(new VBox(fbar, statusLine));
    }

    private void show() {
        live.clear();
        adjustTargets.clear();
        adjustBlocks.clear();
        activeBlock = 0;
        Step st = step();
        Node n = switch (st) {
            case VEHICLE -> vehicleScreen();
            case INSPECTION -> inspectionScreen();
            case RUNOUT -> runoutScreen();
            case CASTER -> casterScreen();
            case INITIAL -> {
                if (!core.session.hasBefore()) core.session.captureBefore();
                yield generalScreen("Initial measurement — actual values before setting", false);
            }
            case DIAGNOSIS -> {
                if (!core.session.hasBefore()) core.session.captureBefore();
                yield generalScreen("Diagnosis — quick check of all angles", false);
            }
            case GENERAL -> {
                if (!core.session.hasBefore()) core.session.captureBefore();
                yield generalScreen("General view — live values", true);
            }
            case REAR -> axleScreen(false, "Rear axle — setting");
            case FRONT -> axleScreen(true, "Front axle — setting");
            case SETTING -> settingScreen();
            case FINAL -> finalScreen();
            case RECORD -> recordScreen();
            case VERSION -> versionScreen();
            case SENSORS -> sensorScreen();
            case SETTINGS -> settingsScreen();
        };
        content.getChildren().setAll(n);
        updateChrome();
        refreshLive();
    }

    private void updateChrome() {
        modelLabel.setText(model().replace("Bosch ", "") + "  •  Wheel alignment" + (is3D() ? " 3D" : " CCD"));
        AlignmentSession s = core.session;
        vehicleInfo.setText(s.isLoaded()
                ? "#" + s.order().orderNo() + "   " + s.spec().make() + " " + s.spec().model() + " " + s.spec().years() + "   " + s.order().plate()
                : "No vehicle selected");
        raisedBadge.setVisible(raised);
        for (int i = 0; i < programTabs.getChildren().size(); i++) {
            Node b = programTabs.getChildren().get(i);
            b.getStyleClass().remove("bosch-program-tab-active");
            if (Program.values()[i] == program) b.getStyleClass().add("bosch-program-tab-active");
        }
        stepBar.getChildren().clear();
        List<Step> steps = STEPS.get(program);
        for (int i = 0; i < steps.size(); i++) {
            final int idx = i;
            Label l = new Label((i < stepIndex ? "✔ " : (i + 1) + "  ") + steps.get(i).label);
            l.getStyleClass().add("bosch-step");
            if (i == stepIndex) l.getStyleClass().add("bosch-step-active");
            else if (i < stepIndex) l.getStyleClass().add("bosch-step-done");
            l.setOnMouseClicked(e -> jumpStep(idx));
            stepBar.getChildren().add(l);
            if (i < steps.size() - 1) {
                Label arrow = new Label("›");
                arrow.getStyleClass().add("bosch-step-arrow");
                stepBar.getChildren().add(arrow);
            }
        }
        boolean measured = s.isMeasured();
        fkeys.get(1).setDisable(!s.isLoaded() || program == Program.PREPARATION || program == Program.MAINTENANCE);
        fkeys.get(2).setDisable(program == Program.PREPARATION && stepIndex == 0);
        fkeys.get(3).setDisable(busy);
        fkeys.get(6).setDisable(!measured);
        fkeys.get(8).setDisable(!s.isLoaded());
        fkeys.get(9).setDisable(!measured);
        fkeys.get(10).setDisable(!measured);
        fkeys.get(7).getStyleClass().remove("bosch-fkey-on");
        if (raised) fkeys.get(7).getStyleClass().add("bosch-fkey-on");
        statusLine.setText(hint());
    }

    private String hint() {
        if (busy) return "Measuring — please wait…";
        return switch (step()) {
            case VEHICLE -> core.orders.isEmpty() ? "Waiting for orders from the DMS. F3 = start with the selected vehicle data."
                    : "Select the work order and check the vehicle data. F3 = continue.";
            case INSPECTION -> "Check the vehicle before measuring. F3 = continue to " + measureProgram.label + ".";
            case RUNOUT -> runoutDone ? "Run-out compensation complete. Fit the brake clamp. F3 = continue."
                    : is3D() ? "Roll the vehicle back and forward. F3 = start compensation."
                    : "Raise the vehicle (F7), then compensate each wheel.";
            case CASTER -> casterDone ? "Caster swing complete. F3 = continue." : "Fit the brake clamp. F3 = start caster swing.";
            case INITIAL, DIAGNOSIS -> "Actual values. F3 = continue to setting.";
            case REAR, FRONT, SETTING -> adjustTargets.isEmpty() ? "F3 = continue."
                    : "Setting " + targetName(adjustTargets.get(activeBlock)) + ":  ↑↓ coarse  ←→ fine  Tab next value  —  double-click wrench for setting help. F3 = continue.";
            case GENERAL -> "Live values of all angles. F3 = continue.";
            case FINAL -> "Final measurement after setting. F3 = measurement record.";
            case RECORD -> "Measurement record sent to the DMS. F6 = print. F3 = new vehicle.";
            case VERSION, SENSORS, SETTINGS -> "Maintenance. F2 / F3 to move between pages, F4 = exit.";
        };
    }

    private String targetName(int[] t) {
        return core.session.sensors[t[0]].getPositionLabel() + " " + WheelSensor.angleName(t[1]).toLowerCase();
    }

    // =====================================================================================
    // Navigation
    // =====================================================================================

    public void functionKey(int n) {
        Button b = fkeys.get(n);
        if (b != null && b.isDisabled()) return;
        if (busy && n != 5) return;
        switch (n) {
            case 1 -> resetMeasurement();
            case 2 -> back();
            case 3 -> forward();
            case 4 -> exitProgram();
            case 5 -> onlineHelp();
            case 6 -> showReport(ReportFactory.Type.ANALYSIS);
            case 7 -> toggleRaised();
            case 8 -> specifiedValues();
            case 9 -> generalViewDialog();
            case 10 -> additionalQuantities();
            default -> { }
        }
    }

    private void forward() {
        Step st = step();
        switch (st) {
            case VEHICLE -> {
                if (!startSelectedVehicle()) return;
            }
            case RUNOUT -> {
                if (!runoutDone) { if (is3D()) startRolling(); else toast("Compensate all four wheels first."); return; }
            }
            case CASTER -> {
                if (!casterDone) { startCasterSwing(); return; }
            }
            case FINAL -> core.session.captureAfter();
            case RECORD -> { newVehicle(); return; }
            default -> { }
        }
        List<Step> steps = STEPS.get(program);
        if (stepIndex < steps.size() - 1) {
            stepIndex++;
        } else if (program == Program.PREPARATION) {
            program = measureProgram;
            stepIndex = 0;
        } else if (program == Program.MAINTENANCE) {
            program = Program.PREPARATION;
            stepIndex = 0;
        }
        show();
    }

    private void back() {
        if (stepIndex > 0) stepIndex--;
        else if (program != Program.PREPARATION) {
            program = Program.PREPARATION;
            stepIndex = STEPS.get(Program.PREPARATION).size() - 1;
        }
        show();
    }

    private void jumpStep(int idx) {
        if (busy || idx == stepIndex) return;
        if (program != Program.PREPARATION && program != Program.MAINTENANCE && idx > stepIndex) {
            List<Step> steps = STEPS.get(program);
            for (int i = stepIndex; i < idx; i++) {
                Step s = steps.get(i);
                if ((s == Step.RUNOUT && !runoutDone) || (s == Step.CASTER && !casterDone)) {
                    toast("Complete \"" + s.label + "\" first.");
                    return;
                }
            }
        }
        if (program == Program.PREPARATION && idx > 0 && !core.session.isLoaded()) {
            toast("Select a vehicle first (F3).");
            return;
        }
        stepIndex = idx;
        show();
    }

    public void selectProgram(Program p) {
        if (busy) return;
        if (p != Program.PREPARATION && p != Program.MAINTENANCE && !core.session.isLoaded()) {
            toast("Select a work order / vehicle in Preparation first.");
            return;
        }
        if (p == Program.STANDARD || p == Program.QUICK || p == Program.RANDOM) measureProgram = p;
        program = p;
        stepIndex = 0;
        if ((p == Program.RANDOM) && !runoutDone) {
            runoutDone = true; // random measurement works on live values without guided compensation
        }
        show();
    }

    private void exitProgram() {
        if (program == Program.PREPARATION && stepIndex == 0) { toast("Already at the start screen."); return; }
        program = Program.PREPARATION;
        stepIndex = 0;
        show();
    }

    private void resetMeasurement() {
        Alert a = new Alert(Alert.AlertType.CONFIRMATION, "Repeat the measurement for this vehicle from run-out compensation?",
                ButtonType.YES, ButtonType.NO);
        a.setHeaderText("Reset measurement");
        owned(a);
        a.setOnHidden(e -> {
            if (a.getResult() != ButtonType.YES) return;
            runoutDone = casterDone = recordDone = false;
            java.util.Arrays.fill(wheelCompensated, false);
            if (program == Program.PREPARATION || program == Program.MAINTENANCE) program = measureProgram;
            stepIndex = 0;
            show();
            toast("Measurement reset.");
        });
        a.show();
    }

    private void toggleRaised() {
        raised = !raised;
        toast(raised ? "Measurement raised: vehicle lifted (values corrected for raised position)." : "Vehicle lowered to wheel contact.");
        if (step() == Step.RUNOUT) show(); else updateChrome();
    }

    private boolean startSelectedVehicle() {
        AlignOrder o = orderTable != null ? orderTable.getSelectionModel().getSelectedItem() : null;
        VehicleSpec sp = specList != null ? specList.getSelectionModel().getSelectedItem() : null;
        if (o == null) {
            if (sp == null) { toast("Select a work order or a vehicle from the database."); return false; }
            o = core.newDemoOrder(sp);
        }
        if (o.status() == AlignOrder.Status.COMPLETE) { toast("Order #" + o.orderNo() + " is already complete."); return false; }
        if (core.session.isLoaded() && core.session.order() == o) return true;
        if (!core.start(o, sp != null ? sp : VehicleSpec.match(o.model()))) {
            if (orderTable != null) orderTable.refresh();
            return false;
        }
        runoutDone = casterDone = recordDone = false;
        java.util.Arrays.fill(wheelCompensated, false);
        if (orderTable != null) orderTable.refresh();
        toast("Vehicle loaded: " + core.session.spec().displayName());
        return true;
    }

    private void newVehicle() {
        core.session.clear();
        runoutDone = casterDone = recordDone = false;
        java.util.Arrays.fill(wheelCompensated, false);
        program = Program.PREPARATION;
        stepIndex = 0;
        show();
    }

    private void selectFirstOpen() {
        if (orderTable == null || orderTable.getSelectionModel().getSelectedItem() != null) return;
        for (AlignOrder o : core.orders) if (o.status() != AlignOrder.Status.COMPLETE) { orderTable.getSelectionModel().select(o); return; }
    }

    // =====================================================================================
    // Screens
    // =====================================================================================

    private VBox page(String title, Node... children) {
        Label t = new Label(title);
        t.getStyleClass().add("bosch-page-title");
        VBox v = new VBox(12);
        v.getChildren().add(t);
        v.getChildren().addAll(children);
        v.setPadding(new Insets(16, 20, 16, 20));
        return v;
    }

    private Node vehicleScreen() {
        orderTable = new TableView<>(core.orders);
        orderTable.setId("bosch-orders");
        orderTable.setPlaceholder(new Label("No alignment orders from the DMS yet."));
        orderTable.getColumns().add(col("Order", 100, AlignOrder::orderNo));
        orderTable.getColumns().add(col("Vehicle", 160, AlignOrder::model));
        orderTable.getColumns().add(col("Plate", 100, AlignOrder::plate));
        orderTable.getColumns().add(col("Customer", 170, AlignOrder::owner));
        orderTable.getColumns().add(col("Status", 100, AlignOrder::statusLabel));
        orderTable.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_ALL_COLUMNS);
        VBox.setVgrow(orderTable, Priority.ALWAYS);

        specList = new ListView<>(FXCollections.observableArrayList(VehicleSpec.PRESETS));
        specList.setId("bosch-specs");
        specList.setPrefWidth(330);
        Label specDetail = new Label();
        specDetail.getStyleClass().add("bosch-spec-detail");
        specDetail.setWrapText(true);
        specList.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> specDetail.setText(b == null ? "" : specText(b)));
        orderTable.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> {
            if (b != null) specList.getSelectionModel().select(VehicleSpec.match(b.model()));
        });
        orderTable.setRowFactory(tv -> {
            var row = new javafx.scene.control.TableRow<AlignOrder>();
            row.setOnMouseClicked(e -> { if (e.getClickCount() == 2 && !row.isEmpty()) forward(); });
            return row;
        });

        Button refresh = new Button("Refresh orders");
        refresh.setId("bosch-refresh");
        refresh.setOnAction(e -> core.refreshNow());
        Button demo = new Button("Demo vehicle");
        demo.setId("bosch-demo");
        demo.setOnAction(e -> {
            VehicleSpec sp = specList.getSelectionModel().getSelectedItem();
            AlignOrder o = core.newDemoOrder(sp != null ? sp : VehicleSpec.PRESETS.get(4));
            orderTable.getSelectionModel().select(o);
            toast("Demo order #" + o.orderNo() + " created. F3 = continue.");
        });
        for (Button b : new Button[]{refresh, demo}) { b.getStyleClass().add("bosch-button"); b.setFocusTraversable(false); }
        HBox actions = new HBox(10, refresh, demo);

        Label l1 = new Label("Work orders (DMS)");
        l1.getStyleClass().add("bosch-section");
        Label l2 = new Label("Vehicle data base");
        l2.getStyleClass().add("bosch-section");
        VBox left = new VBox(8, l1, orderTable, actions);
        HBox.setHgrow(left, Priority.ALWAYS);
        VBox right = new VBox(8, l2, specList, specDetail);
        HBox box = new HBox(18, left, right);
        VBox.setVgrow(box, Priority.ALWAYS);
        if (core.session.isLoaded()) {
            orderTable.getSelectionModel().select(core.session.order());
            specList.getSelectionModel().select(core.session.spec());
        } else {
            selectFirstOpen();
            if (specList.getSelectionModel().isEmpty()) specList.getSelectionModel().select(0);
        }
        return page("Preparation — customer and vehicle selection", box);
    }

    private static String specText(VehicleSpec s) {
        return s.displayName() + "\n\n"
                + "Front camber   " + rng(s.frontCamber()) + "\n"
                + "Front caster   " + rng(s.frontCaster()) + "\n"
                + "Front toe      " + rng(s.frontToe()) + "\n"
                + "Rear camber    " + rng(s.rearCamber()) + "\n"
                + "Rear toe       " + rng(s.rearToe());
    }

    private static String rng(double[] v) {
        return AlignmentSession.fmt2(v[0]) + " … " + AlignmentSession.fmt2(v[2]) + "   (" + AlignmentSession.fmt2(v[1]) + ")";
    }

    private static TableColumn<AlignOrder, String> col(String name, double w, Function<AlignOrder, String> f) {
        TableColumn<AlignOrder, String> c = new TableColumn<>(name);
        c.setPrefWidth(w);
        c.setCellValueFactory(cd -> new ReadOnlyStringWrapper(f.apply(cd.getValue())));
        return c;
    }

    private Node inspectionScreen() {
        String[] items = {"Tyre pressure corrected", "Tyre tread and condition checked", "Wheel bearing play checked",
                "Steering play / tie rod ends checked", "Ball joints and bushes checked", "Shock absorbers checked",
                "Ride height / vehicle unladen, fuel tank full", "Turntables and sliding plates unlocked"};
        VBox list = new VBox(10);
        for (String it : items) {
            CheckBox cb = new CheckBox(it);
            cb.getStyleClass().add("bosch-check");
            list.getChildren().add(cb);
        }
        Button all = new Button("Mark all as checked");
        all.setId("bosch-check-all");
        all.getStyleClass().add("bosch-button");
        all.setOnAction(e -> list.getChildren().forEach(n -> ((CheckBox) n).setSelected(true)));
        Label note = new Label("Measurement program: " + measureProgram.label + "  (change in the program bar)");
        note.getStyleClass().add("bosch-note");
        return page("Preparation — inspection list", list, all, note);
    }

    private Node runoutScreen() {
        HBox wheels = new HBox(16);
        wheels.setAlignment(Pos.CENTER);
        String[] names = {"Front left", "Front right", "Rear left", "Rear right"};
        for (int i = 0; i < 4; i++) {
            final int w = i;
            boolean done = runoutDone || wheelCompensated[i];
            Label n = new Label(names[i]);
            n.getStyleClass().add("bosch-wheel-name");
            Label st = new Label(done ? "✔ compensated" : "not compensated");
            st.getStyleClass().add(done ? "bosch-wheel-done" : "bosch-wheel-todo");
            VBox tile = new VBox(10, Assets.view(i % 2 == 0 ? "wheel_front_left.png" : "wheel_front_right.png", 120, 120), n, st);
            tile.setAlignment(Pos.CENTER);
            tile.getStyleClass().add("bosch-wheel-tile");
            if (!is3D()) {
                Button c = new Button("Compensate");
                c.setId("bosch-comp-" + i);
                c.getStyleClass().add("bosch-button");
                c.setDisable(done);
                c.setOnAction(e -> compensateWheel(w));
                tile.getChildren().add(c);
            }
            wheels.getChildren().add(tile);
        }
        Label text = new Label(is3D()
                ? "3D run-out compensation: roll the vehicle back approx. 30 cm until the arrow turns green, then forward to the start position."
                : "CCD run-out compensation: raise the vehicle (F7 Measurement raised) and compensate each wheel by turning it 3 × 90°.");
        text.setWrapText(true);
        text.getStyleClass().add("bosch-note");
        Node[] extra;
        if (is3D()) {
            Button start = new Button(runoutDone ? "Repeat compensation" : "Start compensation (F3)");
            start.setId("bosch-start-rolling");
            start.getStyleClass().add("bosch-button-primary");
            start.setOnAction(e -> startRolling());
            extra = new Node[]{start};
        } else {
            extra = new Node[0];
        }
        VBox v = page("Run-out compensation" + (is3D() ? " (rolling)" : " (raised)"), text, wheels);
        v.getChildren().addAll(extra);
        return v;
    }

    private void startRolling() {
        runMeasure("Run-out compensation", new String[]{"Roll the vehicle back…", "Stop — roll the vehicle forward…", "Calculating run-out…"}, () -> {
            runoutDone = true;
            java.util.Arrays.fill(wheelCompensated, true);
            toast("Run-out compensation complete. Fit the brake clamp.");
            show();
        });
    }

    private void compensateWheel(int w) {
        if (!raised) { toast("Raise the vehicle first (F7 Measurement raised)."); return; }
        String[] n = {"front left", "front right", "rear left", "rear right"};
        runMeasure("Compensating " + n[w] + " wheel", new String[]{"Turn the wheel 90°…", "Turn the wheel 180°…", "Turn the wheel 270°…"}, () -> {
            wheelCompensated[w] = true;
            boolean all = true;
            for (boolean b : wheelCompensated) all &= b;
            if (all) { runoutDone = true; raised = false; toast("All wheels compensated — lower the vehicle onto the turntables."); }
            show();
        });
    }

    private Node casterScreen() {
        Canvas c = new Canvas(520, 260);
        drawSteering(c, casterDone ? 0 : 0, casterDone ? "Straight ahead ✔" : "Straight ahead");
        Button start = new Button(casterDone ? "Repeat caster swing" : "Start caster swing (F3)");
        start.setId("bosch-start-caster");
        start.getStyleClass().add("bosch-button-primary");
        start.setOnAction(e -> startCasterSwing());
        Label text = new Label("Steer the wheels 10° to the left, 10° to the right and back to straight ahead. Caster and steering axis inclination are calculated from the swing.");
        text.setWrapText(true);
        text.getStyleClass().add("bosch-note");
        VBox v = page("Caster swing", text, c, start);
        v.setAlignment(Pos.TOP_LEFT);
        v.getProperties().put("canvas", c);
        return v;
    }

    private void drawSteering(Canvas c, double angle, String caption) {
        GraphicsContext g = c.getGraphicsContext2D();
        double w = c.getWidth(), h = c.getHeight(), cx = w / 2, cy = h - 30, r = 190;
        g.clearRect(0, 0, w, h);
        g.setStroke(Color.web("#9aa5b1"));
        g.setLineWidth(14);
        g.strokeArc(cx - r, cy - r, 2 * r, 2 * r, 40, 100, javafx.scene.shape.ArcType.OPEN);
        g.setStroke(Color.web("#2fae3a"));
        for (double t : new double[]{-10, 10}) {
            double a = Math.toRadians(90 - t * 2.5);
            g.setLineWidth(4);
            g.strokeLine(cx + Math.cos(a) * (r - 16), cy - Math.sin(a) * (r - 16), cx + Math.cos(a) * (r + 16), cy - Math.sin(a) * (r + 16));
        }
        double a = Math.toRadians(90 - angle * 2.5);
        g.setStroke(Color.web("#e20015"));
        g.setLineWidth(5);
        g.strokeLine(cx, cy, cx + Math.cos(a) * (r - 20), cy - Math.sin(a) * (r - 20));
        g.setFill(Color.web("#1d2b39"));
        g.fillOval(cx - 10, cy - 10, 20, 20);
        g.setFont(javafx.scene.text.Font.font("System", javafx.scene.text.FontWeight.BOLD, 20));
        g.setTextAlign(javafx.scene.text.TextAlignment.CENTER);
        g.fillText(String.format(java.util.Locale.US, "%.1f°   %s", angle, caption), cx, h - 4);
    }

    private void startCasterSwing() {
        if (busy) return;
        Node n = content.getChildren().isEmpty() ? null : content.getChildren().getFirst();
        Canvas c = n != null ? (Canvas) n.getProperties().get("canvas") : null;
        busy = true;
        updateChrome();
        Timeline tl = new Timeline();
        int frames = 60;
        for (int i = 0; i <= frames; i++) {
            final int k = i;
            tl.getKeyFrames().add(new KeyFrame(Duration.millis(45L * i), e -> {
                double t = (double) k / frames;
                double ang = t < 0.33 ? -10 * (t / 0.33) : t < 0.66 ? -10 + 20 * ((t - 0.33) / 0.33) : 10 * (1 - (t - 0.66) / 0.34);
                String cap = t < 0.33 ? "Steer to the left" : t < 0.66 ? "Steer to the right" : "Back to straight ahead";
                if (c != null) drawSteering(c, ang, cap);
            }));
        }
        tl.setOnFinished(e -> {
            busy = false;
            casterDone = true;
            toast("Caster swing complete — caster and SAI measured.");
            show();
        });
        tl.play();
    }

    // ----- value grids

    private BoschValueBlock wheelBlock(String cap, int w, int a, boolean adjustable) {
        WheelSensor s = core.session.sensors[w];
        BoschValueBlock b = new BoschValueBlock(cap, () -> s.get(a), () -> s.getMin(a), () -> s.getPref(a), () -> s.getMax(a),
                a == WheelSensor.TOE, adjustable);
        live.add(b);
        b.wrench().setOnMouseClicked(e -> { if (e.getClickCount() >= 2) settingHelp(w, a); });
        if (adjustable) {
            adjustTargets.add(new int[]{w, a});
            adjustBlocks.add(b);
            final int idx = adjustBlocks.size() - 1;
            b.setOnMouseClicked(e -> { activeBlock = idx; updateChrome(); });
        }
        return b;
    }

    private BoschValueBlock diffBlock(String cap, boolean front, int a) {
        AlignmentSession s = core.session;
        BoschValueBlock b = new BoschValueBlock(cap,
                () -> a == WheelSensor.CASTER ? s.crossCaster() : s.crossCamber(front), () -> -0.5, () -> 0, () -> 0.5, false, false);
        live.add(b);
        return b;
    }

    private BoschValueBlock totalToeBlock(boolean front) {
        AlignmentSession s = core.session;
        BoschValueBlock b = new BoschValueBlock("Total toe", () -> s.totalToe(front), () -> s.spec().totalToe(front)[0],
                () -> s.spec().totalToe(front)[1], () -> s.spec().totalToe(front)[2], true, false);
        live.add(b);
        return b;
    }

    private GridPane axleGrid(boolean front, boolean adjustable) {
        GridPane g = new GridPane();
        g.getStyleClass().add("bosch-axle-grid");
        g.setHgap(14);
        g.setVgap(10);
        g.setPadding(new Insets(12));
        ColumnConstraints c0 = new ColumnConstraints(110);
        g.getColumnConstraints().add(c0);
        for (int i = 0; i < 3; i++) {
            ColumnConstraints c = new ColumnConstraints(170);
            c.setHalignment(HPos.CENTER);
            g.getColumnConstraints().add(c);
        }
        Label title = new Label(front ? "Front axle" : "Rear axle");
        title.getStyleClass().add("bosch-section");
        g.add(title, 0, 0, 4, 1);
        int l = front ? 0 : 2, r = front ? 1 : 3;
        int row = 1;
        int[] angles = front ? new int[]{WheelSensor.CAMBER, WheelSensor.CASTER, WheelSensor.TOE} : new int[]{WheelSensor.CAMBER, WheelSensor.TOE};
        for (int a : angles) {
            Label n = new Label(WheelSensor.angleName(a));
            n.getStyleClass().add("bosch-row-name");
            g.add(n, 0, row);
            g.add(wheelBlock("Left", l, a, adjustable), 1, row);
            if (a == WheelSensor.TOE) g.add(totalToeBlock(front), 2, row);
            else g.add(diffBlock("Difference", front, a), 2, row);
            g.add(wheelBlock("Right", r, a, adjustable), 3, row);
            row++;
        }
        return g;
    }

    private Node carView(double h) {
        ImageView car = new ImageView(Assets.img("car_chassis_topdown.png"));
        car.setViewport(new Rectangle2D(185, 195, 430, 205));
        car.setFitWidth(h);
        car.setPreserveRatio(true);
        car.setRotate(90);
        StackPane p = new StackPane(car);
        p.setPrefSize(h * 205 / 430 + 20, h);
        p.setMinWidth(h * 205 / 430 + 20);
        return p;
    }

    private Node generalScreen(String title, boolean liveAdjust) {
        VBox grids = new VBox(14, axleGrid(true, liveAdjust), axleGrid(false, liveAdjust));
        HBox box = new HBox(20, grids, carView(360));
        box.setAlignment(Pos.TOP_LEFT);
        return new ScrollPane(page(title, box)) {{ setFitToWidth(true); getStyleClass().add("bosch-scroll"); }};
    }

    private Node axleScreen(boolean front, String title) {
        GridPane g = axleGrid(front, true);
        Label tip = new Label(front
                ? "Fit the steering wheel lock with the steering wheel centred before setting toe."
                : "Set rear camber first, then rear toe. The thrust angle is updated live.");
        tip.getStyleClass().add("bosch-note");
        BoschValueBlock thrust = new BoschValueBlock("Thrust angle", core.session::thrustAngle,
                () -> -AlignmentSession.THRUST_LIMIT, () -> 0, () -> AlignmentSession.THRUST_LIMIT, true, false);
        live.add(thrust);
        HBox row = new HBox(20, g, new VBox(14, carView(300), thrust));
        return page(title, row, tip);
    }

    private Node settingScreen() {
        VBox grids = new VBox(14, axleGrid(false, true), axleGrid(true, true));
        return new ScrollPane(page("Setting — rear and front axle", grids)) {{ setFitToWidth(true); getStyleClass().add("bosch-scroll"); }};
    }

    private Node finalScreen() {
        AlignmentSession s = core.session;
        GridPane t = new GridPane();
        t.getStyleClass().add("bosch-axle-grid");
        t.setHgap(18);
        t.setVgap(6);
        t.setPadding(new Insets(12));
        String[] heads = {"Angle", "Specification", "Before", "After"};
        for (int i = 0; i < heads.length; i++) {
            Label h = new Label(heads[i]);
            h.getStyleClass().add("bosch-section");
            t.add(h, i, 0);
        }
        int r = 1;
        for (int w = 0; w < 4; w++) {
            WheelSensor ws = s.sensors[w];
            for (int a = 0; a < 3; a++) {
                if (!ws.hasAngle(a)) continue;
                final int fw = w, fa = a;
                t.add(new Label(ws.getPositionLabel() + " " + WheelSensor.angleName(a)), 0, r);
                t.add(new Label(AlignmentSession.fmt2(ws.getMin(a)) + " … " + AlignmentSession.fmt2(ws.getMax(a))), 1, r);
                Label b = new Label(s.hasBefore() ? AlignmentSession.fmt(a, s.before(w, a)) : "--");
                b.getStyleClass().add(s.hasBefore() && within(s.before(w, a), ws.getMin(a), ws.getMax(a)) ? "bosch-in" : "bosch-out");
                b.getStyleClass().add("bosch-cell");
                t.add(b, 2, r);
                Label aft = new Label(AlignmentSession.fmt(fa, s.sensors[fw].get(fa)));
                aft.getStyleClass().addAll("bosch-cell", ws.isInSpec(a) ? "bosch-in" : "bosch-out");
                t.add(aft, 3, r);
                r++;
            }
        }
        Label res = new Label(s.allInSpec() ? "✔ All values within tolerance" : "✖ " + s.outOfSpecCount() + " value(s) outside tolerance");
        res.getStyleClass().add(s.allInSpec() ? "bosch-result-ok" : "bosch-result-bad");
        return new ScrollPane(page("Final measurement", res, t)) {{ setFitToWidth(true); getStyleClass().add("bosch-scroll"); }};
    }

    private static boolean within(double v, double lo, double hi) { return v >= lo - 1e-9 && v <= hi + 1e-9; }

    private Node recordScreen() {
        if (!recordDone && core.session.isLoaded()) {
            if (!core.session.hasAfter()) core.session.captureAfter();
            core.finish();
            core.saveReport(ReportFactory.Type.ANALYSIS, "Bosch " + model().replace("Bosch ", ""), "bosch_record");
            recordDone = true;
            if (orderTable != null) orderTable.refresh();
        }
        VBox report = ReportFactory.buildNode(core.session, ReportFactory.Type.ANALYSIS, core.prefs, model());
        ScrollPane sp = new ScrollPane(report);
        sp.setFitToWidth(true);
        sp.getStyleClass().add("bosch-scroll");
        VBox.setVgrow(sp, Priority.ALWAYS);
        Button print = new Button("Print (F6)");
        print.setId("bosch-record-print");
        print.setOnAction(e -> core.print(report, stage));
        Button save = new Button("Save HTML");
        save.setId("bosch-record-save");
        save.setOnAction(e -> {
            Path p = core.saveReport(ReportFactory.Type.ANALYSIS, model(), "bosch_record");
            if (p != null) { toast("Saved " + p); if (hostServices != null) hostServices.showDocument(p.toUri().toString()); }
        });
        Button symptom = new Button("Symptom report");
        symptom.setId("bosch-record-symptom");
        symptom.setOnAction(e -> showReport(ReportFactory.Type.SYMPTOM));
        for (Button b : new Button[]{print, save, symptom}) { b.getStyleClass().add("bosch-button"); b.setFocusTraversable(false); }
        HBox actions = new HBox(10, print, save, symptom);
        return page("Measurement record", actions, sp);
    }

    private Node versionScreen() {
        GridPane g = new GridPane();
        g.setHgap(20);
        g.setVgap(8);
        String[][] kv = {
                {"Equipment", model()},
                {"Measuring system", is3D() ? "3D camera system, 4 targets" : "CCD measuring heads, 8 sensors"},
                {"Program version", is3D() ? "CompacSoft 4630 — simulator 2.0" : "CompacSoft 43xx/44xx — simulator 2.0"},
                {"Vehicle data base", VehicleSpec.PRESETS.size() + " vehicles"},
                {"NETMAN", core.netmanAddress() + (core.isOnline() ? "  online" : "  offline")},
                {"Station DLOC", core.prefs.dLoc},
                {"Unit status", "Ready — no faults"}};
        for (int i = 0; i < kv.length; i++) {
            Label k = new Label(kv[i][0]);
            k.getStyleClass().add("bosch-row-name");
            g.addRow(i, k, new Label(kv[i][1]));
        }
        return page("Maintenance — version record and unit status", g);
    }

    private Node sensorScreen() {
        GridPane g = new GridPane();
        g.setHgap(24);
        g.setVgap(10);
        String[] names = {"Front left", "Front right", "Rear left", "Rear right"};
        g.addRow(0, head("Sensor"), head(is3D() ? "Target" : "Channel"), head("Status"), head("Battery"));
        for (int i = 0; i < 4; i++) {
            g.addRow(i + 1, new Label(names[i]), new Label(is3D() ? "Target " + (i + 1) : "Channel " + (11 + i)),
                    new Label(core.session.isLoaded() ? "✔ detected" : "standby"), new Label((92 - i * 3) + " %"));
        }
        Button test = new Button("Sensor test");
        test.setId("bosch-sensor-test");
        test.getStyleClass().add("bosch-button");
        test.setOnAction(e -> runMeasure("Sensor test", new String[]{"Checking sensors…"}, () -> toast("All sensors OK.")));
        return page("Maintenance — sensor configuration", g, test);
    }

    private Label head(String s) {
        Label l = new Label(s);
        l.getStyleClass().add("bosch-section");
        return l;
    }

    private Node settingsScreen() {
        AlignerPrefs p = core.prefs;
        ComboBox<String> model = new ComboBox<>(FXCollections.observableArrayList(MODELS));
        model.setId("bosch-settings-model");
        model.getSelectionModel().select(p.model);
        TextField host = new TextField(p.host), port = new TextField(String.valueOf(p.port)), dloc = new TextField(p.dLoc),
                poll = new TextField(String.valueOf(p.pollSeconds)), coarse = new TextField(String.valueOf(p.coarseStep)),
                fine = new TextField(String.valueOf(p.fineStep)), shop = new TextField(p.shopName), tech = new TextField(p.technician);
        GridPane g = new GridPane();
        g.setHgap(14);
        g.setVgap(8);
        String[] labels = {"Equipment model", "NETMAN host", "NETMAN port", "Station DLOC", "Poll interval (s)",
                "Coarse step (↑↓)", "Fine step (←→)", "Workshop", "Technician"};
        Node[] fields = {model, host, port, dloc, poll, coarse, fine, shop, tech};
        for (int i = 0; i < labels.length; i++) g.addRow(i, new Label(labels[i]), fields[i]);
        Button save = new Button("Save settings");
        save.setId("bosch-settings-save");
        save.getStyleClass().add("bosch-button-primary");
        save.setOnAction(e -> {
            try {
                p.model = model.getValue();
                p.host = host.getText().trim();
                p.port = Integer.parseInt(port.getText().trim());
                p.dLoc = dloc.getText().trim();
                p.pollSeconds = Math.max(1, Integer.parseInt(poll.getText().trim()));
                p.coarseStep = Double.parseDouble(coarse.getText().trim().replace(',', '.'));
                p.fineStep = Double.parseDouble(fine.getText().trim().replace(',', '.'));
                p.shopName = shop.getText().trim();
                p.technician = tech.getText().trim();
                p.save();
                core.reconnect();
                if (stage != null) stage.setTitle(model() + " — Wheel alignment | " + p.dLoc);
                toast("Settings saved.");
                updateChrome();
            } catch (NumberFormatException ex) {
                toast("Please enter valid numbers.");
            }
        });
        return page("Maintenance — system settings", g, save);
    }

    // =====================================================================================
    // Live refresh & adjustment
    // =====================================================================================

    private void refreshLive() {
        boolean show = core.session.isLoaded() && (core.session.isMeasured() || runoutDone);
        for (BoschValueBlock b : live) b.refresh(show);
        for (int i = 0; i < adjustBlocks.size(); i++) adjustBlocks.get(i).setActive(i == activeBlock);
        AlignmentSession s = core.session;
        for (int i = 0; i < 4; i++)
            sensorLeds[i].setFill(!s.isLoaded() ? Color.web("#b9c1ca") : (runoutDone || wheelCompensated[i]) ? Color.web("#2fae3a") : Color.web("#f0a020"));
        netman.setText((core.isOnline() ? "● NETMAN " : "○ NETMAN offline ") + core.netmanAddress());
        netman.setStyle(core.isOnline() ? "-fx-text-fill:#1f7a2a;" : "-fx-text-fill:#b00012;");
    }

    public boolean handleKey(KeyEvent e) {
        KeyCode c = e.getCode();
        if (c.isFunctionKey()) {
            int n = switch (c) {
                case F1 -> 1; case F2 -> 2; case F3 -> 3; case F4 -> 4; case F5 -> 5;
                case F6 -> 6; case F7 -> 7; case F8 -> 8; case F9 -> 9; case F10 -> 10;
                default -> 0;
            };
            if (n > 0) { functionKey(n); return true; }
            return false;
        }
        if (adjustBlocks.isEmpty() || busy) return false;
        double d;
        switch (c) {
            case UP -> d = core.prefs.coarseStep;
            case DOWN -> d = -core.prefs.coarseStep;
            case RIGHT -> d = core.prefs.fineStep;
            case LEFT -> d = -core.prefs.fineStep;
            case TAB -> { activeBlock = (activeBlock + 1) % adjustBlocks.size(); updateChrome(); return true; }
            default -> { return false; }
        }
        int[] t = adjustTargets.get(activeBlock);
        core.session.sensors[t[0]].adjust(t[1], d);
        return true;
    }

    // =====================================================================================
    // Dialogs
    // =====================================================================================

    private void settingHelp(int w, int a) {
        WheelSensor s = core.session.sensors[w];
        String how = switch (a) {
            case WheelSensor.CAMBER -> s.isFront()
                    ? "Loosen the strut-to-knuckle bolts, turn the eccentric bolt until the value is in the green zone, tighten to the specified torque."
                    : "Turn the eccentric bolt on the lower control arm (inner mounting) until the value is in the green zone.";
            case WheelSensor.CASTER -> "Move the lower control arm mounting / adjust the strut rod length. Caster normally affects camber — check both.";
            default -> s.isFront()
                    ? "Loosen the tie rod lock nut and turn the tie rod until the arrow is in the green zone. Keep the steering wheel centred."
                    : "Turn the toe eccentric on the rear toe link until the value is in the green zone.";
        };
        Alert al = new Alert(Alert.AlertType.INFORMATION, how);
        al.setTitle("Setting help");
        al.setHeaderText(s.getPositionLabel() + " — " + WheelSensor.angleName(a) + "   (target " + AlignmentSession.fmt2(s.getPref(a)) + ")");
        owned(al);
        al.show();
    }

    private void onlineHelp() {
        Alert a = new Alert(Alert.AlertType.INFORMATION);
        a.setTitle("Online help");
        a.setHeaderText(program.label + " — " + step().label);
        a.setContentText(hint() + "\n\n"
                + "F1 Reset measurement   F2 Back   F3 Forwards   F4 Exit   F5 Online help\n"
                + "F6 Print   F7 Measurement raised   F8 Specified values   F9 General view\n"
                + "F10 Additional measurement quantities\n\n"
                + "Values: white background / green text = within tolerance,\nred background / black text = outside tolerance.\n"
                + "The arrow above the value shows its position relative to the tolerance.\n"
                + "During setting: ↑↓ coarse, ←→ fine, Tab next value.");
        a.getDialogPane().setPrefWidth(620);
        owned(a);
        a.show();
    }

    private void specifiedValues() {
        VehicleSpec s = core.session.spec();
        Alert a = new Alert(Alert.AlertType.INFORMATION, specText(s) + "\n\nTotal toe front  " + rng(s.totalToe(true))
                + "\nTotal toe rear   " + rng(s.totalToe(false)));
        a.setTitle("Specified values");
        a.setHeaderText("Specified values — " + s.make() + " " + s.model());
        a.getDialogPane().setStyle("-fx-font-family: monospace;");
        owned(a);
        a.show();
    }

    private void additionalQuantities() {
        AlignmentSession s = core.session;
        String t = String.format(java.util.Locale.US,
                "SAI left / right            %.2f° / %.2f°%n"
                        + "Included angle left / right %.2f° / %.2f°%n"
                        + "Setback front / rear        %.2f° / %.2f°%n"
                        + "Thrust angle                %.2f°%n"
                        + "Wheelbase left / right      %.0f / %.0f mm%n"
                        + "Wheelbase difference        %.0f mm%n"
                        + "Track width front / rear    %.0f / %.0f mm%n"
                        + "Max. steering angle (est.)  %.1f°",
                s.frontLeft.getSai(), s.frontRight.getSai(), s.frontLeft.getSai() + s.frontLeft.getCamber(),
                s.frontRight.getSai() + s.frontRight.getCamber(), s.setback(true), s.setback(false), s.thrustAngle(),
                s.wheelbase(true), s.wheelbase(false), s.wheelbaseDifference(), s.track(true), s.track(false), 38.5);
        Alert a = new Alert(Alert.AlertType.INFORMATION, t);
        a.setTitle("Additional measurement quantities");
        a.setHeaderText("Additional measurement quantities");
        a.getDialogPane().setStyle("-fx-font-family: monospace;");
        owned(a);
        a.show();
    }

    private void generalViewDialog() {
        Stage d = dialog("General view");
        List<BoschValueBlock> saved = new ArrayList<>(live);
        VBox grids = new VBox(10, axleGrid(true, false), axleGrid(false, false));
        // axleGrid registered the dialog's blocks in "live", so they refresh while the dialog is open
        d.setOnHidden(e -> { live.clear(); live.addAll(saved); });
        grids.setPadding(new Insets(12));
        showDialog(d, new ScrollPane(grids));
    }

    public void showReport(ReportFactory.Type type) {
        if (!core.session.isMeasured()) { toast("No measured values yet."); return; }
        VBox page = ReportFactory.buildNode(core.session, type, core.prefs, model());
        Stage d = dialog(ReportFactory.title(type));
        d.initModality(Modality.NONE);
        ScrollPane sp = new ScrollPane(page);
        sp.setFitToWidth(true);
        sp.setPrefSize(860, 620);
        Button print = new Button("Print");
        print.setId("bosch-report-print");
        print.setOnAction(e -> core.print(page, d));
        Button save = new Button("Save HTML");
        save.setId("bosch-report-save");
        save.setOnAction(e -> {
            Path p = core.saveReport(type, model(), type == ReportFactory.Type.SYMPTOM ? "bosch_symptom" : "bosch_report");
            if (p != null) { toast("Saved " + p); if (hostServices != null) hostServices.showDocument(p.toUri().toString()); }
        });
        Button close = new Button("Close");
        close.setId("bosch-report-close");
        close.setOnAction(e -> d.close());
        Region grow = new Region();
        HBox.setHgrow(grow, Priority.ALWAYS);
        HBox buttons = new HBox(10, print, save, grow, close);
        buttons.setPadding(new Insets(10));
        BorderPane bp = new BorderPane(sp);
        bp.setBottom(buttons);
        showDialog(d, bp);
    }

    private void runMeasure(String title, String[] stages, Runnable done) {
        busy = true;
        updateChrome();
        Label t = new Label(title);
        t.getStyleClass().add("bosch-measure-title");
        Label sub = new Label(stages[0]);
        ProgressBar bar = new ProgressBar(0);
        bar.setPrefWidth(400);
        VBox panel = new VBox(12, t, sub, bar);
        panel.setId("bosch-measure-overlay");
        panel.getStyleClass().add("bosch-measure");
        panel.setAlignment(Pos.CENTER);
        panel.setMaxSize(480, 160);
        overlay.getChildren().add(0, panel);
        Timeline tl = new Timeline();
        int steps = 20;
        for (int i = 1; i <= steps; i++) {
            final int k = i;
            tl.getKeyFrames().add(new KeyFrame(Duration.millis(110L * i), e -> {
                bar.setProgress((double) k / steps);
                sub.setText(stages[Math.min(stages.length - 1, (k - 1) * stages.length / steps)]);
            }));
        }
        tl.setOnFinished(e -> {
            overlay.getChildren().remove(panel);
            busy = false;
            done.run();
            updateChrome();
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

    private Stage dialog(String title) {
        Stage d = new Stage();
        d.setTitle(title);
        if (stage != null) { d.initOwner(stage); d.initModality(Modality.WINDOW_MODAL); }
        return d;
    }

    private void showDialog(Stage d, javafx.scene.Parent p) {
        Scene sc = new Scene(p);
        if (root.getScene() != null) sc.getStylesheets().addAll(root.getScene().getStylesheets());
        d.setScene(sc);
        d.show();
    }

    private void owned(javafx.scene.control.Dialog<?> dlg) {
        if (stage != null) dlg.initOwner(stage);
        if (root.getScene() != null) dlg.getDialogPane().getStylesheets().addAll(root.getScene().getStylesheets());
    }
}
