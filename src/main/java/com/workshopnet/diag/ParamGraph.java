package com.workshopnet.diag;

import com.workshopnet.diag.DiagCatalog.Param;
import com.workshopnet.diag.DiagCore.Unit;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.layout.Region;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;

import java.util.List;

/** Recorder-style graph of up to four actual values (each scaled to its own nominal range, 24 s window). */
public class ParamGraph extends Region {

    private final Canvas canvas = new Canvas();
    private final DiagCore core;
    private final Unit unit;
    private final List<Param> params;
    private final Color[] c;

    /** Colors: background, grid, text, series 1..4. */
    public ParamGraph(DiagCore core, Unit unit, List<Param> params, Color... colors) {
        this.core = core;
        this.unit = unit;
        this.params = params;
        this.c = colors.length >= 7 ? colors : new Color[]{Color.web("#10161c"), Color.web("#2a3540"), Color.web("#aeb8c2"),
                Color.web("#00c3ff"), Color.web("#ffb000"), Color.web("#3ddc6a"), Color.web("#ff5a5a")};
        getChildren().add(canvas);
        setMinHeight(140);
    }

    @Override
    protected void layoutChildren() {
        canvas.setWidth(getWidth());
        canvas.setHeight(getHeight());
        draw();
    }

    public void draw() {
        double w = canvas.getWidth(), h = canvas.getHeight();
        if (w < 10 || h < 10) return;
        GraphicsContext g = canvas.getGraphicsContext2D();
        g.setFill(c[0]);
        g.fillRect(0, 0, w, h);
        double l = 10, t = 22, r = w - 10, b = h - 18;
        g.setStroke(c[1]);
        g.setLineWidth(1);
        for (int i = 0; i <= 4; i++) { double y = t + (b - t) * i / 4; g.strokeLine(l, y, r, y); }
        for (int i = 0; i <= 12; i++) { double x = l + (r - l) * i / 12; g.strokeLine(x, t, x, b); }
        g.setFont(Font.font(11));
        g.setFill(c[2]);
        g.fillText("−24 s", l + 2, h - 4);
        g.fillText("now", r - 24, h - 4);
        double lx = l + 4;
        for (int k = 0; k < params.size() && k < 4; k++) {
            Param p = params.get(k);
            double[] a = core.trend(unit, p);
            double lo = p.min(), hi = p.max();
            if (lo == hi) { lo = p.base() - Math.max(1, p.amp() * 4); hi = p.base() + Math.max(1, p.amp() * 4); }
            double pad = (hi - lo) * 0.35;
            lo -= pad;
            hi += pad;
            Color col = c[3 + k];
            g.setStroke(col);
            g.setLineWidth(2);
            g.beginPath();
            for (int i = 0; i < a.length; i++) {
                double x = l + (r - l) * i / (a.length - 1);
                double y = b - (b - t) * Math.max(0, Math.min(1, (a[i] - lo) / (hi - lo)));
                if (i == 0) g.moveTo(x, y); else g.lineTo(x, y);
            }
            g.stroke();
            g.setFill(col);
            String txt = p.name() + " " + DiagCore.fmt(p, a[a.length - 1]) + " " + p.unit();
            g.fillText(txt, lx, 14);
            lx += txt.length() * 6.4 + 18;
        }
        if (params.isEmpty()) { g.setFill(c[2]); g.fillText("Tick up to four values to record them", l + 6, 14); }
    }
}
