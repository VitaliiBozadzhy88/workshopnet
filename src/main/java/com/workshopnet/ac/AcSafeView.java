package com.workshopnet.ac;

import com.workshopnet.ac.AcCore.*;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;

import java.util.ArrayList;
import java.util.List;

/**
 * Beissbarth ACSafe 10 (R1234yf): dark Beissbarth colour display with the 360° service-status light
 * (colour of the running programme step, flashing on a message), a step guide (Order → Vehicle →
 * Programme → Service → Diagnosis → Result), integrated vehicle database, A/C diagnosis with a pressure /
 * temperature graph and verdict, and the unit page (vessel, oils, maintenance).
 */
public class AcSafeView extends AcScreen {

    private static final String[] STEPS = {"Order", "Vehicle", "Programme", "Service", "Diagnosis", "Result", "Unit"};
    private int step = 0;
    private final VBox stepper = new VBox(6);
    private final Region light = new Region();
    private final Label lightText = new Label();
    private final Button action = new Button();
    private final List<double[]> perfTrace = new ArrayList<>();

    public AcSafeView(AcCore core) {
        super(core, "bac");
        build();
        renderVehicle();
        refreshCenter();
        core.tick.addListener((o, a, b) -> {
            if (core.current.get() == Step.PERF && core.phase.get() == Phase.RUNNING && b.intValue() % 4 == 0)
                perfTrace.add(new double[]{core.lp, core.hp, core.vent});
            if (b.intValue() % 6 == 0) updateLight();
        });
        core.current.addListener((o, a, b) -> { if (b == Step.PERF) perfTrace.clear(); });
    }

    private void build() {
        root.getStyleClass().add("bac-root");
        Label brand = new Label("BEISSBARTH");
        brand.getStyleClass().add("bac-brand");
        brand.setMinWidth(Region.USE_PREF_SIZE);
        Label chip = new Label(core.model.replace("Beissbarth ", "") + " · " + core.machineRefrigerant);
        chip.getStyleClass().add("bac-chip");
        chip.setMinWidth(Region.USE_PREF_SIZE);
        vehicle.getStyleClass().add("bac-vehicle");
        vehicle.setMinWidth(0);
        HBox top = new HBox(14, brand, chip, vehicle, grow(), netLabel("bac-net"), techBox(), clock("bac-clock", "HH:mm"));
        top.setAlignment(Pos.CENTER_LEFT);
        top.getStyleClass().add("bac-top");
        light.setPrefHeight(14);
        light.setMaxWidth(Double.MAX_VALUE);
        lightText.getStyleClass().add("bac-light-text");
        StackPane lightBar = new StackPane(light, lightText);
        root.setTop(new VBox(top, lightBar));
        stepper.getStyleClass().add("bac-stepper");
        stepper.setPrefWidth(210);
        root.setLeft(stepper);
        Label prompt = new Label();
        prompt.textProperty().bind(core.prompt);
        prompt.getStyleClass().add("bac-prompt");
        prompt.setMaxWidth(Double.MAX_VALUE);
        prompt.setWrapText(true);
        action.getStyleClass().addAll("bac-big", "bac-primary");
        action.setOnAction(e -> forward());
        Button pause = btn("Pause / Play", "bac-big bac-btn", core::pause);
        Button stop = btn("STOP", "bac-big bac-danger", () -> { if (core.busy()) core.abort(); else core.cancel(); });
        Button back = btn("◀ Back", "bac-big bac-btn", () -> { step = Math.max(0, step - 1); if (step == 0) showingOrders = true; refreshCenter(); });
        HBox bar = new HBox(12, stop, back, pause, grow(), action);
        bar.setAlignment(Pos.CENTER_LEFT);
        StackPane st = new StackPane(content, toasts);
        VBox center = new VBox(14, prompt, st, bar);
        VBox.setVgrow(st, Priority.ALWAYS);
        center.setPadding(new Insets(18));
        root.setCenter(center);
    }

    /** 360° status light: green suction, blue vacuum, red fill, white performance, amber flashing on a message. */
    private void updateLight() {
        Step s = core.current.get();
        boolean blink = (core.tick.get() / 25) % 2 == 0;
        String col, txt;
        switch (core.phase.get()) {
            case DECISION -> { col = blink ? "#ffb000" : "#5a3d00"; txt = "MESSAGE — technician required"; }
            case RESULT -> { col = core.passed() ? "#3ddc6a" : "#ff5a5a"; txt = core.passed() ? "SERVICE COMPLETED OK" : "SERVICE NOT OK"; }
            case RUNNING -> {
                if (core.paused.get()) { col = blink ? "#ffb000" : "#26313b"; txt = "PAUSE"; }
                else if (s == Step.VACUUM || s == Step.LEAK) { col = "#2a7bff"; txt = "VACUUM"; }
                else if (s == Step.OIL || s == Step.UV || s == Step.CHARGE) { col = "#ff3b3b"; txt = "CHARGE"; }
                else if (s == Step.PERF) { col = "#e6ebef"; txt = "PERFORMANCE TEST"; }
                else if (s == Step.HOSES) { col = "#ffd400"; txt = "HOSE CLEARING"; }
                else { col = "#2adf4a"; txt = "RECOVERY"; }
            }
            default -> { col = "#26313b"; txt = "READY"; }
        }
        light.setStyle("-fx-background-color: " + col + ";");
        lightText.setText(txt);
    }

    private void forward() {
        switch (step) {
            case 1 -> step = 2;
            case 2 -> { core.startService(); if (core.phase.get() == Phase.RUNNING) step = 3; }
            case 3 -> { if (core.phase.get() == Phase.DECISION && core.decision.get() == Decision.LEAK) core.leakRepaired(); }
            case 4 -> step = 5;
            case 5 -> core.post(null);
            default -> { }
        }
        refreshCenter();
    }

    @Override
    protected void primary() { forward(); }

    @Override
    protected void refreshCenter() {
        live.clear();
        Phase ph = core.phase.get();
        if (ordersShown() && step != 6) step = 0;
        else if (ph == Phase.RUNNING || ph == Phase.DECISION) { if (step != 6) step = 3; }
        else if (ph == Phase.RESULT && step < 4) step = 4;
        else if (ph == Phase.SETUP && (step == 0 || step >= 3) && step != 6) step = 1;
        renderSteps();
        Node n = switch (step) {
            case 0 -> card(ordersTable("A/C service jobs from the work orders", () -> { step = 1; showingOrders = false; refreshCenter(); }));
            case 1 -> scroll(card(new HBox(30, vehiclePanel(true), dbBox())));
            case 2 -> scroll(card(new HBox(30, programPanel(), vehiclePanel(false))));
            case 3 -> service();
            case 4 -> diagnosis();
            case 5 -> scroll(card(new HBox(30, protocolPanel(), printoutPanel())));
            default -> scroll(card(new HBox(30, machinePanel(), logPanel())));
        };
        content.getChildren().setAll(n);
        action.setText(switch (step) {
            case 0 -> "Select order";
            case 1 -> "Programme ▶";
            case 2 -> "Start service ▶";
            case 3 -> ph == Phase.DECISION && core.decision.get() == Decision.LEAK ? "Repaired → repeat ▶" : "running…";
            case 4 -> "Result ▶";
            case 5 -> core.job.get() == null ? "Finish ▶" : "Send to DMS ▶";
            default -> "—";
        });
        action.setDisable(step == 0 || step == 6 || (step == 3 && !(ph == Phase.DECISION && core.decision.get() == Decision.LEAK)));
        updateLight();
    }

    private void renderSteps() {
        stepper.getChildren().clear();
        for (int i = 0; i < STEPS.length; i++) {
            Label num = new Label(i < step && i < 6 ? "✓" : i == 6 ? "⚙" : String.valueOf(i + 1));
            num.getStyleClass().add("bac-step-num");
            Label tx = new Label(STEPS[i]);
            tx.getStyleClass().add("bac-step-text");
            HBox h = new HBox(12, num, tx);
            h.setAlignment(Pos.CENTER_LEFT);
            h.getStyleClass().add("bac-step");
            if (i == step) h.getStyleClass().add("bac-step-active");
            int target = i;
            h.setOnMouseClicked(e -> {
                if (target == 6) { step = 6; refreshCenter(); return; }
                if (core.busy() && target != 3) return;
                if (core.phase.get() == Phase.IDLE && target != 0) return;
                if (target == 5 && core.phase.get() != Phase.RESULT) return;
                step = target;
                showingOrders = target == 0;
                refreshCenter();
            });
            stepper.getChildren().add(h);
            if (i == 5) stepper.getChildren().add(new Separator());
        }
        Region s = new Region();
        VBox.setVgrow(s, Priority.ALWAYS);
        Label info = new Label("360° status light\n● green  recovery\n● blue   vacuum\n● red    charge\n● white  perf. test\n● amber  message\nEnter continue · Space pause\nEsc stop");
        info.getStyleClass().add("bac-muted");
        stepper.getChildren().addAll(s, info);
    }

    private Node dbBox() {
        VBox v = new VBox(8, h("Vehicle database"));
        String[][] rows = {{"VW Golf 8", "500"}, {"VW Polo VI", "420"}, {"Ford Galaxy III", "680"}, {"Mercedes A-Class", "480"}, {"BMW 7 Series", "750"}, {"Opel Astra L", "500"}};
        GridPane g = grid();
        int r = 0;
        for (String[] x : rows) g.addRow(r++, td(x[0]), td(x[1] + " g"), btn("take over", "bac-chipbtn", () -> core.setCharge(Integer.parseInt(x[1]))));
        v.getChildren().add(g);
        return v;
    }

    private Node service() {
        VBox left = new VBox(14, currentStep(), gauges(Color.web("#26313b"), Color.web("#e9eef2"), Color.web("#10161c"), 200));
        left.getStyleClass().add("bac-card");
        left.setPrefWidth(560);
        VBox right = new VBox(12, h("Programme steps"), stepList());
        right.getStyleClass().add("bac-card");
        HBox.setHgrow(right, Priority.ALWAYS);
        VBox v = new VBox(14, new HBox(14, left, right));
        if (core.decision.get() != Decision.NONE) v.getChildren().add(0, decisionPanel());
        v.getChildren().add(card(logPanel()));
        return scroll(v);
    }

    /** A/C diagnosis: LP / HP / vent graph of the performance test and the verdict. */
    private Node diagnosis() {
        Canvas cv = new Canvas(760, 300);
        drawTrace(cv.getGraphicsContext2D(), cv.getWidth(), cv.getHeight());
        VBox g = new VBox(10, h("A/C diagnosis · performance test graph"), cv);
        g.getStyleClass().add("bac-card");
        HBox v = new HBox(14, g, card(perfPanel()));
        return scroll(new VBox(14, v, card(new HBox(30, stepList()))));
    }

    private void drawTrace(GraphicsContext g, double w, double h) {
        g.setFill(Color.web("#10161c"));
        g.fillRect(0, 0, w, h);
        g.setStroke(Color.web("#26313b"));
        for (int i = 0; i <= 10; i++) g.strokeLine(40 + (w - 50) * i / 10, 10, 40 + (w - 50) * i / 10, h - 25);
        for (int i = 0; i <= 6; i++) g.strokeLine(40, 10 + (h - 35) * i / 6, w - 10, 10 + (h - 35) * i / 6);
        g.setFont(Font.font(11));
        g.setFill(Color.web("#8a96a2"));
        for (int i = 0; i <= 6; i++) g.fillText(String.valueOf(30 - i * 5), 8, 14 + (h - 35) * i / 6);
        g.fillText("bar / °C        0 … 120 s performance test", 44, h - 8);
        if (perfTrace.isEmpty()) { g.fillText("Performance test not run in this service", 60, h / 2); return; }
        Color[] cols = {Color.web("#2a7bff"), Color.web("#ff5a5a"), Color.web("#3ddc6a")};
        String[] names = {"LP", "HP", "Vent °C"};
        for (int k = 0; k < 3; k++) {
            g.setStroke(cols[k]);
            g.setLineWidth(2);
            g.beginPath();
            for (int i = 0; i < perfTrace.size(); i++) {
                double x = 40 + (w - 50) * i / Math.max(1, perfTrace.size() - 1);
                double y = 10 + (h - 35) * (1 - Math.max(0, Math.min(30, perfTrace.get(i)[k])) / 30);
                if (i == 0) g.moveTo(x, y); else g.lineTo(x, y);
            }
            g.stroke();
            g.setFill(cols[k]);
            g.fillText(names[k] + " " + AcCore.f1(perfTrace.getLast()[k]), w - 260 + k * 85, 24);
        }
    }

    private Node card(Node n) {
        VBox v = new VBox(n);
        v.getStyleClass().add("bac-card");
        v.setPadding(new Insets(18));
        return v;
    }
}
