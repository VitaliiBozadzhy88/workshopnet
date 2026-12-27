package com.workshopnet.aligner;

import java.util.List;
import java.util.Locale;

/**
 * Manufacturer alignment specification for one vehicle model.
 * Every angle is stored as {min, preferred, max} in degrees.
 */
public record VehicleSpec(String make, String model, String years, String drive, String[] keywords,
                          double[] frontCamber, double[] frontCaster, double[] frontToe,
                          double[] rearCamber, double[] rearToe) {

    public static final VehicleSpec DEFAULT = new VehicleSpec("Volkswagen", "Golf", "2020-24 (CD)", "Front Wheel Drive",
            new String[]{"golf", "vw"},
            new double[]{-0.75, -0.25, 0.25}, new double[]{2.50, 3.50, 4.50}, new double[]{0.00, 0.08, 0.16},
            new double[]{-1.75, -1.25, -0.75}, new double[]{0.05, 0.12, 0.20});

    public static final List<VehicleSpec> PRESETS = List.of(
            new VehicleSpec("Jeep", "Compass", "2019-24 (MP)", "All Wheel Drive", new String[]{"jeep", "compass"},
                    new double[]{-0.95, -0.25, 0.45}, new double[]{3.50, 4.50, 5.50}, new double[]{-0.05, 0.05, 0.15},
                    new double[]{-1.20, -0.50, 0.20}, new double[]{0.00, 0.10, 0.20}),
            DEFAULT,
            new VehicleSpec("Opel", "Astra", "2016-21 (K)", "Front Wheel Drive", new String[]{"astra", "opel"},
                    new double[]{-1.25, -0.75, -0.25}, new double[]{3.30, 4.30, 5.30}, new double[]{0.00, 0.06, 0.12},
                    new double[]{-1.85, -1.35, -0.85}, new double[]{0.05, 0.13, 0.21}),
            new VehicleSpec("Renault", "Megane", "2016-22 (IV)", "Front Wheel Drive", new String[]{"megane", "renault"},
                    new double[]{-0.90, -0.40, 0.10}, new double[]{4.00, 5.00, 6.00}, new double[]{-0.05, 0.03, 0.11},
                    new double[]{-1.70, -1.20, -0.70}, new double[]{0.10, 0.17, 0.24}),
            new VehicleSpec("Mercedes-Benz", "A-Klasse", "2018-24 (W177)", "Front Wheel Drive", new String[]{"a klasse", "a-klasse", "a-class", "mb a"},
                    new double[]{-1.10, -0.50, 0.10}, new double[]{7.00, 8.00, 9.00}, new double[]{0.00, 0.10, 0.20},
                    new double[]{-2.00, -1.50, -1.00}, new double[]{0.05, 0.15, 0.25}),
            new VehicleSpec("Mercedes-Benz", "C-Klasse", "2021-24 (W206)", "Rear Wheel Drive", new String[]{"mercedes", "benz"},
                    new double[]{-0.95, -0.45, 0.05}, new double[]{6.50, 7.50, 8.50}, new double[]{0.02, 0.10, 0.18},
                    new double[]{-1.90, -1.40, -0.90}, new double[]{0.10, 0.18, 0.26}),
            new VehicleSpec("BMW", "7 Series", "2015-22 (G11)", "Rear Wheel Drive", new String[]{"bmw"},
                    new double[]{-0.85, -0.35, 0.15}, new double[]{6.80, 7.80, 8.80}, new double[]{0.02, 0.09, 0.16},
                    new double[]{-1.80, -1.30, -0.80}, new double[]{0.08, 0.15, 0.22}),
            new VehicleSpec("Ford", "Galaxy", "2015-23 (CD390)", "Front Wheel Drive", new String[]{"galaxy", "ford"},
                    new double[]{-1.05, -0.55, -0.05}, new double[]{3.10, 4.10, 5.10}, new double[]{-0.02, 0.05, 0.12},
                    new double[]{-1.60, -1.10, -0.60}, new double[]{0.06, 0.14, 0.22})
    );

    /** Title-bar text, e.g. "Jeep Compass : 2019-24 (MP) : All Wheel Drive". */
    public String displayName() {
        return make + " " + model + " : " + years + " : " + drive;
    }

    @Override
    public String toString() {
        return make + " " + model + "  " + years;
    }

    /** Finds the best preset for a free-text model coming from the DMS (e.g. "MB A Klasse"). */
    public static VehicleSpec match(String modelText) {
        if (modelText == null || modelText.isBlank()) return DEFAULT;
        String m = modelText.toLowerCase(Locale.ROOT);
        for (VehicleSpec s : PRESETS) {
            for (String k : s.keywords()) {
                if (m.contains(k)) return s;
            }
        }
        return DEFAULT;
    }

    /** Total toe spec for an axle is the sum of the individual toe specs. */
    public double[] totalToe(boolean front) {
        double[] t = front ? frontToe : rearToe;
        return new double[]{t[0] * 2, t[1] * 2, t[2] * 2};
    }
}
