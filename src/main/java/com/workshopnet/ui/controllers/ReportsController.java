package com.workshopnet.ui.controllers;

import com.workshopnet.model.*;
import com.workshopnet.ui.*;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.stage.FileChooser;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;

/** Reports: every result stored by the equipment (StoreResult), with filters, export and details. */
public class ReportsController {

    private final LiveData live;
    private final Notifier notifier;
    private final VBox view = new VBox(15);
    private final Label stats = Ui.muted("");
    private final PagedTable<TestResult> table;
    private final DatePicker from = new DatePicker();
    private final DatePicker to = new DatePicker();

    public ReportsController(LiveData live, Notifier notifier) {
        this.live = live;
        this.notifier = notifier;
        table = new PagedTable<>("Results from equipment",
                PagedTable.Col.<TestResult>of("Time", r -> Ui.nz(r.time())).width(150),
                PagedTable.Col.<TestResult>of("Order #", TestResult::orderNo).width(110),
                PagedTable.Col.<TestResult>of("License Plate", r -> live.order(r.orderNo()).map(o -> Ui.nz(o.getLicensePlate())).orElse("")).width(110),
                PagedTable.Col.<TestResult>of("Work", r -> Icons.name(r.dId()) + " " + Ui.nz(r.dId()))
                        .graphic(r -> Icons.tile(r.dId(), r.ok() ? "OK" : "NOT_OK", 30, "Position " + r.position())).center().width(80),
                PagedTable.Col.<TestResult>of("Pos", r -> String.valueOf(r.position()))
                        .sortBy(Comparator.comparingInt(TestResult::position)).center().noFilter().width(60),
                PagedTable.Col.<TestResult>of("Equipment", r -> Ui.nz(r.dLoc())).graphic(this::equipmentCell).width(140),
                PagedTable.Col.<TestResult>of("Result", r -> r.ok() ? "OK" : "Not OK").choices("OK", "Not OK")
                        .graphic(r -> Ui.resultBadge(r.ok())).center().width(100),
                PagedTable.Col.<TestResult>of("Vehicle", r -> live.order(r.orderNo()).map(o -> Ui.nz(o.getVehicleModel()) + " · " + Ui.nz(o.getOwnerName())).orElse(""))
                        .grow().width(200),
                PagedTable.Col.<TestResult>of("Technician", r -> r.technician() != null ? r.technician() : Ui.nz(ReportDialog.header(r.details()).get("TECHNICIAN"))).width(130),
                PagedTable.Col.<TestResult>of("Values", ReportDialog::summary).width(190),
                PagedTable.Col.<TestResult>of("", r -> "").graphic(r -> {
                    Button b = new Button("Open report");
                    b.getStyleClass().add("small");
                    b.setOnAction(e -> openReport(r));
                    return b;
                }).noFilter().noSort().center().width(120));
        table.sortBy(0, false);
        table.setOnOpen(r -> ReportDialog.show(r, live, notifier));
        Button export = new Button("Export CSV");
        export.setOnAction(e -> exportCsv());
        Button refresh = new Button("Refresh");
        refresh.setOnAction(e -> live.refreshResults());
        from.setPrefWidth(135);
        to.setPrefWidth(135);
        from.valueProperty().addListener((o, a, b) -> refresh());
        to.valueProperty().addListener((o, a, b) -> refresh());
        table.addHeaderNodes(Ui.muted("From"), from, Ui.muted("To"), to, export, refresh);

        view.setPadding(new Insets(5));
        HBox header = new HBox(15, Ui.title("Reports"), Ui.spacer(), stats);
        header.setAlignment(Pos.CENTER_LEFT);
        view.getChildren().addAll(header, table);
        Runnable redraw = Ui.whenShown(view, this::refresh);
        live.onResults(redraw);
        live.onOrders(redraw);
    }

    private Node equipmentCell(TestResult r) {
        String did = live.equipment(r.dLoc()).map(EquipmentEntry::dId).orElse(r.dId());
        String model = live.equipment(r.dLoc()).map(EquipmentEntry::model).orElse("");
        HBox h = new HBox(7, Icons.tile(did, null, 30, Ui.nz(r.dLoc()) + (model.isEmpty() ? "" : " · " + model)), new Label(Ui.nz(r.dLoc())));
        h.setAlignment(Pos.CENTER_LEFT);
        return h;
    }

    private void refresh() {
        List<TestResult> rows = live.results().stream().filter(r -> {
            LocalDate d = date(r);
            return d == null || ((from.getValue() == null || !d.isBefore(from.getValue())) && (to.getValue() == null || !d.isAfter(to.getValue())));
        }).toList();
        long ok = rows.stream().filter(TestResult::ok).count();
        stats.setText("Total: " + rows.size() + " | OK: " + ok + " | Not OK: " + (rows.size() - ok));
        table.setItems(rows);
    }

    private static LocalDate date(TestResult r) {
        try { return r.time() == null || r.time().length() < 10 ? null : LocalDate.parse(r.time().substring(0, 10)); }
        catch (Exception e) { return null; }
    }

    private void openReport(TestResult r) {
        ReportDialog.show(r, live, notifier);
    }

    private void exportCsv() {
        if (com.workshopnet.Demo.blocked("Exporting results")) return;
        FileChooser fc = new FileChooser();
        fc.setTitle("Export results");
        fc.setInitialFileName("workshopnet-results.csv");
        fc.getExtensionFilters().add(new FileChooser.ExtensionFilter("CSV", "*.csv"));
        File f = fc.showSaveDialog(view.getScene() == null ? null : view.getScene().getWindow());
        if (f == null) return;
        StringBuilder sb = new StringBuilder("time;order;position;did;work;equipment;result;values\n");
        for (TestResult r : table.filteredItems()) {
            sb.append(String.join(";", Ui.nz(r.time()), Ui.nz(r.orderNo()), String.valueOf(r.position()), Ui.nz(r.dId()),
                    Icons.name(r.dId()), Ui.nz(r.dLoc()), r.ok() ? "OK" : "NOT_OK", Ui.nz(r.details()).replace(';', ','))).append('\n');
        }
        try {
            Files.writeString(f.toPath(), sb.toString(), StandardCharsets.UTF_8);
            notifier.success("Exported", table.filteredItems().size() + " results → " + f.getName());
        } catch (Exception e) {
            notifier.error("Export failed", e.getMessage());
        }
    }

    public Node getView() { return view; }
}
