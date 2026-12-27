package com.workshopnet.ui.controllers;

import com.workshopnet.model.*;
import com.workshopnet.ui.*;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;

import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;

/** Vehicle & order lookup by VIN, licence plate, order number, owner or customer reference. */
public class VehicleLookupController {

    private final LiveData live;
    private final Notifier notifier;
    private final Navigator nav;
    private final VBox view = new VBox(15);
    private final ComboBox<String> mode = new ComboBox<>();
    private final TextField query = new TextField();
    private final VBox resultBox = new VBox(12);
    private final StackPane result = Loading.wrap(resultBox);
    private final Button search = new Button("Search");

    public VehicleLookupController(LiveData live, Notifier notifier, Navigator nav) {
        this.live = live;
        this.notifier = notifier;
        this.nav = nav;
        build();
    }

    private void build() {
        view.setPadding(new Insets(5));
        mode.getItems().addAll("VIN", "License Plate", "Order Number", "Owner Name", "Customer Ref");
        mode.setValue("VIN");
        mode.setPrefWidth(180);
        query.setPromptText("e.g. WVWZZ1J1ZWV041186");
        mode.setOnAction(e -> query.setPromptText(switch (mode.getValue()) {
            case "License Plate" -> "e.g. AA BB 1111";
            case "Order Number" -> "e.g. 20210101";
            case "Owner Name" -> "e.g. Johann Maier";
            case "Customer Ref" -> "e.g. 10002";
            default -> "e.g. WVWZZ1J1ZWV041186";
        }));
        HBox.setHgrow(query, Priority.ALWAYS);
        search.getStyleClass().add("accent");
        search.setMinWidth(120);
        search.setOnAction(e -> search());
        query.setOnAction(e -> search());
        HBox bar = new HBox(10, mode, query, search);
        bar.setAlignment(Pos.CENTER_LEFT);
        VBox searchPanel = Ui.panel(bar);

        resultBox.getChildren().add(hint("Search for a vehicle to see its full file: specification, equipment, customer, comments, ownership, all orders, results and timeline."));
        result.setMinHeight(220);
        VBox.setVgrow(result, Priority.ALWAYS);
        view.getChildren().addAll(Ui.title("Vehicle & Order Lookup"), searchPanel, result);
    }

    private static Node hint(String text) {
        VBox box = Ui.panel(Ui.muted(text));
        box.setPadding(new Insets(16));
        return box;
    }

    private void search() {
        String q = query.getText() == null ? "" : query.getText().trim();
        if (q.isEmpty()) return;
        Loading.button(search, true);
        Loading.set(result, true, "Searching NETMAN for \"" + q + "\"…");
        CompletableFuture<List<Order>> f;
        if (!live.service().isConnected()) {
            f = CompletableFuture.completedFuture(local(q));
        } else {
            f = switch (mode.getValue()) {
                case "VIN" -> live.service().ordersForVin(q);
                case "License Plate" -> live.service().searchByPlate(q);
                default -> live.service().searchRemote(q);
            };
        }
        live.track(f.exceptionally(ex -> local(q))).thenAccept(list -> Platform.runLater(() -> found(list.isEmpty() ? local(q) : list, q)));
    }

    private List<Order> local(String q) {
        try { return live.service().searchOrders(q); } catch (Exception e) { return List.of(); }
    }

    /** One vehicle → its dossier; several (owner / customer search) → pick a vehicle first. */
    private void found(List<Order> orders, String q) {
        Loading.button(search, false);
        resultBox.getChildren().clear();
        if (orders.isEmpty()) {
            Loading.set(result, false, null);
            resultBox.getChildren().add(hint("No vehicle or order found for \"" + q + "\"."));
            return;
        }
        Map<String, List<Order>> byVin = orders.stream().filter(o -> o.getVehicleRef() != null)
                .collect(Collectors.groupingBy(Order::getVehicleRef, LinkedHashMap::new, Collectors.toList()));
        if (byVin.size() > 1) {
            Loading.set(result, false, null);
            FlowPane cards = new FlowPane(12, 12);
            for (var e : byVin.entrySet()) {
                Order o = e.getValue().getFirst();
                Button card = new Button();
                VBox txt = new VBox(2, new Label(Ui.nz(o.getVehicleModel())), Ui.muted(Ui.nz(o.getLicensePlate()) + " · " + e.getKey()),
                        Ui.muted(Ui.nz(o.getOwnerName()) + " · " + e.getValue().size() + " order(s)"));
                HBox h = new HBox(10, Icons.tile("AWNTXCM000", null, 40, e.getKey()), txt);
                h.setAlignment(Pos.CENTER_LEFT);
                card.setGraphic(h);
                card.getStyleClass().add("vehicle-card");
                card.setOnAction(ev -> loadDossier(e.getKey(), o));
                cards.getChildren().add(card);
            }
            resultBox.getChildren().addAll(Ui.section(byVin.size() + " vehicles found — select one"), cards);
            return;
        }
        Order latest = orders.stream().max(Comparator.comparing(o -> o.getDate() == null ? LocalDate.MIN : o.getDate())).orElse(orders.getFirst());
        loadDossier(latest.getVehicleRef(), latest);
    }

    private void loadDossier(String vin, Order latest) {
        Loading.set(result, true, "Loading vehicle " + vin + " — specification, customer, history…");
        live.track(live.service().fetchDossier(null, vin)).whenComplete((d, ex) -> Platform.runLater(() -> {
            Loading.set(result, false, null);
            resultBox.getChildren().clear();
            if (ex != null || d == null) {
                resultBox.getChildren().add(hint("Vehicle file could not be loaded: " + (ex == null ? "no data" : ex.getMessage())));
                return;
            }
            Button newOrder = new Button("New order for this vehicle");
            newOrder.getStyleClass().add("accent");
            newOrder.setOnAction(e -> nav.newOrderFor(latest));
            Button window = new Button("Open in window");
            window.setOnAction(e -> OrderDossierDialog.showVehicle(vin, live, notifier));
            HBox actions = new HBox(8, Ui.spacer(), window, newOrder);
            DossierView dv = new DossierView(live, notifier, no -> OrderDossierDialog.showOrder(no, live, notifier), () -> loadDossier(vin, latest));
            Node content = dv.build(d, false);
            VBox.setVgrow(content, Priority.ALWAYS);
            resultBox.getChildren().addAll(actions, content);
        }));
    }

    public Node getView() { return view; }
}
