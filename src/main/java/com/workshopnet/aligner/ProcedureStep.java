package com.workshopnet.aligner;

import java.util.List;

/**
 * ExpressAlign procedure: the order of screens/steps after an alignment has been started.
 * Each adjust step lists the wheel/angle targets {wheelIndex, angle} in adjustment order.
 */
public enum ProcedureStep {
    NO_VEHICLE(null, "Begin\nAlignment", List.of()),
    MEASURING(null, "Measuring...", List.of()),
    BEFORE(null, "Adjust Rear\nCamber & Toe", List.of()),
    ADJUST_REAR("Adjust Rear Camber and Toe", "Adjust Front\nCamber",
            List.of(new int[]{2, 0}, new int[]{2, 2}, new int[]{3, 0}, new int[]{3, 2})),
    ADJUST_FRONT_CAMBER("Adjust Front Camber", "Adjust Front\nToe",
            List.of(new int[]{0, 0}, new int[]{0, 1}, new int[]{1, 0}, new int[]{1, 1})),
    ADJUST_FRONT_TOE("Adjust Front Toe", "Show Vehicle\nMeasurements",
            List.of(new int[]{0, 2}, new int[]{1, 2})),
    SHOW_MEASUREMENTS("Show Vehicle Measurements", "Check With\nExpressAlign®", List.of()),
    CHECK("Check With ExpressAlign®", "Print", List.of()),
    PRINT("Print", "Next\nVehicle", List.of());

    /** Entry in the ExpressAlign® Procedure panel (null = not listed). */
    public final String panelLabel;
    /** Text of the green action button while this step is active (= what F4 does next). */
    public final String greenLabel;
    public final List<int[]> targets;

    ProcedureStep(String panelLabel, String greenLabel, List<int[]> targets) {
        this.panelLabel = panelLabel;
        this.greenLabel = greenLabel;
        this.targets = targets;
    }

    public boolean isAdjust() { return !targets.isEmpty(); }

    public static final ProcedureStep[] PANEL = {ADJUST_REAR, ADJUST_FRONT_CAMBER, ADJUST_FRONT_TOE, SHOW_MEASUREMENTS, CHECK, PRINT};

    /** Step started when the green button / F4 is pressed in this step. */
    public ProcedureStep next() {
        return switch (this) {
            case NO_VEHICLE, MEASURING -> this;
            case BEFORE -> ADJUST_REAR;
            case ADJUST_REAR -> ADJUST_FRONT_CAMBER;
            case ADJUST_FRONT_CAMBER -> ADJUST_FRONT_TOE;
            case ADJUST_FRONT_TOE -> SHOW_MEASUREMENTS;
            case SHOW_MEASUREMENTS -> CHECK;
            case CHECK -> PRINT;
            case PRINT -> NO_VEHICLE;
        };
    }
}
