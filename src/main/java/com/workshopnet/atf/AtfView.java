package com.workshopnet.atf;

import com.workshopnet.ac.Manometer;
import com.workshopnet.atf.AtfCore.*;
import com.workshopnet.oil.JobSelection;
import com.workshopnet.oil.OilJob;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.css.PseudoClass;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.control.*;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.util.Duration;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * Generic Workshop-Net ATF Unit — 7" colour touch interface of a dialysis-type ATF exchanger:
 * left navigation (Home, Orders, Database, Connection, Service, Unit, History, Help), home tiles
 * (Automatic mode, Dipstick flush, Database, Unit, Empty used tank, Zero cross contamination, History, Manual),
 * transmission database with fluid / capacity / adapters / level-check window, connection schematic with
 * flow direction, programme, service screen with sight glasses, canister scales, inlet / outlet pressure,
 * temperature, flow, balance and gear-selector prompts, level adjustment (ADD / REMOVE), unit page and printout.
 */
public class AtfView {

    enum Page { HOME, ORDERS, DATABASE, CONNECTION, SERVICE, UNIT, HISTORY, HELP, RESULT }

    private final AtfCore core;
    private final BorderPane root = new BorderPane();
    private final StackPane content = new StackPane();
    private final VBox toasts = new VBox(8);
    private final VBox nav = new VBox(4);
    private final Label vehicle = new Label();
    private final Button action = new Button();
    private final List<Runnable> live = new ArrayList<>();
    private Page page = Page.ORDERS;

    public AtfView(AtfCore core) {
        this.core = core;
        core.setNotifier(this::toast);
        toasts.setPickOnBounds(false);
        toasts.setAlignment(Pos.TOP_RIGHT);
        toasts.setPadding(new Insets(12));
        core.tick.addListener((o, a, b) -> { if (b.intValue() % 3 == 0) for (Runnable r : List.copyOf(live)) r.run(); });
        core.rev.addListener((o, a, b) -> refresh());
        build();
        refresh();
    }

    public BorderPane getRoot() { return root; }

    private void build() {
        root.getStyleClass().add("atf-root");
        Label brand = new Label("WorkshopNet");
        brand.getStyleClass().add("atf-brand");
        brand.setMinWidth(Region.USE_PREF_SIZE);
        Label dev = new Label("ATF Unit");
        dev.getStyleClass().add("atf-chip");
        dev.setMinWidth(Region.USE_PREF_SIZE);
        vehicle.getStyleClass().add("atf-vehicle");
        vehicle.setMinWidth(0);
        Label net = new Label();
        net.textProperty().bind(core.status);
        net.getStyleClass().add("atf-net");
        net.setMinWidth(Region.USE_PREF_SIZE);
        core.online.addListener((o, a, b) -> net.pseudoClassStateChanged(PseudoClass.getPseudoClass("off"), !b));
        ComboBox<Technician> tech = new ComboBox<>(FXCollections.observableArrayList(core.technicians));
        tech.valueProperty().bindBidirectional(core.technician);
        tech.setConverter(new javafx.util.StringConverter<>() {
            public String toString(Technician t) { return t == null ? "" : t.name(); }
            public Technician fromString(String s) { return null; }
        });
        Label clock = new Label();
        clock.getStyleClass().add("atf-clock");
        clock.setMinWidth(Region.USE_PREF_SIZE);
        Timeline t = new Timeline(new KeyFrame(Duration.seconds(1), e -> clock.setText(LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm")))));
        t.setCycleCount(Timeline.INDEFINITE);
        t.play();
        clock.setText(LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm")));
        HBox top = new HBox(14, brand, dev, vehicle, grow(), net, tech, clock);
        top.setAlignment(Pos.CENTER_LEFT);
        top.getStyleClass().add("atf-top");
        Label prompt = new Label();
        prompt.textProperty().bind(core.prompt);
        prompt.getStyleClass().add("atf-prompt");
        prompt.setMaxWidth(Double.MAX_VALUE);
        prompt.setWrapText(true);
        root.setTop(new VBox(top, prompt));
        nav.getStyleClass().add("atf-nav");
        nav.setPrefWidth(196);
        root.setLeft(nav);
        action.getStyleClass().add("atf-primary");
        action.setOnAction(e -> primary());
        action.setMinWidth(Region.USE_PREF_SIZE);
        Button pause = btn("⏸ Pause / ▶ Start", "atf-ghost", core::pause);
        Button stop = btn("■ STOP", "atf-stop", () -> { if (core.busy()) core.abort(); else core.cancel(); });
        HBox bar = new HBox(10, stop, pause, grow(), action);
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.getStyleClass().add("atf-bottom");
        StackPane st = new StackPane(content, toasts);
        content.setPadding(new Insets(14));
        VBox center = new VBox(st, bar);
        VBox.setVgrow(st, Priority.ALWAYS);
        root.setCenter(center);
    }

    public boolean handleKey(KeyEvent e) {
        if (e.getTarget() instanceof TextInputControl) return false;
        switch (e.getCode()) {
            case ENTER, F12 -> primary();
            case SPACE, F2 -> core.pause();
            case ESCAPE -> { if (core.busy()) core.abort(); else core.cancel(); }
            case PLUS, ADD -> core.levelAdjust(0.05);
            case MINUS, SUBTRACT -> core.levelAdjust(-0.05);
            default -> { return false; }
        }
        return true;
    }

    private void primary() {
        switch (core.phase.get()) {
            case SETUP -> {
                if (page == Page.DATABASE) go(Page.CONNECTION);
                else if (page == Page.CONNECTION) core.startService();
                else go(Page.DATABASE);
            }
            case DECISION -> {
                switch (core.decision.get()) {
                    case SHIFT -> core.shifted();
                    case PAN -> core.panDone(true);
                    case LEAK -> core.leakFixed();
                    case PRESSURE -> core.pressureFixed();
                    default -> { }
                }
            }
            case RESULT -> core.post(null);
            default -> { }
        }
    }

    private void go(Page p) {
        if ((p == Page.DATABASE || p == Page.CONNECTION || p == Page.SERVICE) && core.box == null) { toast("Select a work order or start without order first"); p = Page.ORDERS; }
        page = p;
        refresh();
    }

    private void refresh() {
        live.clear();
        Phase ph = core.phase.get();
        if (ph == Phase.RUNNING || ph == Phase.DECISION) { if (page != Page.UNIT && page != Page.HELP || core.decision.get() != Decision.NONE) page = Page.SERVICE; }
        if ((core.decision.get() == Decision.FRESH_LOW || core.decision.get() == Decision.USED_FULL || core.decision.get() == Decision.WRONG_FLUID)) page = Page.UNIT;
        if (ph == Phase.RESULT) page = Page.RESULT;
        if (ph == Phase.IDLE && (page == Page.RESULT || page == Page.SERVICE || page == Page.DATABASE || page == Page.CONNECTION)) page = Page.ORDERS;
        if (core.box == null && (page == Page.DATABASE || page == Page.CONNECTION || page == Page.SERVICE)) page = Page.ORDERS;
        vehicle.setText(core.box == null ? "" : (core.job.get() == null ? "NO WORK ORDER" : nz(core.plate)) + "  ·  " + core.make + " " + core.variant + "  ·  " + core.box.code());
        renderNav();
        Node n = switch (page) {
            case HOME -> home();
            case ORDERS -> card(orders());
            case DATABASE -> scroll(card(database()));
            case CONNECTION -> scroll(card(connection()));
            case SERVICE -> service();
            case UNIT -> scroll(card(unit()));
            case HISTORY -> scroll(card(history()));
            case HELP -> scroll(card(help()));
            case RESULT -> scroll(card(result()));
        };
        content.getChildren().setAll(n);
        action.setText(switch (ph) {
            case IDLE -> "Select order";
            case SETUP -> page == Page.CONNECTION ? "▶ START service" : page == Page.DATABASE ? "Connection ▶" : "Database ▶";
            case RUNNING -> "running…";
            case DECISION -> switch (core.decision.get()) {
                case SHIFT -> "✔ Selector in " + core.gear;
                case PAN -> "✔ Pan refitted";
                case LEAK -> "✔ Connection tight";
                case PRESSURE -> "✔ Filter replaced";
                default -> "—";
            };
            case RESULT -> core.job.get() == null ? "Finish" : "Send to DMS ▶";
        });
        action.setDisable(ph == Phase.IDLE || ph == Phase.RUNNING || (ph == Phase.DECISION && action.getText().equals("—")));
    }

    private void renderNav() {
        nav.getChildren().clear();
        Object[][] items = {{"⌂", "Home", Page.HOME}, {"☰", "Orders", Page.ORDERS}, {"🗄", "Database", Page.DATABASE}, {"⇄", "Connection", Page.CONNECTION},
                {"▶", "Service", Page.SERVICE}, {"⛽", "Unit", Page.UNIT}, {"🕘", "History", Page.HISTORY}, {"?", "Manual", Page.HELP}};
        for (Object[] it : items) {
            Page p = (Page) it[2];
            Button b = btn((String) it[1], "atf-nav-btn", () -> go(p));
            b.setMaxWidth(Double.MAX_VALUE);
            b.setAlignment(Pos.CENTER_LEFT);
            if (page == p || (p == Page.SERVICE && page == Page.RESULT)) b.getStyleClass().add("atf-nav-active");
            nav.getChildren().add(b);
        }
        Region s = new Region();
        VBox.setVgrow(s, Priority.ALWAYS);
        Label v = new Label("SW 3.2.1\n" + core.sync.dLoc());
        v.getStyleClass().add("atf-nav-foot");
        nav.getChildren().addAll(s, v);
    }

    // ------------------------------------------------------------------ pages

    private Node home() {
        TilePane tiles = new TilePane(12, 12);
        tiles.setPrefColumns(4);
        tile(tiles, "⟳", "Automatic mode", "cooler-line exchange, level kept constant", () -> { core.setMode(Mode.COOLER); go(Page.DATABASE); });
        tile(tiles, "⇣", "Dipstick flush", "exchange through the dipstick tube", () -> { core.setMode(Mode.DIPSTICK); go(Page.DATABASE); });
        tile(tiles, "⊙", "Fill / check plug", "sealed transmissions without dipstick", () -> { core.setMode(Mode.PLUG); go(Page.DATABASE); });
        tile(tiles, "🗄", "On-board database", "fluid, capacity, adapters, level window", () -> go(Page.DATABASE));
        tile(tiles, "☰", "Work orders", "ATF jobs from the DMS", () -> go(Page.ORDERS));
        tile(tiles, "⛽", "Canisters", "fresh / used ATF, cleaner", () -> go(Page.UNIT));
        tile(tiles, "♻", "Zero cross contamination", "change fluid type, internal flush", () -> { core.changeFluid(); go(Page.UNIT); });
        tile(tiles, "🕘", "Service history", "last services and printouts", () -> go(Page.HISTORY));
        VBox standby = new VBox(10, h("Standby"));
        GridPane g = grid();
        g.addRow(0, key("Fresh canister"), value(AtfCore.f1(core.freshL) + " l"));
        g.addRow(1, key("Fluid"), td(core.freshFluid));
        g.addRow(2, key("Used tank"), value(AtfCore.f1(core.usedL) + " / 25 l"));
        g.addRow(3, key("Cleaner bottles"), value(AtfCore.f0(core.cleanerBottles)));
        g.addRow(4, key("Services"), value(String.valueOf(core.services)));
        standby.getChildren().add(g);
        standby.getStyleClass().add("atf-card");
        standby.setPrefWidth(380);
        VBox left = new VBox(14, h("Main menu"), tiles);
        HBox.setHgrow(left, Priority.ALWAYS);
        return scroll(new HBox(16, left, standby));
    }

    private void tile(TilePane tp, String icon, String title, String sub, Runnable r) {
        Label i = new Label(icon);
        i.getStyleClass().add("atf-tile-icon");
        Label t = new Label(title);
        t.getStyleClass().add("atf-tile-title");
        Label s = new Label(sub);
        s.getStyleClass().add("atf-tile-sub");
        s.setWrapText(true);
        VBox v = new VBox(6, i, t, s);
        v.getStyleClass().add("atf-tile");
        v.setPrefSize(210, 130);
        v.setOnMouseClicked(e -> r.run());
        tp.getChildren().add(v);
    }

    private Node orders() {
        TableView<OilJob> t = new TableView<>(core.jobs);
        t.getStyleClass().add("atf-table");
        JobSelection.keep(t.getSelectionModel(), core.jobs);
        t.getColumns().add(col("Order", OilJob::orderNo, 100));
        t.getColumns().add(col("Job", j -> j.description() == null || j.description().isBlank() ? "ATF" : j.description(), 120));
        t.getColumns().add(col("Licence plate", OilJob::plate, 110));
        t.getColumns().add(col("Vehicle", OilJob::model, 200));
        t.getColumns().add(col("VIN", OilJob::vin, 170));
        t.getColumns().add(col("Customer", OilJob::owner, 170));
        t.getColumns().add(col("Date", OilJob::date, 95));
        t.getColumns().add(col("Status", j -> switch (j.state()) {
            case NEW -> "waiting";
            case MINE -> "on this unit";
            case TAKEN -> "on " + nz(j.takenBy());
            case DONE -> "done (" + nz(j.takenBy()) + ")";
        }, 140));
        t.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        t.setPlaceholder(new Label("No ATF jobs in the work orders"));
        VBox.setVgrow(t, Priority.ALWAYS);
        Button go = btn("Start ATF service ▶", "atf-primary", () -> {
            OilJob j = t.getSelectionModel().getSelectedItem();
            if (j == null) { toast("Select a work order"); return; }
            if (core.select(j)) page = Page.DATABASE;
        });
        t.setRowFactory(tv -> {
            TableRow<OilJob> row = new TableRow<>();
            row.setOnMouseClicked(e -> { if (e.getClickCount() == 2 && !row.isEmpty()) go.fire(); });
            return row;
        });
        HBox bar = new HBox(10, h("Work orders · ATF service"), grow(), btn("Refresh", "atf-ghost", core::refreshNow),
                btn("Without order", "atf-ghost", () -> { core.manual(); page = Page.DATABASE; refresh(); }), go);
        bar.setAlignment(Pos.CENTER_LEFT);
        return new VBox(12, bar, t);
    }

    private Node database() {
        Gearbox b = core.box;
        TableView<Gearbox> t = new TableView<>(FXCollections.observableArrayList(AtfCore.DB));
        t.getStyleClass().add("atf-table");
        t.getColumns().add(gcol("Transmission", Gearbox::code, 190));
        t.getColumns().add(gcol("Type", Gearbox::type, 140));
        t.getColumns().add(gcol("ATF", Gearbox::fluid, 190));
        t.getColumns().add(gcol("Capacity", g -> AtfCore.f1(g.capacity()) + " l", 80));
        t.getColumns().add(gcol("Level check", g -> AtfCore.f0(g.levelTempMin()) + "–" + AtfCore.f0(g.levelTempMax()) + " °C", 100));
        t.getColumns().add(gcol("Adapters", Gearbox::adapters, 190));
        t.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        t.setPrefHeight(330);
        t.getSelectionModel().select(b);
        t.getSelectionModel().selectedItemProperty().addListener((o, x, y) -> { if (y != null && y != core.box) core.setGearbox(y); });
        GridPane g = grid();
        int r = 0;
        g.addRow(r++, key("Vehicle"), td(core.make + " " + core.variant + " · " + core.year));
        g.addRow(r++, key("VIN / mileage"), td(core.vin + " · " + String.format(java.util.Locale.US, "%,d km", core.mileage)));
        g.addRow(r++, key("Transmission"), td(b.code() + " — " + b.type()));
        g.addRow(r++, key("ATF specification"), td(b.fluid()));
        g.addRow(r++, key("Total capacity / sump"), td(AtfCore.f1(b.capacity()) + " l / " + AtfCore.f1(b.sump()) + " l"));
        g.addRow(r++, key("Level check temperature"), td(AtfCore.f0(b.levelTempMin()) + " … " + AtfCore.f0(b.levelTempMax()) + " °C, engine idling, selector P"));
        g.addRow(r++, key("Adapter set"), td(b.adapters()));
        g.addRow(r++, key("Connection point"), td(b.coolerPos()));
        g.addRow(r++, key("Dipstick tube"), td(b.dipstick() ? "yes" : "no — sealed transmission"));
        Label fl = td(core.freshFluid.equals(b.fluid()) ? "✔ Fresh canister matches (" + core.freshFluid + ")" : "✘ Fresh canister holds " + core.freshFluid + " — change fluid (Unit)");
        fl.getStyleClass().add(core.freshFluid.equals(b.fluid()) ? "atf-ok" : "atf-bad");
        g.addRow(r, key("Fluid check"), fl);
        return new VBox(14, h("On-board database · transmission"), g, section("Select transmission"), t);
    }

    private Node connection() {
        VBox left = new VBox(12, h("Connection"));
        ToggleGroup tg = new ToggleGroup();
        HBox modes = new HBox(10);
        for (Mode m : Mode.values()) {
            RadioButton rb = new RadioButton(m.label);
            rb.setToggleGroup(tg);
            rb.setSelected(core.mode == m);
            rb.setMinWidth(Region.USE_PREF_SIZE);
            rb.setOnAction(e -> core.setMode(m));
            modes.getChildren().add(rb);
        }
        Canvas sch = new Canvas(560, 250);
        drawSchematic(sch.getGraphicsContext2D(), sch.getWidth(), sch.getHeight());
        live.add(() -> drawSchematic(sch.getGraphicsContext2D(), sch.getWidth(), sch.getHeight()));
        VBox steps = new VBox(4);
        String[] txt = switch (core.mode) {
            case COOLER -> new String[]{"Locate the cooler lines: " + core.box.coolerPos(), "Disconnect the lines at the best accessible point (collect the drip)",
                    "Fit the adapters of " + core.box.adapters() + " and connect service hoses 1 and 2", "Direction does not matter — the unit detects it and switches the valves"};
            case DIPSTICK -> new String[]{"Remove the dipstick", "Set the slide stop about 25 mm longer than the dipstick", "Insert the dip tube hose to the bottom of the pan",
                    "Connect the quick coupler to the black hose"};
            case PLUG -> new String[]{"Vehicle level on the lift", "Open the fill / check plug (collect the overflow)", "Fit the plug adapter of " + core.box.adapters(),
                    "Level check is done at the overflow at " + AtfCore.f0(core.box.levelTempMin()) + "–" + AtfCore.f0(core.box.levelTempMax()) + " °C"};
        };
        int i = 1;
        for (String s : txt) { Label l = td(i++ + ".  " + s); l.setWrapText(true); steps.getChildren().add(l); }
        left.getChildren().addAll(modes, sch, steps);
        left.setPrefWidth(600);
        VBox right = new VBox(10, h("Programme"));
        GridPane g = grid();
        int r = 0;
        for (Step s : Step.values()) {
            CheckBox cb = new CheckBox(s.label);
            cb.setMinWidth(Region.USE_PREF_SIZE);
            cb.setSelected(core.selected.contains(s));
            cb.setDisable(s == Step.CONNECT || s == Step.EXCHANGE);
            cb.selectedProperty().addListener((o, a, b) -> core.toggle(s, b));
            Label info = key(switch (s) {
                case CONNECT -> "always";
                case WARMUP -> "to ≥ 40 °C";
                case CLEAN -> "300 ml cleaner, 15 min, selector cycles";
                case SUMP -> "drain " + AtfCore.f1(core.box.sump()) + " l, filter, refill";
                case EXCHANGE -> AtfCore.f1(core.exchangeVolume()) + " l";
                case LEVEL -> AtfCore.f0(core.box.levelTempMin()) + "–" + AtfCore.f0(core.box.levelTempMax()) + " °C, ±0.10 l";
                case HOSES -> "0.3 l";
            });
            g.addRow(r++, cb, info);
        }
        Slider f = new Slider(1.0, 3.0, core.factor);
        f.setMajorTickUnit(0.5);
        f.setMinorTickCount(4);
        f.setSnapToTicks(true);
        f.setShowTickLabels(true);
        f.setShowTickMarks(true);
        f.setPrefWidth(260);
        f.valueChangingProperty().addListener((o, a, b) -> { if (!b) core.setFactor(f.getValue()); });
        f.setOnMouseReleased(e -> core.setFactor(f.getValue()));
        g.addRow(r++, key("Exchange factor (× capacity)"), new HBox(8, f, value(AtfCore.f1(core.factor) + "×")));
        g.addRow(r++, key("Exchange volume"), value(AtfCore.f1(core.exchangeVolume()) + " l"));
        g.addRow(r++, key("Fresh ATF needed"), value(AtfCore.f1(core.freshNeeded()) + " l  (canister " + AtfCore.f1(core.freshL) + " l)"));
        g.addRow(r, key("Planned time"), value(AtfCore.mmss(core.plannedSeconds()) + " min:s"));
        Label hint = key("Old ATF condition: index " + AtfCore.f0(core.condOld) + (core.condOld > 60 ? " — cleaner recommended" : "")
                + (core.mileage > 150000 ? " · mileage > 150 000 km: filter change recommended" : ""));
        hint.setWrapText(true);
        right.getChildren().addAll(g, hint);
        HBox.setHgrow(right, Priority.ALWAYS);
        return new HBox(30, left, right);
    }

    /** Hydraulic schematic: transmission + cooler, unit with fresh / used canister, flow arrows. */
    private void drawSchematic(GraphicsContext g, double w, double h) {
        g.setFill(Color.web("#f3f6f8"));
        g.fillRect(0, 0, w, h);
        g.setFont(Font.font("Arial", FontWeight.BOLD, 12));
        g.setFill(Color.web("#4b5966"));
        g.fillRoundRect(30, 70, 150, 110, 18, 18);
        g.setFill(Color.WHITE);
        g.fillText("Transmission", 62, 120);
        g.fillText(core.box == null ? "" : core.box.code(), 52, 140);
        g.setFill(Color.web("#90a4b4"));
        g.fillRect(230, 20, 90, 40);
        g.setFill(Color.web("#1d2b39"));
        g.fillText(core.mode == Mode.COOLER ? "ATF cooler" : core.mode == Mode.DIPSTICK ? "Dipstick tube" : "Check plug", 236, 45);
        g.setFill(Color.web("#00897b"));
        g.fillRoundRect(400, 60, 130, 150, 14, 14);
        g.setFill(Color.WHITE);
        g.fillText("ATF Unit", 438, 85);
        double fresh = Math.max(0, Math.min(1, core.freshL / 25)), used = Math.max(0, Math.min(1, core.usedL / 25));
        g.setFill(Color.web("#ffffff33"));
        g.fillRect(415, 100, 40, 95);
        g.fillRect(475, 100, 40, 95);
        g.setFill(Color.web("#e8a23a"));
        g.fillRect(415, 195 - 95 * fresh, 40, 95 * fresh);
        g.setFill(Color.web("#4a2a12"));
        g.fillRect(475, 195 - 95 * used, 40, 95 * used);
        g.setFill(Color.WHITE);
        g.setFont(Font.font("Arial", 10));
        g.fillText("new", 424, 208);
        g.fillText("used", 482, 208);
        boolean on = core.flow > 0.1;
        double off = (core.tick.get() / 4.0) % 20;
        g.setLineWidth(5);
        g.setStroke(Color.web("#e8a23a"));
        g.setLineDashes(on ? 12 : 0, on ? 8 : 0);
        g.setLineDashOffset(-off);
        g.strokeLine(400, 110, 180, 110);
        g.setStroke(Color.web("#5a3a1a"));
        g.setLineDashOffset(off);
        g.strokeLine(180, 150, 400, 150);
        g.setLineDashes();
        g.setStroke(Color.web("#90a4b4"));
        g.setLineWidth(3);
        g.strokeLine(180, 85, 230, 45);
        g.setFill(Color.web("#1d2b39"));
        g.setFont(Font.font("Arial", 11));
        g.fillText("hose 1 → new ATF", 230, 104);
        g.fillText("hose 2 ← used ATF", 230, 168);
        g.fillText(core.flowReversed && core.runs.get(Step.CONNECT).state == StepState.DONE ? "flow reversed → valves switched" : "", 220, 230);
    }

    private Node service() {
        VBox left = new VBox(12);
        left.getStyleClass().add("atf-card");
        left.setPrefWidth(660);
        Label stepName = h("");
        Label big = new Label();
        big.getStyleClass().add("atf-big");
        ProgressBar pb = new ProgressBar();
        pb.setMaxWidth(Double.MAX_VALUE);
        Label time = key("");
        Canvas glasses = new Canvas(330, 150);
        Manometer pin = new Manometer("IN", 0, 10, Color.web("#00897b"), Color.WHITE, Color.web("#1d2b39"), () -> core.pIn);
        Manometer pout = new Manometer("OUT", 0, 10, Color.web("#6d4c41"), Color.WHITE, Color.web("#1d2b39"), () -> core.pOut);
        pin.setPrefSize(150, 150);
        pout.setPrefSize(150, 150);
        GridPane vals = grid();
        Label temp = value(""), flow = value(""), in = value(""), out = value(""), bal = value(""), cond = value(""), gear = value("");
        vals.addRow(0, key("ATF temperature"), temp, key("Flow"), flow);
        vals.addRow(1, key("New ATF in"), in, key("Used ATF out"), out);
        vals.addRow(2, key("Balance in − out"), bal, key("Condition index"), cond);
        vals.addRow(3, key("Selector"), gear, key("Engine"), value(core.engine.get() ? "running" : "off"));
        Runnable u = () -> {
            Step s = core.current.get();
            stepName.setText(s == null ? "Ready" : s.label + (core.paused.get() ? "  (PAUSE)" : ""));
            big.setText(s == null ? "" : switch (s) {
                case CONNECT -> AtfCore.f1(core.pIn) + " bar";
                case WARMUP -> AtfCore.f1(core.tempC) + " °C";
                case CLEAN -> AtfCore.f0(core.cleanerMl) + " ml";
                case SUMP -> AtfCore.f1(core.sumpIn > 0 ? core.sumpIn : core.sumpOut) + " l";
                case EXCHANGE -> AtfCore.f1(core.usedOut) + " / " + AtfCore.f1(core.exchangeVolume()) + " l";
                case LEVEL -> (core.levelDev >= 0 ? "+" : "") + AtfCore.f2(core.levelDev) + " l";
                case HOSES -> "0.3 l";
            });
            pb.setProgress(s == null ? 0 : core.stepProgress);
            time.setText("Step " + AtfCore.mmss(core.stepElapsed()) + " / " + AtfCore.mmss(core.stepLength()) + "  ·  machine time " + AtfCore.mmss(core.machineT)
                    + "  ·  remaining ≈ " + AtfCore.mmss(core.remainingSeconds()));
            temp.setText(AtfCore.f1(core.tempC) + " °C");
            flow.setText(AtfCore.f1(core.flow) + " l/min");
            in.setText(AtfCore.f2(core.newIn) + " l");
            out.setText(AtfCore.f2(core.usedOut) + " l");
            bal.setText((core.balance >= 0 ? "+" : "") + AtfCore.f2(core.balance) + " l");
            bal.pseudoClassStateChanged(PseudoClass.getPseudoClass("bad"), Math.abs(core.balance) > 0.15);
            cond.setText(AtfCore.f0(core.condNow));
            gear.setText(core.gear);
            drawGlasses(glasses.getGraphicsContext2D(), glasses.getWidth(), glasses.getHeight());
            pin.draw();
            pout.draw();
        };
        live.add(u);
        u.run();
        HBox inst = new HBox(14, glasses, pin, pout);
        inst.setAlignment(Pos.CENTER_LEFT);
        left.getChildren().addAll(stepName, big, pb, time, inst, vals, tanks());
        VBox right = new VBox(12);
        right.getStyleClass().add("atf-card");
        HBox.setHgrow(right, Priority.ALWAYS);
        if (core.decision.get() != Decision.NONE) right.getChildren().add(decisionPanel());
        right.getChildren().addAll(h("Programme steps"), stepList(), section("Vehicle on the lift · unit at the cooler lines"), car3d(), section("Service log"), logList(180));
        return scroll(new HBox(14, left, right));
    }

    private final com.workshopnet.wn.CarPanel car3d = new com.workshopnet.wn.CarPanel(560, 320);

    /** Vehicle photo on the lift with the transmission / cooler-line connection and live ATF values. */
    private Node car3d() {
        car3d.vehicle(core.make, core.variant + "|" + core.year, core.vBody, core.vWheelbase, core.vColor, 1);
        car3d.setLift(true);
        car3d.clearMarkers();
        Color teal = Color.web("#00897b"), brown = Color.web("#8d5a2b");
        car3d.marker("GB", "GEARBOX", teal, "Transmission", true);
        car3d.marker("IN", "UNDER_FRONT", teal, "IN", false);
        car3d.marker("OUT", "UNDER_MID", brown, "OUT", false);
        Runnable u = () -> {
            Step st = core.current.get();
            car3d.markerText("GB", (st == null ? "Transmission" : st.label) + " · " + AtfCore.f1(core.tempC) + " °C");
            car3d.markerText("IN", "new ATF " + AtfCore.f2(core.newIn) + " l · " + AtfCore.f1(core.pIn) + " bar");
            car3d.markerText("OUT", "used ATF " + AtfCore.f2(core.usedOut) + " l");
            car3d.markerColor("GB", core.decision.get() != Decision.NONE ? Color.web("#e3201b") : st == null ? Color.web("#9aa7b4") : teal);
        };
        u.run();
        live.add(u);
        car3d.legend("transmission", teal, "fresh ATF in", teal, "used ATF out", brown, "fault", Color.web("#e3201b"));
        return car3d;
    }

    private Node tanks() {
        ProgressBar f = new ProgressBar(core.freshL / 25), u = new ProgressBar(core.usedL / 25);
        f.getStyleClass().add("atf-fresh");
        u.getStyleClass().add("atf-used");
        f.setPrefWidth(200);
        u.setPrefWidth(200);
        Label fl = td(""), ul = td("");
        live.add(() -> {
            double fr = core.freshL - (core.current.get() == Step.EXCHANGE ? core.newIn : 0);
            double us = core.usedL + (core.current.get() == Step.EXCHANGE ? core.usedOut : 0);
            f.setProgress(Math.max(0, fr / 25));
            u.setProgress(Math.min(1, us / 25));
            fl.setText(AtfCore.f1(fr) + " l");
            ul.setText(AtfCore.f1(us) + " l");
        });
        GridPane g = grid();
        g.addRow(0, key("Fresh canister (scale)"), f, fl);
        g.addRow(1, key("Used tank (scale)"), u, ul);
        return g;
    }

    /** Sight glasses: colour from the condition index (new = clear red-amber, used = dark brown). */
    private void drawGlasses(GraphicsContext g, double w, double h) {
        g.setFill(Color.web("#e9eef2"));
        g.fillRect(0, 0, w, h);
        g.setFont(Font.font("Arial", FontWeight.BOLD, 12));
        double[] idx = {4, core.current.get() == Step.EXCHANGE || core.current.get() == Step.CLEAN ? core.condNow : core.condNow};
        String[] names = {"NEW", "USED"};
        for (int k = 0; k < 2; k++) {
            double cx = 80 + k * 170, cy = 70, r = 52;
            g.setFill(Color.web("#56636f"));
            g.fillOval(cx - r - 6, cy - r - 6, 2 * r + 12, 2 * r + 12);
            double c = Math.max(0, Math.min(100, idx[k])) / 100;
            Color col = Color.web("#d9532c").interpolate(Color.web("#2b1408"), c);
            g.setFill(core.flow > 0.1 || k == 0 ? col : Color.web("#cfd8de"));
            g.fillOval(cx - r, cy - r, 2 * r, 2 * r);
            g.setFill(Color.color(1, 1, 1, 0.25));
            g.fillOval(cx - r * 0.6, cy - r * 0.75, r * 0.7, r * 0.35);
            g.setFill(Color.web("#1d2b39"));
            g.fillText(names[k] + "  " + AtfCore.f0(idx[k]), cx - 28, h - 4);
        }
    }

    private Node decisionPanel() {
        VBox v = new VBox(10);
        v.getStyleClass().add("atf-alert");
        switch (core.decision.get()) {
            case SHIFT -> {
                HBox sel = new HBox(8);
                for (String gname : new String[]{"P", "R", "N", "D"}) {
                    Label l = new Label(gname);
                    l.getStyleClass().add(gname.equals(core.gear) ? "atf-gear-on" : "atf-gear");
                    sel.getChildren().add(l);
                }
                v.getChildren().addAll(h("Move the selector to " + core.gear), key("Foot on the brake, engine idling. Hold each position until the next prompt."), sel,
                        btn("✔ Selector in " + core.gear, "atf-primary", core::shifted));
            }
            case PAN -> v.getChildren().addAll(h("Pan / filter change"), td(AtfCore.f1(core.sumpOut) + " l drained. Remove the pan, clean the magnets, replace the filter and the gasket."),
                    new HBox(10, btn("✔ Filter replaced, pan refitted", "atf-primary", () -> core.panDone(true)), btn("Pan cleaned only", "atf-ghost", () -> core.panDone(false))));
            case LEVEL -> {
                Label dev = value((core.levelDev >= 0 ? "+" : "") + AtfCore.f2(core.levelDev) + " l");
                ProgressBar lb = new ProgressBar(Math.max(0, Math.min(1, 0.5 + core.levelDev)));
                lb.setPrefWidth(260);
                v.getChildren().addAll(h("Level check at " + AtfCore.f0(core.tempAtLevel) + " °C"), new HBox(12, key("Deviation"), dev, lb, key("window ±0.10 l")),
                        new HBox(8, btn("ADD 0.10 l", "atf-ghost", () -> core.levelAdjust(0.1)), btn("ADD 0.05 l", "atf-ghost", () -> core.levelAdjust(0.05)),
                                btn("REMOVE 0.05 l", "atf-ghost", () -> core.levelAdjust(-0.05)), btn("REMOVE 0.10 l", "atf-ghost", () -> core.levelAdjust(-0.1))));
            }
            case PRESSURE -> v.getChildren().addAll(h("⚠ Line pressure too high"), td("Restricted transmission filter or cooler. Replace the filter (pan off), then continue."),
                    new HBox(10, btn("✔ Filter replaced — continue", "atf-primary", core::pressureFixed), btn("Stop service", "atf-ghost", core::abort)));
            case LEAK -> v.getChildren().addAll(h("⚠ Balance error — fluid loss"), td("Balance " + AtfCore.f2(core.balance) + " l. Check adapters and couplings for leaks, tighten, clean up."),
                    new HBox(10, btn("✔ Connection tight — continue", "atf-primary", core::leakFixed), btn("Stop service", "atf-ghost", core::abort)));
            default -> v.getChildren().add(td(core.prompt.get()));
        }
        for (Node n : v.getChildren()) if (n instanceof Label l) l.setWrapText(true);
        return v;
    }

    private Node stepList() {
        GridPane g = grid();
        g.setVgap(4);
        int r = 0;
        for (Step s : Step.values()) {
            StepRun run = core.runs.get(s);
            Label i = new Label(switch (run.state) {
                case DONE -> "✔";
                case FAILED -> "✘";
                case RUNNING -> "▶";
                case SKIPPED -> "–";
                case ABORTED -> "■";
                default -> "○";
            });
            i.getStyleClass().addAll("atf-step-icon", switch (run.state) {
                case DONE -> "atf-ok";
                case FAILED, ABORTED -> "atf-bad";
                case RUNNING -> "atf-run";
                default -> "atf-muted";
            });
            Label n = td(s.label);
            if (run.state == StepState.RUNNING) n.getStyleClass().add("atf-run");
            Label res = key(run.state == StepState.RUNNING ? "running…" : run.result);
            res.setWrapText(true);
            res.setMaxWidth(420);
            g.addRow(r++, i, n, res);
        }
        return g;
    }

    private Node logList(double h) {
        ListView<String> lv = new ListView<>(core.log);
        lv.getStyleClass().add("atf-log");
        lv.setPrefHeight(h);
        return lv;
    }

    private Node unit() {
        VBox v = new VBox(14, h("Unit · canisters and maintenance"));
        GridPane g = grid();
        Spinner<Integer> q = new Spinner<>(1, 25, 10, 1);
        q.setPrefWidth(80);
        g.addRow(0, key("Fresh canister"), value(AtfCore.f1(core.freshL) + " / 25 l"), td(core.freshFluid), new HBox(8, q, key("l"), btn("Fill", "atf-ghost", () -> core.fillFresh(q.getValue()))));
        g.addRow(1, key("Used oil tank"), value(AtfCore.f1(core.usedL) + " / 25 l"), td(core.usedL > 18 ? "nearly full" : ""), btn("Empty used oil tank", "atf-ghost", core::emptyUsed));
        g.addRow(2, key("Cleaner bottles (300 ml)"), value(AtfCore.f0(core.cleanerBottles)), td(""), key(""));
        String need = core.box == null ? core.freshFluid : core.box.fluid();
        g.addRow(3, key("Fluid type"), td(core.freshFluid), td(core.box != null && !need.equals(core.freshFluid) ? "vehicle needs " + need : ""),
                btn("Change to " + need + " + zero cross contamination", "atf-ghost", core::changeFluid));
        g.addRow(4, key("Services performed"), value(String.valueOf(core.services)));
        v.getChildren().add(g);
        if (core.decision.get() != Decision.NONE) {
            Label l = td(core.prompt.get());
            l.setWrapText(true);
            VBox a = new VBox(8, h("⚠ Action required before the start"), l);
            a.getStyleClass().add("atf-alert");
            v.getChildren().add(0, a);
        }
        v.getChildren().addAll(section("Manual functions"), new HBox(10, btn("Empty used oil tank", "atf-ghost", core::emptyUsed),
                btn("Zero cross contamination", "atf-ghost", core::changeFluid), btn("Fill canister +5 l", "atf-ghost", () -> core.fillFresh(5))));
        return v;
    }

    private Node history() {
        ListView<String> lv = new ListView<>(core.history);
        lv.getStyleClass().add("atf-log");
        lv.setPrefHeight(220);
        lv.setPlaceholder(new Label("No services in this session"));
        ListView<String> pr = new ListView<>(core.printout);
        pr.getStyleClass().add("atf-paper");
        pr.setPrefSize(380, 400);
        return new VBox(12, h("Service history"), lv, section("Last printout"), pr);
    }

    private Node result() {
        boolean ok = core.passed();
        Label verdict = new Label(ok ? "✔  ATF service OK" : "✘  ATF service NOT OK");
        verdict.getStyleClass().addAll("atf-verdict", ok ? "atf-verdict-ok" : "atf-verdict-bad");
        verdict.setMaxWidth(Double.MAX_VALUE);
        GridPane g = grid();
        int r = 0;
        g.addRow(r++, key("Exchanged"), value(AtfCore.f1(core.usedOut) + " l out / " + AtfCore.f1(core.newIn) + " l in"), key("Exchange rate"), value(AtfCore.f0(core.exchangeRate()) + " %"));
        g.addRow(r++, key("Condition index"), value(AtfCore.f0(core.condOld) + " → " + AtfCore.f0(core.condNow)), key("Level"), value((core.levelDev >= 0 ? "+" : "") + AtfCore.f2(core.levelDev) + " l"));
        g.addRow(r, key("Max. pressure"), value(AtfCore.f1(core.maxP) + " bar"), key("Machine time"), value(AtfCore.mmss(core.machineT)));
        ListView<String> pr = new ListView<>(core.printout);
        pr.getStyleClass().add("atf-paper");
        pr.setPrefSize(380, 420);
        Button send = btn(core.job.get() == null ? "Finish (no work order)" : "Send protocol to DMS", "atf-primary", () -> core.post(null));
        Label next = key("Next: reset the transmission adaptation values with the diagnostic tester and do a test drive.");
        next.setWrapText(true);
        VBox left = new VBox(14, verdict, g, stepList(), next, new HBox(10, send, btn("Discard", "atf-ghost", core::cancel)));
        if (core.job.get() == null) { Label n = new Label("Service without work order — the protocol is not sent to the DMS."); n.getStyleClass().add("atf-bad"); left.getChildren().add(1, n); }
        HBox.setHgrow(left, Priority.ALWAYS);
        return new HBox(24, left, new VBox(8, h("Printout"), pr));
    }

    private Node help() {
        VBox v = new VBox(8, h("On-screen manual"));
        for (String s : new String[]{
                "Before the service: check engine oil and coolant level, battery charger connected for long services.",
                "Database: select the transmission — fluid, capacity, adapters, level-check temperature window.",
                "Connection: cooler lines (automatic mode), dipstick tube or fill / check plug. Flow direction is detected automatically.",
                "Cleaner: 300 ml circulates 15 min with the engine idling; move the selector P → R → N → D when prompted.",
                "Pan / filter: the unit drains the sump, waits for the new filter and refills the drained quantity.",
                "Exchange: used ATF out and new ATF in at the same rate (scales). Balance > 0.15 l stops the unit (leak).",
                "Line pressure > 5 bar stops the unit (restricted filter / cooler).",
                "Level check: inside the temperature window, ADD / REMOVE until the deviation is within ±0.10 l (keys + / −).",
                "After the service: reset the adaptation values with the diagnostic tester and do a test drive.",
                "Keys: Enter = continue / confirm, Space = pause, Esc = stop."}) {
            Label l = td("•  " + s);
            l.setWrapText(true);
            v.getChildren().add(l);
        }
        return v;
    }

    // ------------------------------------------------------------------ helpers

    private Node card(Node n) {
        VBox v = new VBox(n);
        v.getStyleClass().add("atf-card");
        VBox.setVgrow(n, Priority.ALWAYS);
        return v;
    }

    private GridPane grid() {
        GridPane g = new GridPane();
        g.setHgap(16);
        g.setVgap(6);
        return g;
    }

    private Region grow() {
        Region r = new Region();
        HBox.setHgrow(r, Priority.ALWAYS);
        return r;
    }

    private ScrollPane scroll(Node n) {
        ScrollPane sc = new ScrollPane(n);
        sc.setFitToWidth(true);
        sc.getStyleClass().add("atf-scroll");
        return sc;
    }

    private Label h(String s) { return lbl(s, "atf-h"); }

    private Label section(String s) { return lbl(s, "atf-section"); }

    private Label td(String s) { return lbl(s, "atf-td"); }

    private Label key(String s) { return lbl(s, "atf-muted"); }

    private Label value(String s) { return lbl(s, "atf-value"); }

    private Label lbl(String s, String c) {
        Label l = new Label(s);
        l.getStyleClass().add(c);
        return l;
    }

    private Button btn(String t, String cls, Runnable r) {
        Button b = new Button(t);
        b.getStyleClass().add(cls);
        b.setOnAction(e -> r.run());
        b.setMinWidth(Region.USE_PREF_SIZE);
        return b;
    }

    private void toast(String m) {
        Label l = new Label(m);
        l.getStyleClass().add("atf-toast");
        l.setWrapText(true);
        l.setMaxWidth(440);
        toasts.getChildren().add(0, l);
        new Timeline(new KeyFrame(Duration.seconds(5), e -> toasts.getChildren().remove(l))).play();
    }

    private static TableColumn<OilJob, String> col(String n, Function<OilJob, String> f, double w) {
        TableColumn<OilJob, String> c = new TableColumn<>(n);
        c.setCellValueFactory(d -> new SimpleStringProperty(nz(f.apply(d.getValue()))));
        c.setPrefWidth(w);
        return c;
    }

    private static TableColumn<Gearbox, String> gcol(String n, Function<Gearbox, String> f, double w) {
        TableColumn<Gearbox, String> c = new TableColumn<>(n);
        c.setCellValueFactory(d -> new SimpleStringProperty(f.apply(d.getValue())));
        c.setPrefWidth(w);
        return c;
    }

    private static String nz(String s) { return s == null || s.isBlank() ? "—" : s; }
}
