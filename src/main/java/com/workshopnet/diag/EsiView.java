package com.workshopnet.diag;

import com.workshopnet.diag.DiagCore.*;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.control.*;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;

import java.util.List;

/**
 * Bosch KTS 590 with ESI[tronic] 2.0: light Bosch frame with red line, main tabs Order · Vehicle ·
 * System overview · Control unit diagnosis (Identification, Fault memory, Actual values, Actuators,
 * Adjustments / settings, Special functions, Coding) · Maintenance · Troubleshooting (SIS test steps) ·
 * Measuring technology (KTS multimeter and oscilloscope) · Report, and the function-key bar F3 … F12.
 */
public class EsiView extends DiagScreen {

    private static final String[] TABS = {"Order", "Vehicle", "System overview", "Control unit diagnosis", "Maintenance", "Troubleshooting (SIS)", "Measuring technology", "Report"};
    private static final String[] SUB = {"Identification", "Fault memory", "Actual values", "Actuators", "Adjustments / settings", "Special functions", "Coding"};

    private String tab = "Order", sub = "Fault memory", signal = "Injector cylinder 1";
    private final HBox tabBar = new HBox(0);
    private final Label prompt = new Label();
    private final Button f12 = new Button();

    public EsiView(DiagCore core) {
        super(core, "esi", Color.web("#ffffff"), Color.web("#e1e6eb"), Color.web("#56636f"),
                Color.web("#005691"), Color.web("#e20015"), Color.web("#78be20"), Color.web("#ff9f00"));
        build();
        renderVehicle();
        refreshCenter();
    }

    private void build() {
        root.getStyleClass().add("esi-root");
        Label brand = new Label("BOSCH");
        brand.getStyleClass().add("esi-brand");
        brand.setMinWidth(Region.USE_PREF_SIZE);
        Label app = new Label("ESI[tronic] 2.0  ·  " + core.model);
        app.getStyleClass().add("esi-app");
        app.setMinWidth(Region.USE_PREF_SIZE);
        vehicle.getStyleClass().add("esi-vehicle");
        vehicle.setMinWidth(0);
        HBox head = new HBox(16, brand, app, vehicle, grow(), vciLabel("esi-vci"), netLabel("esi-net"), techBox(), clock("esi-clock", "HH:mm"));
        head.setAlignment(Pos.CENTER_LEFT);
        head.getStyleClass().add("esi-header");
        tabBar.getStyleClass().add("esi-tabs");
        root.setTop(new VBox(head, tabBar));

        prompt.textProperty().bind(core.prompt);
        prompt.getStyleClass().add("esi-prompt");
        prompt.setMaxWidth(Double.MAX_VALUE);
        prompt.setWrapText(true);
        StackPane st = new StackPane(content, toasts);
        VBox.setVgrow(st, Priority.ALWAYS);
        VBox center = new VBox(10, prompt, st);
        center.setPadding(new Insets(12, 16, 8, 16));
        root.setCenter(center);

        f12.getStyleClass().addAll("esi-fkey", "esi-fkey-main");
        f12.setOnAction(e -> continueOrSend());
        HBox keys = new HBox(6, fkey("F1", "Help", () -> toast("F3 back · F5 orders · F6 scan · F7 clear fault memory · F8 report · F12 continue · Esc cancel")),
                fkey("F3", "Back", this::backKey), fkey("F5", "Orders", () -> { showingOrders = true; tab = "Order"; refreshCenter(); }),
                fkey("F6", "Scan", core::scan), fkey("F7", "Clear", () -> core.clear(null)), fkey("F8", "Report", () -> { core.toResult(); tab = "Report"; refreshCenter(); }),
                fkey("Esc", "Cancel", core::cancel), grow(), f12);
        keys.setAlignment(Pos.CENTER_LEFT);
        keys.getStyleClass().add("esi-fbar");
        root.setBottom(keys);
    }

    private Button fkey(String k, String t, Runnable r) {
        Button b = btn(k + "\n" + t, "esi-fkey", r);
        b.setMinWidth(Region.USE_PREF_SIZE);
        return b;
    }

    private void backKey() {
        if (core.phase.get() == Phase.RESULT) { core.back(); tab = "System overview"; }
        else {
            int i = java.util.Arrays.asList(TABS).indexOf(tab);
            tab = TABS[Math.max(0, i - 1)];
            showingOrders = tab.equals("Order");
        }
        refreshCenter();
    }

    @Override
    public boolean handleKey(KeyEvent e) {
        if (e.getCode() == javafx.scene.input.KeyCode.F3 && !(e.getTarget() instanceof TextInputControl)) { backKey(); return true; }
        if (e.getCode() == javafx.scene.input.KeyCode.F8 && !(e.getTarget() instanceof TextInputControl)) { core.toResult(); tab = "Report"; refreshCenter(); return true; }
        return super.handleKey(e);
    }

    @Override
    protected void continueOrSend() {
        Phase ph = core.phase.get();
        super.continueOrSend();
        if (ph == Phase.CONNECT) tab = "Vehicle";
        else if (ph == Phase.IDENTIFIED) tab = "System overview";
        else if (ph == Phase.SCANNED && core.phase.get() == Phase.RESULT) tab = "Report";
        refreshCenter();
    }

    @Override
    protected void refreshCenter() {
        live.clear();
        if (ordersShown()) tab = "Order";
        else if (core.phase.get() == Phase.RESULT) tab = "Report";
        else if (tab.equals("Order") || (tab.equals("Report"))) tab = core.phase.get() == Phase.CONNECT ? "Vehicle" : "System overview";
        if (core.phase.get() == Phase.SCANNING) tab = "System overview";
        tabBar.getChildren().clear();
        for (String t : TABS) {
            Button b = btn(t, "esi-tab", () -> {
                if (!t.equals("Order") && core.phase.get() == Phase.IDLE) { toast("Select an order first"); return; }
                if (core.phase.get() == Phase.RESULT && !t.equals("Report") && !t.equals("Order")) core.back();
                if (t.equals("Report")) { core.toResult(); if (core.phase.get() != Phase.RESULT) return; }
                tab = t;
                showingOrders = t.equals("Order");
                refreshCenter();
            });
            if (t.equals(tab)) b.getStyleClass().add("esi-tab-active");
            tabBar.getChildren().add(b);
        }
        Node n = switch (tab) {
            case "Order" -> ordersTable("Order list · jobs with diagnosis from the DMS", () -> { tab = "Vehicle"; refreshCenter(); });
            case "Vehicle" -> scroll(panel(new HBox(30, connectPanel(), vehiclePanel())));
            case "System overview" -> overview();
            case "Control unit diagnosis" -> ecuDiag();
            case "Maintenance" -> scroll(panel(new VBox(12, h("Maintenance · service interval reset"), servicePanel(null, "Service interval reset"),
                    h("Maintenance · special functions"), servicePanel(null, "Special functions"))));
            case "Troubleshooting (SIS)" -> sis();
            case "Measuring technology" -> measuring();
            default -> scroll(panel(protocolPanel()));
        };
        content.getChildren().setAll(n);
        f12.setText("F12\n" + switch (core.phase.get()) {
            case IDLE -> "Select order";
            case CONNECT -> "Connect";
            case IDENTIFIED -> "Start scan";
            case SCANNING -> "Scanning…";
            case SCANNED -> "Report";
            case RESULT -> "Send to DMS";
        });
        f12.setDisable(core.phase.get() == Phase.IDLE || core.phase.get() == Phase.SCANNING);
    }

    private Node overview() {
        TableView<Unit> t = systemTable(() -> { tab = "Control unit diagnosis"; refreshCenter(); });
        HBox bar = new HBox(10, h("System overview — " + core.units.size() + " control units"), grow(),
                btn(core.scans == 0 ? "Start system scan (F6)" : "Repeat scan (F6)", "esi-ghost", core::scan),
                btn("Clear all fault memories (F7)", "esi-ghost", () -> core.clear(null)),
                btn("Control unit diagnosis ▶", "esi-primary", () -> { tab = "Control unit diagnosis"; refreshCenter(); }));
        bar.setAlignment(Pos.CENTER_LEFT);
        VBox top = new VBox(10, bar, scanBar(), t);
        VBox.setVgrow(t, Priority.ALWAYS);
        top.getStyleClass().add("esi-panel");
        VBox.setVgrow(top, Priority.ALWAYS);
        TableView<Fault> all = faultTable(null, true);
        all.setRowFactory(tv -> {
            TableRow<Fault> row = new TableRow<>();
            row.setOnMouseClicked(e -> { if (e.getClickCount() == 2 && !row.isEmpty()) { core.unit.set(row.getItem().unit); sub = "Fault memory"; tab = "Control unit diagnosis"; refreshCenter(); } });
            return row;
        });
        VBox bottom = new VBox(8, h("Fault memory — all systems"), all);
        bottom.getStyleClass().add("esi-panel");
        return new VBox(12, top, bottom);
    }

    private Node ecuDiag() {
        Unit u = core.unit.get() != null ? core.unit.get() : core.units.isEmpty() ? null : core.units.getFirst();
        if (u == null) return key("No control units");
        ComboBox<Unit> pick = new ComboBox<>(FXCollections.observableArrayList(core.units));
        pick.setConverter(new javafx.util.StringConverter<>() {
            public String toString(Unit x) { return x == null ? "" : x.ecu.address() + "  " + x.name() + (core.faultsOf(x).isEmpty() ? "" : "  (" + core.faultsOf(x).size() + " faults)"); }
            public Unit fromString(String s) { return null; }
        });
        pick.setValue(u);
        pick.valueProperty().addListener((o, a, b) -> { if (b != null) { core.unit.set(b); core.fault.set(null); refreshCenter(); } });
        HBox subs = new HBox(4);
        for (String s : SUB) {
            Button b = btn(s, "esi-subtab", () -> { sub = s; refreshCenter(); });
            if (s.equals(sub)) b.getStyleClass().add("esi-subtab-active");
            subs.getChildren().add(b);
        }
        Node body = switch (sub) {
            case "Identification" -> identPanel(u);
            case "Actual values" -> liveValues(u, 200);
            case "Actuators" -> actuatorPanel(u);
            case "Adjustments / settings" -> servicePanel(u, "Adjustments / settings");
            case "Special functions" -> servicePanel(u, "Special functions");
            case "Coding" -> codingPanel(u);
            default -> faultMemory(u);
        };
        HBox head = new HBox(12, h("Control unit"), pick, grow(), key(u.ecu.protocol() + " · " + u.partNo));
        head.setAlignment(Pos.CENTER_LEFT);
        ScrollPane sc = scroll(body);
        VBox v = new VBox(10, head, subs, sc);
        VBox.setVgrow(sc, Priority.ALWAYS);
        v.getStyleClass().add("esi-panel");
        return v;
    }

    private Node faultMemory(Unit u) {
        TableView<Fault> t = faultTable(u, false);
        Fault sel = core.fault.get() != null && core.fault.get().unit == u && core.fault.get().present ? core.fault.get() : core.faultsOf(u).stream().findFirst().orElse(null);
        if (sel != null) t.getSelectionModel().select(sel);
        VBox ff = new VBox();
        Runnable show = () -> {
            Fault f = t.getSelectionModel().getSelectedItem();
            if (f == null) { ff.getChildren().setAll(key("Select a fault to see the environmental conditions.")); return; }
            GridPane g = grid();
            int r = 0;
            for (var e : f.freeze.entrySet()) g.addRow(r++, key(e.getKey()), td(e.getValue()));
            ff.getChildren().setAll(new VBox(8, h("Environmental conditions · " + f.code()), g,
                    btn("SIS test steps for " + f.code() + " ▶", "esi-primary", () -> { core.fault.set(f); tab = "Troubleshooting (SIS)"; refreshCenter(); })));
        };
        t.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> show.run());
        show.run();
        HBox bar = new HBox(10, btn("Read fault memory", "esi-ghost", core::scan), btn("Clear fault memory", "esi-ghost", () -> core.clear(u)));
        return new VBox(12, bar, t, ff);
    }

    /** SIS guided troubleshooting: select a fault code, test steps with measured values and verdicts. */
    private Node sis() {
        List<Fault> list = core.openFaults();
        Fault f = core.fault.get() != null && list.contains(core.fault.get()) ? core.fault.get() : list.isEmpty() ? null : list.getFirst();
        ListView<Fault> lv = new ListView<>(FXCollections.observableArrayList(list));
        lv.setCellFactory(c -> new ListCell<>() {
            @Override
            protected void updateItem(Fault it, boolean empty) {
                super.updateItem(it, empty);
                setText(empty || it == null ? null : it.code() + "  " + it.dtc.text() + "\n" + it.unit.name() + (it.repaired ? " · repaired" : ""));
            }
        });
        if (f != null) lv.getSelectionModel().select(f);
        lv.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> { if (b != null) { core.fault.set(b); refreshCenter(); } });
        lv.setPrefWidth(320);
        VBox left = new VBox(8, h("Fault codes"), lv);
        VBox.setVgrow(lv, Priority.ALWAYS);
        left.getStyleClass().add("esi-panel");
        VBox right = new VBox(10, h("SIS · Guided troubleshooting"));
        right.getStyleClass().add("esi-panel");
        HBox.setHgrow(right, Priority.ALWAYS);
        if (f == null) right.getChildren().add(key(core.scans == 0 ? "Read the fault memory first (System overview, F6)." : "No fault codes — no troubleshooting required."));
        else {
            right.getChildren().add(faultDetail(f, true));
            right.getChildren().add(section("Circuit / test values"));
            GridPane g = grid();
            g.addRow(0, th("Test step"), th("Measuring point"), th("Nominal value"));
            g.addRow(1, td("1  Supply voltage"), td("Component connector pin 1 – ground"), td("11.5 … 14.8 V"));
            g.addRow(2, td("2  Ground connection"), td("Pin 2 – vehicle ground"), td("< 0.5 Ω"));
            g.addRow(3, td("3  Signal line"), td("Pin 3 – control unit pin"), td("< 1 Ω"));
            g.addRow(4, td("4  Signal"), td("Oscilloscope, engine at idle"), td("see Measuring technology"));
            right.getChildren().add(g);
        }
        return new HBox(14, left, scroll(right));
    }

    /** KTS multimeter and two-channel oscilloscope. */
    private Node measuring() {
        ComboBox<String> sig = new ComboBox<>(FXCollections.observableArrayList("Wheel speed sensor FL (active)", "Injector cylinder 1", "Lambda probe upstream",
                "CAN-High / CAN-Low", "Ignition coil primary", "Battery voltage (ripple)"));
        sig.setValue(signal);
        sig.valueProperty().addListener((o, a, b) -> { signal = b; refreshCenter(); });
        Canvas scope = new Canvas(860, 300);
        Label u = value(""), r = value(""), fq = value("");
        Runnable draw = () -> {
            double t = core.tick.get() / 60.0;
            drawScope(scope.getGraphicsContext2D(), scope.getWidth(), scope.getHeight(), t);
            double ub = core.batteryV.get();
            u.setText(switch (signal) {
                case "Lambda probe upstream" -> DiagCore.f2(core.engine.get() ? 0.45 + 0.4 * Math.sin(t * 6) : 0.45) + " V";
                case "CAN-High / CAN-Low" -> "2.62 / 2.38 V";
                case "Injector cylinder 1" -> DiagCore.f1(ub) + " V (peak 65 V)";
                default -> DiagCore.f2(signal.startsWith("Wheel") ? 1.4 : ub) + " V";
            });
            r.setText(switch (signal) {
                case "Injector cylinder 1" -> "12.4 Ω";
                case "Ignition coil primary" -> "0.6 Ω";
                case "CAN-High / CAN-Low" -> "60.2 Ω";
                case "Lambda probe upstream" -> "3.1 Ω (heater)";
                default -> "1.2 kΩ";
            });
            fq.setText(switch (signal) {
                case "Wheel speed sensor FL (active)" -> "0 Hz (wheel at rest)";
                case "Injector cylinder 1", "Ignition coil primary" -> core.engine.get() ? "6.5 Hz" : "0 Hz";
                case "CAN-High / CAN-Low" -> "500 kbit/s";
                default -> core.engine.get() ? "1.1 Hz" : "0 Hz";
            });
        };
        live.add(draw);
        draw.run();
        GridPane g = grid();
        g.addRow(0, key("Voltage U"), u);
        g.addRow(1, key("Resistance R"), r);
        g.addRow(2, key("Frequency / rate"), fq);
        g.addRow(3, key("Channels"), td("CH1 / CH2 · 1 MHz · ±200 V"));
        VBox meter = new VBox(10, h("Multimeter"), g, key("Measuring cables on the component connector — values update live."));
        meter.getStyleClass().add("esi-panel");
        meter.setPrefWidth(380);
        meter.setMinWidth(360);
        HBox top = new HBox(10, h("Oscilloscope"), sig, grow(), btn(core.engine.get() ? "Stop engine" : "Start engine", "esi-ghost", () -> core.setEngine(!core.engine.get())));
        top.setAlignment(Pos.CENTER_LEFT);
        VBox sc = new VBox(10, top, scope);
        sc.getStyleClass().add("esi-panel");
        return scroll(new HBox(14, sc, meter));
    }

    private void drawScope(GraphicsContext g, double w, double h, double t) {
        g.setFill(Color.web("#0b1a12"));
        g.fillRect(0, 0, w, h);
        g.setStroke(Color.web("#1f3a2a"));
        for (int i = 0; i <= 10; i++) g.strokeLine(w * i / 10, 0, w * i / 10, h);
        for (int i = 0; i <= 8; i++) g.strokeLine(0, h * i / 8, w, h * i / 8);
        g.setLineWidth(2);
        boolean run = core.engine.get();
        trace(g, w, h, Color.web("#7CFC00"), x -> switch (signal) {
            case "Wheel speed sensor FL (active)" -> 0.25;
            case "Injector cylinder 1" -> run ? pulse(x + t, 0.25, 0.03) ? -0.6 : ((x + t) % 0.25 < 0.035 ? 0.95 : 0.1) : 0.1;
            case "Lambda probe upstream" -> run ? 0.45 * Math.sin((x + t) * 12) : 0;
            case "CAN-High / CAN-Low" -> bits(x + t * 0.1) ? 0.45 : 0.05;
            case "Ignition coil primary" -> run ? ((x + t) % 0.3 < 0.01 ? 0.98 : (x + t) % 0.3 < 0.06 ? 0.35 - ((x + t) % 0.3) * 4 : -0.1) : -0.1;
            default -> 0.3 + (run ? 0.03 * Math.sin((x + t) * 90) : 0.005 * Math.sin((x + t) * 40));
        });
        if (signal.startsWith("CAN")) trace(g, w, h, Color.web("#ffd400"), x -> bits(x + t * 0.1) ? -0.45 : -0.05);
        g.setFill(Color.web("#7CFC00"));
        g.setFont(Font.font(11));
        g.fillText("CH1 " + signal + "   ·   2 V/div   ·   " + (signal.startsWith("CAN") ? "10 µs/div" : "20 ms/div"), 8, 14);
    }

    private static boolean pulse(double x, double period, double width) { return x % period < width; }

    private static boolean bits(double x) {
        int i = (int) (x * 160);
        return ((i * 2654435761L) >>> 7 & 1) == 1;
    }

    private void trace(GraphicsContext g, double w, double h, Color c, java.util.function.DoubleUnaryOperator f) {
        g.setStroke(c);
        g.beginPath();
        for (int i = 0; i <= 400; i++) {
            double x = i / 400.0;
            double y = h / 2 - f.applyAsDouble(x) * h * 0.45;
            if (i == 0) g.moveTo(0, y); else g.lineTo(x * w, y);
        }
        g.stroke();
    }

    private Node panel(Node n) {
        VBox v = new VBox(n);
        v.getStyleClass().add("esi-panel");
        return v;
    }

}
