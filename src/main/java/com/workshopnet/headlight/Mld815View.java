package com.workshopnet.headlight;

import com.workshopnet.headlight.HeadlightCore.*;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;

/**
 * Beissbarth MLD 815 digital headlight tester in the ICperform style: dark UI with cyan accent,
 * vertical step guide, real-time CMOS camera image in false colours (isolux zones) with target
 * cross, value tiles (inclination, deviation, intensity, angles) and large action buttons.
 */
public class Mld815View extends HlStationView {

    private final VBox stepper = new VBox(6);
    private Node lampPage;

    public Mld815View(HeadlightCore core) {
        super(core, "sa", Color.web("#0b0e12"), Color.web("#25303a"), Color.web("#8a96a3"), true);
        build();
        renderVehicle();
        refreshCenter();
    }

    private void build() {
        root.getStyleClass().add("sa-root");
        Label brand = new Label("BEISSBARTH");
        brand.getStyleClass().add("sa-brand");
        brand.setMinWidth(Region.USE_PREF_SIZE);
        Label chip = new Label(core.model);
        chip.getStyleClass().add("sa-chip");
        chip.setMinWidth(Region.USE_PREF_SIZE);
        Label app = new Label("Digital headlight test");
        app.getStyleClass().add("sa-app");
        app.setMinWidth(Region.USE_PREF_SIZE);
        vehicle.getStyleClass().add("sa-vehicle");
        vehicle.setMinWidth(0);
        Region s = new Region();
        HBox.setHgrow(s, Priority.ALWAYS);
        HBox top = new HBox(14, brand, chip, app, vehicle, s, netLabel("sa-net"), techBox(), clock("sa-clock", "HH:mm"));
        top.setAlignment(Pos.CENTER_LEFT);
        top.getStyleClass().add("sa-top");
        root.setTop(top);
        stepper.getStyleClass().add("sa-stepper");
        stepper.setPrefWidth(230);
        root.setLeft(stepper);

        Label prompt = new Label();
        prompt.textProperty().bind(core.prompt);
        prompt.getStyleClass().add("sa-prompt");
        prompt.setMaxWidth(Double.MAX_VALUE);
        prompt.setWrapText(true);

        Label camT = new Label("CMOS camera · real time · isolux false colours");
        camT.getStyleClass().add("sa-card-title");
        VBox cam = new VBox(8, camT, beam);
        VBox.setVgrow(beam, Priority.ALWAYS);
        cam.getStyleClass().add("sa-card");
        HBox.setHgrow(cam, Priority.ALWAYS);
        VBox side = new VBox(18, valuePanel("sa-tile-v"), screwPad("sa-pad"));
        side.getStyleClass().add("sa-card");
        side.setPrefWidth(300);
        side.setMinWidth(280);
        lampPage = new HBox(14, cam, side);

        action.getStyleClass().addAll("sa-btn-big", "sa-btn-primary");
        action.setOnAction(e -> continueOrSend());
        Button measure = big("Measure", "sa-btn", () -> core.measure());
        Button repeat = big("Repeat", "sa-btn", () -> core.repeat());
        Button cancel = big("Cancel", "sa-btn-danger", () -> core.cancel());
        Region s2 = new Region();
        HBox.setHgrow(s2, Priority.ALWAYS);
        HBox bar = new HBox(12, cancel, repeat, s2, measure, action);
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.setPadding(new Insets(0, 18, 18, 18));
        root.setBottom(bar);

        VBox op = new VBox(ordersTable(() -> { showingOrders = false; refreshCenter(); }));
        VBox.setVgrow(op.getChildren().getFirst(), Priority.ALWAYS);
        orderPage = op;
        VBox center = new VBox(14, prompt, new StackPane(content, toasts));
        VBox.setVgrow(center.getChildren().get(1), Priority.ALWAYS);
        center.setPadding(new Insets(18));
        root.setCenter(center);
    }

    private Button big(String t, String cls, Runnable r) {
        Button b = new Button(t);
        b.getStyleClass().addAll("sa-btn-big", cls);
        b.setOnAction(e -> r.run());
        return b;
    }

    @Override
    protected void refreshCenter() {
        boolean orders = showingOrders || (core.job.get() == null && !core.withoutOrder.get());
        content.getChildren().setAll(orders ? orderPage : stepPage(lampPage, "sa-card"));
        renderSteps();
        live();
    }

    @Override
    protected void renderSteps() {
        stepper.getChildren().clear();
        boolean orders = showingOrders || (core.job.get() == null && !core.withoutOrder.get());
        int cur = orders ? -1 : core.sequence().indexOf(core.step.get());
        for (int i = 0; i < core.sequence().size(); i++) {
            Step st = core.sequence().get(i);
            Label num = new Label(i < cur ? "✓" : String.valueOf(i + 1));
            num.getStyleClass().add("sa-step-num");
            Label tx = new Label(st.label);
            tx.getStyleClass().add("sa-step-text");
            HBox h = new HBox(12, num, tx);
            h.setAlignment(Pos.CENTER_LEFT);
            h.getStyleClass().add("sa-step");
            if (i == cur) h.getStyleClass().add("sa-step-active");
            if (i < cur) h.getStyleClass().add("sa-step-done");
            stepper.getChildren().add(h);
        }
        Region s = new Region();
        VBox.setVgrow(s, Priority.ALWAYS);
        Label info = new Label("MLD 815 · ±1 cm / 10 m\n" + core.type.get().label + " · nominal " + HeadlightCore.f1(core.nominal.get()) + " %\n↑ ↓ ← → adjust\nM measure · S store · F5 orders");
        info.getStyleClass().add("sa-muted");
        stepper.getChildren().addAll(s, info);
    }
}
