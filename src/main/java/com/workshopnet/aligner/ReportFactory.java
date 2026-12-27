package com.workshopnet.aligner;

import javafx.geometry.HPos;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.image.ImageView;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * Builds printable alignment reports (Symptom Report / Alignment Analysis) both as a JavaFX node
 * (for preview and printing) and as a standalone HTML document (saved with the job).
 */
public final class ReportFactory {

    public enum Type { SYMPTOM, ANALYSIS }

    private static final DateTimeFormatter DT = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm");

    private record Row(String label, String spec, String before, Boolean beforeOk, String after, Boolean afterOk) {}

    /** A symptom line with an optional tire wear picture. */
    public record Symptom(String text, String image) {}

    private ReportFactory() {}

    public static String title(Type t) {
        return t == Type.SYMPTOM ? "Symptom Report" : "Vehicle Alignment Report";
    }

    // ------------------------------------------------------------------ data

    private static List<Row> rows(AlignmentSession s, Type type) {
        List<Row> rows = new ArrayList<>();
        boolean measured = s.isMeasured();
        for (int w = 0; w < 4; w++) {
            WheelSensor ws = s.sensors[w];
            for (int a = 0; a < 3; a++) {
                if (!ws.hasAngle(a)) continue;
                String spec = AlignmentSession.fmt2(ws.getMin(a)) + " … " + AlignmentSession.fmt2(ws.getMax(a));
                String b = s.hasBefore() ? AlignmentSession.fmt(a, s.before(w, a)) : "--";
                Boolean bOk = s.hasBefore() ? inRange(s.before(w, a), ws.getMin(a), ws.getMax(a)) : null;
                String c = measured ? AlignmentSession.fmt(a, ws.get(a)) : "--";
                Boolean cOk = measured ? ws.isInSpec(a) : null;
                rows.add(new Row(ws.getPositionLabel() + " " + WheelSensor.angleName(a), spec, b, bOk,
                        type == Type.SYMPTOM ? "" : c, type == Type.SYMPTOM ? null : cOk));
            }
        }
        VehicleSpec sp = s.spec();
        double[] ft = sp.totalToe(true), rt = sp.totalToe(false);
        double bft = s.hasBefore() ? s.before(0, 2) + s.before(1, 2) : 0;
        double brt = s.hasBefore() ? s.before(2, 2) + s.before(3, 2) : 0;
        rows.add(new Row("Front Total Toe", AlignmentSession.fmt2(ft[0]) + " … " + AlignmentSession.fmt2(ft[2]),
                s.hasBefore() ? AlignmentSession.fmt2(bft) : "--", s.hasBefore() ? inRange(bft, ft[0], ft[2]) : null,
                type == Type.SYMPTOM || !measured ? "" : AlignmentSession.fmt2(s.totalToe(true)),
                type == Type.SYMPTOM || !measured ? null : s.totalToeInSpec(true)));
        rows.add(new Row("Rear Total Toe", AlignmentSession.fmt2(rt[0]) + " … " + AlignmentSession.fmt2(rt[2]),
                s.hasBefore() ? AlignmentSession.fmt2(brt) : "--", s.hasBefore() ? inRange(brt, rt[0], rt[2]) : null,
                type == Type.SYMPTOM || !measured ? "" : AlignmentSession.fmt2(s.totalToe(false)),
                type == Type.SYMPTOM || !measured ? null : s.totalToeInSpec(false)));
        rows.add(new Row("Thrust Angle", "±" + AlignmentSession.fmt2(AlignmentSession.THRUST_LIMIT),
                s.hasBefore() ? AlignmentSession.fmt2(s.beforeThrust()) : "--",
                s.hasBefore() ? Math.abs(s.beforeThrust()) <= AlignmentSession.THRUST_LIMIT : null,
                type == Type.SYMPTOM || !measured ? "" : AlignmentSession.fmt2(s.thrustAngle()),
                type == Type.SYMPTOM || !measured ? null : s.thrustInSpec()));
        return rows;
    }

    private static boolean inRange(double v, double min, double max) {
        return v >= min - 1e-9 && v <= max + 1e-9;
    }

    /** Driveability / tire wear symptoms derived from the "before" readings. */
    public static List<Symptom> symptoms(AlignmentSession s) {
        List<Symptom> out = new ArrayList<>();
        if (!s.hasBefore()) return out;
        double crossCamber = s.before(0, 0) - s.before(1, 0);
        double crossCaster = s.before(0, 1) - s.before(1, 1);
        if (Math.abs(crossCamber) > 0.5)
            out.add(new Symptom(String.format(java.util.Locale.US, "Vehicle may pull to the %s (front cross camber %+.2f°).",
                    crossCamber > 0 ? "left" : "right", crossCamber), null));
        if (Math.abs(crossCaster) > 0.5)
            out.add(new Symptom(String.format(java.util.Locale.US, "Vehicle may drift to the %s (front cross caster %+.2f°).",
                    crossCaster > 0 ? "right" : "left", crossCaster), null));
        for (int w = 0; w < 4; w++) {
            WheelSensor ws = s.sensors[w];
            double cam = s.before(w, 0), toe = s.before(w, 2);
            if (cam < ws.getMin(0))
                out.add(new Symptom(ws.getPositionLabel() + ": inner shoulder wear expected (excessive negative camber).", "tire_wear_inner.png"));
            else if (cam > ws.getMax(0))
                out.add(new Symptom(ws.getPositionLabel() + ": outer shoulder wear expected (excessive positive camber).", "tire_wear_outer.png"));
            if (toe > ws.getMax(2))
                out.add(new Symptom(ws.getPositionLabel() + ": feathered wear from excessive toe-in.", "tire_wear_center.png"));
            else if (toe < ws.getMin(2))
                out.add(new Symptom(ws.getPositionLabel() + ": feathered wear from toe-out.", "tire_wear_center.png"));
        }
        if (Math.abs(s.beforeThrust()) > AlignmentSession.THRUST_LIMIT)
            out.add(new Symptom("Steering wheel off-centre / dog-tracking caused by thrust angle.", null));
        if (out.isEmpty()) out.add(new Symptom("No alignment-related symptoms detected.", null));
        return out;
    }

    // ------------------------------------------------------------------ JavaFX node

    public static VBox buildNode(AlignmentSession s, Type type, AlignerPrefs prefs) {
        return buildNode(s, type, prefs, "WorkshopNet Aligner");
    }

    /** Same report with the station name in the header (e.g. "Bosch FWA 4630"). */
    public static VBox buildNode(AlignmentSession s, Type type, AlignerPrefs prefs, String station) {
        VBox page = new VBox(14);
        page.getStyleClass().add("report-page");
        page.setPadding(new Insets(28, 34, 34, 34));
        page.setPrefWidth(800);

        ImageView logo = Assets.view("logo_stripes.png", 44, 32);
        Label brand = new Label(station);
        brand.getStyleClass().add("report-brand");
        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);
        Label shop = new Label(prefs.shopName + "\n" + LocalDateTime.now().format(DT));
        shop.getStyleClass().add("report-shop");
        shop.setAlignment(Pos.CENTER_RIGHT);
        HBox head = station.startsWith("WorkshopNet") ? new HBox(10, logo, brand, sp, shop) : new HBox(10, brand, sp, shop);
        head.setAlignment(Pos.CENTER_LEFT);
        head.getStyleClass().add("report-head");
        head.setPadding(new Insets(10, 14, 10, 14));

        Label title = new Label(title(type));
        title.getStyleClass().add("report-title");

        GridPane info = new GridPane();
        info.setHgap(14);
        info.setVgap(4);
        AlignOrder o = s.order();
        String[][] kv = {
                {"Vehicle", s.spec().displayName()},
                {"Order", o != null ? "#" + o.orderNo() : "-"},
                {"Plate", o != null ? o.plate() : "-"},
                {"Owner", o != null ? o.owner() : "-"},
                {"VIN", o != null ? o.vin() : "-"},
                {"Technician", prefs.technician}};
        for (int i = 0; i < kv.length; i++) {
            Label k = new Label(kv[i][0]);
            k.getStyleClass().add("report-key");
            Label v = new Label(kv[i][1]);
            v.getStyleClass().add("report-val");
            info.add(k, (i % 2) * 2, i / 2);
            info.add(v, (i % 2) * 2 + 1, i / 2);
        }

        GridPane t = new GridPane();
        t.getStyleClass().add("report-table");
        double[] cw = type == Type.SYMPTOM ? new double[]{330, 230, 170} : new double[]{290, 190, 125, 125};
        for (double w : cw) {
            ColumnConstraints cc = new ColumnConstraints(w);
            cc.setHalignment(HPos.CENTER);
            t.getColumnConstraints().add(cc);
        }
        t.getColumnConstraints().getFirst().setHalignment(HPos.LEFT);
        String[] heads = type == Type.SYMPTOM ? new String[]{"Angle", "Specification", "Measured"}
                : new String[]{"Angle", "Specification", "Before", "After"};
        for (int i = 0; i < heads.length; i++) {
            Label h = new Label(heads[i]);
            h.getStyleClass().add("report-th");
            h.setMaxWidth(Double.MAX_VALUE);
            t.add(h, i, 0);
        }
        int r = 1;
        for (Row row : rows(s, type)) {
            t.add(cell(row.label(), null, true), 0, r);
            t.add(cell(row.spec(), null, false), 1, r);
            t.add(cell(row.before(), row.beforeOk(), false), 2, r);
            if (type == Type.ANALYSIS) t.add(cell(row.after(), row.afterOk(), false), 3, r);
            r++;
        }

        page.getChildren().addAll(head, title, info, t);

        if (type == Type.SYMPTOM) {
            Label sh = new Label("Symptoms");
            sh.getStyleClass().add("report-subtitle");
            VBox list = new VBox(6);
            for (Symptom sy : symptoms(s)) {
                HBox line = new HBox(10);
                line.setAlignment(Pos.CENTER_LEFT);
                if (sy.image() != null && Assets.img(sy.image()) != null) line.getChildren().add(Assets.view(sy.image(), 40, 40));
                Label l = new Label("• " + sy.text());
                l.getStyleClass().add("report-val");
                l.setWrapText(true);
                line.getChildren().add(l);
                list.getChildren().add(line);
            }
            page.getChildren().addAll(sh, list);
        } else {
            boolean ok = s.isMeasured() && s.allInSpec();
            Label res = new Label(ok ? "✔  ALL ANGLES WITHIN SPECIFICATION" : "✖  " + s.outOfSpecCount() + " ANGLE(S) OUT OF SPECIFICATION");
            res.getStyleClass().add(ok ? "report-result-ok" : "report-result-bad");
            res.setMaxWidth(Double.MAX_VALUE);
            page.getChildren().add(res);
        }
        Label sign = new Label("Signature: ______________________________");
        sign.getStyleClass().add("report-val");
        sign.setPadding(new Insets(20, 0, 0, 0));
        page.getChildren().add(sign);
        return page;
    }

    private static Label cell(String text, Boolean ok, boolean left) {
        Label l = new Label(text);
        l.setMaxWidth(Double.MAX_VALUE);
        l.setAlignment(left ? Pos.CENTER_LEFT : Pos.CENTER);
        l.getStyleClass().add("report-td");
        if (ok != null) l.getStyleClass().add(ok ? "report-ok" : "report-bad");
        return l;
    }

    // ------------------------------------------------------------------ HTML

    public static String buildHtml(AlignmentSession s, Type type, AlignerPrefs prefs) {
        return buildHtml(s, type, prefs, "WorkshopNet <i>Aligner</i>");
    }

    public static String buildHtml(AlignmentSession s, Type type, AlignerPrefs prefs, String stationHtml) {
        AlignOrder o = s.order();
        StringBuilder h = new StringBuilder();
        h.append("<!DOCTYPE html><html><head><meta charset=\"utf-8\"><title>").append(esc(title(type)))
                .append("</title><style>")
                .append("body{font-family:Segoe UI,Arial,sans-serif;margin:24px;color:#1b2033}")
                .append(".head{background:linear-gradient(#123c71,#0a305d);color:#fff;padding:12px 16px;display:flex;justify-content:space-between;align-items:center}")
                .append(".brand{font-size:22px;font-weight:bold}.brand i{font-weight:normal}")
                .append("h1{font-size:24px;margin:16px 0 8px}table{border-collapse:collapse;width:100%;margin-top:10px}")
                .append("th{background:#9faadd;padding:6px;text-align:center}td{border:1px solid #c4c8d6;padding:5px 8px;text-align:center}")
                .append("td:first-child{text-align:left}.ok{background:#2fd02a;color:#fff;font-weight:bold}.bad{background:#e3201b;color:#fff;font-weight:bold}")
                .append(".info td{border:none;text-align:left;padding:2px 12px 2px 0}.res{margin-top:14px;padding:10px;font-weight:bold;color:#fff}")
                .append("</style></head><body>");
        h.append("<div class=\"head\"><div class=\"brand\">").append(stationHtml).append("</div><div>")
                .append(esc(prefs.shopName)).append("<br>").append(LocalDateTime.now().format(DT)).append("</div></div>");
        h.append("<h1>").append(esc(title(type))).append("</h1>");
        h.append("<table class=\"info\"><tr><td><b>Vehicle</b></td><td>").append(esc(s.spec().displayName()))
                .append("</td><td><b>Order</b></td><td>").append(o != null ? "#" + esc(o.orderNo()) : "-")
                .append("</td></tr><tr><td><b>Plate</b></td><td>").append(o != null ? esc(o.plate()) : "-")
                .append("</td><td><b>Owner</b></td><td>").append(o != null ? esc(o.owner()) : "-")
                .append("</td></tr><tr><td><b>VIN</b></td><td>").append(o != null ? esc(o.vin()) : "-")
                .append("</td><td><b>Technician</b></td><td>").append(esc(prefs.technician)).append("</td></tr></table>");
        h.append("<table><tr><th>Angle</th><th>Specification</th>")
                .append(type == Type.SYMPTOM ? "<th>Measured</th>" : "<th>Before</th><th>After</th>").append("</tr>");
        for (Row r : rows(s, type)) {
            h.append("<tr><td>").append(esc(r.label())).append("</td><td>").append(esc(r.spec())).append("</td>")
                    .append(td(r.before(), r.beforeOk()));
            if (type == Type.ANALYSIS) h.append(td(r.after(), r.afterOk()));
            h.append("</tr>");
        }
        h.append("</table>");
        if (type == Type.SYMPTOM) {
            h.append("<h2>Symptoms</h2><ul>");
            for (Symptom sy : symptoms(s)) h.append("<li>").append(esc(sy.text())).append("</li>");
            h.append("</ul>");
        } else {
            boolean ok = s.isMeasured() && s.allInSpec();
            h.append("<div class=\"res\" style=\"background:").append(ok ? "#2e9e2a" : "#c62828").append("\">")
                    .append(ok ? "ALL ANGLES WITHIN SPECIFICATION" : s.outOfSpecCount() + " ANGLE(S) OUT OF SPECIFICATION")
                    .append("</div>");
        }
        h.append("<p style=\"margin-top:40px\">Signature: ______________________________</p></body></html>");
        return h.toString();
    }

    private static String td(String text, Boolean ok) {
        return "<td" + (ok == null ? "" : ok ? " class=\"ok\"" : " class=\"bad\"") + ">" + esc(text) + "</td>";
    }

    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
