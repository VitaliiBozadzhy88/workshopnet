package com.workshopnet.aligner;

import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.layout.VBox;

/** Sensor / target status screen (crosshair toolbar button): camera targets, compensation, live readings. */
public class SensorsView implements AlignerView {

    private final AlignerController ctl;
    private final FitPane fit;
    private final Label[] target = new Label[4], comp = new Label[4], live = new Label[4];
    private final ProgressBar[] signal = new ProgressBar[4];

    public SensorsView(AlignerController ctl) {
        this.ctl = ctl;
        Pane c = new Pane();
        c.getStyleClass().add("light-canvas");
        Label title = new Label("Sensors & Targets  —  HawkEye® camera system");
        title.getStyleClass().add("view-title");
        title.setPrefWidth(VehicleView.W);
        title.setAlignment(Pos.CENTER);
        title.setLayoutY(4);
        c.getChildren().add(title);

        double[][] pos = {{60, 70}, {676, 70}, {60, 340}, {676, 340}};
        for (int i = 0; i < 4; i++) {
            WheelSensor ws = ctl.session().sensors[i];
            VBox card = new VBox(10);
            card.getStyleClass().add("meas-panel");
            card.setPadding(new Insets(12, 16, 16, 16));
            card.setPrefSize(576, 250);
            Label h = new Label("Target " + ws.getShortLabel() + "  —  " + ws.getPositionLabel());
            h.getStyleClass().add("meas-head");
            GridPane g = new GridPane();
            g.setHgap(16);
            g.setVgap(10);
            target[i] = new Label();
            comp[i] = new Label();
            live[i] = new Label();
            signal[i] = new ProgressBar(0);
            signal[i].setPrefWidth(300);
            String[] names = {"Target", "Compensation", "Signal", "Live reading"};
            Node[] vals = {target[i], comp[i], signal[i], live[i]};
            for (int r = 0; r < 4; r++) {
                Label n = new Label(names[r]);
                n.getStyleClass().add("meas-angle");
                if (vals[r] instanceof Label l) l.getStyleClass().add("sensor-value");
                g.addRow(r, n, vals[r]);
            }
            card.getChildren().addAll(h, g);
            card.setLayoutX(pos[i][0]);
            card.setLayoutY(pos[i][1]);
            c.getChildren().add(card);
        }

        Button comp = new Button("Run Rolling Compensation");
        comp.setId("sensors-compensate");
        Button calib = new Button("Calibration Check");
        calib.setId("sensors-calibration");
        for (Button b : new Button[]{comp, calib}) {
            b.getStyleClass().add("view-action");
            b.setFocusTraversable(false);
        }
        comp.setOnAction(e -> ctl.runCompensation());
        calib.setOnAction(e -> ctl.calibrationCheck());
        HBox actions = new HBox(16, comp, calib);
        actions.setLayoutX(60);
        actions.setLayoutY(640);
        c.getChildren().add(actions);

        fit = new FitPane(c, VehicleView.W, VehicleView.H);
        fit.getStyleClass().add("light-fit");
    }

    @Override
    public Node node() { return fit; }

    @Override
    public void refresh(long now) {
        AlignmentSession s = ctl.session();
        boolean loaded = s.isLoaded();
        for (int i = 0; i < 4; i++) {
            WheelSensor ws = s.sensors[i];
            target[i].setText(loaded ? "Visible ✔" : "Not mounted");
            target[i].setStyle(loaded ? "-fx-text-fill: #138a13;" : "-fx-text-fill: #8a8f9c;");
            comp[i].setText(!loaded ? "-" : s.isMeasured() ? "Compensated" : "Pending");
            double sig = loaded ? 0.86 + 0.08 * Math.sin(now / 900_000_000.0 + i) : 0;
            signal[i].setProgress(sig);
            live[i].setText(!s.isMeasured() ? "--" :
                    "Camber " + AlignmentSession.fmt(0, ws.getCamber())
                            + (ws.isFront() ? "   Caster " + AlignmentSession.fmt(1, ws.getCaster()) : "")
                            + "   Toe " + AlignmentSession.fmt(2, ws.getToe()));
        }
    }
}
