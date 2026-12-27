package com.workshopnet.aligner;

import javafx.geometry.Pos;
import javafx.scene.Cursor;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.control.Label;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.SVGPath;

import java.util.function.DoubleSupplier;

/**
 * Measured value block in the style of the Bosch FWA program description:
 * caption, a small scale with the tolerance zone and an arrow showing the current value,
 * the numeric value (white background / green text = within tolerance,
 * red background / black text = outside tolerance) and an optional wrench symbol for setting help.
 */
public class BoschValueBlock extends VBox {

    private final DoubleSupplier value, min, pref, max;
    private final boolean toeDigits;
    private final Canvas scale = new Canvas(150, 18);
    private final Label number = new Label("--");
    private final SVGPath wrench = new SVGPath();
    private Boolean lastOk;

    public BoschValueBlock(String caption, DoubleSupplier value, DoubleSupplier min, DoubleSupplier pref, DoubleSupplier max,
                           boolean toeDigits, boolean adjustable) {
        this.value = value;
        this.min = min;
        this.pref = pref;
        this.max = max;
        this.toeDigits = toeDigits;
        getStyleClass().add("bosch-block");
        setAlignment(Pos.CENTER);
        setSpacing(3);

        Label cap = new Label(caption);
        cap.getStyleClass().add("bosch-block-caption");
        number.getStyleClass().add("bosch-block-number");
        number.setMaxWidth(Double.MAX_VALUE);
        number.setAlignment(Pos.CENTER);

        wrench.setContent("M22.7 19l-9.1-9.1c.9-2.3.4-5-1.5-6.9-2-2-5-2.4-7.4-1.3L9 6 6 9 1.6 4.7C.4 7.1.9 10.1 2.9 12.1c1.9 1.9 4.6 2.4 6.9 1.5l9.1 9.1c.4.4 1 .4 1.4 0l2.3-2.3c.5-.4.5-1.1.1-1.4z");
        wrench.getStyleClass().add("bosch-wrench");
        wrench.setScaleX(0.8);
        wrench.setScaleY(0.8);
        wrench.setVisible(adjustable);
        wrench.setCursor(Cursor.HAND);
        Tooltip.install(wrench, new Tooltip("Double-click for setting help"));

        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);
        HBox top = new HBox(4, cap, sp, wrench);
        top.setAlignment(Pos.CENTER_LEFT);
        top.setMaxWidth(150);

        getChildren().addAll(top, scale, number);
        setCursor(Cursor.HAND);
    }

    public SVGPath wrench() { return wrench; }

    public void setActive(boolean active) {
        if (active) { if (!getStyleClass().contains("bosch-block-active")) getStyleClass().add("bosch-block-active"); }
        else getStyleClass().remove("bosch-block-active");
    }

    public boolean inSpec() {
        double v = value.getAsDouble();
        return v >= min.getAsDouble() - 1e-9 && v <= max.getAsDouble() + 1e-9;
    }

    public void refresh(boolean show) {
        if (!show) {
            number.setText("--");
            setOk(null);
            drawScale(false);
            return;
        }
        double v = value.getAsDouble();
        number.setText(AlignmentSession.fmt(toeDigits ? WheelSensor.TOE : WheelSensor.CAMBER, v)
                .replace("°", "°"));
        setOk(inSpec());
        drawScale(true);
    }

    private void setOk(Boolean ok) {
        if (ok == lastOk && ok != null) return;
        number.getStyleClass().removeAll("bosch-in", "bosch-out", "bosch-none");
        number.getStyleClass().add(ok == null ? "bosch-none" : ok ? "bosch-in" : "bosch-out");
        lastOk = ok;
    }

    private void drawScale(boolean show) {
        GraphicsContext g = scale.getGraphicsContext2D();
        double w = scale.getWidth(), h = scale.getHeight();
        g.clearRect(0, 0, w, h);
        double lo = min.getAsDouble(), hi = max.getAsDouble(), p = pref.getAsDouble();
        double half = Math.max(hi - lo, 0.1) * 1.6;
        double a = p - half, b = p + half;
        double y = h - 5;
        g.setStroke(Color.web("#8a96a3"));
        g.setLineWidth(1);
        g.strokeLine(4, y, w - 4, y);
        for (int i = 0; i <= 8; i++) {
            double x = 4 + (w - 8) * i / 8.0;
            g.strokeLine(x, y - 2, x, y + 2);
        }
        double x0 = 4 + (lo - a) / (b - a) * (w - 8), x1 = 4 + (hi - a) / (b - a) * (w - 8);
        g.setFill(Color.web("#2fae3a"));
        g.fillRect(x0, y - 3, x1 - x0, 6);
        if (!show) return;
        double v = value.getAsDouble();
        double vx = 4 + (Math.max(a, Math.min(b, v)) - a) / (b - a) * (w - 8);
        g.setFill(inSpec() ? Color.web("#1d2b39") : Color.web("#e20015"));
        g.fillPolygon(new double[]{vx - 6, vx + 6, vx}, new double[]{0, 0, y - 3}, 3);
    }
}
