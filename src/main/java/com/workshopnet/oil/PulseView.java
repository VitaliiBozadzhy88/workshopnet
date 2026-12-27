package com.workshopnet.oil;

import com.workshopnet.model.Dossier;
import com.workshopnet.oil.OilCore.*;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.beans.binding.Bindings;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.*;
import javafx.scene.shape.Circle;
import javafx.scene.shape.Rectangle;
import javafx.util.Duration;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * Pulse Pro style workstation: navy web console with work-order queue, a dispense meter
 * simulator (colour display, keypad, trigger) that walks PIN → work order → meter → preset →
 * dispense → post, the vehicle / recommendation panel, inventory, activity and settings.
 */
public class PulseView {

    private enum Step { PIN, ORDER, METER, PRESET, READY, RUN, DONE }

    private final OilCore core;
    private final BorderPane root = new BorderPane();
    private final StackPane pages = new StackPane();
    private final Map<String, Node> pageMap = new LinkedHashMap<>();
    private final Map<String, ToggleButton> navButtons = new LinkedHashMap<>();
    private final VBox toastBox = new VBox(8);

    // meter
    private Step step = Step.PIN;
    private final StringBuilder pinBuf = new StringBuilder();
    private final Label lcdTitle = new Label();
    private final Label lcdMain = new Label();
    private final Label lcdSub = new Label();
    private final Label lcdHint = new Label();
    private final ProgressBar lcdBar = new ProgressBar(0);
    private final Label lcdUser = new Label();
    private final Circle led = new Circle(7);
    private final ListView<OilJob> queue = new ListView<>();
    private final VBox detail = new VBox(12);
    private final Button trigger = new Button("HOLD TO DISPENSE");

    public PulseView(OilCore core) {
        this.core = core;
        core.setNotifier(this::toast);
        build();
        core.phase.addListener((o, a, b) -> onPhase(b));
        core.dispensed.addListener((o, a, b) -> { if (step == Step.RUN || step == Step.DONE) renderLcd(); });
        core.flow.addListener((o, a, b) -> { if (step == Step.RUN) renderLcd(); });
        core.dossier.addListener((o, a, b) -> renderDetail());
        core.recommendation.addListener((o, a, b) -> renderDetail());
        core.meter.addListener((o, a, b) -> renderDetail());
        core.job.addListener((o, a, b) -> renderDetail());
        renderLcd();
        renderDetail();
    }

    public BorderPane getRoot() { return root; }

    // ------------------------------------------------------------------ shell

    private void build() {
        root.getStyleClass().add("pulse-root");
        // header
        Label brand = new Label("PULSE");
        brand.getStyleClass().add("brand");
        Label pro = new Label("PRO");
        pro.getStyleClass().add("brand-pro");
        Label sub = new Label("Fluid Management");
        sub.getStyleClass().add("brand-sub");
        HBox logo = new HBox(6, brand, pro, sub);
        logo.setAlignment(Pos.BASELINE_LEFT);
        Label hub = new Label();
        hub.getStyleClass().add("hub-chip");
        hub.textProperty().bind(Bindings.when(core.online).then("●  Hub online").otherwise("●  Hub offline"));
        core.online.addListener((o, a, b) -> hub.pseudoClassStateChanged(javafx.css.PseudoClass.getPseudoClass("off"), !b));
        hub.pseudoClassStateChanged(javafx.css.PseudoClass.getPseudoClass("off"), true);
        Label st = new Label();
        st.getStyleClass().add("head-muted");
        st.textProperty().bind(core.status);
        Label dloc = new Label(core.sync.dLoc() + " · " + core.model);
        dloc.getStyleClass().add("head-muted");
        Label clock = new Label();
        clock.getStyleClass().add("clock");
        Timeline t = new Timeline(new KeyFrame(Duration.seconds(1), e -> clock.setText(LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss")))));
        t.setCycleCount(Timeline.INDEFINITE);
        t.play();
        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);
        lcdUser.getStyleClass().add("head-user");
        HBox header = new HBox(18, logo, sp, st, hub, dloc, lcdUser, clock);
        header.setAlignment(Pos.CENTER_LEFT);
        header.getStyleClass().add("header");
        root.setTop(header);

        // nav
        VBox nav = new VBox(4);
        nav.getStyleClass().add("nav");
        ToggleGroup g = new ToggleGroup();
        for (String[] n : new String[][]{{"Dispense", "▶"}, {"Work Orders", "☰"}, {"Inventory", "▮"}, {"Activity", "↻"}, {"Settings", "⚙"}}) {
            ToggleButton b = new ToggleButton(n[1] + "   " + n[0]);
            b.setToggleGroup(g);
            b.getStyleClass().add("nav-btn");
            b.setMaxWidth(Double.MAX_VALUE);
            b.setOnAction(e -> show(n[0]));
            navButtons.put(n[0], b);
            nav.getChildren().add(b);
        }
        Region navSp = new Region();
        VBox.setVgrow(navSp, Priority.ALWAYS);
        Label ver = new Label("Pulse Hub · DMS link: NETMAN\nWorkshop-Net DId AWNTXOM000");
        ver.getStyleClass().add("nav-foot");
        ver.setWrapText(true);
        nav.getChildren().addAll(navSp, ver);
        root.setLeft(nav);

        pageMap.put("Dispense", dispensePage());
        pageMap.put("Work Orders", ordersPage());
        pageMap.put("Inventory", inventoryPage());
        pageMap.put("Activity", activityPage());
        pageMap.put("Settings", settingsPage());
        toastBox.setPickOnBounds(false);
        toastBox.setAlignment(Pos.TOP_RIGHT);
        toastBox.setPadding(new Insets(14));
        StackPane center = new StackPane(pages, toastBox);
        root.setCenter(center);
        show("Dispense");
    }

    private void show(String name) {
        pages.getChildren().setAll(pageMap.get(name));
        navButtons.get(name).setSelected(true);
    }

    // ------------------------------------------------------------------ dispense page

    private Node dispensePage() {
        // queue
        queue.setItems(core.jobs);
        JobSelection.keep(queue.getSelectionModel(), core.jobs);
        queue.getStyleClass().add("queue");
        queue.setCellFactory(lv -> new ListCell<>() {
            @Override
            protected void updateItem(OilJob j, boolean empty) {
                super.updateItem(j, empty);
                if (empty || j == null) { setGraphic(null); setText(null); return; }
                Label no = new Label("WO " + j.orderNo());
                no.getStyleClass().add("q-no");
                Label pill = pill(j);
                Region s = new Region();
                HBox.setHgrow(s, Priority.ALWAYS);
                HBox top = new HBox(8, no, s, pill);
                top.setAlignment(Pos.CENTER_LEFT);
                Label veh = new Label(nz(j.plate()) + " · " + nz(j.model()));
                veh.getStyleClass().add("q-veh");
                Label own = new Label(nz(j.owner()) + " · " + nz(j.date()) + " · pos " + j.position());
                own.getStyleClass().add("q-own");
                VBox box = new VBox(3, top, veh, own);
                box.getStyleClass().add("q-card");
                setGraphic(box);
                setText(null);
            }
        });
        queue.getSelectionModel().selectedItemProperty().addListener((o, a, j) -> {
            if (j == null || j.state() == OilJob.State.DONE || j.state() == OilJob.State.TAKEN) return;
            if (core.job.get() != null && core.job.get().orderNo().equals(j.orderNo()) && core.job.get().position() == j.position()) return;
            core.select(j, () -> { if (step == Step.ORDER || step == Step.METER || step == Step.PRESET) { step = Step.ORDER; renderLcd(); } });
            if (step.ordinal() > Step.ORDER.ordinal() && step.ordinal() < Step.READY.ordinal()) step = Step.ORDER;
            renderLcd();
        });
        Label qTitle = new Label("Work orders");
        qTitle.getStyleClass().add("panel-title");
        Label qSub = new Label("Oil service positions from the DMS");
        qSub.getStyleClass().add("panel-sub");
        Button refresh = new Button("Refresh");
        refresh.getStyleClass().add("ghost");
        refresh.setOnAction(e -> core.refreshNow());
        Region s1 = new Region();
        HBox.setHgrow(s1, Priority.ALWAYS);
        HBox qHead = new HBox(8, new VBox(2, qTitle, qSub), s1, refresh);
        qHead.setAlignment(Pos.CENTER_LEFT);
        VBox left = new VBox(10, qHead, queue);
        VBox.setVgrow(queue, Priority.ALWAYS);
        left.getStyleClass().add("panel");
        left.setPrefWidth(340);
        left.setMinWidth(300);

        VBox meterBox = meterDevice();
        meterBox.setMaxHeight(Region.USE_PREF_SIZE);
        VBox meter = new VBox(meterBox);
        ScrollPane rightScroll = new ScrollPane(detail);
        rightScroll.setFitToWidth(true);
        rightScroll.getStyleClass().add("clear-scroll");
        detail.getStyleClass().add("detail");
        HBox.setHgrow(rightScroll, Priority.ALWAYS);
        HBox page = new HBox(16, left, meter, rightScroll);
        page.setPadding(new Insets(16));
        return page;
    }

    private Label pill(OilJob j) {
        Label p = new Label(switch (j.state()) {
            case NEW -> "New";
            case MINE -> "In work here";
            case TAKEN -> "At " + nz(j.takenBy());
            case DONE -> "Posted";
        });
        p.getStyleClass().addAll("pill", "pill-" + j.state().name().toLowerCase(Locale.ROOT));
        return p;
    }

    /** The handheld dispense meter: colour display, status LED, keypad and trigger. */
    private VBox meterDevice() {
        lcdTitle.getStyleClass().add("lcd-title");
        lcdMain.getStyleClass().add("lcd-main");
        lcdSub.getStyleClass().add("lcd-sub");
        lcdHint.getStyleClass().add("lcd-hint");
        lcdBar.getStyleClass().add("lcd-bar");
        lcdBar.setMaxWidth(Double.MAX_VALUE);
        Label lcdBrand = new Label("PULSE");
        lcdBrand.getStyleClass().add("lcd-brand");
        Region s = new Region();
        HBox.setHgrow(s, Priority.ALWAYS);
        Label sig = new Label("Wi-Fi ▂▄▆");
        sig.getStyleClass().add("lcd-brand");
        HBox lcdTop = new HBox(6, lcdBrand, s, sig);
        VBox screen = new VBox(8, lcdTop, lcdTitle, lcdMain, lcdSub, lcdBar, lcdHint);
        screen.getStyleClass().add("lcd");
        screen.setAlignment(Pos.TOP_CENTER);
        screen.setPrefHeight(250);

        led.getStyleClass().add("led");
        Label meterName = new Label("Pulse Pro Dispense Meter");
        meterName.getStyleClass().add("device-name");
        HBox devTop = new HBox(10, led, meterName);
        devTop.setAlignment(Pos.CENTER_LEFT);

        GridPane keys = new GridPane();
        keys.setHgap(10);
        keys.setVgap(10);
        keys.setAlignment(Pos.CENTER);
        String[] k = {"1", "2", "3", "4", "5", "6", "7", "8", "9", "✕", "0", "✓"};
        for (int i = 0; i < k.length; i++) {
            Button b = new Button(k[i]);
            b.getStyleClass().add("key");
            if (k[i].equals("✓")) b.getStyleClass().add("key-ok");
            if (k[i].equals("✕")) b.getStyleClass().add("key-x");
            String key = k[i];
            b.setOnAction(e -> key(key));
            b.setFocusTraversable(false);
            keys.add(b, i % 3, i / 3);
        }
        Button up = new Button("▲");
        Button down = new Button("▼");
        for (Button b : new Button[]{up, down}) {
            b.getStyleClass().addAll("key", "key-arrow");
            b.setFocusTraversable(false);
        }
        up.setOnAction(e -> key("UP"));
        down.setOnAction(e -> key("DOWN"));
        keys.add(up, 3, 0, 1, 2);
        keys.add(down, 3, 2, 1, 2);
        up.setMaxHeight(Double.MAX_VALUE);
        down.setMaxHeight(Double.MAX_VALUE);

        trigger.getStyleClass().add("trigger");
        trigger.setMaxWidth(Double.MAX_VALUE);
        trigger.setFocusTraversable(false);
        trigger.setOnMousePressed(e -> core.trigger(true));
        trigger.setOnMouseReleased(e -> core.trigger(false));

        Label help = new Label("Keyboard: digits, Enter = ✓, Esc = ✕, ↑/↓, hold Space = trigger");
        help.getStyleClass().add("device-help");
        VBox body = new VBox(14, devTop, screen, keys, trigger, help);
        body.getStyleClass().add("device");
        body.setPrefWidth(400);
        body.setMinWidth(380);
        body.setMaxWidth(420);
        return body;
    }

    public boolean handleKey(KeyEvent e) {
        if (!pages.getChildren().contains(pageMap.get("Dispense"))) return false;
        if (e.getTarget() instanceof TextInputControl) return false;
        KeyCode c = e.getCode();
        if (e.getEventType() == KeyEvent.KEY_RELEASED) {
            if (c == KeyCode.SPACE) { core.trigger(false); return true; }
            return false;
        }
        if (c == KeyCode.SPACE) { if (!core.triggerHeld()) core.trigger(true); return true; }
        if (c.isDigitKey()) { key(e.getText()); return true; }
        if (c == KeyCode.ENTER) { key("✓"); return true; }
        if (c == KeyCode.ESCAPE || c == KeyCode.BACK_SPACE) { key("✕"); return true; }
        if (c == KeyCode.UP) { key("UP"); return true; }
        if (c == KeyCode.DOWN) { key("DOWN"); return true; }
        return false;
    }

    private void key(String k) {
        switch (step) {
            case PIN -> {
                if (k.matches("\\d") && pinBuf.length() < 4) pinBuf.append(k);
                else if (k.equals("✕") && !pinBuf.isEmpty()) pinBuf.setLength(pinBuf.length() - 1);
                else if (k.equals("✓")) {
                    Optional<Technician> t = core.byPin(pinBuf.toString());
                    pinBuf.setLength(0);
                    if (t.isEmpty()) { flash("INVALID PIN"); return; }
                    core.technician.set(t.get());
                    lcdUser.setText("👤 " + t.get().name());
                    step = Step.ORDER;
                }
            }
            case ORDER -> {
                if (k.equals("✓")) step = Step.METER;
                else if (k.equals("✕")) logout();
                else if (k.equals("DOWN") || k.equals("UP")) cycleOrder(k.equals("DOWN") ? 1 : -1);
            }
            case METER -> {
                if (k.equals("UP") || k.equals("DOWN")) cycleMeter(k.equals("DOWN") ? 1 : -1);
                else if (k.equals("✓") && core.meter.get() != null) step = Step.PRESET;
                else if (k.equals("✕")) step = Step.ORDER;
            }
            case PRESET -> {
                if (k.equals("UP")) core.preset.set(Math.round((core.preset.get() + 0.1) * 10) / 10.0);
                else if (k.equals("DOWN")) core.preset.set(Math.max(0, Math.round((core.preset.get() - 0.1) * 10) / 10.0));
                else if (k.matches("\\d")) {
                    String cur = presetDigits + k;
                    presetDigits = cur.length() > 3 ? k : cur;
                    core.preset.set(Integer.parseInt(presetDigits) / 10.0);
                } else if (k.equals("✓")) {
                    presetDigits = "";
                    if (core.arm()) step = Step.READY;
                } else if (k.equals("✕")) { presetDigits = ""; step = Step.METER; }
            }
            case READY -> { if (k.equals("✕")) { core.cancel(); step = Step.ORDER; } }
            case RUN -> { if (k.equals("✕") || k.equals("✓")) core.stop(); }
            case DONE -> {
                if (k.equals("✓")) post();
                else if (k.equals("✕")) { core.cancel(); step = Step.ORDER; }
            }
        }
        renderLcd();
    }

    private String presetDigits = "";

    private void logout() {
        core.technician.set(null);
        lcdUser.setText("");
        step = Step.PIN;
    }

    private void cycleOrder(int dir) {
        List<OilJob> open = core.jobs.stream().filter(j -> j.state() == OilJob.State.NEW || j.state() == OilJob.State.MINE).toList();
        if (open.isEmpty()) return;
        int i = core.job.get() == null ? -1 : open.indexOf(open.stream().filter(j -> j.orderNo().equals(core.job.get().orderNo())).findFirst().orElse(null));
        OilJob n = open.get(Math.floorMod(i + dir, open.size()));
        queue.getSelectionModel().select(n);
        queue.scrollTo(n);
    }

    private void cycleMeter(int dir) {
        int i = core.meters.indexOf(core.meter.get());
        core.meter.set(core.meters.get(Math.floorMod(i + dir, core.meters.size())));
    }

    private void post() {
        core.post(core.job.get() == null ? "Manual" : "Preset · work order", () -> {
            step = Step.ORDER;
            queue.getSelectionModel().clearSelection();
            renderLcd();
        });
    }

    private void onPhase(Phase p) {
        switch (p) {
            case DISPENSING, PAUSED -> step = Step.RUN;
            case DONE -> step = Step.DONE;
            case IDLE -> { if (step.ordinal() >= Step.READY.ordinal()) step = core.technician.get() == null ? Step.PIN : Step.ORDER; }
            default -> { }
        }
        renderLcd();
        renderDetail();
    }

    private void flash(String msg) {
        lcdHint.setText(msg);
        lcdHint.getStyleClass().add("lcd-err");
        Timeline t = new Timeline(new KeyFrame(Duration.seconds(1.4), e -> { lcdHint.getStyleClass().remove("lcd-err"); renderLcd(); }));
        t.play();
    }

    private void renderLcd() {
        lcdBar.setVisible(false);
        lcdSub.setText("");
        String ledClass = "led-idle";
        switch (step) {
            case PIN -> {
                lcdTitle.setText("ENTER PIN");
                lcdMain.setText("● ".repeat(pinBuf.length()) + "_ ".repeat(4 - pinBuf.length()));
                lcdSub.setText("Technician identification");
                lcdHint.setText("✓ confirm   ✕ delete");
            }
            case ORDER -> {
                OilJob j = core.job.get();
                lcdTitle.setText("WORK ORDER");
                lcdMain.setText(j == null ? "— — —" : j.orderNo());
                lcdSub.setText(j == null ? "Select an order (▲▼ or list)" : nz(j.plate()) + " · pos " + j.position());
                lcdHint.setText(j == null ? "✓ dispense without order   ✕ log out" : "✓ confirm   ▲▼ next order   ✕ log out");
            }
            case METER -> {
                Meter m = core.meter.get();
                lcdTitle.setText("SELECT METER");
                lcdMain.setText(m == null ? "—" : "M" + m.no);
                lcdSub.setText(m == null ? "" : m.tank.fluid.name() + "\n" + m.tank.fluid.approvals());
                lcdHint.setText(match() ? "✓ matches recommendation" : "▲▼ change meter   ✓ confirm");
            }
            case PRESET -> {
                lcdTitle.setText("PRESET QUANTITY");
                lcdMain.setText(OilCore.fmt(core.preset.get()) + " L");
                lcdSub.setText(core.recommendation.get() == null ? "" : "Recommended " + OilCore.fmt(core.recommendation.get().litres()) + " L");
                lcdHint.setText("▲▼ ±0.1   digits   ✓ authorise");
            }
            case READY -> {
                lcdTitle.setText("AUTHORISED");
                lcdMain.setText("0.00 L");
                lcdSub.setText("Preset " + OilCore.fmt(core.preset.get()) + " L · M" + core.meter.get().no);
                lcdHint.setText("Pull the trigger to dispense");
                ledClass = "led-ready";
            }
            case RUN -> {
                boolean paused = core.phase.get() == Phase.PAUSED;
                lcdTitle.setText(paused ? "PAUSED — PULL TRIGGER" : "DISPENSING");
                lcdMain.setText(OilCore.fmt(core.dispensed.get()) + " L");
                lcdSub.setText("of " + OilCore.fmt(core.preset.get()) + " L · " + String.format(Locale.US, "%.1f", core.flow.get()) + " L/min");
                lcdBar.setVisible(true);
                lcdBar.setProgress(core.preset.get() > 0 ? core.dispensed.get() / core.preset.get() : 0);
                lcdHint.setText("✓ / ✕ stop");
                ledClass = paused ? "led-ready" : "led-run";
            }
            case DONE -> {
                lcdTitle.setText(core.inTolerance() ? "COMPLETE" : "COMPLETE — CHECK");
                lcdMain.setText(OilCore.fmt(core.dispensed.get()) + " L");
                lcdSub.setText(core.meter.get().tank.fluid.name());
                lcdBar.setVisible(true);
                lcdBar.setProgress(1);
                lcdHint.setText("✓ post to work order   ✕ discard");
                ledClass = "led-done";
            }
        }
        led.getStyleClass().removeAll("led-idle", "led-ready", "led-run", "led-done");
        led.getStyleClass().add(ledClass);
        trigger.setDisable(!(step == Step.READY || step == Step.RUN));
    }

    private boolean match() {
        return core.recommendation.get() != null && core.meter.get() != null && core.recommendation.get().fluid().equals(core.meter.get().tank.fluid);
    }

    // ------------------------------------------------------------------ detail panel

    private void renderDetail() {
        detail.getChildren().clear();
        OilJob j = core.job.get();
        if (j == null) {
            VBox empty = new VBox(10, title("No work order selected"),
                    muted("Pick an oil service from the queue, or log in on the meter and dispense without a work order."),
                    muted("Demo PINs: 1234 Max Mustermann · 2222 Tobias Reiter · 3333 Ayse Demir"));
            empty.getStyleClass().add("panel");
            detail.getChildren().addAll(empty, tanksMini());
            return;
        }
        Dossier d = core.dossier.get();
        GridPane veh = kv(new String[][]{
                {"Work order", j.orderNo() + " · pos " + j.position()}, {"Vehicle", d == null ? nz(j.model()) : nz(d.v("make")) + " " + nz(d.v("variant"))},
                {"Plate", nz(j.plate())}, {"VIN", nz(j.vin())}, {"Customer", nz(j.owner())},
                {"Engine", d == null ? "…" : nz(d.v("engine_code")) + " · " + nz(d.v("displacement")) + " · " + nz(d.v("fuel"))},
                {"Mileage", d == null || d.v("mileage") == null ? "—" : d.v("mileage") + " km"}, {"Advisor", nz(j.advisor())}});
        VBox vBox = new VBox(10, title("Vehicle"), veh);
        vBox.getStyleClass().add("panel");

        VBox recBox = new VBox(8, title("Recommended fluid"));
        recBox.getStyleClass().add("panel");
        OilCatalog.Recommendation r = core.recommendation.get();
        if (r == null) {
            recBox.getChildren().add(muted("Loading vehicle data…"));
        } else {
            Rectangle sw = new Rectangle(14, 40);
            sw.setArcWidth(4);
            sw.setArcHeight(4);
            sw.setStyle("-fx-fill: " + r.fluid().color() + ";");
            Label name = new Label(r.fluid().name());
            name.getStyleClass().add("rec-name");
            Label qty = new Label(OilCore.fmt(r.litres()) + " L");
            qty.getStyleClass().add("rec-qty");
            Region s = new Region();
            HBox.setHgrow(s, Priority.ALWAYS);
            HBox line = new HBox(12, sw, new VBox(2, name, muted(r.fluid().approvals())), s, qty);
            line.setAlignment(Pos.CENTER_LEFT);
            Label why = muted(r.reason());
            why.setWrapText(true);
            recBox.getChildren().addAll(line, why);
            if (core.meter.get() != null && !match()) {
                Label warn = new Label("⚠ Selected meter M" + core.meter.get().no + " has " + core.meter.get().tank.fluid.name() + " — not the recommended fluid");
                warn.getStyleClass().add("warn");
                warn.setWrapText(true);
                recBox.getChildren().add(warn);
            }
        }

        VBox act = new VBox(10, title("Dispense"));
        act.getStyleClass().add("panel");
        Meter m = core.meter.get();
        if (m != null) act.getChildren().add(tankRow(m.tank));
        GridPane sum = kv(new String[][]{{"Technician", core.technician.get() == null ? "not logged in" : core.technician.get().name()},
                {"Meter", m == null ? "—" : "M" + m.no + " · " + m.bay}, {"Preset", OilCore.fmt(core.preset.get()) + " L"},
                {"Dispensed", ""}, {"State", core.phase.get().name()}});
        Label live = new Label();
        live.getStyleClass().add("kv-v");
        live.textProperty().bind(Bindings.createStringBinding(() -> OilCore.fmt(core.dispensed.get()) + " L", core.dispensed));
        sum.add(live, 1, 3);
        act.getChildren().add(sum);
        Button postBtn = new Button("Post to work order");
        postBtn.getStyleClass().add("primary");
        postBtn.setDisable(core.phase.get() != Phase.DONE);
        postBtn.setOnAction(e -> post());
        Button cancel = new Button("Cancel");
        cancel.getStyleClass().add("ghost");
        cancel.setOnAction(e -> { core.cancel(); step = core.technician.get() == null ? Step.PIN : Step.ORDER; queue.getSelectionModel().clearSelection(); core.job.set(null); renderLcd(); });
        act.getChildren().add(new HBox(10, postBtn, cancel));
        detail.getChildren().addAll(vBox, recBox, act);
    }

    private Node tanksMini() {
        VBox box = new VBox(10, title("Bulk tanks"));
        box.getStyleClass().add("panel");
        for (Tank t : core.tanks) box.getChildren().add(tankRow(t));
        return box;
    }

    private Node tankRow(Tank t) {
        Label n = new Label(t.id + " · " + t.fluid.name());
        n.getStyleClass().add("tank-name");
        Label l = new Label();
        l.getStyleClass().add("tank-l");
        ProgressBar pb = new ProgressBar();
        pb.setMaxWidth(Double.MAX_VALUE);
        pb.getStyleClass().add("tank-bar");
        Runnable upd = () -> {
            pb.setProgress(t.level.get() / t.capacity);
            l.setText(String.format(Locale.US, "%.0f / %.0f L · %.0f%%", t.level.get(), t.capacity, t.percent()));
            pb.getStyleClass().removeAll("bar-low", "bar-crit");
            if (t.critical()) pb.getStyleClass().add("bar-crit");
            else if (t.low()) pb.getStyleClass().add("bar-low");
        };
        upd.run();
        t.level.addListener((o, a, b) -> upd.run());
        Region s = new Region();
        HBox.setHgrow(s, Priority.ALWAYS);
        return new VBox(4, new HBox(8, n, s, l), pb);
    }

    // ------------------------------------------------------------------ other pages

    private Node ordersPage() {
        TableView<OilJob> t = new TableView<>(core.jobs);
        JobSelection.keep(t.getSelectionModel(), core.jobs);
        t.getStyleClass().add("grid");
        t.getColumns().add(col("Work order", j -> j.orderNo(), 110));
        t.getColumns().add(col("Pos", j -> String.valueOf(j.position()), 60));
        t.getColumns().add(col("Plate", OilJob::plate, 120));
        t.getColumns().add(col("Vehicle", OilJob::model, 220));
        t.getColumns().add(col("Customer", OilJob::owner, 200));
        t.getColumns().add(col("Advisor", OilJob::advisor, 80));
        t.getColumns().add(col("Date", OilJob::date, 110));
        t.getColumns().add(col("Status", j -> switch (j.state()) {
            case NEW -> "New";
            case MINE -> "In work (" + core.sync.dLoc() + ")";
            case TAKEN -> "In work at " + nz(j.takenBy());
            case DONE -> "Posted by " + nz(j.takenBy());
        }, 200));
        t.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        t.setRowFactory(tv -> {
            TableRow<OilJob> row = new TableRow<>();
            row.setOnMouseClicked(e -> {
                if (e.getClickCount() == 2 && row.getItem() != null) {
                    show("Dispense");
                    queue.getSelectionModel().select(row.getItem());
                }
            });
            return row;
        });
        VBox v = new VBox(12, pageTitle("Work orders", "Open oil-service positions of the DMS · double-click to dispense"), t);
        VBox.setVgrow(t, Priority.ALWAYS);
        v.setPadding(new Insets(20));
        return v;
    }

    private Node inventoryPage() {
        FlowPane cards = new FlowPane(16, 16);
        for (Tank t : core.tanks) {
            VBox c = new VBox(10);
            c.getStyleClass().add("tank-card");
            c.setPrefWidth(330);
            Rectangle sw = new Rectangle(10, 34);
            sw.setStyle("-fx-fill: " + t.fluid.color() + ";");
            Label name = new Label(t.fluid.name());
            name.getStyleClass().add("rec-name");
            HBox head = new HBox(10, sw, new VBox(2, name, muted("Tank " + t.id + " · " + t.fluid.approvals())));
            Label big = new Label();
            big.getStyleClass().add("tank-big");
            Label state = new Label();
            Runnable upd = () -> {
                big.setText(String.format(Locale.US, "%.0f%%", t.percent()));
                state.setText(t.critical() ? "CRITICAL — order now" : t.low() ? "Below reorder point (" + (int) t.reorderAt + " L)" : "OK");
                state.getStyleClass().setAll(t.critical() ? "state-crit" : t.low() ? "state-low" : "state-ok");
            };
            upd.run();
            t.level.addListener((o, a, b) -> upd.run());
            Button order = new Button("Order delivery");
            order.getStyleClass().add("ghost");
            order.setOnAction(e -> core.refill(t, t.capacity * 0.95 - t.level.get()));
            c.getChildren().addAll(head, big, tankRow(t), state, order);
            cards.getChildren().add(c);
        }
        Label today = new Label();
        today.getStyleClass().add("panel-sub");
        Runnable upd = () -> today.setText(String.format(Locale.US, "Today: %d dispenses · %.1f L", core.jobsToday(), core.litresToday()));
        upd.run();
        core.transactions.addListener((javafx.collections.ListChangeListener<Transaction>) c -> upd.run());
        VBox v = new VBox(14, pageTitle("Inventory", "Bulk tank levels with reorder points"), today, cards);
        v.setPadding(new Insets(20));
        ScrollPane sp = new ScrollPane(v);
        sp.setFitToWidth(true);
        sp.getStyleClass().add("clear-scroll");
        return sp;
    }

    private Node activityPage() {
        TableView<Transaction> t = new TableView<>(core.transactions);
        t.getStyleClass().add("grid");
        t.getColumns().add(tcol("Time", Transaction::time, 150));
        t.getColumns().add(tcol("Work order", Transaction::orderNo, 110));
        t.getColumns().add(tcol("Plate", Transaction::plate, 110));
        t.getColumns().add(tcol("Technician", Transaction::technician, 150));
        t.getColumns().add(tcol("Fluid", Transaction::fluid, 170));
        t.getColumns().add(tcol("Meter", Transaction::meter, 80));
        t.getColumns().add(tcol("Preset L", x -> x.preset() > 0 ? OilCore.fmt(x.preset()) : "open", 80));
        t.getColumns().add(tcol("Dispensed L", x -> OilCore.fmt(x.dispensed()), 90));
        t.getColumns().add(tcol("Mode", Transaction::mode, 140));
        t.getColumns().add(tcol("Result", Transaction::result, 80));
        t.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        t.setPlaceholder(muted("No dispenses recorded yet"));
        VBox v = new VBox(12, pageTitle("Activity", "Every dispense: who, what, where, when — log " + core.logFile()), t);
        VBox.setVgrow(t, Priority.ALWAYS);
        v.setPadding(new Insets(20));
        return v;
    }

    private Node settingsPage() {
        Slider speed = new Slider(1, 6, core.speed.get());
        speed.setMajorTickUnit(1);
        speed.setMinorTickCount(0);
        speed.setSnapToTicks(true);
        speed.setShowTickLabels(true);
        speed.valueProperty().bindBidirectional(core.speed);
        speed.setPrefWidth(320);
        GridPane g = kv(new String[][]{{"DMS link", "NETMAN " + core.sync.endpoint()}, {"Station (DLoc)", core.sync.dLoc()},
                {"Device ID", OilSync.DID}, {"Meters", core.meters.size() + " · oil bars Bay 1-3 / Bay 4-6"},
                {"Tolerance", "−0.10 L … +0.15 L of preset"}});
        VBox users = new VBox(6);
        for (Technician t : core.technicians) users.getChildren().add(new Label(t.name() + " · " + t.role() + " · PIN " + t.pin()));
        VBox p1 = new VBox(10, title("System"), g);
        p1.getStyleClass().add("panel");
        VBox p2 = new VBox(10, title("Simulation speed (1 = real time)"), speed);
        p2.getStyleClass().add("panel");
        VBox p3 = new VBox(10, title("Users"), users);
        p3.getStyleClass().add("panel");
        VBox v = new VBox(14, pageTitle("Settings", "Hub, meters and users"), p1, p2, p3);
        v.setPadding(new Insets(20));
        v.setMaxWidth(720);
        return v;
    }

    // ------------------------------------------------------------------ helpers

    private void toast(String msg) {
        Label l = new Label(msg);
        l.getStyleClass().add("toast");
        l.setWrapText(true);
        l.setMaxWidth(420);
        toastBox.getChildren().add(0, l);
        Timeline t = new Timeline(new KeyFrame(Duration.seconds(5), e -> toastBox.getChildren().remove(l)));
        t.play();
    }

    private static <T> TableColumn<OilJob, String> col(String name, java.util.function.Function<OilJob, String> f, double w) {
        TableColumn<OilJob, String> c = new TableColumn<>(name);
        c.setCellValueFactory(d -> new javafx.beans.property.SimpleStringProperty(nz(f.apply(d.getValue()))));
        c.setPrefWidth(w);
        return c;
    }

    private static TableColumn<Transaction, String> tcol(String name, java.util.function.Function<Transaction, String> f, double w) {
        TableColumn<Transaction, String> c = new TableColumn<>(name);
        c.setCellValueFactory(d -> new javafx.beans.property.SimpleStringProperty(nz(f.apply(d.getValue()))));
        c.setPrefWidth(w);
        return c;
    }

    private static Node pageTitle(String t, String sub) {
        Label a = new Label(t);
        a.getStyleClass().add("page-title");
        Label b = new Label(sub);
        b.getStyleClass().add("panel-sub");
        return new VBox(2, a, b);
    }

    private static Label title(String s) {
        Label l = new Label(s);
        l.getStyleClass().add("panel-title");
        return l;
    }

    private static Label muted(String s) {
        Label l = new Label(s);
        l.getStyleClass().add("muted");
        l.setWrapText(true);
        return l;
    }

    private static GridPane kv(String[][] rows) {
        GridPane g = new GridPane();
        g.setHgap(14);
        g.setVgap(6);
        for (int i = 0; i < rows.length; i++) {
            Label k = new Label(rows[i][0]);
            k.getStyleClass().add("kv-k");
            k.setMinWidth(Region.USE_PREF_SIZE);
            Label v = new Label(rows[i][1]);
            v.getStyleClass().add("kv-v");
            v.setWrapText(true);
            g.add(k, 0, i);
            g.add(v, 1, i);
        }
        return g;
    }

    static String nz(String s) {
        return s == null || s.isBlank() ? "—" : s;
    }
}
