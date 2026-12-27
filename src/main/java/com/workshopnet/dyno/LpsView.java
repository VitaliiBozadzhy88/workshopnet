package com.workshopnet.dyno;

import com.workshopnet.dyno.DynoCore.*;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;

/**
 * MAHA LPS 3000 (MSR 500/1, 2WD): program structure as in the operating instructions — status line
 * (dyno status, roller speed, tractive force, wheel power, ambient), tree menu
 * (Measurements: Load simulation, Measure engine power — Display last measurement / Continuous /
 * Discrete, Engine flexibility test, Speedometer check; Settings: Vehicle data, RPM setting, Units /
 * correction, Device / interfaces; Diagnosis / Service: Dyno status, Database), main screen with the four
 * circular dials (power, rpm, speed, tractive force) and the performance curves, and the F-key button bar.
 */
public class LpsView extends DynoScreen {

    enum Page { ORDERS, VEHICLE, PREP, MEASURE, LOADSIM, LAST, STATUS, HELP, RESULT }

    private Page page = Page.ORDERS;
    private final TreeView<String> tree = new TreeView<>();
    private final HBox fbar = new HBox(4);
    private final Label stDyno = new Label(), stV = new Label(), stF = new Label(), stP = new Label(), stAmb = new Label();
    private boolean treeLock;

    public LpsView(DynoCore core) {
        super(core, "lps", Color.web("#f4f6f8"), Color.web("#1c2a3a"), Color.web("#0057a8"), Color.web("#d9e0e7"));
        build();
        renderVehicle();
        refreshCenter();
    }

    private void build() {
        root.getStyleClass().add("lps-root");
        Label brand = new Label("MAHA");
        brand.getStyleClass().add("lps-brand");
        brand.setMinWidth(Region.USE_PREF_SIZE);
        Label dev = new Label("LPS 3000 · MSR 500/1");
        dev.getStyleClass().add("lps-device");
        dev.setMinWidth(Region.USE_PREF_SIZE);
        vehicle.getStyleClass().add("lps-vehicle");
        vehicle.setMinWidth(0);
        HBox title = new HBox(14, brand, dev, vehicle, grow(), netLabel("lps-net"), techBox(), clock("lps-clock"));
        title.setAlignment(Pos.CENTER_LEFT);
        title.getStyleClass().add("lps-title");
        for (Label l : new Label[]{stDyno, stV, stF, stP, stAmb}) { l.getStyleClass().add("lps-status-field"); l.setMinWidth(Region.USE_PREF_SIZE); }
        Label prompt = new Label();
        prompt.textProperty().bind(core.prompt);
        prompt.getStyleClass().add("lps-prompt");
        prompt.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(prompt, Priority.ALWAYS);
        HBox status = new HBox(6, stDyno, stV, stF, stP, stAmb, prompt);
        status.setAlignment(Pos.CENTER_LEFT);
        status.getStyleClass().add("lps-status");
        root.setTop(new VBox(title, status));
        core.tick.addListener((o, a, b) -> { if (b.intValue() % 6 == 0) updateStatus(); });

        TreeItem<String> rootItem = new TreeItem<>("LPS 3000");
        TreeItem<String> meas = node("Measurements", rootItem);
        TreeItem<String> ls = node("Load Simulation", meas);
        node("Constant Traction", ls); node("Constant Speed", ls); node("Constant Engine RPM", ls); node("Standstill", ls);
        TreeItem<String> pw = node("Measure Engine Power", meas);
        node("Display Last Measurement", pw); node("Continuous Measurement", pw); node("Discrete Measurement", pw);
        node("Engine Flexibility Test", meas);
        node("Speedometer Check", meas);
        TreeItem<String> set = node("Settings", rootItem);
        node("Vehicle Data", set); node("RPM Setting", set); node("Units / Power Correction", set); node("Device / Interfaces", set);
        TreeItem<String> diag = node("Diagnosis / Service", rootItem);
        node("Dyno Status", diag); node("Database (Work Orders)", diag);
        rootItem.setExpanded(true);
        tree.setRoot(rootItem);
        tree.setShowRoot(false);
        tree.getStyleClass().add("lps-tree");
        tree.setPrefWidth(250);
        tree.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> { if (b != null && !treeLock) menu(b.getValue()); });
        root.setLeft(tree);
        StackPane st = new StackPane(content, toasts);
        content.setPadding(new Insets(12));
        root.setCenter(st);
        fbar.getStyleClass().add("lps-fbar");
        fbar.setAlignment(Pos.CENTER_LEFT);
        root.setBottom(fbar);
    }

    private TreeItem<String> node(String t, TreeItem<String> parent) {
        TreeItem<String> i = new TreeItem<>(t);
        i.setExpanded(true);
        parent.getChildren().add(i);
        return i;
    }

    private void menu(String item) {
        Phase ph = core.phase.get();
        if (ph == Phase.IDLE && !item.startsWith("Database") && !item.equals("Dyno Status")) { toast("Select a work order (Database) first"); page = Page.ORDERS; refreshCenter(); return; }
        switch (item) {
            case "Constant Traction" -> { page = Page.LOADSIM; preset(LoadMode.FORCE, 1500); }
            case "Constant Speed" -> { page = Page.LOADSIM; preset(LoadMode.SPEED, 80); }
            case "Constant Engine RPM" -> { page = Page.LOADSIM; preset(LoadMode.RPM, 3000); }
            case "Standstill" -> { page = Page.LOADSIM; if (core.stage.get() == Stage.LOADSIM) core.endLoadSim(); }
            case "Display Last Measurement" -> page = Page.LAST;
            case "Continuous Measurement" -> { core.setMethod(Method.CONTINUOUS); only(Test.POWER); page = ph == Phase.SETUP ? Page.VEHICLE : Page.MEASURE; }
            case "Discrete Measurement" -> { core.setMethod(Method.DISCRETE); only(Test.POWER); page = ph == Phase.SETUP ? Page.VEHICLE : Page.MEASURE; }
            case "Engine Flexibility Test" -> { core.toggle(Test.FLEX, true); page = ph == Phase.SETUP ? Page.VEHICLE : Page.MEASURE; }
            case "Speedometer Check" -> { core.toggle(Test.SPEEDO, true); page = ph == Phase.SETUP ? Page.VEHICLE : Page.MEASURE; }
            case "Vehicle Data", "RPM Setting", "Units / Power Correction" -> page = Page.VEHICLE;
            case "Device / Interfaces", "Dyno Status" -> page = Page.STATUS;
            case "Database (Work Orders)" -> page = Page.ORDERS;
            default -> { return; }
        }
        refreshCenter();
    }

    private LoadMode pendingMode = LoadMode.SPEED;
    private double pendingTarget = 80;

    private void preset(LoadMode m, double t) { pendingMode = m; pendingTarget = t; core.loadTarget = t; }

    private void only(Test t) {
        if (core.phase.get() != Phase.SETUP) return;
        for (Test x : Test.values()) core.toggle(x, x == t);
    }

    private void updateStatus() {
        String dyno = switch (core.phase.get()) {
            case IDLE -> "Dyno: idle";
            case SETUP -> "Dyno: lifting beam UP";
            case PREP -> core.liftDown ? "Dyno: ready" : "Dyno: lifting beam UP";
            case RUN -> core.stage.get() == Stage.LOADSIM ? "Dyno: load simulation" : "Dyno: measuring";
            case DECISION -> "Dyno: message";
            case RESULT -> "Dyno: finished";
        };
        stDyno.setText(dyno);
        stV.setText(String.format(java.util.Locale.US, "v %5.1f km/h", core.v));
        stF.setText(String.format(java.util.Locale.US, "F %5.0f N", core.force));
        stP.setText(String.format(java.util.Locale.US, "P %5.1f kW", core.wheelKw));
        stAmb.setText(String.format(java.util.Locale.US, "%.0f °C · %.0f hPa · %.0f %%", core.ambientC, core.pressureHpa, core.humidity));
    }

    @Override
    public boolean handleKey(KeyEvent e) {
        if (e.getTarget() instanceof TextInputControl) return false;
        switch (e.getCode()) {
            case F2 -> { if (core.phase.get() == Phase.PREP) core.check("lift", !core.liftDown); return true; }
            case F3 -> { if (core.phase.get() == Phase.PREP) core.check("fan", !core.fan); return true; }
            case F6 -> { core.setStandard(Standard.values()[(core.standard.ordinal() + 1) % Standard.values().length]); return true; }
            case F8 -> { core.setAssist(!core.assist.get()); return true; }
            case F9 -> { core.abort(); return true; }
            default -> { return super.handleKey(e); }
        }
    }

    @Override
    protected void primary() {
        Phase ph = core.phase.get();
        super.primary();
        if (ph == Phase.SETUP && core.phase.get() == Phase.PREP) page = Page.PREP;
        if (ph == Phase.PREP && core.phase.get() != Phase.PREP) page = Page.MEASURE;
        refreshCenter();
    }

    @Override
    protected void refreshCenter() {
        live.clear();
        Phase ph = core.phase.get();
        if (ph == Phase.IDLE && page != Page.STATUS && page != Page.HELP) page = Page.ORDERS;
        if (ph == Phase.SETUP && (page == Page.ORDERS || page == Page.MEASURE || page == Page.RESULT || page == Page.PREP)) page = Page.VEHICLE;
        if (ph == Phase.PREP && (page == Page.VEHICLE || page == Page.ORDERS || page == Page.MEASURE)) page = Page.PREP;
        if ((ph == Phase.RUN || ph == Phase.DECISION) && page != Page.STATUS && page != Page.HELP)
            page = core.stage.get() == Stage.LOADSIM && core.test.get() == null && core.decision.get() == Decision.NONE ? Page.LOADSIM : Page.MEASURE;
        if (ph == Phase.RESULT && page != Page.LAST && page != Page.STATUS) page = Page.RESULT;
        Node n = switch (page) {
            case ORDERS -> panel(ordersTable("Database · work orders with power test", () -> { page = Page.VEHICLE; refreshCenter(); }));
            case VEHICLE -> scroll(panel(new HBox(30, vehiclePanel(), new VBox(20, programPanel(), ambientPanel()))));
            case PREP -> scroll(panel(new HBox(30, new VBox(16, checklist(), driverPanel()), new VBox(16, ambientPanel(), loadSimPanel()))));
            case MEASURE -> measure();
            case LOADSIM -> loadsim();
            case LAST -> last();
            case STATUS -> scroll(panel(status()));
            case HELP -> scroll(panel(help()));
            case RESULT -> scroll(panel(new VBox(14, sendBar(), resultChart(), resultTable(), curveTable())));
        };
        content.getChildren().setAll(n);
        selectTree();
        renderFbar();
        updateStatus();
    }

    private void selectTree() {
        String want = switch (page) {
            case ORDERS -> "Database (Work Orders)";
            case VEHICLE -> "Vehicle Data";
            case MEASURE -> core.test.get() == Test.FLEX ? "Engine Flexibility Test" : core.test.get() == Test.SPEEDO ? "Speedometer Check"
                    : core.method == Method.DISCRETE ? "Discrete Measurement" : "Continuous Measurement";
            case LOADSIM -> pendingMode == LoadMode.FORCE ? "Constant Traction" : pendingMode == LoadMode.RPM ? "Constant Engine RPM" : "Constant Speed";
            case LAST, RESULT -> "Display Last Measurement";
            case STATUS -> "Dyno Status";
            default -> null;
        };
        treeLock = true;
        if (want != null) select(tree.getRoot(), want);
        treeLock = false;
    }

    private boolean select(TreeItem<String> i, String v) {
        if (v.equals(i.getValue())) { tree.getSelectionModel().select(i); return true; }
        for (TreeItem<String> c : i.getChildren()) if (select(c, v)) return true;
        return false;
    }

    private void renderFbar() {
        fbar.getChildren().clear();
        Phase ph = core.phase.get();
        fbar.getChildren().addAll(fkey("F1", "Help", () -> { page = Page.HELP; refreshCenter(); }),
                fkey("F2", core.liftDown ? "Lift ↑" : "Lift ↓", () -> { if (ph == Phase.PREP) core.check("lift", !core.liftDown); else toast("Lifting beam only in preparation"); }),
                fkey("F3", core.fan ? "Fan off" : "Fan on", () -> { if (ph == Phase.PREP) core.check("fan", !core.fan); }),
                fkey("F5", "Print", () -> toast("Printout: performance curves + " + core.curve.size() + " points sent to the printer")),
                fkey("F6", "Correction", () -> core.setStandard(Standard.values()[(core.standard.ordinal() + 1) % Standard.values().length])),
                fkey("F8", core.assist.get() ? "Assist off" : "Assist on", () -> core.setAssist(!core.assist.get())),
                fkey("F9", "Stop", core::abort), grow());
        Button next = fkey("F10", switch (ph) {
            case IDLE -> "Select order";
            case SETUP -> "Preparation";
            case PREP -> "Start tests";
            case RUN -> "measuring…";
            case DECISION -> "Confirm";
            case RESULT -> "Send to DMS";
        }, this::primary);
        next.getStyleClass().add("lps-fkey-main");
        next.setDisable(ph == Phase.IDLE || ph == Phase.RUN);
        fbar.getChildren().add(next);
    }

    private Button fkey(String k, String t, Runnable r) {
        Button b = btn(k + "\n" + t, "lps-fkey", r);
        b.setMinWidth(84);
        return b;
    }

    // ------------------------------------------------------------------ pages

    private Node measure() {
        PowerChart chart = new PowerChart(core, Color.WHITE, Color.web("#dde3e9"), Color.web("#1c2a3a"));
        chart.setPrefHeight(300);
        live.add(chart::draw);
        VBox top = new VBox(10, dials(170));
        if (core.decision.get() != Decision.NONE) top.getChildren().add(0, decisionPanel());
        VBox left = new VBox(12, h(core.test.get() == null ? "Measurement" : core.test.get().label + (core.test.get() == Test.POWER ? " · " + core.method.label : "")), chart);
        HBox.setHgrow(left, Priority.ALWAYS);
        VBox right = new VBox(12, driverPanel(), liveValues(), section("Log"), logList(160));
        right.setPrefWidth(470);
        return scroll(panel(new VBox(12, top, new HBox(16, left, right))));
    }

    private Node loadsim() {
        VBox v = new VBox(12, h("Load Simulation · " + pendingMode.label), dials(170));
        ComboBox<LoadMode> m = new ComboBox<>(javafx.collections.FXCollections.observableArrayList(LoadMode.SPEED, LoadMode.FORCE, LoadMode.RPM));
        m.setValue(pendingMode);
        m.setConverter(conv(LoadMode::toString, x -> x.label));
        Spinner<Double> t = new Spinner<>(0.0, 8000.0, pendingTarget, pendingMode == LoadMode.RPM ? 100 : 5);
        t.setEditable(true);
        t.setPrefWidth(100);
        m.valueProperty().addListener((o, a, b) -> pendingMode = b);
        t.valueProperty().addListener((o, a, b) -> pendingTarget = b);
        HBox row = new HBox(8, key("Mode"), m, key("Set value"), t, key("km/h · N · rpm"),
                btn(core.stage.get() == Stage.LOADSIM ? "Apply" : "Start", "lps-primary", () -> core.setLoad(pendingMode, pendingTarget)),
                btn("Record point", "lps-ghost", core::recordLoadPoint), btn("End (Standstill)", "lps-ghost", core::endLoadSim));
        row.setAlignment(Pos.CENTER_LEFT);
        v.getChildren().addAll(row, new HBox(30, driverPanel(), liveValues()));
        for (String r : core.loadRecords) v.getChildren().add(key("• " + r));
        v.getChildren().addAll(section("Log"), logList(140));
        return scroll(panel(v));
    }

    private Node resultChart() {
        PowerChart chart = new PowerChart(core, Color.WHITE, Color.web("#dde3e9"), Color.web("#1c2a3a"));
        chart.setPrefHeight(340);
        return chart;
    }

    private Node last() {
        PowerChart chart = new PowerChart(core, Color.WHITE, Color.web("#dde3e9"), Color.web("#1c2a3a"));
        chart.setPrefHeight(380);
        CheckBox w = new CheckBox("Wheel power"), d = new CheckBox("Drag power"), t = new CheckBox("Torque");
        for (CheckBox c : new CheckBox[]{w, d, t}) { c.setSelected(true); c.setMinWidth(Region.USE_PREF_SIZE); }
        w.selectedProperty().addListener((o, a, b) -> { chart.showWheel = b; chart.draw(); });
        d.selectedProperty().addListener((o, a, b) -> { chart.showDrag = b; chart.draw(); });
        t.selectedProperty().addListener((o, a, b) -> { chart.showTorque = b; chart.draw(); });
        ComboBox<Standard> st = new ComboBox<>(javafx.collections.FXCollections.observableArrayList(Standard.values()));
        st.setValue(core.standard);
        st.setConverter(conv(Standard::toString, x -> x.label));
        st.valueProperty().addListener((o, a, b) -> { if (b != null) core.setStandard(b); });
        HBox opts = new HBox(14, w, d, t, grow(), key("Power Correction"), st);
        opts.setAlignment(Pos.CENTER_LEFT);
        return scroll(panel(new VBox(12, h("Display Last Measurement"), opts, chart, new HBox(30, resultTable(), ambientPanel()), curveTable())));
    }

    private Node status() {
        GridPane g = grid();
        int r = 0;
        g.addRow(r++, key("Dyno type"), td("MSR 500/1 PKW · single axle · max. 300 km/h · 6 kN · wheel power ±2 %"));
        g.addRow(r++, key("Lifting beam"), td(core.liftDown ? "down — rollers released" : "up — rollers locked"));
        g.addRow(r++, key("Eddy-current brake"), td("ready · temperature 41 °C"));
        g.addRow(r++, key("Roller speed sensors"), td("left OK · right OK"));
        g.addRow(r++, key("Interface box"), td(String.format(java.util.Locale.US, "%.1f °C · %.0f hPa · %.0f %% rh", core.ambientC, core.pressureHpa, core.humidity)));
        g.addRow(r++, key("RPM interfaces"), td("OBD (MAHA VCI, W-LAN) · optical sensor · trigger clamp"));
        g.addRow(r++, key("Oil temperature sensor"), td(DynoCore.f0(core.oilC) + " °C"));
        g.addRow(r++, key("Measurements on this dyno"), td(String.valueOf(core.runs)));
        g.addRow(r, key("Simulation speed"), speedBox());
        return new VBox(12, h("Dyno Status"), g);
    }

    private Node speedBox() {
        Slider s = new Slider(0.5, 6, core.speed.get());
        s.setPrefWidth(200);
        s.setOnMouseReleased(e -> core.speed.set(Math.round(s.getValue() * 2) / 2.0));
        return new HBox(8, s, td(DynoCore.f1(core.speed.get()) + "×"));
    }

    private Node help() {
        VBox v = new VBox(8, h("Help"));
        for (String s : new String[]{
                "Database: select the work order; Vehicle Data: nominal power / rpm (registration document), measuring gear (ratio ≈ 1:1), RPM source.",
                "Preparation: lower the lifting beam (F2), secure the vehicle, cooling fan (F3), exhaust extraction, tyre pressure, nobody in the danger zone.",
                "Continuous measurement: accelerate gently to the measuring gear, at the start rpm FULL THROTTLE; the dyno controls the acceleration up to max. rpm.",
                "At max. rpm: declutch / shift to N and release the throttle — coast-down measures the drag power. Do not brake!",
                "Engine power = wheel power + drag power, corrected to standard conditions (F6: DIN 70020, EEC 80/1269, ISO 1585, SAE J1349, JIS D1001).",
                "Discrete measurement: the dyno holds constant rpm steps at full throttle, then coast-down.",
                "Engine flexibility: 60 → 100 km/h in the selected gear under road-load simulation.",
                "Speedometer check: hold 50 / 80 / 100 km/h, enter the indicated value or read it via OBD.",
                "Keys: ↑ / ↓ throttle, 1–6 gear, 0 / N neutral, F8 driver assist, F9 stop, F10 / Enter next."}) {
            Label l = td("•  " + s);
            l.setWrapText(true);
            v.getChildren().add(l);
        }
        return v;
    }

    private Node panel(Node n) {
        VBox v = new VBox(n);
        v.getStyleClass().add("lps-panel");
        VBox.setVgrow(n, Priority.ALWAYS);
        return v;
    }
}
