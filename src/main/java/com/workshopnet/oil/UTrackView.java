package com.workshopnet.oil;

import com.workshopnet.model.Dossier;
import com.workshopnet.oil.OilCore.*;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.beans.binding.Bindings;
import javafx.collections.ListChangeListener;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.scene.shape.Rectangle;
import javafx.stage.FileChooser;
import javafx.util.Duration;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * NEX·U· U·track style console: light web UI with tank overview (U·tank level modules incl. waste
 * oil), dispensing points (U·valve), three dispensing modes (work order, pre-set, standard),
 * the U·vision hand-held display, transactions with CSV export and users.
 */
public class UTrackView {

    private enum Mode { ORDER("Work order"), PRESET("Pre-set"), STANDARD("Standard");
        final String label;
        Mode(String l) { label = l; }
    }

    private final OilCore core;
    private final BorderPane root = new BorderPane();
    private final StackPane pages = new StackPane();
    private final Map<String, Node> pageMap = new LinkedHashMap<>();
    private final Map<String, ToggleButton> tabs = new LinkedHashMap<>();
    private final VBox toasts = new VBox(8);

    private Mode mode = Mode.ORDER;
    private final ListView<OilJob> jobList = new ListView<>();
    private final VBox form = new VBox(14);
    private final Label uvQty = new Label("0.00");
    private final Label uvLine1 = new Label();
    private final Label uvLine2 = new Label();
    private final ProgressBar uvBar = new ProgressBar(0);
    private final Button valve = new Button("OPEN VALVE  (hold)");
    private final Button stop = new Button("STOP");
    private final Button postBtn = new Button("Save transaction");

    public UTrackView(OilCore core) {
        this.core = core;
        core.setNotifier(this::toast);
        build();
        core.dispensed.addListener((o, a, b) -> renderVision());
        core.flow.addListener((o, a, b) -> renderVision());
        core.phase.addListener((o, a, b) -> { renderVision(); renderForm(); });
        core.job.addListener((o, a, b) -> renderForm());
        core.dossier.addListener((o, a, b) -> renderForm());
        core.recommendation.addListener((o, a, b) -> renderForm());
        renderForm();
        renderVision();
    }

    public BorderPane getRoot() { return root; }

    private void build() {
        root.getStyleClass().add("ut-root");
        Label nexu = new Label("NEX·U·");
        nexu.getStyleClass().add("ut-brand");
        Label ut = new Label("U·track");
        ut.getStyleClass().add("ut-brand-sub");
        HBox brand = new HBox(10, nexu, ut);
        brand.setAlignment(Pos.CENTER_LEFT);
        brand.getStyleClass().add("ut-brandbox");

        HBox tabBar = new HBox(2);
        tabBar.setAlignment(Pos.BOTTOM_LEFT);
        ToggleGroup g = new ToggleGroup();
        for (String t : List.of("Overview", "Dispense", "Tanks", "Transactions", "Users")) {
            ToggleButton b = new ToggleButton(t);
            b.getStyleClass().add("ut-tab");
            b.setToggleGroup(g);
            b.setOnAction(e -> show(t));
            tabs.put(t, b);
            tabBar.getChildren().add(b);
        }
        Label net = new Label();
        net.getStyleClass().add("ut-net");
        net.textProperty().bind(Bindings.when(core.online).then("U·net ● online").otherwise("U·net ● offline"));
        core.online.addListener((o, a, b) -> net.pseudoClassStateChanged(javafx.css.PseudoClass.getPseudoClass("off"), !b));
        net.pseudoClassStateChanged(javafx.css.PseudoClass.getPseudoClass("off"), true);
        Label st = new Label();
        st.getStyleClass().add("ut-muted");
        st.textProperty().bind(core.status);
        Label clock = new Label();
        clock.getStyleClass().add("ut-clock");
        Timeline t = new Timeline(new KeyFrame(Duration.seconds(1), e -> clock.setText(LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm")))));
        t.setCycleCount(Timeline.INDEFINITE);
        t.play();
        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);
        HBox head = new HBox(24, brand, tabBar, sp, st, net, new Label(core.sync.dLoc()), clock);
        head.setAlignment(Pos.CENTER_LEFT);
        head.getStyleClass().add("ut-head");
        Region redLine = new Region();
        redLine.getStyleClass().add("ut-redline");
        root.setTop(new VBox(head, redLine));

        pageMap.put("Overview", overview());
        pageMap.put("Dispense", dispense());
        pageMap.put("Tanks", tanksPage());
        pageMap.put("Transactions", transactionsPage());
        pageMap.put("Users", usersPage());
        toasts.setPickOnBounds(false);
        toasts.setAlignment(Pos.TOP_RIGHT);
        toasts.setPadding(new Insets(14));
        root.setCenter(new StackPane(pages, toasts));
        show("Overview");
    }

    private void show(String name) {
        pages.getChildren().setAll(pageMap.get(name));
        tabs.get(name).setSelected(true);
    }

    // ------------------------------------------------------------------ overview

    private Node overview() {
        HBox kpis = new HBox(14);
        Label k1 = kpiValue(), k2 = kpiValue(), k3 = kpiValue(), k4 = kpiValue();
        kpis.getChildren().addAll(kpi("Dispensed today", k1), kpi("Transactions today", k2), kpi("Open work orders", k3), kpi("Tank alarms", k4));
        kpis.getChildren().forEach(n -> HBox.setHgrow(n, Priority.ALWAYS));
        Runnable upd = () -> {
            k1.setText(String.format(Locale.US, "%.1f L", core.litresToday()));
            k2.setText(String.valueOf(core.jobsToday()));
            k3.setText(String.valueOf(core.jobs.stream().filter(j -> j.state() == OilJob.State.NEW || j.state() == OilJob.State.MINE).count()));
            long alarms = core.tanks.stream().filter(Tank::low).count() + (core.wasteTank().level.get() >= core.wasteTank().reorderAt ? 1 : 0);
            k4.setText(String.valueOf(alarms));
        };
        upd.run();
        core.transactions.addListener((ListChangeListener<Transaction>) c -> upd.run());
        core.jobs.addListener((ListChangeListener<OilJob>) c -> upd.run());
        core.tanks.forEach(t -> t.level.addListener((o, a, b) -> upd.run()));

        HBox cyl = new HBox(18);
        for (Tank t : core.tanks) cyl.getChildren().add(cylinder(t, false));
        cyl.getChildren().add(cylinder(core.wasteTank(), true));
        VBox tanksBox = card("Inventory", "Click a tank for details", cyl);

        VBox points = new VBox(0);
        for (Meter m : core.meters) {
            Label n = new Label("U·valve " + m.no);
            n.getStyleClass().add("ut-strong");
            Rectangle sw = new Rectangle(10, 10);
            sw.setStyle("-fx-fill: " + m.tank.fluid.color() + ";");
            Label fl = new Label(m.tank.fluid.name());
            Label bay = new Label(m.bay);
            bay.getStyleClass().add("ut-muted");
            Label state = new Label();
            state.textProperty().bind(m.state);
            state.getStyleClass().add("ut-state");
            m.state.addListener((o, a, b) -> state.pseudoClassStateChanged(javafx.css.PseudoClass.getPseudoClass("busy"), !"Idle".equals(b)));
            Region s = new Region();
            HBox.setHgrow(s, Priority.ALWAYS);
            HBox row = new HBox(12, n, sw, fl, bay, s, state);
            row.setAlignment(Pos.CENTER_LEFT);
            row.getStyleClass().add("ut-row");
            points.getChildren().add(row);
        }
        VBox pointsBox = card("Dispensing points", "U·valve flow control units", points);

        TableView<Transaction> last = transactionsTable();
        last.setPrefHeight(230);
        VBox lastBox = card("Latest transactions", null, last);

        HBox mid = new HBox(16, tanksBox, pointsBox);
        HBox.setHgrow(tanksBox, Priority.ALWAYS);
        pointsBox.setPrefWidth(520);
        VBox v = new VBox(16, kpis, mid, lastBox);
        v.setPadding(new Insets(20));
        ScrollPane sp = new ScrollPane(v);
        sp.setFitToWidth(true);
        sp.getStyleClass().add("ut-scroll");
        return sp;
    }

    /** U·tank style vertical level display with alarm colours. */
    private Node cylinder(Tank t, boolean waste) {
        double h = 150;
        Rectangle shell = new Rectangle(64, h);
        shell.setArcWidth(16);
        shell.setArcHeight(16);
        shell.getStyleClass().add("cyl-shell");
        Rectangle fill = new Rectangle(64, 0);
        fill.setArcWidth(16);
        fill.setArcHeight(16);
        fill.setStyle("-fx-fill: " + t.fluid.color() + ";");
        StackPane c = new StackPane(shell, fill);
        StackPane.setAlignment(fill, Pos.BOTTOM_CENTER);
        Label pct = new Label();
        pct.getStyleClass().add("cyl-pct");
        Label name = new Label(t.fluid.name());
        name.getStyleClass().add("cyl-name");
        name.setWrapText(true);
        name.setMaxWidth(110);
        name.setAlignment(Pos.CENTER);
        Label litres = new Label();
        litres.getStyleClass().add("ut-muted");
        litres.setMinWidth(Region.USE_PREF_SIZE);
        Label alarm = new Label();
        Runnable upd = () -> {
            fill.setHeight(Math.max(2, h * t.level.get() / t.capacity));
            pct.setText(String.format(Locale.US, "%.0f%%", t.percent()));
            litres.setText(String.format(Locale.US, "%.0f / %.0f L", t.level.get(), t.capacity));
            boolean alarmOn = waste ? t.level.get() >= t.reorderAt : t.low();
            boolean crit = waste ? t.level.get() >= t.capacity * 0.92 : t.critical();
            alarm.setText(alarmOn ? (waste ? (crit ? "FULL — collect" : "Collection due") : (crit ? "EMPTY soon" : "Low level")) : "OK");
            alarm.getStyleClass().setAll(crit ? "al-crit" : alarmOn ? "al-low" : "al-ok");
        };
        upd.run();
        t.level.addListener((o, a, b) -> upd.run());
        VBox box = new VBox(6, new Label(t.id), new StackPane(c, pct), name, litres, alarm);
        box.setAlignment(Pos.TOP_CENTER);
        box.getStyleClass().add("cyl");
        box.setOnMouseClicked(e -> show("Tanks"));
        return box;
    }

    // ------------------------------------------------------------------ dispense

    private Node dispense() {
        jobList.setItems(core.jobs);
        JobSelection.keep(jobList.getSelectionModel(), core.jobs);
        jobList.getStyleClass().add("ut-list");
        jobList.setCellFactory(lv -> new ListCell<>() {
            @Override
            protected void updateItem(OilJob j, boolean empty) {
                super.updateItem(j, empty);
                if (empty || j == null) { setGraphic(null); return; }
                Label no = new Label(j.orderNo());
                no.getStyleClass().add("ut-strong");
                Label st = new Label(switch (j.state()) {
                    case NEW -> "open";
                    case MINE -> "in progress";
                    case TAKEN -> "at " + PulseView.nz(j.takenBy());
                    case DONE -> "done";
                });
                st.getStyleClass().addAll("ut-tag", "tag-" + j.state().name().toLowerCase(Locale.ROOT));
                Region s = new Region();
                HBox.setHgrow(s, Priority.ALWAYS);
                HBox top = new HBox(6, no, s, st);
                Label l2 = new Label(PulseView.nz(j.plate()) + " · " + PulseView.nz(j.model()));
                Label l3 = new Label(PulseView.nz(j.owner()));
                l3.getStyleClass().add("ut-muted");
                setGraphic(new VBox(2, top, l2, l3));
            }
        });
        jobList.getSelectionModel().selectedItemProperty().addListener((o, a, j) -> {
            if (j == null || j.state() == OilJob.State.DONE || j.state() == OilJob.State.TAKEN) return;
            if (mode != Mode.ORDER) setMode(Mode.ORDER);
            core.select(j, null);
        });
        VBox left = card("Work orders", "Oil service from the DMS", jobList);
        VBox.setVgrow(jobList, Priority.ALWAYS);
        left.setPrefWidth(320);
        left.setMinWidth(280);

        ScrollPane fs = new ScrollPane(form);
        fs.setFitToWidth(true);
        fs.getStyleClass().add("ut-scroll");
        VBox center = new VBox(fs);
        VBox.setVgrow(fs, Priority.ALWAYS);
        HBox.setHgrow(center, Priority.ALWAYS);

        HBox page = new HBox(16, left, center, vision());
        page.setPadding(new Insets(20));
        return page;
    }

    private void setMode(Mode m) {
        if (core.phase.get() == Phase.DISPENSING || core.phase.get() == Phase.PAUSED) return;
        mode = m;
        if (m != Mode.ORDER) {
            core.job.set(null);
            jobList.getSelectionModel().clearSelection();
            core.recommendation.set(null);
            if (m == Mode.STANDARD) core.preset.set(0);
            else if (core.preset.get() <= 0) core.preset.set(4.5);
            if (core.meter.get() == null) core.meter.set(core.meters.getFirst());
        }
        renderForm();
        renderVision();
    }

    private void renderForm() {
        form.getChildren().clear();
        // mode selector
        HBox modes = new HBox(0);
        modes.getStyleClass().add("ut-seg");
        for (Mode m : Mode.values()) {
            ToggleButton b = new ToggleButton(m.label);
            b.getStyleClass().add("ut-seg-btn");
            b.setSelected(m == mode);
            b.setOnAction(e -> setMode(m));
            modes.getChildren().add(b);
        }
        Label modeHelp = new Label(switch (mode) {
            case ORDER -> "Identify technician, select the work order — fluid and quantity come from the vehicle.";
            case PRESET -> "Dispense a pre-set quantity without a work order (e.g. top-up, stock transfer).";
            case STANDARD -> "Open dispense: the valve stays open while the trigger is held, quantity is logged.";
        });
        Label t = new Label("Dispense");
        t.getStyleClass().add("ut-title");
        Label modeHelpL = modeHelp;
        modeHelpL.getStyleClass().add("ut-muted");
        modeHelpL.setWrapText(true);
        form.getChildren().addAll(new HBox(16, t, modes), modeHelpL);

        // step 1 technician
        ComboBox<Technician> tech = new ComboBox<>();
        tech.getItems().setAll(core.technicians);
        tech.setValue(core.technician.get());
        tech.setConverter(new javafx.util.StringConverter<>() {
            public String toString(Technician x) { return x == null ? "" : x.name() + " (" + x.role() + ")"; }
            public Technician fromString(String s) { return null; }
        });
        tech.setPromptText("Select or enter PIN");
        PasswordField pin = new PasswordField();
        pin.setPromptText("PIN");
        pin.setPrefWidth(90);
        pin.setOnAction(e -> core.byPin(pin.getText()).ifPresentOrElse(x -> { core.technician.set(x); tech.setValue(x); pin.clear(); },
                () -> toast("Unknown PIN")));
        tech.valueProperty().addListener((o, a, b) -> core.technician.set(b));
        form.getChildren().add(step("1", "Technician", new HBox(10, tech, pin, muted("PIN or RFID tag"))));

        // step 2 work order / vehicle
        OilJob j = core.job.get();
        if (mode == Mode.ORDER) {
            Node content;
            if (j == null) content = muted("Select a work order on the left.");
            else {
                Dossier d = core.dossier.get();
                GridPane g = kv(new String[][]{{"Work order", j.orderNo() + " · position " + j.position()},
                        {"Vehicle", d == null ? PulseView.nz(j.model()) : PulseView.nz(d.v("make")) + " " + PulseView.nz(d.v("variant"))},
                        {"Plate / VIN", PulseView.nz(j.plate()) + " · " + PulseView.nz(j.vin())}, {"Customer", PulseView.nz(j.owner())},
                        {"Engine", d == null ? "loading…" : PulseView.nz(d.v("engine_code")) + " · " + PulseView.nz(d.v("displacement")) + " · " + PulseView.nz(d.v("fuel"))}});
                VBox c = new VBox(8, g);
                OilCatalog.Recommendation r = core.recommendation.get();
                if (r != null) {
                    Label rec = new Label("Recommended: " + r.fluid().name() + " · " + OilCore.fmt(r.litres()) + " L");
                    rec.getStyleClass().add("ut-rec");
                    Label why = muted(r.reason());
                    c.getChildren().addAll(rec, why);
                }
                content = c;
            }
            form.getChildren().add(step("2", "Work order", content));
        }

        // step 3 fluid & quantity
        ComboBox<Meter> valveBox = new ComboBox<>();
        valveBox.getItems().setAll(core.meters);
        valveBox.setValue(core.meter.get());
        valveBox.setConverter(new javafx.util.StringConverter<>() {
            public String toString(Meter m) { return m == null ? "" : "U·valve " + m.no + " · " + m.tank.fluid.name() + " (" + m.tank.fluid.approvals() + ")"; }
            public Meter fromString(String s) { return null; }
        });
        valveBox.valueProperty().addListener((o, a, b) -> { core.meter.set(b); renderVision(); });
        valveBox.setPrefWidth(420);
        Spinner<Double> qty = new Spinner<>(0.0, 60.0, core.preset.get(), 0.1);
        qty.setEditable(true);
        qty.setPrefWidth(110);
        qty.valueProperty().addListener((o, a, b) -> { if (b != null) core.preset.set(Math.round(b * 100) / 100.0); renderVision(); });
        qty.setDisable(mode == Mode.STANDARD);
        Spinner<Double> drained = new Spinner<>(0.0, 20.0, core.wasteDrained.get(), 0.1);
        drained.setEditable(true);
        drained.setPrefWidth(110);
        drained.valueProperty().addListener((o, a, b) -> { if (b != null) core.wasteDrained.set(b); });
        VBox fluidBox = new VBox(10, valveBox,
                new HBox(10, label("Quantity"), qty, label("L"), new Region(), label("Waste oil drained"), drained, label("L")));
        if (core.recommendation.get() != null && core.meter.get() != null && !core.recommendation.get().fluid().equals(core.meter.get().tank.fluid)) {
            Label warn = new Label("⚠ The selected U·valve does not carry the recommended fluid.");
            warn.getStyleClass().add("ut-warn");
            fluidBox.getChildren().add(warn);
        }
        form.getChildren().add(step(mode == Mode.ORDER ? "3" : "2", "Fluid and quantity", fluidBox));

        // step 4 authorise
        Button auth = new Button("Authorise dispense");
        auth.getStyleClass().add("ut-primary");
        boolean busy = core.phase.get() != Phase.IDLE;
        auth.setDisable(busy || (mode == Mode.ORDER && j == null));
        auth.setOnAction(e -> {
            if (mode == Mode.STANDARD) core.preset.set(0);
            if (core.arm()) toast("U·valve " + core.meter.get().no + " released — use the trigger on the U·vision handle.");
        });
        Button cancel = new Button("Cancel");
        cancel.getStyleClass().add("ut-ghost");
        cancel.setOnAction(e -> { core.cancel(); if (mode == Mode.ORDER) { core.job.set(null); jobList.getSelectionModel().clearSelection(); } });
        Label state = new Label("State: " + core.phase.get().name().toLowerCase(Locale.ROOT));
        state.getStyleClass().add("ut-muted");
        form.getChildren().add(step(mode == Mode.ORDER ? "4" : "3", "Authorise and dispense", new HBox(10, auth, cancel, state)));
    }

    /** U·vision hand-held display on the control handle. */
    private Node vision() {
        Label brand = new Label("U·vision");
        brand.getStyleClass().add("uv-brand");
        uvQty.getStyleClass().add("uv-qty");
        Label unit = new Label("L");
        unit.getStyleClass().add("uv-unit");
        HBox q = new HBox(6, uvQty, unit);
        q.setAlignment(Pos.BASELINE_RIGHT);
        uvLine1.getStyleClass().add("uv-line");
        uvLine2.getStyleClass().add("uv-line");
        uvBar.setMaxWidth(Double.MAX_VALUE);
        uvBar.getStyleClass().add("uv-bar");
        VBox lcd = new VBox(6, uvLine1, q, uvBar, uvLine2);
        lcd.getStyleClass().add("uv-lcd");
        Label bt = new Label("Bluetooth ●  U·valve link");
        bt.getStyleClass().add("uv-small");
        VBox handle = new VBox(12, brand, lcd, bt);
        handle.getStyleClass().add("uv-body");

        valve.getStyleClass().add("uv-trigger");
        valve.setMaxWidth(Double.MAX_VALUE);
        valve.setOnMousePressed(e -> core.trigger(true));
        valve.setOnMouseReleased(e -> core.trigger(false));
        stop.getStyleClass().add("ut-ghost");
        stop.setMaxWidth(Double.MAX_VALUE);
        stop.setOnAction(e -> core.stop());
        postBtn.getStyleClass().add("ut-primary");
        postBtn.setMaxWidth(Double.MAX_VALUE);
        postBtn.setOnAction(e -> core.post(mode.label, () -> { jobList.getSelectionModel().clearSelection(); renderForm(); }));
        Label note = muted("Hold the button like the trigger of the oil control handle. Pre-set dispenses stop automatically.");
        VBox v = new VBox(14, handle, valve, stop, postBtn, note);
        v.setPrefWidth(320);
        v.setMinWidth(300);
        return v;
    }

    private void renderVision() {
        Phase p = core.phase.get();
        Meter m = core.meter.get();
        uvQty.setText(OilCore.fmt(core.dispensed.get()));
        uvLine1.setText(m == null ? "NO VALVE" : "V" + m.no + "  " + m.tank.fluid.name().toUpperCase(Locale.ROOT));
        uvLine2.setText(switch (p) {
            case IDLE -> "LOCKED";
            case READY -> core.preset.get() > 0 ? "PRESET " + OilCore.fmt(core.preset.get()) + " L  READY" : "OPEN DISPENSE  READY";
            case DISPENSING -> String.format(Locale.US, "FLOW %.1f L/MIN", core.flow.get());
            case PAUSED -> "PAUSED";
            case DONE -> core.inTolerance() ? "END  ✓" : "END  CHECK QTY";
        });
        uvBar.setProgress(core.preset.get() > 0 ? Math.min(1, core.dispensed.get() / core.preset.get()) : (p == Phase.DONE ? 1 : 0));
        valve.setDisable(!(p == Phase.READY || p == Phase.DISPENSING || p == Phase.PAUSED));
        stop.setDisable(!(p == Phase.DISPENSING || p == Phase.PAUSED));
        postBtn.setDisable(p != Phase.DONE);
    }

    // ------------------------------------------------------------------ tanks / transactions / users

    private Node tanksPage() {
        FlowPane mods = new FlowPane(16, 16);
        List<Tank> all = new ArrayList<>(core.tanks);
        all.add(core.wasteTank());
        for (int i = 0; i < all.size(); i += 2) {
            HBox module = new HBox(14);
            module.getStyleClass().add("utank");
            for (int k = i; k < Math.min(i + 2, all.size()); k++) module.getChildren().add(utankDisplay(all.get(k)));
            Label title = new Label("U·tank module " + (i / 2 + 1));
            title.getStyleClass().add("ut-strong");
            mods.getChildren().add(new VBox(8, title, module));
        }
        VBox v = new VBox(16, pageHead("Tanks", "U·tank monitoring — real-time inventory, low-level and overfill protection"), mods);
        v.setPadding(new Insets(20));
        ScrollPane sp = new ScrollPane(v);
        sp.setFitToWidth(true);
        sp.getStyleClass().add("ut-scroll");
        return sp;
    }

    private Node utankDisplay(Tank t) {
        boolean waste = t == core.wasteTank();
        Label name = new Label(t.id + "  " + t.fluid.name());
        name.getStyleClass().add("utd-name");
        Label litres = new Label();
        litres.getStyleClass().add("utd-l");
        ProgressBar bar = new ProgressBar();
        bar.getStyleClass().add("utd-bar");
        bar.setPrefWidth(240);
        Label alarm = new Label();
        Runnable upd = () -> {
            litres.setText(String.format(Locale.US, "%.0f L", t.level.get()));
            bar.setProgress(t.level.get() / t.capacity);
            boolean al = waste ? t.level.get() >= t.reorderAt : t.low();
            alarm.setText(al ? (waste ? "HIGH LEVEL — collection" : "LOW LEVEL — reorder") : "level OK · " + String.format(Locale.US, "%.0f%%", t.percent()));
            alarm.getStyleClass().setAll(al ? "al-low" : "al-ok");
        };
        upd.run();
        t.level.addListener((o, a, b) -> upd.run());
        Button act = new Button(waste ? "Collection done" : "Refill delivery");
        act.getStyleClass().add("ut-ghost");
        act.setOnAction(e -> { if (waste) core.emptyWaste(); else core.refill(t, t.capacity * 0.95 - t.level.get()); });
        VBox lcd = new VBox(6, name, litres, bar, alarm);
        lcd.getStyleClass().add("utd");
        return new VBox(8, lcd, act);
    }

    private TableView<Transaction> transactionsTable() {
        TableView<Transaction> t = new TableView<>(core.transactions);
        t.getStyleClass().add("ut-table");
        t.getColumns().add(tc("Date / time", Transaction::time, 150));
        t.getColumns().add(tc("Work order", Transaction::orderNo, 100));
        t.getColumns().add(tc("Plate", Transaction::plate, 100));
        t.getColumns().add(tc("User", Transaction::technician, 140));
        t.getColumns().add(tc("Fluid", Transaction::fluid, 160));
        t.getColumns().add(tc("Valve", x -> x.meter().replace("Meter", "U·valve"), 80));
        t.getColumns().add(tc("Pre-set", x -> x.preset() > 0 ? OilCore.fmt(x.preset()) : "—", 70));
        t.getColumns().add(tc("Litres", x -> OilCore.fmt(x.dispensed()), 70));
        t.getColumns().add(tc("Mode", Transaction::mode, 100));
        t.getColumns().add(tc("Result", Transaction::result, 70));
        t.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        t.setPlaceholder(muted("No transactions yet"));
        return t;
    }

    private Node transactionsPage() {
        TableView<Transaction> t = transactionsTable();
        Button export = new Button("Export CSV");
        export.getStyleClass().add("ut-ghost");
        export.setOnAction(e -> {
            if (com.workshopnet.Demo.blocked("Exporting transactions")) return;
            FileChooser fc = new FileChooser();
            fc.setInitialFileName("NEXU_transactions_" + core.sync.dLoc() + ".csv");
            var f = fc.showSaveDialog(root.getScene().getWindow());
            if (f == null) return;
            StringBuilder b = new StringBuilder("time;order;position;plate;user;fluid;valve;preset_l;litres;mode;result\n");
            for (Transaction x : core.transactions) {
                b.append(String.join(";", x.time(), x.orderNo(), String.valueOf(x.position()), x.plate(), x.technician(), x.fluid(), x.meter(),
                        OilCore.fmt(x.preset()), OilCore.fmt(x.dispensed()), x.mode(), x.result())).append('\n');
            }
            try {
                Files.writeString(f.toPath(), b.toString(), StandardCharsets.UTF_8);
                toast("Exported " + core.transactions.size() + " transactions");
            } catch (Exception ex) {
                toast("Export failed: " + ex.getMessage());
            }
        });
        Region s = new Region();
        HBox.setHgrow(s, Priority.ALWAYS);
        VBox v = new VBox(14, new HBox(pageHead("Transactions", "Full track of fluid transactions"), s, export), t);
        VBox.setVgrow(t, Priority.ALWAYS);
        v.setPadding(new Insets(20));
        return v;
    }

    private Node usersPage() {
        VBox list = new VBox(0);
        for (Technician t : core.technicians) {
            Label n = new Label(t.name());
            n.getStyleClass().add("ut-strong");
            n.setPrefWidth(200);
            Label r = new Label(t.role());
            r.setPrefWidth(180);
            Label p = new Label("PIN " + t.pin() + " · RFID tag " + Integer.toHexString(t.name().hashCode()).toUpperCase(Locale.ROOT));
            p.getStyleClass().add("ut-muted");
            HBox row = new HBox(12, n, r, p);
            row.getStyleClass().add("ut-row");
            list.getChildren().add(row);
        }
        Slider speed = new Slider(1, 6, core.speed.get());
        speed.setShowTickLabels(true);
        speed.setMajorTickUnit(1);
        speed.setSnapToTicks(true);
        speed.setMinorTickCount(0);
        speed.setPrefWidth(320);
        speed.valueProperty().bindBidirectional(core.speed);
        VBox v = new VBox(16, pageHead("Users", "Access by PIN, RFID tag or terminal"),
                card("Technicians", null, list),
                card("System", "U·net " + core.sync.endpoint() + " · station " + core.sync.dLoc() + " · DId " + OilSync.DID,
                        new HBox(12, label("Simulation speed"), speed)));
        v.setPadding(new Insets(20));
        v.setMaxWidth(900);
        return v;
    }

    // ------------------------------------------------------------------ helpers

    private Node step(String no, String title, Node content) {
        Label n = new Label(no);
        n.getStyleClass().add("ut-stepno");
        Label t = new Label(title);
        t.getStyleClass().add("ut-strong");
        VBox box = new VBox(10, new HBox(10, n, t), content);
        box.getStyleClass().add("ut-card");
        return box;
    }

    private VBox card(String title, String sub, Node content) {
        Label t = new Label(title);
        t.getStyleClass().add("ut-card-title");
        VBox box = new VBox(10, t);
        if (sub != null) box.getChildren().add(muted(sub));
        box.getChildren().add(content);
        box.getStyleClass().add("ut-card");
        return box;
    }

    private Node kpi(String title, Label value) {
        Label t = new Label(title);
        t.getStyleClass().add("ut-muted");
        VBox b = new VBox(4, t, value);
        b.getStyleClass().add("ut-kpi");
        b.setMaxWidth(Double.MAX_VALUE);
        return b;
    }

    private static Label kpiValue() {
        Label l = new Label();
        l.getStyleClass().add("ut-kpi-v");
        return l;
    }

    private static Node pageHead(String t, String sub) {
        Label a = new Label(t);
        a.getStyleClass().add("ut-title");
        return new VBox(2, a, muted(sub));
    }

    private static Label label(String s) {
        Label l = new Label(s);
        l.setMinWidth(Region.USE_PREF_SIZE);
        return l;
    }

    private static Label muted(String s) {
        Label l = new Label(s);
        l.getStyleClass().add("ut-muted");
        l.setWrapText(true);
        return l;
    }

    private static GridPane kv(String[][] rows) {
        GridPane g = new GridPane();
        g.setHgap(14);
        g.setVgap(6);
        for (int i = 0; i < rows.length; i++) {
            Label k = new Label(rows[i][0]);
            k.getStyleClass().add("ut-muted");
            k.setMinWidth(Region.USE_PREF_SIZE);
            g.add(k, 0, i);
            g.add(new Label(rows[i][1]), 1, i);
        }
        return g;
    }

    private static TableColumn<Transaction, String> tc(String n, java.util.function.Function<Transaction, String> f, double w) {
        TableColumn<Transaction, String> c = new TableColumn<>(n);
        c.setCellValueFactory(d -> new javafx.beans.property.SimpleStringProperty(PulseView.nz(f.apply(d.getValue()))));
        c.setPrefWidth(w);
        return c;
    }

    private void toast(String msg) {
        Label l = new Label(msg);
        l.getStyleClass().add("ut-toast");
        l.setWrapText(true);
        l.setMaxWidth(420);
        toasts.getChildren().add(0, l);
        new Timeline(new KeyFrame(Duration.seconds(5), e -> toasts.getChildren().remove(l))).play();
    }
}
