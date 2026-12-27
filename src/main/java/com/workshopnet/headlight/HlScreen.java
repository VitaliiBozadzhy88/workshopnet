package com.workshopnet.headlight;

import com.workshopnet.headlight.HeadlightCore.*;
import com.workshopnet.oil.JobSelection;
import com.workshopnet.oil.OilJob;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.collections.FXCollections;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.*;
import javafx.util.Duration;

import java.util.Locale;
import java.util.function.Function;

/** Panels shared by the three headlight tester screens (CSS prefix {@code p}). */
public abstract class HlScreen {

    protected final HeadlightCore core;
    protected final String p;
    protected final VBox toasts = new VBox(8);

    protected HlScreen(HeadlightCore core, String cssPrefix) {
        this.core = core;
        this.p = cssPrefix;
        core.setNotifier(this::toast);
        toasts.setPickOnBounds(false);
        toasts.setAlignment(Pos.TOP_RIGHT);
        toasts.setPadding(new javafx.geometry.Insets(12));
    }

    protected abstract void refreshCenter();

    /** Continue key / button; on the result it sends the protocol. */
    protected void continueOrSend() {
        if (core.step.get() == Step.RESULT) core.post(null);
        else core.next();
    }

    /** Arrow keys turn the adjusting screws (0.05 % per step, Shift = 0.20 %); M measure; S store; Enter continue. */
    public boolean handleKey(KeyEvent e) {
        if (e.getTarget() instanceof TextInputControl) return false;
        if (e.getEventType() != KeyEvent.KEY_PRESSED) return false;
        double st = e.isShiftDown() ? 0.20 : 0.05;
        KeyCode c = e.getCode();
        switch (c) {
            case UP -> core.adjust(st, 0);
            case DOWN -> core.adjust(-st, 0);
            case LEFT -> core.adjust(0, -st);
            case RIGHT -> core.adjust(0, st);
            case M -> core.measure();
            case S -> core.store();
            case ENTER, F12 -> continueOrSend();
            case ESCAPE -> core.cancel();
            default -> { return false; }
        }
        return true;
    }

    // ------------------------------------------------------------------ panels

    protected Node ordersTable(Runnable afterSelect) {
        TableView<OilJob> t = new TableView<>(core.jobs);
        t.getStyleClass().add(p + "-table");
        JobSelection.keep(t.getSelectionModel(), core.jobs);
        t.getColumns().add(col("Order", OilJob::orderNo, 100));
        t.getColumns().add(col("Test", j -> j.description() == null || j.description().isBlank() ? "Headlight test" : j.description(), 160));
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
        t.setPlaceholder(new Label("No headlight tests in the work orders"));
        VBox.setVgrow(t, Priority.ALWAYS);
        Button go = new Button("Start test  ▶");
        go.getStyleClass().add(p + "-primary");
        go.setOnAction(e -> {
            OilJob j = t.getSelectionModel().getSelectedItem();
            if (j == null) { toast("Select a work order"); return; }
            if (core.select(j) && afterSelect != null) afterSelect.run();
        });
        t.setRowFactory(tv -> {
            TableRow<OilJob> row = new TableRow<>();
            row.setOnMouseClicked(e -> { if (e.getClickCount() == 2 && !row.isEmpty()) go.fire(); });
            return row;
        });
        Button manual = new Button("Test without order");
        manual.getStyleClass().add(p + "-ghost");
        manual.setOnAction(e -> { core.manual(); if (afterSelect != null) afterSelect.run(); });
        Button refresh = new Button("Refresh");
        refresh.getStyleClass().add(p + "-ghost");
        refresh.setOnAction(e -> core.refreshNow());
        Region s = new Region();
        HBox.setHgrow(s, Priority.ALWAYS);
        Label h = new Label("Headlight tests from the work orders");
        h.getStyleClass().add(p + "-h");
        return new VBox(12, new HBox(10, h, s, refresh, manual, go), t);
    }

    /** Vehicle data: headlamp type, nominal inclination, mounting height. */
    protected Node vehiclePanel() {
        ComboBox<Type> type = new ComboBox<>(FXCollections.observableArrayList(Type.values()));
        type.valueProperty().bindBidirectional(core.type);
        type.setConverter(new javafx.util.StringConverter<>() {
            public String toString(Type t) { return t == null ? "" : t.label; }
            public Type fromString(String s) { return null; }
        });
        Spinner<Double> nom = new Spinner<>(-3.0, 0.0, core.nominal.get(), 0.1);
        nom.valueProperty().addListener((o, a, b) -> core.nominal.set(b));
        core.nominal.addListener((o, a, b) -> { if (nom.getValue().doubleValue() != b.doubleValue()) nom.getValueFactory().setValue(b.doubleValue()); });
        nom.setEditable(true);
        Spinner<Double> hgt = new Spinner<>(40.0, 140.0, core.height.get(), 1.0);
        hgt.valueProperty().addListener((o, a, b) -> core.height.set(b));
        core.height.addListener((o, a, b) -> { if (hgt.getValue().doubleValue() != b.doubleValue()) hgt.getValueFactory().setValue(b.doubleValue()); });
        hgt.setEditable(true);
        GridPane g = new GridPane();
        g.setHgap(16);
        g.setVgap(10);
        g.addRow(0, key("Headlamp type"), type);
        g.addRow(1, key("Nominal inclination [%]"), nom);
        g.addRow(2, key("Mounting height [cm]"), hgt);
        Label hint = new Label("Nominal inclination from the label next to the headlamp or the manufacturer data; "
                + "automatic headlamp levelling (Xenon / LED) is set to the basic position by the diagnosis.");
        hint.getStyleClass().add(p + "-muted");
        hint.setWrapText(true);
        return new VBox(12, g, hint);
    }

    protected Node lampTable() {
        GridPane g = new GridPane();
        g.setHgap(18);
        g.setVgap(8);
        String[] head = {"", "Vertical (as found → final)", "Horizontal", "Intensity", ""};
        for (int i = 0; i < head.length; i++) {
            Label l = new Label(head[i]);
            l.getStyleClass().add(p + "-th");
            g.add(l, i, 0);
        }
        int r = 1;
        for (Side s : Side.values()) {
            for (Beam b : Beam.values()) {
                g.add(td(s.code + " · " + b.label), 0, r);
                Lamp l = core.lamp(s, b).orElse(null);
                if (l == null) { g.add(td("not measured yet"), 1, r++); continue; }
                Label v = td(HeadlightCore.pct(l.vBefore()) + "  →  " + HeadlightCore.pct(l.v()));
                v.getStyleClass().add(core.vOk(b, l.v(), true) ? p + "-ok" : p + "-bad");
                Label h = td(HeadlightCore.pct(l.h()));
                h.getStyleClass().add(core.hOk(b, l.h()) ? p + "-ok" : p + "-bad");
                Label in = td(HeadlightCore.f1(l.i()) + " kcd");
                in.getStyleClass().add(core.iOk(b, l.i()) ? p + "-ok" : p + "-bad");
                Label ok = td(core.ok(l) ? "✔ OK" : "✘ NOT OK");
                ok.getStyleClass().add(core.ok(l) ? p + "-ok" : p + "-bad");
                g.add(v, 1, r);
                g.add(h, 2, r);
                g.add(in, 3, r);
                g.add(ok, 4, r);
                r++;
            }
        }
        return g;
    }

    protected Node protocolPanel(Runnable afterPost) {
        boolean ok = core.passed();
        Label verdict = new Label(ok ? "✔  Headlight test passed" : "✘  Headlight test NOT passed");
        verdict.getStyleClass().addAll(p + "-verdict", ok ? p + "-verdict-ok" : p + "-verdict-bad");
        verdict.setMaxWidth(Double.MAX_VALUE);
        boolean noOrder = core.job.get() == null;
        Button send = new Button(noOrder ? "Finish (no work order)" : "Send protocol to DMS");
        send.getStyleClass().add(p + "-primary");
        send.setOnAction(e -> core.post(afterPost));
        Button repeat = new Button("Repeat measurement");
        repeat.getStyleClass().add(p + "-ghost");
        repeat.setOnAction(e -> core.repeat());
        Button cancel = new Button("Discard");
        cancel.getStyleClass().add(p + "-ghost");
        cancel.setOnAction(e -> { core.cancel(); if (afterPost != null) afterPost.run(); });
        Label w = new Label(String.format(Locale.US, "%s · nominal %.1f %% · low beam cut-off ±%.1f %% (test) / ±%.1f %% (adjust), kink ±%.1f %% · high beam centre ±%.1f / ±%.1f %% · "
                        + "intensity low ≥ %.0f kcd, high %.0f – %.0f kcd · floor compensation %s", core.type.get().label, core.nominal.get(),
                HeadlightCore.LOW_V_TEST, HeadlightCore.LOW_V_TOL, HeadlightCore.LOW_H_TOL, HeadlightCore.HIGH_V_TOL, HeadlightCore.HIGH_H_TOL,
                HeadlightCore.LOW_I_MIN, HeadlightCore.HIGH_I_MIN, HeadlightCore.HIGH_I_MAX, HeadlightCore.pct(core.level.get())));
        w.getStyleClass().add(p + "-muted");
        w.setWrapText(true);
        VBox v = new VBox(16, verdict, lampTable(), w, new HBox(10, send, repeat, cancel));
        if (noOrder) {
            Label n = new Label("Test without work order — the protocol is not sent to the DMS. Start the test from the work order list to report it on an order.");
            n.getStyleClass().add(p + "-bad");
            n.setWrapText(true);
            v.getChildren().add(1, n);
        }
        return v;
    }

    /** Text of the main action for the current state. */
    protected String actionText() {
        Step s = core.step.get();
        return switch (s) {
            case VEHICLE -> "Continue ▶";
            case ALIGN -> core.aligned.get() ? "Left low beam ▶" : "Start levelling ▶";
            case RESULT -> "Send to DMS ▶";
            default -> core.measured.get() ? "Store ▶" : "Measure ▶";
        };
    }

    protected String vehicleText() {
        OilJob j = core.job.get();
        var d = core.dossier.get();
        if (j == null) return core.withoutOrder.get() ? "TEST WITHOUT WORK ORDER" : "";
        return nz(j.plate()) + "  ·  " + (d == null ? nz(j.model()) : nz(d.v("make")) + " " + nz(d.v("variant")));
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
}
