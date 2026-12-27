package com.workshopnet.ui;

import java.util.Map;

/** One colour per device / work type (DId family, e.g. AWNTXWA → wheel aligner), used in icons and charts. */
public final class DeviceColors {

    private static final Map<String, String> COLORS = Map.ofEntries(
            Map.entry("WA", "#4FC3F7"), Map.entry("TO", "#3D7EDB"), Map.entry("SS", "#26A69A"), Map.entry("SP", "#66BB6A"),
            Map.entry("BR", "#EF5350"), Map.entry("BF", "#EC407A"), Map.entry("EM", "#FF8A65"), Map.entry("FM", "#FFCA28"),
            Map.entry("OM", "#D4A15A"), Map.entry("TF", "#AB47BC"), Map.entry("TI", "#7E57C2"), Map.entry("WB", "#26C6DA"),
            Map.entry("ML", "#A1887F"), Map.entry("TP", "#9CCC65"), Map.entry("EL", "#FFEE58"), Map.entry("DG", "#5C6BC0"),
            Map.entry("CM", "#78909C"), Map.entry("PD", "#BCAAA4"), Map.entry("PT", "#F4511E"), Map.entry("MT", "#C0CA33"),
            Map.entry("NL", "#90A4AE"), Map.entry("CT", "#BA68C8"), Map.entry("HL", "#FFB74D"), Map.entry("VI", "#4DB6AC"),
            Map.entry("AC", "#81D4FA"));

    private DeviceColors() { }

    public static String code(String dId) {
        return dId != null && dId.length() >= 7 ? dId.substring(5, 7).toUpperCase() : "";
    }

    public static String of(String dId) {
        if (dId != null && dId.equalsIgnoreCase("AWNTXML001")) return "#4DD0E1";
        return COLORS.getOrDefault(code(dId), "#88C0D0");
    }

    /** Colour with alpha as an rgba() string for CSS backgrounds. */
    public static String rgba(String dId, double alpha) {
        String h = of(dId).substring(1);
        int r = Integer.parseInt(h.substring(0, 2), 16), g = Integer.parseInt(h.substring(2, 4), 16), b = Integer.parseInt(h.substring(4, 6), 16);
        return "rgba(" + r + "," + g + "," + b + "," + alpha + ")";
    }
}
