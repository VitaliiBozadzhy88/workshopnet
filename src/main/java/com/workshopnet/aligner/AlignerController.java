package com.workshopnet.aligner;

import com.workshopnet.model.ConnectionConfig;
import com.workshopnet.model.Order;
import com.workshopnet.model.OrderPosition;
import com.workshopnet.model.OrderStatus;
import com.workshopnet.protocol.WorkshopNetClient;
import com.workshopnet.protocol.WorkshopNetXmlBuilder;
import com.workshopnet.protocol.WorkshopNetXmlParser;
import javafx.animation.AnimationTimer;
import javafx.animation.FadeTransition;
import javafx.animation.KeyFrame;
import javafx.animation.PauseTransition;
import javafx.animation.SequentialTransition;
import javafx.animation.Timeline;
import javafx.application.HostServices;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.geometry.Side;
import javafx.print.PageLayout;
import javafx.print.Printer;
import javafx.print.PrinterJob;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.SnapshotParameters;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ChoiceDialog;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.MenuItem;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.control.TextField;
import javafx.scene.control.Tooltip;
import javafx.scene.image.ImageView;
import javafx.scene.image.WritableImage;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.Duration;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Wheel Aligner station — WinAlign ExpressAlign® style.
 *
 * Window layout (see images/aligner/main_alignment_screen.png):
 * <pre>
 *  title bar:   logo | WorkshopNet Aligner | vehicle : years : drive          ?  _  []  X
 *  left:        Vehicle View / English Measurements / Bar Graphs / Cross & Total Toe cards
 *  centre:      active screen (Home work orders, Vehicle View, ...)
 *  right:       toolbar  Home, Vehicle, Specs, Sensors, Tools, Report, Print, Settings, Info, Front/Rear axle
 *  bottom:      instruction strip ("Press F4 to continue ...") and
 *               [ExpressAlign Preferences] [Print Symptom Report] [printer] [Print Analysis] [GREEN = F4]
 * </pre>
 * Workflow: Home (work orders) -> Begin Alignment (rolling compensation, "before" measured) -> Vehicle View ->
 * Adjust Rear Camber & Toe -> Adjust Front Camber -> Adjust Front Toe -> Show Vehicle Measurements ->
 * Check With ExpressAlign -> Print (report + StoreResult to NETMAN) -> Next Vehicle.
 */
public class AlignerController {

    public enum View { HOME, VEHICLE, MEASUREMENTS, BARS, CROSS_TOE, SPECS, SENSORS }

    private static final DateTimeFormatter FILE_TS = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss");

    private final BorderPane root = new BorderPane();
    private final AlignerPrefs prefs;
    private final AlignmentSession session = new AlignmentSession();
    private final ObservableList<AlignOrder> orders = FXCollections.observableArrayList();
    private final Set<String> knownOrderNos = ConcurrentHashMap.newKeySet();

    // connection
    private ConnectionConfig connectionConfig;
    private WorkshopNetClient client;
    private WorkshopNetXmlBuilder xmlBuilder;
    private final WorkshopNetXmlParser xmlParser = new WorkshopNetXmlParser();
    private ScheduledExecutorService poller;
    private ScheduledFuture<?> pollTask;
    private volatile boolean netmanOnline;
    private StationSync sync;

    // procedure state
    private ProcedureStep step = ProcedureStep.NO_VEHICLE;
    private int activeIdx = -1;
    private boolean busy;
    private boolean phaseCompleteShown;

    // views
    private final Map<View, AlignerView> views = new EnumMap<>(View.class);
    private View currentView = View.HOME;
    private HomeView homeView;
    private VehicleView vehicleView;
    private final StackPane viewHolder = new StackPane();
    private final StackPane overlayLayer = new StackPane();

    // chrome
    private Label vehicleNameLabel;
    private Label instructionLabel;
    private final Map<View, VBox> cards = new EnumMap<>(View.class);
    private final Map<String, Button> toolbarButtons = new java.util.LinkedHashMap<>();
    private Button bottomPrefs, bottomSecond, bottomThird, greenButton, printerToggle;
    private Region printerLed;
    private ContextMenu toolsMenu;
    private Label toast;
    private SequentialTransition toastAnim;

    private Stage stage;
    private HostServices hostServices;
    private Printer selectedPrinter;
    private AnimationTimer renderLoop;
    private long lastRefresh;

    public AlignerController(String host, int port, String dLoc) {
        this.prefs = new AlignerPrefs(host, port, dLoc);
        this.sync = new StationSync(prefs);
        configureConnection();
        buildUI();
        startRenderLoop();
        showView(View.HOME);
    }

    // =====================================================================================
    // UI construction
    // =====================================================================================

    private void buildUI() {
        root.getStyleClass().add("aligner-root");
        homeView = new HomeView(this, orders);
        vehicleView = new VehicleView(this);
        views.put(View.HOME, homeView);
        views.put(View.VEHICLE, vehicleView);
        views.put(View.MEASUREMENTS, new MeasurementsView(this));
        views.put(View.BARS, new BarGraphView(this));
        views.put(View.CROSS_TOE, new CrossToeView(this));
        views.put(View.SPECS, new SpecsView(this));
        views.put(View.SENSORS, new SensorsView(this));

        root.setTop(buildTitleBar());
        root.setLeft(buildSidebar());
        root.setCenter(buildCenter());
        root.setRight(buildToolbar());
        root.setBottom(buildBottomBar());
    }

    private HBox buildTitleBar() {
        HBox bar = new HBox(10);
        bar.setId("title-bar");
        bar.getStyleClass().add("title-bar");
        bar.setAlignment(Pos.CENTER_LEFT);

        ImageView logo = Assets.view("logo_stripes.png", 46, 34);
        Label brand = new Label("WorkshopNet");
        brand.getStyleClass().add("title-brand");
        Label brand2 = new Label("Aligner");
        brand2.getStyleClass().add("title-brand-italic");
        brand.setMinWidth(Region.USE_PREF_SIZE);
        brand2.setMinWidth(Region.USE_PREF_SIZE);
        HBox brandBox = new HBox(6, brand, brand2);
        brandBox.setMinWidth(Region.USE_PREF_SIZE);
        brandBox.setAlignment(Pos.BASELINE_LEFT);
        Region sep = new Region();
        sep.getStyleClass().add("title-sep");
        vehicleNameLabel = new Label("No Vehicle Selected");
        vehicleNameLabel.setId("title-vehicle");
        vehicleNameLabel.getStyleClass().add("title-vehicle");
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        Button help = titleButton("title-help", "title_help.png", "Help (F1)", this::showHelp);
        Button min = titleButton("title-min", "title_min.png", "Minimize", () -> { if (stage != null) stage.setIconified(true); });
        Button max = titleButton("title-max", "title_max.png", "Maximize / Restore", this::toggleMaximize);
        Button close = titleButton("title-close", "title_close.png", "Close", this::requestClose);
        close.getStyleClass().add("title-btn-close");

        bar.getChildren().addAll(logo, brandBox, sep, vehicleNameLabel, spacer, help, min, max, close);

        // window drag / double-click maximize (undecorated stage)
        final double[] drag = new double[2];
        bar.setOnMousePressed(e -> {
            if (stage == null) return;
            drag[0] = stage.getX() - e.getScreenX();
            drag[1] = stage.getY() - e.getScreenY();
        });
        bar.setOnMouseDragged(e -> {
            if (stage == null || windowMaximized) return;
            stage.setX(e.getScreenX() + drag[0]);
            stage.setY(e.getScreenY() + drag[1]);
        });
        bar.setOnMouseClicked(e -> {
            if (e.getButton() == MouseButton.PRIMARY && e.getClickCount() == 2) toggleMaximize();
        });
        return bar;
    }

    private Button titleButton(String id, String img, String tip, Runnable action) {
        Button b = new Button();
        b.setId(id);
        b.setGraphic(Assets.view(img, 30, 30));
        b.getStyleClass().add("title-btn");
        b.setFocusTraversable(false);
        b.setTooltip(new Tooltip(tip));
        b.setOnAction(e -> action.run());
        return b;
    }

    private VBox buildSidebar() {
        VBox side = new VBox(8);
        side.getStyleClass().add("left-sidebar");
        side.setPadding(new Insets(8));
        Object[][] defs = {
                {View.VEHICLE, "Vehicle View", "thumb_vehicle_view.png", "card-vehicle-view"},
                {View.MEASUREMENTS, "English Measurements", "thumb_measurements.png", "card-measurements"},
                {View.BARS, "Bar Graphs", "thumb_bar_graphs.png", "card-bar-graphs"},
                {View.CROSS_TOE, "Cross & Total Toe", "thumb_cross_toe.png", "card-cross-toe"}};
        for (Object[] d : defs) {
            View v = (View) d[0];
            Label t = new Label((String) d[1]);
            t.getStyleClass().add("thumb-title");
            ImageView iv = Assets.view((String) d[2], 218, 140);
            iv.fitHeightProperty().bind(side.heightProperty().subtract(40).divide(4).subtract(44));
            VBox card = new VBox(4, t, iv);
            card.setMinHeight(0);
            card.setId((String) d[3]);
            card.setAlignment(Pos.TOP_CENTER);
            card.getStyleClass().add("thumb-card");
            card.setOnMouseClicked(e -> showView(v));
            VBox.setVgrow(card, Priority.ALWAYS);
            cards.put(v, card);
            side.getChildren().add(card);
        }
        side.setPrefWidth(244);
        side.setMinWidth(200);
        side.setMinHeight(0);
        return side;
    }

    private StackPane buildCenter() {
        StackPane center = new StackPane(viewHolder, overlayLayer);
        center.getStyleClass().add("center-area");
        overlayLayer.setPickOnBounds(false);
        toast = new Label();
        toast.setId("toast");
        toast.getStyleClass().add("toast");
        toast.setVisible(false);
        toast.setMouseTransparent(true);
        StackPane.setAlignment(toast, Pos.BOTTOM_CENTER);
        StackPane.setMargin(toast, new Insets(0, 0, 24, 0));
        overlayLayer.getChildren().add(toast);
        return center;
    }

    private VBox buildToolbar() {
        VBox tb = new VBox(6);
        tb.getStyleClass().add("right-toolbar");
        tb.setAlignment(Pos.TOP_CENTER);
        tb.setPadding(new Insets(10, 6, 10, 6));
        Object[][] defs = {
                {"tb-home", "tb_home.png", "Home — work orders", (Runnable) () -> showView(View.HOME)},
                {"tb-vehicle", "tb_vehicle.png", "Vehicle selection", (Runnable) this::showVehicleSelection},
                {"tb-specs", "tb_specs.png", "Vehicle specifications", (Runnable) () -> showView(View.SPECS)},
                {"tb-target", "tb_target.png", "Sensors & targets", (Runnable) () -> showView(View.SENSORS)},
                {"tb-tools", "tb_tools.png", "Tools", (Runnable) this::showToolsMenu},
                {"tb-report", "tb_report.png", "Alignment report", (Runnable) () -> showReport(ReportFactory.Type.ANALYSIS)},
                {"tb-print", "tb_print.png", "Print current screen", (Runnable) this::printCurrentView},
                {"tb-settings", "tb_settings.png", "ExpressAlign® preferences", (Runnable) this::showPreferencesDialog},
                {"tb-info", "tb_info.png", "About", (Runnable) this::showAbout}};
        for (Object[] d : defs) tb.getChildren().add(toolbarButton((String) d[0], (String) d[1], (String) d[2], (Runnable) d[3], 36));
        Region grow = new Region();
        VBox.setVgrow(grow, Priority.ALWAYS);
        Button front = toolbarButton("tb-axle-front", "tb_axle_front.png", "Adjust front axle", () -> procedureClicked(ProcedureStep.ADJUST_FRONT_CAMBER), 36);
        Button rear = toolbarButton("tb-axle-rear", "tb_axle_rear.png", "Adjust rear axle", () -> procedureClicked(ProcedureStep.ADJUST_REAR), 36);
        front.getStyleClass().add("axle-btn");
        rear.getStyleClass().add("axle-btn");
        tb.getChildren().addAll(grow, front, rear);
        tb.setPrefWidth(70);
        tb.setMinWidth(70);
        tb.setMinHeight(0);

        toolsMenu = new ContextMenu(
                toolItem("tool-center-steering", "Center Steering Wheel", () -> runTool("Centering steering wheel", "Steering wheel centred and locked.")),
                toolItem("tool-sas-reset", "Steering Angle Sensor Reset (CodeLink®)", () -> runTool("Resetting steering angle sensor via OBD-II", "Steering angle sensor reset completed.")),
                new SeparatorMenuItem(),
                toolItem("tool-raise-lift", "Raise Lift", () -> runTool("Raising lift", "Lift raised — adjustment height reached.")),
                toolItem("tool-lower-lift", "Lower Lift", () -> runTool("Lowering lift", "Lift lowered.")),
                new SeparatorMenuItem(),
                toolItem("tool-compensate", "Run Rolling Compensation", this::runCompensation),
                toolItem("tool-calibration", "Calibration Check", this::calibrationCheck));
        return tb;
    }

    private MenuItem toolItem(String id, String text, Runnable r) {
        MenuItem mi = new MenuItem(text);
        mi.setId(id);
        mi.setOnAction(e -> r.run());
        return mi;
    }

    private Button toolbarButton(String id, String img, String tip, Runnable action, double size) {
        Button b = new Button();
        b.setId(id);
        b.setGraphic(Assets.view(img, size, size));
        b.getStyleClass().add("toolbar-btn");
        b.setFocusTraversable(false);
        b.setTooltip(new Tooltip(tip));
        b.setOnAction(e -> action.run());
        toolbarButtons.put(id, b);
        return b;
    }

    private VBox buildBottomBar() {
        instructionLabel = new Label();
        instructionLabel.setId("instruction");
        instructionLabel.getStyleClass().add("instruction-label");
        HBox strip = new HBox(instructionLabel);
        strip.setAlignment(Pos.CENTER);
        strip.getStyleClass().add("instruction-strip");

        bottomPrefs = bottomButton("bottom-prefs");
        bottomSecond = bottomButton("bottom-second");
        bottomThird = bottomButton("bottom-third");
        greenButton = bottomButton("bottom-green");
        greenButton.getStyleClass().add("green-action-btn");
        greenButton.setOnAction(e -> greenAction());
        bottomPrefs.setText("ExpressAlign®\nPreferences");
        bottomPrefs.setOnAction(e -> showPreferencesDialog());

        printerLed = new Region();
        printerLed.getStyleClass().add("printer-led");
        VBox pg = new VBox(4, Assets.view("tb_print.png", 22, 22), printerLed);
        pg.setAlignment(Pos.TOP_CENTER);
        printerToggle = new Button();
        printerToggle.setId("bottom-printer");
        printerToggle.setGraphic(pg);
        printerToggle.getStyleClass().add("printer-toggle");
        printerToggle.setFocusTraversable(false);
        printerToggle.setTooltip(new Tooltip("Select printer"));
        printerToggle.setOnAction(e -> choosePrinter());
        updatePrinterLed();

        HBox row = new HBox(8, bottomPrefs, bottomSecond, printerToggle, bottomThird, greenButton);
        row.getStyleClass().add("bottom-bar");
        row.setAlignment(Pos.CENTER);
        for (Button b : new Button[]{bottomPrefs, bottomSecond, bottomThird, greenButton}) HBox.setHgrow(b, Priority.ALWAYS);
        return new VBox(strip, row);
    }

    private Button bottomButton(String id) {
        Button b = new Button();
        b.setId(id);
        b.getStyleClass().add("bottom-btn");
        b.setMaxWidth(Double.MAX_VALUE);
        b.setMaxHeight(Double.MAX_VALUE);
        b.setFocusTraversable(false);
        b.setWrapText(true);
        b.setTextAlignment(javafx.scene.text.TextAlignment.CENTER);
        return b;
    }

    // =====================================================================================
    // Views / chrome state
    // =====================================================================================

    public void showView(View v) {
        currentView = v;
        viewHolder.getChildren().setAll(views.get(v).node());
        views.get(v).refresh(System.nanoTime());
        if (v == View.HOME) homeView.selectFirstOpenIfNone();
        updateChrome();
    }

    public View currentView() { return currentView; }

    private void updateChrome() {
        // title
        vehicleNameLabel.setText(session.isLoaded() ? session.spec().displayName() : "No Vehicle Selected");

        // sidebar cards
        cards.forEach((v, c) -> {
            c.getStyleClass().remove("thumb-card-active");
            if (v == currentView) c.getStyleClass().add("thumb-card-active");
        });
        // toolbar highlight
        toolbarButtons.values().forEach(b -> b.getStyleClass().remove("toolbar-btn-active"));
        String activeTb = switch (currentView) {
            case HOME -> "tb-home";
            case SPECS -> "tb-specs";
            case SENSORS -> "tb-target";
            default -> null;
        };
        if (activeTb != null) toolbarButtons.get(activeTb).getStyleClass().add("toolbar-btn-active");
        toolbarButtons.get("tb-axle-front").getStyleClass().remove("toolbar-btn-active");
        toolbarButtons.get("tb-axle-rear").getStyleClass().remove("toolbar-btn-active");
        if (step == ProcedureStep.ADJUST_REAR) toolbarButtons.get("tb-axle-rear").getStyleClass().add("toolbar-btn-active");
        if (step == ProcedureStep.ADJUST_FRONT_CAMBER || step == ProcedureStep.ADJUST_FRONT_TOE)
            toolbarButtons.get("tb-axle-front").getStyleClass().add("toolbar-btn-active");

        // bottom buttons
        if (currentView == View.HOME) {
            bottomSecond.setText("Refresh\nOrders");
            bottomSecond.setOnAction(e -> refreshOrders());
            bottomThird.setText("Demo\nVehicle");
            bottomThird.setOnAction(e -> addDemoOrder(true));
            AlignOrder sel = homeView.selected();
            boolean continuing = session.isLoaded() && sel != null && sel == session.order() && step != ProcedureStep.PRINT;
            greenButton.setText(continuing ? "Continue\nAlignment" : "Begin\nAlignment");
        } else {
            bottomSecond.setText("Print Symptom Report");
            bottomSecond.setOnAction(e -> showReport(ReportFactory.Type.SYMPTOM));
            bottomThird.setText("Print\nAnalysis");
            bottomThird.setOnAction(e -> showReport(ReportFactory.Type.ANALYSIS));
            greenButton.setText(step == ProcedureStep.NO_VEHICLE ? "Select\nVehicle" : step.greenLabel);
        }
        greenButton.setDisable(busy);
        greenButton.getStyleClass().remove("green-pulse");
        if (step.isAdjust() && activeIdx < 0) greenButton.getStyleClass().add("green-pulse");

        instructionLabel.setText(instructionText());
    }

    private String instructionText() {
        if (busy) return "Measuring — please wait…";
        if (currentView == View.HOME)
            return orders.isEmpty() ? "Waiting for work orders from the DMS — or press \"Demo Vehicle\"."
                    : "Select a work order and press F4 to begin the alignment.";
        return switch (step) {
            case NO_VEHICLE -> "No vehicle on the rack. Press F4 to select a work order.";
            case MEASURING -> "Measuring — please wait…";
            case BEFORE -> "Press F4 to continue the procedure or select a printout.";
            case ADJUST_REAR, ADJUST_FRONT_CAMBER, ADJUST_FRONT_TOE -> {
                int[] t = activeTarget();
                if (t == null) yield step.panelLabel + " complete. Press F4 to continue the procedure or select a printout.";
                yield "Adjust " + session.sensors[t[0]].getPositionLabel() + " " + WheelSensor.angleName(t[1])
                        + ":  ↑↓ coarse   ←→ fine   Tab next angle   —   F4 when finished.";
            }
            case SHOW_MEASUREMENTS -> "Review the measurements. Press F4 to check with ExpressAlign®.";
            case CHECK -> "Check complete. Press F4 to print the report and send the results to the DMS.";
            case PRINT -> "Results sent to the DMS. Press F4 for the next vehicle.";
        };
    }

    // =====================================================================================
    // Procedure
    // =====================================================================================

    /** Green button / F4. */
    public void greenAction() {
        if (busy) return;
        if (currentView == View.HOME) {
            beginSelected();
            return;
        }
        switch (step) {
            case NO_VEHICLE -> showView(View.HOME);
            case MEASURING -> { }
            case PRINT -> nextVehicle();
            default -> goTo(step.next());
        }
    }

    public void beginSelected() {
        AlignOrder sel = homeView.selected();
        if (sel == null) {
            toast("Select a work order first (or press \"Demo Vehicle\").");
            return;
        }
        beginAlignment(sel);
    }

    public void beginAlignment(AlignOrder order) {
        if (busy) return;
        if (order.status() == AlignOrder.Status.COMPLETE) {
            toast("Order #" + order.orderNo() + " is already complete.");
            return;
        }
        if (session.isLoaded() && order == session.order() && step != ProcedureStep.PRINT) {
            showView(View.VEHICLE);   // continue the running job
            return;
        }
        if (session.isLoaded() && step != ProcedureStep.PRINT && session.order().status() == AlignOrder.Status.IN_PROGRESS) {
            Alert a = new Alert(Alert.AlertType.CONFIRMATION,
                    "Order #" + session.order().orderNo() + " is not finished.\nAbandon it and start order #" + order.orderNo() + "?",
                    ButtonType.YES, ButtonType.NO);
            a.setHeaderText("Alignment in progress");
            a.setTitle("WorkshopNet Aligner");
            owned(a);
            a.setOnHidden(e -> {
                if (a.getResult() == ButtonType.YES) {
                    session.order().setStatus(AlignOrder.Status.NEW);
                    startJob(order);
                }
            });
            a.show();
            return;
        }
        startJob(order);
    }

    private void startJob(AlignOrder order) {
        if (order.fromNetman()) {
            StationSync.Claim c = sync.claim(order.orderNo());
            if (c.state() == StationSync.ClaimState.REJECTED) {
                orders.remove(order);
                knownOrderNos.remove(order.orderNo());
                homeView.refreshTable();
                toast("Order #" + order.orderNo() + " is already "
                        + (c.takenBy() != null && !"-".equals(c.takenBy()) ? "taken into work by " + c.takenBy() : "closed")
                        + " — removed from the list.");
                updateChrome();
                return;
            }
        }
        session.load(order, VehicleSpec.match(order.model()));
        order.setStatus(AlignOrder.Status.IN_PROGRESS);
        homeView.refreshTable();
        step = ProcedureStep.MEASURING;
        activeIdx = -1;
        showView(View.VEHICLE);
        runMeasuring("Rolling compensation",
                new String[]{"Roll the vehicle back…", "Roll the vehicle forward…", "Measuring wheel angles…"},
                () -> {
                    session.captureBefore();
                    step = ProcedureStep.BEFORE;
                    int n = session.outOfSpecCount();
                    vehicleView.showBanner(n == 0 ? "✔  ALL IN SPEC" : n + " angle(s) out of specification", n == 0);
                    updateChrome();
                });
    }

    /** Jumps to a procedure step (procedure panel, axle buttons, green button). */
    public void procedureClicked(ProcedureStep target) {
        if (busy) return;
        if (!session.isLoaded() || !session.isMeasured()) {
            toast("Begin an alignment first — select a work order on the Home screen.");
            return;
        }
        if (target == step && target.isAdjust() && currentView != View.VEHICLE && currentView != View.BARS) {
            showView(View.VEHICLE);
            return;
        }
        goTo(target);
    }

    private void goTo(ProcedureStep target) {
        if (!session.isMeasured()) return;
        switch (target) {
            case ADJUST_REAR, ADJUST_FRONT_CAMBER, ADJUST_FRONT_TOE -> {
                step = target;
                preparePhase();
                if (currentView != View.VEHICLE && currentView != View.BARS && prefs.autoSwitchView) showView(View.VEHICLE);
            }
            case SHOW_MEASUREMENTS -> {
                step = target;
                activeIdx = -1;
                showView(View.MEASUREMENTS);
            }
            case CHECK -> {
                step = ProcedureStep.MEASURING;
                activeIdx = -1;
                updateChrome();
                runMeasuring("Check With ExpressAlign®", new String[]{"Re-measuring all wheels…", "Comparing with specification…"},
                        () -> {
                            session.captureAfter();
                            step = ProcedureStep.CHECK;
                            showView(View.MEASUREMENTS);
                            boolean ok = session.allInSpec();
                            toast(ok ? "✔ All angles within specification." : session.outOfSpecCount() + " angle(s) still out of specification.");
                        });
            }
            case PRINT -> finishJob();
            default -> {
                step = target;
                updateChrome();
            }
        }
        updateChrome();
    }

    private void preparePhase() {
        phaseCompleteShown = false;
        for (int[] t : step.targets) {
            WheelSensor s = session.sensors[t[0]];
            if (s.isInSpec(t[1])) s.lock(t[1]);
            else s.unlock(t[1]);
        }
        activeIdx = firstUnlocked(0);
        if (activeIdx < 0) onPhaseComplete();
    }

    private int firstUnlocked(int from) {
        List<int[]> ts = step.targets;
        for (int k = 0; k < ts.size(); k++) {
            int i = (from + k) % ts.size();
            int[] t = ts.get(i);
            WheelSensor s = session.sensors[t[0]];
            if (prefs.autoAdvance ? !s.isLocked(t[1]) : !s.isInSpec(t[1])) return i;
        }
        return -1;
    }

    private void onPhaseComplete() {
        activeIdx = -1;
        if (!phaseCompleteShown) {
            phaseCompleteShown = true;
            boolean everything = session.allInSpec();
            vehicleView.showBanner(everything ? "✔  ALL IN SPEC" : "✔  " + step.panelLabel + " — in spec", true);
        }
        updateChrome();
    }

    public int[] activeTarget() {
        if (!step.isAdjust() || activeIdx < 0 || activeIdx >= step.targets.size()) return null;
        return step.targets.get(activeIdx);
    }

    /** Click on a value: select it for adjustment (jumping to its adjust step if necessary). */
    public void selectAngle(int wheel, int angle) {
        if (busy) return;
        if (!session.isMeasured()) {
            toast("Begin an alignment first.");
            return;
        }
        if (!step.isAdjust() || !VehicleView.containsTarget(step, wheel, angle)) {
            ProcedureStep owner = wheel >= 2 ? ProcedureStep.ADJUST_REAR
                    : angle == WheelSensor.TOE ? ProcedureStep.ADJUST_FRONT_TOE : ProcedureStep.ADJUST_FRONT_CAMBER;
            step = owner;
            preparePhase();
        }
        for (int i = 0; i < step.targets.size(); i++) {
            int[] t = step.targets.get(i);
            if (t[0] == wheel && t[1] == angle) {
                session.sensors[wheel].unlock(angle);
                activeIdx = i;
                phaseCompleteShown = false;
            }
        }
        updateChrome();
    }

    private void adjust(double delta) {
        int[] t = activeTarget();
        if (t == null) {
            toast("This step is complete — press F4 to continue, or click a value to re-adjust it.");
            return;
        }
        WheelSensor s = session.sensors[t[0]];
        if (prefs.autoAdvance) {
            if (s.adjustAndCheck(t[1], delta)) {
                vehicleView.flash(t[0], t[1]);
                int next = firstUnlocked(activeIdx + 1);
                if (next < 0) onPhaseComplete();
                else activeIdx = next;
            }
        } else {
            s.adjust(t[1], delta);
            if (firstUnlocked(0) < 0 && !phaseCompleteShown) {
                phaseCompleteShown = true;
                vehicleView.showBanner("✔  " + step.panelLabel + " — in spec", true);
            }
        }
        updateChrome();
    }

    private void nextTarget() {
        if (!step.isAdjust()) return;
        int n = step.targets.size();
        activeIdx = activeIdx < 0 ? 0 : (activeIdx + 1) % n;
        int[] t = step.targets.get(activeIdx);
        session.sensors[t[0]].unlock(t[1]);
        phaseCompleteShown = false;
        updateChrome();
    }

    private void finishJob() {
        if (!session.hasAfter()) session.captureAfter();
        AlignOrder o = session.order();
        boolean ok = session.allInSpec();
        o.setResult(ok ? "OK" : "NOT_OK");
        o.setStatus(AlignOrder.Status.COMPLETE);
        homeView.refreshTable();
        step = ProcedureStep.PRINT;
        activeIdx = -1;
        Path saved = saveReport(ReportFactory.Type.ANALYSIS);
        if (o.fromNetman()) sendResultToNetman();
        else toast("Demo order — report saved" + (saved != null ? " to " + saved.getFileName() : "") + ".");
        updateChrome();
        showReport(ReportFactory.Type.ANALYSIS);
    }

    private void nextVehicle() {
        session.clear();
        step = ProcedureStep.NO_VEHICLE;
        activeIdx = -1;
        homeView.refreshTable();
        showView(View.HOME);
    }

    // =====================================================================================
    // Measuring overlay, toast
    // =====================================================================================

    private void runMeasuring(String title, String[] stages, Runnable done) {
        busy = true;
        updateChrome();
        Label t = new Label(title);
        t.getStyleClass().add("measure-title");
        Label sub = new Label(stages[0]);
        sub.getStyleClass().add("measure-sub");
        ProgressBar bar = new ProgressBar(0);
        bar.setPrefWidth(420);
        VBox panel = new VBox(14, t, sub, bar);
        panel.setId("measure-overlay");
        panel.getStyleClass().add("measure-panel");
        panel.setAlignment(Pos.CENTER);
        panel.setMaxSize(520, 180);
        overlayLayer.getChildren().add(0, panel);

        double total = 2.4;
        Timeline tl = new Timeline();
        int steps = 24;
        for (int i = 1; i <= steps; i++) {
            final int k = i;
            tl.getKeyFrames().add(new KeyFrame(Duration.seconds(total * i / steps), e -> {
                bar.setProgress((double) k / steps);
                sub.setText(stages[Math.min(stages.length - 1, (k - 1) * stages.length / steps)]);
            }));
        }
        tl.setOnFinished(e -> {
            overlayLayer.getChildren().remove(panel);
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
        FadeTransition in = new FadeTransition(Duration.millis(180), toast);
        in.setToValue(1);
        FadeTransition out = new FadeTransition(Duration.millis(400), toast);
        out.setToValue(0);
        toastAnim = new SequentialTransition(in, new PauseTransition(Duration.millis(2600)), out);
        toastAnim.setOnFinished(e -> toast.setVisible(false));
        toastAnim.play();
    }

    public String lastToast() { return toast.getText(); }

    // =====================================================================================
    // Toolbar actions
    // =====================================================================================

    public void showVehicleSelection() {
        Stage d = dialogStage("Vehicle Selection");
        ListView<VehicleSpec> list = new ListView<>(FXCollections.observableArrayList(VehicleSpec.PRESETS));
        list.setId("vehicle-list");
        list.setPrefSize(460, 300);
        list.getSelectionModel().select(session.spec());
        Label info = new Label(session.isLoaded()
                ? "Applies the selected specification to order #" + session.order().orderNo() + "."
                : "No vehicle on the rack — a demo job is started with the selected vehicle.");
        info.setWrapText(true);
        Button apply = new Button(session.isLoaded() ? "Apply Specification" : "Start Demo Job");
        apply.setId("vehicle-apply");
        apply.setDefaultButton(true);
        Button cancel = new Button("Cancel");
        cancel.setId("vehicle-cancel");
        cancel.setCancelButton(true);
        cancel.setOnAction(e -> d.close());
        apply.setOnAction(e -> {
            VehicleSpec sp = list.getSelectionModel().getSelectedItem();
            d.close();
            if (sp == null) return;
            if (session.isLoaded()) {
                session.applySpec(sp);
                if (step.isAdjust()) preparePhase();
                toast("Specification set: " + sp.displayName());
                updateChrome();
            } else {
                AlignOrder demo = newDemoOrder(sp);
                orders.add(demo);
                homeView.select(demo);
                beginAlignment(demo);
            }
        });
        list.setOnMouseClicked(e -> { if (e.getClickCount() == 2) apply.fire(); });
        HBox buttons = new HBox(10, cancel, apply);
        buttons.setAlignment(Pos.CENTER_RIGHT);
        VBox box = new VBox(12, new Label("Select vehicle make / model / year:"), list, info, buttons);
        box.setPadding(new Insets(16));
        showDialog(d, box);
    }

    private void showToolsMenu() {
        Button b = toolbarButtons.get("tb-tools");
        toolsMenu.show(b, Side.LEFT, 0, 0);
    }

    ContextMenu toolsMenu() { return toolsMenu; }

    private void runTool(String what, String result) {
        if (busy) return;
        runMeasuring(what, new String[]{what + "…"}, () -> {
            toast(result);
        });
    }

    public void runCompensation() {
        if (busy) return;
        if (!session.isLoaded()) {
            toast("Mount the targets and begin an alignment first.");
            return;
        }
        runMeasuring("Rolling compensation", new String[]{"Roll the vehicle back…", "Roll the vehicle forward…"}, () -> {
            if (!session.hasBefore()) session.captureBefore();
            toast("Rolling compensation complete — all targets compensated.");
        });
    }

    public void calibrationCheck() {
        if (busy) return;
        runMeasuring("Calibration check", new String[]{"Checking camera calibration…"},
                () -> toast("Calibration check passed — all 4 cameras within tolerance."));
    }

    private void showAbout() {
        Alert a = new Alert(Alert.AlertType.INFORMATION);
        a.setTitle("About WorkshopNet Aligner");
        a.setHeaderText("WorkshopNet Aligner — ExpressAlign® station");
        a.setContentText("Workshop-Net compatible wheel alignment station.\n\n"
                + "NETMAN: " + netmanAddress() + (netmanOnline ? "  (online)" : "  (offline)") + "\n"
                + "Station DLOC: " + prefs.dLoc + "\n"
                + "Orders in queue: " + orders.size() + "\n\n"
                + "Press F1 or the ? button for keyboard help.");
        owned(a);
        a.show();
    }

    public void showHelp() {
        Alert a = new Alert(Alert.AlertType.INFORMATION);
        a.setTitle("Help");
        a.setHeaderText("ExpressAlign® procedure and keys");
        a.getDialogPane().setPrefWidth(720);
        a.setContentText("""
                1. Home: select a work order from the DMS and press F4 (Begin Alignment).
                2. Rolling compensation measures the vehicle ("before" values).
                3. F4 walks through the ExpressAlign® procedure:
                    Adjust Rear Camber & Toe → Adjust Front Camber → Adjust Front Toe →
                    Show Vehicle Measurements → Check With ExpressAlign® → Print.
                4. Print saves the report and sends the result (StoreResult) to the DMS.

                Keys during adjustment:
                    ↑ / ↓  coarse adjust          ← / →  fine adjust
                    Tab   next angle                click a value to select it
                    F4    continue procedure        F1    this help

                Left cards: Vehicle View, English Measurements, Bar Graphs, Cross & Total Toe.
                Right toolbar: Home, Vehicle selection, Specifications, Sensors, Tools,
                Report, Print, Preferences, About, Front / Rear axle adjustment.""");
        owned(a);
        a.show();
    }

    // =====================================================================================
    // Preferences
    // =====================================================================================

    public void showPreferencesDialog() {
        Stage d = dialogStage("ExpressAlign® Preferences");
        TextField coarse = new TextField(String.valueOf(prefs.coarseStep));
        TextField fine = new TextField(String.valueOf(prefs.fineStep));
        CheckBox auto = new CheckBox("Lock angle and advance automatically when in spec");
        auto.setSelected(prefs.autoAdvance);
        CheckBox sw = new CheckBox("Switch to Vehicle View when an adjustment step starts");
        sw.setSelected(prefs.autoSwitchView);
        TextField host = new TextField(prefs.host);
        TextField port = new TextField(String.valueOf(prefs.port));
        TextField dloc = new TextField(prefs.dLoc);
        TextField poll = new TextField(String.valueOf(prefs.pollSeconds));
        TextField shop = new TextField(prefs.shopName);
        TextField tech = new TextField(prefs.technician);
        coarse.setId("prefs-coarse");
        host.setId("prefs-host");

        GridPane g = new GridPane();
        g.setHgap(12);
        g.setVgap(10);
        int r = 0;
        g.addRow(r++, sectionLabel("Adjustment"));
        g.addRow(r++, new Label("Coarse step (↑/↓)"), coarse);
        g.addRow(r++, new Label("Fine step (←/→)"), fine);
        g.add(auto, 0, r++, 2, 1);
        g.add(sw, 0, r++, 2, 1);
        g.addRow(r++, sectionLabel("NETMAN connection"));
        g.addRow(r++, new Label("Host"), host);
        g.addRow(r++, new Label("Port"), port);
        g.addRow(r++, new Label("Station DLOC"), dloc);
        g.addRow(r++, new Label("Poll interval (s)"), poll);
        g.addRow(r++, sectionLabel("Printout"));
        g.addRow(r++, new Label("Shop name"), shop);
        g.addRow(r++, new Label("Technician"), tech);

        Label error = new Label();
        error.setStyle("-fx-text-fill: #c62828;");
        Button ok = new Button("OK");
        ok.setId("prefs-ok");
        ok.setDefaultButton(true);
        Button cancel = new Button("Cancel");
        cancel.setId("prefs-cancel");
        cancel.setCancelButton(true);
        cancel.setOnAction(e -> d.close());
        ok.setOnAction(e -> {
            try {
                double c = Double.parseDouble(coarse.getText().trim().replace(',', '.'));
                double f = Double.parseDouble(fine.getText().trim().replace(',', '.'));
                int p = Integer.parseInt(port.getText().trim());
                int ps = Integer.parseInt(poll.getText().trim());
                if (c <= 0 || f <= 0 || c > 1 || f > 1) throw new IllegalArgumentException("Steps must be between 0 and 1.");
                if (ps < 1) throw new IllegalArgumentException("Poll interval must be at least 1 second.");
                boolean connChanged = !host.getText().trim().equals(prefs.host) || p != prefs.port
                        || !dloc.getText().trim().equals(prefs.dLoc) || ps != prefs.pollSeconds;
                prefs.coarseStep = c;
                prefs.fineStep = f;
                prefs.autoAdvance = auto.isSelected();
                prefs.autoSwitchView = sw.isSelected();
                prefs.host = host.getText().trim();
                prefs.port = p;
                prefs.dLoc = dloc.getText().trim();
                prefs.pollSeconds = ps;
                prefs.shopName = shop.getText().trim();
                prefs.technician = tech.getText().trim();
                prefs.save();
                if (connChanged) {
                    configureConnection();
                    if (poller != null) schedulePolling();
                }
                d.close();
                toast("Preferences saved.");
            } catch (NumberFormatException ex) {
                error.setText("Please enter valid numbers.");
            } catch (IllegalArgumentException ex) {
                error.setText(ex.getMessage());
            }
        });
        HBox buttons = new HBox(10, error, new Region(), cancel, ok);
        HBox.setHgrow(buttons.getChildren().get(1), Priority.ALWAYS);
        buttons.setAlignment(Pos.CENTER_RIGHT);
        VBox box = new VBox(14, g, buttons);
        box.setPadding(new Insets(16));
        box.setPrefWidth(520);
        showDialog(d, box);
    }

    private Label sectionLabel(String s) {
        Label l = new Label(s);
        l.getStyleClass().add("dialog-section");
        return l;
    }

    public AlignerPrefs prefs() { return prefs; }

    // =====================================================================================
    // Reports & printing
    // =====================================================================================

    public void showReport(ReportFactory.Type type) {
        if (!session.isLoaded() || !session.hasBefore()) {
            toast("No measurements yet — begin an alignment first.");
            return;
        }
        VBox page = ReportFactory.buildNode(session, type, prefs);
        Stage d = dialogStage(ReportFactory.title(type) + " — #" + session.order().orderNo());
        d.initModality(Modality.NONE);
        ScrollPane sp = new ScrollPane(page);
        sp.setFitToWidth(true);
        sp.setPrefSize(860, 640);
        sp.getStyleClass().add("report-scroll");
        Button print = new Button("Print");
        print.setId("report-print");
        print.setOnAction(e -> printNode(page));
        Button save = new Button("Save HTML");
        save.setId("report-save");
        save.setOnAction(e -> {
            Path p = saveReport(type);
            if (p != null) {
                toast("Saved " + p);
                if (hostServices != null) hostServices.showDocument(p.toUri().toString());
            }
        });
        Button close = new Button("Close");
        close.setId("report-close");
        close.setCancelButton(true);
        close.setOnAction(e -> d.close());
        HBox buttons = new HBox(10, print, save, new Region(), close);
        HBox.setHgrow(buttons.getChildren().get(2), Priority.ALWAYS);
        buttons.setPadding(new Insets(10, 14, 12, 14));
        BorderPane bp = new BorderPane(sp);
        bp.setBottom(buttons);
        showDialog(d, bp);
    }

    private Path saveReport(ReportFactory.Type type) {
        try {
            Path dir = Path.of(System.getProperty("user.home"), "WorkshopNetAligner", "reports");
            Files.createDirectories(dir);
            String name = (session.order() != null ? session.order().orderNo() : "report") + "_"
                    + (type == ReportFactory.Type.SYMPTOM ? "symptom" : "alignment") + "_" + LocalDateTime.now().format(FILE_TS) + ".html";
            Path p = dir.resolve(name);
            Files.writeString(p, ReportFactory.buildHtml(session, type, prefs), StandardCharsets.UTF_8);
            return p;
        } catch (IOException e) {
            toast("Could not save report: " + e.getMessage());
            return null;
        }
    }

    private void printCurrentView() {
        printNode(viewHolder);
    }

    private void printNode(Node node) {
        if (com.workshopnet.Demo.blocked("Printing")) return;
        Printer printer = selectedPrinter != null ? selectedPrinter : Printer.getDefaultPrinter();
        if (printer == null) {
            toast("No printer installed — use \"Save HTML\" in the report window.");
            return;
        }
        PrinterJob job = PrinterJob.createPrinterJob(printer);
        if (job == null) {
            toast("Printer is not available.");
            return;
        }
        if (!job.showPrintDialog(stage)) {
            job.cancelJob();
            return;
        }
        SnapshotParameters sp = new SnapshotParameters();
        WritableImage img = node.snapshot(sp, null);
        ImageView iv = new ImageView(img);
        PageLayout pl = job.getJobSettings().getPageLayout();
        iv.setPreserveRatio(true);
        iv.setFitWidth(pl.getPrintableWidth());
        iv.setFitHeight(pl.getPrintableHeight());
        boolean ok = job.printPage(iv);
        if (ok) {
            job.endJob();
            toast("Sent to printer " + printer.getName() + ".");
        } else {
            toast("Printing failed.");
        }
    }

    private void choosePrinter() {
        List<Printer> all = new ArrayList<>(Printer.getAllPrinters());
        if (all.isEmpty()) {
            toast("No printer installed — reports are saved as HTML in ~/WorkshopNetAligner/reports.");
            updatePrinterLed();
            return;
        }
        Printer current = selectedPrinter != null ? selectedPrinter : Printer.getDefaultPrinter();
        List<String> names = all.stream().map(Printer::getName).toList();
        ChoiceDialog<String> cd = new ChoiceDialog<>(current != null ? current.getName() : names.getFirst(), names);
        cd.setTitle("Printer");
        cd.setHeaderText("Select the printer for reports");
        owned(cd);
        cd.setOnHidden(e -> {
            String n = cd.getResult();
            if (n != null) all.stream().filter(p -> p.getName().equals(n)).findFirst().ifPresent(p -> {
                selectedPrinter = p;
                toast("Printer: " + p.getName());
            });
            updatePrinterLed();
        });
        cd.show();
    }

    private void updatePrinterLed() {
        boolean has = selectedPrinter != null || Printer.getDefaultPrinter() != null;
        printerLed.getStyleClass().removeAll("printer-led-on", "printer-led-off");
        printerLed.getStyleClass().add(has ? "printer-led-on" : "printer-led-off");
    }

    // =====================================================================================
    // Dialog helpers
    // =====================================================================================

    private Stage dialogStage(String title) {
        Stage d = new Stage();
        d.setTitle(title);
        if (stage != null) {
            d.initOwner(stage);
            d.initModality(Modality.WINDOW_MODAL);
        }
        return d;
    }

    private void showDialog(Stage d, javafx.scene.Parent content) {
        Scene sc = new Scene(content);
        if (root.getScene() != null) sc.getStylesheets().addAll(root.getScene().getStylesheets());
        content.getStyleClass().add("dialog-root");
        d.setScene(sc);
        d.show();
    }

    private void owned(javafx.scene.control.Dialog<?> dlg) {
        if (stage != null) dlg.initOwner(stage);
        if (root.getScene() != null) dlg.getDialogPane().getStylesheets().addAll(root.getScene().getStylesheets());
    }

    // =====================================================================================
    // Keys
    // =====================================================================================

    /** Returns true if the key was handled (and must be consumed). */
    public boolean handleKey(KeyEvent e) {
        KeyCode c = e.getCode();
        if (c == KeyCode.F4) { greenAction(); return true; }
        if (c == KeyCode.F1) { showHelp(); return true; }
        if (busy || !step.isAdjust()) return false;
        switch (c) {
            case UP -> adjust(prefs.coarseStep);
            case DOWN -> adjust(-prefs.coarseStep);
            case RIGHT -> adjust(prefs.fineStep);
            case LEFT -> adjust(-prefs.fineStep);
            case TAB -> nextTarget();
            default -> { return false; }
        }
        return true;
    }

    // =====================================================================================
    // Render loop
    // =====================================================================================

    private void startRenderLoop() {
        renderLoop = new AnimationTimer() {
            @Override
            public void handle(long now) {
                if (now - lastRefresh < 33_000_000L) return;
                lastRefresh = now;
                views.get(currentView).refresh(now);
            }
        };
        renderLoop.start();
    }

    // =====================================================================================
    // Orders / NETMAN
    // =====================================================================================

    public void addDemoOrder(boolean select) {
        AlignOrder o = newDemoOrder(VehicleSpec.PRESETS.getFirst());
        orders.add(o);
        if (select) homeView.select(o);
        toast("Demo order #" + o.orderNo() + " added — press F4 to begin.");
        updateChrome();
    }

    private AlignOrder newDemoOrder(VehicleSpec sp) {
        int n = 1;
        String no;
        do { no = "DEMO" + String.format("%03d", n++); } while (knownOrderNos.contains(no));
        knownOrderNos.add(no);
        return new AlignOrder(no, sp.make() + " " + sp.model(), "AA BB " + (1000 + n), "Demo Customer",
                "1C4RJFBG0LC1" + String.format("%05d", n), false);
    }

    private void configureConnection() {
        connectionConfig = new ConnectionConfig();
        connectionConfig.setNetmanHost(prefs.host);
        connectionConfig.setNetmanPort(prefs.port);
        connectionConfig.setDLoc(prefs.dLoc);
        client = new WorkshopNetClient(connectionConfig);
        xmlBuilder = new WorkshopNetXmlBuilder(connectionConfig);
    }

    public String netmanAddress() { return prefs.host + ":" + prefs.port; }
    public boolean isNetmanOnline() { return netmanOnline; }

    public void startPolling() {
        poller = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "netman-poller");
            t.setDaemon(true);
            return t;
        });
        schedulePolling();
    }

    private void schedulePolling() {
        if (pollTask != null) pollTask.cancel(false);
        pollTask = poller.scheduleWithFixedDelay(() -> pollNetman(false), 1, prefs.pollSeconds, TimeUnit.SECONDS);
        sync.watchEvents(() -> poller.execute(() -> pollNetman(false)));
    }

    public void refreshOrders() {
        toast("Refreshing work orders from NETMAN " + netmanAddress() + "…");
        Thread t = new Thread(() -> pollNetman(true), "netman-refresh");
        t.setDaemon(true);
        t.start();
    }

    private void pollNetman(boolean report) {
        try {
            sync.heartbeat("WorkshopNet Aligner");
            StationSync.Snapshot snap = sync.fetch();
            netmanOnline = true;
            Platform.runLater(() -> {
                List<AlignOrder> fresh = new ArrayList<>();
                for (AlignOrder o : snap.available()) if (knownOrderNos.add(o.orderNo())) fresh.add(o);
                List<AlignOrder> gone = new ArrayList<>();
                for (AlignOrder o : orders) {
                    if (!o.fromNetman() || o.status() != AlignOrder.Status.NEW) continue;
                    if (session.isLoaded() && session.order() == o) continue;
                    if (snap.takenBy().containsKey(o.orderNo()) || snap.closed().contains(o.orderNo())) gone.add(o);
                }
                orders.removeAll(gone);
                for (AlignOrder o : gone) knownOrderNos.remove(o.orderNo());
                orders.addAll(fresh);
                if (!gone.isEmpty()) {
                    String by = snap.takenBy().get(gone.getFirst().orderNo());
                    toast("Order #" + gone.getFirst().orderNo() + (by != null ? " taken into work by " + by : " closed")
                            + " — removed from the list.");
                    homeView.refreshTable();
                } else if (!fresh.isEmpty()) {
                    homeView.selectFirstOpenIfNone();
                    toast(fresh.size() + " new alignment order(s) received from DMS.");
                } else if (report) {
                    toast("No new alignment orders.");
                }
                updateChrome();
            });
        } catch (Exception e) {
            netmanOnline = false;
            if (report) Platform.runLater(() -> toast("NETMAN not reachable at " + netmanAddress() + "."));
        }
    }

    private void sendStatusToNetman(AlignOrder o, OrderStatus status) {
        if (!o.fromNetman()) return;
        Thread t = new Thread(() -> {
            try {
                client.sendRequest(xmlBuilder.buildUpdateOrderStatusRequest(o.orderNo(), sync.positionOf(o.orderNo()), status));
            } catch (Exception e) {
                System.err.println("NETMAN status update failed: " + e.getMessage());
            }
        }, "netman-status");
        t.setDaemon(true);
        t.start();
    }

    private void sendResultToNetman() {
        String xml = buildResultXml();
        String orderNo = session.order().orderNo();
        Thread t = new Thread(() -> {
            try {
                String response = client.sendRequest(xml);
                boolean stored = response != null && response.contains("Stored");
                Platform.runLater(() -> toast(stored ? "Result for order #" + orderNo + " sent to DMS."
                        : "Result sent to DMS for order #" + orderNo + "."));
            } catch (Exception e) {
                Platform.runLater(() -> toast("Could not send result to NETMAN: " + e.getMessage()));
            }
        }, "netman-result");
        t.setDaemon(true);
        t.start();
    }

    private String buildResultXml() {
        String id = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"));
        boolean allOk = session.allInSpec();
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<MESSAGE DTD=\"XMLMSG\" VERSION=\"1.4.0.0\"><COMMAND>"
                + "<REQUEST NAME=\"StoreResult\" DTD=\"WorkshopOrder\" VERSION=\"1.4.1.0\" ID=\"" + id + "\">"
                + "<PARAM NAME=\"ORDER_NO\" VALUE=\"" + session.order().orderNo() + "\"/>"
                + "<PARAM NAME=\"POSITION\" VALUE=\"" + sync.positionOf(session.order().orderNo()) + "\"/>"
                + "<PARAM NAME=\"DID\" VALUE=\"AWNTXWA000\"/>"
                + "<PARAM NAME=\"DLOC\" VALUE=\"" + prefs.dLoc + "\"/>"
                + "<PARAM NAME=\"RESULT\" VALUE=\"" + (allOk ? "OK" : "NOT_OK") + "\"/>"
                + "<DATA>" + ResultPayload.build(session, prefs, "Hofmann geoliner 650") + "</DATA>"
                + "</REQUEST></COMMAND></MESSAGE>";
    }

    // =====================================================================================
    // Window / lifecycle
    // =====================================================================================

    public void attach(Stage stage, HostServices hs) {
        this.stage = stage;
        this.hostServices = hs;
    }

    private boolean windowMaximized;
    private final double[] restoreBounds = new double[4];

    /** Maximize / restore to the visual bounds of the current screen (works for the undecorated stage on all OSes). */
    private void toggleMaximize() {
        if (stage == null) return;
        if (windowMaximized) {
            stage.setX(restoreBounds[0]);
            stage.setY(restoreBounds[1]);
            stage.setWidth(restoreBounds[2]);
            stage.setHeight(restoreBounds[3]);
            windowMaximized = false;
        } else {
            restoreBounds[0] = stage.getX();
            restoreBounds[1] = stage.getY();
            restoreBounds[2] = stage.getWidth();
            restoreBounds[3] = stage.getHeight();
            var screens = javafx.stage.Screen.getScreensForRectangle(stage.getX(), stage.getY(), stage.getWidth(), stage.getHeight());
            var vb = (screens.isEmpty() ? javafx.stage.Screen.getPrimary() : screens.getFirst()).getVisualBounds();
            stage.setX(vb.getMinX());
            stage.setY(vb.getMinY());
            stage.setWidth(vb.getWidth());
            stage.setHeight(vb.getHeight());
            windowMaximized = true;
        }
    }

    public boolean isWindowMaximized() { return windowMaximized; }

    private void requestClose() {
        if (stage == null) return;
        if (session.isLoaded() && step != ProcedureStep.PRINT && session.isMeasured()) {
            Alert a = new Alert(Alert.AlertType.CONFIRMATION, "An alignment is in progress. Close the aligner anyway?",
                    ButtonType.YES, ButtonType.NO);
            a.setHeaderText("Close WorkshopNet Aligner");
            owned(a);
            a.setOnHidden(e -> { if (a.getResult() == ButtonType.YES) stage.close(); });
            a.show();
        } else {
            stage.close();
        }
    }

    public void shutdown() {
        sync.stop();
        Thread lo = new Thread(sync::logout, "netman-logout");
        lo.start();
        try { lo.join(1500); } catch (InterruptedException ignored) { }
        if (renderLoop != null) renderLoop.stop();
        if (poller != null) poller.shutdownNow();
        for (Window w : new ArrayList<>(Window.getWindows())) if (w != stage && w instanceof Stage s) s.close();
    }

    void selectionChanged() { updateChrome(); }

    // accessors used by the views
    public AlignmentSession session() { return session; }
    public ProcedureStep step() { return step; }
    public boolean isBusy() { return busy; }
    public BorderPane getRoot() { return root; }
    ObservableList<AlignOrder> orders() { return orders; }
    HomeView homeView() { return homeView; }
}
