package com.workshopnet.aligner;

import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.time.format.DateTimeFormatter;
import java.util.function.Function;

/**
 * Start screen: work orders received from the DMS via NETMAN. Select one and press
 * "Begin Alignment" (F4) to measure the vehicle and switch to the Vehicle View.
 */
public class HomeView implements AlignerView {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss");

    private final AlignerController ctl;
    private final BorderPane root = new BorderPane();
    private final TableView<AlignOrder> table = new TableView<>();
    private final Label netmanStatus = new Label();
    private final Label dVehicle = new Label("-"), dOrder = new Label("-"), dPlate = new Label("-"),
            dOwner = new Label("-"), dVin = new Label("-"), dSpec = new Label("-"), dStatus = new Label("-");
    private final Button beginBtn = new Button("Begin Alignment  (F4)");
    private int lastRefreshHash;

    public HomeView(AlignerController ctl, ObservableList<AlignOrder> orders) {
        this.ctl = ctl;
        root.getStyleClass().add("home-root");
        root.setPadding(new Insets(16, 18, 16, 18));

        Label title = new Label("Work Orders");
        title.getStyleClass().add("home-title");
        Label sub = new Label("Wheel alignment jobs received from the DMS (NETMAN position 60)");
        sub.getStyleClass().add("home-sub");
        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);
        netmanStatus.getStyleClass().add("netman-status");
        VBox titles = new VBox(2, title, sub);
        HBox header = new HBox(12, titles, sp, netmanStatus);
        header.setAlignment(Pos.CENTER_LEFT);
        header.setPadding(new Insets(0, 0, 12, 0));
        root.setTop(header);

        table.setId("order-table");
        table.getStyleClass().add("order-table");
        table.setItems(orders);
        table.setPlaceholder(new Label("No alignment orders yet.\nSend an order with Wheel Alignment from the DMS, or press \"Demo Vehicle\"."));
        table.getColumns().add(col("Order No", 100, AlignOrder::orderNo));
        table.getColumns().add(col("Vehicle", 150, AlignOrder::model));
        table.getColumns().add(col("Plate", 105, AlignOrder::plate));
        table.getColumns().add(col("Owner", 170, AlignOrder::owner));
        table.getColumns().add(col("Received", 95, o -> o.receivedAt().format(TIME)));
        table.getColumns().add(col("Source", 85, o -> o.fromNetman() ? "NETMAN" : "Demo"));
        table.getColumns().add(col("Status", 100, AlignOrder::statusLabel));
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_ALL_COLUMNS);
        table.setRowFactory(tv -> {
            TableRow<AlignOrder> row = new TableRow<>() {
                @Override
                protected void updateItem(AlignOrder item, boolean empty) {
                    super.updateItem(item, empty);
                    getStyleClass().removeAll("row-complete", "row-progress");
                    if (!empty && item != null) {
                        if (item.status() == AlignOrder.Status.COMPLETE) getStyleClass().add("row-complete");
                        else if (item.status() == AlignOrder.Status.IN_PROGRESS) getStyleClass().add("row-progress");
                    }
                }
            };
            row.setOnMouseClicked(e -> {
                if (e.getClickCount() == 2 && !row.isEmpty()) ctl.beginAlignment(row.getItem());
            });
            return row;
        });
        table.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> {
            showDetails(b);
            ctl.selectionChanged();
        });
        root.setCenter(table);

        // detail panel
        GridPane g = new GridPane();
        g.setHgap(10);
        g.setVgap(8);
        String[] names = {"Vehicle", "Order", "Plate", "Owner", "VIN", "Spec", "Status"};
        Label[] vals = {dVehicle, dOrder, dPlate, dOwner, dVin, dSpec, dStatus};
        for (int i = 0; i < names.length; i++) {
            Label n = new Label(names[i]);
            n.getStyleClass().add("detail-name");
            vals[i].getStyleClass().add("detail-value");
            vals[i].setWrapText(true);
            vals[i].setMaxWidth(230);
            g.addRow(i, n, vals[i]);
        }
        Label dh = new Label("Selected Vehicle");
        dh.getStyleClass().add("meas-head");
        beginBtn.setId("home-begin");
        beginBtn.getStyleClass().add("home-begin");
        beginBtn.setMaxWidth(Double.MAX_VALUE);
        beginBtn.setFocusTraversable(false);
        beginBtn.setOnAction(e -> ctl.beginSelected());
        Region grow = new Region();
        VBox.setVgrow(grow, Priority.ALWAYS);
        VBox detail = new VBox(12, dh, g, grow, beginBtn);
        detail.getStyleClass().add("home-detail");
        detail.setPadding(new Insets(14));
        detail.setPrefWidth(300);
        detail.setMinWidth(260);
        BorderPane.setMargin(detail, new Insets(0, 0, 0, 14));
        root.setRight(detail);
    }

    private static TableColumn<AlignOrder, String> col(String name, double w, Function<AlignOrder, String> f) {
        TableColumn<AlignOrder, String> c = new TableColumn<>(name);
        c.setPrefWidth(w);
        c.setCellValueFactory(cd -> new ReadOnlyStringWrapper(f.apply(cd.getValue())));
        return c;
    }

    private void showDetails(AlignOrder o) {
        if (o == null) {
            for (Label l : new Label[]{dVehicle, dOrder, dPlate, dOwner, dVin, dSpec, dStatus}) l.setText("-");
            return;
        }
        dVehicle.setText(o.model());
        dOrder.setText("#" + o.orderNo());
        dPlate.setText(o.plate().isEmpty() ? "-" : o.plate());
        dOwner.setText(o.owner().isEmpty() ? "-" : o.owner());
        dVin.setText(o.vin().isEmpty() ? "-" : o.vin());
        dSpec.setText(VehicleSpec.match(o.model()).displayName());
        dStatus.setText(o.statusLabel() + (o.result().isEmpty() ? "" : " (" + o.result() + ")"));
    }

    public AlignOrder selected() { return table.getSelectionModel().getSelectedItem(); }

    public void select(AlignOrder o) {
        table.getSelectionModel().select(o);
        table.scrollTo(o);
    }

    /** Selects the first order that is not complete (used when orders arrive). */
    public void selectFirstOpenIfNone() {
        if (selected() != null) return;
        for (AlignOrder o : table.getItems())
            if (o.status() != AlignOrder.Status.COMPLETE) { select(o); return; }
    }

    public void refreshTable() {
        table.refresh();
        showDetails(selected());
    }

    @Override
    public Node node() { return root; }

    @Override
    public void refresh(long now) {
        boolean ok = ctl.isNetmanOnline();
        String text = (ok ? "● NETMAN online  " : "● NETMAN offline  ") + ctl.netmanAddress();
        int h = text.hashCode();
        if (h != lastRefreshHash) {
            netmanStatus.setText(text);
            netmanStatus.getStyleClass().removeAll("netman-on", "netman-off");
            netmanStatus.getStyleClass().add(ok ? "netman-on" : "netman-off");
            lastRefreshHash = h;
        }
        AlignOrder sel = selected();
        beginBtn.setDisable(sel == null || sel.status() == AlignOrder.Status.COMPLETE);
    }
}
