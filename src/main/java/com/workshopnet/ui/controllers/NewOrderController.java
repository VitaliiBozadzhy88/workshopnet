package com.workshopnet.ui.controllers;

import com.workshopnet.model.*;
import com.workshopnet.ui.*;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.image.ImageView;
import javafx.scene.layout.*;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * New Order: order / vehicle / customer panels, work positions as icon tiles (name in the tooltip),
 * the resulting position list and the target equipment.
 */
public class NewOrderController {

    private static final LinkedHashMap<String, ServiceType[]> CATEGORIES = new LinkedHashMap<>();
    static {
        CATEGORIES.put("Emission", new ServiceType[]{ServiceType.EMISSION_GKAT, ServiceType.EMISSION_GENERIC, ServiceType.EMISSION_UKAT,
                ServiceType.EMISSION_DIESEL, ServiceType.EMISSION_OTTO_OBD, ServiceType.EMISSION_DIESEL_OBD,
                ServiceType.EMISSION_DIESEL_PARTICLE, ServiceType.OBFCM});
        CATEGORIES.put("Brake & Suspension", new ServiceType[]{ServiceType.BRAKE, ServiceType.BRAKE_FLUID, ServiceType.SUSPENSION,
                ServiceType.SIDE_SLIP, ServiceType.TOE_IN_OUT});
        CATEGORIES.put("Wheel & Tyre", new ServiceType[]{ServiceType.WHEEL_ALIGNMENT, ServiceType.WHEEL_BALANCE,
                ServiceType.TYRE_CHECK, ServiceType.TYRE_CHANGE, ServiceType.TYRE_PRESSURE});
        CATEGORIES.put("Oil & Fluids", new ServiceType[]{ServiceType.OIL_CHANGE, ServiceType.ATF});
        CATEGORIES.put("Electrical & Diagnosis", new ServiceType[]{ServiceType.ELECTRICAL, ServiceType.DIAGNOSIS});
        CATEGORIES.put("Measurement", new ServiceType[]{ServiceType.CAR_MEASURING, ServiceType.PLAY_DETECTION,
                ServiceType.POWER_TEST, ServiceType.MOTOR_TEST});
        CATEGORIES.put("Inspection", new ServiceType[]{ServiceType.NOISE_LEVEL, ServiceType.COATING_THICKNESS,
                ServiceType.HEADLIGHT, ServiceType.VISUAL_INSPECTION});
        CATEGORIES.put("Other", new ServiceType[]{ServiceType.AC_SERVICE, ServiceType.VEHICLE_WASH});
    }

    private final LiveData live;
    private final Notifier notifier;
    private final Navigator nav;
    private final VBox view = new VBox(15);

    private final TextField orderNo = field("Auto-generated if empty");
    private final ComboBox<OrderType> orderType = new ComboBox<>();
    private final TextField advisor = field("e.g. LG");
    private final DatePicker date = new DatePicker(LocalDate.now());
    private final TextField vin = field("e.g. WVWZZ1J1ZWV041186");
    private final TextField plate = field("e.g. AA BB 1111");
    private final TextField model = field("e.g. VW Golf");
    private final TextField kba = field("e.g. 0603 419");
    private final TextField emission = field("");
    private final TextField custRef = field("e.g. 10002");
    private final TextField owner = field("e.g. Johann Maier");
    private final TextField address = field("");
    private final TextField phone = field("");
    private final TextField amount = field("e.g. 250.00");

    private final List<ServiceType> selected = new ArrayList<>();
    private final Map<ServiceType, ToggleButton> tiles = new LinkedHashMap<>();
    private final Map<ServiceType, String> categoryOf = new HashMap<>();
    private final FlowPane tilePane = new FlowPane(14, 14);
    private final TextField workSearch = field("Search by name or DId");
    private final ToggleGroup categoryGroup = new ToggleGroup();
    private final VBox positionList = new VBox(4);
    private final Label countLabel = Ui.muted("Positions: 0");
    private final ToggleGroup targetGroup = new ToggleGroup();
    private final RadioButton targetAll = new RadioButton("All matching stations (first to start takes it)");
    private final RadioButton targetOne = new RadioButton("Selected station:");
    private final FlowPane stationPane = new FlowPane(8, 8);
    private final ToggleGroup stationGroup = new ToggleGroup();
    private final CheckBox autoStart = new CheckBox("Send start command after creation");
    private final Label validation = new Label();

    public NewOrderController(LiveData live, Notifier notifier, Navigator nav) {
        this.live = live;
        this.notifier = notifier;
        this.nav = nav;
        build();
        live.onStations(Ui.whenShown(view, this::refreshStations));
    }

    private static TextField field(String prompt) {
        TextField t = new TextField();
        t.setPromptText(prompt);
        return t;
    }

    private void build() {
        view.setPadding(new Insets(5));
        orderType.getItems().addAll(OrderType.values());
        orderType.setValue(OrderType.NORMAL);
        orderType.setConverter(new javafx.util.StringConverter<>() {
            @Override public String toString(OrderType t) { return Ui.typeWord(t); }
            @Override public OrderType fromString(String s) { return OrderType.NORMAL; }
        });
        orderType.setMaxWidth(Double.MAX_VALUE);
        date.setMaxWidth(Double.MAX_VALUE);

        Button lookup = new Button("Look up");
        lookup.setMinWidth(Region.USE_PREF_SIZE);
        lookup.setOnAction(e -> lookupVin());
        HBox vinRow = new HBox(6, vin, lookup);
        HBox.setHgrow(vin, Priority.ALWAYS);

        HBox top = new HBox(15,
                form("Order Information", new String[]{"Order Number", "Order Type", "Service Advisor", "Date", "Amount (gross)"},
                        orderNo, orderType, advisor, date, amount),
                form("Vehicle Information", new String[]{"VIN", "License Plate", "Vehicle Model", "KBA Code", "Emission Code"},
                        vinRow, plate, model, kba, emission),
                form("Customer Information", new String[]{"Customer Ref", "Owner Name", "Address", "Phone"},
                        custRef, owner, address, phone));
        top.getChildren().forEach(n -> HBox.setHgrow(n, Priority.ALWAYS));

        // --- works picker
        FlowPane cats = new FlowPane(6, 6);
        cats.getStyleClass().add("chips");
        ToggleButton allChip = chip("All");
        allChip.setSelected(true);
        cats.getChildren().add(allChip);
        for (Map.Entry<String, ServiceType[]> c : CATEGORIES.entrySet()) {
            cats.getChildren().add(chip(c.getKey()));
            for (ServiceType st : c.getValue()) categoryOf.put(st, c.getKey());
        }
        categoryGroup.selectedToggleProperty().addListener((o, a, b) -> { if (b == null) a.setSelected(true); else filterTiles(); });
        workSearch.textProperty().addListener((o, a, b) -> filterTiles());
        workSearch.setPrefWidth(240);

        for (ServiceType[] arr : CATEGORIES.values()) {
            for (ServiceType st : arr) {
                ToggleButton t = new ToggleButton();
                ImageView iv = new ImageView(Icons.image(st.getDId()));
                iv.setFitWidth(36);
                iv.setFitHeight(36);
                Label check = new Label("✓");
                check.getStyleClass().add("tile-check");
                StackPane.setAlignment(check, Pos.TOP_RIGHT);
                check.visibleProperty().bind(t.selectedProperty());
                t.setGraphic(new StackPane(iv, check));
                t.getStyleClass().add("work-tile");
                t.setTooltip(Ui.tip(st.getLabel() + "\n" + st.getDId() + " · position " + st.getDefaultPosition()));
                t.setAccessibleText(st.getLabel());
                t.selectedProperty().addListener((o, a, b) -> {
                    if (b && !selected.contains(st)) selected.add(st);
                    if (!b) selected.remove(st);
                    updatePositions();
                });
                tiles.put(st, t);
            }
        }
        tilePane.setPadding(new Insets(6, 2, 6, 2));
        tilePane.getChildren().addAll(tiles.values());

        HBox worksHead = new HBox(10, Ui.section("Work Positions"), Ui.muted("hover an icon for its name · click to add"), Ui.spacer(), workSearch);
        worksHead.setAlignment(Pos.CENTER_LEFT);
        VBox works = Ui.panel(worksHead, cats, tilePane);
        HBox.setHgrow(works, Priority.ALWAYS);

        // --- summary
        targetAll.setToggleGroup(targetGroup);
        targetOne.setToggleGroup(targetGroup);
        targetAll.setSelected(true);
        stationPane.setPadding(new Insets(0, 0, 0, 24));
        stationGroup.selectedToggleProperty().addListener((o, a, b) -> { if (b != null) targetOne.setSelected(true); });
        Button clear = new Button("Clear Form");
        clear.setOnAction(e -> clearForm());
        Button saveLocal = new Button("Save Locally");
        saveLocal.setOnAction(e -> saveOrder(false));
        Button send = new Button("Create & Send to Workshop-Net");
        send.getStyleClass().add("accent");
        send.setMaxWidth(Double.MAX_VALUE);
        send.setStyle("-fx-font-size: 14px;");
        send.setOnAction(e -> saveOrder(true));
        validation.getStyleClass().add("validation");
        validation.setWrapText(true);
        VBox summary = Ui.panel(new HBox(10, Ui.section("Order Positions"), Ui.spacer(), countLabel), positionList,
                new Separator(), Ui.section("Target Equipment"), targetAll, targetOne, stationPane, autoStart,
                new Separator(), validation, new HBox(8, clear, saveLocal), send);
        summary.setPrefWidth(380);
        summary.setMinWidth(360);
        summary.setMaxWidth(400);

        HBox bottom = new HBox(15, works, summary);
        bottom.setAlignment(Pos.TOP_LEFT);

        view.getChildren().addAll(new HBox(15, Ui.title("Create New Order"), Ui.spacer()), top, bottom);
        updatePositions();
        refreshStations();
    }

    private ToggleButton chip(String text) {
        ToggleButton b = new ToggleButton(text);
        b.setToggleGroup(categoryGroup);
        b.setUserData(text);
        b.getStyleClass().add("chip");
        return b;
    }

    private VBox form(String title, String[] labels, Node... fields) {
        GridPane g = new GridPane();
        g.setHgap(12);
        g.setVgap(10);
        ColumnConstraints c1 = new ColumnConstraints(110);
        ColumnConstraints c2 = new ColumnConstraints();
        c2.setHgrow(Priority.ALWAYS);
        g.getColumnConstraints().addAll(c1, c2);
        for (int i = 0; i < labels.length; i++) {
            Label l = new Label(labels[i]);
            l.getStyleClass().add("muted");
            g.add(l, 0, i);
            g.add(fields[i], 1, i);
            if (fields[i] instanceof Region r) r.setMaxWidth(Double.MAX_VALUE);
        }
        VBox p = Ui.panel(Ui.section(title), g);
        p.setPrefWidth(360);
        return p;
    }

    private void filterTiles() {
        String cat = categoryGroup.getSelectedToggle() == null ? "All" : (String) categoryGroup.getSelectedToggle().getUserData();
        String q = workSearch.getText() == null ? "" : workSearch.getText().trim().toLowerCase(Locale.ROOT);
        tilePane.getChildren().clear();
        tiles.forEach((st, t) -> {
            boolean catOk = "All".equals(cat) || cat.equals(categoryOf.get(st));
            boolean qOk = q.isEmpty() || st.getLabel().toLowerCase(Locale.ROOT).contains(q) || st.getDId().toLowerCase(Locale.ROOT).contains(q);
            if (catOk && qOk) tilePane.getChildren().add(t);
        });
    }

    private void updatePositions() {
        positionList.getChildren().clear();
        List<ServiceType> sorted = new ArrayList<>(selected);
        sorted.sort(Comparator.comparingInt(ServiceType::getDefaultPosition));
        for (ServiceType st : sorted) {
            Label pos = new Label(String.valueOf(st.getDefaultPosition()));
            pos.getStyleClass().add("muted");
            pos.setMinWidth(36);
            Label did = new Label(st.getDId());
            did.getStyleClass().add("mono");
            Button x = new Button("×");
            x.getStyleClass().add("small");
            x.setAccessibleText("Remove " + st.getLabel());
            x.setOnAction(e -> tiles.get(st).setSelected(false));
            HBox row = new HBox(10, Icons.tile(st.getDId(), "New", 30), pos, did, Ui.spacer(), x);
            row.setAlignment(Pos.CENTER_LEFT);
            row.setMinHeight(42);
            row.getStyleClass().add("pos-row");
            positionList.getChildren().add(row);
        }
        if (sorted.isEmpty()) positionList.getChildren().add(Ui.muted("No services selected"));
        countLabel.setText("Positions: " + sorted.size());
        refreshStations();
    }

    /** Stations that can do at least one selected work, as icon toggles (name and state in the tooltip). */
    private void refreshStations() {
        Object prev = stationGroup.getSelectedToggle() == null ? null : stationGroup.getSelectedToggle().getUserData();
        stationPane.getChildren().clear();
        Set<String> fams = new HashSet<>();
        for (ServiceType st : selected) fams.add(st.getDId().substring(0, 7));
        for (EquipmentEntry e : live.equipment()) {
            if (!fams.isEmpty() && !fams.contains(e.family())) continue;
            String st = live.stationStatus(e.dLoc());
            ToggleButton b = new ToggleButton();
            b.setGraphic(Icons.tile(e.dId(), st, 36, e.dLoc() + " · " + e.model() + " · " + e.bay() + " · " + st));
            b.setUserData(e.dLoc());
            b.setToggleGroup(stationGroup);
            b.getStyleClass().add("station-toggle");
            if (e.dLoc().equals(prev)) b.setSelected(true);
            stationPane.getChildren().add(b);
        }
        if (stationPane.getChildren().isEmpty()) stationPane.getChildren().add(Ui.muted("No matching equipment configured"));
    }

    private void lookupVin() {
        String v = vin.getText() == null ? "" : vin.getText().trim();
        if (v.isEmpty()) { validation.setText("Enter a VIN to look up."); return; }
        if (!live.service().isConnected()) { validation.setText("Not connected to NETMAN."); return; }
        live.service().ordersForVin(v).thenAccept(list -> Platform.runLater(() -> {
            if (list.isEmpty()) { validation.setText("VIN not found in NETMAN."); return; }
            prefill(list.getFirst());
            validation.setText("");
            notifier.info("Vehicle found", Ui.nz(list.getFirst().getVehicleModel()) + " · " + Ui.nz(list.getFirst().getLicensePlate()));
        })).exceptionally(ex -> {
            Platform.runLater(() -> validation.setText("VIN not found in NETMAN."));
            return null;
        });
    }

    /** Fills the vehicle and customer fields from an existing order of the same vehicle. */
    public void prefill(Order o) {
        if (o == null) return;
        vin.setText(Ui.nz(o.getVehicleRef()));
        plate.setText(Ui.nz(o.getLicensePlate()));
        model.setText(Ui.nz(o.getVehicleModel()));
        owner.setText(Ui.nz(o.getOwnerName()));
        custRef.setText(Ui.nz(o.getCustomerRef()));
        if (advisor.getText().isBlank()) advisor.setText(Ui.nz(o.getServiceAdvisor()));
    }

    private void saveOrder(boolean send) {
        validation.setText("");
        if (vin.getText() == null || vin.getText().isBlank()) { validation.setText("VIN is required."); return; }
        if (selected.isEmpty()) { validation.setText("Select at least one work position."); return; }
        ConnectionConfig cfg = live.service().getConfig();
        String no = orderNo.getText() == null || orderNo.getText().isBlank()
                ? LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss")) : orderNo.getText().trim();
        Order order = new Order(no, cfg.getBrandId(), cfg.getCountryCode(), cfg.getDealer());
        order.setOrderType(orderType.getValue());
        order.setDate(date.getValue() != null ? date.getValue() : LocalDate.now());
        order.setServiceAdvisor(blank(advisor.getText()));
        order.setVehicleRef(vin.getText().trim());
        order.setLicensePlate(blank(plate.getText()));
        order.setVehicleModel(blank(model.getText()));
        order.setKbaCode(blank(kba.getText()));
        order.setEmissionCode(blank(emission.getText()));
        order.setOwnerName(blank(owner.getText()));
        order.setCustomerRef(blank(custRef.getText()));
        try {
            double a = amount.getText() == null || amount.getText().isBlank() ? 0 : Double.parseDouble(amount.getText().trim().replace(',', '.'));
            OrderValue ov = new OrderValue();
            ov.setGrossAmount(a);
            order.setOrderValue(ov);
        } catch (NumberFormatException e) {
            validation.setText("Amount must be a number.");
            return;
        }
        List<ServiceType> sorted = new ArrayList<>(selected);
        sorted.sort(Comparator.comparingInt(ServiceType::getDefaultPosition));
        for (ServiceType st : sorted) order.addPosition(new OrderPosition(st.getDefaultPosition(), st));

        String target = targetOne.isSelected() && stationGroup.getSelectedToggle() != null
                ? (String) stationGroup.getSelectedToggle().getUserData() : null;

        if (!send) {
            try {
                live.service().saveLocal(order);
                notifier.success("Order " + no + " saved locally", sorted.size() + " position(s) · not sent to Workshop-Net");
                live.refreshOrders();
                clearForm();
            } catch (Exception e) {
                notifier.error("Not saved", e.getMessage());
            }
            return;
        }
        if (!live.service().isConnected()) {
            validation.setText("Not connected to NETMAN — use Save Locally or connect first.");
            return;
        }
        live.service().createAndSendOrder(order, target).thenAccept(r -> Platform.runLater(() -> {
            notifier.success("Order " + no + " created", sorted.size() + " position(s) · "
                    + (target == null ? "offered to all matching stations" : "sent to " + target));
            if (autoStart.isSelected() && target != null) {
                for (OrderPosition p : order.getPositions()) live.service().startOrderOnEquipment(no, p.getPositionNumber(), target);
            }
            live.refreshOrders();
            clearForm();
            nav.showOrder(no);
        })).exceptionally(ex -> {
            Platform.runLater(() -> notifier.error("Order not created", ex.getCause() != null ? ex.getCause().getMessage() : ex.getMessage()));
            return null;
        });
    }

    private static String blank(String s) { return s == null || s.isBlank() ? null : s.trim(); }

    private void clearForm() {
        for (TextField f : List.of(orderNo, advisor, vin, plate, model, kba, emission, custRef, owner, address, phone, amount)) f.clear();
        orderType.setValue(OrderType.NORMAL);
        date.setValue(LocalDate.now());
        new ArrayList<>(selected).forEach(st -> tiles.get(st).setSelected(false));
        targetAll.setSelected(true);
        autoStart.setSelected(false);
        validation.setText("");
    }

    public Node getView() { return view; }
}
