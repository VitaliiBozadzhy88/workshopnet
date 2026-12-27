package com.workshopnet.suspension;

import com.workshopnet.oil.JobSelection;
import com.workshopnet.oil.OilJob;
import com.workshopnet.suspension.SuspensionCore.*;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.geometry.Pos;
import javafx.geometry.VPos;
import javafx.scene.Node;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.control.*;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.scene.text.TextAlignment;
import javafx.util.Duration;

import java.util.List;
import java.util.Locale;
import java.util.function.Function;

/**
 * Panels shared by the three suspension tester screens: work order list, per-wheel meter,
 * result table and protocol. Each brand view arranges them in its own frame and style
 * (CSS prefix {@code p}).
 */
public abstract class SuspScreen {

    protected final SuspensionCore core;
    protected final String p;
    protected final VBox toasts = new VBox(8);

    protected SuspScreen(SuspensionCore core, String cssPrefix) {
        this.core = core;
        this.p = cssPrefix;
        core.setNotifier(this::toast);
        toasts.setPickOnBounds(false);
        toasts.setAlignment(Pos.TOP_RIGHT);
        toasts.setPadding(new javafx.geometry.Insets(12));
    }

    protected abstract void refreshCenter();

    // ------------------------------------------------------------------ actions

    /** Continue key / button: drive-on, next axle, result — on the result it sends the protocol. */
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
        return false;
    }

    // ------------------------------------------------------------------ shared panels

    protected Node ordersTable(Runnable afterSelect) {
        TableView<OilJob> t = new TableView<>(core.jobs);
        t.getStyleClass().add(p + "-table");
        JobSelection.keep(t.getSelectionModel(), core.jobs);
        t.getColumns().add(col("Order", OilJob::orderNo, 100));
        t.getColumns().add(col("Test", j -> j.description() == null || j.description().isBlank() ? "Suspension test" : j.description(), 160));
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
        t.setPlaceholder(new Label("No suspension tests in the work orders"));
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
        Label h = new Label("Suspension tests from the work orders");
        h.getStyleClass().add(p + "-h");
        return new VBox(12, new HBox(10, h, s, refresh, manual, go), t);
    }

    /** Result rows per axle: weight, left, right, difference, verdict. */
    protected GridPane resultGrid() {
        GridPane g = new GridPane();
        g.setHgap(22);
        g.setVgap(8);
        boolean eus = core.method == Method.EUSAMA;
        String[] head = {"", "Axle load", eus ? "Adhesion left" : "Damping D left", eus ? "Adhesion right" : "Damping D right",
                eus ? "Resonance L / R" : "Natural freq. L / R", "Difference", ""};
        for (int i = 0; i < head.length; i++) {
            Label l = new Label(head[i]);
            l.getStyleClass().add(p + "-th");
            g.add(l, i, 0);
        }
        int r = 1;
        for (Axle a : Axle.values()) {
            AxleResult res = core.result(a).orElse(null);
            g.add(td(a.label), 0, r);
            if (res == null) {
                g.add(td("—"), 1, r);
                r++;
                continue;
            }
            g.add(td(SuspensionCore.f0(res.weightKg()) + " kg"), 1, r);
            g.add(gradeLabel(res.left()), 2, r);
            g.add(gradeLabel(res.right()), 3, r);
            g.add(td(SuspensionCore.f1(res.left().resonanceHz()) + " / " + SuspensionCore.f1(res.right().resonanceHz()) + " Hz"), 4, r);
            Label d = td(SuspensionCore.f0(res.diff(core.method)) + " %  (≤ " + SuspensionCore.f0(core.diffLimit()) + ")");
            d.getStyleClass().add(res.diff(core.method) <= core.diffLimit() ? p + "-ok" : p + "-bad");
            g.add(d, 5, r);
            Label v = td(core.axleOk(res) ? "✔ OK" : "✘ NOT OK");
            v.getStyleClass().add(core.axleOk(res) ? p + "-ok" : p + "-bad");
            g.add(v, 6, r);
            r++;
        }
        return g;
    }

    protected Label gradeLabel(WheelResult w) {
        Grade gr = core.grade(w);
        String v = core.method == Method.EUSAMA ? SuspensionCore.f0(w.adhesion()) + " %" : SuspensionCore.f2(w.damping());
        Label l = td(v + "  " + switch (gr) { case GOOD -> "good"; case SUFFICIENT -> "sufficient"; case POOR -> "poor"; });
        l.getStyleClass().add(gr == Grade.GOOD ? p + "-ok" : gr == Grade.SUFFICIENT ? p + "-warn" : p + "-bad");
        return l;
    }

    protected Node protocolPanel(Runnable afterPost) {
        boolean ok = core.passed();
        Label verdict = new Label(ok ? "✔  Suspension test passed" : "✘  Suspension test NOT passed");
        verdict.getStyleClass().addAll(p + "-verdict", ok ? p + "-verdict-ok" : p + "-verdict-bad");
        verdict.setMaxWidth(Double.MAX_VALUE);
        boolean noOrder = core.job.get() == null;  // only reachable for a test without work order
        Button send = new Button(noOrder ? "Finish (no work order)" : "Send protocol to DMS");
        send.getStyleClass().add(p + "-primary");
        send.setOnAction(e -> core.post(afterPost));
        Button repeat = new Button("Repeat rear axle");
        repeat.getStyleClass().add(p + "-ghost");
        repeat.setOnAction(e -> core.repeatAxle());
        Button cancel = new Button("Discard");
        cancel.getStyleClass().add(p + "-ghost");
        cancel.setOnAction(e -> { core.cancel(); if (afterPost != null) afterPost.run(); });
        Label w = new Label(core.method == Method.EUSAMA
                ? "EUSAMA: ≥ 40 % good · 20–39 % sufficient · < 20 % poor · difference on one axle ≤ 20 %"
                : "Lehr damping ratio D: ≥ 0.10 OK · 0.08–0.10 borderline · < 0.08 failed · difference ≤ 25 %");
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

    // ------------------------------------------------------------------ meter

    /** Vertical per-wheel meter: adhesion 0–100 % with evaluation zones (EUSAMA) or amplitude 0–15 mm (LEHR). */
    protected class Meter extends Pane {
        private final Canvas c = new Canvas();
        private final Side side;
        private final Color bg, track, text, fill;

        public Meter(Side side, Color bg, Color track, Color text, Color fill) {
            this.side = side;
            this.bg = bg;
            this.track = track;
            this.text = text;
            this.fill = fill;
            getChildren().add(c);
            setMinSize(150, 200);
            setPrefWidth(190);
            core.tick.addListener(o -> draw());
        }

        @Override
        protected void layoutChildren() {
            c.setWidth(getWidth());
            c.setHeight(getHeight());
            draw();
        }

        void draw() {
            double w = c.getWidth(), h = c.getHeight();
            if (w < 20 || h < 60) return;
            GraphicsContext g = c.getGraphicsContext2D();
            g.setFill(bg);
            g.fillRect(0, 0, w, h);
            boolean eus = core.method == Method.EUSAMA;
            boolean active = core.simultaneous() ? core.phase.get() == Phase.SPIN_UP || core.phase.get() == Phase.MEASURING : core.side.get() == side;
            double vMax = eus ? 100 : 15;
            double live = (side == Side.LEFT ? core.liveL : core.liveR).get();
            double peak = (side == Side.LEFT ? core.peakL : core.peakR).get();
            AxleResult done = core.phase.get() == Phase.AXLE_DONE || core.phase.get() == Phase.RESULT ? (core.results.isEmpty() ? null : core.results.getLast()) : null;
            if (done != null) {
                WheelResult wr = side == Side.LEFT ? done.left() : done.right();
                peak = eus ? wr.adhesion() : wr.amplitudeMm();
                live = peak;
            }
            double weight = (side == Side.LEFT ? core.weightL : core.weightR).get();
            double tx = w / 2 - 26, tw = 52, ty = 40, th = h - 116;
            g.setFill(text);
            g.setTextAlign(TextAlignment.CENTER);
            g.setTextBaseline(VPos.TOP);
            g.setFont(Font.font("System", FontWeight.BOLD, 15));
            g.fillText(side == Side.LEFT ? "LEFT" : "RIGHT", w / 2, 10);
            g.setFill(track);
            g.fillRoundRect(tx, ty, tw, th, 8, 8);
            if (eus) {
                zone(g, tx, ty, tw, th, 0, SuspensionCore.EUSAMA_MIN, Color.web("#e5484d", 0.30), vMax);
                zone(g, tx, ty, tw, th, SuspensionCore.EUSAMA_MIN, SuspensionCore.EUSAMA_GOOD, Color.web("#f5a623", 0.28), vMax);
                zone(g, tx, ty, tw, th, SuspensionCore.EUSAMA_GOOD, 100, Color.web("#2fbf71", 0.22), vMax);
            }
            double v = Math.min(vMax, Math.max(0, live));
            g.setFill(active || done != null ? fill : Color.color(fill.getRed(), fill.getGreen(), fill.getBlue(), 0.35));
            double fh = v / vMax * th;
            g.fillRoundRect(tx + 10, ty + th - fh, tw - 20, fh, 6, 6);
            if (peak > 0) {
                double py = ty + th - Math.min(vMax, peak) / vMax * th;
                g.setStroke(text);
                g.setLineWidth(3);
                g.strokeLine(tx - 6, py, tx + tw + 6, py);
            }
            g.setFont(Font.font("System", FontWeight.BOLD, 24));
            g.setFill(text);
            String val = peak <= 0 ? "—" : eus ? SuspensionCore.f0(peak) + " %" : SuspensionCore.f1(peak) + " mm";
            g.fillText(val, w / 2, h - 68);
            g.setFont(Font.font("System", 12));
            g.fillText(eus ? "min. adhesion" : "max. amplitude", w / 2, h - 38);
            g.fillText(weight > 1 ? "wheel load " + SuspensionCore.f0(weight) + " kg" : "", w / 2, h - 20);
        }

        private void zone(GraphicsContext g, double x, double y, double w, double h, double a, double b, Color col, double vMax) {
            g.setFill(col);
            double y0 = y + h - b / vMax * h, y1 = y + h - a / vMax * h;
            g.fillRect(x, y0, w, y1 - y0);
        }
    }

    // ------------------------------------------------------------------ helpers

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

    protected String phaseText() {
        return switch (core.phase.get()) {
            case IDLE, DRIVE_ON -> "Drive on";
            case WEIGHING -> "Weighing";
            case SPIN_UP -> "Run-up";
            case MEASURING -> "Measuring";
            case AXLE_DONE -> "Drive off";
            case RESULT -> "Result";
        };
    }

    protected String vehicleText() {
        OilJob j = core.job.get();
        var d = core.dossier.get();
        if (j == null) return core.withoutOrder.get() ? "TEST WITHOUT WORK ORDER" : "";
        return nz(j.plate()) + "  ·  " + (d == null ? nz(j.model()) : nz(d.v("make")) + " " + nz(d.v("variant")));
    }

    private static TableColumn<OilJob, String> col(String n, Function<OilJob, String> f, double w) {
        TableColumn<OilJob, String> c = new TableColumn<>(n);
        c.setCellValueFactory(d -> new javafx.beans.property.SimpleStringProperty(nz(f.apply(d.getValue()))));
        c.setPrefWidth(w);
        return c;
    }

    protected static String nz(String s) { return s == null || s.isBlank() ? "—" : s; }

    protected static String fmt(double v, int dec) { return String.format(Locale.US, "%." + dec + "f", v); }

    protected static List<Axle> axles() { return List.of(Axle.values()); }
}
