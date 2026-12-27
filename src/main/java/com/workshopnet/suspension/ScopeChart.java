package com.workshopnet.suspension;

import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.layout.Pane;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;

import java.util.List;

/** Live wheel contact force: static load line with the dynamic force band (envelope) per side. */
public class ScopeChart extends Pane {

    private final Canvas canvas = new Canvas();
    private final SuspensionCore core;
    private final Color bg, grid, text, left, right;

    public ScopeChart(SuspensionCore core, Color bg, Color grid, Color text, Color left, Color right) {
        this.core = core;
        this.bg = bg;
        this.grid = grid;
        this.text = text;
        this.left = left;
        this.right = right;
        getChildren().add(canvas);
        setMinHeight(120);
    }

    @Override
    protected void layoutChildren() {
        canvas.setWidth(getWidth());
        canvas.setHeight(getHeight());
        draw();
    }

    public void draw() {
        double w = canvas.getWidth(), h = canvas.getHeight();
        if (w < 40 || h < 40) return;
        GraphicsContext g = canvas.getGraphicsContext2D();
        g.setFill(bg);
        g.fillRect(0, 0, w, h);
        g.setStroke(grid);
        g.setLineWidth(1);
        for (int i = 1; i < 4; i++) g.strokeLine(0, h * i / 4, w, h * i / 4);
        g.setFill(text);
        g.setFont(Font.font("System", 11));
        g.fillText("Wheel contact force  L / R", 8, 14);
        List<double[]> s = core.scope;
        if (s.size() < 2) return;
        double max = 1;
        for (double[] e : s) max = Math.max(max, Math.max(e[1] + e[2], e[3] + e[4]));
        max *= 1.15;
        band(g, s, 1, 2, left, w, h / 2, max, 0);
        band(g, s, 3, 4, right, w, h / 2, max, h / 2);
    }

    private void band(GraphicsContext g, List<double[]> s, int st, int amp, Color c, double w, double h, double max, double top) {
        int n = s.size();
        double dx = w / Math.max(1, n - 1);
        g.setFill(Color.color(c.getRed(), c.getGreen(), c.getBlue(), 0.35));
        g.beginPath();
        for (int i = 0; i < n; i++) {
            double[] e = s.get(i);
            double yy = top + h - (e[st] + e[amp]) / max * h;
            if (i == 0) g.moveTo(0, yy); else g.lineTo(i * dx, yy);
        }
        for (int i = n - 1; i >= 0; i--) {
            double[] e = s.get(i);
            g.lineTo(i * dx, top + h - Math.max(0, e[st] - e[amp]) / max * h);
        }
        g.closePath();
        g.fill();
        g.setStroke(c);
        g.setLineWidth(1.6);
        g.beginPath();
        for (int i = 0; i < n; i++) {
            double[] e = s.get(i);
            double yy = top + h - e[st] / max * h;
            if (i == 0) g.moveTo(0, yy); else g.lineTo(i * dx, yy);
        }
        g.stroke();
    }
}
