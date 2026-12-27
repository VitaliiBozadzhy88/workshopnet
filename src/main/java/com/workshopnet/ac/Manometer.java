package com.workshopnet.ac;

import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.layout.Region;
import javafx.scene.paint.Color;
import javafx.scene.shape.ArcType;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.scene.text.TextAlignment;

import java.util.function.DoubleSupplier;

/** Analogue refrigerant manometer (LP blue −1…10 bar, HP red −1…30 bar) with the saturation temperature scale. */
public class Manometer extends Region {

    private final Canvas c = new Canvas();
    private final String label;
    private final double min, max;
    private final Color ring, face, ink;
    private final DoubleSupplier value;

    public Manometer(String label, double min, double max, Color ring, Color face, Color ink, DoubleSupplier value) {
        this.label = label;
        this.min = min;
        this.max = max;
        this.ring = ring;
        this.face = face;
        this.ink = ink;
        this.value = value;
        getChildren().add(c);
        setPrefSize(200, 200);
        setMinSize(140, 140);
    }

    @Override
    protected void layoutChildren() {
        double s = Math.min(getWidth(), getHeight());
        c.setWidth(s);
        c.setHeight(s);
        c.setLayoutX((getWidth() - s) / 2);
        draw();
    }

    public void draw() {
        double s = c.getWidth();
        if (s < 20) return;
        GraphicsContext g = c.getGraphicsContext2D();
        g.clearRect(0, 0, s, s);
        double cx = s / 2, cy = s / 2, r = s / 2 - 4;
        g.setFill(ring);
        g.fillOval(cx - r, cy - r, 2 * r, 2 * r);
        g.setFill(face);
        g.fillOval(cx - r * 0.9, cy - r * 0.9, 1.8 * r, 1.8 * r);
        double a0 = 225, sweep = 270;
        // vacuum zone
        g.setStroke(Color.web("#7a8a99"));
        g.setLineWidth(r * 0.06);
        g.strokeArc(cx - r * 0.78, cy - r * 0.78, 1.56 * r, 1.56 * r, a0, -sweep * (0 - min) / (max - min), ArcType.OPEN);
        g.setStroke(ink);
        g.setFill(ink);
        g.setLineWidth(1.2);
        g.setFont(Font.font("Arial", FontWeight.BOLD, r * 0.11));
        g.setTextAlign(TextAlignment.CENTER);
        double stepMajor = max > 15 ? 5 : 1;
        for (double v = Math.ceil(min); v <= max + 1e-6; v += max > 15 ? 1 : 0.5) {
            double a = Math.toRadians(a0 - sweep * (v - min) / (max - min));
            boolean major = Math.abs(v / stepMajor - Math.round(v / stepMajor)) < 1e-6 || v == min;
            double r1 = r * (major ? 0.70 : 0.76), r2 = r * 0.84;
            g.setLineWidth(major ? 2 : 1);
            g.strokeLine(cx + Math.cos(a) * r1, cy - Math.sin(a) * r1, cx + Math.cos(a) * r2, cy - Math.sin(a) * r2);
            if (major) g.fillText(String.valueOf((int) v), cx + Math.cos(a) * r * 0.57, cy - Math.sin(a) * r * 0.57 + r * 0.04);
        }
        g.setFont(Font.font("Arial", FontWeight.BOLD, r * 0.12));
        g.fillText(label, cx, cy + r * 0.38);
        g.setFont(Font.font("Arial", r * 0.09));
        g.fillText("bar", cx, cy + r * 0.52);
        double v = Math.max(min, Math.min(max, value.getAsDouble()));
        double a = Math.toRadians(a0 - sweep * (v - min) / (max - min));
        g.setStroke(Color.web("#d7262e"));
        g.setLineWidth(r * 0.045);
        g.strokeLine(cx - Math.cos(a) * r * 0.12, cy + Math.sin(a) * r * 0.12, cx + Math.cos(a) * r * 0.78, cy - Math.sin(a) * r * 0.78);
        g.setFill(Color.web("#222"));
        g.fillOval(cx - r * 0.07, cy - r * 0.07, r * 0.14, r * 0.14);
        g.setFill(ink);
        g.setFont(Font.font("Menlo", FontWeight.BOLD, r * 0.13));
        g.fillText(String.format(java.util.Locale.US, "%+.2f", value.getAsDouble()), cx, cy + r * 0.72);
    }
}
