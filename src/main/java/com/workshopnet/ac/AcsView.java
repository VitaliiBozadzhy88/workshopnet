package com.workshopnet.ac;

import com.workshopnet.ac.AcCore.*;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;

/**
 * Bosch ACS 863 (R1234yf): colour display with status bar (Wi-Fi / Bluetooth, version, time), main menu
 * icons DATABASE · AUTOMATIC · RECOVER · VACUUM · CHARGE · REFRIGERANT TEST · PRESSURES TEST · MENU · HELP,
 * standby values (refrigerant kg, vessel pressure, PAG / POE / dye), Connected Repair job list,
 * automatic programme set-up, process screen with LP/HP gauges and the soft-key bar ESC · HELP · PAUSE · PRINT · OK.
 */
public class AcsView extends AcScreen {

    enum Page { JOBS, MAIN, DATABASE, PROGRAM, PROCESS, MENU, HELP, RESULT }

    private Page page = Page.JOBS;
    private final HBox softkeys = new HBox(8);

    public AcsView(AcCore core) {
        super(core, "acs");
        build();
        renderVehicle();
        refreshCenter();
    }

    private void build() {
        root.getStyleClass().add("acs-root");
        Label brand = new Label("BOSCH");
        brand.getStyleClass().add("acs-brand");
        brand.setMinWidth(Region.USE_PREF_SIZE);
        Label dev = new Label(core.model + "  ·  " + core.machineRefrigerant);
        dev.getStyleClass().add("acs-device");
        dev.setMinWidth(Region.USE_PREF_SIZE);
        vehicle.getStyleClass().add("acs-vehicle");
        vehicle.setMinWidth(0);
        Label icons = new Label("Wi-Fi ●   BT ●   V 076.026.050");
        icons.getStyleClass().add("acs-status");
        icons.setMinWidth(Region.USE_PREF_SIZE);
        HBox top = new HBox(14, brand, dev, vehicle, grow(), icons, netLabel("acs-net"), techBox(), clock("acs-clock", "HH:mm"));
        top.setAlignment(Pos.CENTER_LEFT);
        top.getStyleClass().add("acs-top");
        Label prompt = new Label();
        prompt.textProperty().bind(core.prompt);
        prompt.getStyleClass().add("acs-prompt");
        prompt.setMaxWidth(Double.MAX_VALUE);
        prompt.setWrapText(true);
        root.setTop(new VBox(top, prompt));
        StackPane st = new StackPane(content, toasts);
        content.setPadding(new Insets(14));
        root.setCenter(st);
        softkeys.getStyleClass().add("acs-softkeys");
        softkeys.setAlignment(Pos.CENTER_LEFT);
        root.setBottom(softkeys);
    }

    private void go(Page pg) {
        if (pg != Page.JOBS && pg != Page.MAIN && pg != Page.MENU && pg != Page.HELP && core.spec == null) { toast("Select a job (Connected Repair) or Database first"); pg = Page.JOBS; }
        page = pg;
        showingOrders = pg == Page.JOBS;
        refreshCenter();
    }

    @Override
    protected void refreshCenter() {
        live.clear();
        Phase ph = core.phase.get();
        if (ph == Phase.RUNNING || ph == Phase.DECISION) page = Page.PROCESS;
        else if (ph == Phase.RESULT) page = Page.RESULT;
        else if (ph == Phase.IDLE && (page != Page.MAIN && page != Page.MENU && page != Page.HELP)) page = Page.JOBS;
        else if (ph == Phase.SETUP && (page == Page.JOBS || page == Page.PROCESS || page == Page.RESULT) && !showingOrders) page = Page.MAIN;
        Node n = switch (page) {
            case JOBS -> panel(ordersTable("Connected Repair · A/C jobs from the DMS", () -> { page = Page.MAIN; showingOrders = false; refreshCenter(); }));
            case MAIN -> main();
            case DATABASE -> scroll(panel(new HBox(30, vehiclePanel(true), database())));
            case PROGRAM -> scroll(panel(new HBox(30, programPanel(), vehiclePanel(false))));
            case PROCESS -> process();
            case MENU -> scroll(panel(new HBox(30, machinePanel(), new VBox(16, printoutPanel(), logPanel()))));
            case HELP -> scroll(panel(help()));
            case RESULT -> scroll(panel(new HBox(30, protocolPanel(), printoutPanel())));
        };
        content.getChildren().setAll(n);
        renderSoftkeys();
    }

    private void renderSoftkeys() {
        softkeys.getChildren().clear();
        Phase ph = core.phase.get();
        softkeys.getChildren().add(key("ESC", "⎋", () -> {
            if (core.busy()) core.abort();
            else if (page == Page.MAIN || page == Page.RESULT) core.cancel();
            else go(core.spec == null ? Page.JOBS : Page.MAIN);
        }));
        softkeys.getChildren().add(key("HELP", "?", () -> go(Page.HELP)));
        softkeys.getChildren().add(key("MENU", "☰", () -> go(Page.MENU)));
        Button pause = key(core.paused.get() ? "PLAY" : "PAUSE", core.paused.get() ? "▶" : "⏸", core::pause);
        pause.setDisable(ph != Phase.RUNNING);
        softkeys.getChildren().add(pause);
        softkeys.getChildren().add(key("PRINT", "⎙", () -> toast("Printout: " + core.printout.size() + " lines sent to the printer")));
        softkeys.getChildren().add(grow());
        Button ok = key(switch (ph) {
            case SETUP -> page == Page.PROGRAM ? "START" : "NEXT";
            case RESULT -> "SEND";
            case DECISION -> "OK";
            default -> "OK";
        }, "✔", () -> {
            if (ph == Phase.SETUP && page != Page.PROGRAM) go(Page.PROGRAM);
            else primary();
        });
        ok.getStyleClass().add("acs-key-ok");
        ok.setDisable(ph == Phase.IDLE || ph == Phase.RUNNING);
        softkeys.getChildren().add(ok);
    }

    private Button key(String t, String icon, Runnable r) {
        Button b = btn(icon + "\n" + t, "acs-key", r);
        b.setMinWidth(86);
        return b;
    }

    private Node main() {
        TilePane tiles = new TilePane(12, 12);
        tiles.setPrefColumns(5);
        tile(tiles, "🗄", "DATABASE", "charge capacity by vehicle model", () -> go(Page.DATABASE));
        tile(tiles, "⟳", "AUTOMATIC", "recover · vacuum · leak test · charge", () -> { core.program("AUTO"); go(Page.PROGRAM); });
        tile(tiles, "⤓", "RECOVER", "recover refrigerant from the A/C", () -> { core.program("RECOVER"); go(Page.PROGRAM); });
        tile(tiles, "◌", "VACUUM", "deep vacuum + vacuum test", () -> { core.program("VACUUM"); go(Page.PROGRAM); });
        tile(tiles, "⤒", "CHARGE", "oil · UV · programmed refrigerant", () -> { core.program("CHARGE"); go(Page.PROGRAM); });
        tile(tiles, "🧪", "REFRIGERANT TEST", "embedded identifier, purity", () -> { core.program("IDENT"); go(Page.PROGRAM); });
        tile(tiles, "◔", "PRESSURES TEST", "LP / HP / vent temperature", () -> { core.program("PERF"); go(Page.PROGRAM); });
        tile(tiles, "☰", "MENU", "tank filling, maintenance, settings", () -> go(Page.MENU));
        tile(tiles, "⇄", "CONNECTED REPAIR", "jobs from the DMS", () -> { showingOrders = true; go(Page.JOBS); });
        tile(tiles, "?", "HELP", "information on this screen", () -> go(Page.HELP));
        VBox standby = new VBox(10, h("Standby"));
        GridPane g = grid();
        g.addRow(0, key("Refrigerant"), value(AcCore.f2(core.tankG / 1000) + " kg"));
        g.addRow(1, key("Vessel pressure"), value(AcCore.f2(AcCore.satPressure(core.ambient) + 0.4) + " bar"));
        g.addRow(2, key("PAG"), value(AcCore.f0(core.pagMl) + " ml"));
        g.addRow(3, key("POE"), value(AcCore.f0(core.poeMl) + " ml"));
        g.addRow(4, key("Dye"), value(AcCore.f0(core.uvMl) + " ml"));
        g.addRow(5, key("Used oil"), value(AcCore.f0(core.usedOilMl) + " ml"));
        standby.getChildren().add(g);
        if (core.spec != null) standby.getChildren().addAll(new Separator(), vehiclePanel(false));
        standby.getStyleClass().add("acs-panel");
        standby.setPrefWidth(470);
        standby.setMinWidth(440);
        Label t = h("Main Menu");
        VBox left = new VBox(14, t, tiles);
        HBox.setHgrow(left, Priority.ALWAYS);
        return scroll(new HBox(16, left, standby));
    }

    private void tile(TilePane tp, String icon, String title, String sub, Runnable r) {
        Label i = new Label(icon);
        i.getStyleClass().add("acs-tile-icon");
        Label t = new Label(title);
        t.getStyleClass().add("acs-tile-title");
        Label s = new Label(sub);
        s.getStyleClass().add("acs-tile-sub");
        s.setWrapText(true);
        VBox v = new VBox(6, i, t, s);
        v.setAlignment(Pos.TOP_CENTER);
        v.getStyleClass().add("acs-tile");
        v.setPrefSize(178, 140);
        v.setOnMouseClicked(e -> r.run());
        tp.getChildren().add(v);
    }

    private Node database() {
        VBox v = new VBox(10, h("Database · R1234yf quantities"));
        GridPane g = grid();
        g.addRow(0, th("Make / model"), th("Refrigerant"), th("Oil"));
        String[][] rows = {{"VW Golf 8", "500 g"}, {"VW Polo VI", "420 g"}, {"Ford Galaxy III", "680 g"}, {"Mercedes A-Class W177", "480 g"},
                {"BMW 7 Series G11", "750 g"}, {"Opel Astra L", "500 g"}, {"Renault Mégane IV", "500 g"}, {"Toyota RAV4 Hybrid", "450 g"}};
        int r = 1;
        for (String[] x : rows) {
            Button b = btn("use", "acs-ghost", () -> core.setCharge(Integer.parseInt(x[1].replace(" g", ""))));
            g.addRow(r++, td(x[0]), td(x[1]), key(x[0].contains("Hybrid") ? "POE" : "PAG 46"), b);
        }
        v.getChildren().addAll(g, key("Values from the unit database (charge capacity by vehicle model). Always compare with the sticker in the engine compartment."));
        return v;
    }

    private Node process() {
        VBox left = new VBox(14, currentStep(), gauges(Color.web("#3a4652"), Color.WHITE, Color.web("#1d2b39"), 210));
        left.getStyleClass().add("acs-panel");
        left.setPrefWidth(560);
        VBox right = new VBox(14, h("Automatic sequence"), stepList());
        right.getStyleClass().add("acs-panel");
        HBox.setHgrow(right, Priority.ALWAYS);
        VBox v = new VBox(14, new HBox(14, left, right));
        if (core.decision.get() != Decision.NONE) v.getChildren().add(0, decisionPanel());
        if (core.current.get() == Step.PERF || core.runs.get(Step.PERF).state == StepState.FAILED) v.getChildren().add(panel(perfPanel()));
        v.getChildren().add(panel(logPanel()));
        return scroll(v);
    }

    private Node help() {
        VBox v = new VBox(8, h("Help"));
        for (String s : new String[]{
                "DATABASE — select the vehicle, the refrigerant quantity is taken over; compare with the sticker.",
                "AUTOMATIC — refrigerant test, recovery (Deep Recovery up to 99 %), pressure rise, used oil, vacuum, vacuum test, oil / UV injection, charge, hose clearing, pressures test.",
                "RECOVER / VACUUM / CHARGE — single functions; all other steps are deselected.",
                "REFRIGERANT TEST — embedded identifier: purity must be ≥ 95 %, otherwise recovery is blocked.",
                "Leak found — N₂H₂ forming-gas test / UV lamp, repair, then vacuum and leak test are repeated.",
                "Hybrid / electric vehicles — POE oil only, no UV dye.",
                "Keys: OK / Enter = next, PAUSE = Space / F2, ESC = stop. MENU: tank filling and maintenance (vacuum pump oil 60 h, filter 150 kg)."}) {
            Label l = td("•  " + s);
            l.setWrapText(true);
            v.getChildren().add(l);
        }
        return v;
    }

    private Node panel(Node n) {
        VBox v = new VBox(n);
        v.getStyleClass().add("acs-panel");
        VBox.setVgrow(n, Priority.ALWAYS);
        return v;
    }
}
