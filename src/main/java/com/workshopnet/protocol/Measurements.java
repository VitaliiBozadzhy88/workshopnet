package com.workshopnet.protocol;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * One rule set for the measurement rows of every station (&lt;M GROUP NAME BEFORE AFTER MIN MAX UNIT OK/&gt;).
 * Every row carries all seven values:
 * <ul>
 *   <li><b>BEFORE</b> — value as found at the start of the measurement (first reading, before adjustment);
 *       a single-shot measurement repeats the measured value.</li>
 *   <li><b>AFTER</b> — final / recorded value.</li>
 *   <li><b>MIN / MAX</b> — tolerance; a one-sided limit is completed with the measuring range of the
 *       device; a check or state carries the expected value in both.</li>
 *   <li><b>UNIT</b> — physical unit, or the kind of value for checks (check, state, status, DTC, class …).</li>
 * </ul>
 * Stations build their rows through {@link #add}; NETMAN runs {@link #normalize} on every stored result
 * so a row from any device always lands in the report with all columns filled.
 */
public final class Measurements {

    private Measurements() { }

    /** Name pattern → unit, lower bound, upper bound (tolerance or measuring range), expected text. */
    private record Rule(Pattern name, String unit, String min, String max, String expected) {}

    private static final List<Rule> RULES = List.of(
            r("lambda", "λ", "0.97", "1.03", null),
            r("\\bco2\\b", "%vol", "0.0", "18.0", null),
            r("\\bco\\b", "%vol", "0.00", "0.30", null),
            r("hc residue", "ppm", "0", "20", null),
            r("\\bhc\\b", "ppm", "0", "9999", null),
            r("\\bo2\\b", "%vol", "0.00", "22.00", null),
            r("spread k", "m⁻¹", "0.00", "0.50", null),
            r("(opacity|mean) k|acceleration \\d+ k|\\bk\\b", "m⁻¹", "0.00", "9.99", null),
            r("particle|\\bpn\\b", "#/cm³", "0", "250000", null),
            r("oil temperature", "°C", "60", "130", null),
            r("idle speed", "rpm", "600", "950", null),
            r("cut-off", "rpm", "4000", "5500", null),
            r("engine speed", "rpm", "2500", "3000", null),
            r("fault (codes|memory)", "DTC", "0", "0", "no stored faults"),
            r("mil status", "state", "OFF", "OFF", "OFF"),
            r("readiness", "status", "complete", "complete", "complete"),
            r("checkpoints passed", "points", null, null, null),
            r("defects found", "defects", "0", "0", null),
            r("service interval reset", "flag", "1", "1", null),
            r("damping ratio", "D", "0.10", "0.50", null),
            r("adhesion", "%", "20", "100", null),
            r("resonance frequency", "Hz", "10.0", "20.0", null),
            r("natural frequency", "Hz", "5.0", "10.0", null),
            r("amplitude", "mm", "0.0", "15.0", null),
            r("difference left/right|imbalance$", "%", "0", "25", null),
            r("axle weight|axle load|wheel load|test weight", "kg", "0", "4000", null),
            r("brake force", "kN", "0.00", "6.00", null),
            r("pedal", "N", "0", "600", null),
            r("efficiency", "%", "0", "100", null),
            r("rolling resistance", "kN", "0.00", "0.30", null),
            r("ovality", "%", "0", "20", null),
            r("cross camber|cross caster|setback", "°", "-0.50", "0.50", null),
            r("thrust angle", "°", "-0.25", "0.25", null),
            r("wheelbase difference", "mm", "-5", "5", null),
            r("wheelbase", "mm", "2000", "3500", null),
            r("track", "mm", "1300", "1800", null),
            r("average flow", "l/min", "0.0", "12.0", null),
            r("quantity|dispensed|drained", "l", "0.00", "12.00", null),
            r("level", "l", "0", "1000", null),
            r("result", "verdict", null, null, "passed"),
            r("visual|exhaust system|catalytic|no visible|lamp function|inspection", "check", "OK", "OK", "OK"));

    private static Rule r(String re, String unit, String min, String max, String expected) {
        return new Rule(Pattern.compile(re, Pattern.CASE_INSENSITIVE), unit, min, max, expected);
    }

    /** Measurement names repeat across thousands of results, so each name is matched against the rules once. */
    private static final Map<String, java.util.Optional<Rule>> RULE_BY_NAME = new java.util.concurrent.ConcurrentHashMap<>();

    private static Rule rule(String name) {
        String n = name == null ? "" : name;
        return RULE_BY_NAME.computeIfAbsent(n, k -> {
            for (Rule r : RULES) if (r.name().matcher(k).find()) return java.util.Optional.of(r);
            return java.util.Optional.empty();
        }).orElse(null);
    }

    /** Appends one complete row. */
    public static void add(StringBuilder x, String group, String name, String before, String after, String min, String max, String unit, boolean ok) {
        String[] c = complete(group, name, before, after, min, max, unit, ok);
        x.append("<M GROUP=\"").append(esc(c[0])).append("\" NAME=\"").append(esc(c[1])).append("\" BEFORE=\"").append(esc(c[2]))
                .append("\" AFTER=\"").append(esc(c[3])).append("\" MIN=\"").append(esc(c[4])).append("\" MAX=\"").append(esc(c[5]))
                .append("\" UNIT=\"").append(esc(c[6])).append("\" OK=\"").append(c[7]).append("\"/>");
    }

    /** Fills every blank field of a row by the rules above: {group, name, before, after, min, max, unit, ok}. */
    public static String[] complete(String group, String name, String before, String after, String min, String max, String unit, boolean ok) {
        Rule r = rule(name);
        String a = blank(after) ? (r != null && r.expected() != null ? r.expected() : "measured") : after.trim();
        boolean numeric = isNumber(a);
        String b = blank(before) ? a : before.trim();
        String u = unit;
        if (blank(u)) u = r != null ? r.unit() : numeric ? "value" : "check";
        String lo = min, hi = max;
        if (numeric) {
            if (blank(lo)) lo = r != null && r.min() != null ? r.min() : !blank(hi) && num(hi) >= 0 ? zero(hi) : a;
            if (blank(hi)) hi = r != null && r.max() != null && num(r.max()) >= num(lo) ? r.max() : bigger(lo, a);
        } else {
            String exp = r != null && r.expected() != null ? r.expected() : ok ? a : "OK";
            if (blank(lo)) lo = !blank(hi) ? hi : exp;
            if (blank(hi)) hi = lo;
        }
        return new String[]{blank(group) ? "Measurement" : group, blank(name) ? "Value" : name, b, a, lo, hi, u, String.valueOf(ok)};
    }

    private static final Pattern ROW = Pattern.compile("<M\\s([^>]*?)/>");
    private static final Pattern ATTR = Pattern.compile("([A-Z]+)=\"([^\"]*)\"");

    /** Completes every row of a MEASUREMENTS payload; returns the input unchanged when nothing was missing. */
    public static String normalize(String xml) {
        if (xml == null || !xml.contains("<M ")) return xml;
        Matcher m = ROW.matcher(xml);
        StringBuilder out = new StringBuilder();
        boolean changed = false;
        while (m.find()) {
            Map<String, String> at = new LinkedHashMap<>();
            Matcher a = ATTR.matcher(m.group(1));
            while (a.find()) at.put(a.group(1), unesc(a.group(2)));
            boolean incomplete = false;
            for (String k : new String[]{"BEFORE", "AFTER", "MIN", "MAX", "UNIT"}) if (blank(at.get(k))) incomplete = true;
            if (!incomplete) {
                m.appendReplacement(out, Matcher.quoteReplacement(m.group()));
                continue;
            }
            changed = true;
            StringBuilder row = new StringBuilder();
            add(row, at.get("GROUP"), at.get("NAME"), at.get("BEFORE"), at.get("AFTER"), at.get("MIN"), at.get("MAX"), at.get("UNIT"),
                    !"false".equalsIgnoreCase(at.get("OK")));
            m.appendReplacement(out, Matcher.quoteReplacement(row.toString()));
        }
        m.appendTail(out);
        return changed ? out.toString() : xml;
    }

    /** Number of rows with at least one empty field. */
    public static int incompleteRows(String xml) {
        if (xml == null) return 0;
        int n = 0;
        Matcher m = ROW.matcher(xml);
        while (m.find()) {
            Map<String, String> at = new LinkedHashMap<>();
            Matcher a = ATTR.matcher(m.group(1));
            while (a.find()) at.put(a.group(1), a.group(2));
            for (String k : new String[]{"BEFORE", "AFTER", "MIN", "MAX", "UNIT"}) if (blank(at.get(k))) { n++; break; }
        }
        return n;
    }

    // ------------------------------------------------------------------ helpers

    private static boolean blank(String s) { return s == null || s.isBlank() || s.equals("—") || s.equals("-"); }

    private static boolean isNumber(String s) {
        try { Double.parseDouble(s.replace(",", ".").trim()); return true; } catch (Exception e) { return false; }
    }

    private static double num(String s) {
        try { return Double.parseDouble(s.replace(",", ".").trim()); } catch (Exception e) { return 0; }
    }

    private static int decimals(String s) {
        int i = s.indexOf('.');
        return i < 0 ? 0 : s.length() - i - 1;
    }

    private static String zero(String like) { return String.format(Locale.US, "%." + decimals(like) + "f", 0.0); }

    private static String bigger(String lo, String a) { return num(a) >= num(lo) ? a : lo; }

    private static String esc(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static String unesc(String s) {
        return s.replace("&quot;", "\"").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&");
    }
}
