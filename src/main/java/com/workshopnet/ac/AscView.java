package com.workshopnet.ac;

import com.workshopnet.ac.AcCore.*;
import com.workshopnet.oil.OilJob;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.scene.shape.Circle;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * Dometic WAECO AirConServiceCenter ASC 5500 G RPA: the unit front as the technician sees it — LP / HP
 * manometers, status lamps (Fill red, Evacuate blue, ECO yellow, Suction green), the backlit 4-line display
 * with cursor keys, ENTER, STOP, C and digit keys, and the built-in printer. Menu tree: user code →
 * standby (refrigerant, PAG, UV, time) → basic menu (Work orders · Short selection · Free selection ·
 * Other selections: database, int. vessel filling, flushing, service). The side panel is the ASC Wi-Fi kit
 * browser view (work orders, programme, unit stock).
 */
public class AscView extends AcScreen {

    private static final Map<String, String> CODES = new LinkedHashMap<>();

    static {
        CODES.put("1111", "Max Mustermann");
        CODES.put("2222", "Lena Vogt");
        CODES.put("3333", "Ayse Demir");
        CODES.put("4444", "Jan Kowalski");
        CODES.put("5555", "Ivan Petrenko");
    }

    private String mode = "LOGIN";
    private int cursor, offset;
    private String input = "";
    private String flash = "";
    private boolean stopArmed;
    private final Label[] lcd = new Label[4];
    private final Circle ledFill = led(), ledEvac = led(), ledEco = led(), ledSuck = led();
    private final TabPane side = new TabPane();
    private String sideTab = "Work orders";
    private List<OilJob> jobView = List.of();

    public AscView(AcCore core) {
        super(core, "asc");
        build();
        renderVehicle();
        refreshCenter();
        core.tick.addListener((o, a, b) -> { if (b.intValue() % 6 == 0) renderLcd(); });
        core.phase.addListener((o, a, b) -> {
            switch (b) {
                case SETUP -> { if (mode.equals("JOBS") || mode.equals("BASIC") || mode.equals("STANDBY") || mode.equals("RUN") || mode.equals("DEC")) { mode = "SHORT"; cursor = 1; input = ""; } }
                case RUNNING -> mode = "RUN";
                case DECISION -> mode = "DEC";
                case RESULT -> mode = "RESULT";
                case IDLE -> { if (!mode.equals("LOGIN")) { mode = "STANDBY"; cursor = 0; } }
            }
            renderLcd();
        });
    }

    private static Circle led() {
        Circle c = new Circle(9);
        c.setStroke(Color.web("#222"));
        return c;
    }

    private void build() {
        root.getStyleClass().add("asc-root");
        Label brand = new Label("DOMETIC  WAECO");
        brand.getStyleClass().add("asc-brand");
        brand.setMinWidth(Region.USE_PREF_SIZE);
        Label dev = new Label("AirConServiceCenter " + core.model.replace("Waeco ", "").replace("WAECO ", ""));
        dev.getStyleClass().add("asc-device");
        dev.setMinWidth(Region.USE_PREF_SIZE);
        vehicle.getStyleClass().add("asc-vehicle");
        vehicle.setMinWidth(0);
        HBox top = new HBox(14, brand, dev, vehicle, grow(), netLabel("asc-net"), techBox(), clock("asc-clock", "HH:mm"));
        top.setAlignment(Pos.CENTER_LEFT);
        top.getStyleClass().add("asc-top");
        root.setTop(top);

        // ---- unit front
        Manometer lpG = new Manometer("LP", -1, 10, Color.web("#1f5fbf"), Color.WHITE, Color.web("#222"), () -> core.lp);
        Manometer hpG = new Manometer("HP", -1, 30, Color.web("#c62828"), Color.WHITE, Color.web("#222"), () -> core.hp);
        lpG.setPrefSize(190, 190);
        hpG.setPrefSize(190, 190);
        core.tick.addListener((o, a, b) -> { if (b.intValue() % 3 == 0) { lpG.draw(); hpG.draw(); leds(); } });
        VBox lamps = new VBox(10, lamp(ledFill, "Fill"), lamp(ledEvac, "Evacuate"), lamp(ledEco, "ECO"), lamp(ledSuck, "Suction"));
        lamps.setAlignment(Pos.CENTER_LEFT);
        HBox gauges = new HBox(20, lpG, hpG, lamps);
        gauges.setAlignment(Pos.CENTER);

        VBox screen = new VBox(2);
        for (int i = 0; i < 4; i++) {
            lcd[i] = new Label();
            lcd[i].getStyleClass().add("asc-lcd-line");
            lcd[i].setMinWidth(Region.USE_PREF_SIZE);
            screen.getChildren().add(lcd[i]);
        }
        screen.getStyleClass().add("asc-lcd");
        GridPane pad = new GridPane();
        pad.setHgap(6);
        pad.setVgap(6);
        String[][] keys = {{"7", "8", "9", "▲"}, {"4", "5", "6", "▼"}, {"1", "2", "3", "◀"}, {"C", "0", "ⓘ", "▶"}};
        for (int r = 0; r < 4; r++) for (int c = 0; c < 4; c++) {
            String k = keys[r][c];
            Button b = btn(k, "asc-key", () -> press(k));
            b.setPrefSize(52, 42);
            pad.add(b, c, r);
        }
        Button enter = btn("ENTER", "asc-key asc-enter", () -> press("ENTER"));
        enter.setPrefSize(84, 90);
        Button stop = btn("STOP", "asc-key asc-stop", () -> press("STOP"));
        stop.setPrefSize(84, 90);
        pad.add(enter, 4, 0, 1, 2);
        pad.add(stop, 4, 2, 1, 2);
        HBox panel = new HBox(24, screen, pad);
        panel.setAlignment(Pos.CENTER);
        VBox paper = new VBox(6);
        ListView<String> pr = new ListView<>(core.printout);
        pr.getStyleClass().add("asc-paper");
        pr.setPrefSize(300, 470);
        Label pl = new Label("Printer");
        pl.getStyleClass().add("asc-h");
        paper.getChildren().addAll(pl, pr);
        VBox front = new VBox(22, gauges, panel);
        front.getStyleClass().add("asc-front");
        front.setAlignment(Pos.TOP_CENTER);
        HBox unit = new HBox(18, front, paper);
        unit.setAlignment(Pos.TOP_CENTER);

        side.getStyleClass().add("asc-side");
        side.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        side.setPrefWidth(560);
        side.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> { if (b != null) sideTab = b.getText(); });
        StackPane st = new StackPane(new HBox(16, scroll(unit), side), toasts);
        HBox.setHgrow(side, Priority.ALWAYS);
        st.setPadding(new Insets(14));
        root.setCenter(st);
        renderLcd();
    }

    private HBox lamp(Circle c, String t) {
        Label l = new Label(t);
        l.getStyleClass().add("asc-label");
        HBox h = new HBox(8, c, l);
        h.setAlignment(Pos.CENTER_LEFT);
        return h;
    }

    private void leds() {
        Step s = core.current.get();
        boolean run = core.phase.get() == Phase.RUNNING && !core.paused.get();
        boolean blink = (core.tick.get() / 20) % 2 == 0;
        ledFill.setFill(run && s != null && (s == Step.OIL || s == Step.UV || s == Step.CHARGE) ? Color.web("#ff2a2a") : Color.web("#4a1a1a"));
        ledEvac.setFill(run && s != null && (s == Step.VACUUM || s == Step.LEAK) ? Color.web("#2a7bff") : Color.web("#1a2a4a"));
        ledEco.setFill((run && s == Step.HOSES) || (core.phase.get() == Phase.DECISION && blink) ? Color.web("#ffd400") : Color.web("#4a4214"));
        ledSuck.setFill(run && s != null && (s == Step.IDENT || s == Step.RECOVER || s == Step.RISE || s == Step.DRAIN) ? Color.web("#2adf4a") : Color.web("#1a3a1e"));
    }

    @Override
    protected void refreshCenter() {
        live.clear();
        side.getTabs().clear();
        side.getTabs().add(new Tab("Work orders", ordersTable("Wi-Fi kit · jobs", () -> { mode = "SHORT"; cursor = 1; renderLcd(); })));
        if (core.spec != null) {
            Node prog = core.phase.get() == Phase.SETUP ? new VBox(18, vehiclePanel(true), programPanel()) : new VBox(18, vehiclePanel(false), stepList());
            side.getTabs().add(new Tab("Service", scroll(pad(prog))));
        }
        if (core.decision.get() != Decision.NONE) side.getTabs().add(new Tab("⚠ Message", scroll(pad(decisionPanel()))));
        if (core.phase.get() == Phase.RESULT) side.getTabs().add(new Tab("Result", scroll(pad(protocolPanel()))));
        if (core.runs.get(Step.PERF).state != StepState.PLANNED && core.runs.get(Step.PERF).state != StepState.SKIPPED && core.spec != null)
            side.getTabs().add(new Tab("Performance", scroll(pad(perfPanel()))));
        side.getTabs().add(new Tab("Unit", scroll(pad(new VBox(18, machinePanel(), users())))));
        side.getTabs().add(new Tab("Log", pad(logPanel())));
        String want = core.decision.get() != Decision.NONE ? "⚠ Message" : core.phase.get() == Phase.RESULT ? "Result"
                : core.phase.get() == Phase.SETUP || core.phase.get() == Phase.RUNNING ? (sideTab.equals("Work orders") ? "Service" : sideTab) : sideTab;
        side.getTabs().stream().filter(t -> t.getText().equals(want)).findFirst().ifPresent(t -> side.getSelectionModel().select(t));
        renderLcd();
    }

    private Node pad(Node n) {
        VBox v = new VBox(n);
        v.setPadding(new Insets(14));
        return v;
    }

    private Node users() {
        GridPane g = grid();
        g.addRow(0, th("User code"), th("User"));
        int r = 1;
        for (var e : CODES.entrySet()) g.addRow(r++, td(e.getKey()), td(e.getValue()));
        Label n = key("Service menu password 9786 (administrator). Default code 0000 disables the user function.");
        n.setWrapText(true);
        return new VBox(10, h("User codes"), g, n);
    }

    // ------------------------------------------------------------------ display

    private void renderLcd() {
        String[] l = lines();
        for (int i = 0; i < 4; i++) lcd[i].setText(pad20(i < l.length ? l[i] : ""));
    }

    private static String pad20(String s) {
        if (s.length() > 20) return s.substring(0, 20);
        return s + " ".repeat(20 - s.length());
    }

    private String sel(int i, String s) { return (i == cursor ? ">" : " ") + s; }

    private String[] lines() {
        if (!flash.isEmpty()) return flash.split("\n");
        LocalDateTime now = LocalDateTime.now();
        return switch (mode) {
            case "LOGIN" -> new String[]{"Dometic WAECO", "ENTER USER CODE", "Code: " + "*".repeat(input.length()) + "_", "ENTER=ok  C=delete"};
            case "STANDBY" -> new String[]{String.format("%-10s%7.0f g", core.machineRefrigerant, core.tankG), String.format("PAG oil  %8.0f ml", core.pagMl),
                    String.format("UV tracer%8.0f ml", core.uvMl), now.format(DateTimeFormatter.ofPattern("dd.MM.yy")) + "       " + now.format(DateTimeFormatter.ofPattern("HH:mm"))};
            case "BASIC" -> menu(List.of("Work orders", "Short selection", "Free selection", "Other selections"));
            case "OTHER" -> menu(List.of("Database", "Int. vessel filling", "Flushing", "Service", "Change user"));
            case "JOBS" -> {
                jobView = core.jobs.stream().filter(j -> j.state() == OilJob.State.NEW || j.state() == OilJob.State.MINE).toList();
                if (jobView.isEmpty()) yield new String[]{"Work orders", "no open A/C jobs", "", "STOP=back"};
                List<String> items = new ArrayList<>();
                for (OilJob j : jobView) items.add(j.orderNo() + " " + nz(j.plate()));
                yield menu(items);
            }
            case "SHORT" -> core.spec == null ? new String[]{"Short selection", "no vehicle selected", "-> Work orders or", "   Database"}
                    : new String[]{trim(core.spec.make() + " " + core.spec.model()),
                    sel(1, "Quantity " + (cursor == 1 && !input.isEmpty() ? input + "_" : core.setCharge) + " g"),
                    sel(2, core.hoses == Hoses.BOTH ? "HP/LP PORT" : core.hoses == Hoses.HP ? "HP PORT" : "LP PORT"),
                    "ENTER = start " + AcCore.mmss(core.plannedSeconds()).substring(0, 2) + "min"};
            case "FREE" -> menu(freeRows());
            case "DB" -> menu(List.of("VW Golf 8      500g", "VW Polo VI     420g", "Ford Galaxy    680g", "MB A W177      480g", "BMW 7 G11      750g", "Toyota RAV4 H  450g"));
            case "FILL" -> new String[]{"Int. vessel filling", "Set the quantity,", "then confirm!", "Qty: " + (input.isEmpty() ? "4000" : input) + " g"};
            case "FLUSH" -> menu(List.of("Full flushing", "Fast flushing"));
            case "SERVICE" -> new String[]{String.format("Pump oil %4.1f/60h", core.pumpOilH), String.format("Filter %5.1f/150kg", core.filterKg),
                    String.format("Used oil %6.0f ml", core.usedOilMl), String.format("Services %8d", core.services)};
            case "RUN" -> runLines();
            case "DEC" -> decLines();
            case "RESULT" -> new String[]{"Service finished", "Result: " + (core.passed() ? "OK" : "NOT OK"), core.job.get() == null ? "ENTER = finish" : "ENTER = send to DMS", "STOP = discard"};
            default -> new String[]{"", "", "", ""};
        };
    }

    private String trim(String s) { return s.length() > 20 ? s.substring(0, 20) : s; }

    private List<String> freeRows() {
        return List.of(yn("Recovery", core.selected.contains(Step.RECOVER)), yn("Vacuum " + core.setVacuumMin + "min", core.selected.contains(Step.VACUUM)),
                yn("Leak test " + core.setLeakMin + "min", core.selected.contains(Step.LEAK)), yn("Fresh oil", core.selected.contains(Step.OIL)),
                yn("UV additive", core.selected.contains(Step.UV)), yn("Filling", core.selected.contains(Step.CHARGE)),
                yn("Perf. test", core.selected.contains(Step.PERF)), "START");
    }

    private static String yn(String s, boolean on) { return String.format("%-14s%s", s, on ? "YES" : " NO"); }

    private String[] menu(List<String> items) {
        if (cursor >= items.size()) cursor = items.size() - 1;
        if (cursor < 0) cursor = 0;
        if (cursor < offset) offset = cursor;
        if (cursor > offset + 3) offset = cursor - 3;
        String[] out = new String[4];
        for (int i = 0; i < 4; i++) {
            int k = offset + i;
            out[i] = k < items.size() ? sel(k, items.get(k)) : "";
        }
        return out;
    }

    private String[] runLines() {
        Step s = core.current.get();
        if (s == null) return new String[]{"Please wait!", "", "", ""};
        if (stopArmed) return new String[]{"Stop?", "ENTER = continue", "STOP  = abort", ""};
        int n = (int) Math.round(core.stepProgress * 12);
        String bar = "[" + "#".repeat(n) + ".".repeat(12 - n) + "]" + String.format("%3d%%", (int) (core.stepProgress * 100));
        String l1 = switch (s) {
            case IDENT -> "Refrigerant Test";
            case RECOVER -> "Recovery";
            case RISE -> "Pressure rise test";
            case DRAIN -> "Draining used oil";
            case VACUUM -> "Evacuation";
            case LEAK -> "Leak test";
            case OIL -> "Fresh oil";
            case UV -> "UV additive";
            case CHARGE -> "Filling";
            case HOSES -> "Emptying hoses";
            case PERF -> "Performance test";
        };
        if (core.paused.get()) l1 = "PAUSE - " + l1;
        String l2 = switch (s) {
            case IDENT -> core.stepProgress < 1 ? "Please wait!" : "OK!";
            case VACUUM -> String.format("%6.1f mbar  %2.0f/%dm", core.absMbar, core.vacuumMin, core.setVacuumMin);
            case LEAK -> String.format("rise %5.1f mbar", core.holdRise);
            case PERF -> String.format("LP%4.1f HP%5.1f %4.1fC", core.lp, core.hp, core.vent);
            default -> bigValue(s);
        };
        return new String[]{l1, l2, bar, AcCore.mmss(core.machineT) + "  rest " + AcCore.mmss(core.remainingSeconds())};
    }

    private String[] decLines() {
        return switch (core.decision.get()) {
            case LEAK -> new String[]{"A/C system leakage!", String.format("rise %4.0f mbar", core.holdRise), "Carry on?", "ENTER=yes STOP=no"};
            case BAD_REFRIGERANT -> new String[]{"Bad refrigerant!", "Read user manual!", "Fail " + AcCore.f1(core.purity) + " %", "STOP = end"};
            case PERF_FAIL -> new String[]{"Perf. test NOT OK", String.format("HP %4.1f bar", core.perfHp), "Repair+repeat? ENTER", "STOP = accept"};
            case NO_VACUUM -> new String[]{"Not enough vacuum!", "Carry on?", "", "ENTER=yes STOP=no"};
            case LOW_TANK -> new String[]{"External tank empty", "or closed valve.", "Check! Int. vessel", "ENTER=fill STOP=back"};
            default -> new String[]{"", "", "", ""};
        };
    }

    // ------------------------------------------------------------------ keys

    @Override
    public boolean handleKey(KeyEvent e) {
        if (e.getTarget() instanceof TextInputControl) return false;
        String k = switch (e.getCode()) {
            case UP -> "▲";
            case DOWN -> "▼";
            case LEFT -> "◀";
            case RIGHT -> "▶";
            case ENTER -> "ENTER";
            case ESCAPE -> "STOP";
            case BACK_SPACE, DELETE -> "C";
            default -> e.getText() != null && e.getText().matches("[0-9]") ? e.getText() : null;
        };
        if (k == null) return false;
        press(k);
        return true;
    }

    private void press(String k) {
        flash = "";
        boolean digit = k.matches("[0-9]");
        switch (mode) {
            case "LOGIN" -> {
                if (digit && input.length() < 4) input += k;
                else if (k.equals("C") && !input.isEmpty()) input = input.substring(0, input.length() - 1);
                else if (k.equals("ENTER")) {
                    String u = CODES.get(input);
                    if (u == null) { flash("WRONG CODE\n\nENTER USER CODE\n"); input = ""; }
                    else {
                        core.technicians.stream().filter(t -> t.name().equals(u)).findFirst().ifPresent(core.technician::set);
                        input = "";
                        mode = "STANDBY";
                    }
                }
            }
            case "STANDBY" -> { if (k.equals("ENTER")) { mode = "BASIC"; cursor = 0; } }
            case "BASIC" -> {
                if (nav(k, 4)) break;
                if (k.equals("STOP")) mode = "STANDBY";
                if (k.equals("ENTER")) {
                    switch (cursor) {
                        case 0 -> { mode = "JOBS"; cursor = 0; core.refreshNow(); }
                        case 1 -> { if (core.spec == null) core.manual(); mode = "SHORT"; cursor = 1; core.program("AUTO"); }
                        case 2 -> { if (core.spec == null) core.manual(); mode = "FREE"; cursor = 0; }
                        default -> { mode = "OTHER"; cursor = 0; }
                    }
                }
            }
            case "JOBS" -> {
                if (nav(k, jobView.size())) break;
                if (k.equals("STOP")) { mode = "BASIC"; cursor = 0; }
                if (k.equals("ENTER") && !jobView.isEmpty()) core.select(jobView.get(cursor));
            }
            case "SHORT" -> {
                if (core.spec == null) { if (k.equals("STOP")) { mode = "BASIC"; cursor = 1; } break; }
                if (k.equals("▲") || k.equals("▼")) { cursor = cursor == 1 ? 2 : 1; input = ""; }
                else if (cursor == 1 && digit && input.length() < 4) input += k;
                else if (cursor == 1 && k.equals("C")) input = input.isEmpty() ? "" : input.substring(0, input.length() - 1);
                else if (cursor == 2 && (k.equals("◀") || k.equals("▶"))) core.setHoses(Hoses.values()[(core.hoses.ordinal() + (k.equals("▶") ? 1 : 2)) % 3]);
                else if (k.equals("ENTER")) {
                    if (cursor == 1 && !input.isEmpty()) { core.setCharge(Integer.parseInt(input)); input = ""; }
                    else core.startService();
                } else if (k.equals("STOP")) { core.cancel(); mode = "STANDBY"; }
            }
            case "FREE" -> {
                if (nav(k, 8)) break;
                if (k.equals("◀") || k.equals("▶")) toggleFree(cursor);
                else if (digit && (cursor == 1 || cursor == 2)) {
                    input = (input + k).length() > 2 ? k : input + k;
                    int m = Integer.parseInt(input);
                    if (cursor == 1) core.setVacuum(m); else core.setLeak(m);
                } else if (k.equals("ENTER")) { if (cursor == 7) core.startService(); else toggleFree(cursor); }
                else if (k.equals("STOP")) { mode = "BASIC"; cursor = 2; }
            }
            case "OTHER" -> {
                if (nav(k, 5)) break;
                if (k.equals("STOP")) { mode = "BASIC"; cursor = 3; }
                if (k.equals("ENTER")) {
                    switch (cursor) {
                        case 0 -> { mode = "DB"; cursor = 0; }
                        case 1 -> { mode = "FILL"; input = ""; }
                        case 2 -> { mode = "FLUSH"; cursor = 0; }
                        case 3 -> mode = "SERVICE";
                        default -> { mode = "LOGIN"; input = ""; }
                    }
                }
            }
            case "DB" -> {
                if (nav(k, 6)) break;
                if (k.equals("STOP")) { mode = "OTHER"; cursor = 0; }
                if (k.equals("ENTER")) {
                    int[] q = {500, 420, 680, 480, 750, 450};
                    if (core.spec == null) core.manual();
                    core.setCharge(q[cursor]);
                    flash("Database\nQuantity taken over\n" + q[cursor] + " g\n");
                    mode = "SHORT";
                    cursor = 1;
                }
            }
            case "FILL" -> {
                if (digit && input.length() < 5) input += k;
                else if (k.equals("C") && !input.isEmpty()) input = input.substring(0, input.length() - 1);
                else if (k.equals("ENTER")) { core.fillTank(input.isEmpty() ? 4000 : Integer.parseInt(input)); input = ""; mode = "STANDBY"; }
                else if (k.equals("STOP")) { mode = "OTHER"; cursor = 1; }
            }
            case "FLUSH" -> {
                if (nav(k, 2)) break;
                if (k.equals("ENTER")) flash("Flushing\nRemove compressor,\nexp. valve, dryer!\nFlush kit required");
                if (k.equals("STOP")) { mode = "OTHER"; cursor = 2; }
            }
            case "SERVICE" -> { if (k.equals("STOP") || k.equals("ENTER")) { mode = "OTHER"; cursor = 3; } }
            case "RUN" -> {
                if (k.equals("STOP")) {
                    if (stopArmed) { stopArmed = false; core.abort(); }
                    else { stopArmed = true; if (!core.paused.get()) core.pause(); }
                } else if (k.equals("ENTER") && stopArmed) { stopArmed = false; core.pause(); }
            }
            case "DEC" -> {
                Decision d = core.decision.get();
                if (k.equals("ENTER")) {
                    switch (d) {
                        case PERF_FAIL -> core.perfRepaired();
                        case LOW_TANK -> { core.carryOn(); mode = "FILL"; input = ""; }
                        case BAD_REFRIGERANT -> core.abort();
                        default -> core.carryOn();
                    }
                } else if (k.equals("STOP")) {
                    if (d == Decision.PERF_FAIL) core.carryOn();
                    else if (d == Decision.LOW_TANK) { core.carryOn(); mode = "SHORT"; }
                    else core.abort();
                }
            }
            case "RESULT" -> {
                if (k.equals("ENTER")) core.post(null);
                if (k.equals("STOP")) core.cancel();
            }
            default -> { }
        }
        renderLcd();
    }

    private void toggleFree(int row) {
        switch (row) {
            case 0 -> { boolean on = !core.selected.contains(Step.RECOVER); for (Step s : List.of(Step.IDENT, Step.RECOVER, Step.RISE, Step.DRAIN)) core.toggle(s, on); }
            case 1 -> core.toggle(Step.VACUUM, !core.selected.contains(Step.VACUUM));
            case 2 -> core.toggle(Step.LEAK, !core.selected.contains(Step.LEAK));
            case 3 -> core.toggle(Step.OIL, !core.selected.contains(Step.OIL));
            case 4 -> { if (!core.spec.hybrid()) core.toggle(Step.UV, !core.selected.contains(Step.UV)); }
            case 5 -> { boolean on = !core.selected.contains(Step.CHARGE); core.toggle(Step.CHARGE, on); core.toggle(Step.HOSES, on); }
            case 6 -> core.toggle(Step.PERF, !core.selected.contains(Step.PERF));
            default -> { }
        }
    }

    private boolean nav(String k, int n) {
        if (k.equals("▲")) { cursor = Math.max(0, cursor - 1); input = ""; return true; }
        if (k.equals("▼")) { cursor = Math.min(Math.max(0, n - 1), cursor + 1); input = ""; return true; }
        return false;
    }

    private void flash(String s) {
        flash = s;
        renderLcd();
        new javafx.animation.Timeline(new javafx.animation.KeyFrame(javafx.util.Duration.seconds(2), e -> { flash = ""; renderLcd(); })).play();
    }

    /** Test helper: logs in with a user code. */
    public void login(String code) {
        for (char c : code.toCharArray()) press(String.valueOf(c));
        press("ENTER");
    }

    public String lcdText() { return String.join("\n", lines()); }

    public void pressKey(String k) { press(k); }
}
