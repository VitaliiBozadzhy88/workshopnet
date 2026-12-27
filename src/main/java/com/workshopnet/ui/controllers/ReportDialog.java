package com.workshopnet.ui.controllers;

import com.workshopnet.model.*;
import com.workshopnet.ui.*;
import javafx.application.Platform;
import javafx.geometry.Pos;
import javafx.print.PrinterJob;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.web.WebView;
import javafx.stage.FileChooser;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * Unified station report: one HTML template (logo, workshop, customer, vehicle, equipment,
 * measurements, master technician signature) filled through {{MARKERS}} and shown in a modal.
 */
public final class ReportDialog {

    private ReportDialog() { }

    public static void show(TestResult r, LiveData live, Notifier notifier) {
        Modal m = new Modal("Report " + r.id() + " · order " + r.orderNo() + " / " + r.position(), 960, 900);
        m.loading("Generating report…").show();
        var svc = live.service();
        var full = svc.fetchResult(r).exceptionally(e -> r);
        var dossier = svc.fetchDossier(r.orderNo(), null);
        live.track(full.thenCombine(dossier.handle((d0, e0) -> e0 == null ? d0 : null), (fr, d) -> new Object[]{fr, d}))
                .whenComplete((pair, ex) -> Platform.runLater(() -> {
            TestResult res = pair == null ? r : (TestResult) pair[0];
            Dossier d = pair == null ? null : (Dossier) pair[1];
            String html;
            try {
                html = render(res, d, live);
            } catch (Exception e) {
                notifier.error("Report failed", e.getMessage());
                m.close();
                return;
            }
            WebView web = new WebView();
            web.getEngine().loadContent(html);
            Button print = new Button("Print");
            print.getStyleClass().add("accent");
            print.setOnAction(e -> {
                if (com.workshopnet.Demo.blocked("Printing")) return;
                PrinterJob job = PrinterJob.createPrinterJob();
                if (job != null && job.showPrintDialog(m.stage())) {
                    web.getEngine().print(job);
                    job.endJob();
                    notifier.success("Report printed", "Report " + r.id());
                }
            });
            Button save = new Button("Save HTML");
            save.setOnAction(e -> {
                if (com.workshopnet.Demo.blocked("Saving reports")) return;
                FileChooser fc = new FileChooser();
                fc.setInitialFileName("Report_" + r.orderNo() + "_" + r.position() + "_" + r.id() + ".html");
                var f = fc.showSaveDialog(m.stage());
                if (f == null) return;
                try {
                    Files.writeString(f.toPath(), html, StandardCharsets.UTF_8);
                    notifier.success("Report saved", f.getAbsolutePath());
                } catch (Exception io) {
                    notifier.error("Save failed", io.getMessage());
                }
            });
            Button close = new Button("Close");
            close.setOnAction(e -> m.close());
            Label info = Ui.muted(d == null ? "Customer data not available" : "Report " + r.id() + " · " + Ui.nz(r.time()));
            HBox bar = new HBox(10, info, Ui.spacer(), save, print, close);
            bar.setAlignment(Pos.CENTER_LEFT);
            m.content(web).bottom(bar);
        }));
    }

    // ------------------------------------------------------------------ rendering

    public static String render(TestResult r, Dossier d, LiveData live) throws Exception {
        String tpl;
        try (InputStream in = ReportDialog.class.getResourceAsStream("/report/report.html")) {
            tpl = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        Map<String, String> head = new HashMap<>();
        List<String[]> rows = new ArrayList<>();
        parseMeasurements(r.details(), head, rows);

        var svc = live.service();
        EquipmentEntry eq = r.dLoc() == null ? null : live.equipment(r.dLoc()).orElse(null);
        String technician = first(head.get("TECHNICIAN"), svc.getSetting("master_technician", null), "Master technician");
        String workshop = first(svc.getSetting("workshop_name", null), head.get("WORKSHOP"), "WorkshopNet Service Center");

        Map<String, String> v = new LinkedHashMap<>();
        v.put("TITLE", reportTitle(r.dId()));
        v.put("LOGO", logo());
        v.put("WORKSHOP_NAME", workshop);
        v.put("WORKSHOP_ADDRESS", svc.getSetting("workshop_address", "Industrivej 12, 2600 Glostrup"));
        v.put("WORKSHOP_PHONE", "Tel. " + svc.getSetting("workshop_phone", "+45 43 00 00 00"));
        v.put("REPORT_NO", String.valueOf(r.id()));
        v.put("REPORT_DATE", Ui.nz(r.time()));
        v.put("RESULT", r.ok() ? "PASSED — all values within specification" : "NOT OK — values out of specification");
        v.put("VERDICT_COLOR", r.ok() ? "#2e7d32" : "#c62828");
        v.put("VERDICT_BG", r.ok() ? "#e8f5e9" : "#ffebee");
        v.put("WORK_ICON", Icons.dataUri(r.dId()));
        v.put("WORK_NAME", Icons.name(r.dId()));
        v.put("DID", Ui.nz(r.dId()));
        v.put("ORDER_NO", Ui.nz(r.orderNo()));
        v.put("POSITION", String.valueOf(r.position()));

        Order o = d != null ? d.order() : live.order(r.orderNo()).orElse(null);
        v.put("CUSTOMER_NAME", d != null ? first(d.c("company"), d.c("name"), o != null ? o.getOwnerName() : null) : o != null ? o.getOwnerName() : null);
        v.put("CUSTOMER_REF", d != null ? first(d.c("customer_ref"), o != null ? o.getCustomerRef() : null) : o != null ? o.getCustomerRef() : null);
        v.put("CUSTOMER_PHONE", d != null ? first(d.c("mobile"), d.c("phone")) : null);
        v.put("CUSTOMER_EMAIL", d != null ? d.c("email") : null);
        v.put("CUSTOMER_ADDRESS", d != null ? join(", ", d.c("street"), join(" ", d.c("zip"), d.c("city"))) : null);
        v.put("VEHICLE", d != null ? first(join(" ", d.v("make"), d.v("variant")), d.v("model")) : o != null ? o.getVehicleModel() : null);
        v.put("PLATE", d != null ? first(d.v("license_plate"), o != null ? o.getLicensePlate() : null) : o != null ? o.getLicensePlate() : null);
        v.put("VIN", d != null ? d.v("vin") : o != null ? o.getVehicleRef() : null);
        v.put("MILEAGE", d != null && d.v("mileage") != null ? DossierView.km(d.v("mileage")) : null);
        v.put("TYRES", d != null ? join(" / ", d.v("tyres_front"), d.v("tyres_rear")) : null);
        v.put("ENGINE", d != null ? join(" · ", d.v("engine_code"), d.v("power_kw") != null ? d.v("power_kw") + " kW" : null, d.v("fuel")) : null);
        v.put("EQUIPMENT", eq != null ? eq.model() + (eq.serial() != null ? " · S/N " + eq.serial() : "") : first(head.get("MODEL"), Icons.name(r.dId())));
        v.put("STATION", join(" · ", r.dLoc(), eq != null ? eq.bay() : null));
        v.put("SPEC", first(head.get("SPEC"), v.get("VEHICLE"), o != null ? o.getVehicleModel() : null));
        v.put("STARTED", first(head.get("STARTED"), r.time()));
        v.put("FINISHED", first(head.get("FINISHED"), r.time()));
        v.put("ADVISOR", o != null ? o.getServiceAdvisor() : null);
        v.put("TECHNICIAN", technician);
        v.put("SIGNATURE", signature(technician));
        v.put("MEASUREMENT_ROWS", rows(rows, r));
        v.put("VEHICLE_EQUIPMENT", d == null || d.equipment().isEmpty() ? "No equipment list in the vehicle data" : esc(String.join(" · ", d.equipment())));
        long bad = rows.stream().filter(x -> "false".equals(x[7])).count();
        v.put("REMARKS", rows.isEmpty() ? "Result transmitted by the station without measurement values."
                : bad == 0 ? "All " + rows.size() + " measured values are within the manufacturer specification."
                : bad + " of " + rows.size() + " values are outside the specification — adjustment or repair recommended.");
        v.put("GENERATED", LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")));

        String out = tpl;
        for (var e : v.entrySet()) {
            String val = e.getValue() == null || e.getValue().isBlank() ? "not on file" : e.getValue();
            boolean raw = Set.of("LOGO", "SIGNATURE", "MEASUREMENT_ROWS", "VEHICLE_EQUIPMENT", "WORK_ICON").contains(e.getKey());
            out = out.replace("{{" + e.getKey() + "}}", raw ? val : esc(val));
        }
        return out;
    }

    private static void parseMeasurements(String xml, Map<String, String> head, List<String[]> rows) {
        if (xml == null || !xml.contains("<MEASUREMENTS")) return;
        try {
            var f = DocumentBuilderFactory.newInstance();
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            Element root = f.newDocumentBuilder().parse(new ByteArrayInputStream(xml.substring(xml.indexOf("<MEASUREMENTS")).getBytes(StandardCharsets.UTF_8)))
                    .getDocumentElement();
            for (int i = 0; i < root.getAttributes().getLength(); i++) {
                var a = root.getAttributes().item(i);
                head.put(a.getNodeName(), a.getNodeValue());
            }
            NodeList ms = root.getElementsByTagName("M");
            for (int i = 0; i < ms.getLength(); i++) {
                Element m = (Element) ms.item(i);
                rows.add(com.workshopnet.protocol.Measurements.complete(m.getAttribute("GROUP"), m.getAttribute("NAME"), m.getAttribute("BEFORE"),
                        m.getAttribute("AFTER"), m.getAttribute("MIN"), m.getAttribute("MAX"), m.getAttribute("UNIT"), !"false".equals(m.getAttribute("OK"))));
            }
        } catch (Exception ignored) {
            // report is still generated with the generic details
        }
    }

    /** Attributes of the MEASUREMENTS element (technician, station, spec, times). */
    public static Map<String, String> header(String details) {
        Map<String, String> h = new HashMap<>();
        parseMeasurements(details, h, new ArrayList<>());
        return h;
    }

    /** Short text for tables: "24 values · all in spec" / "24 values · 2 out of spec". */
    public static String summary(TestResult r) {
        if (r.values() > 0) return r.values() + " values · " + (r.bad() == 0 ? "all in spec" : r.bad() + " out of spec");
        return summary(r.details());
    }

    public static String summary(String details) {
        List<String[]> rows = new ArrayList<>();
        parseMeasurements(details, new HashMap<>(), rows);
        if (rows.isEmpty()) return details == null || details.isBlank() || details.startsWith("<") ? "—" : details;
        long bad = rows.stream().filter(x -> "false".equals(x[7])).count();
        return rows.size() + " values · " + (bad == 0 ? "all in spec" : bad + " out of spec");
    }

    private static String rows(List<String[]> rows, TestResult r) {
        StringBuilder b = new StringBuilder();
        if (rows.isEmpty()) {
            String v = r.ok() ? "OK" : "Not OK";
            b.append("<tr><td>").append(esc(Icons.name(r.dId()))).append("</td><td class=n>").append(v).append("</td><td class=n><b>").append(v)
                    .append("</b></td><td class=n colspan=2 style='text-align:center'>OK</td><td>verdict</td><td class=")
                    .append(r.ok() ? "ok>✔ OK" : "nok>✘ Not OK").append("</td></tr>");
            return b.toString();
        }
        String group = null;
        for (String[] x : rows) {
            if (!x[0].equals(group)) {
                group = x[0];
                b.append("<tr class=grp><td colspan=7>").append(esc(group)).append("</td></tr>");
            }
            boolean ok = !"false".equals(x[7]);
            b.append(ok ? "<tr><td>" : "<tr class=bad><td>").append(esc(x[1])).append("</td><td class=n>").append(dash(x[2])).append("</td><td class=n><b>").append(dash(x[3]))
                    .append("</b></td>").append(limits(x[4], x[5])).append("<td>").append(esc(x[6]))
                    .append("</td><td class=").append(ok ? "ok>✔ OK" : "nok>✘ Not OK").append("</td></tr>");
        }
        return b.toString();
    }

    private static String reportTitle(String dId) {
        String n = Icons.name(dId);
        return (n == null || n.isBlank() ? "Inspection" : n) + " report";
    }

    private static String logo() {
        return """
            <svg width="64" height="64" viewBox="0 0 64 64"><rect width="64" height="64" rx="12" fill="#2e3440"/>
            <circle cx="32" cy="32" r="19" fill="none" stroke="#88c0d0" stroke-width="5"/>
            <circle cx="32" cy="32" r="7" fill="#88c0d0"/>
            <g stroke="#88c0d0" stroke-width="4" stroke-linecap="round"><line x1="32" y1="13" x2="32" y2="25"/>
            <line x1="15.5" y1="41.5" x2="26" y2="35.5"/><line x1="48.5" y1="41.5" x2="38" y2="35.5"/></g>
            <text x="32" y="61" text-anchor="middle" font-size="7" font-family="Arial" font-weight="700" fill="#eceff4">WORKSHOPNET</text></svg>""";
    }

    /** Handwriting-style signature drawn from the technician's name. */
    private static String signature(String name) {
        String safe = esc(name);
        return "<svg width='260' height='60' viewBox='0 0 260 60'><text x='6' y='40' font-family=\"'Segoe Script','Brush Script MT','Snell Roundhand',cursive\""
                + " font-size='30' fill='#1a3d8f' transform='rotate(-4 6 40)'>" + safe + "</text>"
                + "<path d='M8 50 C 70 40, 140 58, 230 44' stroke='#1a3d8f' stroke-width='1.6' fill='none'/></svg>";
    }

    /** MIN / MAX cells; a check or state with one expected value spans both columns. */
    private static String limits(String min, String max) {
        boolean text = !isNum(min) || !isNum(max);
        if (text && min.equals(max)) return "<td class=n colspan=2 style='text-align:center'>" + esc(min) + "</td>";
        return "<td class=n>" + esc(min) + "</td><td class=n>" + esc(max) + "</td>";
    }

    private static boolean isNum(String s) {
        try { Double.parseDouble(s.trim()); return true; } catch (Exception e) { return false; }
    }

    private static String dash(String s) { return s == null || s.isBlank() ? "—" : esc(s); }

    private static String first(String... s) {
        for (String x : s) if (x != null && !x.isBlank()) return x;
        return null;
    }

    private static String join(String sep, String... parts) {
        StringJoiner j = new StringJoiner(sep);
        for (String p : parts) if (p != null && !p.isBlank()) j.add(p);
        return j.toString();
    }

    private static String esc(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
