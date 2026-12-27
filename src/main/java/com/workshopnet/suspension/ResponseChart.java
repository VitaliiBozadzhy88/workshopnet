package com.workshopnet.suspension;

import com.workshopnet.suspension.SuspensionCore.*;
import javafx.geometry.VPos;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.layout.Pane;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;
import javafx.scene.text.TextAlignment;

import java.util.List;

/**
 * Response diagram over the excitation frequency.
 * EUSAMA: adhesion [%] with the 40 % / 20 % evaluation bands and the minimum marked per side.
 * LEHR: axle amplitude [mm] with the resonance peak marked per side.
 */
public class ResponseChart extends Pane {

    private final Canvas canvas = new Canvas();
    private final SuspensionCore core;
    private final Color bg, grid, text, left, right;
    private List<Point> l = List.of(), r = List.of();

    public ResponseChart(SuspensionCore core, Color bg, Color grid, Color text, Color left, Color right) {
        this.core = core;
        this.bg = bg;
        this.grid = grid;
        this.text = text;
        this.left = left;
        this.right = right;
        getChildren().add(canvas);
        widthProperty().addListener(o -> draw());
        heightProperty().addListener(o -> draw());
        setMinHeight(180);
    }

    @Override
    protected void layoutChildren() {
        canvas.setWidth(getWidth());
        canvas.setHeight(getHeight());
        draw();
    }

    public void show(List<Point> left, List<Point> right) {
        l = left == null ? List.of() : left;
        r = right == null ? List.of() : right;
        draw();
    }

    private void draw() {
        double w = canvas.getWidth(), h = canvas.getHeight();
        if (w < 40 || h < 40) return;
        GraphicsContext g = canvas.getGraphicsContext2D();
        g.setFill(bg);
        g.fillRect(0, 0, w, h);
        boolean eus = core.method == Method.EUSAMA;
        double x0 = 46, y0 = 12, x1 = w - 14, y1 = h - 28;
        double fMin = core.endHz, fMax = core.startHz;
        double vMax = eus ? 100 : 15;
        g.setFont(Font.font("System", 11));
        if (eus) {
            g.setFill(Color.web("#e5484d", 0.10));
            g.fillRect(x0, y(EUSAMA_MIN_V, vMax, y0, y1), x1 - x0, y1 - y(EUSAMA_MIN_V, vMax, y0, y1));
            g.setFill(Color.web("#f5a623", 0.10));
            g.fillRect(x0, y(SuspensionCore.EUSAMA_GOOD, vMax, y0, y1), x1 - x0, y(EUSAMA_MIN_V, vMax, y0, y1) - y(SuspensionCore.EUSAMA_GOOD, vMax, y0, y1));
        }
        g.setStroke(grid);
        g.setLineWidth(1);
        g.setFill(text);
        g.setTextAlign(TextAlignment.RIGHT);
        g.setTextBaseline(VPos.CENTER);
        double vStep = eus ? 20 : 3;
        for (double v = 0; v <= vMax + 1e-6; v += vStep) {
            double yy = y(v, vMax, y0, y1);
            g.strokeLine(x0, yy, x1, yy);
            g.fillText(eus ? (int) v + " %" : (int) v + " mm", x0 - 6, yy);
        }
        g.setTextAlign(TextAlignment.CENTER);
        g.setTextBaseline(VPos.TOP);
        double fStep = eus ? 5 : 1;
        for (double f = Math.ceil(fMin / fStep) * fStep; f <= fMax + 1e-6; f += fStep) {
            double xx = x(f, fMin, fMax, x0, x1);
            g.strokeLine(xx, y0, xx, y1);
            g.fillText((int) f + " Hz", xx, y1 + 6);
        }
        if (eus) {
            g.setStroke(Color.web("#2fbf71"));
            g.setLineDashes(6, 4);
            double yy = y(SuspensionCore.EUSAMA_GOOD, vMax, y0, y1);
            g.strokeLine(x0, yy, x1, yy);
            g.setStroke(Color.web("#e5484d"));
            yy = y(EUSAMA_MIN_V, vMax, y0, y1);
            g.strokeLine(x0, yy, x1, yy);
            g.setLineDashes((double[]) null);
        }
        curve(g, l, left, fMin, fMax, vMax, x0, y0, x1, y1, eus, 0);
        curve(g, r, right, fMin, fMax, vMax, x0, y0, x1, y1, eus, 1);
    }

    private static final double EUSAMA_MIN_V = SuspensionCore.EUSAMA_MIN;

    private void curve(GraphicsContext g, List<Point> c, Color col, double fMin, double fMax, double vMax, double x0, double y0, double x1, double y1, boolean eus, int idx) {
        if (c.size() < 2) return;
        g.setStroke(col);
        g.setLineWidth(2.2);
        g.beginPath();
        Point ext = c.getFirst();
        for (int i = 0; i < c.size(); i++) {
            Point p = c.get(i);
            double xx = x(p.f(), fMin, fMax, x0, x1), yy = y(Math.min(vMax, p.v()), vMax, y0, y1);
            if (i == 0) g.moveTo(xx, yy); else g.lineTo(xx, yy);
            if (eus ? p.v() < ext.v() : p.v() > ext.v()) ext = p;
        }
        g.stroke();
        double xx = x(ext.f(), fMin, fMax, x0, x1), yy = y(Math.min(vMax, ext.v()), vMax, y0, y1);
        g.setFill(col);
        g.fillOval(xx - 5, yy - 5, 10, 10);
        g.setFont(Font.font("System", javafx.scene.text.FontWeight.BOLD, 12));
        g.setTextAlign(TextAlignment.LEFT);
        g.setTextBaseline(VPos.BOTTOM);
        String lbl = (idx == 0 ? "L  " : "R  ") + (eus ? SuspensionCore.f0(ext.v()) + " % @ " + SuspensionCore.f1(ext.f()) + " Hz" : SuspensionCore.f1(ext.v()) + " mm @ " + SuspensionCore.f1(ext.f()) + " Hz");
        // labels in a fixed legend corner so the two sides never overlap
        double lx = x1 - 190, ly = eus ? y1 - 34 + idx * 20 : y0 + 22 + idx * 20;
        g.fillText(lbl, lx, ly);
    }

    private static double x(double f, double fMin, double fMax, double x0, double x1) {
        return x0 + (fMax - f) / (fMax - fMin) * (x1 - x0);
    }

    private static double y(double v, double vMax, double y0, double y1) {
        return y1 - v / vMax * (y1 - y0);
    }
}
