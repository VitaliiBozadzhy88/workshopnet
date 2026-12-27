package com.workshopnet.alignment;

import java.time.LocalDateTime;

/**
 * Complete wheel alignment measurement data.
 * Contains before/after measurements for all 4 wheels.
 * Based on industry-standard alignment parameters:
 * Camber, Caster, Toe (individual + total), SAI, Thrust Angle, Setback.
 */
public class AlignmentData {

    private String orderNo;
    private String vin;
    private String licensePlate;
    private String vehicleModel;
    private String ownerName;
    private String technicianName;
    private String equipmentId;
    private String equipmentModel;
    private LocalDateTime measurementTime;

    // Specifications (from vehicle database)
    private AlignmentSpec spec;

    // Before adjustment
    private AxleMeasurement beforeFront;
    private AxleMeasurement beforeRear;

    // After adjustment
    private AxleMeasurement afterFront;
    private AxleMeasurement afterRear;

    // Thrust angle
    private double thrustAngleBefore;
    private double thrustAngleAfter;
    private double thrustAngleSpec;
    private double thrustAngleTolerance;

    // Overall result
    private AlignmentResult result = AlignmentResult.NOT_MEASURED;

    public AlignmentData() {
        this.measurementTime = LocalDateTime.now();
        this.spec = new AlignmentSpec();
        this.beforeFront = new AxleMeasurement();
        this.beforeRear = new AxleMeasurement();
        this.afterFront = new AxleMeasurement();
        this.afterRear = new AxleMeasurement();
    }

    public enum AlignmentResult {
        OK("OK - All values within specification"),
        ADJUSTED("Adjusted - Values corrected to specification"),
        OUT_OF_SPEC("Out of specification - Adjustment needed"),
        NOT_ADJUSTABLE("Not adjustable - Parts worn/damaged"),
        NOT_MEASURED("Not yet measured");

        private final String description;
        AlignmentResult(String description) { this.description = description; }
        public String getDescription() { return description; }
    }

    /**
     * Measurements for one axle (left + right wheel).
     */
    public static class AxleMeasurement {
        // Left wheel
        private double leftCamber;      // degrees (+ = top out, - = top in)
        private double leftCaster;      // degrees (+ = tilted back)
        private double leftToe;         // degrees (+ = toe-in, - = toe-out)
        private double leftSAI;         // Steering Axis Inclination (degrees)
        private double leftIncAngle;    // Included angle (Camber + SAI)

        // Right wheel
        private double rightCamber;
        private double rightCaster;
        private double rightToe;
        private double rightSAI;
        private double rightIncAngle;

        // Cross values
        private double crossCamber;     // Left - Right camber difference
        private double crossCaster;     // Left - Right caster difference
        private double totalToe;        // Left toe + Right toe

        // Setback
        private double setback;         // degrees (axle offset)

        public void calculateCrossValues() {
            this.crossCamber = leftCamber - rightCamber;
            this.crossCaster = leftCaster - rightCaster;
            this.totalToe = leftToe + rightToe;
            this.leftIncAngle = Math.abs(leftCamber) + Math.abs(leftSAI);
            this.rightIncAngle = Math.abs(rightCamber) + Math.abs(rightSAI);
        }

        // --- Getters/Setters ---
        public double getLeftCamber() { return leftCamber; }
        public void setLeftCamber(double v) { this.leftCamber = v; }
        public double getLeftCaster() { return leftCaster; }
        public void setLeftCaster(double v) { this.leftCaster = v; }
        public double getLeftToe() { return leftToe; }
        public void setLeftToe(double v) { this.leftToe = v; }
        public double getLeftSAI() { return leftSAI; }
        public void setLeftSAI(double v) { this.leftSAI = v; }
        public double getLeftIncAngle() { return leftIncAngle; }

        public double getRightCamber() { return rightCamber; }
        public void setRightCamber(double v) { this.rightCamber = v; }
        public double getRightCaster() { return rightCaster; }
        public void setRightCaster(double v) { this.rightCaster = v; }
        public double getRightToe() { return rightToe; }
        public void setRightToe(double v) { this.rightToe = v; }
        public double getRightSAI() { return rightSAI; }
        public void setRightSAI(double v) { this.rightSAI = v; }
        public double getRightIncAngle() { return rightIncAngle; }

        public double getCrossCamber() { return crossCamber; }
        public double getCrossCaster() { return crossCaster; }
        public double getTotalToe() { return totalToe; }
        public double getSetback() { return setback; }
        public void setSetback(double v) { this.setback = v; }
    }

    /**
     * Vehicle manufacturer specifications for alignment angles.
     */
    public static class AlignmentSpec {
        // Front axle specs
        private double frontCamberMin = -0.75, frontCamberPreferred = -0.25, frontCamberMax = 0.25;
        private double frontCasterMin = 2.5, frontCasterPreferred = 3.5, frontCasterMax = 4.5;
        private double frontToeMin = 0.00, frontToePreferred = 0.08, frontToeMax = 0.16;
        private double frontTotalToeMin = 0.00, frontTotalToePreferred = 0.16, frontTotalToeMax = 0.32;
        private double frontCrossCamberMax = 0.75;
        private double frontCrossCasterMax = 0.75;

        // Rear axle specs
        private double rearCamberMin = -1.75, rearCamberPreferred = -1.25, rearCamberMax = -0.75;
        private double rearToeMin = 0.05, rearToePreferred = 0.12, rearToeMax = 0.20;
        private double rearTotalToeMin = 0.10, rearTotalToePreferred = 0.24, rearTotalToeMax = 0.40;

        // Thrust angle
        private double thrustAngleMax = 0.20;

        // Getters/setters for all spec values
        public double getFrontCamberMin() { return frontCamberMin; }
        public void setFrontCamberMin(double v) { frontCamberMin = v; }
        public double getFrontCamberPreferred() { return frontCamberPreferred; }
        public void setFrontCamberPreferred(double v) { frontCamberPreferred = v; }
        public double getFrontCamberMax() { return frontCamberMax; }
        public void setFrontCamberMax(double v) { frontCamberMax = v; }

        public double getFrontCasterMin() { return frontCasterMin; }
        public void setFrontCasterMin(double v) { frontCasterMin = v; }
        public double getFrontCasterPreferred() { return frontCasterPreferred; }
        public void setFrontCasterPreferred(double v) { frontCasterPreferred = v; }
        public double getFrontCasterMax() { return frontCasterMax; }
        public void setFrontCasterMax(double v) { frontCasterMax = v; }

        public double getFrontToeMin() { return frontToeMin; }
        public double getFrontToePreferred() { return frontToePreferred; }
        public double getFrontToeMax() { return frontToeMax; }
        public double getFrontTotalToeMin() { return frontTotalToeMin; }
        public double getFrontTotalToePreferred() { return frontTotalToePreferred; }
        public double getFrontTotalToeMax() { return frontTotalToeMax; }
        public double getFrontCrossCamberMax() { return frontCrossCamberMax; }
        public double getFrontCrossCasterMax() { return frontCrossCasterMax; }

        public double getRearCamberMin() { return rearCamberMin; }
        public double getRearCamberPreferred() { return rearCamberPreferred; }
        public double getRearCamberMax() { return rearCamberMax; }
        public double getRearToeMin() { return rearToeMin; }
        public double getRearToePreferred() { return rearToePreferred; }
        public double getRearToeMax() { return rearToeMax; }
        public double getRearTotalToeMin() { return rearTotalToeMin; }
        public double getRearTotalToePreferred() { return rearTotalToePreferred; }
        public double getRearTotalToeMax() { return rearTotalToeMax; }
        public double getThrustAngleMax() { return thrustAngleMax; }

        /**
         * Check if a value is within spec.
         */
        public static boolean isInSpec(double value, double min, double max) {
            return value >= min && value <= max;
        }
    }

    // --- Main getters/setters ---
    public String getOrderNo() { return orderNo; }
    public void setOrderNo(String v) { orderNo = v; }
    public String getVin() { return vin; }
    public void setVin(String v) { vin = v; }
    public String getLicensePlate() { return licensePlate; }
    public void setLicensePlate(String v) { licensePlate = v; }
    public String getVehicleModel() { return vehicleModel; }
    public void setVehicleModel(String v) { vehicleModel = v; }
    public String getOwnerName() { return ownerName; }
    public void setOwnerName(String v) { ownerName = v; }
    public String getTechnicianName() { return technicianName; }
    public void setTechnicianName(String v) { technicianName = v; }
    public String getEquipmentId() { return equipmentId; }
    public void setEquipmentId(String v) { equipmentId = v; }
    public String getEquipmentModel() { return equipmentModel; }
    public void setEquipmentModel(String v) { equipmentModel = v; }
    public LocalDateTime getMeasurementTime() { return measurementTime; }
    public void setMeasurementTime(LocalDateTime v) { measurementTime = v; }

    public AlignmentSpec getSpec() { return spec; }
    public void setSpec(AlignmentSpec v) { spec = v; }
    public AxleMeasurement getBeforeFront() { return beforeFront; }
    public void setBeforeFront(AxleMeasurement v) { beforeFront = v; }
    public AxleMeasurement getBeforeRear() { return beforeRear; }
    public void setBeforeRear(AxleMeasurement v) { beforeRear = v; }
    public AxleMeasurement getAfterFront() { return afterFront; }
    public void setAfterFront(AxleMeasurement v) { afterFront = v; }
    public AxleMeasurement getAfterRear() { return afterRear; }
    public void setAfterRear(AxleMeasurement v) { afterRear = v; }

    public double getThrustAngleBefore() { return thrustAngleBefore; }
    public void setThrustAngleBefore(double v) { thrustAngleBefore = v; }
    public double getThrustAngleAfter() { return thrustAngleAfter; }
    public void setThrustAngleAfter(double v) { thrustAngleAfter = v; }

    public AlignmentResult getResult() { return result; }
    public void setResult(AlignmentResult v) { result = v; }
}
