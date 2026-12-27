package com.workshopnet.headlight;

import com.workshopnet.headlight.HeadlightCore.*;
import javafx.geometry.VPos;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.layout.Pane;
import javafx.scene.paint.*;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.scene.text.TextAlignment;

/**
 * Camera image of the projection screen: light distribution of the lamp in front of the camera
 * (low beam with asymmetric 15° cut-off, or high beam hot spot), % grid, target lines with the
 * tolerance band (green when inside, red when outside) and adjustment arrows.
 */
public class BeamView extends Pane {

    private final Canvas c = new Canvas();
    private final HeadlightCore core;
    private final Color bg, grid, text;
    private final boolean falseColour;
    private static final double X = 4.0, Y_TOP = 2.0, Y_BOTTOM = -4.0;

    public BeamView(HeadlightCore core, Color bg, Color grid, Color text, boolean falseColour) {
        this.core = core;
        this.bg = bg;
        this.grid = grid;
        this.text = text;
        this.falseColour = falseColour;
        getChildren().add(c);
        setMinSize(320, 220);
        core.tick.addListener(o -> draw());
    }

    @Override
    protected void layoutChildren() {
        c.setWidth(getWidth());
        c.setHeight(getHeight());
        draw();
    }

    private double px(double x, double w) { return (x + X) / (2 * X) * w; }

    private double py(double y, double h) { return (Y_TOP - y) / (Y_TOP - Y_BOTTOM) * h; }

    public void draw() {
        double w = c.getWidth(), h = c.getHeight();
        if (w < 50 || h < 50) return;
        GraphicsContext g = c.getGraphicsContext2D();
        g.setFill(bg);
        g.fillRect(0, 0, w, h);
        Step s = core.step.get();
        if (!s.lamp()) {
            g.setFill(text);
            g.setFont(Font.font("System", FontWeight.BOLD, 18));
            g.setTextAlign(TextAlignment.CENTER);
            g.setTextBaseline(VPos.CENTER);
            g.fillText(s == Step.ALIGN ? (core.aligned.get() ? "Device aligned" : "Align the device — laser on the vehicle centre line") : "Camera ready", w / 2, h / 2);
            grid(g, w, h);
            return;
        }
        light(g, w, h, s.beam);
        grid(g, w, h);
        target(g, w, h, s.beam);
    }

    private void grid(GraphicsContext g, double w, double h) {
        g.setStroke(grid);
        g.setLineWidth(0.6);
        g.setFill(text);
        g.setFont(Font.font("System", 10));
        for (double x = -X; x <= X + 1e-6; x += 0.5) {
            double xx = px(x, w);
            g.setLineWidth(Math.abs(x) < 1e-6 ? 1.4 : 0.6);
            g.strokeLine(xx, 0, xx, h);
            if (Math.abs(x % 1) < 1e-6 && Math.abs(x) > 1e-6 && Math.abs(x) < X - 1e-6) {
                g.setTextAlign(TextAlignment.CENTER);
                g.setTextBaseline(VPos.BOTTOM);
                g.fillText((x > 0 ? "+" : "") + (int) x + "%", xx, h - 2);
            }
        }
        for (double y = Y_BOTTOM; y <= Y_TOP + 1e-6; y += 0.5) {
            double yy = py(y, h);
            g.setLineWidth(Math.abs(y) < 1e-6 ? 1.4 : 0.6);
            g.strokeLine(0, yy, w, yy);
            if (Math.abs(y % 1) < 1e-6 && y > Y_BOTTOM + 1e-6) {
                g.setTextAlign(TextAlignment.LEFT);
                g.setTextBaseline(VPos.BOTTOM);
                g.fillText((y > 0 ? "+" : "") + (int) y + "%", 4, yy - 1);
            }
        }
    }

    private void light(GraphicsContext g, double w, double h, Beam beam) {
        double v = core.v.get(), hh = core.h.get(), k = Math.min(1.2, core.intensity.get() / (beam == Beam.LOW ? 20 : 70));
        Color hot = falseColour ? Color.web("#ffef5a") : Color.web("#fffbe8");
        Color mid = falseColour ? Color.web("#ff7a1a") : Color.web("#d9d3c0");
        Color low = falseColour ? Color.web("#2a3fbf") : Color.web("#6d6a60");
        if (beam == Beam.LOW) {
            g.save();
            g.beginPath();
            double kx = px(hh, w), ky = py(v, h);
            g.moveTo(0, ky);
            g.lineTo(kx, ky);
            double t15 = Math.tan(Math.toRadians(15)), step = 1.0;   // 15° rise of the cut-off on the near side, then level
            g.lineTo(px(hh + step / t15, w), py(v + step, h));
            g.lineTo(w, py(v + step, h));
            g.lineTo(w, h);
            g.lineTo(0, h);
            g.closePath();
            g.clip();
            double cx = px(hh + 0.6, w), cy = py(v - 0.9, h);
            g.setFill(new RadialGradient(0, 0, cx, cy, w * 0.55, false, CycleMethod.NO_CYCLE,
                    new Stop(0, hot.deriveColor(0, 1, 1, Math.min(1, 0.95 * k))), new Stop(0.25, mid.deriveColor(0, 1, 1, 0.85 * k)),
                    new Stop(0.7, low.deriveColor(0, 1, 1, 0.55 * k)), new Stop(1, Color.TRANSPARENT)));
            g.fillRect(0, 0, w, h);
            g.restore();
        } else {
            double cx = px(hh, w), cy = py(v, h);
            g.setFill(new RadialGradient(0, 0, cx, cy, w * 0.32, false, CycleMethod.NO_CYCLE,
                    new Stop(0, hot.deriveColor(0, 1, 1, Math.min(1, k))), new Stop(0.2, mid.deriveColor(0, 1, 1, 0.8 * k)),
                    new Stop(0.6, low.deriveColor(0, 1, 1, 0.45 * k)), new Stop(1, Color.TRANSPARENT)));
            g.fillRect(0, 0, w, h);
        }
    }

    private void target(GraphicsContext g, double w, double h, Beam beam) {
        boolean ok = core.liveOk();
        Color st = ok ? Color.web("#2fdc6f") : Color.web("#ff4d4d");
        double tv = core.targetV(beam);
        double vt = beam == Beam.LOW ? (core.measured.get() ? HeadlightCore.LOW_V_TOL : HeadlightCore.LOW_V_TEST) : HeadlightCore.HIGH_V_TOL;
        double ht = beam == Beam.LOW ? HeadlightCore.LOW_H_TOL : HeadlightCore.HIGH_H_TOL;
        g.setFill(st.deriveColor(0, 1, 1, 0.16));
        g.fillRect(px(-ht, w), py(tv + vt, h), px(ht, w) - px(-ht, w), py(tv - vt, h) - py(tv + vt, h));
        g.setStroke(st);
        g.setLineWidth(2);
        g.setLineDashes(8, 6);
        g.strokeLine(0, py(tv, h), w, py(tv, h));
        g.strokeLine(px(0, w), 0, px(0, w), h);
        g.setLineDashes((double[]) null);
        g.strokeRect(px(-ht, w), py(tv + vt, h), px(ht, w) - px(-ht, w), py(tv - vt, h) - py(tv + vt, h));
        // measured point (kink or hot spot)
        double mx = px(core.h.get(), w), my = py(core.v.get(), h);
        g.setStroke(Color.WHITE);
        g.setLineWidth(2.5);
        g.strokeLine(mx - 12, my, mx + 12, my);
        g.strokeLine(mx, my - 12, mx, my + 12);
        g.setFill(st);
        g.fillOval(mx - 5, my - 5, 10, 10);
        // adjustment arrows
        if (!ok && core.measured.get() && beam == Beam.LOW) {
            g.setFont(Font.font("System", FontWeight.BOLD, 34));
            g.setTextAlign(TextAlignment.CENTER);
            g.setTextBaseline(VPos.CENTER);
            g.setFill(Color.web("#ffcc00"));
            double dv = tv - core.v.get(), dh = -core.h.get();
            if (Math.abs(dv) > HeadlightCore.LOW_V_TOL) g.fillText(dv > 0 ? "▲" : "▼", w - 40, h / 2 + (dv > 0 ? -30 : 30));
            if (Math.abs(dh) > HeadlightCore.LOW_H_TOL) g.fillText(dh > 0 ? "▶" : "◀", w / 2 + (dh > 0 ? 60 : -60), 34);
        }
    }
}
