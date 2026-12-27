package com.workshopnet.aligner;

import java.time.LocalDateTime;

/**
 * State of the vehicle currently on the aligner: order data, specification,
 * the four sensors and the "before" / "after" snapshots.
 */
public class AlignmentSession {

    public static final double THRUST_LIMIT = 0.10;

    public final WheelSensor frontLeft = new WheelSensor(WheelSensor.Position.FRONT_LEFT);
    public final WheelSensor frontRight = new WheelSensor(WheelSensor.Position.FRONT_RIGHT);
    public final WheelSensor rearLeft = new WheelSensor(WheelSensor.Position.REAR_LEFT);
    public final WheelSensor rearRight = new WheelSensor(WheelSensor.Position.REAR_RIGHT);
    public final WheelSensor[] sensors = {frontLeft, frontRight, rearLeft, rearRight};

    private final double[][] before = new double[4][3];
    private final double[][] after = new double[4][3];
    private double beforeThrust;
    private boolean hasBefore;
    private boolean hasAfter;
    private boolean measured;

    private AlignOrder order;
    private VehicleSpec spec = VehicleSpec.DEFAULT;
    private double frontSetback;
    private double rearSetback;
    private double wheelbaseLeft, wheelbaseRight, trackFront, trackRear;
    private LocalDateTime startedAt;

    public void load(AlignOrder order, VehicleSpec spec) {
        this.order = order;
        this.startedAt = LocalDateTime.now();
        hasBefore = false;
        hasAfter = false;
        measured = false;
        applySpec(spec);
        for (WheelSensor s : sensors) s.randomizeOutOfSpec();
        frontSetback = Math.round((Math.random() - 0.5) * 0.4 * 100) / 100.0;
        rearSetback = Math.round((Math.random() - 0.5) * 0.3 * 100) / 100.0;
        double wb = 2550 + Math.round(Math.random() * 300);
        wheelbaseLeft = wb;
        wheelbaseRight = wb + Math.round((Math.random() - 0.5) * 14);
        trackFront = 1540 + Math.round(Math.random() * 80);
        trackRear = trackFront - 10 + Math.round((Math.random() - 0.5) * 20);
    }

    // vehicle dimensions in mm (used for the accident / structure check)
    public double wheelbase(boolean left) { return left ? wheelbaseLeft : wheelbaseRight; }
    public double track(boolean front) { return front ? trackFront : trackRear; }
    public double wheelbaseDifference() { return wheelbaseLeft - wheelbaseRight; }
    public boolean dimensionsOk() { return Math.abs(wheelbaseDifference()) <= 5; }

    public void applySpec(VehicleSpec spec) {
        this.spec = spec;
        for (WheelSensor s : sensors) s.applySpec(spec);
    }

    public void clear() {
        order = null;
        hasBefore = false;
        hasAfter = false;
        measured = false;
        for (WheelSensor s : sensors) s.resetLocks();
    }

    public void captureBefore() {
        for (int w = 0; w < 4; w++)
            for (int a = 0; a < 3; a++) before[w][a] = sensors[w].get(a);
        beforeThrust = thrustAngle();
        hasBefore = true;
        measured = true;
    }

    public void captureAfter() {
        for (WheelSensor s : sensors) s.jitter();
        for (int w = 0; w < 4; w++)
            for (int a = 0; a < 3; a++) after[w][a] = sensors[w].get(a);
        hasAfter = true;
    }

    public boolean isLoaded() { return order != null; }
    public boolean isMeasured() { return measured; }
    public boolean hasBefore() { return hasBefore; }
    public boolean hasAfter() { return hasAfter; }
    public double before(int wheel, int angle) { return before[wheel][angle]; }
    public double after(int wheel, int angle) { return after[wheel][angle]; }
    public double beforeThrust() { return beforeThrust; }

    public AlignOrder order() { return order; }
    public VehicleSpec spec() { return spec; }
    public LocalDateTime startedAt() { return startedAt; }

    // --- Derived measurements ---

    /** Thrust angle = (left rear toe - right rear toe) / 2. */
    public double thrustAngle() { return round((rearLeft.getToe() - rearRight.getToe()) / 2.0); }
    public boolean thrustInSpec() { return Math.abs(thrustAngle()) <= THRUST_LIMIT + 1e-9; }

    public double totalToe(boolean front) {
        return front ? round(frontLeft.getToe() + frontRight.getToe()) : round(rearLeft.getToe() + rearRight.getToe());
    }

    public boolean totalToeInSpec(boolean front) {
        double[] s = spec.totalToe(front);
        double t = totalToe(front);
        return t >= s[0] - 1e-9 && t <= s[2] + 1e-9;
    }

    public double crossCamber(boolean front) {
        return front ? round(frontLeft.getCamber() - frontRight.getCamber()) : round(rearLeft.getCamber() - rearRight.getCamber());
    }

    public double crossCaster() { return round(frontLeft.getCaster() - frontRight.getCaster()); }
    public double setback(boolean front) { return front ? frontSetback : rearSetback; }

    public boolean allInSpec() {
        for (WheelSensor s : sensors) if (!s.isAllInSpec()) return false;
        return thrustInSpec();
    }

    public int outOfSpecCount() {
        int n = 0;
        for (WheelSensor s : sensors)
            for (int a = 0; a < 3; a++) if (s.hasAngle(a) && !s.isInSpec(a)) n++;
        return n;
    }

    private static double round(double v) { return Math.round(v * 100.0) / 100.0; }

    /** Formats an angle like the WinAlign display: camber/caster 1 decimal, toe 2 decimals. */
    public static String fmt(int angle, double v) {
        String s = angle == WheelSensor.TOE ? String.format(java.util.Locale.US, "%.2f", v) : String.format(java.util.Locale.US, "%.1f", v);
        if (s.matches("-0[.,]0+")) s = s.substring(1);
        return s + "°";
    }

    public static String fmt2(double v) {
        String s = String.format(java.util.Locale.US, "%.2f", v);
        if (s.matches("-0[.,]0+")) s = s.substring(1);
        return s + "°";
    }
}
