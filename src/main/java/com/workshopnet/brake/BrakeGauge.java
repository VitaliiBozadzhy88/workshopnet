package com.workshopnet.brake;

import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.layout.Pane;
import javafx.scene.paint.Color;
import javafx.scene.shape.ArcType;
import javafx.scene.shape.StrokeLineCap;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.scene.text.TextAlignment;

/** Analogue brake force dial (0 … scale kN) with live pointer, red drag pointer for the peak and digital readout. */
public class BrakeGauge extends Pane {

    private final Canvas canvas = new Canvas();
    private final String side;
    private final double scale;
    private final boolean dark;
    private final Color accent;
    private double value, peak;
    private boolean slip, hold;

    public BrakeGauge(String side, double scale, boolean dark, Color accent) {
        this.side = side;
        this.scale = scale;
        this.dark = dark;
        this.accent = accent;
        getChildren().add(canvas);
        widthProperty().addListener(o -> draw());
        heightProperty().addListener(o -> draw());
        setMinSize(220, 220);
        setPrefSize(340, 340);
    }

    public void set(double value, double peak, boolean slip) {
        set(value, peak, slip, false);
    }

    /** {@code hold}: the readout shows the peak value (peak value display after the measurement). */
    public void set(double value, double peak, boolean slip, boolean hold) {
        this.hold = hold;
        this.value = value;
        this.peak = peak;
        this.slip = slip;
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
        g.clearRect(0, 0, w, h);
        double s = Math.min(w, h), cx = w / 2, cy = h / 2 + s * 0.04, r = s * 0.44;
        // face
        g.setFill(dark ? Color.web("#1b1f24") : Color.web("#fbfcfd"));
        g.fillOval(cx - r - 10, cy - r - 10, 2 * r + 20, 2 * r + 20);
        g.setStroke(dark ? Color.web("#3a424c") : Color.web("#b8c1cb"));
        g.setLineWidth(6);
        g.strokeOval(cx - r - 10, cy - r - 10, 2 * r + 20, 2 * r + 20);
        double start = 225, sweep = -270;
        // coloured band near the top end
        g.setLineCap(StrokeLineCap.BUTT);
        g.setLineWidth(s * 0.035);
        g.setStroke(accent.deriveColor(0, 1, 1, 0.35));
        g.strokeArc(cx - r * 0.86, cy - r * 0.86, r * 1.72, r * 1.72, start, sweep, ArcType.OPEN);
        // ticks
        Color fg = dark ? Color.web("#e8edf2") : Color.web("#1d2b39");
        int majors = (int) scale;
        for (int i = 0; i <= majors * 5; i++) {
            double a = Math.toRadians(start + sweep * i / (majors * 5.0));
            boolean major = i % 5 == 0;
            double r1 = r * (major ? 0.78 : 0.84), r2 = r * 0.95;
            g.setStroke(fg);
            g.setLineWidth(major ? 3 : 1.2);
            g.strokeLine(cx + r1 * Math.cos(a), cy - r1 * Math.sin(a), cx + r2 * Math.cos(a), cy - r2 * Math.sin(a));
            if (major) {
                g.setFill(fg);
                g.setFont(Font.font("Arial", FontWeight.BOLD, s * 0.06));
                g.setTextAlign(TextAlignment.CENTER);
                double rt = r * 0.64;
                g.fillText(String.valueOf(i / 5), cx + rt * Math.cos(a), cy - rt * Math.sin(a) + s * 0.02);
            }
        }
        g.setFill(dark ? Color.web("#8a96a3") : Color.web("#5b6875"));
        g.setFont(Font.font("Arial", FontWeight.BOLD, s * 0.05));
        g.fillText("kN", cx, cy - r * 0.32);
        g.setFont(Font.font("Arial", FontWeight.BOLD, s * 0.075));
        g.setFill(accent);
        g.fillText(side, cx, cy + r * 0.78);
        // drag pointer (peak)
        needle(g, cx, cy, r * 0.9, start + sweep * Math.min(1, peak / scale), Color.web("#e20015"), 2.5);
        // live pointer
        needle(g, cx, cy, r * 0.92, start + sweep * Math.min(1, value / scale), fg, 5);
        g.setFill(dark ? Color.web("#3a424c") : Color.web("#46525e"));
        g.fillOval(cx - s * 0.04, cy - s * 0.04, s * 0.08, s * 0.08);
        // digital readout
        double bw = s * 0.32, bh = s * 0.12, bx = cx - bw / 2, by = cy + r * 0.12;
        g.setFill(slip ? Color.web("#e20015") : (dark ? Color.web("#0d1014") : Color.web("#1d2b39")));
        g.fillRoundRect(bx, by, bw, bh, 8, 8);
        g.setFill(Color.web(slip ? "#ffffff" : "#7CFC9A"));
        g.setFont(Font.font("Menlo", FontWeight.BOLD, s * 0.085));
        g.fillText(String.format(java.util.Locale.US, "%.2f", hold ? peak : value), cx, by + bh * 0.76);
    }

    private static void needle(GraphicsContext g, double cx, double cy, double len, double deg, Color c, double width) {
        double a = Math.toRadians(deg);
        g.setStroke(c);
        g.setLineWidth(width);
        g.setLineCap(StrokeLineCap.ROUND);
        g.strokeLine(cx - len * 0.12 * Math.cos(a), cy + len * 0.12 * Math.sin(a), cx + len * Math.cos(a), cy - len * Math.sin(a));
    }
}
