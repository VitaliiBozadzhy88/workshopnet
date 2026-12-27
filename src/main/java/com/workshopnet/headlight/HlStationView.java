package com.workshopnet.headlight;

import com.workshopnet.headlight.HeadlightCore.*;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.css.PseudoClass;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.util.Duration;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Common layout of the headlight stations; the brand views give it their frame: header, step guide
 * (vertical list or horizontal tabs), camera image with live values and the action bar.
 */
public abstract class HlStationView extends HlScreen {

    protected final BorderPane root = new BorderPane();
    protected final StackPane content = new StackPane();
    protected final Label vehicle = new Label();
    protected final BeamView beam;
    protected final Map<String, Label> values = new LinkedHashMap<>();
    protected final Button action = new Button();
    protected final ProgressBar align = new ProgressBar(0);
    protected final Label alignLevel = new Label();
    protected Node orderPage;
    protected boolean showingOrders = true;

    protected HlStationView(HeadlightCore core, String prefix, Color camBg, Color camGrid, Color camText, boolean falseColour) {
        super(core, prefix);
        beam = new BeamView(core, camBg, camGrid, camText, falseColour);
        core.tick.addListener((o, a, b) -> live());
        core.step.addListener((o, a, b) -> refreshCenter());
        core.measured.addListener((o, a, b) -> refreshCenter());
        core.aligned.addListener((o, a, b) -> refreshCenter());
        core.active.addListener((o, a, b) -> { if (b) showingOrders = false; refreshCenter(); });
        core.job.addListener((o, a, b) -> { renderVehicle(); if (b == null && !core.withoutOrder.get()) { showingOrders = true; refreshCenter(); } });
        core.dossier.addListener((o, a, b) -> renderVehicle());
        core.withoutOrder.addListener((o, a, b) -> { renderVehicle(); if (!b && core.job.get() == null) { showingOrders = true; refreshCenter(); } });
        core.lamps.addListener((javafx.collections.ListChangeListener<Lamp>) c -> renderSteps());
    }

    public BorderPane getRoot() { return root; }

    /** Header pieces shared by the brands. */
    protected Label netLabel(String cls) {
        Label net = new Label();
        net.textProperty().bind(core.status);
        net.getStyleClass().add(cls);
        net.setMinWidth(Region.USE_PREF_SIZE);
        core.online.addListener((o, a, b) -> net.pseudoClassStateChanged(PseudoClass.getPseudoClass("off"), !b));
        return net;
    }

    protected ComboBox<Technician> techBox() {
        ComboBox<Technician> tech = new ComboBox<>(javafx.collections.FXCollections.observableArrayList(core.technicians));
        tech.valueProperty().bindBidirectional(core.technician);
        tech.setConverter(new javafx.util.StringConverter<>() {
            public String toString(Technician t) { return t == null ? "" : t.name(); }
            public Technician fromString(String s) { return null; }
        });
        tech.setMinWidth(Region.USE_PREF_SIZE);
        return tech;
    }

    protected Label clock(String cls, String pattern) {
        Label clock = new Label();
        clock.getStyleClass().add(cls);
        clock.setMinWidth(Region.USE_PREF_SIZE);
        Timeline t = new Timeline(new KeyFrame(Duration.seconds(1), e -> clock.setText(LocalTime.now().format(DateTimeFormatter.ofPattern(pattern)))));
        t.setCycleCount(Timeline.INDEFINITE);
        t.play();
        clock.setText(LocalTime.now().format(DateTimeFormatter.ofPattern(pattern)));
        return clock;
    }

    /** Live value list next to the camera image. */
    protected VBox valuePanel(String valueCls) {
        VBox box = new VBox(10);
        for (String k : new String[]{"Lamp", "Target vertical / horizontal", "Vertical", "Horizontal", "Intensity", "Status", "Floor compensation"}) {
            Label v = new Label("—");
            v.getStyleClass().add(valueCls);
            values.put(k, v);
            box.getChildren().add(new VBox(2, key(k), v));
        }
        return box;
    }

    /** Adjusting screw buttons (same as the arrow keys). */
    protected Node screwPad(String btnCls) {
        Button up = pad("▲", btnCls, () -> core.adjust(0.05, 0)), down = pad("▼", btnCls, () -> core.adjust(-0.05, 0));
        Button left = pad("◀", btnCls, () -> core.adjust(0, -0.05)), right = pad("▶", btnCls, () -> core.adjust(0, 0.05));
        GridPane g = new GridPane();
        g.setHgap(6);
        g.setVgap(6);
        g.add(up, 1, 0);
        g.add(left, 0, 1);
        g.add(right, 2, 1);
        g.add(down, 1, 2);
        Label l = key("Adjusting screws (arrow keys, Shift = coarse)");
        l.setWrapText(true);
        return new VBox(6, l, g);
    }

    private Button pad(String t, String cls, Runnable r) {
        Button b = new Button(t);
        b.getStyleClass().add(cls);
        b.setMinSize(46, 40);
        b.setOnAction(e -> r.run());
        return b;
    }

    /** Page for the current step. */
    protected Node stepPage(Node lampPage, String cardCls) {
        Step s = core.step.get();
        if (s == Step.VEHICLE) return card(cardCls, "Vehicle data", vehiclePanel());
        if (s == Step.ALIGN) {
            align.setMaxWidth(Double.MAX_VALUE);
            Label lv = alignLevel;
            lv.getStyleClass().setAll("label", p + "-muted");
            Label txt = new Label(core.aligned.get() ? "Device aligned to the vehicle — continue with the left low beam."
                    : "1. Place the device in front of the vehicle, about 30–70 cm from the headlamp.\n"
                    + "2. Switch on the alignment laser and turn the device until the laser line touches two symmetrical points of the vehicle.\n"
                    + "3. Start the electronic levelling — floor unevenness is compensated automatically.");
            txt.setWrapText(true);
            txt.getStyleClass().add(p + "-td");
            return card(cardCls, "Device alignment", new VBox(16, txt, align, lv));
        }
        if (s == Step.RESULT) {
            VBox v = new VBox(protocolPanel(null));
            ScrollPane sc = new ScrollPane(v);
            sc.setFitToWidth(true);
            sc.getStyleClass().add(p + "-scroll");
            return card(cardCls, "Test protocol", sc);
        }
        return lampPage;
    }

    protected VBox card(String cls, String title, Node n) {
        Label t = new Label(title);
        t.getStyleClass().add(p + "-card-title");
        VBox v = new VBox(12, t, n);
        v.getStyleClass().add(cls);
        VBox.setVgrow(n, Priority.ALWAYS);
        HBox.setHgrow(v, Priority.ALWAYS);
        return v;
    }

    protected abstract void renderSteps();

    protected void renderVehicle() { vehicle.setText(vehicleText()); }

    protected void live() {
        align.setProgress(core.alignProgress.get());
        alignLevel.setText("Floor compensation " + HeadlightCore.pct(core.level.get()) + (core.aligned.get() ? "  ·  levelled" : ""));
        Step s = core.step.get();
        if (!values.isEmpty()) {
            values.get("Lamp").setText(s.lamp() ? s.label : "—");
            values.get("Target vertical / horizontal").setText(s.lamp() ? HeadlightCore.pct(core.targetV(s.beam)) + " / " + HeadlightCore.pct(0) : "—");
            values.get("Vertical").setText(s.lamp() ? HeadlightCore.pct(core.v.get()) : "—");
            values.get("Horizontal").setText(s.lamp() ? HeadlightCore.pct(core.h.get()) : "—");
            values.get("Intensity").setText(s.lamp() ? HeadlightCore.f1(core.intensity.get()) + " kcd" : "—");
            Label st = values.get("Status");
            st.setText(!s.lamp() ? "—" : !core.measured.get() ? "press Measure" : core.liveOk() ? "✔ in tolerance" : "✘ adjust");
            st.pseudoClassStateChanged(PseudoClass.getPseudoClass("bad"), s.lamp() && core.measured.get() && !core.liveOk());
            st.pseudoClassStateChanged(PseudoClass.getPseudoClass("good"), s.lamp() && core.measured.get() && core.liveOk());
            values.get("Floor compensation").setText(HeadlightCore.pct(core.level.get()));
        }
        action.setText(actionText());
    }

    @Override
    public boolean handleKey(KeyEvent e) {
        if (e.getEventType() == KeyEvent.KEY_PRESSED && e.getCode() == KeyCode.F5) {
            showingOrders = true;
            refreshCenter();
            return true;
        }
        return super.handleKey(e);
    }

    protected Insets pad(double v) { return new Insets(v); }
}
