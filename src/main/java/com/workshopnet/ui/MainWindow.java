package com.workshopnet.ui;

import com.workshopnet.model.NetEvent;
import com.workshopnet.model.Order;
import com.workshopnet.service.WorkshopNetService;
import com.workshopnet.ui.controllers.*;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.scene.shape.Circle;
import javafx.util.Duration;

import java.util.LinkedHashMap;
import java.util.Map;

public class MainWindow implements Navigator {

    private final BorderPane root = new BorderPane();
    private final WorkshopNetService service;
    private final LiveData live;
    private final Notifier notifier = new Notifier();
    private final StackPane contentArea = new StackPane();
    private final Label connectionStatus = new Label("Disconnected");
    private final Circle statusDot = new Circle(6, Color.RED);
    private final Button connectBtn = new Button("Connect");
    private final Label liveChip = new Label("Live updates off");
    private final Label bellBadge = new Label();
    private final Label eventsStatus = new Label("NETMAN events: not connected");
    private final Label ordersBadge = new Label();
    private final Map<String, Button> navButtons = new LinkedHashMap<>();
    private final Map<String, Node> views = new LinkedHashMap<>();
    private final VBox sidebar = new VBox(5);

    private final OrderDashboardController dashboardController;
    private final VehicleLookupController lookupController;
    private final NewOrderController newOrderController;
    private final ReportsController reportsController;
    private final EquipmentController equipmentController;
    private final SettingsController settingsController;
    private final ActivityLogController activityController;

    public MainWindow(WorkshopNetService service) {
        this.service = service;
        this.live = new LiveData(service);

        dashboardController = new OrderDashboardController(live, notifier, this);
        lookupController = new VehicleLookupController(live, notifier, this);
        newOrderController = new NewOrderController(live, notifier, this);
        reportsController = new ReportsController(live, notifier);
        equipmentController = new EquipmentController(live, notifier, this);
        settingsController = new SettingsController(service, notifier, this::connect);
        activityController = new ActivityLogController(live, notifier, this);

        views.put("dash", dashboardController.getView());
        views.put("veh", lookupController.getView());
        views.put("new", newOrderController.getView());
        views.put("rep", reportsController.getView());
        views.put("eq", equipmentController.getView());
        views.put("set", settingsController.getView());
        views.put("act", activityController.getView());

        buildUI();
        wireEvents();
        showPage("dash");

        if (service.getFlag("connect_on_start", true)) Platform.runLater(this::connect);
        int fallback = 30;
        try { fallback = Integer.parseInt(service.getSetting("fallback_refresh", "30")); } catch (Exception ignored) { }
        Timeline t = new Timeline(new KeyFrame(Duration.seconds(Math.max(5, fallback)), e -> {
            if (service.isConnected() && (!service.isLive() || !service.getFlag("event_stream", true))) live.refreshAll();
            else if (service.isConnected()) live.refreshStations();
        }));
        t.setCycleCount(Timeline.INDEFINITE);
        t.play();
    }

    private void buildUI() {
        contentArea.setPadding(new Insets(20));
        ScrollPane scroll = new ScrollPane(contentArea);
        scroll.setFitToWidth(true);
        scroll.getStyleClass().add("content-scroll");
        StackPane center = new StackPane(scroll, notifier.layer());
        StackPane.setAlignment(notifier.layer(), Pos.TOP_RIGHT);

        root.setTop(buildTopBar());
        root.setLeft(buildSidebar());
        root.setCenter(center);
        root.setBottom(buildStatusBar());
    }

    private HBox buildTopBar() {
        HBox topBar = new HBox(15);
        topBar.setAlignment(Pos.CENTER_LEFT);
        topBar.setPadding(new Insets(10, 20, 10, 20));
        topBar.getStyleClass().add("top-bar");

        Label logo = new Label("WorkshopNet Manager");
        logo.getStyleClass().add("logo-text");
        logo.setStyle("-fx-font-size: 20px; -fx-font-weight: bold;");

        liveChip.getStyleClass().addAll("live-chip", "live-off");
        connectionStatus.getStyleClass().add("muted");
        connectBtn.getStyleClass().add("accent");
        connectBtn.setOnAction(e -> connect());

        Button refreshBtn = new Button("Refresh");
        refreshBtn.setOnAction(e -> live.refreshAll());

        Button bell = new Button("🔔");
        bell.getStyleClass().add("bell");
        bellBadge.getStyleClass().add("bell-badge");
        bellBadge.setVisible(false);
        StackPane bellBox = new StackPane(bell, bellBadge);
        StackPane.setAlignment(bellBadge, Pos.TOP_RIGHT);
        bellBadge.setTranslateX(6);
        bellBadge.setTranslateY(-6);
        notifier.unreadProperty().addListener((o, a, n) -> {
            bellBadge.setText(String.valueOf(n.intValue()));
            bellBadge.setVisible(n.intValue() > 0);
        });
        bell.setOnAction(e -> {
            ContextMenu menu = new ContextMenu();
            if (notifier.history().isEmpty()) menu.getItems().add(new MenuItem("No notifications yet"));
            notifier.history().stream().limit(12).forEach(n -> {
                MenuItem mi = new MenuItem(n.time() + "   " + n.title());
                mi.setOnAction(ev -> {
                    String no = extractOrderNo(n.title());
                    if (no != null) showOrder(no);
                });
                menu.getItems().add(mi);
            });
            menu.show(bell, javafx.geometry.Side.BOTTOM, 0, 4);
            notifier.markRead();
        });

        ProgressIndicator spin = new ProgressIndicator();
        spin.setPrefSize(18, 18);
        spin.setMaxSize(18, 18);
        spin.getStyleClass().add("top-spinner");
        Label spinText = Ui.muted("Loading…");
        HBox spinBox = new HBox(6, spin, spinText);
        spinBox.setAlignment(Pos.CENTER_LEFT);
        spinBox.visibleProperty().bind(live.busyProperty().greaterThan(0));
        spinBox.managedProperty().bind(spinBox.visibleProperty());
        topBar.getChildren().addAll(logo, Ui.spacer(), spinBox, liveChip, statusDot, connectionStatus, connectBtn, refreshBtn, bellBox);
        return topBar;
    }

    private static String extractOrderNo(String title) {
        var m = java.util.regex.Pattern.compile("Order (\\S+)").matcher(title);
        return m.find() ? m.group(1) : null;
    }

    private VBox buildSidebar() {
        sidebar.setPrefWidth(220);
        sidebar.setMinWidth(220);
        sidebar.setPadding(new Insets(10));
        sidebar.getStyleClass().add("sidebar");

        Label navLabel = new Label("NAVIGATION");
        navLabel.getStyleClass().add("nav-group");
        Label adminLabel = new Label("ADMIN");
        adminLabel.getStyleClass().add("nav-group");
        adminLabel.setPadding(new Insets(20, 10, 5, 10));

        ordersBadge.getStyleClass().add("nav-badge");
        ordersBadge.setVisible(false);
        sidebar.getChildren().add(navLabel);
        addNav("dash", "Orders Dashboard", ordersBadge);
        addNav("veh", "Vehicle / VIN Lookup", null);
        addNav("new", "New Order", null);
        addNav("rep", "Reports", null);
        addNav("eq", "Equipment", null);
        sidebar.getChildren().add(adminLabel);
        addNav("set", "Settings", null);
        addNav("act", "Activity Log", null);

        live.onOrders(() -> {
            long n = live.orders().stream().filter(o -> o.getStatus() == com.workshopnet.model.OrderStatus.NEW).count();
            ordersBadge.setText(String.valueOf(n));
            ordersBadge.setVisible(n > 0);
        });
        return sidebar;
    }

    private void addNav(String key, String text, Label badge) {
        Button btn = new Button();
        Label l = new Label(text);
        HBox g = new HBox(8, l, Ui.spacer());
        if (badge != null) g.getChildren().add(badge);
        g.setAlignment(Pos.CENTER_LEFT);
        g.setMaxWidth(Double.MAX_VALUE);
        btn.setGraphic(g);
        btn.setMaxWidth(Double.MAX_VALUE);
        btn.setAlignment(Pos.CENTER_LEFT);
        btn.getStyleClass().add("nav-button");
        btn.setOnAction(e -> showPage(key));
        HBox.setHgrow(g, Priority.ALWAYS);
        navButtons.put(key, btn);
        sidebar.getChildren().add(btn);
    }

    private HBox buildStatusBar() {
        HBox statusBar = new HBox(20);
        statusBar.setAlignment(Pos.CENTER_LEFT);
        statusBar.setPadding(new Insets(5, 15, 5, 15));
        statusBar.getStyleClass().add("status-bar");
        var cfg = service.getConfig();
        Label version = new Label("v2.7.2");
        version.setStyle("-fx-text-fill: #666;");
        eventsStatus.getStyleClass().add("muted");
        statusBar.getChildren().addAll(new Label("Dealer: " + cfg.getDealer()), new Label("Brand: " + cfg.getBrandId()),
                new Label("Country: " + cfg.getCountryCode()), new Label("DLoc: " + cfg.getDLoc()), eventsStatus,
                Ui.spacer(), version);
        return statusBar;
    }

    private void wireEvents() {
        service.addLiveListener(on -> Platform.runLater(() -> {
            liveChip.getStyleClass().removeAll("live-on", "live-off");
            liveChip.getStyleClass().add(on ? "live-on" : "live-off");
            liveChip.setText(on ? "● Live · event #" + Math.max(0, service.getLastEventSeq()) : "○ Live updates off");
            eventsStatus.setText(on ? "NETMAN events: live" : "NETMAN events: reconnecting…");
            if (on) live.refreshAll();
        }));
        service.addEventListener(e -> Platform.runLater(() -> onEvent(e)));
    }

    private void onEvent(NetEvent e) {
        liveChip.setText("● Live · event #" + e.seq());
        eventsStatus.setText("NETMAN events: live (last " + e.clock() + ")");
        if (e.touchesOrders()) {
            if (e.orderNo() != null) live.refreshOrder(e.orderNo());
            else live.refreshOrders();
        }
        switch (e.type()) {
            case "CLAIMED", "RELEASED", "ONLINE", "OFFLINE" -> live.refreshStations();
            case "RESULT" -> { live.refreshStations(); live.refreshResults(); }
            default -> { }
        }
        String model = live.equipment(e.dLoc()).map(x -> " " + x.model()).orElse("");
        switch (e.type()) {
            case "CLAIMED" -> {
                if (service.getFlag("notify_claimed", true)) {
                    notifier.success("Order " + e.orderNo() + " taken into work",
                            Icons.name(e.dId()) + " · pos " + e.position() + " · " + e.dLoc() + model
                                    + "\nNew → Active · removed from the other stations");
                }
            }
            case "RESULT" -> {
                boolean ok = "OK".equalsIgnoreCase(e.details());
                if (ok && service.getFlag("notify_result", true)) {
                    notifier.success("Order " + e.orderNo() + " · result OK", Icons.name(e.dId()) + " · " + e.dLoc() + model);
                } else if (!ok && service.getFlag("notify_not_ok", true)) {
                    notifier.show(Notifier.Kind.ERROR, "Order " + e.orderNo() + " · result Not OK",
                            Icons.name(e.dId()) + " · " + e.dLoc() + model, service.getFlag("not_ok_sticky", true));
                }
            }
            case "OFFLINE" -> {
                if (service.getFlag("notify_offline", true)) notifier.warn("Equipment offline", e.dLoc() + model + " · " + e.details());
            }
            case "ONLINE" -> {
                if (service.getFlag("notify_offline", true)) notifier.info("Equipment online", e.dLoc() + model);
            }
            case "CREATED" -> notifier.info("Order " + e.orderNo() + " created", e.details());
            default -> { }
        }
    }

    /** Tests the connection, starts the event stream and loads all data. */
    public void connect() {
        connectBtn.setDisable(true);
        connectBtn.setText("Connecting...");
        new Thread(() -> {
            boolean ok = service.testConnection();
            Platform.runLater(() -> {
                statusDot.setFill(ok ? Color.LIMEGREEN : Color.RED);
                connectionStatus.setText(ok ? "Connected to " + service.getConfig().getNetmanHost() : "Connection failed");
                connectBtn.setText(ok ? "Connected" : "Retry");
                connectBtn.setDisable(false);
                if (ok) {
                    if (service.getFlag("event_stream", true)) service.startLiveEvents();
                    live.refreshAll();
                } else {
                    notifier.warn("NETMAN not reachable", service.getConfig().getEndpointUrl());
                }
            });
        }, "connect").start();
    }

    public LiveData live() { return live; }

    public Notifier notifier() { return notifier; }

    @Override
    public void showPage(String key) {
        Node v = views.get(key);
        if (v == null) return;
        contentArea.getChildren().setAll(v);
        navButtons.forEach((k, b) -> {
            b.getStyleClass().remove("nav-active");
            if (k.equals(key)) b.getStyleClass().add("nav-active");
        });
        switch (key) {
            case "rep" -> live.refreshResults();
            case "eq", "act" -> live.refreshStations();
            default -> { }
        }
    }

    @Override
    public void showOrder(String orderNo) {
        showPage("dash");
        dashboardController.select(orderNo);
    }

    @Override
    public void newOrderFor(Order template) {
        newOrderController.prefill(template);
        showPage("new");
    }

    public void shutdown() {
        service.stopLiveEvents();
    }

    public BorderPane getRoot() { return root; }
}
