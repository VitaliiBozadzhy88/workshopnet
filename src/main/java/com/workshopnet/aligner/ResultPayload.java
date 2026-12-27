package com.workshopnet.aligner;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * Measurement payload sent with StoreResult so the DMS can print the unified report:
 * &lt;MEASUREMENTS TECHNICIAN STATION MODEL VEHICLE STARTED FINISHED&gt; with one &lt;M&gt; per value
 * (group, name, before, after, min, max, unit, ok).
 */
public final class ResultPayload {

    private static final String[] WHEELS = {"Front left", "Front right", "Rear left", "Rear right"};
    private static final String[] ANGLES = {"Camber", "Caster", "Toe"};
    /** Limit for cross camber, cross caster and setback (left/right difference). */
    private static final double CROSS_LIMIT = 0.5;
    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private ResultPayload() { }

    public static String build(AlignmentSession s, AlignerPrefs prefs, String stationModel) {
        StringBuilder x = new StringBuilder();
        x.append("<MEASUREMENTS TECHNICIAN=\"").append(esc(prefs.technician)).append("\" STATION=\"").append(esc(prefs.dLoc))
                .append("\" MODEL=\"").append(esc(stationModel)).append("\" WORKSHOP=\"").append(esc(prefs.shopName))
                .append("\" SPEC=\"").append(esc(s.spec() != null ? s.spec().displayName() : ""))
                .append("\" STARTED=\"").append(s.startedAt() != null ? s.startedAt().format(TS) : "")
                .append("\" FINISHED=\"").append(LocalDateTime.now().format(TS)).append("\">");
        for (int w = 0; w < 4; w++) {
            WheelSensor ws = s.sensors[w];
            for (int a = 0; a < 3; a++) {
                if (!ws.hasAngle(a)) continue;
                double before = s.hasBefore() ? s.before(w, a) : ws.get(a);
                double after = s.hasAfter() ? s.after(w, a) : ws.get(a);
                boolean ok = after >= ws.getMin(a) - 1e-9 && after <= ws.getMax(a) + 1e-9;
                m(x, WHEELS[w], ANGLES[a], before, after, ws.getMin(a), ws.getMax(a), "°", ok);
            }
        }
        boolean hb = s.hasBefore();
        for (boolean front : new boolean[]{true, false}) {
            double[] spec = s.spec() != null ? s.spec().totalToe(front) : new double[]{0, 0, 0};
            int l = front ? 0 : 2, r = front ? 1 : 3;
            double toeBefore = hb ? s.before(l, 2) + s.before(r, 2) : s.totalToe(front);
            double camberBefore = hb ? s.before(l, 0) - s.before(r, 0) : s.crossCamber(front);
            String ax = front ? "Front" : "Rear";
            m(x, "Axle", ax + " total toe", toeBefore, s.totalToe(front), spec[0], spec[2], "°", s.totalToeInSpec(front));
            m(x, "Axle", ax + " cross camber", camberBefore, s.crossCamber(front), -CROSS_LIMIT, CROSS_LIMIT, "°",
                    Math.abs(s.crossCamber(front)) <= CROSS_LIMIT + 1e-9);
            m(x, "Axle", ax + " setback", s.setback(front), s.setback(front), -CROSS_LIMIT, CROSS_LIMIT, "°", Math.abs(s.setback(front)) <= CROSS_LIMIT + 1e-9);
        }
        double casterBefore = hb ? s.before(0, 1) - s.before(1, 1) : s.crossCaster();
        m(x, "Axle", "Cross caster", casterBefore, s.crossCaster(), -CROSS_LIMIT, CROSS_LIMIT, "°", Math.abs(s.crossCaster()) <= CROSS_LIMIT + 1e-9);
        m(x, "Axle", "Thrust angle", hb ? s.beforeThrust() : s.thrustAngle(), s.thrustAngle(),
                -AlignmentSession.THRUST_LIMIT, AlignmentSession.THRUST_LIMIT, "°", s.thrustInSpec());
        // dimensions are not changed by the alignment: as found = final; tolerance = the opposite side ±5 mm
        double wl = s.wheelbase(true), wr = s.wheelbase(false);
        m(x, "Dimensions", "Wheelbase left", wl, wl, wr - 5, wr + 5, "mm", Math.abs(wl - wr) <= 5);
        m(x, "Dimensions", "Wheelbase right", wr, wr, wl - 5, wl + 5, "mm", Math.abs(wl - wr) <= 5);
        m(x, "Dimensions", "Wheelbase difference", s.wheelbaseDifference(), s.wheelbaseDifference(), -5, 5, "mm", s.dimensionsOk());
        double tf = s.track(true), tr = s.track(false);
        m(x, "Dimensions", "Track front", tf, tf, tr - 30, tr + 30, "mm", Math.abs(tf - tr) <= 30);
        m(x, "Dimensions", "Track rear", tr, tr, tf - 30, tf + 30, "mm", Math.abs(tf - tr) <= 30);
        x.append("</MEASUREMENTS>");
        return x.toString();
    }

    private static void m(StringBuilder x, String group, String name, double before, double after, double min, double max,
                          String unit, boolean ok) {
        com.workshopnet.protocol.Measurements.add(x, group, name, num(before), num(after), num(min), num(max), unit, ok);
    }

    private static String num(double v) {
        return Double.isNaN(v) ? "" : String.format(Locale.US, Math.abs(v) >= 100 ? "%.0f" : "%.2f", v);
    }

    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
