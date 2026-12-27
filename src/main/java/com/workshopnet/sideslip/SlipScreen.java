package com.workshopnet.sideslip;

import com.workshopnet.oil.JobSelection;
import com.workshopnet.oil.OilJob;
import com.workshopnet.sideslip.SideSlipCore.*;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.*;
import javafx.util.Duration;

import java.util.function.Function;

/** Panels shared by both side slip screens: work order list, result table, protocol, keys and toasts. */
public abstract class SlipScreen {

    protected final SideSlipCore core;
    protected final String p;
    protected final VBox toasts = new VBox(8);

    protected SlipScreen(SideSlipCore core, String cssPrefix) {
        this.core = core;
        this.p = cssPrefix;
        core.setNotifier(this::toast);
        toasts.setPickOnBounds(false);
        toasts.setAlignment(Pos.TOP_RIGHT);
        toasts.setPadding(new javafx.geometry.Insets(12));
    }

    protected abstract void refreshCenter();

    /** Continue key / button: drive over, next axle, result — on the result it sends the protocol. */
    protected void continueOrSend() {
        if (core.phase.get() == Phase.RESULT) core.post(null);
        else core.next();
    }

    public boolean handleKey(KeyEvent e) {
        if (e.getTarget() instanceof TextInputControl) return false;
        if (e.getEventType() != KeyEvent.KEY_PRESSED) return false;
        KeyCode c = e.getCode();
        if (c == KeyCode.ENTER || c == KeyCode.F12) { continueOrSend(); return true; }
        if (c == KeyCode.ESCAPE) { core.cancel(); return true; }
        if (c == KeyCode.UP) { core.driveSpeed.set(Math.min(12, core.driveSpeed.get() + 0.5)); return true; }
        if (c == KeyCode.DOWN) { core.driveSpeed.set(Math.max(2, core.driveSpeed.get() - 0.5)); return true; }
        return false;
    }

    protected Node ordersTable(Runnable afterSelect) {
        TableView<OilJob> t = new TableView<>(core.jobs);
        t.getStyleClass().add(p + "-table");
        JobSelection.keep(t.getSelectionModel(), core.jobs);
        t.getColumns().add(col("Order", OilJob::orderNo, 100));
        t.getColumns().add(col("Test", j -> j.description() == null || j.description().isBlank() ? "Side slip test" : j.description(), 160));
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
        t.setPlaceholder(new Label("No side slip tests in the work orders"));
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
        Label h = new Label("Side slip tests from the work orders");
        h.getStyleClass().add(p + "-h");
        return new VBox(12, new HBox(10, h, s, refresh, manual, go), t);
    }

    protected GridPane resultGrid() {
        GridPane g = new GridPane();
        g.setHgap(24);
        g.setVgap(8);
        String[] head = {"", "Speed", "Plate travel", "Side slip", "Toe equivalent", "Direction", ""};
        for (int i = 0; i < head.length; i++) {
            Label l = new Label(head[i]);
            l.getStyleClass().add(p + "-th");
            g.add(l, i, 0);
        }
        int r = 1;
        for (Axle a : Axle.values()) {
            AxleResult res = core.result(a).orElse(null);
            g.add(td(a.label), 0, r);
            if (res == null) { g.add(td("not measured"), 1, r++); continue; }
            g.add(td(SideSlipCore.f1(res.speedKmh()) + " km/h"), 1, r);
            g.add(td(SideSlipCore.signed(res.travelMm()) + " mm"), 2, r);
            Label s = td(SideSlipCore.signed(res.slip()) + " m/km");
            s.getStyleClass().add(Math.abs(res.slip()) <= SideSlipCore.GOOD ? p + "-ok" : SideSlipCore.ok(res.slip()) ? p + "-warn" : p + "-bad");
            g.add(s, 3, r);
            g.add(td(SideSlipCore.f2(res.toeDeg()) + " °"), 4, r);
            g.add(td(SideSlipCore.direction(res.slip())), 5, r);
            Label v = td(SideSlipCore.ok(res.slip()) ? "✔ OK" : "✘ adjust toe");
            v.getStyleClass().add(SideSlipCore.ok(res.slip()) ? p + "-ok" : p + "-bad");
            g.add(v, 6, r);
            r++;
        }
        return g;
    }

    protected Node protocolPanel(Runnable afterPost) {
        boolean ok = core.passed();
        Label verdict = new Label(ok ? "✔  Side slip test passed" : "✘  Side slip out of tolerance — toe adjustment required");
        verdict.getStyleClass().addAll(p + "-verdict", ok ? p + "-verdict-ok" : p + "-verdict-bad");
        verdict.setMaxWidth(Double.MAX_VALUE);
        boolean noOrder = core.job.get() == null;
        Button send = new Button(noOrder ? "Finish (no work order)" : "Send protocol to DMS");
        send.getStyleClass().add(p + "-primary");
        send.setOnAction(e -> core.post(afterPost));
        Button repeat = new Button("Repeat rear axle");
        repeat.getStyleClass().add(p + "-ghost");
        repeat.setOnAction(e -> core.repeat());
        Button cancel = new Button("Discard");
        cancel.getStyleClass().add(p + "-ghost");
        cancel.setOnAction(e -> { core.cancel(); if (afterPost != null) afterPost.run(); });
        Label w = new Label("Side slip: |s| ≤ 5 m/km good · ≤ 7 m/km acceptable · > 7 m/km adjust toe · drive-over 5–7 km/h · rejected runs: " + core.rejected.get());
        w.getStyleClass().add(p + "-muted");
        w.setWrapText(true);
        VBox v = new VBox(16, verdict, resultGrid(), w, new HBox(10, send, repeat, cancel));
        if (noOrder) {
            Label n = new Label("Test without work order — the protocol is not sent to the DMS. Start the test from the work order list to report it on an order.");
            n.getStyleClass().add(p + "-bad");
            n.setWrapText(true);
            v.getChildren().add(1, n);
        }
        return v;
    }

    protected String vehicleText() {
        OilJob j = core.job.get();
        var d = core.dossier.get();
        if (j == null) return core.withoutOrder.get() ? "TEST WITHOUT WORK ORDER" : "";
        return nz(j.plate()) + "  ·  " + (d == null ? nz(j.model()) : nz(d.v("make")) + " " + nz(d.v("variant")));
    }

    protected String phaseText() {
        return switch (core.phase.get()) {
            case IDLE -> "Select order";
            case READY -> "Drive over";
            case CROSSING -> "Measuring";
            case AXLE_DONE -> "Axle done";
            case RESULT -> "Result";
        };
    }

    protected Label td(String s) {
        Label l = new Label(s);
        l.getStyleClass().add(p + "-td");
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
