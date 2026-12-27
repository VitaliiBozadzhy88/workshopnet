package com.workshopnet.oil;

import com.workshopnet.model.Dossier;

import java.util.List;
import java.util.Locale;

/** Bulk fluids of the workshop and the oil recommendation per vehicle (approval + fill quantity). */
public final class OilCatalog {

    private OilCatalog() {}

    /** A bulk fluid: code, product name, approvals, colour on screens, price per litre (net). */
    public record Fluid(String code, String name, String approvals, String color, double pricePerLitre) {
        public String label() { return name + " (" + approvals + ")"; }
    }

    public static final Fluid LL3 = new Fluid("5W30-LL", "5W-30 LongLife III", "VW 504 00 / 507 00", "#E0A526", 14.90);
    public static final Fluid LL4 = new Fluid("0W20-LL", "0W-20 LongLife IV", "VW 508 00 / 509 00", "#3FA34D", 16.40);
    public static final Fluid C3 = new Fluid("5W30-C3", "5W-30 C3 Premium", "BMW LL-04 · MB 229.52 · dexos2", "#2F80ED", 15.20);
    public static final Fluid SP = new Fluid("0W20-SP", "0W-20 Hybrid", "API SP · ILSAC GF-6A", "#9B51E0", 13.80);
    public static final Fluid C2 = new Fluid("5W20-C2", "5W-20 / 5W-30 C2", "Ford WSS-M2C948-B · RN17", "#00A3A3", 13.50);
    public static final Fluid ATF = new Fluid("ATF-D6", "ATF Dexron VI", "GM Dexron VI · ZF", "#D64545", 18.90);
    public static final Fluid COOL = new Fluid("G13", "Coolant G13", "VW TL 774 J", "#E84393", 6.90);
    public static final Fluid WASTE = new Fluid("WASTE", "Waste oil", "Collected used oil", "#6B5B45", 0);

    public static final List<Fluid> BULK = List.of(LL3, LL4, C3, SP, C2, ATF);

    /** What to fill and how much, with the reason shown to the technician. */
    public record Recommendation(Fluid fluid, double litres, String reason) {}

    public static Recommendation recommend(Dossier d, String modelText) {
        String make = lower(d == null ? null : d.v("make"));
        String fuel = lower(d == null ? null : d.v("fuel"));
        String model = lower(modelText) + " " + lower(d == null ? null : d.v("variant"));
        if (make.isEmpty()) make = model;
        int ccm = ccm(d == null ? null : d.v("displacement"));
        String engine = d == null || d.v("engine_code") == null ? "" : d.v("engine_code");

        if (fuel.contains("electric")) {
            return new Recommendation(ATF, 1.0, "Electric vehicle — reduction gear oil change (1.0 l)");
        }
        Fluid f;
        String why;
        if (has(make, "volkswagen", "vw ", "audi", "skoda", "seat", "cupra")) {
            boolean newer = has(model, "viii", " id.", "etsi", " iv 1.", "leon iv", "octavia iv", "polo vi") && !fuel.contains("diesel");
            f = newer ? LL4 : LL3;
            why = newer ? "VW group petrol engine with 508 00 approval" : "VW group LongLife service (504 00 / 507 00)";
        } else if (has(make, "bmw", "mercedes", "opel", "mini")) {
            f = C3;
            why = "Manufacturer approval BMW LL-04 / MB 229.52 / dexos2";
        } else if (has(make, "toyota", "lexus", "hyundai", "kia", "tesla") || fuel.contains("hybrid")) {
            f = SP;
            why = "Low-viscosity 0W-20 for hybrid / Asian petrol engine";
        } else {
            f = C2;
            why = "Ford / Renault approval (C2)";
        }
        double l = litres(ccm, fuel.contains("diesel"));
        return new Recommendation(f, l, why + (engine.isEmpty() ? "" : " · engine " + engine) + " · " + String.format(Locale.US, "%.1f l with filter", l));
    }

    static double litres(int ccm, boolean diesel) {
        double l;
        if (ccm <= 0) l = 4.5;
        else if (ccm < 1100) l = 3.6;
        else if (ccm < 1300) l = 3.9;
        else if (ccm < 1550) l = 4.3;
        else if (ccm < 1900) l = 4.7;
        else if (ccm < 2200) l = diesel ? 5.2 : 5.7;
        else if (ccm < 2600) l = 5.8;
        else l = 6.5;
        return l;
    }

    private static int ccm(String s) {
        if (s == null) return 0;
        String digits = s.replaceAll("[^0-9]", "");
        if (digits.isEmpty()) return 0;
        try {
            int v = Integer.parseInt(digits.length() > 5 ? digits.substring(0, 4) : digits);
            return v > 9000 ? 0 : v;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static boolean has(String s, String... parts) {
        for (String p : parts) if (s.contains(p)) return true;
        return false;
    }

    private static String lower(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT);
    }
}
