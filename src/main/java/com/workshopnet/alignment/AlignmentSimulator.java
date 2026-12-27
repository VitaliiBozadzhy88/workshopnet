package com.workshopnet.alignment;

import com.workshopnet.alignment.AlignmentData.AlignmentResult;
import com.workshopnet.alignment.AlignmentData.AxleMeasurement;

import java.util.Random;

/**
 * Simulates wheel alignment measurement process.
 * Generates realistic before/after values for demonstration and testing.
 */
public class AlignmentSimulator {

    private final Random rng = new Random();

    /**
     * Simulate a complete alignment measurement with realistic values.
     */
    public AlignmentData simulateMeasurement(String vin, String plate, String model, String owner) {
        AlignmentData data = new AlignmentData();
        data.setVin(vin);
        data.setLicensePlate(plate);
        data.setVehicleModel(model);
        data.setOwnerName(owner);
        data.setEquipmentModel("Hofmann geoliner 650");
        data.setEquipmentId("ALIGN01");
        data.setTechnicianName("Technician");

        // Generate "before" values (some out of spec to show adjustment)
        data.setBeforeFront(generateBeforeFront());
        data.setBeforeRear(generateBeforeRear());
        data.setThrustAngleBefore(randomAngle(-0.3, 0.3));

        // Generate "after" values (all within spec)
        data.setAfterFront(generateAfterFront(data.getSpec()));
        data.setAfterRear(generateAfterRear(data.getSpec()));
        data.setThrustAngleAfter(randomAngle(-0.05, 0.05));

        // Calculate cross values
        data.getBeforeFront().calculateCrossValues();
        data.getBeforeRear().calculateCrossValues();
        data.getAfterFront().calculateCrossValues();
        data.getAfterRear().calculateCrossValues();

        data.setResult(AlignmentResult.ADJUSTED);
        return data;
    }

    private AxleMeasurement generateBeforeFront() {
        AxleMeasurement m = new AxleMeasurement();
        // Slightly out of spec values
        m.setLeftCamber(randomAngle(-1.5, 0.8));
        m.setRightCamber(randomAngle(-1.2, 0.6));
        m.setLeftCaster(randomAngle(2.0, 5.5));
        m.setRightCaster(randomAngle(2.0, 5.5));
        m.setLeftToe(randomAngle(-0.15, 0.25));
        m.setRightToe(randomAngle(-0.15, 0.25));
        m.setLeftSAI(randomAngle(12.0, 14.5));
        m.setRightSAI(randomAngle(12.0, 14.5));
        m.setSetback(randomAngle(-0.3, 0.3));
        return m;
    }

    private AxleMeasurement generateBeforeRear() {
        AxleMeasurement m = new AxleMeasurement();
        m.setLeftCamber(randomAngle(-2.2, -0.5));
        m.setRightCamber(randomAngle(-2.0, -0.3));
        m.setLeftToe(randomAngle(-0.05, 0.3));
        m.setRightToe(randomAngle(-0.05, 0.3));
        m.setSetback(randomAngle(-0.2, 0.2));
        return m;
    }

    private AxleMeasurement generateAfterFront(AlignmentData.AlignmentSpec spec) {
        AxleMeasurement m = new AxleMeasurement();
        m.setLeftCamber(nearPreferred(spec.getFrontCamberPreferred(), 0.15));
        m.setRightCamber(nearPreferred(spec.getFrontCamberPreferred(), 0.15));
        m.setLeftCaster(nearPreferred(spec.getFrontCasterPreferred(), 0.2));
        m.setRightCaster(nearPreferred(spec.getFrontCasterPreferred(), 0.2));
        m.setLeftToe(nearPreferred(spec.getFrontToePreferred(), 0.02));
        m.setRightToe(nearPreferred(spec.getFrontToePreferred(), 0.02));
        m.setLeftSAI(randomAngle(12.5, 13.5));
        m.setRightSAI(randomAngle(12.5, 13.5));
        m.setSetback(randomAngle(-0.1, 0.1));
        return m;
    }

    private AxleMeasurement generateAfterRear(AlignmentData.AlignmentSpec spec) {
        AxleMeasurement m = new AxleMeasurement();
        m.setLeftCamber(nearPreferred(spec.getRearCamberPreferred(), 0.15));
        m.setRightCamber(nearPreferred(spec.getRearCamberPreferred(), 0.15));
        m.setLeftToe(nearPreferred(spec.getRearToePreferred(), 0.02));
        m.setRightToe(nearPreferred(spec.getRearToePreferred(), 0.02));
        m.setSetback(randomAngle(-0.05, 0.05));
        return m;
    }

    private double randomAngle(double min, double max) {
        return Math.round((min + rng.nextDouble() * (max - min)) * 100.0) / 100.0;
    }

    private double nearPreferred(double preferred, double spread) {
        return Math.round((preferred + (rng.nextDouble() - 0.5) * 2 * spread) * 100.0) / 100.0;
    }
}
