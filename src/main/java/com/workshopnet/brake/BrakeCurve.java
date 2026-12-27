package com.workshopnet.brake;

import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.layout.Pane;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;

import java.util.List;
import java.util.Locale;

/** Brake force over time for left and right wheel, with the slip limit line. */
public class BrakeCurve extends Pane {

    private final Canvas canvas = new Canvas();
    private final boolean dark;
    private final Color left, right;
    private List<double[]> data = List.of();
    private double scale = 6, limit;

    public BrakeCurve(boolean dark, Color left, Color right) {
        this.dark = dark;
        this.left = left;
        this.right = right;
        getChildren().add(canvas);
        setMinHeight(160);
    }

    public void set(List<double[]> data, double scale, double limit) {
        this.data = data;
        this.scale = scale;
        this.limit = limit;
        draw();
    }

    @Override
    protected void layoutChildren() {
        canvas.setWidth(getWidth());
        canvas.setHeight(getHeight());
        draw();
    }

    private void draw() {
        double w = canvas.getWidth(), h = canvas.getHeight();
        if (w <= 0 || h <= 0) return;
        GraphicsContext g = canvas.getGraphicsContext2D();
        g.setFill(dark ? Color.web("#101418") : Color.WHITE);
        g.fillRect(0, 0, w, h);
        double l = 40, r = 12, t = 10, b = 24, pw = w - l - r, ph = h - t - b;
        Color grid = dark ? Color.web("#26303a") : Color.web("#e3e8ee");
        Color txt = dark ? Color.web("#8a96a3") : Color.web("#5b6875");
        g.setFont(Font.font("Arial", 11));
        g.setLineWidth(1);
        double tMax = data.isEmpty() ? 10 : Math.max(10, data.getLast()[0]);
        for (int i = 0; i <= (int) scale; i++) {
            double y = t + ph - ph * i / scale;
            g.setStroke(grid);
            g.strokeLine(l, y, l + pw, y);
            g.setFill(txt);
            g.fillText(i + " kN", 4, y + 4);
        }
        for (int s = 0; s <= tMax; s += 2) {
            double x = l + pw * s / tMax;
            g.setFill(txt);
            g.fillText(s + " s", x - 6, h - 6);
        }
        if (limit > 0) {
            double y = t + ph - ph * Math.min(1, limit / scale);
            g.setStroke(Color.web("#f0a020"));
            g.setLineDashes(6, 4);
            g.strokeLine(l, y, l + pw, y);
            g.setLineDashes(null);
            g.setFill(Color.web("#f0a020"));
            g.fillText(String.format(Locale.US, "slip ≈ %.1f kN", limit), l + pw - 92, y - 4);
        }
        for (int side = 1; side <= 2; side++) {
            g.setStroke(side == 1 ? left : right);
            g.setLineWidth(2.4);
            g.beginPath();
            boolean first = true;
            for (double[] p : data) {
                double x = l + pw * p[0] / tMax, y = t + ph - ph * Math.min(1, p[side] / scale);
                if (first) { g.moveTo(x, y); first = false; } else g.lineTo(x, y);
            }
            g.stroke();
        }
    }
}
