package com.workshopnet.ui.controllers;

import com.workshopnet.model.*;
import com.workshopnet.ui.*;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.layout.*;

import java.util.ArrayList;
import java.util.List;

/** Sends one position of an order to a station of the matching DId, or to all of them. */
public final class SendToEquipmentDialog {

    private SendToEquipmentDialog() { }

    public static void show(Order order, LiveData live, Notifier notifier) {
        List<OrderPosition> open = new ArrayList<>();
        for (OrderPosition p : order.getPositions()) {
            if (p.getStatus() == OrderStatus.NEW || p.getStatus() == OrderStatus.INTERRUPTED || p.getStatus() == null) open.add(p);
        }
        if (open.isEmpty()) {
            notifier.info("Nothing to send", "Order " + order.getOrderNo() + " has no open positions.");
            return;
        }
        Dialog<ButtonType> d = new Dialog<>();
        d.setTitle("Send to Equipment");
        d.setHeaderText("Select position and target equipment");
        d.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        d.getDialogPane().setPrefWidth(620);
        d.getDialogPane().getStylesheets().add(SendToEquipmentDialog.class.getResource("/css/app.css").toExternalForm());

        ComboBox<OrderPosition> pos = new ComboBox<>();
        pos.getItems().addAll(open);
        pos.setCellFactory(lv -> cell());
        pos.setButtonCell(cell());
        pos.setValue(open.getFirst());

        VBox targets = new VBox();
        targets.getStyleClass().add("target-list");
        ToggleGroup tg = new ToggleGroup();
        Runnable fill = () -> {
            targets.getChildren().clear();
            OrderPosition p = pos.getValue();
            String fam = p.getDId() != null && p.getDId().length() >= 7 ? p.getDId().substring(0, 7) : "";
            List<EquipmentEntry> match = live.equipment().stream().filter(e -> e.family().equals(fam)).toList();
            RadioButton all = new RadioButton();
            all.setUserData("ALL");
            all.setToggleGroup(tg);
            all.setSelected(true);
            HBox icons = new HBox(4);
            for (EquipmentEntry e : match) icons.getChildren().add(Icons.tile(e.dId(), live.stationStatus(e.dLoc()), 26, e.dLoc() + " · " + e.model()));
            targets.getChildren().add(targetRow(all, icons, "All (" + match.size() + ")", "First station to start takes it", "#88C0D0"));
            for (EquipmentEntry e : match) {
                String st = live.stationStatus(e.dLoc());
                RadioButton rb = new RadioButton();
                rb.setUserData(e.dLoc());
                rb.setToggleGroup(tg);
                StationInfo si = live.station(e.dLoc());
                String text = "Busy".equals(st) && si != null ? "Busy · " + si.busyOrderNo() : st;
                targets.getChildren().add(targetRow(rb, Icons.tile(e.dId(), st, 30, e.dLoc() + " · " + e.model() + " · " + e.bay()),
                        e.dLoc(), text, Ui.statusColor(st)));
            }
            if (match.isEmpty()) targets.getChildren().add(Ui.muted("No configured equipment for " + p.getDId() + " — the order is offered to every station of this type."));
        };
        pos.setOnAction(e -> fill.run());
        fill.run();

        Label note = Ui.muted("The position appears as New on the selected stations. The first station that starts it takes it into work; "
                + "NETMAN rejects the others and they hide the order.");
        note.setWrapText(true);
        GridPane g = new GridPane();
        g.setHgap(12);
        g.setVgap(12);
        g.add(new Label("Order:"), 0, 0);
        g.add(new Label(order.getOrderNo() + " · " + Ui.nz(order.getVehicleModel()) + " · " + Ui.nz(order.getLicensePlate())), 1, 0);
        g.add(new Label("Position:"), 0, 1);
        g.add(pos, 1, 1);
        VBox content = new VBox(14, g, Ui.section("Target equipment"), targets, note);
        content.setPadding(new Insets(14));
        d.getDialogPane().setContent(content);

        d.showAndWait().filter(b -> b == ButtonType.OK).ifPresent(b -> {
            String target = tg.getSelectedToggle() == null ? "ALL" : (String) tg.getSelectedToggle().getUserData();
            OrderPosition p = pos.getValue();
            live.service().startOrderOnEquipment(order.getOrderNo(), p.getPositionNumber(), target)
                    .thenAccept(r -> Platform.runLater(() -> {
                        notifier.success("Order " + order.getOrderNo() + " sent",
                                Icons.name(p.getDId()) + " · pos " + p.getPositionNumber() + " → " + ("ALL".equals(target) ? "all matching stations" : target));
                        live.refreshOrders();
                    }))
                    .exceptionally(ex -> {
                        Platform.runLater(() -> notifier.error("Not sent", ex.getCause() != null ? ex.getCause().getMessage() : ex.getMessage()));
                        return null;
                    });
        });
    }

    private static HBox targetRow(RadioButton rb, javafx.scene.Node icon, String name, String state, String color) {
        Label n = new Label(name);
        n.getStyleClass().add("mono");
        n.setMinWidth(110);
        HBox s = new HBox(6, new javafx.scene.shape.Circle(5, javafx.scene.paint.Color.web(color)), new Label(state));
        s.setAlignment(Pos.CENTER_LEFT);
        HBox row = new HBox(12, rb, icon, n, Ui.spacer(), s);
        row.setAlignment(Pos.CENTER_LEFT);
        row.setPadding(new Insets(8, 12, 8, 12));
        row.setMinHeight(48);
        row.getStyleClass().add("target-row");
        row.setOnMouseClicked(e -> rb.setSelected(true));
        return row;
    }

    private static ListCell<OrderPosition> cell() {
        return new ListCell<>() {
            @Override
            protected void updateItem(OrderPosition p, boolean empty) {
                super.updateItem(p, empty);
                if (empty || p == null) { setGraphic(null); setText(null); return; }
                HBox h = new HBox(8, Icons.tile(p.getDId(), p.getStatus() == null ? "New" : p.getStatus().getLabel(), 24),
                        new Label(p.getPositionNumber() + " · " + p.getDId()));
                h.setAlignment(Pos.CENTER_LEFT);
                setGraphic(h);
                setText(null);
            }
        };
    }
}
