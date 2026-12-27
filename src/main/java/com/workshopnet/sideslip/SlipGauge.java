package com.workshopnet.sideslip;

import javafx.geometry.VPos;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.layout.Pane;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.scene.text.TextAlignment;

/**
 * Horizontal side slip scale −20 … +20 m/km: green ±5, yellow ±7, red beyond; needle with the
 * live value, marker of the accepted result, "toe-out" (divergent) left and "toe-in" (convergent) right.
 */
public class SlipGauge extends Pane {

    private final Canvas c = new Canvas();
    private final Color bg, text, needle;
    private double value, result = Double.NaN;
    private String label = "";

    public SlipGauge(Color bg, Color text, Color needle) {
        this.bg = bg;
        this.text = text;
        this.needle = needle;
        getChildren().add(c);
        setMinHeight(150);
    }

    public void set(double value, double result, String label) {
        this.value = value;
        this.result = result;
        this.label = label;
        draw();
    }

    @Override
    protected void layoutChildren() {
        c.setWidth(getWidth());
        c.setHeight(getHeight());
        draw();
    }

    private void draw() {
        double w = c.getWidth(), h = c.getHeight();
        if (w < 100 || h < 60) return;
        GraphicsContext g = c.getGraphicsContext2D();
        g.setFill(bg);
        g.fillRect(0, 0, w, h);
        double x0 = 40, x1 = w - 40, y = h * 0.42, bh = 30, range = SideSlipCore.RANGE;
        zone(g, x0, x1, y, bh, -range, -SideSlipCore.LIMIT, Color.web("#e5484d"));
        zone(g, x0, x1, y, bh, -SideSlipCore.LIMIT, -SideSlipCore.GOOD, Color.web("#f5a623"));
        zone(g, x0, x1, y, bh, -SideSlipCore.GOOD, SideSlipCore.GOOD, Color.web("#2fbf71"));
        zone(g, x0, x1, y, bh, SideSlipCore.GOOD, SideSlipCore.LIMIT, Color.web("#f5a623"));
        zone(g, x0, x1, y, bh, SideSlipCore.LIMIT, range, Color.web("#e5484d"));
        g.setFill(text);
        g.setStroke(text);
        g.setFont(Font.font("System", 12));
        g.setTextAlign(TextAlignment.CENTER);
        g.setTextBaseline(VPos.TOP);
        for (int v = -20; v <= 20; v += 5) {
            double xx = x(v, x0, x1, range);
            g.setLineWidth(v == 0 ? 2 : 1);
            g.strokeLine(xx, y + bh, xx, y + bh + (v % 10 == 0 ? 10 : 6));
            g.fillText((v > 0 ? "+" : "") + v, xx, y + bh + 12);
        }
        g.setFont(Font.font("System", FontWeight.BOLD, 13));
        g.setTextAlign(TextAlignment.LEFT);
        g.fillText("◀ toe-out (divergent)", x0, 10);
        g.setTextAlign(TextAlignment.RIGHT);
        g.fillText("toe-in (convergent) ▶", x1, 10);
        if (!Double.isNaN(result)) {
            double rx = x(Math.max(-range, Math.min(range, result)), x0, x1, range);
            g.setFill(text);
            g.fillPolygon(new double[]{rx - 8, rx + 8, rx}, new double[]{y - 14, y - 14, y - 2}, 3);
        }
        double nx = x(Math.max(-range, Math.min(range, value)), x0, x1, range);
        g.setStroke(needle);
        g.setLineWidth(5);
        g.strokeLine(nx, y - 8, nx, y + bh + 4);
        g.setTextAlign(TextAlignment.CENTER);
        g.setTextBaseline(VPos.BOTTOM);
        g.setFont(Font.font("System", FontWeight.BOLD, 30));
        g.setFill(text);
        g.fillText(label, w / 2, h - 4);
    }

    private static void zone(GraphicsContext g, double x0, double x1, double y, double bh, double a, double b, Color col) {
        g.setFill(col);
        double xa = x(a, x0, x1, SideSlipCore.RANGE), xb = x(b, x0, x1, SideSlipCore.RANGE);
        g.fillRect(xa, y, xb - xa, bh);
    }

    private static double x(double v, double x0, double x1, double range) { return x0 + (v + range) / (2 * range) * (x1 - x0); }
}
