package com.workshopnet.balancer;

import com.workshopnet.balancer.BalancerCore.*;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;

/**
 * Hunter SmartWeight® Elite: touchscreen with deep blue Hunter graphics — wheel model with the weight
 * locations (touching a weight value servos the wheel to its position), SmartWeight panel with static /
 * couple bars and the savings counter, CenteringCheck status, wheel strip and large touch buttons.
 */
public class SmartWeightView extends BalStationView {

    private final HBox strip = new HBox();
    private final ProgressBar staticBar = new ProgressBar(0), coupleBar = new ProgressBar(0);
    private final Label savings = new Label(), centering = new Label();
    private Node workPage;

    public SmartWeightView(BalancerCore core) {
        super(core, "hun");
        graphic = new WheelGraphic(core, Color.web("#0d2440"), Color.web("#06121f"), Color.web("#c9d6e3"), Color.web("#ffffff"),
                Color.web("#ff9f1c"), Color.web("#35e07a"), Color.web("#ff4d4d"), 6);
        build();
        renderVehicle();
        refreshCenter();
    }

    private void build() {
        root.getStyleClass().add("hun-root");
        Label brand = new Label("HUNTER");
        brand.getStyleClass().add("hun-brand");
        brand.setMinWidth(Region.USE_PREF_SIZE);
        Label model = new Label("SmartWeight® Elite");
        model.getStyleClass().add("hun-model");
        model.setMinWidth(Region.USE_PREF_SIZE);
        vehicle.getStyleClass().add("hun-vehicle");
        vehicle.setMinWidth(0);
        Region s = new Region();
        HBox.setHgrow(s, Priority.ALWAYS);
        HBox head = new HBox(16, brand, model, vehicle, s, netLabel("hun-net"), techBox(), clock("hun-clock", "h:mm a"));
        head.setAlignment(Pos.CENTER_LEFT);
        head.getStyleClass().add("hun-head");
        Label prompt = new Label();
        prompt.textProperty().bind(core.prompt);
        prompt.getStyleClass().add("hun-prompt");
        prompt.setMaxWidth(Double.MAX_VALUE);
        prompt.setWrapText(true);
        root.setTop(new VBox(head, prompt));

        VBox.setVgrow(graphic, Priority.ALWAYS);
        VBox screen = new VBox(10, strip, graphic);
        screen.getStyleClass().add("hun-screen");
        HBox.setHgrow(screen, Priority.ALWAYS);

        Label swT = new Label("SmartWeight®");
        swT.getStyleClass().add("hun-card-title");
        staticBar.setMaxWidth(Double.MAX_VALUE);
        coupleBar.setMaxWidth(Double.MAX_VALUE);
        savings.getStyleClass().add("hun-savings");
        centering.getStyleClass().add("hun-value");
        VBox sw = new VBox(8, swT, key("Static (≤ 7 g)"), staticBar, key("Couple (≤ 20 g)"), coupleBar, key("Weight savings this job"), savings,
                key("CenteringCheck®"), centering);
        sw.getStyleClass().add("hun-card");
        VBox vals = valuePanel("hun-value");
        vals.getStyleClass().add("hun-card");
        VBox side = new VBox(12, sw, vals);
        side.setPrefWidth(300);
        side.setMinWidth(280);
        ScrollPane sideScroll = new ScrollPane(side);
        sideScroll.setFitToWidth(true);
        sideScroll.getStyleClass().add("hun-scroll");
        sideScroll.setPrefWidth(316);
        sideScroll.setMinWidth(296);
        workPage = new HBox(12, screen, sideScroll);

        action.getStyleClass().addAll("hun-key", "hun-go");
        action.setOnAction(e -> continueOrSend());
        Region s2 = new Region();
        HBox.setHgrow(s2, Priority.ALWAYS);
        HBox keys = new HBox(10,
                btn("Jobs", "hun-key", () -> { if (core.phase.get() != Phase.SPINNING) { showingOrders = true; refreshCenter(); } }),
                btn("Cancel", "hun-key hun-cancel", () -> core.cancel()),
                btn("◀", "hun-key", () -> core.turn(-15)), btn("▶", "hun-key", () -> core.turn(15)),
                btn("Servo to weight", "hun-key", () -> core.position()),
                btn("Weight applied", "hun-key", () -> core.place()),
                btn("Respin", "hun-key", () -> core.respin()), s2, action);
        keys.setAlignment(Pos.CENTER_LEFT);
        keys.getStyleClass().add("hun-keys");
        root.setBottom(keys);

        VBox op = new VBox(ordersTable(() -> { showingOrders = false; refreshCenter(); }));
        op.getStyleClass().add("hun-card");
        VBox.setVgrow(op.getChildren().getFirst(), Priority.ALWAYS);
        orderPage = op;
        StackPane c = new StackPane(content, toasts);
        c.setPadding(new Insets(12));
        root.setCenter(c);
    }

    @Override
    protected void refreshCenter() {
        strip.getChildren().setAll(wheelStrip("hun-cell"));
        HBox.setHgrow(strip.getChildren().getFirst(), Priority.ALWAYS);
        if (ordersShown()) content.getChildren().setAll(orderPage);
        else if (core.phase.get() == Phase.RESULT) {
            VBox v = new VBox(protocolPanel());
            v.getStyleClass().add("hun-card");
            ScrollPane sc = new ScrollPane(v);
            sc.setFitToWidth(true);
            sc.getStyleClass().add("hun-scroll");
            content.getChildren().setAll(sc);
        } else content.getChildren().setAll(workPage);
        live();
    }

    @Override
    protected void live() {
        super.live();
        boolean m = core.phase.get() == Phase.WEIGHTS || core.phase.get() == Phase.CHECKED;
        staticBar.setProgress(m ? Math.min(1, core.staticG.get() / 60) : 0);
        coupleBar.setProgress(m ? Math.min(1, core.coupleG.get() / 60) : 0);
        staticBar.getStyleClass().setAll("progress-bar", m && core.staticG.get() <= BalancerCore.STATIC_LIMIT ? "hun-bar-ok" : "hun-bar-bad");
        coupleBar.getStyleClass().setAll("progress-bar", m && core.coupleG.get() <= BalancerCore.COUPLE_LIMIT ? "hun-bar-ok" : "hun-bar-bad");
        savings.setText(BalancerCore.f0(Math.max(0, core.classicGrams() - core.usedGrams())) + " g saved");
        centering.setText(core.phase.get() == Phase.IDLE || core.phase.get() == Phase.DATA ? "waiting for spin" : "✔ wheel centred");
    }
}
