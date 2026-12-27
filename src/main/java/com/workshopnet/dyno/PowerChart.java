package com.workshopnet.dyno;

import com.workshopnet.dyno.DynoCore.Point;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.layout.Region;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;

import java.util.List;
import java.util.Locale;

/**
 * Performance curves over engine rpm: corrected engine power, wheel power, drag power (left axis, kW)
 * and corrected torque (right axis, Nm); live wheel-power trace during the run; nominal markers.
 */
public class PowerChart extends Region {

    private final Canvas c = new Canvas();
    private final DynoCore core;
    private final Color bg, grid, ink;
    public boolean showWheel = true, showDrag = true, showTorque = true;

    public PowerChart(DynoCore core, Color bg, Color grid, Color ink) {
        this.core = core;
        this.bg = bg;
        this.grid = grid;
        this.ink = ink;
        getChildren().add(c);
        setPrefSize(760, 360);
        setMinHeight(220);
    }

    @Override
    protected void layoutChildren() {
        c.setWidth(getWidth());
        c.setHeight(getHeight());
        draw();
    }

    public void draw() {
        double w = c.getWidth(), h = c.getHeight();
        if (w < 50 || h < 50) return;
        GraphicsContext g = c.getGraphicsContext2D();
        g.setFill(bg);
        g.fillRect(0, 0, w, h);
        double l = 56, r = w - 60, t = 30, b = h - 36;
        double maxRpm = Math.ceil(core.maxRpm() / 1000) * 1000;
        double maxKw = Math.ceil(core.ratedKw * 1.25 / 20) * 20;
        double maxNm = Math.ceil(core.nominalNm * 1.35 / 50) * 50;
        g.setStroke(grid);
        g.setLineWidth(1);
        g.setFont(Font.font("Arial", 11));
        for (int i = 0; i <= 5; i++) {
            double y = b - (b - t) * i / 5;
            g.strokeLine(l, y, r, y);
            g.setFill(Color.web("#d32f2f"));
            g.fillText(String.format(Locale.US, "%.0f", maxKw * i / 5), 14, y + 4);
            g.setFill(Color.web("#1e88e5"));
            g.fillText(String.format(Locale.US, "%.0f", maxNm * i / 5), r + 8, y + 4);
        }
        for (double x = 0; x <= maxRpm; x += 1000) {
            double px = l + (r - l) * x / maxRpm;
            g.strokeLine(px, t, px, b);
            g.setFill(ink);
            g.fillText(String.format(Locale.US, "%.0f", x), px - 12, b + 16);
        }
        g.setFill(ink);
        g.setFont(Font.font("Arial", FontWeight.BOLD, 11));
        g.fillText("kW", 14, t - 10);
        g.fillText("Nm", r + 8, t - 10);
        g.fillText("rpm", r - 20, h - 6);
        // nominal marker
        double nx = l + (r - l) * core.ratedRpm / maxRpm, ny = b - (b - t) * core.ratedKw / maxKw;
        g.setStroke(Color.web("#d32f2f"));
        g.setLineDashes(4, 4);
        g.strokeLine(l, ny, r, ny);
        g.setLineDashes();
        g.setFill(Color.web("#d32f2f"));
        g.fillOval(nx - 5, ny - 5, 10, 10);
        g.fillText("nominal " + DynoCore.f0(core.ratedKw) + " kW", l + 6, ny - 6);
        List<Point> pts = core.curve;
        if (pts.isEmpty()) {
            // live trace of the running measurement
            g.setStroke(Color.web("#fb8c00"));
            g.setLineWidth(2);
            g.beginPath();
            boolean first = true;
            for (double[] p : List.copyOf(core.wheelRaw)) {
                double px = l + (r - l) * p[0] / maxRpm, py = b - (b - t) * Math.max(0, p[2]) / maxKw;
                if (first) { g.moveTo(px, py); first = false; } else g.lineTo(px, py);
            }
            g.stroke();
            if (core.wheelRaw.isEmpty()) { g.setFill(ink); g.fillText("No measurement yet", l + 20, t + 24); }
            legend(g, l, t, false);
            return;
        }
        series(g, pts, maxRpm, maxKw, l, r, t, b, 0, Color.web("#d32f2f"), 3);
        if (showWheel) series(g, pts, maxRpm, maxKw, l, r, t, b, 1, Color.web("#fb8c00"), 2);
        if (showDrag) series(g, pts, maxRpm, maxKw, l, r, t, b, 2, Color.web("#8e24aa"), 2);
        if (showTorque) series(g, pts, maxRpm, maxNm, l, r, t, b, 3, Color.web("#1e88e5"), 3);
        Point mp = core.maxPower, mt = core.maxTorque;
        if (mp != null) {
            double px = l + (r - l) * mp.rpm() / maxRpm, py = b - (b - t) * mp.corrected() / maxKw;
            g.setFill(Color.web("#d32f2f"));
            g.fillText(String.format(Locale.US, "%.1f kW @ %.0f", mp.corrected(), mp.rpm()), px - 60, py - 10);
        }
        if (mt != null) {
            double px = l + (r - l) * mt.rpm() / maxRpm, py = b - (b - t) * mt.torque() / maxNm;
            g.setFill(Color.web("#1e88e5"));
            g.fillText(String.format(Locale.US, "%.0f Nm @ %.0f", mt.torque(), mt.rpm()), px - 40, py - 10);
        }
        legend(g, l, t, true);
    }

    private void series(GraphicsContext g, List<Point> pts, double maxRpm, double maxY, double l, double r, double t, double b, int k, Color col, double lw) {
        g.setStroke(col);
        g.setLineWidth(lw);
        g.beginPath();
        boolean first = true;
        for (Point p : pts) {
            double y = switch (k) { case 0 -> p.corrected(); case 1 -> p.wheel(); case 2 -> p.drag(); default -> p.torque(); };
            double px = l + (r - l) * p.rpm() / maxRpm, py = b - (b - t) * Math.max(0, y) / maxY;
            if (first) { g.moveTo(px, py); first = false; } else g.lineTo(px, py);
        }
        g.stroke();
    }

    private void legend(GraphicsContext g, double l, double t, boolean full) {
        String[] n = full ? new String[]{"Engine power (" + core.standard.label + ")", "Wheel power", "Drag power", "Torque"} : new String[]{"Wheel power (live)"};
        Color[] c2 = full ? new Color[]{Color.web("#d32f2f"), Color.web("#fb8c00"), Color.web("#8e24aa"), Color.web("#1e88e5")} : new Color[]{Color.web("#fb8c00")};
        double x = l + 6;
        g.setFont(Font.font("Arial", 11));
        for (int i = 0; i < n.length; i++) {
            g.setFill(c2[i]);
            g.fillRect(x, t - 18, 14, 4);
            g.setFill(ink);
            g.fillText(n[i], x + 18, t - 13);
            x += 18 + n[i].length() * 6.2 + 14;
        }
    }
}
