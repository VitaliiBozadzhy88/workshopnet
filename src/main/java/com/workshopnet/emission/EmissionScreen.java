package com.workshopnet.emission;

import com.workshopnet.emission.EmissionCore.*;
import com.workshopnet.model.Dossier;
import com.workshopnet.oil.OilJob;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.util.Duration;

import java.util.*;
import java.util.function.Function;

/**
 * Common part of both emission station screens: live value model (value, limit text, state), the
 * order list, visual inspection checklist, OBD panel, free-acceleration table and the protocol.
 * Subclasses provide their own shell, value display and colours ({@code p} = CSS class prefix).
 */
public abstract class EmissionScreen {

    /** One live value on screen. */
    protected record Value(String key, String name, String unit, Function<EmissionCore, Double> get, int decimals,
                           Function<EmissionCore, Double> max, Function<EmissionCore, String> limitText,
                           Function<EmissionCore, Boolean> ok) {}

    protected final EmissionCore core;
    protected final String p;
    protected final VBox toasts = new VBox(8);
    protected final TrendChart trend;

    protected EmissionScreen(EmissionCore core, String cssPrefix, boolean darkChart) {
        this.core = core;
        this.p = cssPrefix;
        this.trend = new TrendChart(darkChart);
        core.setNotifier(this::toast);
        toasts.setPickOnBounds(false);
        toasts.setAlignment(Pos.TOP_RIGHT);
        toasts.setPadding(new javafx.geometry.Insets(12));
    }

    /** Values shown for the current step. */
    protected List<Value> values() {
        Limits l = core.limits.get();
        List<Value> v = new ArrayList<>();
        Step s = core.step.get();
        v.add(new Value("rpm", "Engine speed", "rpm", c -> c.rpm.get(), 0, c -> 6000.0,
                c -> s == Step.HIGH_IDLE ? (int) l.hiMin() + " – " + (int) l.hiMax() : s == Step.IDLE ? (int) l.idleMin() + " – " + (int) l.idleMax()
                        : s == Step.CUTOFF ? (int) l.cutMin() + " – " + (int) l.cutMax() : "",
                c -> s == Step.HIGH_IDLE ? Boolean.valueOf(c.rpm.get() >= l.hiMin() && c.rpm.get() <= l.hiMax())
                        : s == Step.IDLE ? Boolean.valueOf(c.rpm.get() >= l.idleMin() && c.rpm.get() <= l.idleMax()) : (Boolean) null));
        v.add(new Value("oil", "Oil temperature", "°C", c -> c.oilTemp.get(), 0, c -> 120.0, c -> "≥ " + (int) l.oilMin(),
                c -> c.oilTemp.get() >= l.oilMin()));
        if (core.fuel.get() == Fuel.PETROL) {
            v.add(new Value("co", "CO", "%vol", c -> c.co.get(), 2, c -> 1.0, c -> "≤ " + EmissionCore.f2(l.coMax()), c -> c.co.get() <= l.coMax()));
            v.add(new Value("co2", "CO2", "%vol", c -> c.co2.get(), 1, c -> 20.0, c -> "", c -> null));
            v.add(new Value("hc", "HC", "ppm", c -> c.hc.get(), 0, c -> 500.0, c -> "", c -> null));
            v.add(new Value("o2", "O2", "%vol", c -> c.o2.get(), 2, c -> 25.0, c -> "", c -> null));
            v.add(new Value("lambda", "Lambda λ", "", c -> c.lambda.get(), 3, c -> 1.2, c -> EmissionCore.f2(l.lambdaMin()) + " – " + EmissionCore.f2(l.lambdaMax()),
                    c -> c.lambda.get() == 0 ? (Boolean) null : Boolean.valueOf(c.lambda.get() >= l.lambdaMin() && c.lambda.get() <= l.lambdaMax())));
        } else {
            v.add(new Value("k", "Opacity k", "m⁻¹", c -> c.k.get(), 2, c -> Math.max(1, l.kMax() * 2), c -> "≤ " + EmissionCore.f2(l.kMax()),
                    c -> c.k.get() <= l.kMax()));
            v.add(new Value("n", "Opacity N", "%", c -> (1 - Math.exp(-c.k.get() * 0.43)) * 100, 1, c -> 100.0, c -> "", c -> null));
            if (core.euro.get().contains("6")) {
                v.add(new Value("pn", "Particle count", "#/cm³", c -> c.pn.get(), 0, c -> 500_000.0, c -> "≤ 250 000", c -> c.pn.get() <= l.pnMax()));
            }
        }
        return v;
    }

    protected List<TrendChart.Series> series() {
        Limits l = core.limits.get();
        if (core.fuel.get() == Fuel.PETROL) {
            return List.of(new TrendChart.Series("CO %vol (×1)", 1, 1.0, l.coMax(), Color.web("#e8590c")),
                    new TrendChart.Series("HC ppm (÷500)", 2, 500, 0, Color.web("#7048e8")),
                    new TrendChart.Series("λ (0.8 … 1.2)", 3, 1.2, 0, Color.web("#2f9e44")),
                    new TrendChart.Series("rpm (÷6000)", 4, 6000, 0, Color.web("#1c7ed6")));
        }
        return List.of(new TrendChart.Series("k m⁻¹", 5, Math.max(1, l.kMax() * 2), l.kMax(), Color.web("#e8590c")),
                new TrendChart.Series("rpm (÷6000)", 4, 6000, 0, Color.web("#1c7ed6")));
    }

    // ------------------------------------------------------------------ shared panels

    protected Node ordersTable(Runnable afterSelect) {
        TableView<OilJob> t = new TableView<>(core.jobs);
        t.getStyleClass().add(p + "-table");
        com.workshopnet.oil.JobSelection.keep(t.getSelectionModel(), core.jobs);
        t.getColumns().add(col("Order", OilJob::orderNo, 100));
        t.getColumns().add(col("Test", j -> j.description() == null || j.description().isBlank() ? "AU" : j.description(), 170));
        t.getColumns().add(col("Licence plate", OilJob::plate, 120));
        t.getColumns().add(col("Vehicle", OilJob::model, 220));
        t.getColumns().add(col("Customer", OilJob::owner, 190));
        t.getColumns().add(col("Date", OilJob::date, 100));
        t.getColumns().add(col("Status", j -> switch (j.state()) {
            case NEW -> "waiting";
            case MINE -> "on this tester";
            case TAKEN -> "on " + nz(j.takenBy());
            case DONE -> "done (" + nz(j.takenBy()) + ")";
        }, 150));
        t.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        t.setPlaceholder(new Label("No emission tests in the work orders"));
        Button go = new Button("Start AU  ▶");
        go.getStyleClass().add(p + "-primary");
        go.setOnAction(e -> {
            OilJob j = t.getSelectionModel().getSelectedItem();
            if (j == null) { toast("Select an order"); return; }
            if (j.state() == OilJob.State.TAKEN || j.state() == OilJob.State.DONE) { toast("Order " + j.orderNo() + " is not available here"); return; }
            if (core.select(j) && afterSelect != null) afterSelect.run();
        });
        t.setRowFactory(tv -> {
            TableRow<OilJob> row = new TableRow<>();
            row.setOnMouseClicked(e -> { if (e.getClickCount() == 2) go.fire(); });
            return row;
        });
        Button petrol = new Button("Petrol without order");
        petrol.getStyleClass().add(p + "-ghost");
        petrol.setOnAction(e -> { core.manual(Fuel.PETROL, "Euro 6"); if (afterSelect != null) afterSelect.run(); });
        Button diesel = new Button("Diesel without order");
        diesel.getStyleClass().add(p + "-ghost");
        diesel.setOnAction(e -> { core.manual(Fuel.DIESEL, "Euro 6"); if (afterSelect != null) afterSelect.run(); });
        Button refresh = new Button("Refresh");
        refresh.getStyleClass().add(p + "-ghost");
        refresh.setOnAction(e -> core.refreshNow());
        Region s = new Region();
        HBox.setHgrow(s, Priority.ALWAYS);
        Label h = new Label("Emission tests (AU) from the work orders");
        h.getStyleClass().add(p + "-h2");
        VBox v = new VBox(12, new HBox(10, h, s, refresh, petrol, diesel, go), t);
        VBox.setVgrow(t, Priority.ALWAYS);
        return v;
    }

    protected Node vehiclePanel() {
        OilJob j = core.job.get();
        Dossier d = core.dossier.get();
        Limits l = core.limits.get();
        GridPane g = grid();
        int r = 0;
        r = row(g, r, "Work order", j == null ? "— (without order)" : j.orderNo() + " · position " + j.position());
        r = row(g, r, "Vehicle", d == null ? (j == null ? "—" : nz(j.model())) : nz(d.v("make")) + " " + nz(d.v("variant")));
        r = row(g, r, "Licence plate / VIN", j == null ? "—" : nz(j.plate()) + " · " + nz(j.vin()));
        r = row(g, r, "Engine", d == null ? "—" : nz(d.v("engine_code")) + " · " + nz(d.v("displacement")) + " · " + nz(d.v("power_kw")) + " kW");
        r = row(g, r, "Fuel / emission class", (core.fuel.get() == Fuel.PETROL ? "Petrol (G-Kat, OBD)" : "Diesel (OBD)") + " · " + core.euro.get());
        r = row(g, r, "First registration", d == null ? "—" : nz(d.v("first_registration")));
        r = row(g, r, "Mileage", d == null || d.v("mileage") == null ? "—" : d.v("mileage") + " km");
        GridPane lim = grid();
        int k = 0;
        k = row(lim, k, "Oil temperature", "≥ " + (int) l.oilMin() + " °C");
        k = row(lim, k, "Idle speed", (int) l.idleMin() + " – " + (int) l.idleMax() + " rpm");
        if (core.fuel.get() == Fuel.PETROL) {
            k = row(lim, k, "Increased idle", (int) l.hiMin() + " – " + (int) l.hiMax() + " rpm");
            k = row(lim, k, "CO at increased idle", "≤ " + EmissionCore.f2(l.coMax()) + " %vol");
            row(lim, k, "Lambda", EmissionCore.f2(l.lambdaMin()) + " – " + EmissionCore.f2(l.lambdaMax()));
        } else {
            k = row(lim, k, "Cut-off speed", (int) l.cutMin() + " – " + (int) l.cutMax() + " rpm");
            k = row(lim, k, "Opacity k (mean of 3)", "≤ " + EmissionCore.f2(l.kMax()) + " m⁻¹");
            if (core.euro.get().contains("6")) row(lim, k, "Particle count", "≤ 250 000 #/cm³");
        }
        return new HBox(24, box("Vehicle", g), box("Limit values (AU data)", lim));
    }

    protected Node visualPanel() {
        VBox v = new VBox(10);
        for (String item : core.visualItems()) {
            Label l = new Label(item);
            l.getStyleClass().add(p + "-item");
            ToggleGroup g = new ToggleGroup();
            ToggleButton ok = new ToggleButton("OK");
            ToggleButton nok = new ToggleButton("Not OK");
            ok.getStyleClass().addAll(p + "-tog", "ok");
            nok.getStyleClass().addAll(p + "-tog", "nok");
            ok.setToggleGroup(g);
            nok.setToggleGroup(g);
            String cur = core.visual.get(item);
            if ("OK".equals(cur)) ok.setSelected(true);
            if ("Not OK".equals(cur)) nok.setSelected(true);
            ok.setOnAction(e -> core.visual(item, true));
            nok.setOnAction(e -> core.visual(item, false));
            Region s = new Region();
            HBox.setHgrow(s, Priority.ALWAYS);
            HBox row = new HBox(10, l, s, ok, nok);
            row.setAlignment(Pos.CENTER_LEFT);
            row.getStyleClass().add(p + "-row");
            v.getChildren().add(row);
        }
        Button all = new Button("All OK");
        all.getStyleClass().add(p + "-ghost");
        all.setOnAction(e -> { core.visualItems().forEach(i -> core.visual(i, true)); refreshCenter(); });
        v.getChildren().add(all);
        return box("Visual inspection", v);
    }

    protected Node obdPanel() {
        GridPane g = grid();
        Label mil = new Label();
        mil.textProperty().bind(core.obdMil);
        Label rd = new Label();
        rd.textProperty().bind(core.obdReadiness);
        Label dtc = new Label();
        dtc.textProperty().bind(core.obdDtc);
        g.addRow(0, key("MIL (malfunction lamp)"), mil);
        g.addRow(1, key("Readiness codes"), rd);
        g.addRow(2, key("Fault memory"), dtc);
        g.addRow(3, key("Protocol"), new Label("ISO 15765-4 CAN 11/500 · OBD connector"));
        return box("OBD", g);
    }

    protected Node accelerationTable() {
        TableView<Acceleration> t = new TableView<>(core.accelerations);
        t.getStyleClass().add(p + "-table");
        TableColumn<Acceleration, String> c1 = new TableColumn<>("No.");
        c1.setCellValueFactory(d -> new javafx.beans.property.SimpleStringProperty(String.valueOf(d.getValue().no())));
        TableColumn<Acceleration, String> c2 = new TableColumn<>("k peak m⁻¹");
        c2.setCellValueFactory(d -> new javafx.beans.property.SimpleStringProperty(EmissionCore.f2(d.getValue().k())));
        TableColumn<Acceleration, String> c3 = new TableColumn<>("max rpm");
        c3.setCellValueFactory(d -> new javafx.beans.property.SimpleStringProperty(EmissionCore.f0(d.getValue().rpmMax())));
        TableColumn<Acceleration, String> c4 = new TableColumn<>("time s");
        c4.setCellValueFactory(d -> new javafx.beans.property.SimpleStringProperty(String.format(Locale.US, "%.1f", d.getValue().secondsToCutoff())));
        t.getColumns().addAll(List.of(c1, c2, c3, c4));
        t.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        t.setPlaceholder(new Label("No acceleration yet"));
        t.setPrefHeight(170);
        return t;
    }

    protected Node protocolPanel(Runnable afterPost) {
        boolean ok = core.passed();
        Label verdict = new Label(ok ? "✔  AU PASSED" : "✘  AU NOT PASSED");
        verdict.getStyleClass().addAll(p + "-verdict", ok ? "ok" : "bad");
        GridPane g = grid();
        int r = 0;
        for (Step s : core.sequence()) {
            if (s == Step.RESULT) continue;
            State st = core.states.get(s).get();
            Label v = new Label(switch (st) { case PASSED -> "✔ passed"; case FAILED -> "✘ failed"; case RUNNING -> "… running"; default -> "—"; });
            v.getStyleClass().add(st == State.FAILED ? p + "-bad" : st == State.PASSED ? p + "-ok" : p + "-muted");
            g.add(key(s.label), 0, r);
            g.add(v, 1, r);
            g.add(new Label(detail(s)), 2, r);
            r++;
        }
        boolean noOrder = core.job.get() == null;
        Button send = new Button(noOrder ? "Finish (no work order)" : "Send protocol to DMS");
        send.getStyleClass().add(p + "-primary");
        send.setOnAction(e -> core.post(afterPost));
        Button cancel = new Button("Discard");
        cancel.getStyleClass().add(p + "-ghost");
        cancel.setOnAction(e -> { core.cancel(); if (afterPost != null) afterPost.run(); });
        VBox v = new VBox(16, verdict, g, new HBox(10, send, cancel));
        if (noOrder) {
            Label w = new Label("Test without work order — the protocol is not sent to the DMS. Start the AU from the job list to report it on an order.");
            w.getStyleClass().add(p + "-bad");
            w.setWrapText(true);
            v.getChildren().add(1, w);
        }
        return box("Test protocol", v);
    }

    private String detail(Step s) {
        Map<String, Double> r = core.rec;
        return switch (s) {
            case ID -> core.fuel.get() + " · " + core.euro.get();
            case VISUAL -> core.visual.values().stream().filter("Not OK"::equals).count() + " defect(s)";
            case PREP -> r.containsKey("hc_residue") ? "HC residue " + EmissionCore.f0(r.get("hc_residue")) + " ppm" : "zero / leak / heat-up OK";
            case TEMP -> r.containsKey("oil_temp") ? EmissionCore.f0(r.get("oil_temp")) + " °C" : "";
            case OBD -> "MIL " + core.obdMil.get() + " · readiness " + core.obdReadiness.get();
            case IDLE -> r.containsKey("idle") ? EmissionCore.f0(r.get("idle")) + " rpm" : "";
            case HIGH_IDLE -> r.containsKey("co") ? "CO " + EmissionCore.f2(r.get("co")) + " %vol · λ " + String.format(Locale.US, "%.3f", r.get("lambda"))
                    + " · HC " + EmissionCore.f0(r.get("hc")) + " ppm · " + EmissionCore.f0(r.get("hi_rpm")) + " rpm" : "";
            case CUTOFF -> r.containsKey("cutoff") ? EmissionCore.f0(r.get("cutoff")) + " rpm" : "";
            case FREE_ACC -> r.containsKey("k_mean") ? "k mean " + EmissionCore.f2(r.get("k_mean")) + " m⁻¹ · spread " + EmissionCore.f2(r.get("k_spread")) : "";
            case PN -> r.containsKey("pn") ? EmissionCore.f0(r.get("pn")) + " #/cm³" : "";
            default -> "";
        };
    }

    // ------------------------------------------------------------------ helpers

    protected abstract void refreshCenter();

    /** Continue key / button: on the result step it sends the protocol (same as "Send protocol to DMS"). */
    protected void continueOrSend() {
        if (core.step.get() == Step.RESULT && core.states.get(Step.RESULT).get() != State.OPEN) core.post(null);
        else core.next();
    }

    public boolean handleKey(KeyEvent e) {
        if (e.getTarget() instanceof TextInputControl) return false;
        KeyCode c = e.getCode();
        boolean pressed = e.getEventType() == KeyEvent.KEY_PRESSED;
        if (c == KeyCode.SPACE) { core.throttle(pressed); return true; }
        if (!pressed) return false;
        if (c == KeyCode.F12 || c == KeyCode.ENTER) { continueOrSend(); return true; }
        return false;
    }

    protected Node box(String title, Node content) {
        Label t = new Label(title);
        t.getStyleClass().add(p + "-boxtitle");
        VBox v = new VBox(10, t, content);
        v.getStyleClass().add(p + "-box");
        HBox.setHgrow(v, Priority.ALWAYS);
        return v;
    }

    protected GridPane grid() {
        GridPane g = new GridPane();
        g.setHgap(18);
        g.setVgap(8);
        return g;
    }

    protected int row(GridPane g, int r, String k, String v) {
        g.add(key(k), 0, r);
        g.add(new Label(v), 1, r);
        return r + 1;
    }

    protected Label key(String s) {
        Label l = new Label(s);
        l.getStyleClass().add(p + "-muted");
        return l;
    }

    protected void toast(String m) {
        Label l = new Label(m);
        l.getStyleClass().add(p + "-toast");
        l.setWrapText(true);
        l.setMaxWidth(420);
        toasts.getChildren().add(0, l);
        new Timeline(new KeyFrame(Duration.seconds(5), e -> toasts.getChildren().remove(l))).play();
    }

    private static TableColumn<OilJob, String> col(String n, Function<OilJob, String> f, double w) {
        TableColumn<OilJob, String> c = new TableColumn<>(n);
        c.setCellValueFactory(d -> new javafx.beans.property.SimpleStringProperty(nz(f.apply(d.getValue()))));
        c.setPrefWidth(w);
        return c;
    }

    protected static String nz(String s) { return s == null || s.isBlank() ? "—" : s; }

    protected static String fmt(double v, int dec) {
        return String.format(Locale.US, "%." + dec + "f", v);
    }
}
