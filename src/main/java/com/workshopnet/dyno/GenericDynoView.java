package com.workshopnet.dyno;

import com.workshopnet.dyno.DynoCore.*;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;

/**
 * Generic Workshop-Net Dyno — 4WD roller dyno in a dark touch dashboard: tab bar (Orders, Vehicle, Setup,
 * Run, Results, Speedometer, Log), big digital tiles, front / rear axle roller view with axle power split,
 * live power curve, driver controls and the result sheet.
 */
public class GenericDynoView extends DynoScreen {

    private static final String[] TABS = {"Orders", "Vehicle", "Setup", "Run", "Results", "Speedometer", "Log"};
    private String tab = "Orders";
    private final VBox tabs = new VBox(5);
    private final Button action = new Button();
    private Phase lastPhase = Phase.IDLE;

    public GenericDynoView(DynoCore core) {
        super(core, "gdy", Color.web("#151b22"), Color.web("#e6edf3"), Color.web("#ff7a1a"), Color.web("#2a333d"));
        build();
        renderVehicle();
        refreshCenter();
    }

    private void build() {
        root.getStyleClass().add("gdy-root");
        Label brand = new Label("WorkshopNet");
        brand.getStyleClass().add("gdy-brand");
        brand.setMinWidth(Region.USE_PREF_SIZE);
        Label dev = new Label("Dyno 4WD");
        dev.getStyleClass().add("gdy-chip");
        dev.setMinWidth(Region.USE_PREF_SIZE);
        vehicle.getStyleClass().add("gdy-vehicle");
        vehicle.setMinWidth(0);
        HBox top = new HBox(14, brand, dev, vehicle, grow(), netLabel("gdy-net"), techBox(), clock("gdy-clock"));
        top.setAlignment(Pos.CENTER_LEFT);
        top.getStyleClass().add("gdy-top");
        tabs.getStyleClass().add("gdy-tabs");
        Label prompt = new Label();
        prompt.textProperty().bind(core.prompt);
        prompt.getStyleClass().add("gdy-prompt");
        prompt.setMaxWidth(Double.MAX_VALUE);
        prompt.setWrapText(true);
        root.setTop(new VBox(top, prompt));
        tabs.setPrefWidth(210);
        root.setLeft(tabs);
        action.getStyleClass().add("gdy-primary");
        action.setOnAction(e -> primary());
        action.setMinWidth(Region.USE_PREF_SIZE);
        HBox bar = new HBox(10, btn("■ STOP", "gdy-stop", () -> { if (core.busy()) core.abort(); else core.cancel(); }),
                btn("Driver assist", "gdy-ghost", () -> core.setAssist(!core.assist.get())), grow(), action);
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.getStyleClass().add("gdy-bottom");
        StackPane st = new StackPane(content, toasts);
        content.setPadding(new Insets(14));
        root.setCenter(st);
        root.setBottom(bar);
    }

    @Override
    protected void primary() {
        Phase ph = core.phase.get();
        super.primary();
        if (ph == Phase.SETUP && core.phase.get() == Phase.PREP) tab = "Setup";
        if (ph == Phase.PREP && core.phase.get() != Phase.PREP) tab = "Run";
        refreshCenter();
    }

    @Override
    protected void refreshCenter() {
        live.clear();
        Phase ph = core.phase.get();
        if (ph == Phase.IDLE && !tab.equals("Log")) tab = "Orders";
        if (ph == Phase.SETUP && (tab.equals("Orders") || tab.equals("Run") || tab.equals("Results"))) tab = "Vehicle";
        if (ph == Phase.PREP && (tab.equals("Vehicle") || tab.equals("Orders") || tab.equals("Run"))) tab = "Setup";
        if ((ph == Phase.RUN || ph == Phase.DECISION) && !tab.equals("Log")) tab = core.test.get() == Test.SPEEDO || core.decision.get() == Decision.SPEEDO_ENTRY ? "Speedometer" : "Run";
        if (ph == Phase.RESULT && (lastPhase != Phase.RESULT || !tab.equals("Log") && !tab.equals("Speedometer"))) tab = "Results";
        lastPhase = ph;
        tabs.getChildren().clear();
        for (String t : TABS) {
            Button b = btn(t, "gdy-tab", () -> {
                if (core.phase.get() == Phase.IDLE && !t.equals("Orders") && !t.equals("Log")) { toast("Select a work order first"); return; }
                tab = t;
                refreshCenter();
            });
            if (t.equals(tab)) b.getStyleClass().add("gdy-tab-active");
            b.setMaxWidth(Double.MAX_VALUE);
            b.setAlignment(Pos.CENTER_LEFT);
            tabs.getChildren().add(b);
        }
        Node n = switch (tab) {
            case "Orders" -> card(ordersTable("Power test jobs", () -> { tab = "Vehicle"; refreshCenter(); }));
            case "Vehicle" -> scroll(card(new HBox(30, vehiclePanel(), new VBox(20, programPanel(), ambientPanel()))));
            case "Setup" -> scroll(card(new HBox(30, new VBox(16, checklist(), car3d()), new VBox(16, driverPanel(), loadSimPanel()))));
            case "Run" -> run();
            case "Results" -> results();
            case "Speedometer" -> scroll(card(speedoPage()));
            default -> card(new VBox(10, h("Log"), logList(600)));
        };
        content.getChildren().setAll(n);
        action.setText(switch (ph) {
            case IDLE -> "Select order";
            case SETUP -> "Setup ▶";
            case PREP -> "▶ Start tests";
            case RUN -> "measuring…";
            case DECISION -> "Confirm";
            case RESULT -> core.job.get() == null ? "Finish" : "Send to DMS ▶";
        });
        action.setDisable(ph == Phase.IDLE || ph == Phase.RUN);
    }

    private Node run() {
        HBox tiles = new HBox(12, tile("POWER", () -> DynoCore.f1((core.wheelKw + core.dragKw) * core.cf), "kW engine"), tile("WHEEL", () -> DynoCore.f1(core.wheelKw), "kW"),
                tile("TORQUE", () -> core.rpm > 900 ? DynoCore.f0((core.wheelKw + core.dragKw) * core.cf * 9549 / core.rpm) : "0", "Nm"),
                tile("RPM", () -> DynoCore.f0(core.rpm), "1/min"), tile("SPEED", () -> DynoCore.f1(core.v), "km/h"), tile("GEAR", () -> core.gear == 0 ? "N" : String.valueOf(core.gear), ""));
        PowerChart chart = new PowerChart(core, Color.web("#151b22"), Color.web("#2a333d"), Color.web("#e6edf3"));
        chart.setPrefHeight(300);
        live.add(chart::draw);
        VBox left = new VBox(12, h(core.test.get() == null ? "Live" : core.test.get().label + (core.test.get() == Test.POWER ? " · " + core.method.label : "")), chart, car3d());
        left.getStyleClass().add("gdy-card");
        HBox.setHgrow(left, Priority.ALWAYS);
        VBox right = new VBox(12, driverPanel(), liveValues());
        right.getStyleClass().add("gdy-card");
        right.setPrefWidth(470);
        VBox v = new VBox(12, tiles, new HBox(12, left, right));
        if (core.decision.get() != Decision.NONE) v.getChildren().add(0, decisionPanel());
        return scroll(v);
    }

    private final com.workshopnet.wn.CarPanel car3d = new com.workshopnet.wn.CarPanel(640, 300);

    /** Vehicle photo on the 4WD roller set: driven axle with live wheel power, rollers turning while the vehicle runs. */
    private Node car3d() {
        car3d.vehicle(core.make, core.variant + "|" + core.year, core.vBody, core.vWheelbase, core.vColor, 1);
        car3d.setRollers(true, true);
        car3d.clearMarkers();
        boolean fd = !core.drive.equals("RWD"), rd = !core.drive.equals("FWD");
        Color drv = Color.web("#ff7a1a"), free = Color.web("#9aa7b4");
        for (String w : new String[]{"FL", "FR", "RL", "RR"}) {
            boolean d = w.startsWith("F") ? fd : rd;
            car3d.marker("W" + w, "WHEEL_" + w, d ? drv : free, (w.startsWith("F") ? "Front axle" : "Rear axle") + (d ? " · driven" : " · free"), false);
        }
        Runnable upd = () -> {
            car3d.setSpin(core.v > 0.5);
            double kw = core.wheelKw;
            String f = DynoCore.f1(fd && rd ? kw * 0.5 : kw) + " kW";
            for (String w : new String[]{"FL", "FR", "RL", "RR"}) {
                boolean front = w.startsWith("F"), d = front ? fd : rd;
                car3d.markerText("W" + w, (front ? "Front axle" : "Rear axle") + (d ? " · driven · " + f + " · " + DynoCore.f0(core.v) + " km/h" : " · free"));
            }
        };
        upd.run();
        live.add(upd);
        car3d.legend("driven axle", drv, "free-running axle", free);
        car3d.setPrefHeight(330);
        return car3d;
    }

    private Node tile(String name, java.util.function.Supplier<String> val, String unit) {
        Label n = new Label(name);
        n.getStyleClass().add("gdy-tile-name");
        Label v = new Label(val.get());
        v.getStyleClass().add("gdy-tile-value");
        Label u = new Label(unit);
        u.getStyleClass().add("gdy-tile-unit");
        live.add(() -> v.setText(val.get()));
        VBox b = new VBox(2, n, v, u);
        b.getStyleClass().add("gdy-tile");
        HBox.setHgrow(b, Priority.ALWAYS);
        b.setMaxWidth(Double.MAX_VALUE);
        return b;
    }

    /** Front / rear axle rollers with roller speed and the power split of the driven axles. */
    private Node axles(double w, double h) {
        Canvas c = new Canvas(w, h);
        Runnable draw = () -> {
            GraphicsContext g = c.getGraphicsContext2D();
            g.setFill(Color.web("#151b22"));
            g.fillRect(0, 0, w, h);
            String d = core.drive.toUpperCase();
            double front = d.startsWith("AWD") ? 0.42 : d.startsWith("RWD") ? 0 : 1;
            double[] share = {front, 1 - front};
            String[] names = {"FRONT AXLE", "REAR AXLE"};
            for (int k = 0; k < 2; k++) {
                double x = 20 + k * (w / 2), cw = w / 2 - 40;
                boolean driven = share[k] > 0.01;
                g.setFill(Color.web(driven ? "#2a333d" : "#1d242c"));
                g.fillRoundRect(x, 30, cw, h - 50, 14, 14);
                double rot = (core.tick.get() * core.v / 50.0) % 360;
                for (int r = 0; r < 2; r++) {
                    double rx = x + 18 + r * (cw - 18 - 70), ry = h / 2 - 20;
                    g.setFill(Color.web("#3b4652"));
                    g.fillOval(rx, ry, 70, 70);
                    g.setStroke(Color.web(driven ? "#ff7a1a" : "#5b6673"));
                    g.setLineWidth(3);
                    for (int s = 0; s < 3; s++) {
                        double a = Math.toRadians(rot + s * 120);
                        g.strokeLine(rx + 35, ry + 35, rx + 35 + Math.cos(a) * 30, ry + 35 + Math.sin(a) * 30);
                    }
                }
                g.setFill(Color.web("#e6edf3"));
                g.setFont(Font.font("Arial", FontWeight.BOLD, 12));
                g.fillText(names[k] + (driven ? "  ·  driven " + DynoCore.f0(share[k] * 100) + " %" : "  ·  free-running"), x + 10, 22);
                g.setFont(Font.font("Arial", 12));
                g.fillText(String.format(java.util.Locale.US, "%.1f km/h   %.1f kW", core.v, core.wheelKw * share[k]), x + cw / 2 - 60, h - 26);
            }
        };
        live.add(draw);
        draw.run();
        return c;
    }

    private Node results() {
        PowerChart chart = new PowerChart(core, Color.web("#151b22"), Color.web("#2a333d"), Color.web("#e6edf3"));
        chart.setPrefHeight(360);
        VBox left = new VBox(12, h("Power curve"), chart, curveTable());
        left.getStyleClass().add("gdy-card");
        HBox.setHgrow(left, Priority.ALWAYS);
        VBox right = new VBox(14, core.phase.get() == Phase.RESULT ? sendBar() : new Label(), h("Result sheet"), resultTable(), ambientPanel());
        right.getStyleClass().add("gdy-card");
        right.setPrefWidth(660);
        right.setMinWidth(660);
        return scroll(new HBox(12, left, right));
    }

    private Node speedoPage() {
        VBox v = new VBox(12, h("Speedometer check · ECE R39"));
        if (core.decision.get() == Decision.SPEEDO_ENTRY) v.getChildren().add(decisionPanel());
        GridPane g = grid();
        g.addRow(0, th("Roller speed"), th("Indicated"), th("Deviation"), th("Allowed"), th(""));
        int r = 1;
        for (SpeedoPoint sp : core.speedo) {
            Label ok = td(sp.ok() ? "✔ OK" : "✘ NOT OK");
            ok.getStyleClass().add(sp.ok() ? "gdy-ok" : "gdy-bad");
            g.addRow(r++, td(DynoCore.f1(sp.actual()) + " km/h"), td(DynoCore.f0(sp.indicated()) + " km/h"), td((sp.deviation() >= 0 ? "+" : "") + DynoCore.f1(sp.deviation()) + " %"),
                    td("0 … +" + DynoCore.f0(sp.actual() * 0.1 + 4) + " km/h"), ok);
        }
        Label cur = value("");
        live.add(() -> cur.setText(String.format(java.util.Locale.US, "Roller %.1f km/h · speedometer (OBD) %.0f km/h", core.v, core.obdSpeedo())));
        v.getChildren().addAll(cur, g, driverPanel());
        return v;
    }

    private Node card(Node n) {
        VBox v = new VBox(n);
        v.getStyleClass().add("gdy-card");
        VBox.setVgrow(n, Priority.ALWAYS);
        return v;
    }
}
