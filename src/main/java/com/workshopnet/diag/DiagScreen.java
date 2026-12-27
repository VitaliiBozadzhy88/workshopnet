package com.workshopnet.diag;

import com.workshopnet.diag.DiagCatalog.*;
import com.workshopnet.diag.DiagCore.*;
import com.workshopnet.oil.JobSelection;
import com.workshopnet.oil.OilJob;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.css.PseudoClass;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.util.Duration;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.Function;

/**
 * Panels shared by the three diagnosis screens (CSS prefix {@code p}): work orders, VCI connection,
 * vehicle identification, system overview, fault memory with guided troubleshooting, actual values with
 * graph, actuator tests, adjustments / special functions / service reset, coding, OBD readiness,
 * vehicle history and the protocol. Brand views arrange them in their own frame.
 */
public abstract class DiagScreen {

    protected final DiagCore core;
    protected final String p;
    protected final BorderPane root = new BorderPane();
    protected final StackPane content = new StackPane();
    protected final VBox toasts = new VBox(8);
    protected final Label vehicle = new Label();
    /** Updaters of the visible page for the live tick (values, progress). */
    protected final List<Runnable> live = new ArrayList<>();
    protected final Color[] graphColors;
    protected boolean showingOrders = true;

    protected DiagScreen(DiagCore core, String prefix, Color... graphColors) {
        this.core = core;
        this.p = prefix;
        this.graphColors = graphColors;
        core.setNotifier(this::toast);
        toasts.setPickOnBounds(false);
        toasts.setAlignment(Pos.TOP_RIGHT);
        toasts.setPadding(new Insets(12));
        core.tick.addListener((o, a, b) -> { for (Runnable r : List.copyOf(live)) r.run(); });
        core.rev.addListener((o, a, b) -> { if (core.phase.get() != Phase.IDLE) showingOrders = false; renderVehicle(); refreshCenter(); });
        core.job.addListener((o, a, b) -> { renderVehicle(); if (b == null && !core.withoutOrder.get()) { showingOrders = true; refreshCenter(); } });
        core.withoutOrder.addListener((o, a, b) -> { renderVehicle(); if (!b && core.job.get() == null) { showingOrders = true; refreshCenter(); } });
    }

    public BorderPane getRoot() { return root; }

    protected abstract void refreshCenter();

    protected boolean ordersShown() { return showingOrders || (core.job.get() == null && !core.withoutOrder.get()) || core.phase.get() == Phase.IDLE; }

    protected void continueOrSend() {
        if (core.phase.get() == Phase.RESULT) core.post(null);
        else core.next();
    }

    /** F5 orders · F6 scan · F7 clear · F8 result · F12 / Enter continue · Esc cancel. */
    public boolean handleKey(KeyEvent e) {
        if (e.getTarget() instanceof TextInputControl) return false;
        switch (e.getCode()) {
            case ENTER, F12 -> continueOrSend();
            case F6 -> core.scan();
            case F7 -> core.clear(null);
            case F8 -> core.toResult();
            case ESCAPE -> { if (core.running.get() != null) core.abortRun(); else core.cancel(); }
            case F5 -> { if (!core.busy()) { showingOrders = true; refreshCenter(); } }
            default -> { return false; }
        }
        return true;
    }

    // ------------------------------------------------------------------ header helpers

    protected Label netLabel(String cls) {
        Label net = new Label();
        net.textProperty().bind(core.status);
        net.getStyleClass().add(cls);
        net.setMinWidth(Region.USE_PREF_SIZE);
        core.online.addListener((o, a, b) -> net.pseudoClassStateChanged(PseudoClass.getPseudoClass("off"), !b));
        return net;
    }

    protected ComboBox<Technician> techBox() {
        ComboBox<Technician> tech = new ComboBox<>(FXCollections.observableArrayList(core.technicians));
        tech.valueProperty().bindBidirectional(core.technician);
        tech.setConverter(new javafx.util.StringConverter<>() {
            public String toString(Technician t) { return t == null ? "" : t.name(); }
            public Technician fromString(String s) { return null; }
        });
        tech.setMinWidth(Region.USE_PREF_SIZE);
        return tech;
    }

    protected Label clock(String cls, String pattern) {
        Label clock = new Label(LocalTime.now().format(DateTimeFormatter.ofPattern(pattern)));
        clock.getStyleClass().add(cls);
        clock.setMinWidth(Region.USE_PREF_SIZE);
        Timeline t = new Timeline(new KeyFrame(Duration.seconds(1), e -> clock.setText(LocalTime.now().format(DateTimeFormatter.ofPattern(pattern)))));
        t.setCycleCount(Timeline.INDEFINITE);
        t.play();
        return clock;
    }

    /** Battery voltage / VCI / CSM status indicators. */
    protected Label vciLabel(String cls) {
        Label l = new Label();
        l.getStyleClass().add(cls);
        l.setMinWidth(Region.USE_PREF_SIZE);
        Runnable u = () -> l.setText(core.vci.get() ? "VCI ● " + DiagCore.f1(core.batteryV.get()) + " V" + (core.engine.get() ? " · engine" : " · ign. on")
                + (core.csmRequired ? core.secured.get() ? " · 🔓" : " · 🔒" : "") : "VCI ○ not connected");
        core.tick.addListener((o, a, b) -> { if (b.intValue() % 10 == 0) u.run(); });
        u.run();
        return l;
    }

    protected void renderVehicle() {
        OilJob j = core.job.get();
        if (j == null && !core.withoutOrder.get()) { vehicle.setText(""); return; }
        String v = (j == null ? "NO WORK ORDER  ·  " : nz(j.plate()) + "  ·  ") + core.make + " " + core.variant;
        if (core.phase.get() != Phase.IDLE && !core.engineCode.isBlank()) v += "  ·  " + core.engineCode + " · " + core.fuel;
        vehicle.setText(v);
    }

    // ------------------------------------------------------------------ orders

    protected Node ordersTable(String title, Runnable afterSelect) {
        TableView<OilJob> t = new TableView<>(core.jobs);
        t.getStyleClass().add(p + "-table");
        JobSelection.keep(t.getSelectionModel(), core.jobs);
        t.getColumns().add(col("Order", OilJob::orderNo, 100));
        t.getColumns().add(col("Job", j -> j.description() == null || j.description().isBlank() ? "Diagnosis" : j.description(), 160));
        t.getColumns().add(col("Licence plate", OilJob::plate, 110));
        t.getColumns().add(col("Vehicle", OilJob::model, 200));
        t.getColumns().add(col("VIN", OilJob::vin, 170));
        t.getColumns().add(col("Customer", OilJob::owner, 170));
        t.getColumns().add(col("Date", OilJob::date, 95));
        t.getColumns().add(col("Status", j -> switch (j.state()) {
            case NEW -> "waiting";
            case MINE -> "on this tester";
            case TAKEN -> "on " + nz(j.takenBy());
            case DONE -> "done (" + nz(j.takenBy()) + ")";
        }, 140));
        t.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        t.setPlaceholder(new Label("No diagnosis jobs in the work orders"));
        VBox.setVgrow(t, Priority.ALWAYS);
        Button go = btn("Start diagnosis  ▶", p + "-primary", () -> {
            OilJob j = t.getSelectionModel().getSelectedItem();
            if (j == null) { toast("Select a work order"); return; }
            if (core.select(j) && afterSelect != null) afterSelect.run();
        });
        t.setRowFactory(tv -> {
            TableRow<OilJob> row = new TableRow<>();
            row.setOnMouseClicked(e -> { if (e.getClickCount() == 2 && !row.isEmpty()) go.fire(); });
            return row;
        });
        Button manual = btn("Diagnosis without order", p + "-ghost", () -> { core.manual(); if (afterSelect != null) afterSelect.run(); });
        Button refresh = btn("Refresh", p + "-ghost", core::refreshNow);
        Label h = h(title);
        return new VBox(12, new HBox(10, h, grow(), refresh, manual, go), t);
    }

    // ------------------------------------------------------------------ connection / identification

    protected Node connectPanel() {
        VBox v = new VBox(14);
        boolean on = core.vci.get();
        Label st = new Label(on ? "● VCI connected — communication with the vehicle established" : "○ VCI not connected");
        st.getStyleClass().add(on ? p + "-ok" : p + "-warn");
        Label bat = value(on ? DiagCore.f2(core.batteryV.get()) + " V" : "— V");
        live.add(() -> { if (core.vci.get()) bat.setText(DiagCore.f2(core.batteryV.get()) + " V"); });
        GridPane g = grid();
        int r = 0;
        g.addRow(r++, key("Diagnostic socket"), td("OBD-II (SAE J1962) · " + core.obdPosition()));
        g.addRow(r++, key("Battery voltage (pin 16)"), bat);
        g.addRow(r++, key("Ignition"), td(core.ignition.get() ? "ON (terminal 15)" : "OFF"));
        g.addRow(r++, key("Engine"), td(core.engine.get() ? "running" : "stopped"));
        g.addRow(r++, key("VIN work order"), td(core.vin));
        g.addRow(r++, key("VIN read from vehicle"), td(on ? core.vinRead + (core.vinMatch ? "  ✔ matches" : "  ✘ differs") : "not read"));
        g.addRow(r++, key("Gateway security"), td(!core.csmRequired ? "not required (model year " + core.year + ")"
                : core.secured.get() ? "unlocked · " + core.csmUser : "protected gateway (model year " + core.year + ") — login required for writing functions"));
        HBox buttons = new HBox(10);
        if (!on) buttons.getChildren().add(btn("Connect VCI / ignition ON", p + "-primary", core::connect));
        else {
            buttons.getChildren().add(btn(core.engine.get() ? "Stop engine" : "Start engine", p + "-ghost", () -> core.setEngine(!core.engine.get())));
            if (core.phase.get() == Phase.IDENTIFIED || core.phase.get() == Phase.SCANNED)
                buttons.getChildren().add(btn(core.scans == 0 ? "Start global scan  ▶" : "Control scan  ▶", p + "-primary", core::scan));
        }
        v.getChildren().addAll(h("Vehicle connection"), st, g, buttons);
        if (on && core.csmRequired && !core.secured.get()) v.getChildren().add(csmBox());
        return v;
    }

    /** Cyber Security Management / gateway login form. */
    protected Node csmBox() {
        TextField user = new TextField(core.technician.get() == null ? "" : core.technician.get().name().toLowerCase().replace(' ', '.') + "@workshopnet.dk");
        user.setPrefColumnCount(22);
        PasswordField pw = new PasswordField();
        pw.setText("••••••••");
        pw.setPrefColumnCount(10);
        Label info = key("The diagnostic gateway of this vehicle blocks writing access. Log in with the workshop account registered with the manufacturer "
                + "(Cyber Security Management / Secure Gateway / SFD).");
        info.setWrapText(true);
        VBox b = new VBox(8, h("Security gateway login"), info, new HBox(8, key("User"), user, key("Password"), pw,
                btn("Log in", p + "-primary", () -> core.login(user.getText()))));
        ((HBox) b.getChildren().get(2)).setAlignment(Pos.CENTER_LEFT);
        b.getStyleClass().add(p + "-card");
        return b;
    }

    protected Node vehiclePanel() {
        GridPane g = grid();
        var d = core.dossier.get();
        int r = 0;
        g.addRow(r++, key("Manufacturer / model"), td(core.make + " " + core.variant));
        g.addRow(r++, key("VIN"), td(core.vinRead.isBlank() ? core.vin : core.vinRead));
        g.addRow(r++, key("Engine code / fuel"), td(core.engineCode + " · " + core.fuel + (d != null && d.v("power_kw") != null ? " · " + d.v("power_kw") + " kW" : "")));
        g.addRow(r++, key("Transmission"), td(core.gearbox));
        g.addRow(r++, key("Model year / first registration"), td(core.year + (d != null && d.v("first_registration") != null ? " · " + d.v("first_registration") : "")));
        g.addRow(r++, key("Mileage (order / instrument cluster)"), td(String.format(Locale.US, "%,d km / %s", core.mileage, core.vci.get() ? String.format(Locale.US, "%,d km", core.mileageEcu) : "not read")));
        g.addRow(r++, key("Emission class"), td(d != null && d.v("emission_class") != null ? d.v("emission_class") : "Euro 6"));
        g.addRow(r++, key("OBFCM lifetime fuel"), td(core.vci.get() ? DiagCore.f0(core.obfcmLitres) + " l over " + String.format(Locale.US, "%,.0f km", core.obfcmKm)
                + " · Ø " + DiagCore.f1(core.obfcmLitres / core.obfcmKm * 100) + " l/100 km" : "read after connection"));
        g.addRow(r++, key("Control units fitted"), td(core.units.size() + " (" + core.units.stream().map(u -> u.ecu.id()).reduce((a, b) -> a + ", " + b).orElse("") + ")"));
        return new VBox(12, h("Vehicle identification"), g);
    }

    // ------------------------------------------------------------------ system overview

    protected Node scanBar() {
        ProgressBar bar = new ProgressBar();
        bar.setMaxWidth(Double.MAX_VALUE);
        bar.progressProperty().bind(core.scanProgress);
        Label l = key("");
        Runnable u = () -> l.setText(core.phase.get() == Phase.SCANNING ? "Reading " + core.units.stream().filter(x -> !x.scanned).findFirst().map(Unit::name).orElse("…")
                + " · " + DiagCore.f0(core.scanProgress.get() * 100) + " %" : core.scans == 0 ? "Not scanned yet" : "Scan complete · " + core.scans + " scan(s), " + core.cleared + " clear");
        live.add(u);
        u.run();
        HBox.setHgrow(bar, Priority.ALWAYS);
        HBox h = new HBox(12, bar, l);
        h.setAlignment(Pos.CENTER_LEFT);
        return h;
    }

    /** System overview: all control units with address, group, protocol and fault state. */
    protected TableView<Unit> systemTable(Runnable onOpen) {
        TableView<Unit> t = new TableView<>(FXCollections.observableArrayList(core.units));
        t.getStyleClass().add(p + "-table");
        t.getColumns().add(ucol("Addr.", u -> u.ecu.address(), 55));
        t.getColumns().add(ucol("Control unit", Unit::name, 230));
        t.getColumns().add(ucol("System group", u -> u.ecu.group().label, 150));
        t.getColumns().add(ucol("Part number", u -> u.partNo, 140));
        t.getColumns().add(ucol("Protocol", u -> u.ecu.protocol(), 150));
        TableColumn<Unit, String> s = ucol("Status", u -> u.scanState, 150);
        s.setCellFactory(c -> new TableCell<>() {
            @Override
            protected void updateItem(String it, boolean empty) {
                super.updateItem(it, empty);
                setText(empty ? null : it);
                getStyleClass().removeAll(p + "-ok", p + "-bad", p + "-warn");
                if (!empty && it != null) getStyleClass().add(it.equals("no fault") ? p + "-ok" : it.contains("fault") ? p + "-bad" : p + "-warn");
            }
        });
        t.getColumns().add(s);
        t.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        if (core.unit.get() != null) t.getSelectionModel().select(core.unit.get());
        t.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> { if (b != null) core.unit.set(b); });
        t.setRowFactory(tv -> {
            TableRow<Unit> row = new TableRow<>();
            row.setOnMouseClicked(e -> { if (e.getClickCount() == 2 && !row.isEmpty() && onOpen != null) onOpen.run(); });
            return row;
        });
        VBox.setVgrow(t, Priority.ALWAYS);
        return t;
    }

    protected Node identPanel(Unit u) {
        GridPane g = grid();
        int r = 0;
        g.addRow(r++, key("Control unit"), td(u.name() + " (address " + u.ecu.address() + ")"));
        g.addRow(r++, key("Part number"), td(u.partNo));
        g.addRow(r++, key("Hardware / software version"), td(u.hw + " / " + u.sw));
        g.addRow(r++, key("Supplier"), td(u.supplier));
        g.addRow(r++, key("Protocol"), td(u.ecu.protocol()));
        g.addRow(r++, key("Coding"), td(u.codingNow));
        g.addRow(r++, key("State"), td(u.scanState));
        return g;
    }

    // ------------------------------------------------------------------ fault memory

    protected TableView<Fault> faultTable(Unit only, boolean withUnit) {
        List<Fault> list = only == null ? core.openFaults() : core.faultsOf(only);
        TableView<Fault> t = new TableView<>(FXCollections.observableArrayList(list));
        t.getStyleClass().add(p + "-table");
        if (withUnit) t.getColumns().add(fcol("Control unit", f -> f.unit.name(), 170));
        t.getColumns().add(fcol("Code", Fault::code, 75));
        t.getColumns().add(fcol("Fault text", f -> f.dtc.text(), 330));
        t.getColumns().add(fcol("Status", f -> f.status.label + (f.cleared ? " · returned" : "") + (f.repaired ? " · repaired" : ""), 170));
        t.getColumns().add(fcol("Freq.", f -> f.count + "×", 55));
        t.getColumns().add(fcol("Mileage", f -> String.format(Locale.US, "%,d km", f.km), 95));
        t.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        t.setPlaceholder(new Label(core.scans == 0 ? "Fault memory not read yet" : "No fault codes stored"));
        if (core.fault.get() != null && list.contains(core.fault.get())) t.getSelectionModel().select(core.fault.get());
        t.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> { if (b != null) core.fault.set(b); });
        t.setPrefHeight(Math.min(320, 60 + 34 * Math.max(2, list.size())));
        return t;
    }

    /** Guided troubleshooting for one fault: freeze frame, likely causes, repair steps, related values. */
    protected Node faultDetail(Fault f, boolean showValues) {
        if (f == null) {
            Label l = key("Select a fault code to see the freeze frame, likely causes and the repair steps.");
            l.setWrapText(true);
            return l;
        }
        VBox v = new VBox(10);
        Label head = h(f.code() + "  " + f.dtc.text());
        head.setWrapText(true);
        Label sub = key(f.unit.name() + " · " + f.status.label + " · " + f.count + "× · first at " + String.format(Locale.US, "%,d km", f.km) + " · component: " + f.dtc.component());
        sub.setWrapText(true);
        GridPane ff = grid();
        int r = 0;
        for (var e : f.freeze.entrySet()) ff.addRow(r++, key(e.getKey()), td(e.getValue()));
        VBox causes = new VBox(6);
        for (String c : f.dtc.causes()) {
            int pct = 0;
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\((\\d+) %\\)").matcher(c);
            if (m.find()) pct = Integer.parseInt(m.group(1));
            ProgressBar pb = new ProgressBar(pct / 100.0);
            pb.setPrefWidth(120);
            Label cl = td(c.replaceAll("\\s*\\(\\d+ %\\)", "") + "  " + pct + " %");
            HBox h = new HBox(10, pb, cl);
            h.setAlignment(Pos.CENTER_LEFT);
            causes.getChildren().add(h);
        }
        VBox steps = new VBox(4);
        int i = 1;
        for (String s : f.dtc.repair()) {
            CheckBox cb = new CheckBox(i++ + ". " + s);
            cb.getStyleClass().add(p + "-check");
            cb.setMinHeight(Region.USE_PREF_SIZE);
            steps.getChildren().add(cb);
        }
        Button rep = btn(f.repaired ? "Repair confirmed ✔" : "Repair carried out", p + "-primary", () -> core.repaired(f));
        rep.setDisable(f.repaired);
        v.getChildren().addAll(head, sub, section("Freeze frame (environmental data)"), ff, section("Likely causes (from repair statistics)"), causes,
                section("Repair steps / test plan"), steps, new HBox(10, rep, btn("Clear this system", p + "-ghost", () -> core.clear(f.unit))));
        if (showValues && !f.dtc.params().isEmpty()) {
            v.getChildren().add(section("Related actual values"));
            GridPane pv = grid();
            int k = 0;
            for (String id : f.dtc.params()) {
                Param pa = f.unit.ecu.params().stream().filter(x -> x.id().equals(id)).findFirst().orElse(null);
                if (pa == null) continue;
                Label val = value("");
                Runnable u = () -> {
                    double x = core.value(f.unit, pa);
                    val.setText(DiagCore.fmt(pa, x) + " " + pa.unit());
                    val.pseudoClassStateChanged(PseudoClass.getPseudoClass("bad"), !core.inRange(pa, x));
                };
                live.add(u);
                u.run();
                pv.addRow(k++, key(pa.name()), val, key(rangeText(pa)));
            }
            v.getChildren().add(pv);
        }
        return v;
    }

    // ------------------------------------------------------------------ actual values

    /** Actual values with value, unit, nominal range and a graph of up to four selected values. */
    protected Node liveValues(Unit u, double graphHeight) {
        VBox v = new VBox(10);
        GridPane g = grid();
        g.addRow(0, th("Graph"), th("Parameter"), th("Actual value"), th("Unit"), th("Nominal"), th(""));
        List<Param> sel = new ArrayList<>();
        ParamGraph graph = new ParamGraph(core, u, sel, graphColors);
        graph.setPrefHeight(graphHeight);
        int r = 1;
        for (Param pa : u.ecu.params()) {
            CheckBox cb = new CheckBox();
            if (sel.size() < 2 && pa.amp() > 0) { sel.add(pa); cb.setSelected(true); }
            core.trend(u, pa);
            cb.selectedProperty().addListener((o, a, b) -> {
                if (b && sel.size() >= 4) { cb.setSelected(false); toast("Max. 4 values in the graph"); return; }
                if (b) sel.add(pa); else sel.remove(pa);
            });
            Label val = value("");
            Label stt = td("");
            Runnable up = () -> {
                double x = core.value(u, pa);
                boolean ok = core.inRange(pa, x) || (!core.engine.get() && x == 0);
                val.setText(pa.unit().isEmpty() ? (pa.max() == 1 && pa.min() == 1 ? (x >= 0.5 ? "OK" : "fault") : DiagCore.fmt(pa, x)) : DiagCore.fmt(pa, x));
                val.pseudoClassStateChanged(PseudoClass.getPseudoClass("bad"), !ok);
                stt.setText(ok ? "✔" : "✘");
                stt.getStyleClass().setAll(p + "-td", ok ? p + "-ok" : p + "-bad");
            };
            live.add(up);
            up.run();
            g.addRow(r++, cb, td(pa.name()), val, key(pa.unit()), key(rangeText(pa)), stt);
        }
        live.add(graph::draw);
        Label eng = key(core.engine.get() ? "Engine running — values at idle" : "Engine stopped — start the engine for running values");
        HBox bar = new HBox(10, eng, grow(), btn(core.engine.get() ? "Stop engine" : "Start engine", p + "-ghost", () -> core.setEngine(!core.engine.get())));
        bar.setAlignment(Pos.CENTER_LEFT);
        v.getChildren().addAll(bar, graph, g);
        return v;
    }

    // ------------------------------------------------------------------ actuators

    protected Node actuatorPanel(Unit u) {
        VBox v = new VBox(10);
        if (u.ecu.actuators().isEmpty()) { v.getChildren().add(key("This control unit has no actuator tests.")); return v; }
        v.getChildren().add(runningBox());
        if (core.actuatorPending()) {
            Label q = h("Did you observe: " + core.pendingActuatorName() + "?");
            v.getChildren().add(new VBox(8, q, new HBox(10, btn("✔ OK — reaction observed", p + "-primary", () -> core.actuatorResult(true)),
                    btn("✘ NOT OK — no reaction", p + "-ghost", () -> core.actuatorResult(false)))));
        }
        GridPane g = grid();
        g.addRow(0, th("Actuator"), th("Activation"), th("Duration"), th("Check"), th("Last result"), th(""));
        int r = 1;
        for (Actuator a : u.ecu.actuators()) {
            String last = core.actions.stream().filter(x -> x.kind().equals("Actuator test") && x.name().equals(a.name()) && x.unit().equals(u.name()))
                    .reduce((x, y) -> y).map(x -> x.ok() ? "✔ OK" : "✘ NOT OK").orElse("not tested");
            Label lr = td(last);
            if (last.startsWith("✔")) lr.getStyleClass().add(p + "-ok");
            if (last.startsWith("✘")) lr.getStyleClass().add(p + "-bad");
            Button b = btn("Start", p + "-ghost", () -> core.actuator(u, a));
            b.setDisable(core.running.get() != null || core.actuatorPending());
            g.addRow(r++, td(a.name()), key(a.description()), key(DiagCore.f0(a.seconds()) + " s"), key(a.observe()), lr, b);
        }
        v.getChildren().add(g);
        return v;
    }

    // ------------------------------------------------------------------ service functions / coding

    /** Adjustments, special functions and service interval reset of one unit (or of all units with a category filter). */
    protected Node servicePanel(Unit only, String categoryFilter) {
        VBox v = new VBox(12);
        v.getChildren().add(runningBox());
        List<Object[]> list = new ArrayList<>();
        for (Unit u : core.units) {
            if (only != null && u != only) continue;
            for (Service s : u.ecu.services()) if (categoryFilter == null || s.category().equals(categoryFilter)) list.add(new Object[]{u, s});
        }
        if (list.isEmpty()) { v.getChildren().add(key("No " + (categoryFilter == null ? "functions" : categoryFilter.toLowerCase()) + " for this " + (only == null ? "vehicle" : "control unit") + ".")); return v; }
        for (Object[] o : list) {
            Unit u = (Unit) o[0];
            Service s = (Service) o[1];
            boolean done = core.actions.stream().anyMatch(a -> a.name().equals(s.name()) && a.unit().equals(u.name()) && a.ok());
            Label t = h(s.name() + (done ? "  ✔" : ""));
            Label sub = key(u.name() + " · " + s.category() + " · approx. " + DiagCore.f0(s.seconds()) + " s");
            VBox pre = new VBox(4);
            List<CheckBox> checks = new ArrayList<>();
            for (String c : s.preconditions()) {
                CheckBox cb = new CheckBox(c);
                cb.getStyleClass().add(p + "-check");
                checks.add(cb);
                pre.getChildren().add(cb);
            }
            VBox steps = new VBox(2);
            int i = 1;
            for (String st : s.steps()) steps.getChildren().add(key(i++ + ". " + st));
            Button go = btn(done ? "Run again" : "Start function", p + "-primary", () -> core.service(u, s, checks.stream().map(CheckBox::isSelected).toList()));
            go.setDisable(core.running.get() != null);
            HBox cols = new HBox(30, new VBox(4, key("Preconditions"), pre), new VBox(4, key("Procedure"), steps));
            VBox card = new VBox(8, t, sub, cols, go);
            card.getStyleClass().add(p + "-card");
            v.getChildren().add(card);
        }
        return v;
    }

    protected Node codingPanel(Unit u) {
        VBox v = new VBox(10);
        v.getChildren().add(runningBox());
        GridPane g = grid();
        g.addRow(0, key("Control unit"), td(u.name() + " · " + u.partNo));
        g.addRow(1, key("Coding as delivered"), td(u.coding));
        g.addRow(2, key("Coding in the control unit"), td(u.codingNow));
        HBox bytes = new HBox(6);
        for (int i = 0; i < u.codingNow.length(); i += 2) {
            int b = Integer.parseInt(u.codingNow.substring(i, i + 2), 16);
            Label l = td("Byte " + i / 2 + "\n" + u.codingNow.substring(i, i + 2) + "\n" + String.format("%8s", Integer.toBinaryString(b)).replace(' ', '0'));
            l.getStyleClass().add(p + "-byte");
            bytes.getChildren().add(l);
        }
        TextField tf = new TextField(u.coding);
        tf.setPrefColumnCount(14);
        boolean lost = core.faultsOf(u).stream().anyMatch(f -> f.code().equals("B2477"));
        Label hint = key(lost ? "Coding lost (B2477) — write the coding as delivered (from the vehicle order data)." : "Variant coding: equipment and country variant of the control unit.");
        hint.setWrapText(true);
        Button w = btn("Write coding", p + "-primary", () -> core.writeCoding(u, tf.getText()));
        w.setDisable(core.running.get() != null);
        HBox row = new HBox(10, key("New coding"), tf, w);
        row.setAlignment(Pos.CENTER_LEFT);
        v.getChildren().addAll(g, bytes, hint, row);
        return v;
    }

    /** Progress of the running actuator / function. */
    protected Node runningBox() {
        VBox b = new VBox(6);
        ProgressBar pb = new ProgressBar();
        pb.setMaxWidth(Double.MAX_VALUE);
        pb.progressProperty().bind(core.runProgress);
        Label n = h("");
        Label s = key("");
        Button abort = btn("Abort", p + "-ghost", core::abortRun);
        Runnable u = () -> {
            boolean on = core.running.get() != null;
            b.setVisible(on);
            b.setManaged(on);
            if (on) { n.setText("▶ " + core.running.get()); s.setText(core.runStep.get()); }
        };
        live.add(u);
        u.run();
        b.getChildren().addAll(new HBox(10, n, grow(), abort), pb, s);
        b.getStyleClass().add(p + "-card");
        return b;
    }

    // ------------------------------------------------------------------ OBD / history / protocol

    protected Node readinessPanel() {
        GridPane g = grid();
        g.addRow(0, th("Monitor"), th("At first scan"), th("Now"));
        List<String> names = core.monitorNames();
        for (int i = 0; i < names.size(); i++) {
            boolean b = i < core.monitorsBefore.size() && core.monitorsBefore.get(i), a = i < core.monitors.size() && core.monitors.get(i);
            Label lb = td(b ? "complete" : "incomplete"), la = td(a ? "complete" : "incomplete");
            lb.getStyleClass().add(b ? p + "-ok" : p + "-warn");
            la.getStyleClass().add(a ? p + "-ok" : p + "-warn");
            g.addRow(i + 1, td(names.get(i)), lb, la);
        }
        boolean mil = core.openFaults().stream().anyMatch(f -> f.unit.ecu.id().equals("ENG") && f.persistent);
        Label m = td("MIL (engine warning lamp): " + (mil ? "ON" : "OFF"));
        m.getStyleClass().add(mil ? p + "-bad" : p + "-ok");
        Label n = key(core.cleared > 0 ? "Fault memory was cleared: readiness monitors are reset and complete again after a drive cycle." : "OBD mode $01 PID $01 / $41.");
        n.setWrapText(true);
        return new VBox(10, h("OBD readiness"), m, g, n);
    }

    protected Node historyPanel(String title) {
        VBox v = new VBox(10, h(title));
        TableView<Action> t = new TableView<>(FXCollections.observableArrayList(core.actions));
        t.getStyleClass().add(p + "-table");
        t.getColumns().add(acol("Time", Action::time, 80));
        t.getColumns().add(acol("System", Action::unit, 170));
        t.getColumns().add(acol("Kind", Action::kind, 140));
        t.getColumns().add(acol("Function", Action::name, 260));
        t.getColumns().add(acol("Result", Action::result, 260));
        t.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        t.setPlaceholder(new Label("No functions executed yet"));
        t.setPrefHeight(220);
        ListView<String> log = new ListView<>(FXCollections.observableArrayList(core.history));
        log.getStyleClass().add(p + "-log");
        log.setPrefHeight(260);
        v.getChildren().addAll(t, section("Session log (read – clear – read)"), log);
        return v;
    }

    protected Node protocolPanel() {
        boolean ok = core.passed();
        Label verdict = new Label(ok ? "✔  No active faults — diagnosis OK" : "✘  " + core.openFaults().size() + " fault code(s) remain");
        verdict.getStyleClass().addAll(p + "-verdict", ok ? p + "-verdict-ok" : p + "-verdict-bad");
        verdict.setMaxWidth(Double.MAX_VALUE);
        boolean noOrder = core.job.get() == null;
        GridPane g = grid();
        g.addRow(0, th("Code"), th("Control unit"), th("Fault text"), th("First scan"), th("Final scan"));
        int r = 1;
        for (Fault f : core.faults) {
            String after = f.present ? (f.cleared ? f.after : f.status.label) : f.repaired ? "repaired, cleared" : "cleared, not returned";
            Label la = td(after);
            la.getStyleClass().add(f.present ? p + "-bad" : p + "-ok");
            g.addRow(r++, td(f.code()), td(f.unit.name()), td(f.dtc.text()), td(f.before), la);
        }
        if (core.faults.isEmpty()) g.addRow(r, td("none"), td("all systems"), td("no fault codes stored"), td("no fault"), td("no fault"));
        Label sum = key(core.units.size() + " control units · " + core.scans + " scan(s) · " + core.cleared + " clear · " + core.actions.size() + " function(s) · battery "
                + DiagCore.f2(core.batteryV.get()) + " V · " + core.technician.get().name());
        sum.setWrapText(true);
        Button send = btn(noOrder ? "Finish (no work order)" : "Send protocol to DMS", p + "-primary", () -> core.post(null));
        Button back = btn("Back to diagnosis", p + "-ghost", core::back);
        Button discard = btn("Discard", p + "-ghost", core::cancel);
        VBox v = new VBox(14, verdict, g, sum, historyPanel("Functions performed"), new HBox(10, send, back, discard));
        if (noOrder) {
            Label n = new Label("Diagnosis without work order — the protocol is not sent to the DMS.");
            n.getStyleClass().add(p + "-bad");
            v.getChildren().add(1, n);
        }
        return v;
    }

    // ------------------------------------------------------------------ small helpers

    protected static String rangeText(Param pa) {
        if (pa.min() == 0 && pa.max() == 0) return "info";
        return DiagCore.fmt(pa, pa.min()) + " … " + DiagCore.fmt(pa, pa.max());
    }

    protected GridPane grid() {
        GridPane g = new GridPane();
        g.setHgap(18);
        g.setVgap(6);
        return g;
    }

    protected Region grow() {
        Region r = new Region();
        HBox.setHgrow(r, Priority.ALWAYS);
        return r;
    }

    protected ScrollPane scroll(Node n) {
        ScrollPane sc = new ScrollPane(n);
        sc.setFitToWidth(true);
        sc.getStyleClass().add(p + "-scroll");
        return sc;
    }

    protected Label h(String s) {
        Label l = new Label(s);
        l.getStyleClass().add(p + "-h");
        return l;
    }

    protected Label section(String s) {
        Label l = new Label(s);
        l.getStyleClass().add(p + "-section");
        return l;
    }

    protected Label th(String s) {
        Label l = new Label(s);
        l.getStyleClass().add(p + "-th");
        return l;
    }

    protected Label td(String s) {
        Label l = new Label(s);
        l.getStyleClass().add(p + "-td");
        return l;
    }

    protected Label key(String s) {
        Label l = new Label(s);
        l.getStyleClass().add(p + "-muted");
        return l;
    }

    protected Label value(String s) {
        Label l = new Label(s);
        l.getStyleClass().add(p + "-value");
        return l;
    }

    protected Button btn(String t, String cls, Runnable r) {
        Button b = new Button(t);
        for (String c : cls.split(" ")) b.getStyleClass().add(c);
        b.setOnAction(e -> r.run());
        return b;
    }

    protected void toast(String m) {
        Label l = new Label(m);
        l.getStyleClass().add(p + "-toast");
        l.setWrapText(true);
        l.setMaxWidth(440);
        toasts.getChildren().add(0, l);
        new Timeline(new KeyFrame(Duration.seconds(5), e -> toasts.getChildren().remove(l))).play();
    }

    private static TableColumn<OilJob, String> col(String n, Function<OilJob, String> f, double w) {
        TableColumn<OilJob, String> c = new TableColumn<>(n);
        c.setCellValueFactory(d -> new SimpleStringProperty(nz(f.apply(d.getValue()))));
        c.setPrefWidth(w);
        return c;
    }

    private static TableColumn<Unit, String> ucol(String n, Function<Unit, String> f, double w) {
        TableColumn<Unit, String> c = new TableColumn<>(n);
        c.setCellValueFactory(d -> new SimpleStringProperty(f.apply(d.getValue())));
        c.setPrefWidth(w);
        return c;
    }

    private static TableColumn<Fault, String> fcol(String n, Function<Fault, String> f, double w) {
        TableColumn<Fault, String> c = new TableColumn<>(n);
        c.setCellValueFactory(d -> new SimpleStringProperty(f.apply(d.getValue())));
        c.setPrefWidth(w);
        return c;
    }

    private static TableColumn<Action, String> acol(String n, Function<Action, String> f, double w) {
        TableColumn<Action, String> c = new TableColumn<>(n);
        c.setCellValueFactory(d -> new SimpleStringProperty(f.apply(d.getValue())));
        c.setPrefWidth(w);
        return c;
    }

    protected static String nz(String s) { return s == null || s.isBlank() ? "—" : s; }
}
