package com.workshopnet.dyno;

import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.layout.Region;
import javafx.scene.paint.Color;
import javafx.scene.shape.ArcType;
import javafx.scene.shape.StrokeLineCap;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.scene.text.TextAlignment;

import java.util.Locale;
import java.util.function.DoubleSupplier;

/** Circular dial (power, rpm, speed, tractive force) with value arc, scale, red zone and digital value. */
public class Dial extends Region {

    private final Canvas c = new Canvas();
    private final String title, unit;
    private final double max, red;
    private final int dec;
    private final DoubleSupplier value;
    private final Color face, ink, arc, track;

    public Dial(String title, String unit, double max, double red, int dec, Color face, Color ink, Color arc, Color track, DoubleSupplier value) {
        this.title = title;
        this.unit = unit;
        this.max = max;
        this.red = red;
        this.dec = dec;
        this.value = value;
        this.face = face;
        this.ink = ink;
        this.arc = arc;
        this.track = track;
        getChildren().add(c);
        setPrefSize(190, 190);
        setMinSize(120, 120);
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
        double cx = s / 2, cy = s / 2, r = s / 2 - 6;
        g.setFill(face);
        g.fillOval(cx - r, cy - r, 2 * r, 2 * r);
        double a0 = 225, sweep = 270, rr = r * 0.82;
        g.setLineCap(StrokeLineCap.BUTT);
        g.setStroke(track);
        g.setLineWidth(r * 0.12);
        g.strokeArc(cx - rr, cy - rr, 2 * rr, 2 * rr, a0, -sweep, ArcType.OPEN);
        if (red < max) {
            g.setStroke(Color.web("#e53935"));
            g.setLineWidth(r * 0.05);
            double ar = rr + r * 0.1;
            g.strokeArc(cx - ar, cy - ar, 2 * ar, 2 * ar, a0 - sweep * red / max, -sweep * (1 - red / max), ArcType.OPEN);
        }
        double v = Math.max(0, Math.min(max, value.getAsDouble()));
        g.setStroke(arc);
        g.setLineWidth(r * 0.12);
        g.strokeArc(cx - rr, cy - rr, 2 * rr, 2 * rr, a0, -sweep * v / max, ArcType.OPEN);
        g.setStroke(ink);
        g.setFill(ink);
        g.setLineWidth(1.2);
        g.setTextAlign(TextAlignment.CENTER);
        g.setFont(Font.font("Arial", r * 0.1));
        for (int i = 0; i <= 10; i++) {
            double a = Math.toRadians(a0 - sweep * i / 10.0);
            double r1 = r * 0.62, r2 = r * 0.69;
            g.strokeLine(cx + Math.cos(a) * r1, cy - Math.sin(a) * r1, cx + Math.cos(a) * r2, cy - Math.sin(a) * r2);
            if (i % 2 == 0) {
                double lv = max * i / 10.0;
                String t = max >= 1000 ? String.format(Locale.US, "%.0f", lv / 1000) : String.format(Locale.US, "%.0f", lv);
                g.fillText(t, cx + Math.cos(a) * r * 0.5, cy - Math.sin(a) * r * 0.5 + r * 0.035);
            }
        }
        g.setFont(Font.font("Arial", FontWeight.BOLD, r * 0.24));
        g.fillText(String.format(Locale.US, "%." + dec + "f", value.getAsDouble()), cx, cy + r * 0.12);
        g.setFont(Font.font("Arial", r * 0.11));
        g.fillText(unit + (max >= 1000 ? "  (×1000 scale)" : ""), cx, cy + r * 0.3);
        g.setFont(Font.font("Arial", FontWeight.BOLD, r * 0.12));
        g.fillText(title, cx, cy + r * 0.62);
    }
}
