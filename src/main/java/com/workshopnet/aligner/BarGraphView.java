package com.workshopnet.aligner;

import javafx.geometry.VPos;
import javafx.scene.Node;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.layout.Pane;
import javafx.scene.paint.Color;
import javafx.scene.paint.CycleMethod;
import javafx.scene.paint.LinearGradient;
import javafx.scene.paint.Stop;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.scene.text.TextAlignment;

/**
 * "Bar Graphs" — Hunter-style adjustment bar graphs for every angle.
 * Green zone = specification, black pointer = live value. Click a bar to select it for adjustment.
 */
public class BarGraphView implements AlignerView {

    private static final double BAR_W = 540;
    private static final double BAR_H = 30;
    private static final double ROW_H = 112;
    private static final double[] COL_X = {50, 721};
    private static final double FRONT_Y = 64;
    private static final double REAR_Y = 448;

    private final AlignerController ctl;
    private final Canvas canvas = new Canvas(VehicleView.W, VehicleView.H);
    private final FitPane fit;

    public BarGraphView(AlignerController ctl) {
        this.ctl = ctl;
        Pane p = new Pane(canvas);
        p.getStyleClass().add("light-canvas");
        fit = new FitPane(p, VehicleView.W, VehicleView.H);
        fit.getStyleClass().add("light-fit");
        canvas.setOnMouseClicked(e -> {
            int[] hit = hitTest(e.getX(), e.getY());
            if (hit != null) ctl.selectAngle(hit[0], hit[1]);
        });
    }

    private double rowY(int wheel, int angle) {
        if (wheel < 2) return FRONT_Y + angle * ROW_H;
        return REAR_Y + (angle == WheelSensor.TOE ? 1 : 0) * ROW_H;
    }

    private int[] hitTest(double x, double y) {
        for (int w = 0; w < 4; w++)
            for (int a = 0; a < 3; a++) {
                if (w >= 2 && a == 1) continue;
                double rx = COL_X[w % 2], ry = rowY(w, a);
                if (x >= rx - 20 && x <= rx + BAR_W + 20 && y >= ry && y <= ry + ROW_H - 8) return new int[]{w, a};
            }
        return null;
    }

    @Override
    public Node node() { return fit; }

    @Override
    public void refresh(long now) {
        GraphicsContext g = canvas.getGraphicsContext2D();
        AlignmentSession s = ctl.session();
        boolean show = s.isLoaded() && s.isMeasured();
        g.clearRect(0, 0, VehicleView.W, VehicleView.H);

        g.setTextBaseline(VPos.CENTER);
        g.setTextAlign(TextAlignment.CENTER);
        g.setFill(Color.web("#1d2b5a"));
        g.setFont(Font.font("System", FontWeight.BOLD, 28));
        g.fillText("FRONT", VehicleView.W / 2, FRONT_Y - 32);
        g.fillText("REAR", VehicleView.W / 2, REAR_Y - 32);
        g.setFont(Font.font("System", FontWeight.BOLD, 19));
        if (show) {
            g.setFill(s.totalToeInSpec(true) ? Color.web("#138a13") : Color.web("#c41212"));
            g.fillText("Total Toe  " + AlignmentSession.fmt2(s.totalToe(true)), VehicleView.W / 2 + 230, FRONT_Y - 32);
            g.setFill(s.totalToeInSpec(false) ? Color.web("#138a13") : Color.web("#c41212"));
            g.fillText("Total Toe  " + AlignmentSession.fmt2(s.totalToe(false)), VehicleView.W / 2 + 230, REAR_Y - 32);
            g.setFill(s.thrustInSpec() ? Color.web("#138a13") : Color.web("#c41212"));
            g.fillText("Thrust Angle  " + AlignmentSession.fmt2(s.thrustAngle()), VehicleView.W / 2 - 230, REAR_Y - 32);
        }
        g.setStroke(Color.web("#9aa0b4"));
        g.setLineWidth(1);
        g.strokeLine(VehicleView.W / 2, FRONT_Y - 8, VehicleView.W / 2, VehicleView.H - 10);
        g.strokeLine(20, REAR_Y - 56, VehicleView.W - 20, REAR_Y - 56);

        int[] active = ctl.activeTarget();
        double pulse = 0.5 + 0.5 * Math.abs(Math.sin(now / 260_000_000.0));
        for (int w = 0; w < 4; w++) {
            for (int a = 0; a < 3; a++) {
                if (w >= 2 && a == 1) continue;
                boolean isActive = active != null && active[0] == w && active[1] == a;
                drawBar(g, s.sensors[w], a, COL_X[w % 2], rowY(w, a), show, isActive, pulse,
                        ctl.step().isAdjust() && VehicleView.containsTarget(ctl.step(), w, a));
            }
        }
    }

    private void drawBar(GraphicsContext g, WheelSensor ws, int a, double x, double y, boolean show,
                         boolean active, double pulse, boolean inStep) {
        if (active) {
            g.setFill(Color.rgb(255, 235, 59, 0.25 + 0.2 * pulse));
            g.fillRoundRect(x - 22, y - 2, BAR_W + 44, ROW_H - 8, 16, 16);
            g.setStroke(Color.web("#e0c000"));
            g.setLineWidth(3);
            g.strokeRoundRect(x - 22, y - 2, BAR_W + 44, ROW_H - 8, 16, 16);
        } else if (inStep) {
            g.setStroke(Color.web("#8090c0"));
            g.setLineWidth(1.5);
            g.strokeRoundRect(x - 22, y - 2, BAR_W + 44, ROW_H - 8, 16, 16);
        }

        double min = ws.getMin(a), max = ws.getMax(a), pref = ws.getPref(a);
        double half = Math.max(max - min, 0.1) * 2.5;
        double lo = pref - half, hi = pref + half;
        double barY = y + 50;

        // label
        g.setTextAlign(TextAlignment.LEFT);
        g.setFill(Color.web("#22283a"));
        g.setFont(Font.font("System", FontWeight.BOLD, 19));
        g.fillText((ws.isLeft() ? "Left " : "Right ") + WheelSensor.angleName(a), x, y + 16);
        if (ws.isLocked(a) && inStep) {
            g.setFill(Color.web("#138a13"));
            g.setTextAlign(TextAlignment.RIGHT);
            g.fillText("\u2714 locked", x + BAR_W, y + 16);
        }

        // value
        g.setTextAlign(TextAlignment.CENTER);
        g.setFont(Font.font("System", FontWeight.BOLD, 32));
        if (show) {
            g.setFill(ws.isInSpec(a) ? Color.web("#11a811") : Color.web("#d41010"));
            g.fillText(AlignmentSession.fmt(a, ws.get(a)), x + BAR_W / 2, y + 16);
        } else {
            g.setFill(Color.GRAY);
            g.fillText("--", x + BAR_W / 2, y + 16);
        }

        // bar background
        g.setFill(new LinearGradient(0, 0, 0, 1, true, CycleMethod.NO_CYCLE,
                new Stop(0, Color.web("#f4f4f4")), new Stop(1, Color.web("#b9bcc4"))));
        g.fillRect(x, barY, BAR_W, BAR_H);
        // spec zone
        double zx0 = x + (min - lo) / (hi - lo) * BAR_W;
        double zx1 = x + (max - lo) / (hi - lo) * BAR_W;
        g.setFill(new LinearGradient(0, 0, 0, 1, true, CycleMethod.NO_CYCLE,
                new Stop(0, Color.web("#8dff7a")), new Stop(1, Color.web("#18d40c"))));
        g.fillRect(zx0, barY, zx1 - zx0, BAR_H);
        g.setStroke(Color.web("#4a4f5c"));
        g.setLineWidth(1.2);
        g.strokeRect(x, barY, BAR_W, BAR_H);
        // preferred tick
        double px = x + (pref - lo) / (hi - lo) * BAR_W;
        g.setStroke(Color.web("#0b5d0b"));
        g.setLineWidth(2);
        g.strokeLine(px, barY + 4, px, barY + BAR_H - 4);

        // min / max captions
        g.setFont(Font.font("System", 14));
        g.setFill(Color.web("#3c4256"));
        g.fillText(AlignmentSession.fmt2(min), zx0, barY + BAR_H + 13);
        g.fillText(AlignmentSession.fmt2(max), zx1, barY + BAR_H + 13);

        // pointer
        if (show) {
            double v = ws.get(a);
            boolean outLow = v < lo, outHigh = v > hi;
            double vx = x + (Math.max(lo, Math.min(hi, v)) - lo) / (hi - lo) * BAR_W;
            g.setFill(outLow || outHigh ? Color.web("#d41010") : Color.web("#111111"));
            double ty = barY - 2;
            g.fillPolygon(new double[]{vx - 11, vx + 11, vx}, new double[]{ty - 16, ty - 16, ty}, 3);
            g.fillRect(vx - 2, barY, 4, BAR_H);
            if (outLow) g.fillPolygon(new double[]{x - 4, x - 18, x - 4}, new double[]{barY, barY + BAR_H / 2, barY + BAR_H}, 3);
            if (outHigh) g.fillPolygon(new double[]{x + BAR_W + 4, x + BAR_W + 18, x + BAR_W + 4}, new double[]{barY, barY + BAR_H / 2, barY + BAR_H}, 3);
        }
    }
}
