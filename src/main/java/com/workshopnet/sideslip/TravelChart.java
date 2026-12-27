package com.workshopnet.sideslip;

import com.workshopnet.sideslip.SideSlipCore.Point;
import javafx.geometry.VPos;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.layout.Pane;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;
import javafx.scene.text.TextAlignment;

import java.util.List;

/** Lateral plate travel [mm] over the rolled distance [m]; the test plate area and the ±7 m/km travel band are shaded. */
public class TravelChart extends Pane {

    private final Canvas c = new Canvas();
    private final Color bg, grid, text, front, rear;
    private final double plateLength;
    private final String frontName, rearName;
    private List<Point> f = List.of(), r = List.of();

    public TravelChart(double plateLength, Color bg, Color grid, Color text, Color front, String frontName, Color rear, String rearName) {
        this.plateLength = plateLength;
        this.frontName = frontName;
        this.rearName = rearName;
        this.bg = bg;
        this.grid = grid;
        this.text = text;
        this.front = front;
        this.rear = rear;
        getChildren().add(c);
        setMinHeight(160);
    }

    public void show(List<Point> front, List<Point> rear) {
        f = front == null ? List.of() : front;
        r = rear == null ? List.of() : rear;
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
        if (w < 80 || h < 60) return;
        GraphicsContext g = c.getGraphicsContext2D();
        g.setFill(bg);
        g.fillRect(0, 0, w, h);
        double x0 = 48, x1 = w - 12, y0 = 22, y1 = h - 24, dist = plateLength + 1.0, mmMax = 12;
        double px0 = x0 + 0.5 / dist * (x1 - x0), px1 = x0 + (0.5 + plateLength) / dist * (x1 - x0);
        g.setFill(Color.color(grid.getRed(), grid.getGreen(), grid.getBlue(), 0.35));
        g.fillRect(px0, y0, px1 - px0, y1 - y0);
        double band = SideSlipCore.LIMIT * plateLength;
        g.setFill(Color.web("#2fbf71", 0.12));
        g.fillRect(x0, y(band, mmMax, y0, y1), x1 - x0, y(-band, mmMax, y0, y1) - y(band, mmMax, y0, y1));
        g.setStroke(grid);
        g.setLineWidth(1);
        g.setFill(text);
        g.setFont(Font.font("System", 11));
        g.setTextAlign(TextAlignment.RIGHT);
        g.setTextBaseline(VPos.CENTER);
        for (int v = -12; v <= 12; v += 4) {
            double yy = y(v, mmMax, y0, y1);
            g.strokeLine(x0, yy, x1, yy);
            g.fillText((v > 0 ? "+" : "") + v + " mm", x0 - 4, yy);
        }
        g.setTextAlign(TextAlignment.CENTER);
        g.setTextBaseline(VPos.TOP);
        g.fillText("test plate " + SideSlipCore.f2(plateLength) + " m", (px0 + px1) / 2, y1 + 6);
        g.setTextAlign(TextAlignment.LEFT);
        g.setTextBaseline(VPos.TOP);
        g.fillText("Lateral plate travel — front axle (" + frontName + ") / rear axle (" + rearName + ")", x0, 4);
        line(g, f, front, x0, x1, y0, y1, dist, mmMax);
        line(g, r, rear, x0, x1, y0, y1, dist, mmMax);
    }

    private void line(GraphicsContext g, List<Point> p, Color col, double x0, double x1, double y0, double y1, double dist, double mmMax) {
        if (p.size() < 2) return;
        g.setStroke(col);
        g.setLineWidth(2.4);
        g.beginPath();
        for (int i = 0; i < p.size(); i++) {
            double xx = x0 + Math.min(1, p.get(i).pos() / dist) * (x1 - x0), yy = y(Math.max(-mmMax, Math.min(mmMax, p.get(i).mm())), mmMax, y0, y1);
            if (i == 0) g.moveTo(xx, yy); else g.lineTo(xx, yy);
        }
        g.stroke();
    }

    private static double y(double v, double max, double y0, double y1) { return y0 + (max - v) / (2 * max) * (y1 - y0); }
}
