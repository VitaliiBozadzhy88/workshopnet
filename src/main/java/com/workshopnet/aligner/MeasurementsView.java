package com.workshopnet.aligner;

import javafx.geometry.HPos;
import javafx.geometry.Insets;
import javafx.geometry.Rectangle2D;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.image.ImageView;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Pane;
import javafx.scene.layout.VBox;

/**
 * "English Measurements" — full measurement table per wheel (before, specification, current)
 * around a top view of the chassis, plus axle values (total toe, cross camber/caster, thrust).
 */
public class MeasurementsView implements AlignerView {

    private final AlignerController ctl;
    private final FitPane fit;
    private final Label title = new Label();
    private final ValueBox[][] current = new ValueBox[4][4];   // [wheel][camber, caster, toe, sai]
    private final Label[][] before = new Label[4][3];
    private final Label[][] spec = new Label[4][3];
    private final ValueBox frontTotal = new ValueBox(112), frontCrossCamber = new ValueBox(112), frontCrossCaster = new ValueBox(112);
    private final ValueBox rearTotal = new ValueBox(112), rearCrossCamber = new ValueBox(112), thrust = new ValueBox(112);
    private final Label[] colHeaders = new Label[4];

    public MeasurementsView(AlignerController ctl) {
        this.ctl = ctl;
        Pane canvas = new Pane();
        canvas.getStyleClass().add("light-canvas");

        title.getStyleClass().add("view-title");
        title.setLayoutX(0);
        title.setLayoutY(4);
        title.setPrefWidth(VehicleView.W);
        title.setAlignment(javafx.geometry.Pos.CENTER);

        ImageView car = new ImageView(Assets.img("car_chassis_topdown.png"));
        car.setViewport(new Rectangle2D(185, 195, 430, 205));
        double k = 0.8;
        car.setFitWidth(430 * k);
        car.setFitHeight(205 * k);
        car.setRotate(90);
        // rotated around its centre: visual size 164 x 344, centred at (655, 393)
        car.setLayoutX(655 - 430 * k / 2);
        car.setLayoutY(393 - 205 * k / 2);

        canvas.getChildren().addAll(title, car);

        double[][] pos = {{14, 52}, {826, 52}, {14, 470}, {826, 470}};
        for (int w = 0; w < 4; w++) {
            Node panel = wheelPanel(w);
            panel.setLayoutX(pos[w][0]);
            panel.setLayoutY(pos[w][1]);
            canvas.getChildren().add(panel);
        }

        VBox front = axlePanel("Front Axle", new String[]{"Total Toe", "Cross Camber", "Cross Caster"},
                new ValueBox[]{frontTotal, frontCrossCamber, frontCrossCaster});
        front.setLayoutX(510);
        front.setLayoutY(52);
        VBox rear = axlePanel("Rear Axle", new String[]{"Total Toe", "Cross Camber", "Thrust Angle"},
                new ValueBox[]{rearTotal, rearCrossCamber, thrust});
        rear.setLayoutX(510);
        rear.setLayoutY(574);
        canvas.getChildren().addAll(front, rear);

        fit = new FitPane(canvas, VehicleView.W, VehicleView.H);
        fit.getStyleClass().add("light-fit");
    }

    private Node wheelPanel(int w) {
        WheelSensor ws = ctl.session().sensors[w];
        GridPane g = new GridPane();
        g.getStyleClass().add("meas-panel");
        g.setHgap(8);
        g.setVgap(8);
        g.setPadding(new Insets(10, 12, 12, 12));
        double[] widths = {100, 86, 140, 110};
        for (double cw : widths) {
            ColumnConstraints cc = new ColumnConstraints(cw);
            cc.setHalignment(HPos.CENTER);
            g.getColumnConstraints().add(cc);
        }
        g.getColumnConstraints().getFirst().setHalignment(HPos.LEFT);

        Label head = new Label(ws.getPositionLabel());
        head.getStyleClass().add("meas-head");
        g.add(head, 0, 0, 4, 1);
        String[] cols = {"", "Before", "Specification", "Current"};
        for (int c = 0; c < 4; c++) {
            Label l = new Label(cols[c]);
            l.getStyleClass().add("meas-col");
            g.add(l, c, 1);
            if (w == 0) colHeaders[c] = l;
        }
        int row = 2;
        for (int a = 0; a < 3; a++) {
            if (!ws.hasAngle(a)) continue;
            Label n = new Label(WheelSensor.angleName(a));
            n.getStyleClass().add("meas-angle");
            before[w][a] = new Label("--");
            before[w][a].getStyleClass().add("meas-before");
            spec[w][a] = new Label("--");
            spec[w][a].getStyleClass().add("meas-spec");
            current[w][a] = new ValueBox(104);
            g.addRow(row++, n, before[w][a], spec[w][a], current[w][a]);
        }
        if (ws.isFront()) {
            Label n = new Label("SAI");
            n.getStyleClass().add("meas-angle");
            current[w][3] = new ValueBox(104);
            Label dash = new Label("");
            Label info = new Label("info");
            info.getStyleClass().add("meas-spec");
            g.addRow(row, n, dash, info, current[w][3]);
        }
        return g;
    }

    private VBox axlePanel(String name, String[] labels, ValueBox[] boxes) {
        VBox v = new VBox(6);
        v.getStyleClass().add("meas-panel");
        v.setPadding(new Insets(8, 10, 10, 10));
        v.setPrefWidth(291);
        Label head = new Label(name);
        head.getStyleClass().add("meas-head");
        v.getChildren().add(head);
        for (int i = 0; i < labels.length; i++) {
            GridPane row = new GridPane();
            row.getColumnConstraints().addAll(new ColumnConstraints(146), new ColumnConstraints(122));
            Label l = new Label(labels[i]);
            l.getStyleClass().add("meas-angle-small");
            row.add(l, 0, 0);
            row.add(boxes[i], 1, 0);
            v.getChildren().add(row);
        }
        return v;
    }

    @Override
    public Node node() { return fit; }

    @Override
    public void refresh(long now) {
        AlignmentSession s = ctl.session();
        boolean show = s.isLoaded() && s.isMeasured();
        String vehicle = s.isLoaded() ? s.spec().make() + " " + s.spec().model() + "  •  " + s.order().plate() : "No vehicle selected";
        title.setText("Vehicle Measurements  —  " + vehicle);
        colHeaders[3].setText(ctl.step() == ProcedureStep.CHECK || ctl.step() == ProcedureStep.PRINT ? "After" : "Current");

        for (int w = 0; w < 4; w++) {
            WheelSensor ws = s.sensors[w];
            for (int a = 0; a < 3; a++) {
                if (current[w][a] == null) continue;
                spec[w][a].setText(AlignmentSession.fmt2(ws.getMin(a)) + " … " + AlignmentSession.fmt2(ws.getMax(a)));
                before[w][a].setText(s.hasBefore() ? AlignmentSession.fmt(a, s.before(w, a)) : "--");
                if (show) current[w][a].set(AlignmentSession.fmt(a, ws.get(a)), ws.isInSpec(a));
                else current[w][a].set("--", ValueBox.State.NONE);
            }
            if (current[w][3] != null) {
                if (show) current[w][3].set(AlignmentSession.fmt(0, ws.getSai()), ValueBox.State.INFO);
                else current[w][3].set("--", ValueBox.State.NONE);
            }
        }
        if (show) {
            frontTotal.set(AlignmentSession.fmt2(s.totalToe(true)), s.totalToeInSpec(true));
            rearTotal.set(AlignmentSession.fmt2(s.totalToe(false)), s.totalToeInSpec(false));
            frontCrossCamber.set(AlignmentSession.fmt(0, s.crossCamber(true)), Math.abs(s.crossCamber(true)) <= 0.5);
            frontCrossCaster.set(AlignmentSession.fmt(1, s.crossCaster()), Math.abs(s.crossCaster()) <= 0.5);
            rearCrossCamber.set(AlignmentSession.fmt(0, s.crossCamber(false)), Math.abs(s.crossCamber(false)) <= 0.5);
            thrust.set(AlignmentSession.fmt2(s.thrustAngle()), s.thrustInSpec());
        } else {
            for (ValueBox b : new ValueBox[]{frontTotal, rearTotal, frontCrossCamber, frontCrossCaster, rearCrossCamber, thrust})
                b.set("--", ValueBox.State.NONE);
        }
    }
}
