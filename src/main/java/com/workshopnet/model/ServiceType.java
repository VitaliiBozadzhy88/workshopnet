package com.workshopnet.model;

/**
 * All Workshop-Net checking/testing service types.
 * DId codes follow the AWNTX prefix convention.
 */
public enum ServiceType {
    // Emission checks
    EMISSION_GKAT("AWNTXEM030", "Emission - GKAT (Catalytic Converter)", 10),
    EMISSION_GENERIC("AWNTXEM000", "Emission - Generic", 10),
    EMISSION_UKAT("AWNTXEM020", "Emission - UKAT (Unregulated Cat)", 10),
    EMISSION_DIESEL("AWNTXEM050", "Emission - Diesel", 10),
    EMISSION_OTTO_OBD("AWNTXEM040", "Emission - Otto OBD", 10),
    EMISSION_DIESEL_OBD("AWNTXEM070", "Emission - Diesel OBD", 10),
    EMISSION_DIESEL_PARTICLE("AWNTXEM100", "Emission - Diesel Particle", 10),
    OBFCM("AWNTXFM000", "OBFCM (On-Board Fuel Consumption)", 270),

    // Brake
    BRAKE("AWNTXBR000", "Brake Test", 20),
    BRAKE_FLUID("AWNTXBF000", "Brake Fluid Check", 120),

    // Suspension & Steering
    SIDE_SLIP("AWNTXSS000", "Toe / Side Slip Test", 30),
    SUSPENSION("AWNTXSP000", "Suspension Test", 40),
    WHEEL_ALIGNMENT("AWNTXWA000", "Wheel Alignment", 60),
    TOE_IN_OUT("AWNTXTO000", "Toe In/Out", 260),

    // Oil & Fluids
    OIL_CHANGE("AWNTXOM000", "Oil Change / Management", 50),
    ATF("AWNTXTF000", "ATF (Automatic Transmission Fluid)", 110),

    // Tyre & Wheel
    TYRE_CHECK("AWNTXTI000", "Tyre Inspection", 70),
    WHEEL_BALANCE("AWNTXWB000", "Wheel Balancing", 80),
    TYRE_CHANGE("AWNTXML000", "Tyre Change", 90),
    TYRE_PRESSURE("AWNTXTP000", "Tyre Pressure Check", 200),

    // Electrical & Diagnosis
    ELECTRICAL("AWNTXEL000", "Electrical Measurement", 130),
    DIAGNOSIS("AWNTXDG000", "Diagnosis", 140),

    // Measurement
    CAR_MEASURING("AWNTXCM000", "Car Measuring", 150),
    PLAY_DETECTION("AWNTXPD000", "Play Detection", 160),
    POWER_TEST("AWNTXPT000", "Power Test (Dyno)", 180),
    MOTOR_TEST("AWNTXMT000", "Motor Test", 190),

    // Inspection
    NOISE_LEVEL("AWNTXNL000", "Noise Level Test", 220),
    COATING_THICKNESS("AWNTXCT000", "Coating Thickness", 230),
    HEADLIGHT("AWNTXHL000", "Headlight Test", 240),
    VISUAL_INSPECTION("AWNTXVI000", "Visual Inspection", 250),

    // Other
    AC_SERVICE("AWNTXAC000", "AC Service", 170),
    VEHICLE_WASH("AWNTXML001", "Vehicle Washing", 100);

    private final String dId;
    private final String label;
    private final int defaultPosition;

    ServiceType(String dId, String label, int defaultPosition) {
        this.dId = dId;
        this.label = label;
        this.defaultPosition = defaultPosition;
    }

    public String getDId() { return dId; }
    public String getLabel() { return label; }
    public int getDefaultPosition() { return defaultPosition; }

    public static ServiceType fromDId(String dId) {
        if (dId == null) return null;
        for (ServiceType t : values()) {
            if (t.dId.equalsIgnoreCase(dId)) return t;
        }
        return null;
    }

    @Override
    public String toString() { return label; }
}
