package com.workshopnet.atf;

import com.workshopnet.model.Dossier;
import com.workshopnet.model.OrderStatus;
import com.workshopnet.oil.OilJob;
import com.workshopnet.oil.OilSync;
import com.workshopnet.protocol.Measurements;
import javafx.animation.AnimationTimer;
import javafx.application.Platform;
import javafx.beans.property.*;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.prefs.Preferences;

/**
 * Fully automatic ATF exchange unit (Workshop-Net DId family AWNTXTF). The service follows the common
 * procedure of dialysis-type ATF changers:
 * vehicle / transmission from the database (fluid, capacity, adapters, level-check temperature) →
 * connection (cooler lines, dipstick tube or fill / check plug) with automatic flow-direction detection →
 * warm-up → optional cleaner circulation with gear-selector prompts → optional pan / filter change with sump
 * drain and refill → dynamic exchange (used out = new in, scales, sight glasses, condition sensor) →
 * level check at the specified temperature with add / remove → hose cleaning (zero cross contamination).
 * Machine time runs {@link #RATE} × speed faster than real time.
 */
public class AtfCore {

    public static final String FAMILY = "AWNTXTF";
    public static final String DID = "AWNTXTF000";
    public static final double RATE = 30;
    public static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    public static final DateTimeFormatter HM = DateTimeFormatter.ofPattern("HH:mm:ss");

    public enum Phase { IDLE, SETUP, RUNNING, DECISION, RESULT }

    public enum Step {
        CONNECT("Connection / flow direction"), WARMUP("Warm-up to exchange temperature"), CLEAN("Cleaner circulation"),
        SUMP("Pan / filter change"), EXCHANGE("Dynamic ATF exchange"), LEVEL("Level check"), HOSES("Hose cleaning");
        public final String label;
        Step(String l) { label = l; }
    }

    public enum StepState { PLANNED, RUNNING, DONE, FAILED, SKIPPED, ABORTED }

    public enum Mode { COOLER("Cooler lines"), DIPSTICK("Dipstick tube"), PLUG("Fill / check plug");
        public final String label;
        Mode(String l) { label = l; } }

    public enum Decision { NONE, SHIFT, PAN, LEVEL, PRESSURE, LEAK, FRESH_LOW, USED_FULL, WRONG_FLUID }

    public record Technician(String name, String role) {}

    /** Transmission from the database. */
    public record Gearbox(String code, String type, String fluid, double capacity, double sump, double levelTempMin, double levelTempMax,
                          String adapters, String coolerPos, boolean dipstick) {}

    public static final class StepRun {
        public final Step step;
        public StepState state = StepState.PLANNED;
        public double duration;
        public String result = "";
        StepRun(Step s) { step = s; }
    }

    /** Database: transmissions used by the demo vehicles and common types. */
    public static final List<Gearbox> DB = List.of(
            new Gearbox("ZF 8HP70", "8-speed automatic", "ZF Lifeguard Fluid 8", 9.0, 3.6, 30, 50, "Kit 7 (M14×1.5 banjo)", "cooler lines at the transmission, right side", false),
            new Gearbox("ZF 8HP45", "8-speed automatic", "ZF Lifeguard Fluid 8", 8.5, 3.4, 30, 50, "Kit 7 (M14×1.5 banjo)", "cooler lines at the transmission, right side", false),
            new Gearbox("ZF 6HP26", "6-speed automatic", "ZF Lifeguard Fluid 6", 9.0, 3.8, 30, 50, "Kit 4 (quick connector 10 mm)", "cooler lines at the radiator", false),
            new Gearbox("Aisin AWF8F35", "8-speed automatic", "Aisin AFW+ / ATF 3317", 7.0, 3.0, 35, 45, "Kit 9 (M12×1.5)", "cooler lines at the heat exchanger", false),
            new Gearbox("Aisin TF-60SN (09G)", "6-speed automatic", "VW G 055 025", 7.0, 3.0, 35, 45, "Kit 2 (quick connector 8 mm)", "ATF cooler at the transmission front", false),
            new Gearbox("Ford 6F35", "6-speed automatic", "Motorcraft Mercon LV", 8.6, 4.0, 80, 95, "Kit 5 (Ford quick connect)", "cooler lines at the radiator, left", true),
            new Gearbox("Mercedes 722.9 (7G-Tronic)", "7-speed automatic", "MB 236.14 (NAG2)", 8.0, 4.5, 40, 50, "Kit 11 (Mercedes banjo)", "cooler lines at the radiator", false),
            new Gearbox("Jatco JF015E CVT", "CVT", "Nissan NS-3 / CVT fluid", 6.8, 3.2, 35, 45, "Kit 3 (M12×1.25)", "ATF warmer at the transmission", true),
            new Gearbox("Renault DP0 / PSA AL4", "4-speed automatic", "Elf Renaultmatic D3 Syn", 6.0, 3.0, 55, 65, "Kit 8 (plug adapter M14)", "fill / check plug at the transmission", false),
            new Gearbox("GM 6T40", "6-speed automatic", "Dexron VI", 7.3, 3.5, 85, 95, "Kit 6 (GM quick connect)", "cooler lines at the radiator, right", false));

    // ------------------------------------------------------------------ properties

    public final String model;
    public final OilSync sync;
    public final ObservableList<OilJob> jobs = FXCollections.observableArrayList();
    public final ObservableList<String> log = FXCollections.observableArrayList();
    public final ObservableList<String> history = FXCollections.observableArrayList();
    public final List<Technician> technicians = List.of(new Technician("Max Mustermann", "Master technician"),
            new Technician("Tobias Reiter", "Drivetrain technician"), new Technician("Ayse Demir", "Technician"),
            new Technician("Jan Kowalski", "Technician"), new Technician("Ivan Petrenko", "Technician"));
    public final BooleanProperty online = new SimpleBooleanProperty(false);
    public final StringProperty status = new SimpleStringProperty("Connecting…");
    public final ObjectProperty<OilJob> job = new SimpleObjectProperty<>();
    public final ObjectProperty<Technician> technician = new SimpleObjectProperty<>();
    public final BooleanProperty withoutOrder = new SimpleBooleanProperty(false);
    public final ObjectProperty<Phase> phase = new SimpleObjectProperty<>(Phase.IDLE);
    public final ObjectProperty<Decision> decision = new SimpleObjectProperty<>(Decision.NONE);
    public final ObjectProperty<Step> current = new SimpleObjectProperty<>();
    public final StringProperty prompt = new SimpleStringProperty("Select a work order");
    public final BooleanProperty paused = new SimpleBooleanProperty(false);
    public final BooleanProperty engine = new SimpleBooleanProperty(false);
    public final DoubleProperty speed = new SimpleDoubleProperty(1.0);
    public final IntegerProperty tick = new SimpleIntegerProperty();
    public final IntegerProperty rev = new SimpleIntegerProperty();

    // vehicle / programme
    /** Body type, wheelbase and paint from the vehicle master data (3D view). */
    public String vBody = "", vWheelbase = "", vColor = "";
    public String make = "", variant = "", vin = "", plate = "", year = "";
    public int mileage;
    public Gearbox box;
    public Mode mode = Mode.COOLER;
    public double factor = 1.5;
    public final EnumSet<Step> selected = EnumSet.of(Step.CONNECT, Step.WARMUP, Step.EXCHANGE, Step.LEVEL, Step.HOSES);
    public String gear = "P";

    // live values
    public double tempC = 22, pIn, pOut, flow, newIn, usedOut, balance, stepProgress, machineT, levelDev, condOld, condNow;
    public double sumpOut, sumpIn, cleanerMl, maxP, tempAtLevel, levelBefore;
    public boolean flowReversed, filterReplaced, panReplaced;
    public int shiftsDone;

    // machine
    public double freshL, usedL, cleanerBottles;
    public String freshFluid;
    public int services;
    public final Map<Step, StepRun> runs = new EnumMap<>(Step.class);
    public final ObservableList<String> printout = FXCollections.observableArrayList();

    // seeded condition
    private double startTemp, condStart, levelStart, condEx;
    private boolean clogged, adapterLeak, leakFixed, cloggedFixed;

    private final Preferences prefs;
    private final ScheduledExecutorService bg = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "atf-netman");
        t.setDaemon(true);
        return t;
    });
    private Consumer<String> notifier = s -> { };
    private AnimationTimer timer;
    private LocalDateTime started;
    private Random rnd = new Random();
    private double stepT, stepLen;
    private int shiftIdx;

    public AtfCore(String model, String host, int port, String dLoc, String prefsNode) {
        this.model = model;
        this.sync = new OilSync(host, port, dLoc, FAMILY, DID);
        this.prefs = Preferences.userRoot().node(prefsNode + "/" + dLoc);
        speed.set(prefs.getDouble("speed", 1.0));
        String tech = prefs.get("technician", technicians.get(1).name());
        technician.set(technicians.stream().filter(x -> x.name().equals(tech)).findFirst().orElse(technicians.get(1)));
        technician.addListener((o, a, b) -> { if (b != null) prefs.put("technician", b.name()); });
        speed.addListener((o, a, b) -> prefs.putDouble("speed", b.doubleValue()));
        freshL = prefs.getDouble("fresh", 21.5);
        usedL = prefs.getDouble("used", 3.2);
        cleanerBottles = prefs.getDouble("cleaner", 6);
        freshFluid = prefs.get("freshFluid", "ZF Lifeguard Fluid 8");
        services = prefs.getInt("services", 412);
        for (Step s : Step.values()) runs.put(s, new StepRun(s));
    }

    public void setNotifier(Consumer<String> n) { notifier = n; }

    void toast(String s) { notifier.accept(s); }

    // ------------------------------------------------------------------ NETMAN

    public void start() {
        bg.scheduleWithFixedDelay(this::refresh, 0, 10, TimeUnit.SECONDS);
        bg.scheduleWithFixedDelay(() -> sync.heartbeat(model + (job.get() != null && phase.get() == Phase.RUNNING ? " · ATF service " + job.get().orderNo() : " · ready")),
                1, 25, TimeUnit.SECONDS);
        sync.watchEvents(() -> bg.execute(this::refresh));
        timer = new AnimationTimer() {
            long last;

            @Override
            public void handle(long now) {
                if (last == 0) { last = now; return; }
                double dt = Math.min(0.1, (now - last) / 1e9);
                last = now;
                step(dt);
            }
        };
        timer.start();
    }

    public void refreshNow() { bg.execute(this::refresh); }

    private void refresh() {
        try {
            List<OilJob> list = sync.fetch();
            list.sort(Comparator.comparing((OilJob j) -> j.state() == OilJob.State.MINE ? 0 : j.state().ordinal() + 1)
                    .thenComparing(OilJob::date, Comparator.reverseOrder()).thenComparing(OilJob::orderNo, Comparator.reverseOrder()));
            Platform.runLater(() -> {
                jobs.setAll(list);
                online.set(true);
                status.set("NETMAN " + sync.endpoint() + " · " + list.stream().filter(j -> j.state() == OilJob.State.NEW).count() + " open job(s)");
            });
        } catch (Exception e) {
            Platform.runLater(() -> { online.set(false); status.set("NETMAN offline (" + sync.endpoint() + ")"); });
        }
    }

    // ------------------------------------------------------------------ job / vehicle

    public boolean select(OilJob j) {
        if (busy()) return false;
        if (j.state() == OilJob.State.TAKEN) { toast("Order " + j.orderNo() + " is already on " + j.takenBy()); return false; }
        if (j.state() == OilJob.State.DONE) { toast("ATF service of order " + j.orderNo() + " is already done."); return false; }
        reset();
        withoutOrder.set(false);
        job.set(j);
        bg.execute(() -> {
            Dossier d = null;
            try { d = sync.dossier(j.orderNo()); } catch (Exception ignored) { }
            Dossier fd = d;
            Platform.runLater(() -> {
                vehicle(fd, j, seeded("ATF:" + j.orderNo() + "/" + j.position()));
                phase.set(Phase.SETUP);
                prompt.set("Check transmission and fluid in the database, select connection mode and programme, then start");
                bump();
            });
        });
        return true;
    }

    public void manual() {
        if (busy()) return;
        reset();
        job.set(null);
        withoutOrder.set(true);
        vehicle(null, null, new Random());
        phase.set(Phase.SETUP);
        prompt.set("Service without work order — select the transmission in the database");
        bump();
    }

    public boolean busy() { return phase.get() == Phase.RUNNING || phase.get() == Phase.DECISION; }

    private void vehicle(Dossier d, OilJob j, Random r) {
        rnd = new Random(r.nextLong());
        String m = j == null ? "BMW 530d G30" : Objects.toString(j.model(), "");
        make = d != null && d.v("make") != null ? d.v("make") : m.contains(" ") ? m.substring(0, m.indexOf(' ')) : m;
        vBody = d != null && d.v("body") != null ? d.v("body") : "";
        vWheelbase = d != null && d.v("wheelbase") != null ? d.v("wheelbase") : "";
        vColor = d != null && d.v("color") != null ? d.v("color") : "";
        variant = d != null && d.v("variant") != null ? d.v("variant") : m.contains(" ") ? m.substring(m.indexOf(' ') + 1) : m;
        vin = j != null && j.vin() != null && !j.vin().isBlank() ? j.vin() : "WBAJA91070B123456";
        plate = j == null ? "" : Objects.toString(j.plate(), "");
        String fr = d == null ? null : d.v("first_registration");
        year = fr != null && fr.length() >= 4 ? fr.substring(0, 4) : "2019";
        String km = d == null ? null : d.v("mileage");
        try { mileage = km == null ? 124000 : Integer.parseInt(km.replaceAll("[^0-9]", "")); } catch (NumberFormatException e) { mileage = 124000; }
        box = guess(make + " " + variant);
        mode = box.dipstick() ? Mode.DIPSTICK : box.coolerPos().startsWith("fill") ? Mode.PLUG : Mode.COOLER;
        factor = 1.5;
        // condition (seeded per order)
        condStart = Math.min(92, 25 + mileage / 3500.0 + r.nextInt(15));
        startTemp = 18 + r.nextInt(8);
        tempC = startTemp;
        double x = r.nextDouble();
        clogged = x < 0.22;
        adapterLeak = !clogged && x < 0.38;
        flowReversed = r.nextBoolean();
        levelStart = -0.15 - r.nextDouble() * 0.35;
        condOld = condNow = condStart;
        if (condStart > 60) selected.add(Step.CLEAN);
        if (clogged || mileage > 150000) selected.add(Step.SUMP);
    }

    /** Transmission guess from make / model (database pre-selection, the technician confirms). */
    public static Gearbox guess(String vehicle) {
        String v = vehicle.toLowerCase();
        String code;
        if (v.contains("bmw") && v.matches(".*\\b(e6\\d|e9\\d|e8\\d|e7\\d)\\b.*")) code = "ZF 6HP26";
        else if (v.contains("bmw") && (v.contains("7") || v.contains("5") || v.contains("x5"))) code = "ZF 8HP70";
        else if (v.contains("bmw")) code = "ZF 8HP45";
        else if (v.contains("mercedes") || v.startsWith("mb")) code = "Mercedes 722.9 (7G-Tronic)";
        else if (v.contains("ford")) code = "Ford 6F35";
        else if (v.contains("opel") || v.contains("chevrolet")) code = "GM 6T40";
        else if (v.contains("nissan")) code = "Jatco JF015E CVT";
        else if (v.contains("renault") || v.contains("dacia")) code = "Renault DP0 / PSA AL4";
        else if (v.contains("volvo") || v.contains("peugeot") || v.contains("citro")) code = "Aisin AWF8F35";
        else if (v.contains("vw") || v.contains("volkswagen") || v.contains("audi") || v.contains("skoda")) code = "Aisin TF-60SN (09G)";
        else code = "ZF 6HP26";
        String c = code;
        return DB.stream().filter(g -> g.code().equals(c)).findFirst().orElse(DB.getFirst());
    }

    static Random seeded(String key) {
        long h = 1125899906842597L;
        for (char ch : key.toCharArray()) h = 31 * h + ch;
        h ^= h >>> 33; h *= 0xff51afd7ed558ccdL; h ^= h >>> 33; h *= 0xc4ceb9fe1a85ec53L; h ^= h >>> 33;
        return new Random(h);
    }

    // ------------------------------------------------------------------ programme

    public void setGearbox(Gearbox g) { if (phase.get() == Phase.SETUP) { box = g; if (g.dipstick() && mode == Mode.PLUG) mode = Mode.DIPSTICK; bump(); } }

    public void setMode(Mode m) {
        if (phase.get() != Phase.SETUP) return;
        if (m == Mode.DIPSTICK && !box.dipstick()) { toast(box.code() + " has no dipstick tube — use the cooler lines or the fill / check plug"); return; }
        mode = m;
        bump();
    }

    public void setFactor(double f) { if (phase.get() == Phase.SETUP) { factor = Math.max(1.0, Math.min(3.0, f)); bump(); } }

    public void toggle(Step s, boolean on) {
        if (phase.get() != Phase.SETUP || s == Step.CONNECT || s == Step.EXCHANGE) return;
        if (on) selected.add(s); else selected.remove(s);
        bump();
    }

    public double exchangeVolume() { return Math.round(box.capacity() * factor * 10) / 10.0; }

    public double freshNeeded() { return exchangeVolume() + 0.6 + (selected.contains(Step.SUMP) ? box.sump() : 0) + (selected.contains(Step.HOSES) ? 0.3 : 0); }

    public int plannedSeconds() {
        int s = 0;
        for (Step st : selected) s += switch (st) {
            case CONNECT -> 60;
            case WARMUP -> 300;
            case CLEAN -> 900;
            case SUMP -> 600;
            case EXCHANGE -> (int) (exchangeVolume() / 2.2 * 60) + 60;
            case LEVEL -> 180;
            case HOSES -> 90;
        };
        return s;
    }

    // ------------------------------------------------------------------ run

    public void startService() {
        if (phase.get() != Phase.SETUP) return;
        if (!freshFluid.equals(box.fluid())) {
            decision.set(Decision.WRONG_FLUID);
            phase.set(Phase.DECISION);
            prompt.set("Fresh canister contains " + freshFluid + " — " + box.code() + " needs " + box.fluid() + ". Change the canister and run Zero Cross Contamination");
            bump();
            return;
        }
        if (freshL < freshNeeded()) {
            decision.set(Decision.FRESH_LOW);
            phase.set(Phase.DECISION);
            prompt.set("Fresh ATF canister: " + f1(freshL) + " l — needed " + f1(freshNeeded()) + " l. Fill the canister");
            bump();
            return;
        }
        if (usedL + exchangeVolume() + 1 > 25) {
            decision.set(Decision.USED_FULL);
            phase.set(Phase.DECISION);
            prompt.set("Used oil tank: " + f1(usedL) + " l of 25 l — empty the used oil tank first");
            bump();
            return;
        }
        if (job.get() != null && !claim()) return;
        if (started == null) started = LocalDateTime.now();
        for (Step s : Step.values()) {
            StepRun r = runs.get(s);
            r.state = selected.contains(s) ? StepState.PLANNED : StepState.SKIPPED;
            r.result = selected.contains(s) ? "" : "deselected";
        }
        machineT = 0;
        printout.clear();
        printHeader();
        log("Service started · " + box.code() + " · " + mode.label + " · " + f1(exchangeVolume()) + " l (" + f1(factor) + " × capacity)");
        phase.set(Phase.RUNNING);
        next(null);
    }

    private void next(Step after) {
        for (Step s : Step.values()) {
            if (after != null && s.ordinal() <= after.ordinal()) continue;
            if (runs.get(s).state == StepState.PLANNED) { begin(s); return; }
        }
        finish();
    }

    private void begin(Step s) {
        current.set(s);
        runs.get(s).state = StepState.RUNNING;
        stepT = 0;
        stepProgress = 0;
        stepLen = switch (s) {
            case CONNECT -> 60;
            case WARMUP -> 300;
            case CLEAN -> 900;
            case SUMP -> 240;
            case EXCHANGE -> exchangeVolume() / 2.2 * 60 + 60;
            case LEVEL -> 120;
            case HOSES -> 90;
        };
        prompt.set(switch (s) {
            case CONNECT -> "Start the engine (selector P). The unit detects the flow direction of the " + mode.label.toLowerCase();
            case WARMUP -> "Engine idling — warming the ATF to the exchange temperature (≥ 40 °C)";
            case CLEAN -> "Cleaner circulating — follow the selector prompts P → R → N → D";
            case SUMP -> "Engine OFF — draining the sump";
            case EXCHANGE -> "Dynamic exchange — used ATF out, new ATF in at the same rate. Watch the sight glasses";
            case LEVEL -> "Level check — engine idling in P, ATF " + f0(box.levelTempMin()) + "–" + f0(box.levelTempMax()) + " °C";
            case HOSES -> "Engine OFF — disconnect the adapters, reconnect the cooler lines; cleaning the hoses";
        });
        if (s == Step.CONNECT || s == Step.WARMUP || s == Step.CLEAN || s == Step.EXCHANGE || s == Step.LEVEL) engine.set(true);
        if (s == Step.SUMP || s == Step.HOSES) engine.set(false);
        if (s == Step.EXCHANGE) condEx = condNow;
        if (s == Step.CLEAN) { shiftIdx = 0; cleanerMl = 0; cleanerBottles = Math.max(0, cleanerBottles - 1); }
        log(s.label + " started");
        bump();
    }

    private void endStep(StepState st, String result) {
        Step s = current.get();
        StepRun r = runs.get(s);
        r.state = st;
        r.result = result;
        r.duration = stepT;
        log(s.label + ": " + result);
        printout.add(String.format(Locale.US, "%-26s %s", s.label, st == StepState.DONE ? "OK" : st.name()));
        printout.add("  " + result);
        bump();
        next(s);
    }

    void step(double dt) {
        tick.set(tick.get() + 1);
        if (phase.get() != Phase.RUNNING || paused.get()) {
            flow = 0;
            return;
        }
        Step s = current.get();
        if (s == null) return;
        double mdt = dt * RATE * speed.get();
        stepT += mdt;
        machineT += mdt;
        double p = Math.min(1, stepT / stepLen);
        stepProgress = p;
        if (engine.get()) tempC = Math.min(s == Step.EXCHANGE ? 62 : 70, tempC + mdt * (tempC < 40 ? 0.09 : 0.03));
        else tempC = Math.max(startTemp, tempC - mdt * 0.01);
        double baseP = engine.get() ? 2.2 + (clogged && !cloggedFixed ? 3.2 : 0) : 0;
        switch (s) {
            case CONNECT -> {
                pIn = baseP * Math.min(1, p * 3);
                pOut = pIn * 0.35;
                if (p >= 1) {
                    String dir = flowReversed ? "reversed — valves switched automatically" : "correct";
                    endStep(StepState.DONE, "flow direction " + dir + " · line pressure " + f1(pIn) + " bar");
                }
            }
            case WARMUP -> {
                pIn = baseP;
                pOut = pIn * 0.35;
                if (tempC >= 40 || p >= 1) { tempC = Math.max(tempC, 40); endStep(StepState.DONE, "ATF " + f1(tempC) + " °C after " + mmss(stepT)); }
            }
            case CLEAN -> {
                pIn = baseP;
                pOut = pIn * 0.4;
                flow = 2.0;
                cleanerMl = Math.min(300, 300 * Math.min(1, p * 4));
                condNow = condStart + 4 * p; // cleaner loosens deposits: fluid darkens
                String[] seq = {"R", "N", "D", "N", "P"};
                int due = (int) (p * 5.5);
                if (due > shiftIdx && shiftIdx < seq.length) {
                    gear = seq[shiftIdx];
                    shiftIdx++;
                    decision.set(Decision.SHIFT);
                    phase.set(Phase.DECISION);
                    prompt.set("Foot on the brake — move the selector to " + gear + " and confirm");
                    bump();
                    return;
                }
                if (p >= 1) { gear = "P"; endStep(StepState.DONE, "300 ml cleaner circulated " + mmss(stepT) + " · selector cycled " + shiftsDone + "×"); }
            }
            case SUMP -> {
                pIn = pOut = 0;
                flow = 0;
                sumpOut = box.sump() * Math.min(1, p * 1.3);
                if (p >= 1 && !panReplaced) {
                    decision.set(Decision.PAN);
                    phase.set(Phase.DECISION);
                    prompt.set(f1(sumpOut) + " l drained from the sump — remove the pan, replace filter and gasket, refit the pan (torque per OE), then confirm");
                    bump();
                    return;
                }
                if (panReplaced) {
                    sumpIn = Math.min(sumpOut, sumpIn + mdt * 0.04);
                    if (sumpIn >= sumpOut - 1e-6) {
                        freshL -= sumpIn;
                        usedL += sumpOut;
                        endStep(StepState.DONE, f1(sumpOut) + " l drained · filter " + (filterReplaced ? "replaced" : "cleaned") + " · " + f1(sumpIn) + " l refilled");
                    }
                }
            }
            case EXCHANGE -> {
                pIn = baseP;
                pOut = pIn * 0.38;
                if (pIn > 5) { pressureAlarm(); return; }
                flow = 2.2 + 0.05 * Math.sin(machineT / 7);
                double v = exchangeVolume() * Math.min(1, Math.max(0, (stepT - 30) / (stepLen - 60)));
                usedOut = v;
                boolean leaking = adapterLeak && !leakFixed;
                newIn = v - (leaking ? Math.min(0.45, v * 0.12) : 0.02 * Math.sin(machineT / 11));
                balance = newIn - usedOut;
                double turnovers = v / box.capacity();
                condNow = 4 + (condEx - 4) * Math.exp(-1.6 * turnovers);
                if (leaking && usedOut > 1.2) {
                    decision.set(Decision.LEAK);
                    phase.set(Phase.DECISION);
                    prompt.set("Balance error " + f2(balance) + " l — fluid is lost at a connection. Check the adapters and hose couplings");
                    log("Balance error " + f2(balance) + " l — exchange stopped");
                    bump();
                    return;
                }
                if (p >= 1) {
                    freshL -= newIn;
                    usedL += usedOut;
                    endStep(StepState.DONE, f1(usedOut) + " l out / " + f1(newIn) + " l in · condition " + f0(condEx) + " → " + f0(condNow) + " · " + f0(exchangeRate()) + " % exchanged");
                }
            }
            case LEVEL -> {
                pIn = 2.2;
                pOut = 0.8;
                flow = 0;
                if (stepT < mdt + 1e-9) { levelDev = levelStart; levelBefore = levelStart; }
                if (p >= 0.4 && decision.get() == Decision.NONE && Math.abs(levelDev) > 0.1) {
                    tempAtLevel = Math.max(box.levelTempMin() + 2, Math.min(box.levelTempMax() - 2, tempC));
                    tempC = tempAtLevel;
                    decision.set(Decision.LEVEL);
                    phase.set(Phase.DECISION);
                    prompt.set("Level " + (levelDev < 0 ? "low" : "high") + " by " + f2(Math.abs(levelDev)) + " l at " + f0(tempAtLevel) + " °C — use ADD / REMOVE until the level is in the window (±0.10 l)");
                    bump();
                    return;
                }
                if (p >= 1) {
                    if (tempAtLevel == 0) tempAtLevel = Math.max(box.levelTempMin() + 2, Math.min(box.levelTempMax() - 2, tempC));
                    endStep(StepState.DONE, "level " + (levelDev >= 0 ? "+" : "") + f2(levelDev) + " l at " + f0(tempAtLevel) + " °C — OK");
                }
            }
            case HOSES -> {
                pIn = pOut = 0;
                flow = 1.5;
                if (p >= 1) {
                    freshL -= 0.3;
                    usedL += 0.3;
                    endStep(StepState.DONE, "0.3 l fresh ATF through the hoses and the internal circuit (zero cross contamination)");
                }
            }
        }
        if (s == Step.EXCHANGE) maxP = Math.max(maxP, pIn);
    }

    private void pressureAlarm() {
        decision.set(Decision.PRESSURE);
        phase.set(Phase.DECISION);
        prompt.set("Line pressure " + f1(pIn) + " bar too high (max 5 bar) — restricted filter / cooler. Replace the transmission filter or check the cooler line");
        log("Pressure alarm " + f1(pIn) + " bar");
        bump();
    }

    // ------------------------------------------------------------------ decisions

    /** Technician confirms the selector position asked for. */
    public void shifted() {
        if (decision.get() != Decision.SHIFT) return;
        shiftsDone++;
        log("Selector " + gear + " confirmed");
        resume("Cleaner circulating in " + gear);
    }

    /** Pan removed, filter replaced, pan refitted. */
    public void panDone(boolean filter) {
        if (decision.get() != Decision.PAN) return;
        panReplaced = true;
        filterReplaced = filter;
        cloggedFixed = true;
        log("Pan refitted · filter " + (filter ? "replaced" : "cleaned") + " — refilling " + f1(sumpOut) + " l");
        resume("Refilling the drained quantity through the unit");
    }

    public void levelAdjust(double litres) {
        if (decision.get() != Decision.LEVEL) return;
        if (litres > 0) { freshL -= litres; } else { usedL -= litres; }
        levelDev = Math.round((levelDev + litres) * 100) / 100.0;
        log((litres > 0 ? "ADD " : "REMOVE ") + f2(Math.abs(litres)) + " l → level " + f2(levelDev) + " l");
        if (Math.abs(levelDev) <= 0.1) resume("Level in the window — finishing level check");
        else { prompt.set("Level " + (levelDev < 0 ? "low" : "high") + " by " + f2(Math.abs(levelDev)) + " l — keep adjusting"); bump(); }
    }

    /** Leak at an adapter fixed: exchange continues with corrected balance. */
    public void leakFixed() {
        if (decision.get() != Decision.LEAK) return;
        leakFixed = true;
        freshL -= Math.max(0, -balance);
        newIn = usedOut;
        balance = 0;
        log("Connection tightened — lost fluid compensated, exchange continues");
        resume("Exchange continues");
    }

    /** Pressure alarm answered: filter replaced (adds the pan step) or line cleared. */
    public void pressureFixed() {
        if (decision.get() != Decision.PRESSURE) return;
        cloggedFixed = true;
        if (runs.get(Step.SUMP).state == StepState.SKIPPED) {
            runs.get(Step.SUMP).state = StepState.DONE;
            runs.get(Step.SUMP).result = "filter replaced after pressure alarm";
            filterReplaced = true;
            panReplaced = true;
            sumpOut = sumpIn = box.sump();
            freshL -= sumpIn;
            usedL += sumpOut;
        }
        log("Restriction removed — line pressure normal");
        resume("Pressure normal — continuing");
    }

    public void fillFresh(double litres) {
        freshL = Math.min(25, freshL + litres);
        log("Fresh canister filled +" + f1(litres) + " l (" + freshFluid + ")");
        save();
        if (decision.get() == Decision.FRESH_LOW) backToSetup();
        bump();
    }

    public void emptyUsed() {
        if (busy() && decision.get() != Decision.USED_FULL) { toast("Not during a service"); return; }
        log("Used oil tank emptied (" + f1(usedL) + " l)");
        usedL = 0;
        save();
        if (decision.get() == Decision.USED_FULL) backToSetup();
        bump();
    }

    /** Canister changed to the fluid of the selected transmission + internal flush. */
    public void changeFluid() {
        String f = box == null ? freshFluid : box.fluid();
        freshFluid = f;
        freshL = 20;
        usedL += 0.5;
        log("Fresh canister changed to " + f + " · zero cross contamination 0.5 l");
        save();
        if (decision.get() == Decision.WRONG_FLUID) backToSetup();
        bump();
    }

    private void backToSetup() {
        decision.set(Decision.NONE);
        phase.set(Phase.SETUP);
        prompt.set("Ready — start the service");
    }

    private void resume(String msg) {
        decision.set(Decision.NONE);
        phase.set(Phase.RUNNING);
        prompt.set(msg);
        bump();
    }

    public void abort() {
        if (!busy()) return;
        Step s = current.get();
        if (s != null && runs.get(s).state == StepState.RUNNING) { runs.get(s).state = StepState.ABORTED; runs.get(s).result = "stopped by the technician"; }
        for (StepRun r : runs.values()) if (r.state == StepState.PLANNED) { r.state = StepState.ABORTED; r.result = "not performed (service stopped)"; }
        if (s == Step.EXCHANGE) { freshL -= Math.max(0, newIn); usedL += usedOut; }
        decision.set(Decision.NONE);
        log("Service stopped");
        finish();
    }

    public void pause() {
        if (phase.get() != Phase.RUNNING) return;
        paused.set(!paused.get());
        prompt.set(paused.get() ? "PAUSE — press START to resume" : "Resumed");
        log(paused.get() ? "Paused" : "Resumed");
        bump();
    }

    private void finish() {
        current.set(null);
        engine.set(false);
        flow = 0;
        pIn = pOut = 0;
        phase.set(Phase.RESULT);
        services++;
        save();
        printout.add("--------------------------------");
        printout.add("Fresh canister : " + f1(freshL) + " l " + freshFluid);
        printout.add("Used tank      : " + f1(usedL) + " l");
        printout.add("RESULT         : " + (passed() ? "OK" : "NOT OK"));
        printout.add("");
        printout.add("Signature ____________________");
        history.add(0, LocalDateTime.now().format(DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")) + "  " + (job.get() == null ? "no order" : job.get().orderNo())
                + "  " + make + " " + variant + "  " + box.code() + "  " + f1(usedOut) + " l  " + (passed() ? "OK" : "NOT OK"));
        prompt.set(passed() ? "ATF service completed — reset the transmission adaptation values with the diagnostic tester, then send the protocol"
                : "ATF service NOT completed — send the protocol");
        log("Service finished · " + (passed() ? "OK" : "NOT OK"));
        bump();
    }

    public boolean passed() {
        for (StepRun r : runs.values()) if (r.state == StepState.FAILED || r.state == StepState.ABORTED) return false;
        return true;
    }

    public double exchangeRate() { return Math.min(99.5, 100 * (1 - Math.exp(-1.6 * usedOut / box.capacity()))); }

    // ------------------------------------------------------------------ protocol

    private void printHeader() {
        printout.add("WorkshopNet Service Center");
        printout.add(model + "   " + sync.dLoc());
        printout.add(LocalDateTime.now().format(DateTimeFormatter.ofPattern("dd.MM.yyyy  HH:mm")));
        printout.add("--------------------------------");
        printout.add("Vehicle : " + make + " " + variant);
        if (!plate.isBlank()) printout.add("Plate   : " + plate);
        printout.add("VIN     : " + vin);
        printout.add("Gearbox : " + box.code() + " (" + box.type() + ")");
        printout.add("Fluid   : " + box.fluid());
        printout.add("Mode    : " + mode.label + " · " + f1(exchangeVolume()) + " l");
        printout.add("User    : " + technician.get().name());
        printout.add("--------------------------------");
    }

    public void post(Runnable after) {
        if (phase.get() != Phase.RESULT) return;
        OilJob j = job.get();
        boolean ok = passed();
        if (j == null) {
            toast("ATF service finished (" + (ok ? "OK" : "NOT OK") + ") — no work order, nothing sent to the DMS");
            reset();
            withoutOrder.set(false);
            prompt.set("Select a work order");
            bump();
            if (after != null) after.run();
            return;
        }
        String xml = payload(ok);
        bg.execute(() -> {
            try {
                sync.storeResult(j, ok, xml);
                Platform.runLater(() -> toast("ATF service of order " + j.orderNo() + " sent to the DMS (" + (ok ? "OK" : "NOT OK") + ")"));
            } catch (Exception e) {
                Platform.runLater(() -> toast("NETMAN: " + e.getMessage()));
            }
            refresh();
            Platform.runLater(() -> {
                reset();
                job.set(null);
                prompt.set("Select a work order");
                bump();
                if (after != null) after.run();
            });
        });
    }

    public void cancel() {
        if (busy()) abort();
        OilJob j = job.get();
        if (j != null && j.state() == OilJob.State.MINE && phase.get() != Phase.RESULT) bg.execute(() -> { sync.release(j, OrderStatus.NEW); refresh(); });
        reset();
        withoutOrder.set(false);
        job.set(null);
        prompt.set("Job cancelled — select a work order");
        bump();
    }

    private boolean ran(Step s) { return runs.get(s).state == StepState.DONE || runs.get(s).state == StepState.FAILED; }

    private void row(StringBuilder x, String g, String name, Step s) {
        boolean skipped = runs.get(s).state == StepState.SKIPPED;
        Measurements.add(x, g, name, skipped ? "deselected" : "planned", skipped ? "deselected" : "not performed", skipped ? "deselected" : "performed",
                skipped ? "deselected" : "performed", "step", skipped);
    }

    public String payload(boolean ok) {
        OilJob j = job.get();
        String spec = make + " " + variant + " · " + box.code() + " · " + box.fluid() + " · " + f1(box.capacity()) + " l · VIN " + vin;
        LocalDateTime fin = LocalDateTime.now();
        StringBuilder x = new StringBuilder();
        x.append("<MEASUREMENTS TECHNICIAN=\"").append(esc(technician.get().name())).append("\" STATION=\"").append(sync.dLoc())
                .append("\" MODEL=\"").append(esc(model)).append("\" WORKSHOP=\"WorkshopNet Service Center\" SPEC=\"").append(esc(spec))
                .append("\" STARTED=\"").append((started == null ? fin : started).format(TS)).append("\" FINISHED=\"").append(fin.format(TS)).append("\">");
        String g = "Transmission";
        Measurements.add(x, g, "Transmission", box.code(), box.code(), box.code(), box.code(), "type", true);
        Measurements.add(x, g, "ATF specification", box.fluid(), freshFluid, box.fluid(), box.fluid(), "fluid", freshFluid.equals(box.fluid()));
        Measurements.add(x, g, "Fill capacity", f1(box.capacity()), f1(box.capacity()), f1(box.capacity()), f1(box.capacity()), "l", true);
        Measurements.add(x, g, "Connection mode", mode.label, mode.label, mode.label, mode.label, "mode", true);
        g = "Connection";
        if (ran(Step.CONNECT)) {
            String dir = flowReversed ? "reversed, switched automatically" : "correct";
            Measurements.add(x, g, "Flow direction", flowReversed ? "reversed" : "correct", dir, "detected", "detected", "state", true);
            Measurements.add(x, g, "Max. line pressure", "0.0", f1(maxP), "0.5", "5.0", "bar", maxP <= 5.0);
        } else row(x, g, "Connection / flow direction", Step.CONNECT);
        if (ran(Step.WARMUP) || ran(Step.EXCHANGE)) Measurements.add(x, g, "ATF temperature at exchange", f1(startTemp), "40.0", "40.0", "70.0", "°C", true);
        else row(x, g, "Warm-up", Step.WARMUP);
        g = "Cleaning";
        if (ran(Step.CLEAN)) {
            Measurements.add(x, g, "Cleaner circulated", "300", f0(cleanerMl), "300", "300", "ml", true);
            Measurements.add(x, g, "Selector cycles P-R-N-D", "5", String.valueOf(shiftsDone), "5", "5", "count", shiftsDone >= 5);
        } else row(x, g, "Cleaner circulation", Step.CLEAN);
        g = "Pan / filter";
        if (ran(Step.SUMP)) {
            Measurements.add(x, g, "Sump drained", f1(box.sump()), f1(sumpOut), f1(box.sump() * 0.8), f1(box.sump() * 1.2), "l", true);
            Measurements.add(x, g, "Sump refilled", f1(sumpOut), f1(sumpIn > 0 ? sumpIn : sumpOut), f1(sumpOut - 0.1), f1(sumpOut + 0.1), "l", true);
            String fl = filterReplaced ? "replaced" : "cleaned";
            Measurements.add(x, g, "Transmission filter", "due", fl, "replaced", "replaced", "state", true);
        } else row(x, g, "Pan / filter change", Step.SUMP);
        g = "Exchange";
        if (ran(Step.EXCHANGE)) {
            Measurements.add(x, g, "ATF exchanged (used out)", f1(exchangeVolume()), f1(usedOut), f1(exchangeVolume() - 0.2), f1(exchangeVolume() + 0.5), "l", usedOut >= exchangeVolume() - 0.2);
            Measurements.add(x, g, "New ATF in", f1(exchangeVolume()), f1(newIn), f1(usedOut - 0.15), f1(usedOut + 0.15), "l", Math.abs(newIn - usedOut) <= 0.15);
            Measurements.add(x, g, "Balance in − out", "0.00", f2(newIn - usedOut), "-0.15", "0.15", "l", Math.abs(newIn - usedOut) <= 0.15);
            Measurements.add(x, g, "Exchange rate", "0", f0(exchangeRate()), "85", "100", "%", exchangeRate() >= 85);
            Measurements.add(x, g, "ATF condition index (0 new … 100 burnt)", f0(condEx), f0(condNow), "0", "20", "index", condNow <= 20);
            String adapters = adapterLeak ? (leakFixed ? "leak at coupling — tightened" : "leak") : "tight";
            Measurements.add(x, g, "Adapter connections", adapterLeak ? "leak at coupling" : "tight", adapterLeak && leakFixed ? "tight (tightened)" : adapters, "tight", "tight", "state", !adapterLeak || leakFixed);
        } else row(x, g, "Dynamic ATF exchange", Step.EXCHANGE);
        g = "Level check";
        if (ran(Step.LEVEL)) {
            Measurements.add(x, g, "ATF temperature at level check", f0(box.levelTempMin()), f0(tempAtLevel), f0(box.levelTempMin()), f0(box.levelTempMax()), "°C", true);
            Measurements.add(x, g, "Level deviation", f2(levelBefore), f2(levelDev), "-0.10", "0.10", "l", Math.abs(levelDev) <= 0.1);
        } else row(x, g, "Level check", Step.LEVEL);
        g = "Unit";
        if (ran(Step.HOSES)) Measurements.add(x, g, "Hose cleaning (zero cross contamination)", "0.3", "0.3", "0.3", "0.3", "l", true);
        else row(x, g, "Hose cleaning", Step.HOSES);
        double fresh = newIn + (ran(Step.SUMP) ? sumpOut : 0) + (ran(Step.HOSES) ? 0.3 : 0) + Math.max(0, levelDev - levelBefore);
        Measurements.add(x, g, "Fresh ATF used (invoice)", f1(freshNeeded()), f1(fresh), "0.0", f1(freshNeeded() + 1), "l", true);
        Measurements.add(x, g, "Machine time", f0(plannedSeconds() / 60.0), f0(machineT / 60), "0", f0(Math.max(plannedSeconds() / 60.0 + 15, machineT / 60 + 5)), "min", true);
        Measurements.add(x, g, "Result", ok ? "OK" : "NOT OK", ok ? "OK" : "NOT OK", "OK", "OK", "verdict", ok);
        x.append("</MEASUREMENTS>");
        return x.toString();
    }

    // ------------------------------------------------------------------ helpers

    private void reset() {
        phase.set(Phase.IDLE);
        decision.set(Decision.NONE);
        current.set(null);
        paused.set(false);
        engine.set(false);
        selected.clear();
        selected.addAll(EnumSet.of(Step.CONNECT, Step.WARMUP, Step.EXCHANGE, Step.LEVEL, Step.HOSES));
        for (Step s : Step.values()) runs.put(s, new StepRun(s));
        pIn = pOut = flow = newIn = usedOut = balance = stepProgress = machineT = levelDev = 0;
        sumpOut = sumpIn = cleanerMl = maxP = tempAtLevel = levelBefore = 0;
        filterReplaced = panReplaced = leakFixed = cloggedFixed = false;
        shiftsDone = 0;
        gear = "P";
        started = null;
        box = null;
        log.clear();
        printout.clear();
    }

    private boolean claim() {
        OilJob j = job.get();
        if (j.state() == OilJob.State.MINE) return true;
        OilSync.Claim c = sync.claim(j);
        if (c.state() == OilSync.ClaimState.REJECTED) {
            toast("Order " + j.orderNo() + " is already on " + (c.takenBy() == null ? "another unit" : c.takenBy()));
            refreshNow();
            return false;
        }
        if (c.state() == OilSync.ClaimState.TAKEN) {
            job.set(new OilJob(j.orderNo(), j.position(), j.dId(), j.description(), j.plate(), j.model(), j.owner(), j.vin(), j.advisor(),
                    j.date(), OilJob.State.MINE, sync.dLoc()));
            refreshNow();
        }
        return true;
    }

    private void save() {
        prefs.putDouble("fresh", freshL);
        prefs.putDouble("used", usedL);
        prefs.putDouble("cleaner", cleanerBottles);
        prefs.put("freshFluid", freshFluid);
        prefs.putInt("services", services);
    }

    private void bump() { rev.set(rev.get() + 1); }

    private void log(String s) { log.add(0, LocalDateTime.now().format(HM) + "  [" + mmss(machineT) + "]  " + s); }

    public double stepElapsed() { return stepT; }

    public double stepLength() { return stepLen; }

    public double remainingSeconds() {
        double rest = Math.max(0, stepLen - stepT);
        for (Step s : Step.values()) if (runs.get(s).state == StepState.PLANNED) rest += switch (s) {
            case CONNECT -> 60;
            case WARMUP -> 300;
            case CLEAN -> 900;
            case SUMP -> 240;
            case EXCHANGE -> exchangeVolume() / 2.2 * 60 + 60;
            case LEVEL -> 120;
            case HOSES -> 90;
        };
        return rest;
    }

    public String condition() { return (clogged ? "clogged " : "") + (adapterLeak ? "adapterLeak " : "") + "cond=" + f0(condStart) + " level=" + f2(levelStart) + " reversed=" + flowReversed; }

    public static String mmss(double s) { return String.format("%02d:%02d", (int) s / 60, (int) s % 60); }

    public static String f2(double v) { return String.format(Locale.US, "%.2f", v); }

    public static String f1(double v) { return String.format(Locale.US, "%.1f", v); }

    public static String f0(double v) { return String.format(Locale.US, "%.0f", v); }

    static String esc(String s) { return s == null ? "" : s.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;"); }

    public void shutdown() {
        if (timer != null) timer.stop();
        save();
        sync.stop();
        bg.shutdownNow();
        sync.logout();
    }
}
