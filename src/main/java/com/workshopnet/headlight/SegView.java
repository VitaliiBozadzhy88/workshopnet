package com.workshopnet.headlight;

import com.workshopnet.headlight.HeadlightCore.*;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;

/**
 * Hella Gutmann SEG V: 8.4" touch display style — dark header with the Hella Gutmann name,
 * vehicle line from the car history, left step menu, large real-time camera image of the light
 * distribution with target lines turning green when the setting is correct, live values on the right
 * and big touch buttons at the bottom.
 */
public class SegView extends HlStationView {

    private final VBox steps = new VBox(4);
    private Node lampPage;

    public SegView(HeadlightCore core) {
        super(core, "seg", Color.web("#101418"), Color.web("#2c3742"), Color.web("#9fb0c0"), false);
        build();
        renderVehicle();
        refreshCenter();
    }

    private void build() {
        root.getStyleClass().add("seg-root");
        Label brand = new Label("HELLA GUTMANN");
        brand.getStyleClass().add("seg-brand");
        brand.setMinWidth(Region.USE_PREF_SIZE);
        Label dev = new Label("Digital headlamp adjustment  ·  " + core.sync.dLoc());
        dev.getStyleClass().add("seg-dev");
        dev.setMinWidth(Region.USE_PREF_SIZE);
        vehicle.getStyleClass().add("seg-vehicle");
        vehicle.setMinWidth(0);
        Region s = new Region();
        HBox.setHgrow(s, Priority.ALWAYS);
        HBox head = new HBox(16, brand, dev, vehicle, s, netLabel("seg-net"), techBox(), clock("seg-clock", "HH:mm"));
        head.setAlignment(Pos.CENTER_LEFT);
        head.getStyleClass().add("seg-head");
        Label prompt = new Label();
        prompt.textProperty().bind(core.prompt);
        prompt.getStyleClass().add("seg-prompt");
        prompt.setMaxWidth(Double.MAX_VALUE);
        prompt.setWrapText(true);
        root.setTop(new VBox(head, prompt));

        steps.getStyleClass().add("seg-steps");
        steps.setPrefWidth(210);
        root.setLeft(steps);

        Label camT = new Label("Live image · light distribution");
        camT.getStyleClass().add("seg-card-title");
        VBox cam = new VBox(8, camT, beam);
        VBox.setVgrow(beam, Priority.ALWAYS);
        cam.getStyleClass().add("seg-cam");
        HBox.setHgrow(cam, Priority.ALWAYS);
        VBox side = new VBox(18, valuePanel("seg-value"), screwPad("seg-pad"));
        side.getStyleClass().add("seg-card");
        side.setPrefWidth(300);
        side.setMinWidth(280);
        lampPage = new HBox(14, cam, side);

        action.getStyleClass().add("seg-action");
        action.setOnAction(e -> continueOrSend());
        Button measure = big("Measure", () -> core.measure());
        Button store = big("Store", () -> core.store());
        Button repeat = big("Repeat", () -> core.repeat());
        Button cancel = big("Cancel", () -> core.cancel());
        cancel.getStyleClass().add("seg-cancel");
        Button orders = big("Job list", () -> { showingOrders = true; refreshCenter(); });
        Region s2 = new Region();
        HBox.setHgrow(s2, Priority.ALWAYS);
        HBox bar = new HBox(10, orders, cancel, repeat, s2, measure, store, action);
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.getStyleClass().add("seg-bar");
        root.setBottom(bar);

        VBox op = new VBox(ordersTable(() -> { showingOrders = false; refreshCenter(); }));
        op.getStyleClass().add("seg-card");
        VBox.setVgrow(op.getChildren().getFirst(), Priority.ALWAYS);
        orderPage = op;
        StackPane c = new StackPane(content, toasts);
        c.setPadding(new Insets(14));
        root.setCenter(c);
    }

    private Button big(String t, Runnable r) {
        Button b = new Button(t);
        b.getStyleClass().add("seg-btn");
        b.setOnAction(e -> r.run());
        return b;
    }

    @Override
    protected void refreshCenter() {
        boolean orders = showingOrders || (core.job.get() == null && !core.withoutOrder.get());
        content.getChildren().setAll(orders ? orderPage : stepPage(lampPage, "seg-card"));
        renderSteps();
        live();
    }

    @Override
    protected void renderSteps() {
        steps.getChildren().clear();
        Label h = new Label("Procedure");
        h.getStyleClass().add("seg-steps-h");
        steps.getChildren().add(h);
        boolean orders = showingOrders || (core.job.get() == null && !core.withoutOrder.get());
        int cur = orders ? -1 : core.sequence().indexOf(core.step.get());
        for (int i = 0; i < core.sequence().size(); i++) {
            Step st = core.sequence().get(i);
            boolean done = i < cur;
            Label l = new Label((done ? "✓  " : (i + 1) + "  ") + st.label);
            l.getStyleClass().add("seg-step");
            if (i == cur) l.getStyleClass().add("seg-step-active");
            else if (done) l.getStyleClass().add(st.lamp() && core.lamp(st.side, st.beam).map(core::ok).orElse(true) || !st.lamp() ? "seg-step-done" : "seg-step-bad");
            l.setMaxWidth(Double.MAX_VALUE);
            steps.getChildren().add(l);
        }
        Region s = new Region();
        VBox.setVgrow(s, Priority.ALWAYS);
        Label t = new Label(core.type.get().label + " · nominal " + HeadlightCore.f1(core.nominal.get()) + " %\nMounting height " + HeadlightCore.f0(core.height.get()) + " cm\n↑ ↓ ← → adjust · M measure · S store");
        t.getStyleClass().add("seg-muted");
        steps.getChildren().addAll(s, t);
    }
}
