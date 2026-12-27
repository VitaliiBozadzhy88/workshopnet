package com.workshopnet.diag;

import com.workshopnet.diag.DiagCore.*;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Hella Gutmann mega macs X: tablet interface in Hella Gutmann blue — left main menu (Home, Vehicle,
 * Diagnosis, Car History, Information, Orders), home screen with function tiles, automatic diagnosis
 * (global scan with the faulty systems and the probable faulty component), system diagnosis with the tabs
 * Fault codes · Parameters · Actuator test · Basic settings · Coding · Service reset · Information,
 * Cyber Security Management and the Car History of every read – delete – read cycle.
 */
public class MegaMacsView extends DiagScreen {

    enum Page { ORDERS, HOME, VEHICLE, GLOBAL, SYSTEM, SERVICE, OBD, HISTORY, INFO, RESULT }

    private Page page = Page.ORDERS;
    private String tab = "Fault codes";
    private final VBox menu = new VBox(4);
    private final Button action = new Button();
    private final Label prompt = new Label();

    public MegaMacsView(DiagCore core) {
        super(core, "mmx", Color.web("#ffffff"), Color.web("#e3e9ef"), Color.web("#5a6b7b"),
                Color.web("#00589c"), Color.web("#f08c00"), Color.web("#2e9e4f"), Color.web("#d7262e"));
        build();
        renderVehicle();
        refreshCenter();
    }

    private void build() {
        root.getStyleClass().add("mmx-root");
        Label brand = new Label("HELLA GUTMANN");
        brand.getStyleClass().add("mmx-brand");
        brand.setMinWidth(Region.USE_PREF_SIZE);
        Label dev = new Label("mega macs X");
        dev.getStyleClass().add("mmx-device");
        dev.setMinWidth(Region.USE_PREF_SIZE);
        vehicle.getStyleClass().add("mmx-vehicle");
        vehicle.setMinWidth(0);
        HBox top = new HBox(14, brand, dev, vehicle, grow(), vciLabel("mmx-vci"), netLabel("mmx-net"), techBox(), clock("mmx-clock", "HH:mm"));
        top.setAlignment(Pos.CENTER_LEFT);
        top.getStyleClass().add("mmx-top");
        root.setTop(top);
        menu.getStyleClass().add("mmx-menu");
        menu.setPrefWidth(118);
        root.setLeft(menu);

        prompt.textProperty().bind(core.prompt);
        prompt.getStyleClass().add("mmx-prompt");
        prompt.setMaxWidth(Double.MAX_VALUE);
        prompt.setWrapText(true);
        HBox.setHgrow(prompt, Priority.ALWAYS);
        action.getStyleClass().add("mmx-primary");
        action.setOnAction(e -> primary());
        action.setMinWidth(Region.USE_PREF_SIZE);
        Button cancel = btn("✕ Cancel", "mmx-ghost", core::cancel);
        cancel.setMinWidth(Region.USE_PREF_SIZE);
        HBox bottom = new HBox(10, prompt, cancel, action);
        bottom.setAlignment(Pos.CENTER_LEFT);
        bottom.getStyleClass().add("mmx-bottom");
        StackPane st = new StackPane(content, toasts);
        VBox.setVgrow(st, Priority.ALWAYS);
        VBox center = new VBox(st, bottom);
        root.setCenter(center);
        content.setPadding(new Insets(18));
        live.clear();
    }

    private void primary() {
        switch (core.phase.get()) {
            case CONNECT -> { core.connect(); page = Page.VEHICLE; }
            case IDENTIFIED -> { core.scan(); page = Page.GLOBAL; }
            case SCANNED -> { if (page == Page.GLOBAL || page == Page.SYSTEM) core.toResult(); else page = Page.GLOBAL; }
            case RESULT -> core.post(null);
            default -> { }
        }
        refreshCenter();
    }

    private void go(Page pg) {
        if (pg != Page.ORDERS && core.phase.get() == Phase.IDLE) { toast("Select a vehicle / work order first"); pg = Page.ORDERS; }
        page = pg;
        showingOrders = pg == Page.ORDERS;
        if (core.phase.get() == Phase.RESULT && pg != Page.RESULT && pg != Page.ORDERS) core.back();
        refreshCenter();
    }

    @Override
    protected void refreshCenter() {
        live.clear();
        if (ordersShown()) page = Page.ORDERS;
        else if (core.phase.get() == Phase.RESULT) page = Page.RESULT;
        else if (page == Page.ORDERS) page = Page.HOME;
        if (core.phase.get() == Phase.SCANNING) page = Page.GLOBAL;
        renderMenu();
        Node n = switch (page) {
            case ORDERS -> ordersTable("Vehicle selection · work orders with diagnosis", () -> { page = Page.HOME; refreshCenter(); });
            case HOME -> home();
            case VEHICLE -> scroll(card(new VBox(20, connectPanel(), vehiclePanel())));
            case GLOBAL -> global();
            case SYSTEM -> system();
            case SERVICE -> scroll(card(new VBox(12, h("Service reset · basic settings · test functions"), servicePanel(null, null))));
            case OBD -> scroll(card(readinessPanel()));
            case HISTORY -> scroll(card(carHistory()));
            case INFO -> scroll(card(info()));
            case RESULT -> scroll(card(protocolPanel()));
        };
        content.getChildren().setAll(n);
        action.setText(switch (core.phase.get()) {
            case IDLE -> "Select vehicle";
            case CONNECT -> "Connect ▶";
            case IDENTIFIED -> "Global scan ▶";
            case SCANNING -> "Scanning…";
            case SCANNED -> page == Page.GLOBAL || page == Page.SYSTEM ? "Finish ▶" : "Global scan result ▶";
            case RESULT -> "Send to DMS ▶";
        });
        action.setDisable(core.phase.get() == Phase.IDLE || core.phase.get() == Phase.SCANNING);
    }

    private void renderMenu() {
        menu.getChildren().clear();
        Map<String, Page> m = new LinkedHashMap<>();
        m.put("⌂\nHome", Page.HOME);
        m.put("🚗\nVehicle", Page.VEHICLE);
        m.put("◎\nDiagnosis", Page.GLOBAL);
        m.put("⚙\nService", Page.SERVICE);
        m.put("🕘\nCar History", Page.HISTORY);
        m.put("ⓘ\nInformation", Page.INFO);
        m.put("☰\nOrders", Page.ORDERS);
        for (var e : m.entrySet()) {
            Button b = btn(e.getKey(), "mmx-menu-btn", () -> go(e.getValue()));
            b.setMaxWidth(Double.MAX_VALUE);
            boolean act = page == e.getValue() || (e.getValue() == Page.GLOBAL && page == Page.SYSTEM);
            if (act) b.getStyleClass().add("mmx-menu-active");
            menu.getChildren().add(b);
        }
        Region s = new Region();
        VBox.setVgrow(s, Priority.ALWAYS);
        Label v = key("SW 72.0\nVCI · BT");
        v.getStyleClass().add("mmx-menu-foot");
        menu.getChildren().addAll(s, v);
    }

    // ------------------------------------------------------------------ pages

    private Node home() {
        TilePane tiles = new TilePane(14, 14);
        tiles.setPrefColumns(4);
        tile(tiles, "🔍", "Vehicle identification", "VIN read automatically from the vehicle", () -> go(Page.VEHICLE));
        tile(tiles, "◎", "Global scan", "All systems in one step · automatic diagnosis", () -> { if (core.scans == 0) core.scan(); go(Page.GLOBAL); });
        tile(tiles, "⚠", "Fault codes", "Read · delete · read, per system", () -> { tab = "Fault codes"; go(Page.SYSTEM); });
        tile(tiles, "∿", "Parameters", "Actual values, graphical", () -> { tab = "Parameters"; go(Page.SYSTEM); });
        tile(tiles, "⚡", "Actuator test", "Activate components", () -> { tab = "Actuator test"; go(Page.SYSTEM); });
        tile(tiles, "⟲", "Service reset", "Service interval, brake pads, battery", () -> go(Page.SERVICE));
        tile(tiles, "⚙", "Basic settings", "Adaptations, calibrations", () -> { tab = "Basic settings"; go(Page.SYSTEM); });
        tile(tiles, "⌨", "Coding", "Variant coding of control units", () -> { tab = "Coding"; go(Page.SYSTEM); });
        tile(tiles, "OBD", "OBD / readiness", "Mode $01 monitors, MIL, OBFCM", () -> go(Page.OBD));
        tile(tiles, "🔒", "Cyber Security Mgmt.", core.csmRequired ? core.secured.get() ? "Gateway unlocked" : "Protected gateway — log in" : "Not required", () -> go(Page.VEHICLE));
        tile(tiles, "🕘", "Car History", "All diagnosis results of this vehicle", () -> go(Page.HISTORY));
        tile(tiles, "ⓘ", "Component location", "Diagnostic socket and components", () -> go(Page.INFO));
        Label h = h("Diagnosis · " + core.make + " " + core.variant);
        return scroll(new VBox(16, h, tiles));
    }

    private void tile(TilePane tp, String icon, String title, String sub, Runnable r) {
        Label i = new Label(icon);
        i.getStyleClass().add("mmx-tile-icon");
        Label t = new Label(title);
        t.getStyleClass().add("mmx-tile-title");
        Label s = new Label(sub);
        s.getStyleClass().add("mmx-tile-sub");
        s.setWrapText(true);
        VBox v = new VBox(6, i, t, s);
        v.getStyleClass().add("mmx-tile");
        v.setPrefSize(230, 140);
        v.setOnMouseClicked(e -> r.run());
        tp.getChildren().add(v);
    }

    /** Automatic diagnosis: global scan list + faulty systems with the probable faulty component. */
    private Node global() {
        TableView<Unit> sys = systemTable(() -> { tab = "Fault codes"; go(Page.SYSTEM); });
        HBox tools = new HBox(10, h(core.scans == 0 ? "Global scan" : "Global scan · " + core.openFaults().size() + " fault code(s)"), grow(),
                btn("Read again", "mmx-ghost", core::scan), btn("Delete all fault codes", "mmx-ghost", () -> core.clear(null)),
                btn("Open system ▶", "mmx-primary", () -> { tab = "Fault codes"; go(Page.SYSTEM); }));
        tools.setAlignment(Pos.CENTER_LEFT);
        VBox left = new VBox(12, tools, scanBar(), sys);
        left.getStyleClass().add("mmx-card");
        HBox.setHgrow(left, Priority.ALWAYS);
        VBox right = new VBox(10, h("Automatic diagnosis"));
        right.getStyleClass().add("mmx-card");
        right.setPrefWidth(430);
        right.setMinWidth(380);
        if (core.phase.get() == Phase.SCANNING || core.scans == 0) right.getChildren().add(key("The global scan queries all control units. Faulty systems and the probable faulty component appear here."));
        else if (core.openFaults().isEmpty()) {
            Label ok = h("✔ No fault codes in any system");
            ok.getStyleClass().add("mmx-ok");
            right.getChildren().add(ok);
        } else {
            for (Fault f : core.openFaults()) {
                Label code = new Label(f.code());
                code.getStyleClass().add("mmx-code");
                code.setMinWidth(Region.USE_PREF_SIZE);
                Label tx = td(f.dtc.text());
                tx.setWrapText(true);
                Label comp = key("Probable faulty component: " + f.dtc.component() + " · " + f.dtc.causes().getFirst());
                comp.setWrapText(true);
                VBox c = new VBox(4, new HBox(8, code, key(f.unit.name() + " · " + f.status.label)), tx, comp);
                c.getStyleClass().add("mmx-fault");
                c.setOnMouseClicked(e -> { core.unit.set(f.unit); core.fault.set(f); tab = "Fault codes"; go(Page.SYSTEM); });
                right.getChildren().add(c);
            }
        }
        right.getChildren().add(new Separator());
        right.getChildren().add(key("Read – delete – read: every scan is documented in the Car History."));
        return new HBox(16, left, scroll(right));
    }

    /** System diagnosis with tabs. */
    private Node system() {
        Unit u = core.unit.get() != null ? core.unit.get() : core.units.isEmpty() ? null : core.units.getFirst();
        if (u == null) return key("No control units");
        ListView<Unit> lv = new ListView<>(javafx.collections.FXCollections.observableArrayList(core.units));
        lv.getStyleClass().add("mmx-syslist");
        lv.setCellFactory(c -> new ListCell<>() {
            @Override
            protected void updateItem(Unit it, boolean empty) {
                super.updateItem(it, empty);
                if (empty || it == null) { setText(null); setGraphic(null); return; }
                int n = core.faultsOf(it).size();
                setText(it.name() + (it.scanned ? n > 0 ? "   ⚠ " + n : "   ✔" : ""));
                getStyleClass().removeAll("mmx-sys-bad");
                if (n > 0 && it.scanned) getStyleClass().add("mmx-sys-bad");
            }
        });
        lv.getSelectionModel().select(u);
        lv.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> { if (b != null && b != core.unit.get()) { core.unit.set(b); core.fault.set(null); refreshCenter(); } });
        lv.setPrefWidth(260);
        HBox tabs = new HBox(2);
        for (String t : new String[]{"Fault codes", "Parameters", "Actuator test", "Basic settings", "Coding", "Service reset", "Information"}) {
            Button b = btn(t, "mmx-tab", () -> { tab = t; refreshCenter(); });
            if (t.equals(tab)) b.getStyleClass().add("mmx-tab-active");
            tabs.getChildren().add(b);
        }
        Node body = switch (tab) {
            case "Parameters" -> liveValues(u, 220);
            case "Actuator test" -> actuatorPanel(u);
            case "Basic settings" -> servicePanel(u, "Adjustments / settings");
            case "Coding" -> codingPanel(u);
            case "Service reset" -> new VBox(12, servicePanel(u, "Service interval reset"), servicePanel(u, "Special functions"));
            case "Information" -> identPanel(u);
            default -> faults(u);
        };
        Label title = h(u.name() + "  ·  address " + u.ecu.address() + "  ·  " + u.ecu.protocol());
        VBox right = new VBox(12, title, tabs, scroll(body));
        VBox.setVgrow(right.getChildren().get(2), Priority.ALWAYS);
        right.getStyleClass().add("mmx-card");
        HBox.setHgrow(right, Priority.ALWAYS);
        VBox left = new VBox(8, h("Systems"), lv);
        VBox.setVgrow(lv, Priority.ALWAYS);
        left.getStyleClass().add("mmx-card");
        return new HBox(16, left, right);
    }

    private Node faults(Unit u) {
        TableView<Fault> t = faultTable(u, false);
        VBox detail = new VBox();
        t.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> { live.clear(); detail.getChildren().setAll(faultDetail(b, true)); });
        Fault sel = core.fault.get() != null && core.fault.get().unit == u && core.fault.get().present ? core.fault.get() : core.faultsOf(u).stream().findFirst().orElse(null);
        if (sel != null) t.getSelectionModel().select(sel);
        detail.getChildren().setAll(faultDetail(sel, true));
        HBox bar = new HBox(10, btn("Read fault codes", "mmx-ghost", core::scan), btn("Delete fault codes", "mmx-ghost", () -> core.clear(u)));
        return new VBox(12, bar, t, detail);
    }

    private Node carHistory() {
        VBox v = new VBox(12, h("Car History · " + core.make + " " + core.variant + " · " + core.vin));
        var d = core.dossier.get();
        if (d != null && d.history() != null) {
            GridPane g = grid();
            g.addRow(0, th("Order"), th("Date"), th("Status"));
            int r = 1;
            for (var o : d.history()) {
                if (r > 8) break;
                g.addRow(r++, td(o.getOrderNo()), td(String.valueOf(o.getDate())), td(String.valueOf(o.getStatus())));
            }
            v.getChildren().addAll(section("Previous workshop visits"), g);
        }
        v.getChildren().add(historyPanel("This diagnosis session"));
        return v;
    }

    private Node info() {
        VBox v = new VBox(12, h("Information · component location"));
        GridPane g = grid();
        int r = 0;
        g.addRow(r++, key("Diagnostic socket"), td(core.obdPosition()));
        g.addRow(r++, key("Battery"), td(core.make.toLowerCase().contains("bmw") ? "luggage compartment, right" : "engine compartment, left"));
        g.addRow(r++, key("Engine control unit"), td("engine compartment, plenum chamber / air filter housing"));
        g.addRow(r++, key("ABS / ESP hydraulic unit"), td("engine compartment, behind the left headlamp"));
        g.addRow(r++, key("Airbag control unit"), td("under the centre console, in front of the gear lever"));
        g.addRow(r++, key("Gateway"), td("behind the instrument panel, left of the steering column"));
        g.addRow(r++, key("Fuses"), td("dashboard, left side panel; engine compartment fuse box"));
        v.getChildren().addAll(g, readinessPanel());
        return v;
    }

    private Node card(Node n) {
        VBox v = new VBox(n);
        v.getStyleClass().add("mmx-card");
        return v;
    }
}
