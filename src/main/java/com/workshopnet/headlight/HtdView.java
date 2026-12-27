package com.workshopnet.headlight;

import com.workshopnet.headlight.HeadlightCore.*;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;

/**
 * Bosch HTD 815 camera headlight tester: light Bosch frame with red line, step tabs across the top
 * (vehicle → align → L low / high → R low / high → result), grey-scale live image of the light box
 * with target lines, digital read-outs and the control panel keys on the right.
 */
public class HtdView extends HlStationView {

    private final HBox tabs = new HBox();
    private Node lampPage;

    public HtdView(HeadlightCore core) {
        super(core, "sdl", Color.web("#15191e"), Color.web("#39424d"), Color.web("#aab4bf"), false);
        build();
        renderVehicle();
        refreshCenter();
    }

    private void build() {
        root.getStyleClass().add("sdl-root");
        Label brand = new Label("BOSCH");
        brand.getStyleClass().add("sdl-brand");
        brand.setMinWidth(Region.USE_PREF_SIZE);
        Label model = new Label(core.model + "  ·  Headlight tester");
        model.getStyleClass().add("sdl-model");
        model.setMinWidth(Region.USE_PREF_SIZE);
        vehicle.getStyleClass().add("sdl-vehicle");
        vehicle.setMinWidth(0);
        Region s = new Region();
        HBox.setHgrow(s, Priority.ALWAYS);
        HBox head = new HBox(16, brand, model, vehicle, s, netLabel("sdl-net"), techBox(), clock("sdl-clock", "HH:mm:ss"));
        head.setAlignment(Pos.CENTER_LEFT);
        head.getStyleClass().add("sdl-header");
        tabs.getStyleClass().add("sdl-tabs");
        root.setTop(new VBox(head, tabs));

        Label prompt = new Label();
        prompt.textProperty().bind(core.prompt);
        prompt.getStyleClass().add("sdl-prompt");
        prompt.setMaxWidth(Double.MAX_VALUE);
        prompt.setWrapText(true);

        Label camT = new Label("Live mode · light box image");
        camT.getStyleClass().addAll("sdl-du-h");
        VBox cam = new VBox(8, camT, beam);
        VBox.setVgrow(beam, Priority.ALWAYS);
        cam.getStyleClass().add("sdl-unit");
        HBox.setHgrow(cam, Priority.ALWAYS);
        VBox vals = valuePanel("sdl-value");
        VBox side = new VBox(16, vals, screwPad("sdl-rc"));
        side.getStyleClass().add("sdl-panel");
        side.setPrefWidth(290);
        side.setMinWidth(270);
        lampPage = new HBox(14, cam, side);

        action.getStyleClass().addAll("sdl-rc", "sdl-rc-green");
        action.setMaxWidth(Double.MAX_VALUE);
        action.setOnAction(e -> continueOrSend());
        Button measure = rc("◎  Measure", "sdl-rc-blue", () -> core.measure());
        Button store = rc("✓  Store", null, () -> core.store());
        Button repeat = rc("↻  Repeat", null, () -> core.repeat());
        Button stop = rc("■  Stop", "sdl-rc-red", () -> core.cancel());
        Button orders = rc("F5  Orders", null, () -> { showingOrders = true; refreshCenter(); });
        Label rcH = new Label("Control panel");
        rcH.getStyleClass().add("sdl-h");
        Region rs = new Region();
        VBox.setVgrow(rs, Priority.ALWAYS);
        Label lim = new Label("Low beam cut-off\nnominal ±0.5 % (test)\nnominal ±0.3 % (adjust)\nkink ±0.5 %\nHigh beam ±0.5 / ±1.0 %");
        lim.getStyleClass().add("sdl-muted");
        VBox remote = new VBox(10, rcH, action, measure, store, repeat, stop, orders, rs, lim);
        remote.getStyleClass().add("sdl-remote");
        remote.setPrefWidth(200);
        root.setRight(remote);
        BorderPane.setMargin(remote, new Insets(14, 14, 14, 0));

        VBox op = new VBox(ordersTable(() -> { showingOrders = false; refreshCenter(); }));
        op.getStyleClass().add("sdl-panel");
        VBox.setVgrow(op.getChildren().getFirst(), Priority.ALWAYS);
        orderPage = op;
        VBox center = new VBox(10, prompt, new StackPane(content, toasts));
        VBox.setVgrow(center.getChildren().get(1), Priority.ALWAYS);
        center.setPadding(new Insets(14));
        root.setCenter(center);
    }

    private Button rc(String t, String extra, Runnable r) {
        Button b = new Button(t);
        b.getStyleClass().add("sdl-rc");
        if (extra != null) b.getStyleClass().add(extra);
        b.setMaxWidth(Double.MAX_VALUE);
        b.setOnAction(e -> r.run());
        return b;
    }

    @Override
    protected void refreshCenter() {
        boolean orders = showingOrders || (core.job.get() == null && !core.withoutOrder.get());
        content.getChildren().setAll(orders ? orderPage : stepPage(lampPage, "sdl-panel"));
        renderSteps();
        live();
    }

    @Override
    protected void renderSteps() {
        tabs.getChildren().clear();
        boolean orders = showingOrders || (core.job.get() == null && !core.withoutOrder.get());
        Button o = new Button("Order");
        o.getStyleClass().add("sdl-tab");
        if (orders) o.getStyleClass().add("sdl-tab-active");
        o.setOnAction(e -> { showingOrders = true; refreshCenter(); });
        tabs.getChildren().add(o);
        int cur = orders ? -1 : core.sequence().indexOf(core.step.get());
        for (int i = 0; i < core.sequence().size(); i++) {
            Step st = core.sequence().get(i);
            Button b = new Button((i < cur ? "✓ " : "") + st.label);
            b.getStyleClass().add("sdl-tab");
            if (i == cur) b.getStyleClass().add("sdl-tab-active");
            b.setOnAction(e -> { if (!orders) return; showingOrders = false; refreshCenter(); });
            tabs.getChildren().add(b);
        }
    }
}
