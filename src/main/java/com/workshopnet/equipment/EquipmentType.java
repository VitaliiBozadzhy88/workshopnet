package com.workshopnet.equipment;

/**
 * All Workshop-Net compatible equipment types with known manufacturers/models.
 * Source: workshop-net.net official equipment registry.
 */
public enum EquipmentType {

    // Wheel Alignment
    WHEEL_ALIGNMENT("AWNTXWA000", "Wheel Alignment", new String[]{
            "Beissbarth Q.Lign 360", "Beissbarth Easy 3D", "Beissbarth ML Tech+",
            "Bosch FWA 4430", "Bosch FWA 4630",
            "Butler Speedliner 3D HP",
            "Cemb ARGOS",
            "Corghi EXACT 6800", "Corghi EXACT 60 Plus",
            "Hofmann geoliner 550 Prism", "Hofmann geoliner 650", "Hofmann geoliner 680-MB Gen II",
            "Hofmann geoliner 790",
            "Hunter WinAlign 611", "Hunter WinAlign 811", "Hunter WinAlign 211",
            "John Bean Visualiner 3D", "John Bean Prism Elite",
            "Ravaglioli TD 3000 HP",
            "SUN SunAlign 2500", "SUN SunAlign 3500",
            "Generic Workshop-Net Aligner"
    }),

    // Brake Testers
    BRAKE_TESTER("AWNTXBR000", "Brake Tester", new String[]{
            "Bosch BD 5XX", "Bosch BD 7XX", "Bosch BSA 4XX",
            "Beissbarth mb 8000", "Beissbarth mb 8200",
            "MAHA IW2", "MAHA MBT 4250",
            "Nussbaum BPS",
            "Generic Workshop-Net Brake Tester"
    }),

    // Emission / Exhaust Gas
    EMISSION_TESTER("AWNTXEM000", "Emission / Exhaust Gas Analyzer", new String[]{
            "Bosch BEA 550", "Bosch BEA 750",
            "AVL DiTEST", "AVL DiCOM 4000",
            "MAHA MET 6.3",
            "Capelec CAP 3070",
            "Generic Workshop-Net Emission Tester"
    }),

    // Suspension Tester
    SUSPENSION_TESTER("AWNTXSP000", "Suspension Tester", new String[]{
            "Beissbarth SA", "Bosch SPA",
            "MAHA FWT", "Generic Workshop-Net Suspension Tester"
    }),

    // Side Slip
    SIDE_SLIP_TESTER("AWNTXSS000", "Side Slip / Toe Tester", new String[]{
            "Beissbarth SS", "Bosch SSA",
            "Generic Workshop-Net Side Slip Tester"
    }),

    // Headlight Tester
    HEADLIGHT_TESTER("AWNTXHL000", "Headlight Tester", new String[]{
            "Beissbarth MLD", "Bosch HTD",
            "Hella Gutmann SEG V",
            "Generic Workshop-Net Headlight Tester"
    }),

    // Wheel Balancer
    WHEEL_BALANCER("AWNTXWB000", "Wheel Balancer", new String[]{
            "Hofmann geodyna 7600", "Hofmann geodyna 980",
            "Hunter Road Force Elite",
            "Beissbarth MT 870",
            "Generic Workshop-Net Wheel Balancer"
    }),

    // Tyre Changer
    TYRE_CHANGER("AWNTXML000", "Tyre Changer", new String[]{
            "Hofmann monty 8800", "Beissbarth MS 70",
            "Generic Workshop-Net Tyre Changer"
    }),

    // Diagnostic / OBD
    DIAGNOSTIC("AWNTXDG000", "Diagnostic Unit", new String[]{
            "Bosch KTS 590", "Bosch KTS 350",
            "Hella Gutmann mega macs 77",
            "AVL DiTEST DCI 700",
            "Generic Workshop-Net Diagnostic Unit"
    }),

    // AC Service
    AC_SERVICE("AWNTXAC000", "AC Service Unit", new String[]{
            "Bosch ACS 810", "Beissbarth ACM 3000",
            "Waeco ASC 5500",
            "Generic Workshop-Net AC Service"
    }),

    // Oil Management
    OIL_DISPENSER("AWNTXOM000", "Oil Dispenser / Management", new String[]{
            "FMT Swiss", "Samoa", "Pressol",
            "Generic Workshop-Net Oil Dispenser"
    }),

    // ATF
    ATF_SERVICE("AWNTXTF000", "ATF Service", new String[]{
            "Generic Workshop-Net ATF Unit"
    }),

    // Power Test / Dyno
    POWER_TEST("AWNTXPT000", "Power Test / Dynamometer", new String[]{
            "MAHA LPS 3000", "Generic Workshop-Net Dyno"
    }),

    // Noise Level
    NOISE_METER("AWNTXNL000", "Noise Level Meter", new String[]{
            "Generic Workshop-Net Noise Meter"
    }),

    // Tyre Pressure
    TYRE_PRESSURE("AWNTXTP000", "Tyre Pressure Monitor", new String[]{
            "Generic Workshop-Net TPMS"
    }),

    // Coating Thickness
    COATING_GAUGE("AWNTXCT000", "Coating Thickness Gauge", new String[]{
            "Generic Workshop-Net Coating Gauge"
    }),

    // Visual Inspection
    VISUAL_INSPECTION("AWNTXVI000", "Visual Inspection System", new String[]{
            "Generic Workshop-Net Visual Inspection"
    });

    private final String dId;
    private final String label;
    private final String[] knownModels;

    EquipmentType(String dId, String label, String[] knownModels) {
        this.dId = dId;
        this.label = label;
        this.knownModels = knownModels;
    }

    public String getDId() { return dId; }
    public String getLabel() { return label; }
    public String[] getKnownModels() { return knownModels; }

    public static EquipmentType fromDId(String dId) {
        for (EquipmentType t : values()) {
            if (t.dId.equalsIgnoreCase(dId)) return t;
        }
        return null;
    }
}
