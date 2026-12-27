package com.workshopnet.balancer;

import com.workshopnet.balancer.BalancerCore.*;
import javafx.geometry.VPos;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.layout.Pane;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.scene.text.TextAlignment;

/**
 * Wheel graphic: rotating front view (tyre, rim, spokes) with the correction position at 12 o'clock
 * (laser line), the weights on the rim (placed = solid, next = blinking ring), positioning arrows, and a
 * rim cross-section with the inner / outer correction planes and their weights.
 */
public class WheelGraphic extends Pane {

    private final Canvas c = new Canvas();
    private final BalancerCore core;
    private final Color bg, tyre, rim, text, accent, ok, bad;
    private final int spokes;

    public WheelGraphic(BalancerCore core, Color bg, Color tyre, Color rim, Color text, Color accent, Color ok, Color bad, int spokes) {
        this.core = core;
        this.bg = bg;
        this.tyre = tyre;
        this.rim = rim;
        this.text = text;
        this.accent = accent;
        this.ok = ok;
        this.bad = bad;
        this.spokes = spokes;
        getChildren().add(c);
        setMinSize(300, 260);
        core.tick.addListener(o -> draw());
    }

    @Override
    protected void layoutChildren() {
        c.setWidth(getWidth());
        c.setHeight(getHeight());
        draw();
    }

    public void draw() {
        double w = c.getWidth(), h = c.getHeight();
        if (w < 100 || h < 100) return;
        GraphicsContext g = c.getGraphicsContext2D();
        g.setFill(bg);
        g.fillRect(0, 0, w, h);
        double profileW = Math.min(180, w * 0.28);
        double cx = (w - profileW) / 2, cy = h / 2, r = Math.min(cx - 20, cy - 26);
        front(g, cx, cy, r);
        profile(g, w - profileW + 10, 20, profileW - 30, h - 40);
    }

    private void front(GraphicsContext g, double cx, double cy, double r) {
        double a = Math.toRadians(core.angle.get());
        // tyre
        g.setFill(tyre);
        g.fillOval(cx - r, cy - r, 2 * r, 2 * r);
        double rr = r * 0.68;
        g.setFill(rim);
        g.fillOval(cx - rr, cy - rr, 2 * rr, 2 * rr);
        g.setFill(bg.interpolate(rim, 0.35));
        double hub = rr * 0.24;
        g.fillOval(cx - hub, cy - hub, 2 * hub, 2 * hub);
        g.setStroke(bg.interpolate(rim, 0.55));
        g.setLineWidth(rr * 0.13);
        for (int i = 0; i < spokes; i++) {
            double s = a + i * 2 * Math.PI / spokes - Math.PI / 2;
            g.strokeLine(cx + Math.cos(s) * hub, cy + Math.sin(s) * hub, cx + Math.cos(s) * rr * 0.9, cy + Math.sin(s) * rr * 0.9);
        }
        // valve as rotation reference
        double va = a - Math.PI / 2 + 0.4;
        g.setFill(text);
        g.fillOval(cx + Math.cos(va) * rr * 0.95 - 4, cy + Math.sin(va) * rr * 0.95 - 4, 8, 8);
        // correction position (laser line at 12 o'clock)
        boolean inPos = core.inPosition();
        g.setStroke(inPos ? ok : bad);
        g.setLineWidth(3);
        g.setLineDashes(6, 5);
        g.strokeLine(cx, cy - r - 14, cx, cy - rr + 6);
        g.setLineDashes((double[]) null);
        // weights
        for (Weight wt : core.weights) {
            double bodyAngle = wt.placed ? wt.placedAt : wt.angle;
            double s = Math.toRadians(bodyAngle) + a - Math.PI / 2;
            double rad = rr * (wt.plane == 0 ? 0.80 : wt.plane == 1 ? 0.94 : 0.87);
            double x = cx + Math.cos(s) * rad, y = cy + Math.sin(s) * rad;
            boolean next = wt == core.nextWeight();
            g.setFill(wt.placed ? accent : next ? (core.tick.get() / 15 % 2 == 0 ? accent : Color.TRANSPARENT) : accent.deriveColor(0, 1, 1, 0.4));
            g.fillRoundRect(x - 11, y - 7, 22, 14, 5, 5);
            g.setStroke(text);
            g.setLineWidth(1.5);
            g.strokeRoundRect(x - 11, y - 7, 22, 14, 5, 5);
        }
        // positioning arrows
        Weight n = core.nextWeight();
        g.setTextAlign(TextAlignment.CENTER);
        g.setTextBaseline(VPos.CENTER);
        if (n != null && core.phase.get() == Phase.WEIGHTS) {
            double e = core.positionError();
            g.setFont(Font.font("System", FontWeight.BOLD, 44));
            if (Math.abs(e) <= BalancerCore.POS_TOL) {
                g.setFill(ok);
                g.fillText("▼", cx, cy - r - 30);
            } else {
                g.setFill(bad);
                g.fillText(e > 0 ? "◀" : "▶", cx + (e > 0 ? -r - 6 : r + 6), cy - r * 0.6);
                g.setFont(Font.font("System", FontWeight.BOLD, 14));
                g.fillText(BalancerCore.f0(Math.abs(e)) + "°", cx + (e > 0 ? -r - 6 : r + 6), cy - r * 0.6 + 32);
            }
        }
        if (core.phase.get() == Phase.SPINNING) {
            g.setFill(text);
            g.setFont(Font.font("System", FontWeight.BOLD, 22));
            g.fillText(BalancerCore.f0(core.rpm.get()) + " rpm", cx, cy);
        }
    }

    private void profile(GraphicsContext g, double x, double y, double w, double h) {
        g.setFill(text);
        g.setFont(Font.font("System", FontWeight.BOLD, 12));
        g.setTextAlign(TextAlignment.CENTER);
        g.setTextBaseline(VPos.TOP);
        g.fillText("Rim profile", x + w / 2, y);
        double top = y + 26, bot = y + h - 30;
        double l = x + w * 0.18, rgt = x + w * 0.82;
        // tyre + rim cross-section
        g.setFill(tyre);
        g.fillRoundRect(l - 14, top, rgt - l + 28, (bot - top) * 0.22, 18, 18);
        g.setFill(rim);
        g.fillRect(l, top + (bot - top) * 0.22, rgt - l, 10);
        g.fillRect(l - 6, top + (bot - top) * 0.18, 8, (bot - top) * 0.1);
        g.fillRect(rgt - 2, top + (bot - top) * 0.18, 8, (bot - top) * 0.1);
        g.setStroke(text);
        g.setLineWidth(1);
        g.setLineDashes(4, 4);
        double pin = core.weightType.get() == WeightType.CLIP ? l - 2 : l + (rgt - l) * 0.2;
        double pout = core.weightType.get() == WeightType.ALU2 ? l + (rgt - l) * 0.75 : rgt + 2;
        g.strokeLine(pin, top, pin, bot);
        g.strokeLine(pout, top, pout, bot);
        g.setLineDashes((double[]) null);
        g.setFont(Font.font("System", 11));
        g.setTextBaseline(VPos.BOTTOM);
        g.fillText("inner", pin, bot + 14);
        g.fillText("outer", pout, bot + 14);
        // values
        g.setFont(Font.font("System", FontWeight.BOLD, 26));
        g.setTextBaseline(VPos.CENTER);
        double vy = top + (bot - top) * 0.62;
        boolean measured = core.phase.get() == Phase.WEIGHTS || core.phase.get() == Phase.CHECKED || core.phase.get() == Phase.RESULT;
        double lim = core.mode == Mode.DYNAMIC ? BalancerCore.PLANE_LIMIT : BalancerCore.COUPLE_LIMIT;
        g.setFill(!measured ? text : core.inner.get() <= lim ? ok : bad);
        g.fillText(measured ? BalancerCore.f0(core.inner.get()) : "–", pin, vy);
        g.setFill(!measured ? text : core.outer.get() <= lim ? ok : bad);
        g.fillText(measured ? BalancerCore.f0(core.outer.get()) : "–", pout, vy);
        g.setFont(Font.font("System", 11));
        g.setFill(text);
        g.fillText("g", pin, vy + 22);
        g.fillText("g", pout, vy + 22);
        for (Weight wt : core.weights) {
            double px = wt.plane == 0 ? pin : wt.plane == 1 ? pout : (pin + pout) / 2;
            g.setFill(wt.placed ? accent : accent.deriveColor(0, 1, 1, 0.45));
            g.fillRoundRect(px - 12, top + (bot - top) * 0.22 + 12, 24, 12, 4, 4);
        }
    }
}
