package com.workshopnet.aligner;

import java.util.Random;

/**
 * Simulates a single wheel sensor (HawkEye-style camera target) with live alignment values.
 * Angles are addressed by index: 0 = camber, 1 = caster, 2 = toe.
 * Supports per-angle locking: once a value enters the spec range during an
 * adjustment step it locks (green check) until it is explicitly unlocked.
 */
public class WheelSensor {

    public enum Position { FRONT_LEFT, FRONT_RIGHT, REAR_LEFT, REAR_RIGHT }

    public static final int CAMBER = 0;
    public static final int CASTER = 1;
    public static final int TOE = 2;

    private static final Random RANDOM = new Random();

    private final Position position;
    private final double[] value = new double[3];
    private final double[] min = new double[3];
    private final double[] pref = new double[3];
    private final double[] max = new double[3];
    private final boolean[] locked = new boolean[3];
    private double sai;

    public WheelSensor(Position position) {
        this.position = position;
        applySpec(VehicleSpec.DEFAULT);
    }

    /** Copies the min/pref/max values for this wheel from a vehicle specification. */
    public void applySpec(VehicleSpec spec) {
        if (isFront()) {
            set(CAMBER, spec.frontCamber());
            set(CASTER, spec.frontCaster());
            set(TOE, spec.frontToe());
        } else {
            set(CAMBER, spec.rearCamber());
            min[CASTER] = 0; pref[CASTER] = 0; max[CASTER] = 0;
            set(TOE, spec.rearToe());
        }
    }

    private void set(int angle, double[] mpm) {
        min[angle] = mpm[0];
        pref[angle] = mpm[1];
        max[angle] = mpm[2];
    }

    /** Generates a realistic "vehicle as it arrived" reading: mostly out of spec, some in spec. */
    public void randomizeOutOfSpec() {
        value[CAMBER] = round(pref[CAMBER] + spread(max[CAMBER] - min[CAMBER], 1.6));
        value[TOE] = round(pref[TOE] + spread(max[TOE] - min[TOE], 1.8));
        value[CASTER] = isFront() ? round(pref[CASTER] + spread(max[CASTER] - min[CASTER], 0.7)) : 0;
        sai = round(12.5 + RANDOM.nextDouble() * 1.5);
        resetLocks();
    }

    private double spread(double range, double factor) {
        return (RANDOM.nextDouble() - 0.5) * range * factor * 2;
    }

    /** Small measurement noise used by the "Check with ExpressAlign" re-measure. */
    public void jitter() {
        for (int a = 0; a < 3; a++) {
            if (a == CASTER && !isFront()) continue;
            if (!locked[a]) continue;
            double v = value[a] + (RANDOM.nextDouble() - 0.5) * 0.02;
            if (v >= min[a] && v <= max[a]) value[a] = round(v);
        }
    }

    // --- Generic angle access ---

    public double get(int angle) { return value[angle]; }
    public double getMin(int angle) { return min[angle]; }
    public double getPref(int angle) { return pref[angle]; }
    public double getMax(int angle) { return max[angle]; }
    public boolean hasAngle(int angle) { return angle != CASTER || isFront(); }

    public boolean isInSpec(int angle) {
        if (!hasAngle(angle)) return true;
        return value[angle] >= min[angle] - 1e-9 && value[angle] <= max[angle] + 1e-9;
    }

    /** Lock zone: in spec and within 30 % of the tolerance band around the preferred value. */
    public boolean isInLockZone(int angle) {
        if (!hasAngle(angle)) return true;
        double zone = Math.max(0.01, (max[angle] - min[angle]) * 0.3);
        return isInSpec(angle) && Math.abs(value[angle] - pref[angle]) <= zone + 1e-9;
    }

    public boolean isLocked(int angle) { return locked[angle] || !hasAngle(angle); }
    public void lock(int angle) { locked[angle] = true; }
    public void unlock(int angle) { locked[angle] = false; }

    /** Adjusts without locking. */
    public void adjust(int angle, double delta) {
        if (!hasAngle(angle) || locked[angle]) return;
        value[angle] = round(value[angle] + delta);
    }

    /** Adjusts and locks when the value reaches the lock zone. Returns true if the angle is now locked. */
    public boolean adjustAndCheck(int angle, double delta) {
        if (isLocked(angle)) return true;
        value[angle] = round(value[angle] + delta);
        if (isInLockZone(angle)) {
            locked[angle] = true;
            return true;
        }
        return false;
    }

    public void setValue(int angle, double v) { value[angle] = round(v); }

    public void resetLocks() {
        locked[0] = locked[1] = locked[2] = false;
    }

    // --- Convenience (kept for compatibility with existing callers) ---

    public double getCamber() { return value[CAMBER]; }
    public double getCaster() { return value[CASTER]; }
    public double getToe() { return value[TOE]; }
    public double getSai() { return sai; }
    public boolean isCamberInSpec() { return isInSpec(CAMBER); }
    public boolean isCasterInSpec() { return isInSpec(CASTER); }
    public boolean isToeInSpec() { return isInSpec(TOE); }
    public boolean isAllInSpec() { return isInSpec(CAMBER) && isInSpec(CASTER) && isInSpec(TOE); }
    public boolean isFullyLocked() { return isLocked(CAMBER) && isLocked(CASTER) && isLocked(TOE); }

    public boolean isFront() { return position == Position.FRONT_LEFT || position == Position.FRONT_RIGHT; }
    public boolean isLeft() { return position == Position.FRONT_LEFT || position == Position.REAR_LEFT; }
    public Position getPosition() { return position; }

    private static double round(double v) { return Math.round(v * 100.0) / 100.0; }

    public String getPositionLabel() {
        return switch (position) {
            case FRONT_LEFT -> "Front Left";
            case FRONT_RIGHT -> "Front Right";
            case REAR_LEFT -> "Rear Left";
            case REAR_RIGHT -> "Rear Right";
        };
    }

    public String getShortLabel() {
        return switch (position) {
            case FRONT_LEFT -> "FL";
            case FRONT_RIGHT -> "FR";
            case REAR_LEFT -> "RL";
            case REAR_RIGHT -> "RR";
        };
    }

    public static String angleName(int angle) {
        return switch (angle) {
            case CAMBER -> "Camber";
            case CASTER -> "Caster";
            default -> "Toe";
        };
    }
}
