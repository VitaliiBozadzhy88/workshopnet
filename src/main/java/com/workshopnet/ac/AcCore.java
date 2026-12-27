package com.workshopnet.ac;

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
 * Fully automatic A/C service unit engine shared by the three AC station apps (Workshop-Net DId family AWNTXAC).
 * Service sequence as on the real units:
 * refrigerant identification → recovery / recycling → pressure-rise test → used-oil drain → vacuum →
 * vacuum hold (leak) test → fresh oil → UV dye → refrigerant charge → hose clearing → performance test.
 * Each step can be deselected (single functions). The machine keeps its own stock (internal tank,
 * fresh oil, UV, used-oil bottle) and maintenance counters (vacuum-pump oil, dryer filter).
 * Machine time runs faster than real time ({@link #RATE} × speed).
 */
public class AcCore {

    public static final String FAMILY = "AWNTXAC";
    public static final String DID = "AWNTXAC000";
    public static final double RATE = 40;
    public static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    public static final DateTimeFormatter HM = DateTimeFormatter.ofPattern("HH:mm:ss");

    public enum Phase { IDLE, SETUP, RUNNING, DECISION, RESULT }

    /** Service steps in machine order. */
    public enum Step {
        IDENT("Refrigerant identification", "Refrigerant analysis"),
        RECOVER("Recovery / recycling", "Recovery"),
        RISE("Pressure rise test", "Recovery"),
        DRAIN("Used oil drain", "Recovery"),
        VACUUM("Vacuum", "Vacuum"),
        LEAK("Vacuum hold / leak test", "Vacuum"),
        OIL("Fresh oil injection", "Charge"),
        UV("UV dye injection", "Charge"),
        CHARGE("Refrigerant charge", "Charge"),
        HOSES("Hose clearing", "Charge"),
        PERF("Performance test", "Performance");
        public final String label, group;
        Step(String l, String g) { label = l; group = g; }
    }

    public enum StepState { PLANNED, RUNNING, DONE, FAILED, SKIPPED, ABORTED }

    /** Hose connection: both couplings, high side only, low side only. */
    public enum Hoses { BOTH("HP / LP"), HP("HP only"), LP("LP only");
        public final String label;
        Hoses(String l) { label = l; } }

    /** Pending decision the technician must answer. */
    public enum Decision { NONE, LEAK, BAD_REFRIGERANT, PERF_FAIL, NO_VACUUM, LOW_TANK }

    public record Technician(String name, String role) {}

    /** Vehicle data from the unit database. */
    public record VehicleSpec(String make, String model, String refrigerant, int charge, String oil, int oilTotal, boolean hybrid, String ports) {}

    /** Executed step result (for the process list, the printout and the report). */
    public static final class StepRun {
        public final Step step;
        public StepState state = StepState.PLANNED;
        public double t, duration;
        public String result = "";
        StepRun(Step s) { step = s; }
    }

    public record LogLine(String time, String text) {}

    // ------------------------------------------------------------------ properties

    public final String model, brand, machineRefrigerant;
    public final OilSync sync;
    public final ObservableList<OilJob> jobs = FXCollections.observableArrayList();
    public final ObservableList<String> log = FXCollections.observableArrayList();
    public final List<Technician> technicians = List.of(new Technician("Max Mustermann", "Master technician"),
            new Technician("Lena Vogt", "A/C technician (Sachkunde)"), new Technician("Ayse Demir", "Technician"),
            new Technician("Jan Kowalski", "Technician"), new Technician("Ivan Petrenko", "Technician"));
    public final BooleanProperty online = new SimpleBooleanProperty(false);
    public final StringProperty status = new SimpleStringProperty("Connecting…");
    public final ObjectProperty<OilJob> job = new SimpleObjectProperty<>();
    public final ObjectProperty<Dossier> dossier = new SimpleObjectProperty<>();
    public final ObjectProperty<Technician> technician = new SimpleObjectProperty<>();
    public final BooleanProperty withoutOrder = new SimpleBooleanProperty(false);
    public final ObjectProperty<Phase> phase = new SimpleObjectProperty<>(Phase.IDLE);
    public final ObjectProperty<Decision> decision = new SimpleObjectProperty<>(Decision.NONE);
    public final StringProperty prompt = new SimpleStringProperty("Select a work order");
    public final ObjectProperty<Step> current = new SimpleObjectProperty<>();
    public final BooleanProperty paused = new SimpleBooleanProperty(false);
    public final DoubleProperty speed = new SimpleDoubleProperty(1.0);
    public final IntegerProperty tick = new SimpleIntegerProperty();
    public final IntegerProperty rev = new SimpleIntegerProperty();

    // live values
    public double lp, hp, absMbar = 1013, ambient = 22, vent = 22, scale, stepProgress, machineT;
    public int recovered, drained, oilIn, uvIn, charged, hoseRecovered;
    public double purity = 0, riseMbar, holdRise, firstHoldRise = -1, vacuumMin, initialP;
    public String identResult = "", leakFound = "", perfVerdict = "";
    public double perfLp, perfHp, perfVent;

    // program (settings for this service)
    public Hoses hoses = Hoses.BOTH;
    public final EnumSet<Step> selected = EnumSet.allOf(Step.class);
    public int setVacuumMin = 20, setLeakMin = 4, setCharge = 500, setUv = 8;
    public int setOil = -1; // -1 = automatic (same as drained)

    // vehicle
    public VehicleSpec spec;
    public String vin = "", plate = "", year = "";

    // machine stock and counters
    public double tankG, pagMl, poeMl, uvMl, usedOilMl, pumpOilH, filterKg;
    public int services;
    public final Map<Step, StepRun> runs = new EnumMap<>(Step.class);
    public final ObservableList<String> printout = FXCollections.observableArrayList();

    // seeded vehicle condition
    private boolean leak, contaminated, perfFault, perfRepaired, leakRepaired, empty;
    private int actualContent;
    private String leakLocation = "";

    private final Preferences prefs;
    private final ScheduledExecutorService bg = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "ac-netman");
        t.setDaemon(true);
        return t;
    });
    private Consumer<String> notifier = s -> { };
    private AnimationTimer timer;
    private LocalDateTime started;
    private Random rnd = new Random();
    private double stepT, stepLen;
    private boolean redoLeak;

    public AcCore(String model, String brand, String machineRefrigerant, String host, int port, String dLoc, String prefsNode) {
        this.model = model;
        this.brand = brand;
        this.machineRefrigerant = machineRefrigerant;
        this.sync = new OilSync(host, port, dLoc, FAMILY, DID);
        this.prefs = Preferences.userRoot().node(prefsNode + "/" + dLoc);
        speed.set(prefs.getDouble("speed", 1.0));
        String tech = prefs.get("technician", technicians.get(1).name());
        technician.set(technicians.stream().filter(x -> x.name().equals(tech)).findFirst().orElse(technicians.get(1)));
        technician.addListener((o, a, b) -> { if (b != null) prefs.put("technician", b.name()); });
        speed.addListener((o, a, b) -> prefs.putDouble("speed", b.doubleValue()));
        tankG = prefs.getDouble("tank", 9840);
        pagMl = prefs.getDouble("pag", 205);
        poeMl = prefs.getDouble("poe", 180);
        uvMl = prefs.getDouble("uv", 160);
        usedOilMl = prefs.getDouble("usedOil", 35);
        pumpOilH = prefs.getDouble("pumpOilH", 41.5);
        filterKg = prefs.getDouble("filterKg", 96.2);
        services = prefs.getInt("services", 1284);
        setVacuumMin = prefs.getInt("vacuumMin", 20);
        setLeakMin = prefs.getInt("leakMin", 4);
        for (Step s : Step.values()) runs.put(s, new StepRun(s));
    }

    public void setNotifier(Consumer<String> n) { notifier = n; }

    void toast(String s) { notifier.accept(s); }

    // ------------------------------------------------------------------ NETMAN

    public void start() {
        bg.scheduleWithFixedDelay(this::refresh, 0, 10, TimeUnit.SECONDS);
        bg.scheduleWithFixedDelay(() -> sync.heartbeat(model + (job.get() != null && phase.get() == Phase.RUNNING ? " · A/C service " + job.get().orderNo() : " · ready")),
                1, 25, TimeUnit.SECONDS);
        sync.watchEvents(() -> bg.execute(this::refresh));
        startTimer();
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
            Platform.runLater(() -> {
                online.set(false);
                status.set("NETMAN offline (" + sync.endpoint() + ")");
            });
        }
    }

    // ------------------------------------------------------------------ job / vehicle

    public boolean select(OilJob j) {
        if (busy()) return false;
        if (j.state() == OilJob.State.TAKEN) { toast("Order " + j.orderNo() + " is already on " + j.takenBy()); return false; }
        if (j.state() == OilJob.State.DONE) { toast("A/C service of order " + j.orderNo() + " is already done."); return false; }
        reset();
        withoutOrder.set(false);
        job.set(j);
        dossier.set(null);
        bg.execute(() -> {
            Dossier d = null;
            try { d = sync.dossier(j.orderNo()); } catch (Exception ignored) { }
            Dossier fd = d;
            Platform.runLater(() -> {
                dossier.set(fd);
                vehicle(fd, j, seeded("A/C11:" + j.orderNo() + "/" + j.position()));
                phase.set(Phase.SETUP);
                prompt.set("Check the vehicle data (sticker in the engine compartment), connect the " + hoses.label + " couplings and start the service");
                bump();
            });
        });
        return true;
    }

    public void manual() {
        if (busy()) return;
        reset();
        job.set(null);
        dossier.set(null);
        withoutOrder.set(true);
        vehicle(null, null, new Random());
        phase.set(Phase.SETUP);
        prompt.set("Service without work order — select the vehicle in the database or enter the refrigerant quantity");
        bump();
    }

    public boolean busy() { return phase.get() == Phase.RUNNING || phase.get() == Phase.DECISION; }

    private void vehicle(Dossier d, OilJob j, Random r) {
        rnd = new Random(r.nextLong());
        String m = j == null ? "VW Golf 8 1.5 eTSI" : Objects.toString(j.model(), "");
        String make = d != null && d.v("make") != null ? d.v("make") : m.contains(" ") ? m.substring(0, m.indexOf(' ')) : m;
        String variant = d != null && d.v("variant") != null ? d.v("variant") : m.contains(" ") ? m.substring(m.indexOf(' ') + 1) : m;
        vin = j != null && j.vin() != null && !j.vin().isBlank() ? j.vin() : "WVWZZZCDZMW512047";
        plate = j == null ? "" : Objects.toString(j.plate(), "");
        String fr = d == null ? null : d.v("first_registration");
        year = fr != null && fr.length() >= 4 ? fr.substring(0, 4) : "2021";
        String fuel = d == null || d.v("fuel") == null ? "" : d.v("fuel").toLowerCase();
        boolean hybrid = fuel.contains("hybrid") || fuel.contains("electric") || variant.toLowerCase().matches(".*(hybrid|e-tron|phev|ev\\b|etsi).*");
        spec = lookup(make, variant, hybrid);
        setCharge = spec.charge();
        setOil = -1;
        setUv = spec.hybrid() ? 0 : 8;
        if (spec.hybrid()) selected.remove(Step.UV);
        // condition of the vehicle A/C (seeded per order)
        double x = r.nextDouble();
        leak = x < 0.24;
        contaminated = !leak && x < 0.30;
        perfFault = !leak && !contaminated && r.nextDouble() < 0.18;
        empty = leak && r.nextDouble() < 0.25;
        actualContent = empty ? 0 : (int) Math.round(spec.charge() * (leak ? 0.30 + r.nextDouble() * 0.35 : 0.78 + r.nextDouble() * 0.17));
        String[] spots = {"Condenser (stone impact, lower right corner)", "Compressor shaft seal", "Low-pressure service valve (Schrader core)",
                "Pipe joint at the expansion valve (O-ring)", "Evaporator (UV trace at the condensate drain)", "High-pressure line crimp at the compressor"};
        leakLocation = spots[r.nextInt(spots.length)];
        ambient = 18 + r.nextInt(9);
        initialP = empty ? 0.05 : satPressure(ambient) * (0.92 + r.nextDouble() * 0.06);
        lp = hp = initialP;
        vent = ambient;
        absMbar = 1013;
    }

    /** Vehicle database: refrigerant quantity, oil and ports by make / class. */
    public VehicleSpec lookup(String make, String model, boolean hybrid) {
        String mk = make.toLowerCase(), md = model.toLowerCase();
        int charge;
        if (mk.contains("bmw") && md.matches(".*\\b7\\b.*")) charge = 750;
        else if (md.contains("galaxy") || md.contains("sharan") || md.contains("touran") || md.contains("transit") || md.contains("vito")) charge = 680;
        else if (mk.contains("mercedes") || mk.equals("mb")) charge = md.contains("a ") || md.contains("a-k") || md.contains("a k") ? 480 : 600;
        else if (md.contains("polo") || md.contains("fiesta") || md.contains("corsa") || md.contains("clio") || md.contains("yaris")) charge = 420;
        else if (md.contains("megane") || md.contains("astra") || md.contains("focus") || md.contains("golf") || md.contains("octavia")) charge = 500;
        else charge = 550;
        charge = (int) (Math.round(charge / 5.0) * 5);
        String oil = hybrid ? "POE (hybrid / electric compressor)" : "PAG 46 (R1234yf)";
        String ref = machineRefrigerant;
        return new VehicleSpec(make, model, ref, charge, oil, hybrid ? 120 : 110, hybrid, md.contains("galaxy") || md.contains("7") ? "HP / LP (LP at the dryer)" : "HP / LP");
    }

    /** Saturation pressure (gauge, bar) of R1234yf / R134a at the given temperature. */
    public static double satPressure(double tC) {
        return Math.max(0, 0.0013 * tC * tC + 0.141 * tC + 2.22 - 1.013);
    }

    static Random seeded(String key) {
        long h = 1125899906842597L;
        for (char ch : key.toCharArray()) h = 31 * h + ch;
        h ^= h >>> 33; h *= 0xff51afd7ed558ccdL; h ^= h >>> 33; h *= 0xc4ceb9fe1a85ec53L; h ^= h >>> 33;
        return new Random(h);
    }

    // ------------------------------------------------------------------ program

    public void toggle(Step s, boolean on) {
        if (phase.get() != Phase.SETUP) return;
        if (on) selected.add(s); else selected.remove(s);
        if (s == Step.VACUUM && !on) selected.remove(Step.LEAK);
        if (s == Step.RECOVER && !on) { selected.remove(Step.RISE); selected.remove(Step.DRAIN); }
        bump();
    }

    /** Automatic service, or single function (recovery / vacuum / charge / performance test only). */
    public void program(String mode) {
        if (phase.get() != Phase.SETUP) return;
        selected.clear();
        switch (mode) {
            case "RECOVER" -> selected.addAll(List.of(Step.IDENT, Step.RECOVER, Step.RISE, Step.DRAIN));
            case "VACUUM" -> selected.addAll(List.of(Step.VACUUM, Step.LEAK));
            case "CHARGE" -> selected.addAll(List.of(Step.OIL, Step.UV, Step.CHARGE, Step.HOSES));
            case "PERF" -> selected.add(Step.PERF);
            case "IDENT" -> selected.add(Step.IDENT);
            default -> selected.addAll(EnumSet.allOf(Step.class));
        }
        if (spec != null && spec.hybrid()) selected.remove(Step.UV);
        bump();
    }

    public void setHoses(Hoses h) { if (phase.get() == Phase.SETUP) { hoses = h; bump(); } }

    public void setCharge(int g) { if (phase.get() == Phase.SETUP) { setCharge = Math.max(10, Math.min(3000, g)); bump(); } }

    public void setVacuum(int min) { if (phase.get() == Phase.SETUP) { setVacuumMin = Math.max(1, Math.min(120, min)); prefs.putInt("vacuumMin", setVacuumMin); bump(); } }

    public void setLeak(int min) { if (phase.get() == Phase.SETUP) { setLeakMin = Math.max(1, Math.min(60, min)); prefs.putInt("leakMin", setLeakMin); bump(); } }

    public void setOil(int ml) { if (phase.get() == Phase.SETUP) { setOil = ml; bump(); } }

    public void setUvMl(int ml) { if (phase.get() == Phase.SETUP) { setUv = Math.max(0, Math.min(15, ml)); bump(); } }

    public int plannedSeconds() {
        int s = 0;
        for (Step st : selected) s += switch (st) {
            case IDENT -> 45;
            case RECOVER -> 90 + setCharge / 8;
            case RISE -> 60;
            case DRAIN -> 20;
            case VACUUM -> setVacuumMin * 60;
            case LEAK -> setLeakMin * 60;
            case OIL -> 30;
            case UV -> 15;
            case CHARGE -> 60 + setCharge / 10;
            case HOSES -> 30;
            case PERF -> 120;
        };
        return s;
    }

    // ------------------------------------------------------------------ run

    public void startService() {
        if (phase.get() != Phase.SETUP) return;
        if (selected.isEmpty()) { toast("Select at least one service step"); return; }
        if (selected.contains(Step.CHARGE) && tankG < setCharge + 800) {
            decision.set(Decision.LOW_TANK);
            phase.set(Phase.DECISION);
            prompt.set("Internal vessel: " + f0(tankG) + " g — not enough for " + setCharge + " g + reserve. Fill the internal vessel first");
            bump();
            return;
        }
        double oilNeed = selected.contains(Step.OIL) ? 30 : 0;
        if ((spec.hybrid() ? poeMl : pagMl) < oilNeed) { toast("Not enough " + (spec.hybrid() ? "POE" : "PAG") + " oil. Add!"); return; }
        if (job.get() != null && !claim()) return;
        if (started == null) started = LocalDateTime.now();
        for (Step s : Step.values()) {
            StepRun r = runs.get(s);
            r.state = selected.contains(s) ? StepState.PLANNED : StepState.SKIPPED;
            r.result = selected.contains(s) ? "" : "deselected";
            r.t = 0;
        }
        machineT = 0;
        printout.clear();
        printHeader();
        log("Service started · " + selected.size() + " step(s) · " + hoses.label + " · " + setCharge + " g " + spec.refrigerant());
        phase.set(Phase.RUNNING);
        next(null);
    }

    /** Advances to the first planned step after {@code after}. */
    private void next(Step after) {
        Step n = null;
        for (Step s : Step.values()) {
            if (after != null && s.ordinal() <= after.ordinal()) continue;
            if (runs.get(s).state == StepState.PLANNED) { n = s; break; }
        }
        if (n == null) { finish(); return; }
        begin(n);
    }

    private void begin(Step s) {
        current.set(s);
        StepRun r = runs.get(s);
        r.state = StepState.RUNNING;
        stepT = 0;
        stepProgress = 0;
        stepLen = switch (s) {
            case IDENT -> 45;
            case RECOVER -> 40 + Math.max(10, actualContent) / 8.0 + 30;
            case RISE -> 60;
            case DRAIN -> 20;
            case VACUUM -> setVacuumMin * 60;
            case LEAK -> setLeakMin * 60;
            case OIL -> 30;
            case UV -> 15;
            case CHARGE -> 60 + setCharge / 10.0;
            case HOSES -> 30;
            case PERF -> 120;
        };
        if (s == Step.RECOVER) { scale = 0; }
        if (s == Step.CHARGE) scale = 0;
        prompt.set(switch (s) {
            case IDENT -> "Refrigerant test — sample from the vehicle, please wait…";
            case RECOVER -> "Recovery in progress — refrigerant is recovered from the A/C system and recycled";
            case RISE -> "Pressure rise test — checking for refrigerant still in the system";
            case DRAIN -> "Draining used oil into the used-oil bottle";
            case VACUUM -> "Evacuation — removing air and moisture (" + setVacuumMin + " min)";
            case LEAK -> "Vacuum hold test — " + setLeakMin + " min, pressure must stay stable";
            case OIL -> "Injecting fresh " + (spec.hybrid() ? "POE" : "PAG") + " oil";
            case UV -> "Injecting UV dye";
            case CHARGE -> "Charging " + setCharge + " g " + spec.refrigerant();
            case HOSES -> "Hose clearing — close the couplings at the vehicle and disconnect the hoses when asked";
            case PERF -> "Performance test — start the engine, A/C on MAX, blower max, recirculation, doors closed";
        });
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
        printStep(s);
        bump();
        if (st == StepState.DONE || st == StepState.FAILED && decision.get() == Decision.NONE) next(s);
    }

    void step(double dt) {
        tick.set(tick.get() + 1);
        if (phase.get() != Phase.RUNNING || paused.get()) return;
        Step s = current.get();
        if (s == null) return;
        double mdt = dt * RATE * speed.get();
        stepT += mdt;
        machineT += mdt;
        double p = Math.min(1, stepT / stepLen);
        stepProgress = p;
        switch (s) {
            case IDENT -> {
                if (p >= 1) {
                    if (empty) { purity = 0; identResult = "no sample — system empty"; endStep(StepState.DONE, "no refrigerant in the system (0.0 bar)"); return; }
                    purity = contaminated ? 88.5 + rnd.nextDouble() * 4 : 99.2 + rnd.nextDouble() * 0.7;
                    if (contaminated) {
                        identResult = spec.refrigerant() + " " + f1(purity) + " % · R134a " + f1(100 - purity - 0.6) + " % · air 0.6 %";
                        runs.get(s).state = StepState.FAILED;
                        runs.get(s).result = "FAIL — purity " + f1(purity) + " % (< 95 %)";
                        decision.set(Decision.BAD_REFRIGERANT);
                        phase.set(Phase.DECISION);
                        prompt.set("Bad refrigerant! Purity " + f1(purity) + " % — the unit must not recover it. Recover with a separate recovery unit, then abort");
                        log("Refrigerant test FAIL " + identResult);
                        printStep(s);
                        bump();
                        return;
                    }
                    identResult = spec.refrigerant() + " " + f1(purity) + " % · air " + f1(100 - purity) + " %";
                    endStep(StepState.DONE, "OK — " + identResult);
                }
            }
            case RECOVER -> {
                double rate = 30000.0 / 3600; // 30 kg/h
                double target = actualContent;
                scale = Math.min(target, scale + rate * mdt * (scale < target * 0.85 ? 1 : 0.35));
                double rest = target <= 0 ? 0 : 1 - scale / target;
                lp = hp = initialP * rest - 0.35 * (1 - rest);
                recovered = (int) Math.round(scale);
                if (p >= 1 || (scale >= target && stepT > 40)) {
                    lp = hp = -0.35;
                    tankG += recovered * 0.985;
                    filterKg += recovered / 1000.0;
                    endStep(StepState.DONE, recovered + " g recovered (" + pct(recovered, spec.charge()) + " % of " + spec.charge() + " g)");
                }
            }
            case RISE -> {
                riseMbar = 1.5 + (empty ? 0.5 : 3.0) * p;
                lp = hp = -0.35 + riseMbar / 1000;
                if (p >= 1) endStep(StepState.DONE, "rise " + f1(riseMbar) + " mbar — no refrigerant left in the system");
            }
            case DRAIN -> {
                drained = (int) Math.round(empty ? 4 : 6 + (recovered / (double) spec.charge()) * 14 * p + 2);
                if (p >= 1) {
                    usedOilMl += drained;
                    endStep(StepState.DONE, drained + " ml used oil drained");
                    if (usedOilMl > 150) toast("Drained oil glass emptying! (" + f0(usedOilMl) + " ml)");
                }
            }
            case VACUUM -> {
                double tc = setVacuumMin * 60 / 7.0;
                double floor = leak && !leakRepaired ? 12 : 1.2;
                absMbar = floor + (1013 - floor) * Math.exp(-stepT / tc);
                lp = hp = absMbar / 1000 - 1.013;
                vacuumMin = stepT / 60;
                pumpOilH += mdt / 3600;
                if (stepT > 120 && absMbar > 600) { // no vacuum: gross leak / open circuit
                    decision.set(Decision.NO_VACUUM);
                    phase.set(Phase.DECISION);
                    prompt.set("Not enough vacuum! Carry on?");
                    bump();
                    return;
                }
                if (p >= 1) endStep(StepState.DONE, f0(vacuumMin) + " min · " + f1(absMbar) + " mbar abs.");
            }
            case LEAK -> {
                boolean leaking = leak && !leakRepaired;
                holdRise = leaking ? 3 + 52 * p : 0.6 + 1.4 * p;
                lp = hp = (absMbar + holdRise) / 1000 - 1.013;
                if (p >= 1) {
                    if (leaking) {
                        if (firstHoldRise < 0) firstHoldRise = holdRise;
                        runs.get(s).state = StepState.FAILED;
                        runs.get(s).result = "FAIL — rise " + f0(holdRise) + " mbar in " + setLeakMin + " min";
                        runs.get(s).duration = stepT;
                        decision.set(Decision.LEAK);
                        phase.set(Phase.DECISION);
                        prompt.set("A/C system leakage! Rise " + f0(holdRise) + " mbar — search the leak (UV / forming gas), repair and repeat, or carry on");
                        log("Leak test FAIL · rise " + f0(holdRise) + " mbar");
                        printStep(s);
                        bump();
                        return;
                    }
                    endStep(StepState.DONE, "OK — rise " + f1(holdRise) + " mbar in " + setLeakMin + " min");
                }
            }
            case OIL -> {
                int want = setOil >= 0 ? setOil : Math.max(5, drained);
                oilIn = (int) Math.round(want * p);
                lp = hp = -0.95;
                if (p >= 1) {
                    if (spec.hybrid()) poeMl -= want; else pagMl -= want;
                    endStep(StepState.DONE, want + " ml " + (spec.hybrid() ? "POE" : "PAG") + " injected");
                }
            }
            case UV -> {
                uvIn = (int) Math.round(setUv * p);
                if (p >= 1) { uvMl -= setUv; endStep(StepState.DONE, setUv + " ml UV dye injected"); }
            }
            case CHARGE -> {
                scale = setCharge * Math.min(1, p * 1.05);
                lp = hp = satPressure(ambient) * Math.min(1, scale / (setCharge * 0.4)) - (scale < 5 ? 0.9 : 0);
                charged = (int) Math.round(scale);
                if (p >= 1) {
                    charged = setCharge + rnd.nextInt(9) - 4;
                    tankG -= charged;
                    endStep(StepState.DONE, charged + " g charged (set " + setCharge + " g, ±10 g)");
                }
            }
            case HOSES -> {
                hoseRecovered = (int) Math.round(14 * p);
                if (p >= 1) { tankG += hoseRecovered; endStep(StepState.DONE, hoseRecovered + " g recovered from the hoses · disconnect the couplings"); }
            }
            case PERF -> {
                double fan = perfFault && !perfRepaired ? 1 : 0;
                double e = Math.min(1, p * 2.5);
                lp = satPressure(ambient) + (2.1 - satPressure(ambient)) * e;
                hp = satPressure(ambient) + (13.5 + fan * 8.5 - satPressure(ambient)) * e;
                vent = ambient + ((5.5 + fan * 9) - ambient) * Math.min(1, p * 1.6);
                if (p >= 1) {
                    perfLp = lp; perfHp = hp; perfVent = vent;
                    if (fan > 0) {
                        perfVerdict = "High pressure too high, vent temperature too high → condenser fan not running / condenser blocked";
                        runs.get(s).state = StepState.FAILED;
                        runs.get(s).result = "FAIL — HP " + f1(hp) + " bar · vent " + f1(vent) + " °C";
                        runs.get(s).duration = stepT;
                        decision.set(Decision.PERF_FAIL);
                        phase.set(Phase.DECISION);
                        prompt.set("Performance test NOT OK — " + perfVerdict);
                        log("Performance test FAIL");
                        printStep(s);
                        bump();
                        return;
                    }
                    perfVerdict = "LP and HP in the normal range, vent temperature OK — A/C system works correctly";
                    endStep(StepState.DONE, "OK — LP " + f1(lp) + " bar · HP " + f1(hp) + " bar · vent " + f1(vent) + " °C");
                }
            }
        }
    }

    // ------------------------------------------------------------------ decisions

    /** Leak search result (UV lamp / forming gas sniffer). */
    public String searchLeak() {
        if (decision.get() != Decision.LEAK) return "";
        leakFound = leakLocation;
        log("Leak search: " + leakFound);
        prompt.set("Leak found: " + leakFound + " — repair it, then confirm to repeat vacuum and leak test");
        bump();
        return leakFound;
    }

    /** Leak repaired → vacuum and leak test are repeated. */
    public void leakRepaired() {
        if (decision.get() != Decision.LEAK) return;
        if (leakFound.isBlank()) searchLeak();
        leakRepaired = true;
        log("Leak repaired: " + leakFound + " — repeat vacuum and leak test");
        decision.set(Decision.NONE);
        phase.set(Phase.RUNNING);
        runs.get(Step.VACUUM).state = StepState.PLANNED;
        runs.get(Step.LEAK).state = StepState.PLANNED;
        redoLeak = true;
        begin(Step.VACUUM);
    }

    public void carryOn() {
        Decision d = decision.get();
        if (d == Decision.NONE) return;
        decision.set(Decision.NONE);
        phase.set(Phase.RUNNING);
        switch (d) {
            case LEAK -> { log("Carry on despite leakage (technician decision)"); next(Step.LEAK); }
            case NO_VACUUM -> { runs.get(Step.VACUUM).state = StepState.FAILED; runs.get(Step.VACUUM).result = "not enough vacuum — " + f0(absMbar) + " mbar";
                printStep(Step.VACUUM); next(Step.VACUUM); }
            case PERF_FAIL -> { log("Performance test result accepted as NOT OK"); finish(); }
            case LOW_TANK -> { phase.set(Phase.SETUP); prompt.set("Fill the internal vessel (Menu → Tank filling)"); bump(); }
            case BAD_REFRIGERANT -> { phase.set(Phase.DECISION); abort(); }
            default -> next(current.get());
        }
    }

    /** Performance test repeated after a repair (condenser fan / condenser). */
    public void perfRepaired() {
        if (decision.get() != Decision.PERF_FAIL) return;
        perfRepaired = true;
        log("Repair carried out: condenser fan — repeating performance test");
        decision.set(Decision.NONE);
        phase.set(Phase.RUNNING);
        begin(Step.PERF);
    }

    public void abort() {
        if (phase.get() != Phase.RUNNING && phase.get() != Phase.DECISION) return;
        Step s = current.get();
        if (s != null && runs.get(s).state == StepState.RUNNING) { runs.get(s).state = StepState.ABORTED; runs.get(s).result = "stopped by the technician"; }
        for (StepRun r : runs.values()) if (r.state == StepState.PLANNED) { r.state = StepState.ABORTED; r.result = "not performed (service aborted)"; }
        decision.set(Decision.NONE);
        log("Service aborted");
        finish();
    }

    public void pause() {
        if (phase.get() != Phase.RUNNING) return;
        paused.set(!paused.get());
        log(paused.get() ? "Paused" : "Resumed");
        prompt.set(paused.get() ? "Paused — press PLAY to resume" : "Resumed");
        bump();
    }

    private void finish() {
        current.set(null);
        phase.set(Phase.RESULT);
        services++;
        save();
        printFooter();
        prompt.set(passed() ? "A/C service completed OK — disconnect the hoses and send the protocol" : "A/C service completed NOT OK — send the protocol");
        log("Service finished · " + (passed() ? "OK" : "NOT OK"));
        bump();
    }

    public boolean passed() {
        for (StepRun r : runs.values()) if (r.state == StepState.FAILED || r.state == StepState.ABORTED) return false;
        return true;
    }

    // ------------------------------------------------------------------ machine functions

    /** Internal vessel filling from an external refrigerant bottle. */
    public void fillTank(int grams) {
        if (busy()) return;
        if (grams < 500) { toast("Set the quantity (min. 500 g), then confirm"); return; }
        double max = 16000 - tankG;
        int g = (int) Math.min(grams, max);
        tankG += g;
        log("Int. vessel filling: +" + g + " g");
        if (decision.get() == Decision.LOW_TANK) { decision.set(Decision.NONE); phase.set(Phase.SETUP); }
        prompt.set("Internal vessel filled: " + f0(tankG) + " g");
        save();
        bump();
    }

    public void refillOil(String what) {
        switch (what) {
            case "PAG" -> pagMl = 250;
            case "POE" -> poeMl = 250;
            case "UV" -> uvMl = 250;
            case "USED" -> usedOilMl = 0;
            case "PUMP" -> pumpOilH = 0;
            case "FILTER" -> filterKg = 0;
            default -> { }
        }
        log("Maintenance: " + what + (what.equals("USED") ? " bottle emptied" : what.equals("PUMP") ? " vacuum pump oil changed" : what.equals("FILTER") ? " dryer filter changed" : " bottle replaced"));
        save();
        bump();
    }

    private void save() {
        prefs.putDouble("tank", tankG);
        prefs.putDouble("pag", pagMl);
        prefs.putDouble("poe", poeMl);
        prefs.putDouble("uv", uvMl);
        prefs.putDouble("usedOil", usedOilMl);
        prefs.putDouble("pumpOilH", pumpOilH);
        prefs.putDouble("filterKg", filterKg);
        prefs.putInt("services", services);
    }

    // ------------------------------------------------------------------ printout

    private void printHeader() {
        printout.add("WorkshopNet Service Center");
        printout.add(model + "   " + sync.dLoc());
        printout.add(LocalDateTime.now().format(DateTimeFormatter.ofPattern("dd.MM.yyyy  HH:mm")));
        printout.add("--------------------------------");
        printout.add("Vehicle : " + spec.make() + " " + spec.model());
        if (!plate.isBlank()) printout.add("Plate   : " + plate);
        printout.add("VIN     : " + vin);
        printout.add("Order   : " + (job.get() == null ? "none" : job.get().orderNo()));
        printout.add("User    : " + technician.get().name());
        printout.add("Refrig. : " + spec.refrigerant() + "  set " + setCharge + " g");
        printout.add("--------------------------------");
    }

    private void printStep(Step s) {
        StepRun r = runs.get(s);
        printout.add(String.format(Locale.US, "%-22s %s", s.label, r.state == StepState.DONE ? "OK" : r.state.name()));
        printout.add("  " + r.result);
    }

    private void printFooter() {
        printout.add("--------------------------------");
        printout.add("Internal vessel : " + f0(tankG) + " g");
        printout.add("RESULT          : " + (passed() ? "OK" : "NOT OK"));
        printout.add("");
        printout.add("Signature ____________________");
    }

    // ------------------------------------------------------------------ protocol

    public void post(Runnable after) {
        if (phase.get() != Phase.RESULT) return;
        OilJob j = job.get();
        boolean ok = passed();
        if (j == null) {
            toast("A/C service finished (" + (ok ? "OK" : "NOT OK") + ") — no work order, nothing sent to the DMS");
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
                Platform.runLater(() -> toast("A/C service of order " + j.orderNo() + " sent to the DMS (" + (ok ? "OK" : "NOT OK") + ")"));
            } catch (Exception e) {
                Platform.runLater(() -> toast("NETMAN: " + e.getMessage()));
            }
            refresh();
            Platform.runLater(() -> {
                reset();
                job.set(null);
                dossier.set(null);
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
        dossier.set(null);
        prompt.set("Job cancelled — select a work order");
        bump();
    }

    private String state(Step s) {
        StepRun r = runs.get(s);
        return switch (r.state) {
            case DONE -> "performed";
            case FAILED -> "failed";
            case SKIPPED -> "deselected";
            case ABORTED -> "not performed";
            default -> "not performed";
        };
    }

    public String payload(boolean ok) {
        OilJob j = job.get();
        String specTxt = spec.make() + " " + spec.model() + " · " + spec.refrigerant() + " " + setCharge + " g · " + spec.oil() + " · VIN " + vin;
        LocalDateTime fin = LocalDateTime.now();
        StringBuilder x = new StringBuilder();
        x.append("<MEASUREMENTS TECHNICIAN=\"").append(esc(technician.get().name())).append("\" STATION=\"").append(sync.dLoc())
                .append("\" MODEL=\"").append(esc(model)).append("\" WORKSHOP=\"WorkshopNet Service Center\" SPEC=\"").append(esc(specTxt))
                .append("\" STARTED=\"").append((started == null ? fin : started).format(TS)).append("\" FINISHED=\"").append(fin.format(TS)).append("\">");
        String g;
        // identification
        g = "Refrigerant identification";
        if (runs.get(Step.IDENT).state == StepState.DONE || runs.get(Step.IDENT).state == StepState.FAILED) {
            Measurements.add(x, g, "Refrigerant purity", f1(purity), f1(purity), "95.0", "100.0", "%", empty || purity >= 95);
            String id = empty ? "system empty" : identResult;
            Measurements.add(x, g, "Identified refrigerant", id, id, spec.refrigerant(), spec.refrigerant(), "gas", empty || purity >= 95);
        } else row(x, g, "Refrigerant analysis", Step.IDENT);
        // recovery
        g = "Recovery";
        Measurements.add(x, g, "System pressure at start", f2(initialP), f2(initialP), "0.00", f2(satPressure(ambient) + 0.5), "bar", true);
        if (ran(Step.RECOVER)) {
            Measurements.add(x, g, "Refrigerant recovered", String.valueOf(spec.charge()), String.valueOf(recovered), "0", String.valueOf(spec.charge()), "g", true);
            Measurements.add(x, g, "Refrigerant loss vs. nominal", "0", String.valueOf(100 - pct(recovered, spec.charge())), "0", "100", "%", true);
        } else row(x, g, "Recovery / recycling", Step.RECOVER);
        if (ran(Step.RISE)) Measurements.add(x, g, "Pressure rise test", "0.0", f1(riseMbar), "0.0", "10.0", "mbar", riseMbar <= 10);
        else row(x, g, "Pressure rise test", Step.RISE);
        if (ran(Step.DRAIN)) Measurements.add(x, g, "Used oil drained", "0", String.valueOf(drained), "0", "40", "ml", drained <= 40);
        else row(x, g, "Used oil drain", Step.DRAIN);
        // vacuum
        g = "Vacuum";
        if (ran(Step.VACUUM)) {
            Measurements.add(x, g, "Vacuum time", String.valueOf(setVacuumMin), f0(Math.max(vacuumMin, runs.get(Step.VACUUM).duration / 60)), String.valueOf(setVacuumMin), String.valueOf(setVacuumMin + 1), "min", true);
            Measurements.add(x, g, "Final vacuum (absolute)", "1013", f1(absMbar), "0.0", "10.0", "mbar", absMbar <= 10);
        } else row(x, g, "Vacuum", Step.VACUUM);
        if (ran(Step.LEAK)) {
            boolean lok = runs.get(Step.LEAK).state == StepState.DONE;
            Measurements.add(x, g, "Vacuum hold test (" + setLeakMin + " min)", f1(firstHoldRise < 0 ? holdRise : firstHoldRise), f1(holdRise), "0.0", "10.0", "mbar", lok);
            String lf = leakFound.isBlank() ? (lok ? "no leak" : "leak not located") : leakFound + (leakRepaired ? " — repaired" : "");
            Measurements.add(x, g, "Leak location", lf, lok ? "no leak" : lf, "no leak", "no leak", "location", lok);
        } else row(x, g, "Vacuum hold / leak test", Step.LEAK);
        // charge
        g = "Charge";
        int wantOil = setOil >= 0 ? setOil : Math.max(5, drained);
        if (ran(Step.OIL)) Measurements.add(x, g, "Fresh oil injected (" + (spec.hybrid() ? "POE" : "PAG") + ")", String.valueOf(wantOil), String.valueOf(wantOil), String.valueOf(wantOil - 1), String.valueOf(wantOil + 1), "ml", true);
        else row(x, g, "Fresh oil injection", Step.OIL);
        if (ran(Step.UV)) Measurements.add(x, g, "UV dye injected", String.valueOf(setUv), String.valueOf(setUv), String.valueOf(Math.max(0, setUv - 1)), String.valueOf(setUv + 1), "ml", true);
        else row(x, g, "UV dye injection", Step.UV);
        if (ran(Step.CHARGE)) Measurements.add(x, g, "Refrigerant charged", String.valueOf(setCharge), String.valueOf(charged), String.valueOf(setCharge - 10), String.valueOf(setCharge + 10), "g", Math.abs(charged - setCharge) <= 10);
        else row(x, g, "Refrigerant charge", Step.CHARGE);
        if (ran(Step.HOSES)) Measurements.add(x, g, "Hose contents recovered", "0", String.valueOf(hoseRecovered), "0", "30", "g", true);
        else row(x, g, "Hose clearing", Step.HOSES);
        // performance
        g = "Performance test";
        if (ran(Step.PERF)) {
            boolean pok = runs.get(Step.PERF).state == StepState.DONE;
            Measurements.add(x, g, "Low pressure (LP)", f2(satPressure(ambient)), f2(perfLp), "1.0", "3.5", "bar", perfLp >= 1 && perfLp <= 3.5);
            Measurements.add(x, g, "High pressure (HP)", f2(satPressure(ambient)), f2(perfHp), "8.0", "18.0", "bar", perfHp >= 8 && perfHp <= 18);
            Measurements.add(x, g, "Vent outlet temperature", f1(ambient), f1(perfVent), "2.0", "10.0", "°C", perfVent <= 10);
            Measurements.add(x, g, "Ambient temperature", f1(ambient), f1(ambient), "10.0", "45.0", "°C", true);
            String v = pok ? "OK" : "NOT OK";
            Measurements.add(x, g, "Diagnosis", perfFault ? "condenser fan" : "OK", v + " — " + perfVerdict, "OK", "OK", "verdict", pok);
        } else row(x, g, "Performance test", Step.PERF);
        // machine
        g = "Service unit";
        Measurements.add(x, g, "Hose connection", hoses.label, hoses.label, hoses.label, hoses.label, "ports", true);
        Measurements.add(x, g, "Internal vessel after service", f0(tankG), f0(tankG), "2000", "16000", "g", tankG >= 2000);
        Measurements.add(x, g, "Machine time", f0(plannedSeconds() / 60.0), f0(machineT / 60), "0", f0(Math.max(plannedSeconds() / 60.0 + 20, machineT / 60 + 5)), "min", true);
        Measurements.add(x, g, "Result", ok ? "OK" : "NOT OK", ok ? "OK" : "NOT OK", "OK", "OK", "verdict", ok);
        x.append("</MEASUREMENTS>");
        return x.toString();
    }

    private boolean ran(Step s) {
        StepState st = runs.get(s).state;
        return st == StepState.DONE || st == StepState.FAILED;
    }

    /** Row for a step that did not produce values (deselected or not reached). */
    private void row(StringBuilder x, String g, String name, Step s) {
        String st = state(s);
        boolean ok = runs.get(s).state == StepState.SKIPPED;
        Measurements.add(x, g, name, ok ? "deselected" : "planned", st, ok ? "deselected" : "performed", ok ? "deselected" : "performed", "step", ok);
    }

    // ------------------------------------------------------------------ helpers

    private void reset() {
        phase.set(Phase.IDLE);
        decision.set(Decision.NONE);
        current.set(null);
        paused.set(false);
        selected.clear();
        selected.addAll(EnumSet.allOf(Step.class));
        for (Step s : Step.values()) runs.put(s, new StepRun(s));
        hoses = Hoses.BOTH;
        setOil = -1;
        recovered = drained = oilIn = uvIn = charged = hoseRecovered = 0;
        purity = riseMbar = holdRise = vacuumMin = 0;
        firstHoldRise = -1;
        identResult = leakFound = perfVerdict = "";
        leakRepaired = perfRepaired = redoLeak = false;
        perfLp = perfHp = perfVent = 0;
        absMbar = 1013;
        lp = hp = 0;
        machineT = 0;
        started = null;
        log.clear();
        printout.clear();
        spec = null;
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

    private void bump() { rev.set(rev.get() + 1); }

    private void log(String s) { log.add(0, LocalDateTime.now().format(HM) + "  [" + mmss(machineT) + "]  " + s); }

    private void startTimer() {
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

    /** Test helper: advances the simulation without the FX pulse. */
    public void advance(double seconds) { for (double t = 0; t < seconds; t += 0.05) step(0.05); }

    public double remainingSeconds() {
        double rest = 0;
        for (Step s : Step.values()) {
            StepRun r = runs.get(s);
            if (r.state == StepState.PLANNED) rest += switch (s) {
                case VACUUM -> setVacuumMin * 60;
                case LEAK -> setLeakMin * 60;
                case RECOVER -> 90 + setCharge / 8.0;
                case CHARGE -> 60 + setCharge / 10.0;
                case PERF -> 120;
                case IDENT -> 45;
                case RISE -> 60;
                default -> 25;
            };
        }
        return rest + Math.max(0, stepLen - stepT);
    }

    public double stepElapsed() { return stepT; }

    /** Seeded condition of the vehicle A/C (for tests and the service log). */
    public String condition() {
        return (leak ? "leak@" + leakLocation : "tight") + (contaminated ? " contaminated" : "") + (perfFault ? " condenserFan" : "") + (empty ? " empty" : "") + " content=" + actualContent;
    }

    public double stepLength() { return stepLen; }

    public static String mmss(double s) { return String.format("%02d:%02d", (int) s / 60, (int) s % 60); }

    static int pct(int a, int b) { return b <= 0 ? 0 : (int) Math.round(100.0 * a / b); }

    public static String f2(double v) { return String.format(Locale.US, "%.2f", v); }

    public static String f1(double v) { return String.format(Locale.US, "%.1f", v); }

    public static String f0(double v) { return String.format(Locale.US, "%.0f", v); }

    static String esc(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;");
    }

    public void shutdown() {
        if (timer != null) timer.stop();
        save();
        sync.stop();
        bg.shutdownNow();
        sync.logout();
    }
}
