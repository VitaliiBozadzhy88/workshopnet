package com.workshopnet.balancer;

import com.workshopnet.balancer.BalancerCore.*;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;

/**
 * Beissbarth G.50 P: 19" touchscreen in the dark Beissbarth style with cyan accent — step guide
 * (order → four wheels → result), rotating wheel with laser position and auto stop, rim profile with
 * One Plane Balancing, value tiles and large touch buttons usable with gloves.
 */
public class G50View extends BalStationView {

    private final VBox stepper = new VBox(6);
    private final HBox strip = new HBox();
    private Node workPage;

    public G50View(BalancerCore core) {
        super(core, "sa");
        graphic = new WheelGraphic(core, Color.web("#1b2026"), Color.web("#0c0f12"), Color.web("#aeb8c2"), Color.web("#eef2f5"),
                Color.web("#00c3ff"), Color.web("#3ddc6a"), Color.web("#ff5a5a"), 10);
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
        Label app = new Label("One Plane Balancing");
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
        stepper.setPrefWidth(210);
        root.setLeft(stepper);

        Label prompt = new Label();
        prompt.textProperty().bind(core.prompt);
        prompt.getStyleClass().add("sa-prompt");
        prompt.setMaxWidth(Double.MAX_VALUE);
        prompt.setWrapText(true);

        VBox.setVgrow(graphic, Priority.ALWAYS);
        VBox card = new VBox(10, strip, graphic);
        card.getStyleClass().add("sa-card");
        HBox.setHgrow(card, Priority.ALWAYS);
        VBox side = valuePanel("sa-tile-v");
        side.getStyleClass().add("sa-card");
        side.setPrefWidth(290);
        side.setMinWidth(270);
        workPage = new HBox(14, card, side);

        action.getStyleClass().addAll("sa-btn-big", "sa-btn-primary");
        action.setOnAction(e -> continueOrSend());
        Region s2 = new Region();
        HBox.setHgrow(s2, Priority.ALWAYS);
        HBox bar = new HBox(12, btn("Cancel", "sa-btn-big sa-btn-danger", () -> core.cancel()),
                btn("◀", "sa-btn-big sa-btn", () -> core.turn(-15)), btn("▶", "sa-btn-big sa-btn", () -> core.turn(15)),
                btn("Auto stop", "sa-btn-big sa-btn", () -> core.position()), btn("Apply weight", "sa-btn-big sa-btn", () -> core.place()),
                btn("Respin", "sa-btn-big sa-btn", () -> core.respin()), s2, action);
        bar.setAlignment(Pos.CENTER_LEFT);

        VBox op = new VBox(ordersTable(() -> { showingOrders = false; refreshCenter(); }));
        VBox.setVgrow(op.getChildren().getFirst(), Priority.ALWAYS);
        orderPage = op;
        VBox center = new VBox(14, prompt, new StackPane(content, toasts), bar);
        VBox.setVgrow(center.getChildren().get(1), Priority.ALWAYS);
        center.setPadding(new Insets(18));
        root.setCenter(center);
    }

    @Override
    protected void refreshCenter() {
        strip.getChildren().setAll(wheelStrip("sa-cell"));
        HBox.setHgrow(strip.getChildren().getFirst(), Priority.ALWAYS);
        if (ordersShown()) content.getChildren().setAll(orderPage);
        else if (core.phase.get() == Phase.RESULT) {
            VBox v = new VBox(protocolPanel());
            v.getStyleClass().add("sa-card");
            v.setPadding(new Insets(22));
            ScrollPane sc = new ScrollPane(v);
            sc.setFitToWidth(true);
            sc.getStyleClass().add("sa-scroll");
            content.getChildren().setAll(sc);
        } else content.getChildren().setAll(workPage);
        renderSteps();
        live();
    }

    private void renderSteps() {
        stepper.getChildren().clear();
        String[] steps = {"Order", "Front left", "Front right", "Rear left", "Rear right", "Result"};
        int cur = ordersShown() ? 0 : core.phase.get() == Phase.RESULT ? 5 : core.wheel.get().ordinal() + 1;
        for (int i = 0; i < steps.length; i++) {
            Label num = new Label(i < cur ? "✓" : String.valueOf(i + 1));
            num.getStyleClass().add("sa-step-num");
            Label tx = new Label(steps[i]);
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
        Label info = new Label("G.50 P · 4.7 s cycle\nOne Plane: 1 weight when\ncouple ≤ 20 g\n← → turn · P auto stop\nA apply · Space START");
        info.getStyleClass().add("sa-muted");
        stepper.getChildren().addAll(s, info);
    }
}
