package com.workshopnet.emission;

import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.layout.Pane;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;

import java.util.List;

/** Scrolling trend of several measured values (last 60 s), each with its own scale and an optional limit line. */
public class TrendChart extends Pane {

    public record Series(String name, int index, double max, double limit, Color color) {}

    private final Canvas canvas = new Canvas();
    private final boolean dark;
    private List<double[]> data = List.of();
    private List<Series> series = List.of();
    private double window = 60;

    public TrendChart(boolean dark) {
        this.dark = dark;
        getChildren().add(canvas);
        setMinHeight(140);
    }

    public void set(List<double[]> data, List<Series> series) {
        this.data = data;
        this.series = series;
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
        g.setFill(dark ? Color.web("#0c1a2c") : Color.WHITE);
        g.fillRect(0, 0, w, h);
        double l = 10, r = 10, t = 22, b = 18, pw = w - l - r, ph = h - t - b;
        g.setStroke(dark ? Color.web("#1c3150") : Color.web("#e3e8ee"));
        g.setLineWidth(1);
        for (int i = 0; i <= 4; i++) g.strokeLine(l, t + ph * i / 4, l + pw, t + ph * i / 4);
        double tEnd = data.isEmpty() ? window : data.getLast()[0];
        double tStart = tEnd - window;
        g.setFont(Font.font("Arial", 11));
        double lx = l;
        for (Series s : series) {
            g.setFill(s.color());
            g.fillRect(lx, 6, 10, 10);
            g.setFill(dark ? Color.web("#c9d6e6") : Color.web("#46525e"));
            g.fillText(s.name(), lx + 14, 15);
            lx += 14 + s.name().length() * 6.5 + 18;
            if (s.limit() > 0) {
                double y = t + ph - ph * Math.min(1, s.limit() / s.max());
                g.setStroke(s.color().deriveColor(0, 1, 1, 0.6));
                g.setLineDashes(5, 4);
                g.strokeLine(l, y, l + pw, y);
                g.setLineDashes(null);
            }
            g.setStroke(s.color());
            g.setLineWidth(2);
            g.beginPath();
            boolean first = true;
            for (double[] p : data) {
                if (p[0] < tStart) continue;
                double x = l + pw * (p[0] - tStart) / window, y = t + ph - ph * Math.min(1, Math.max(0, p[s.index()] / s.max()));
                if (first) { g.moveTo(x, y); first = false; } else g.lineTo(x, y);
            }
            g.stroke();
            g.setLineWidth(1);
        }
        g.setFill(dark ? Color.web("#6f86a3") : Color.web("#8a96a3"));
        g.fillText("−60 s", l, h - 4);
        g.fillText("now", l + pw - 22, h - 4);
    }
}
