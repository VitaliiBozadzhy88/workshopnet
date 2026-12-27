package com.workshopnet.diag;

import com.workshopnet.diag.DiagCore.*;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;

/**
 * Beissbarth diagnosis station in the dark Beissbarth ICperform style: a step guide on the left
 * (Order → Connection → Identification → Quick test → Fault codes → Live data → Functions → Result),
 * large touch buttons, system cards with traffic-light state, guided repair and live data graph.
 */
public class BeissbarthDiagView extends DiagScreen {

    private static final String[] STEPS = {"Order", "Connection", "Identification", "Quick test", "Fault codes", "Live data", "Functions", "Result"};
    private int step = 0;
    private String fn = "Actuator tests";
    private final VBox stepper = new VBox(6);
    private final Button action = new Button();

    public BeissbarthDiagView(DiagCore core) {
        super(core, "bd", Color.web("#10161c"), Color.web("#26313b"), Color.web("#aeb8c2"),
                Color.web("#00c3ff"), Color.web("#ffb000"), Color.web("#3ddc6a"), Color.web("#ff5a5a"));
        build();
        renderVehicle();
        refreshCenter();
    }

    private void build() {
        root.getStyleClass().add("bd-root");
        Label brand = new Label("BEISSBARTH");
        brand.getStyleClass().add("bd-brand");
        brand.setMinWidth(Region.USE_PREF_SIZE);
        Label chip = new Label(core.model);
        chip.getStyleClass().add("bd-chip");
        chip.setMinWidth(Region.USE_PREF_SIZE);
        vehicle.getStyleClass().add("bd-vehicle");
        vehicle.setMinWidth(0);
        HBox top = new HBox(14, brand, chip, vehicle, grow(), vciLabel("bd-vci"), netLabel("bd-net"), techBox(), clock("bd-clock", "HH:mm"));
        top.setAlignment(Pos.CENTER_LEFT);
        top.getStyleClass().add("bd-top");
        root.setTop(top);
        stepper.getStyleClass().add("bd-stepper");
        stepper.setPrefWidth(220);
        root.setLeft(stepper);

        Label prompt = new Label();
        prompt.textProperty().bind(core.prompt);
        prompt.getStyleClass().add("bd-prompt");
        prompt.setMaxWidth(Double.MAX_VALUE);
        prompt.setWrapText(true);
        action.getStyleClass().addAll("bd-big", "bd-primary");
        action.setOnAction(e -> forward());
        HBox bar = new HBox(12, btn("Cancel", "bd-big bd-danger", core::cancel), btn("◀ Back", "bd-big bd-btn", this::backStep),
                btn("Scan", "bd-big bd-btn", () -> { core.scan(); step = 3; refreshCenter(); }),
                btn("Clear faults", "bd-big bd-btn", () -> core.clear(null)), grow(), action);
        bar.setAlignment(Pos.CENTER_LEFT);
        StackPane st = new StackPane(content, toasts);
        VBox center = new VBox(14, prompt, st, bar);
        VBox.setVgrow(st, Priority.ALWAYS);
        center.setPadding(new Insets(18));
        root.setCenter(center);
    }

    private void forward() {
        switch (step) {
            case 1 -> { if (!core.vci.get()) core.connect(); if (core.vci.get()) step = 2; }
            case 2 -> { if (core.csmRequired && !core.secured.get()) { toast("Protected gateway: log in first or continue read-only with Quick test"); } core.scan(); step = 3; }
            case 3, 4, 5 -> step++;
            case 6 -> { core.toResult(); if (core.phase.get() == Phase.RESULT) step = 7; }
            case 7 -> core.post(null);
            default -> { }
        }
        refreshCenter();
    }

    private void backStep() {
        if (core.busy()) return;
        if (core.phase.get() == Phase.RESULT) core.back();
        step = Math.max(core.phase.get() == Phase.IDLE ? 0 : 1, step - 1);
        if (step == 0) showingOrders = true;
        refreshCenter();
    }

    @Override
    protected void continueOrSend() { forward(); }

    @Override
    protected void refreshCenter() {
        live.clear();
        if (ordersShown()) step = 0;
        else if (core.phase.get() == Phase.RESULT) step = 7;
        else if (step == 0) step = core.phase.get() == Phase.CONNECT ? 1 : 3;
        if (core.phase.get() == Phase.SCANNING) step = 3;
        if (step == 7 && core.phase.get() != Phase.RESULT) step = 6;
        renderSteps();
        Node n = switch (step) {
            case 0 -> ordersTable("Diagnosis jobs from the work orders", () -> { step = 1; showingOrders = false; refreshCenter(); });
            case 1 -> card(connectPanel());
            case 2 -> card(new VBox(20, vehiclePanel(), core.csmRequired && !core.secured.get() ? csmBox() : key(core.csmRequired ? "Gateway unlocked · " + core.csmUser : "No protected gateway")));
            case 3 -> quickTest();
            case 4 -> faultPage();
            case 5 -> liveData();
            case 6 -> functions();
            default -> card(protocolPanel());
        };
        content.getChildren().setAll(n);
        action.setText(switch (step) {
            case 0 -> "Select order";
            case 1 -> core.vci.get() ? "Identification ▶" : "Connect ▶";
            case 2 -> "Start quick test ▶";
            case 3 -> core.phase.get() == Phase.SCANNING ? "Scanning…" : "Fault codes ▶";
            case 4 -> "Live data ▶";
            case 5 -> "Functions ▶";
            case 6 -> "Result ▶";
            default -> core.job.get() == null ? "Finish ▶" : "Send to DMS ▶";
        });
        action.setDisable(step == 0 || core.phase.get() == Phase.SCANNING);
    }

    private void renderSteps() {
        stepper.getChildren().clear();
        for (int i = 0; i < STEPS.length; i++) {
            Label num = new Label(i < step ? "✓" : String.valueOf(i + 1));
            num.getStyleClass().add("bd-step-num");
            Label tx = new Label(STEPS[i]);
            tx.getStyleClass().add("bd-step-text");
            HBox h = new HBox(12, num, tx);
            h.setAlignment(Pos.CENTER_LEFT);
            h.getStyleClass().add("bd-step");
            if (i == step) h.getStyleClass().add("bd-step-active");
            if (i < step) h.getStyleClass().add("bd-step-done");
            int target = i;
            h.setOnMouseClicked(e -> {
                if (core.phase.get() == Phase.IDLE || core.busy()) return;
                if (target >= 3 && core.scans == 0) { toast("Run the quick test first"); return; }
                if (target == 7) { core.toResult(); if (core.phase.get() != Phase.RESULT) return; }
                else if (core.phase.get() == Phase.RESULT) core.back();
                step = target;
                showingOrders = target == 0;
                refreshCenter();
            });
            stepper.getChildren().add(h);
        }
        Region s = new Region();
        VBox.setVgrow(s, Priority.ALWAYS);
        Label info = new Label("Diagnosis · VCI over OBD\nRead → repair → clear\n→ read again\nEnter continue · F6 scan\nF7 clear · Esc cancel");
        info.getStyleClass().add("bd-muted");
        stepper.getChildren().addAll(s, info);
    }

    /** Quick test: system cards with traffic-light state. */
    private Node quickTest() {
        TilePane tiles = new TilePane(12, 12);
        tiles.setPrefColumns(4);
        for (Unit u : core.units) {
            int n = core.faultsOf(u).size();
            Label name = new Label(u.name());
            name.getStyleClass().add("bd-sys-name");
            name.setWrapText(true);
            Label st = new Label(!u.scanned ? (core.phase.get() == Phase.SCANNING ? "reading…" : u.scanState) : n == 0 ? "● no fault" : "● " + n + " fault" + (n > 1 ? "s" : ""));
            st.getStyleClass().add(!u.scanned ? "bd-muted" : n == 0 ? "bd-ok" : "bd-bad");
            Label addr = key(u.ecu.address() + " · " + u.ecu.group().label);
            VBox c = new VBox(6, name, addr, st);
            c.getStyleClass().add("bd-sys");
            if (u.scanned && n > 0) c.getStyleClass().add("bd-sys-bad");
            if (u.scanned && n == 0) c.getStyleClass().add("bd-sys-ok");
            c.setPrefSize(250, 110);
            c.setOnMouseClicked(e -> { if (core.scans > 0) { core.unit.set(u); step = 4; refreshCenter(); } });
            tiles.getChildren().add(c);
        }
        long bad = core.units.stream().filter(u -> u.scanned && !core.faultsOf(u).isEmpty()).count();
        Label sum = new Label(core.scans == 0 && core.phase.get() != Phase.SCANNING ? "Quick test not started"
                : core.units.size() + " systems · " + bad + " with faults · " + core.openFaults().size() + " fault code(s)");
        sum.getStyleClass().add("bd-h");
        return scroll(card(new VBox(14, new HBox(12, sum, grow(), btn(core.scans == 0 ? "Start quick test" : "Read again", "bd-btn", core::scan)), scanBar(), tiles)));
    }

    private Node faultPage() {
        TableView<Fault> t = faultTable(null, true);
        VBox detail = new VBox();
        t.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> { live.clear(); detail.getChildren().setAll(faultDetail(b, true)); });
        Fault sel = core.fault.get() != null && core.fault.get().present ? core.fault.get()
                : core.openFaults().stream().filter(f -> core.unit.get() == null || f.unit == core.unit.get()).findFirst().orElse(core.openFaults().stream().findFirst().orElse(null));
        if (sel != null) t.getSelectionModel().select(sel);
        detail.getChildren().setAll(faultDetail(sel, true));
        VBox left = new VBox(12, h("Fault codes — all systems"), t, readinessPanel());
        left.getStyleClass().add("bd-card");
        HBox.setHgrow(left, Priority.ALWAYS);
        VBox right = new VBox(detail);
        right.getStyleClass().add("bd-card");
        right.setPrefWidth(520);
        return new HBox(14, scroll(left), scroll(right));
    }

    private Node liveData() {
        Unit u = core.unit.get() != null ? core.unit.get() : core.units.getFirst();
        HBox pick = new HBox(6);
        for (Unit x : core.units) {
            Button b = btn(x.ecu.id(), "bd-chipbtn", () -> { core.unit.set(x); refreshCenter(); });
            if (x == u) b.getStyleClass().add("bd-chipbtn-active");
            pick.getChildren().add(b);
        }
        return scroll(card(new VBox(12, h("Live data · " + u.name()), pick, liveValues(u, 240))));
    }

    private Node functions() {
        Unit u = core.unit.get() != null ? core.unit.get() : core.units.getFirst();
        HBox tabs = new HBox(6);
        for (String t : new String[]{"Actuator tests", "Adjustments", "Service functions", "Coding", "Control unit data", "History"}) {
            Button b = btn(t, "bd-chipbtn", () -> { fn = t; refreshCenter(); });
            if (t.equals(fn)) b.getStyleClass().add("bd-chipbtn-active");
            tabs.getChildren().add(b);
        }
        ComboBox<Unit> pick = new ComboBox<>(javafx.collections.FXCollections.observableArrayList(core.units));
        pick.setConverter(new javafx.util.StringConverter<>() {
            public String toString(Unit x) { return x == null ? "" : x.name(); }
            public Unit fromString(String s) { return null; }
        });
        pick.setValue(u);
        pick.valueProperty().addListener((o, a, b) -> { if (b != null) { core.unit.set(b); refreshCenter(); } });
        Node body = switch (fn) {
            case "Adjustments" -> servicePanel(u, "Adjustments / settings");
            case "Service functions" -> new VBox(12, servicePanel(null, "Service interval reset"), servicePanel(u, "Special functions"));
            case "Coding" -> codingPanel(u);
            case "Control unit data" -> identPanel(u);
            case "History" -> historyPanel("Functions performed");
            default -> actuatorPanel(u);
        };
        HBox head = new HBox(12, h("Functions"), pick, grow(), tabs);
        head.setAlignment(Pos.CENTER_LEFT);
        return scroll(card(new VBox(14, head, body)));
    }

    private Node card(Node n) {
        VBox v = new VBox(n);
        v.getStyleClass().add("bd-card");
        v.setPadding(new Insets(20));
        return v;
    }
}
