package com.workshopnet.aligner;

import javafx.geometry.VPos;
import javafx.scene.Cursor;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.layout.Region;
import javafx.scene.paint.Color;
import javafx.scene.shape.ArcType;
import javafx.scene.shape.StrokeLineCap;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.scene.text.TextAlignment;

import java.util.function.DoubleSupplier;

/**
 * Semi-circular live gauge (Beissbarth station): grey track, green tolerance band,
 * needle at the live value, value and caption as text. Card border turns green / red.
 */
public class ArcGauge extends Region {

    static final Color BG = Color.web("#1e242b");
    static final Color ACCENT = Color.web("#00a6e0");
    static final Color OK = Color.web("#3ddc6a");
    static final Color BAD = Color.web("#ff5252");

    private final Canvas canvas = new Canvas();
    private final String caption;
    private final DoubleSupplier value, min, pref, max;
    private final boolean toe;
    private boolean selected, visibleValues = true;

    public ArcGauge(String caption, DoubleSupplier value, DoubleSupplier min, DoubleSupplier pref, DoubleSupplier max, boolean toe) {
        this.caption = caption;
        this.value = value;
        this.min = min;
        this.pref = pref;
        this.max = max;
        this.toe = toe;
        getChildren().add(canvas);
        getStyleClass().add("arc-gauge");
        setPrefSize(250, 170);
        setMinSize(170, 120);
        setCursor(Cursor.HAND);
    }

    public void setSelected(boolean s) { selected = s; }
    public void setShowValues(boolean v) { visibleValues = v; }

    public boolean inSpec() {
        double v = value.getAsDouble();
        return v >= min.getAsDouble() - 1e-9 && v <= max.getAsDouble() + 1e-9;
    }

    @Override
    protected void layoutChildren() {
        canvas.setWidth(getWidth());
        canvas.setHeight(getHeight());
        draw(0);
    }

    public void draw(long now) {
        double w = canvas.getWidth(), h = canvas.getHeight();
        if (w <= 0 || h <= 0) return;
        GraphicsContext g = canvas.getGraphicsContext2D();
        g.clearRect(0, 0, w, h);
        boolean ok = inSpec();
        Color state = !visibleValues ? Color.web("#3a434d") : ok ? OK : BAD;

        g.setFill(BG);
        g.fillRoundRect(1, 1, w - 2, h - 2, 18, 18);
        double pulse = 0.6 + 0.4 * Math.abs(Math.sin(now / 280_000_000.0));
        g.setStroke(selected ? ACCENT.deriveColor(0, 1, 1, pulse) : state.deriveColor(0, 1, 1, 0.75));
        g.setLineWidth(selected ? 4 : 2);
        g.strokeRoundRect(2, 2, w - 4, h - 4, 18, 18);

        g.setFill(Color.web("#9aa7b4"));
        g.setFont(Font.font("System", FontWeight.BOLD, Math.max(12, h * 0.09)));
        g.setTextAlign(TextAlignment.LEFT);
        g.setTextBaseline(VPos.TOP);
        g.fillText(caption, 14, 10);

        double cx = w / 2, cy = h * 0.62, r = Math.min(w * 0.34, h * 0.44);
        double lo = min.getAsDouble(), hi = max.getAsDouble(), p = pref.getAsDouble();
        double half = Math.max(hi - lo, 0.1) * 2.0;
        double a0 = p - half, a1 = p + half;
        g.setLineCap(StrokeLineCap.ROUND);
        g.setLineWidth(Math.max(8, r * 0.16));
        g.setStroke(Color.web("#333c46"));
        g.strokeArc(cx - r, cy - r, 2 * r, 2 * r, 0, 180, ArcType.OPEN);
        double s0 = 180 - (lo - a0) / (a1 - a0) * 180, s1 = 180 - (hi - a0) / (a1 - a0) * 180;
        g.setLineCap(StrokeLineCap.BUTT);
        g.setStroke(OK.deriveColor(0, 1, 0.8, 0.9));
        g.strokeArc(cx - r, cy - r, 2 * r, 2 * r, s1, s0 - s1, ArcType.OPEN);

        if (visibleValues) {
            double v = value.getAsDouble();
            double t = (Math.max(a0, Math.min(a1, v)) - a0) / (a1 - a0);
            double ang = Math.toRadians(180 - t * 180);
            g.setStroke(Color.WHITE);
            g.setLineWidth(3);
            g.setLineCap(StrokeLineCap.ROUND);
            g.strokeLine(cx, cy, cx + Math.cos(ang) * (r + 6), cy - Math.sin(ang) * (r + 6));
            g.setFill(Color.WHITE);
            g.fillOval(cx - 6, cy - 6, 12, 12);
        }
        g.setTextAlign(TextAlignment.CENTER);
        g.setTextBaseline(VPos.TOP);
        g.setFill(state == Color.web("#3a434d") ? Color.web("#7d8995") : state);
        g.setFont(Font.font("System", FontWeight.BOLD, Math.max(16, h * 0.21)));
        String txt = visibleValues ? AlignmentSession.fmt(toe ? WheelSensor.TOE : WheelSensor.CAMBER, value.getAsDouble()) : "--";
        g.fillText(txt, cx, cy + 9);
        g.setFont(Font.font("System", Math.max(10, h * 0.08)));
        g.setFill(Color.web("#7d8995"));
        g.setTextAlign(TextAlignment.RIGHT);
        g.fillText(AlignmentSession.fmt2(lo) + " \u2026 " + AlignmentSession.fmt2(hi), w - 14, 11);
    }
}
