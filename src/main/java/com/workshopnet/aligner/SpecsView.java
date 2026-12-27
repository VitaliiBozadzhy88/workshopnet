package com.workshopnet.aligner;

import javafx.geometry.HPos;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Pane;

/** Vehicle specification screen (yellow axle toolbar button): manufacturer min / preferred / max per angle. */
public class SpecsView implements AlignerView {

    private static final String[] ROWS = {"Front Camber", "Front Caster", "Front Toe (individual)", "Front Total Toe",
            "Rear Camber", "Rear Toe (individual)", "Rear Total Toe", "Thrust Angle"};

    private final AlignerController ctl;
    private final FitPane fit;
    private final Label title = new Label();
    private final Label[][] cells = new Label[ROWS.length][3];
    private final ValueBox[][] cur = new ValueBox[ROWS.length][2];

    public SpecsView(AlignerController ctl) {
        this.ctl = ctl;
        Pane c = new Pane();
        c.getStyleClass().add("light-canvas");
        title.getStyleClass().add("view-title");
        title.setPrefWidth(VehicleView.W);
        title.setAlignment(Pos.CENTER);
        title.setLayoutY(4);

        GridPane g = new GridPane();
        g.getStyleClass().add("meas-panel");
        g.setPadding(new Insets(14, 18, 18, 18));
        g.setHgap(14);
        g.setVgap(10);
        double[] w = {300, 130, 130, 130, 150, 150};
        for (double cw : w) {
            ColumnConstraints cc = new ColumnConstraints(cw);
            cc.setHalignment(HPos.CENTER);
            g.getColumnConstraints().add(cc);
        }
        g.getColumnConstraints().getFirst().setHalignment(HPos.LEFT);
        String[] heads = {"Angle", "Minimum", "Preferred", "Maximum", "Left / Front", "Right / Rear"};
        for (int i = 0; i < heads.length; i++) {
            Label h = new Label(heads[i]);
            h.getStyleClass().add("meas-col");
            g.add(h, i, 0);
        }
        for (int r = 0; r < ROWS.length; r++) {
            Label n = new Label(ROWS[r]);
            n.getStyleClass().add("meas-angle");
            g.add(n, 0, r + 1);
            for (int k = 0; k < 3; k++) {
                cells[r][k] = new Label();
                cells[r][k].getStyleClass().add(k == 1 ? "spec-pref" : "meas-spec-big");
                g.add(cells[r][k], k + 1, r + 1);
            }
            for (int k = 0; k < 2; k++) {
                cur[r][k] = new ValueBox(140);
                g.add(cur[r][k], 4 + k, r + 1);
            }
        }
        g.setLayoutX(68);
        g.setLayoutY(70);

        Button change = new Button("Change Vehicle / Specifications…");
        change.setId("specs-change-vehicle");
        change.getStyleClass().add("view-action");
        change.setFocusTraversable(false);
        change.setOnAction(e -> ctl.showVehicleSelection());
        change.setLayoutX(68);
        change.setLayoutY(660);

        c.getChildren().addAll(title, g, change);
        fit = new FitPane(c, VehicleView.W, VehicleView.H);
        fit.getStyleClass().add("light-fit");
    }

    @Override
    public Node node() { return fit; }

    @Override
    public void refresh(long now) {
        AlignmentSession s = ctl.session();
        VehicleSpec sp = s.spec();
        title.setText("Specifications  —  " + sp.displayName());
        double[][] specs = {sp.frontCamber(), sp.frontCaster(), sp.frontToe(), sp.totalToe(true), sp.rearCamber(), sp.rearToe(),
                sp.totalToe(false), {-AlignmentSession.THRUST_LIMIT, 0, AlignmentSession.THRUST_LIMIT}};
        for (int r = 0; r < ROWS.length; r++)
            for (int k = 0; k < 3; k++) cells[r][k].setText(AlignmentSession.fmt2(specs[r][k]));

        boolean show = s.isLoaded() && s.isMeasured();
        WheelSensor fl = s.frontLeft, fr = s.frontRight, rl = s.rearLeft, rr = s.rearRight;
        if (!show) {
            for (ValueBox[] row : cur) for (ValueBox b : row) b.set("--", ValueBox.State.NONE);
            return;
        }
        set(0, fl, fr, 0); set(1, fl, fr, 1); set(2, fl, fr, 2);
        cur[3][0].set(AlignmentSession.fmt2(s.totalToe(true)), s.totalToeInSpec(true));
        cur[3][1].set("", ValueBox.State.NONE);
        set(4, rl, rr, 0); set(5, rl, rr, 2);
        cur[6][0].set("", ValueBox.State.NONE);
        cur[6][1].set(AlignmentSession.fmt2(s.totalToe(false)), s.totalToeInSpec(false));
        cur[7][0].set("", ValueBox.State.NONE);
        cur[7][1].set(AlignmentSession.fmt2(s.thrustAngle()), s.thrustInSpec());
    }

    private void set(int row, WheelSensor l, WheelSensor r, int a) {
        cur[row][0].set(AlignmentSession.fmt(a, l.get(a)), l.isInSpec(a));
        cur[row][1].set(AlignmentSession.fmt(a, r.get(a)), r.isInSpec(a));
    }
}
