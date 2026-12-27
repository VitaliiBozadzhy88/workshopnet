package com.workshopnet.balancer;

import com.workshopnet.balancer.BalancerCore.*;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;

/**
 * Hofmann geodyna 7600P: touchscreen video display with large digits — dark screen, Hofmann red,
 * wheel strip (FL FR RL RR), rotating wheel with the easyWEIGHT laser position, rim profile with the
 * inner / outer values, touch keys START, easyWEIGHT (stop in position), apply weight, respin.
 */
public class GeodynaView extends BalStationView {

    private final HBox strip = new HBox();
    private Node workPage;

    public GeodynaView(BalancerCore core) {
        super(core, "geo");
        graphic = new WheelGraphic(core, Color.web("#1b1d20"), Color.web("#0e0f10"), Color.web("#b9c0c7"), Color.web("#f0f2f4"),
                Color.web("#ffd400"), Color.web("#3ddc6a"), Color.web("#ff3b3b"), 5);
        build();
        renderVehicle();
        refreshCenter();
    }

    private void build() {
        root.getStyleClass().add("geo-root");
        Label brand = new Label("HOFMANN");
        brand.getStyleClass().add("geo-brand");
        brand.setMinWidth(Region.USE_PREF_SIZE);
        Label model = new Label("geodyna® " + core.model.replaceAll("(?i).*geodyna\\s*", ""));
        model.getStyleClass().add("geo-model");
        model.setMinWidth(Region.USE_PREF_SIZE);
        vehicle.getStyleClass().add("geo-vehicle");
        vehicle.setMinWidth(0);
        Region s = new Region();
        HBox.setHgrow(s, Priority.ALWAYS);
        HBox head = new HBox(16, brand, model, vehicle, s, netLabel("geo-net"), techBox(), clock("geo-clock", "HH:mm"));
        head.setAlignment(Pos.CENTER_LEFT);
        head.getStyleClass().add("geo-head");
        Label prompt = new Label();
        prompt.textProperty().bind(core.prompt);
        prompt.getStyleClass().add("geo-prompt");
        prompt.setMaxWidth(Double.MAX_VALUE);
        prompt.setWrapText(true);
        root.setTop(new VBox(head, prompt));

        VBox.setVgrow(graphic, Priority.ALWAYS);
        VBox left = new VBox(10, strip, graphic);
        left.getStyleClass().add("geo-screen");
        HBox.setHgrow(left, Priority.ALWAYS);
        VBox side = valuePanel("geo-value");
        side.getStyleClass().add("geo-side");
        side.setPrefWidth(290);
        side.setMinWidth(270);
        workPage = new HBox(12, left, side);

        action.getStyleClass().addAll("geo-key", "geo-start");
        action.setOnAction(e -> continueOrSend());
        HBox keys = new HBox(10,
                btn("Job list", "geo-key", () -> { if (core.phase.get() != Phase.SPINNING) { showingOrders = true; refreshCenter(); } }),
                btn("STOP", "geo-key geo-stop", () -> core.cancel()),
                btn("◀ turn", "geo-key", () -> core.turn(-15)), btn("turn ▶", "geo-key", () -> core.turn(15)),
                btn("easyWEIGHT", "geo-key geo-laser", () -> core.position()),
                btn("Apply weight", "geo-key", () -> core.place()),
                btn("Respin", "geo-key", () -> core.respin()));
        Region s2 = new Region();
        HBox.setHgrow(s2, Priority.ALWAYS);
        keys.getChildren().addAll(s2, action);
        keys.setAlignment(Pos.CENTER_LEFT);
        keys.getStyleClass().add("geo-keys");
        root.setBottom(keys);

        VBox op = new VBox(ordersTable(() -> { showingOrders = false; refreshCenter(); }));
        op.getStyleClass().add("geo-panel");
        VBox.setVgrow(op.getChildren().getFirst(), Priority.ALWAYS);
        orderPage = op;
        StackPane c = new StackPane(content, toasts);
        c.setPadding(new Insets(12));
        root.setCenter(c);
    }

    @Override
    protected void refreshCenter() {
        strip.getChildren().setAll(wheelStrip("geo-cell"));
        HBox.setHgrow(strip.getChildren().getFirst(), Priority.ALWAYS);
        if (ordersShown()) content.getChildren().setAll(orderPage);
        else if (core.phase.get() == Phase.RESULT) {
            VBox v = new VBox(protocolPanel());
            v.getStyleClass().add("geo-panel");
            ScrollPane sc = new ScrollPane(v);
            sc.setFitToWidth(true);
            sc.getStyleClass().add("geo-scroll");
            content.getChildren().setAll(sc);
        } else content.getChildren().setAll(workPage);
        live();
    }
}
