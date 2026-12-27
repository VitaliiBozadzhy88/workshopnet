package com.workshopnet.aligner;

import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.geometry.Rectangle2D;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.image.ImageView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.Polygon;

/**
 * "Cross & Total Toe" — axle-level values: total toe, cross camber, cross caster,
 * setback and thrust angle, drawn around a chassis top view with yellow axle arrows.
 */
public class CrossToeView implements AlignerView {

    private final AlignerController ctl;
    private final FitPane fit;
    private final Label title = new Label();
    private final ValueBox fTotal = box(), fCrossCamber = box(), fCrossCaster = box(), fSetback = box();
    private final ValueBox rTotal = box(), rCrossCamber = box(), rSetback = box(), thrust = box();
    private final ValueBox[] toe = {box(), box(), box(), box()};

    private static ValueBox box() { return new ValueBox(150); }

    public CrossToeView(AlignerController ctl) {
        this.ctl = ctl;
        Pane c = new Pane();
        c.getStyleClass().add("light-canvas");

        title.getStyleClass().add("view-title");
        title.setPrefWidth(VehicleView.W);
        title.setAlignment(Pos.CENTER);
        title.setLayoutY(4);

        double k = 1.25;
        ImageView car = new ImageView(Assets.img("car_chassis_topdown.png"));
        car.setViewport(new Rectangle2D(185, 195, 430, 205));
        car.setFitWidth(430 * k);
        car.setFitHeight(205 * k);
        car.setRotate(90);
        car.setLayoutX(655 - 430 * k / 2);
        car.setLayoutY(385 - 205 * k / 2);

        c.getChildren().addAll(title, car);
        double frontY = 236, rearY = 534;
        c.getChildren().addAll(arrow(470, 840, frontY), arrow(470, 840, rearY), arrow(520, 790, 690));

        Label lw = new Label("Wheelbase / Track");
        lw.getStyleClass().add("cross-caption");
        lw.setLayoutX(560);
        lw.setLayoutY(704);

        c.getChildren().addAll(
                block("Front Axle", 30, 150, new String[]{"Cross Camber", "Cross Caster"}, new ValueBox[]{fCrossCamber, fCrossCaster}),
                block("Front Axle", 881, 150, new String[]{"Total Toe", "Setback"}, new ValueBox[]{fTotal, fSetback}),
                block("Rear Axle", 30, 450, new String[]{"Cross Camber", "Setback"}, new ValueBox[]{rCrossCamber, rSetback}),
                block("Rear Axle", 881, 450, new String[]{"Total Toe", "Thrust Angle"}, new ValueBox[]{rTotal, thrust}),
                lw);

        // individual toe next to each wheel
        double[][] tp = {{360, 100}, {800, 100}, {360, 600}, {800, 600}};
        for (int i = 0; i < 4; i++) {
            toe[i].setLayoutX(tp[i][0]);
            toe[i].setLayoutY(tp[i][1]);
            c.getChildren().add(toe[i]);
        }

        fit = new FitPane(c, VehicleView.W, VehicleView.H);
        fit.getStyleClass().add("light-fit");
    }

    private Node arrow(double x0, double x1, double y) {
        double h = 14, head = 30;
        Polygon p = new Polygon(
                x0, y, x0 + head, y - h * 1.6, x0 + head, y - h / 2, x1 - head, y - h / 2, x1 - head, y - h * 1.6,
                x1, y, x1 - head, y + h * 1.6, x1 - head, y + h / 2, x0 + head, y + h / 2, x0 + head, y + h * 1.6);
        p.setFill(Color.web("#ffe11a"));
        p.setStroke(Color.web("#8a7300"));
        p.setStrokeWidth(1.5);
        p.setOpacity(0.92);
        p.setMouseTransparent(true);
        return p;
    }

    private Node block(String name, double x, double y, String[] labels, ValueBox[] boxes) {
        VBox v = new VBox(10);
        v.getStyleClass().add("meas-panel");
        v.setPadding(new Insets(10, 14, 14, 14));
        v.setPrefWidth(400);
        Label h = new Label(name);
        h.getStyleClass().add("meas-head");
        v.getChildren().add(h);
        for (int i = 0; i < labels.length; i++) {
            Label l = new Label(labels[i]);
            l.getStyleClass().add("cross-label");
            Region sp = new Region();
            HBox.setHgrow(sp, Priority.ALWAYS);
            HBox row = new HBox(10, l, sp, boxes[i]);
            row.setAlignment(Pos.CENTER_LEFT);
            v.getChildren().add(row);
        }
        v.setLayoutX(x);
        v.setLayoutY(y);
        return v;
    }

    @Override
    public Node node() { return fit; }

    @Override
    public void refresh(long now) {
        AlignmentSession s = ctl.session();
        boolean show = s.isLoaded() && s.isMeasured();
        title.setText("Cross & Total Toe" + (s.isLoaded() ? "  —  " + s.spec().make() + " " + s.spec().model() : ""));
        if (!show) {
            for (ValueBox b : new ValueBox[]{fTotal, fCrossCamber, fCrossCaster, fSetback, rTotal, rCrossCamber, rSetback, thrust,
                    toe[0], toe[1], toe[2], toe[3]}) b.set("--", ValueBox.State.NONE);
            return;
        }
        fTotal.set(AlignmentSession.fmt2(s.totalToe(true)), s.totalToeInSpec(true));
        rTotal.set(AlignmentSession.fmt2(s.totalToe(false)), s.totalToeInSpec(false));
        fCrossCamber.set(AlignmentSession.fmt(0, s.crossCamber(true)), Math.abs(s.crossCamber(true)) <= 0.5);
        fCrossCaster.set(AlignmentSession.fmt(1, s.crossCaster()), Math.abs(s.crossCaster()) <= 0.5);
        rCrossCamber.set(AlignmentSession.fmt(0, s.crossCamber(false)), Math.abs(s.crossCamber(false)) <= 0.5);
        fSetback.set(AlignmentSession.fmt2(s.setback(true)), ValueBox.State.INFO);
        rSetback.set(AlignmentSession.fmt2(s.setback(false)), ValueBox.State.INFO);
        thrust.set(AlignmentSession.fmt2(s.thrustAngle()), s.thrustInSpec());
        for (int i = 0; i < 4; i++) {
            WheelSensor w = s.sensors[i];
            toe[i].set(w.getShortLabel() + "  " + AlignmentSession.fmt(2, w.getToe()), w.isToeInSpec());
        }
    }
}
