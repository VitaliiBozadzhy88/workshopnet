package com.workshopnet.dyno;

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
 * Chassis dynamometer engine shared by the power-test apps (Workshop-Net DId family AWNTXPT).
 * Physics: engine power curve (petrol / turbo petrol / diesel shape) × condition, gear ratios, roller
 * inertia, speed-dependent loss force; ambient conditions with standard power correction
 * (DIN 70020, EEC 80/1269, ISO 1585, SAE J1349, JIS D1001).
 * Tests:
 * <ul>
 *   <li>Engine power — continuous (dynamic acceleration in the measuring gear up to max. rpm, then N and
 *       coast-down for the drag power) or discrete (static steps at constant rpm, then coast-down).
 *       Engine power = wheel power + drag power, corrected to standard conditions.</li>
 *   <li>Engine flexibility 60 → 100 km/h in a gear under road-load simulation.</li>
 *   <li>Speedometer check at 50 / 80 / 100 km/h (ECE R39: 0 ≤ indicated − true ≤ 10 % + 4 km/h).</li>
 *   <li>Load simulation (constant speed / traction force / rpm) for warm-up and diagnosis.</li>
 * </ul>
 * A driver assist can drive the prompts; otherwise the technician uses throttle (↑/↓) and gear keys.
 */
public class DynoCore {

    public static final String FAMILY = "AWNTXPT";
    public static final String DID = "AWNTXPT000";
    public static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    public static final DateTimeFormatter HM = DateTimeFormatter.ofPattern("HH:mm:ss");
    public static final double R = 0.315;          // dynamic tyre radius [m]
    public static final double MASS = 1350;         // roller + wheel equivalent inertia [kg]
    public static final double COAST_BRAKE = 900;   // dyno brake force during controlled-deceleration coast-down [N]

    public enum Phase { IDLE, SETUP, PREP, RUN, DECISION, RESULT }

    public enum Test { POWER("Engine power"), FLEX("Engine flexibility 60–100 km/h"), SPEEDO("Speedometer check");
        public final String label;
        Test(String l) { label = l; } }

    public enum Method { CONTINUOUS("Continuous measurement"), DISCRETE("Discrete measurement");
        public final String label;
        Method(String l) { label = l; } }

    public enum Stage { READY, APPROACH, ACCEL, SHIFT, COAST, HOLD, SPEEDO, FLEX_PREP, FLEX_RUN, LOADSIM, DONE }

    public enum LoadMode { NONE("—"), SPEED("Constant speed"), FORCE("Constant traction force"), RPM("Constant engine rpm");
        public final String label;
        LoadMode(String l) { label = l; } }

    public enum Standard {
        DIN("DIN 70020"), EEC("EEC 80/1269"), ISO("ISO 1585"), SAE("SAE J1349"), JIS("JIS D1001"), NONE("no correction");
        public final String label;
        Standard(String l) { label = l; }
    }

    public enum RpmSource { OBD("OBD (VCI)"), OPTICAL("Optical sensor"), CLAMP("Trigger clamp"), TRIAL("Driving trial (calculated)");
        public final String label;
        RpmSource(String l) { label = l; } }

    public enum Decision { NONE, AWD, OIL_COLD, THROTTLE, SLIP, SPEEDO_ENTRY }

    public record Technician(String name, String role) {}

    /** One measured point of the power curve. */
    public record Point(double rpm, double speed, double wheel, double drag, double engine, double corrected, double torque) {}

    public record SpeedoPoint(double target, double actual, double indicated, double deviation, boolean ok) {}

    // ------------------------------------------------------------------ state

    public final String model;
    public final boolean fourWdDyno;
    public final OilSync sync;
    public final ObservableList<OilJob> jobs = FXCollections.observableArrayList();
    public final ObservableList<String> log = FXCollections.observableArrayList();
    public final List<Technician> technicians = List.of(new Technician("Max Mustermann", "Master technician"),
            new Technician("Tobias Reiter", "Dyno operator"), new Technician("Ayse Demir", "Technician"),
            new Technician("Jan Kowalski", "Technician"), new Technician("Ivan Petrenko", "Technician"));
    public final BooleanProperty online = new SimpleBooleanProperty(false);
    public final StringProperty status = new SimpleStringProperty("Connecting…");
    public final ObjectProperty<OilJob> job = new SimpleObjectProperty<>();
    public final ObjectProperty<Technician> technician = new SimpleObjectProperty<>();
    public final BooleanProperty withoutOrder = new SimpleBooleanProperty(false);
    public final ObjectProperty<Phase> phase = new SimpleObjectProperty<>(Phase.IDLE);
    public final ObjectProperty<Decision> decision = new SimpleObjectProperty<>(Decision.NONE);
    public final ObjectProperty<Stage> stage = new SimpleObjectProperty<>(Stage.READY);
    public final ObjectProperty<Test> test = new SimpleObjectProperty<>();
    public final StringProperty prompt = new SimpleStringProperty("Select a work order");
    public final BooleanProperty assist = new SimpleBooleanProperty(true);
    public final DoubleProperty speed = new SimpleDoubleProperty(1.0);
    public final IntegerProperty tick = new SimpleIntegerProperty();
    public final IntegerProperty rev = new SimpleIntegerProperty();

    // vehicle
    /** Body type, wheelbase and paint from the vehicle master data (3D view). */
    public String vBody = "", vWheelbase = "", vColor = "";
    public String make = "", variant = "", vin = "", plate = "", year = "", fuel = "Petrol", drive = "FWD";
    public double ratedKw = 100, ratedRpm = 5500, nominalNm;
    public int gears = 6, measGear = 5;
    public boolean turbo, diesel, awd;
    public double[] ratios = {3.6, 2.1, 1.4, 1.05, 0.85, 0.7};
    public double finalDrive = 3.9;

    // programme
    public final EnumSet<Test> selected = EnumSet.of(Test.POWER, Test.SPEEDO);
    public Method method = Method.CONTINUOUS;
    public Standard standard = Standard.DIN;
    public RpmSource rpmSource = RpmSource.OBD;
    public double accelRate = 2.0;          // km/h per s during the dynamic run
    public int flexGear = 4;

    // checklist
    public boolean strapped, fan, extraction, tyres, zoneClear, liftDown;

    // ambient
    public double ambientC = 21, pressureHpa = 1008, humidity = 45;

    // live
    public double v, throttle, rpm = 0, oilC = 60, force, wheelKw, dragKw, stageT, testT, loadTarget = 80;
    public int gear = 0;
    public LoadMode loadMode = LoadMode.NONE;
    public boolean engineOn;
    public double indicated;

    // results
    public final List<Point> curve = new ArrayList<>();
    public final List<double[]> drag = new ArrayList<>();   // {speed, dragKw}
    public final List<double[]> wheelRaw = new ArrayList<>(); // {rpm, speed, wheelKw}
    public final List<SpeedoPoint> speedo = new ArrayList<>();
    public double flexTime = -1, maxSpeed, cf = 1;
    public Point maxPower, maxTorque;
    public final List<String> loadRecords = new ArrayList<>();
    public final Map<Test, String> results = new EnumMap<>(Test.class);
    public final List<Test> queue = new ArrayList<>();
    public int runs;

    // seeded condition
    private double cond = 1, speedoBias = 1.05, lossK = 1;
    private boolean slipping;
    private String fault = "";

    private final Preferences prefs;
    private final ScheduledExecutorService bg = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "dyno-netman");
        t.setDaemon(true);
        return t;
    });
    private Consumer<String> notifier = s -> { };
    private AnimationTimer timer;
    private LocalDateTime started;
    private Random rnd = new Random();
    private int speedoIdx, discIdx;
    private double holdT, flexStart = -1, holdSum, holdN, oilStartC = 60;
    private final double[] speedoTargets = {50, 80, 100};

    public DynoCore(String model, boolean fourWdDyno, String host, int port, String dLoc, String prefsNode) {
        this.model = model;
        this.fourWdDyno = fourWdDyno;
        this.sync = new OilSync(host, port, dLoc, FAMILY, DID);
        this.prefs = Preferences.userRoot().node(prefsNode + "/" + dLoc);
        speed.set(prefs.getDouble("speed", 1.0));
        String tech = prefs.get("technician", technicians.get(1).name());
        technician.set(technicians.stream().filter(x -> x.name().equals(tech)).findFirst().orElse(technicians.get(1)));
        technician.addListener((o, a, b) -> { if (b != null) prefs.put("technician", b.name()); });
        speed.addListener((o, a, b) -> prefs.putDouble("speed", b.doubleValue()));
        standard = Standard.valueOf(prefs.get("standard", Standard.DIN.name()));
        accelRate = prefs.getDouble("accel", 2.0);
        runs = prefs.getInt("runs", 1873);
    }

    public void setNotifier(Consumer<String> n) { notifier = n; }

    void toast(String s) { notifier.accept(s); }

    // ------------------------------------------------------------------ NETMAN

    public void start() {
        bg.scheduleWithFixedDelay(this::refresh, 0, 10, TimeUnit.SECONDS);
        bg.scheduleWithFixedDelay(() -> sync.heartbeat(model + (job.get() != null && phase.get() == Phase.RUN ? " · power test " + job.get().orderNo() : " · ready")),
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
        if (j.state() == OilJob.State.DONE) { toast("Power test of order " + j.orderNo() + " is already done."); return false; }
        reset();
        withoutOrder.set(false);
        job.set(j);
        bg.execute(() -> {
            Dossier d = null;
            try { d = sync.dossier(j.orderNo()); } catch (Exception ignored) { }
            Dossier fd = d;
            Platform.runLater(() -> {
                vehicle(fd, j, seeded("PT8:" + j.orderNo() + "/" + j.position()));
                phase.set(Phase.SETUP);
                prompt.set("Check vehicle data and nominal values, select tests and correction standard");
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
        prompt.set("Test without work order — enter the vehicle data");
        bump();
    }

    public boolean busy() { return phase.get() == Phase.RUN || phase.get() == Phase.DECISION || phase.get() == Phase.PREP && v > 1; }

    private void vehicle(Dossier d, OilJob j, Random r) {
        rnd = new Random(r.nextLong());
        String m = j == null ? "VW Golf 8 2.0 TSI" : Objects.toString(j.model(), "");
        make = d != null && d.v("make") != null ? d.v("make") : m.contains(" ") ? m.substring(0, m.indexOf(' ')) : m;
        vBody = d != null && d.v("body") != null ? d.v("body") : "";
        vWheelbase = d != null && d.v("wheelbase") != null ? d.v("wheelbase") : "";
        vColor = d != null && d.v("color") != null ? d.v("color") : "";
        variant = d != null && d.v("variant") != null ? d.v("variant") : m.contains(" ") ? m.substring(m.indexOf(' ') + 1) : m;
        vin = j != null && j.vin() != null && !j.vin().isBlank() ? j.vin() : "WVWZZZCDZMW512047";
        plate = j == null ? "" : Objects.toString(j.plate(), "");
        String fr = d == null ? null : d.v("first_registration");
        year = fr != null && fr.length() >= 4 ? fr.substring(0, 4) : "2020";
        String f = d == null || d.v("fuel") == null ? "" : d.v("fuel").toLowerCase();
        String all = (make + " " + variant).toLowerCase();
        diesel = f.contains("diesel") || all.matches(".*(tdi|cdi|dci|hdi|crdi|\\bd\\b|diesel|\\d{3}d\\b).*");
        turbo = diesel || all.matches(".*(tsi|tfsi|turbo|ecoboost|\\bt\\b|\\d\\.\\dt).*");
        fuel = diesel ? "Diesel" : "Petrol";
        String kw = d == null ? null : d.v("power_kw");
        try { ratedKw = kw != null ? Double.parseDouble(kw.replaceAll("[^0-9.]", "")) : guessKw(all); } catch (NumberFormatException e) { ratedKw = guessKw(all); }
        ratedRpm = diesel ? 4000 : turbo ? 5500 : 6000;
        String dr = d == null || d.v("drive") == null ? "" : d.v("drive").toLowerCase();
        awd = dr.contains("awd") || dr.contains("4") || all.matches(".*(4motion|quattro|xdrive|4matic|awd|4x4).*");
        drive = awd ? "AWD" : dr.contains("front") ? "FWD" : dr.contains("rwd") || dr.contains("rear") || all.matches(".*(bmw|mercedes).*") ? "RWD" : "FWD";
        String g = d == null || d.v("transmission") == null ? "" : d.v("transmission");
        gears = g.matches(".*\\b5\\b.*") ? 5 : 6;
        ratios = gears == 5 ? new double[]{3.45, 1.94, 1.29, 0.97, 0.78} : new double[]{3.6, 2.1, 1.4, 1.05, 0.85, 0.7};
        finalDrive = diesel ? 3.4 : 3.9;
        measGear = 4;
        flexGear = Math.min(4, gears);
        nominalNm = maxTorqueNominal();
        // seeded condition
        double x = r.nextDouble();
        cond = x < 0.18 ? 0.80 + r.nextDouble() * 0.04 : 0.94 + r.nextDouble() * 0.08;
        fault = x < 0.18 ? (diesel || turbo ? "boost pressure low (charge-air leak)" : "intake restricted / misfire under load") : "";
        lossK = 0.9 + r.nextDouble() * 0.25;
        speedoBias = 1.02 + r.nextDouble() * 0.07;
        slipping = r.nextDouble() < 0.12;
        oilStartC = 45 + r.nextInt(45);
        oilC = oilStartC;
        ambientC = 16 + r.nextInt(14);
        pressureHpa = 990 + r.nextInt(35);
        humidity = 30 + r.nextInt(45);
        rpmSource = Integer.parseInt(year) >= 2005 ? RpmSource.OBD : diesel ? RpmSource.OPTICAL : RpmSource.CLAMP;
        strapped = fan = extraction = tyres = zoneClear = false;
        liftDown = false;
        cf = correction(standard);
    }

    private static double guessKw(String s) {
        if (s.matches(".*\\b7\\b.*") || s.contains("745") || s.contains("750")) return 245;
        if (s.contains("galaxy")) return 96;
        if (s.contains("golf")) return s.contains("1.6") ? 74 : 110;
        if (s.contains("megane") || s.contains("mégane")) return 79;
        if (s.contains("astra")) return 74;
        if (s.contains("a klasse") || s.contains("a-class") || s.contains(" a ")) return 100;
        return 100;
    }

    static Random seeded(String key) {
        long h = 1125899906842597L;
        for (char ch : key.toCharArray()) h = 31 * h + ch;
        h ^= h >>> 33; h *= 0xff51afd7ed558ccdL; h ^= h >>> 33; h *= 0xc4ceb9fe1a85ec53L; h ^= h >>> 33;
        return new Random(h);
    }

    // ------------------------------------------------------------------ engine / dyno physics

    /** Relative power curve P/Prated at x = rpm / ratedRpm (Leyland-type cubic, with limiter / governor). */
    public double shape(double x) {
        if (x <= 0) return 0;
        double a1, a2, a3;
        if (diesel) { a1 = 0.6; a2 = 1.4; a3 = 1.0; }
        else if (turbo) { a1 = 0.87; a2 = 1.13; a3 = 1.0; }
        else { a1 = 1.0; a2 = 1.0; a3 = 1.0; }
        double p = a1 * x + a2 * x * x - a3 * x * x * x;
        if (diesel && x > 1.0) p *= Math.max(0, 1 - (x - 1.0) / 0.12);          // governor
        if (!diesel && x > 1.1) p *= Math.max(0, 1 - (x - 1.1) / 0.03);          // rev limiter
        return Math.max(0, p);
    }

    /** Engine power [kW] at rpm and throttle under the current ambient conditions. */
    public double enginePower(double rpmNow, double thr) {
        return ratedKw * cond * shape(rpmNow / ratedRpm) * Math.max(0, Math.min(1, thr)) / cf;
    }

    public double maxTorqueNominal() {
        double best = 0;
        for (double r = 1000; r <= ratedRpm * 1.1; r += 50) best = Math.max(best, ratedKw * shape(r / ratedRpm) * 9549 / r);
        return Math.round(best / 5) * 5;
    }

    public double maxRpm() { return ratedRpm * (diesel ? 1.08 : 1.1); }

    public double rpmPerKmh(int g) {
        if (g <= 0) return 0;
        double wheelRps = (1 / 3.6) / (2 * Math.PI * R);
        return wheelRps * 60 * ratios[g - 1] * finalDrive;
    }

    /** Speed-dependent loss force (tyres + drivetrain) [N]. */
    public double lossForce(double kmh) { return lossK * (80 + 0.9 * kmh + 0.0035 * kmh * kmh); }

    /** Road-load force for the flexibility test (rolling + aero of the vehicle) [N]. */
    public double roadLoad(double kmh) { return 180 + 0.38 * kmh * kmh / 3.6; }

    /** Correction factor (standard power / measured power). */
    public double correction(Standard s) {
        double T = ambientC + 273.15, p = pressureHpa / 10.0;
        double pv = humidity / 100 * 0.6112 * Math.exp(17.62 * ambientC / (243.12 + ambientC)); // kPa
        double pd = p - pv;
        return switch (s) {
            case DIN -> (101.3 / p) * Math.sqrt(T / 293.15);
            case EEC, ISO -> diesel ? Math.pow(Math.pow(99 / pd, turbo ? 0.7 : 1.0) * Math.pow(T / 298, turbo ? 1.5 : 0.7), 1.2)
                    : Math.pow(99 / pd, 1.2) * Math.pow(T / 298, 0.6);
            case SAE -> 1.18 * (99 / pd) * Math.sqrt(T / 298) - 0.18;
            case JIS -> (99 / pd) * Math.sqrt(T / 298);
            case NONE -> 1.0;
        };
    }

    // ------------------------------------------------------------------ programme / preparation

    public void setStandard(Standard s) {
        standard = s;
        prefs.put("standard", s.name());
        cf = correction(s);
        if (!curve.isEmpty()) recompute();
        bump();
    }

    public void setMethod(Method m) { if (phase.get() == Phase.SETUP || phase.get() == Phase.PREP) { method = m; bump(); } }

    public void setRpmSource(RpmSource s) { rpmSource = s; bump(); }

    public void setAccel(double a) { accelRate = Math.max(0.5, Math.min(6, a)); prefs.putDouble("accel", accelRate); bump(); }

    public void setNominal(double kw, double rpmRated) {
        if (phase.get() != Phase.SETUP) return;
        ratedKw = Math.max(20, Math.min(800, kw));
        ratedRpm = Math.max(2500, Math.min(9000, rpmRated));
        nominalNm = maxTorqueNominal();
        bump();
    }

    public void setMeasGear(int g) { if (!busyRun()) { measGear = Math.max(2, Math.min(gears, g)); bump(); } }

    public void toggle(Test t, boolean on) {
        if (phase.get() != Phase.SETUP && phase.get() != Phase.PREP) return;
        if (on) selected.add(t); else selected.remove(t);
        bump();
    }

    /** SETUP → PREP: safety checklist and warm-up. */
    public void prepare() {
        if (phase.get() != Phase.SETUP) return;
        if (selected.isEmpty()) { toast("Select at least one test"); return; }
        if (awd && !fourWdDyno) {
            decision.set(Decision.AWD);
            phase.set(Phase.DECISION);
            prompt.set("All-wheel drive vehicle on a 2WD dyno: activate the dyno / roller test mode with the diagnostic tester (or disconnect the propeller shaft), then confirm");
            bump();
            return;
        }
        if (job.get() != null && !claim()) return;
        if (started == null) started = LocalDateTime.now();
        phase.set(Phase.PREP);
        prompt.set("Drive onto the rollers, lower the lifting beam, strap the vehicle, position the cooling fan and exhaust extraction");
        log("Preparation · " + make + " " + variant + " · " + drive + (fourWdDyno ? " · 4WD dyno" : " · 2WD dyno"));
        bump();
    }

    public void awdConfirmed() {
        if (decision.get() != Decision.AWD) return;
        awd = false;
        drive = drive + " (dyno mode active)";
        decision.set(Decision.NONE);
        phase.set(Phase.SETUP);
        log("AWD: dyno mode activated with the diagnostic tester");
        prepare();
    }

    public void check(String item, boolean on) {
        switch (item) {
            case "lift" -> liftDown = on;
            case "strap" -> strapped = on;
            case "fan" -> fan = on;
            case "extraction" -> extraction = on;
            case "tyres" -> tyres = on;
            case "zone" -> zoneClear = on;
            default -> { }
        }
        bump();
    }

    public boolean prepared() { return liftDown && strapped && fan && extraction && tyres && zoneClear; }

    public void startEngine() {
        engineOn = true;
        if (gear < 0) gear = 0;
        log("Engine started · idle " + (diesel ? 800 : 750) + " rpm");
        bump();
    }

    /** Starts the selected tests in order. */
    public void startTests() {
        if (phase.get() != Phase.PREP) return;
        if (!prepared()) { toast("Complete the safety checklist first"); return; }
        if (!engineOn) startEngine();
        queue.clear();
        for (Test t : Test.values()) if (selected.contains(t)) queue.add(t);
        cf = correction(standard);
        if (selected.contains(Test.POWER) && oilC < 80) {
            decision.set(Decision.OIL_COLD);
            phase.set(Phase.DECISION);
            prompt.set("Engine oil " + f0(oilC) + " °C — operating temperature ≥ 80 °C required. Warm up with load simulation (constant speed 80 km/h)");
            bump();
            return;
        }
        phase.set(Phase.RUN);
        nextTest();
    }

    /** Warm-up with load simulation until the oil reaches 80 °C. */
    public void warmUp() {
        if (decision.get() != Decision.OIL_COLD) return;
        decision.set(Decision.NONE);
        phase.set(Phase.RUN);
        loadMode = LoadMode.SPEED;
        loadTarget = 80;
        stage.set(Stage.LOADSIM);
        test.set(null);
        stageT = 0;
        prompt.set("Warm-up: load simulation constant speed 80 km/h, " + measGear + ". gear, part throttle — until oil ≥ 80 °C");
        log("Warm-up with load simulation 80 km/h");
        bump();
    }

    private void nextTest() {
        if (queue.isEmpty()) { finish(); return; }
        Test t = queue.removeFirst();
        test.set(t);
        testT = 0;
        switch (t) {
            case POWER -> {
                curve.clear(); drag.clear(); wheelRaw.clear(); maxPower = maxTorque = null; discIdx = 0; maxSpeed = 0;
                stage(Stage.APPROACH, "Accelerate gently up to the measuring gear (" + measGear + ".); at " + f0(startRpm()) + "–" + f0(startRpm() + 600) + " rpm go to FULL THROTTLE");
            }
            case FLEX -> stage(Stage.FLEX_PREP, "Flexibility: " + flexGear + ". gear, constant 55 km/h — then FULL THROTTLE to 100 km/h");
            case SPEEDO -> { speedo.clear(); speedoIdx = 0; stage(Stage.SPEEDO, "Speedometer check: hold " + f0(speedoTargets[0]) + " km/h on the roller display"); }
        }
        log(t.label + " started");
    }

    private void stage(Stage s, String msg) {
        stage.set(s);
        stageT = 0;
        holdT = 0;
        holdSum = holdN = 0;
        prompt.set(msg);
        bump();
    }

    // ------------------------------------------------------------------ driver input

    public void setThrottle(double t) { throttle = Math.max(0, Math.min(1, t)); }

    public void setGear(int g) {
        if (!engineOn) { toast("Start the engine first"); return; }
        gear = Math.max(0, Math.min(gears, g));
        bump();
    }

    public void setAssist(boolean on) { assist.set(on); bump(); }

    public void setLoad(LoadMode m, double target) {
        if (phase.get() != Phase.PREP && !(phase.get() == Phase.RUN && stage.get() == Stage.LOADSIM)) { toast("Load simulation only during preparation"); return; }
        loadMode = m;
        loadTarget = target;
        if (m == LoadMode.NONE) { stage.set(Stage.READY); prompt.set("Load simulation off"); bump(); return; }
        if (phase.get() == Phase.PREP) {
            if (!prepared()) { toast("Complete the safety checklist first"); loadMode = LoadMode.NONE; return; }
            if (!engineOn) startEngine();
            phase.set(Phase.RUN);
            test.set(null);
        }
        stage.set(Stage.LOADSIM);
        stageT = 0;
        prompt.set("Load simulation: " + m.label + " " + f0(target) + switch (m) { case SPEED -> " km/h"; case FORCE -> " N"; case RPM -> " rpm"; default -> ""; });
        log("Load simulation " + m.label + " " + f0(target));
        bump();
    }

    /** Stores the current load-simulation operating point. */
    public void recordLoadPoint() {
        if (stage.get() != Stage.LOADSIM) return;
        String r = loadMode.label + " · " + f0(v) + " km/h · " + f0(rpm) + " rpm · " + f0(force) + " N · " + f1(wheelKw) + " kW wheel";
        loadRecords.add(r);
        log("Recorded: " + r);
        bump();
    }

    public void endLoadSim() {
        if (stage.get() != Stage.LOADSIM) return;
        loadMode = LoadMode.NONE;
        if (test.get() == null && !queue.isEmpty() && phase.get() == Phase.RUN) {
            if (oilC < 80) { toast("Oil " + f0(oilC) + " °C — keep warming up (≥ 80 °C)"); loadMode = LoadMode.SPEED; return; }
            warmedUp = false;
            log("Warm-up finished · oil " + f0(oilC) + " °C");
            nextTest();
            return;
        }
        phase.set(Phase.PREP);
        stage.set(Stage.READY);
        prompt.set("Load simulation ended — start the tests");
        bump();
    }

    private boolean warmedUp;

    /** Speedometer: indicated value entered (or read via OBD). */
    public void enterIndicated(double kmh) {
        if (stage.get() != Stage.SPEEDO || decision.get() != Decision.SPEEDO_ENTRY) return;
        double tgt = speedoTargets[speedoIdx];
        double dev = kmh - v;
        boolean ok = dev >= 0 && dev <= 0.1 * v + 4;
        speedo.add(new SpeedoPoint(tgt, v, kmh, dev / v * 100, ok));
        log(String.format(Locale.US, "Speedometer %.0f km/h: indicated %.0f km/h (%+.1f %%) %s", v, kmh, dev / v * 100, ok ? "OK" : "NOT OK"));
        decision.set(Decision.NONE);
        phase.set(Phase.RUN);
        speedoIdx++;
        if (speedoIdx >= speedoTargets.length) {
            results.put(Test.SPEEDO, speedo.stream().allMatch(SpeedoPoint::ok) ? "OK" : "NOT OK");
            stage(Stage.DONE, "Speedometer check finished — release the throttle, brake gently with the rollers");
            return;
        }
        stage(Stage.SPEEDO, "Hold " + f0(speedoTargets[speedoIdx]) + " km/h on the roller display");
    }

    public double obdSpeedo() { return Math.round(v * speedoBias); }

    public void throttleOk() {
        if (decision.get() != Decision.THROTTLE && decision.get() != Decision.SLIP) return;
        if (decision.get() == Decision.SLIP) { slipping = false; log("Tyre pressure raised / straps tightened — repeating"); }
        decision.set(Decision.NONE);
        phase.set(Phase.RUN);
        if (test.get() == Test.POWER) {
            curve.clear(); drag.clear(); wheelRaw.clear(); discIdx = 0;
            stage(Stage.APPROACH, "Repeat: accelerate to the measuring gear (" + measGear + ".), then FULL THROTTLE");
        }
    }

    public void skipTest() {
        if (phase.get() != Phase.RUN && phase.get() != Phase.DECISION) return;
        Test t = test.get();
        if (t != null) { results.put(t, "aborted"); log(t.label + " aborted"); }
        decision.set(Decision.NONE);
        phase.set(Phase.RUN);
        throttle = 0;
        stage(Stage.DONE, "Test aborted — bring the rollers to a standstill");
    }

    public void abort() {
        if (!busy() && phase.get() != Phase.PREP) return;
        for (Test t : selected) results.putIfAbsent(t, "aborted");
        queue.clear();
        throttle = 0;
        decision.set(Decision.NONE);
        log("Measurement stopped");
        finish();
    }

    // ------------------------------------------------------------------ simulation

    void step(double dt) {
        tick.set(tick.get() + 1);
        double sdt = dt * speed.get();
        if (phase.get() == Phase.DECISION) { if (decision.get() != Decision.SPEEDO_ENTRY) coastTo(sdt, 0); return; }
        if (phase.get() != Phase.RUN && phase.get() != Phase.PREP) { v = 0; rpm = engineOn ? idle() : 0; wheelKw = dragKw = force = 0; return; }
        stageT += sdt;
        testT += sdt;
        if (assist.get()) driver();
        Stage s = stage.get();
        double k = rpmPerKmh(gear);
        rpm = gear > 0 && v > 1 ? Math.max(idle(), v * k) : engineOn ? idle() + throttle * (gear == 0 ? 2500 : 0) : 0;
        double pe = gear > 0 && engineOn ? enginePower(rpm, throttle) : 0;
        double fDrive = v > 0.5 && gear > 0 ? pe * 1000 / (v / 3.6) : (gear > 0 && throttle > 0.05 && engineOn ? 1800 * throttle : 0);
        if (slipping && throttle > 0.9 && v > 30 && s == Stage.ACCEL) fDrive *= 0.97;
        double fLoss = v > 0.1 ? lossForce(v) : 0;
        double a; // km/h per s
        switch (s) {
            case ACCEL -> {
                if (throttle < 0.95) { a = 0; force = Math.max(0, fDrive - fLoss); }
                else { a = accelRate; force = Math.max(0, fDrive - fLoss - MASS * accelRate / 3.6); }
            }
            case HOLD, SPEEDO -> {
                double tgt = s == Stage.HOLD ? discreteRpm() / Math.max(1e-6, k) : speedoTargets[Math.min(speedoIdx, speedoTargets.length - 1)];
                if (s == Stage.HOLD && v < tgt - 2) { a = Math.min(6, (fDrive - fLoss) / MASS * 3.6); force = 0; }
                else { a = Math.max(-6, Math.min(6, (tgt - v) * 1.5)); force = Math.max(0, fDrive - fLoss); }
            }
            case LOADSIM -> {
                switch (loadMode) {
                    case SPEED -> { a = Math.max(-6, Math.min(6, (loadTarget - v) * 1.2)); force = Math.max(0, fDrive - fLoss); }
                    case RPM -> { double tv = loadTarget / Math.max(1e-6, k); a = Math.max(-6, Math.min(6, (tv - v) * 1.2)); force = Math.max(0, fDrive - fLoss); }
                    case FORCE -> { force = loadTarget; a = (fDrive - fLoss - loadTarget) / MASS * 3.6; }
                    default -> { a = (fDrive - fLoss) / MASS * 3.6; force = 0; }
                }
                if (oilC < 95) oilC += sdt * (0.25 + throttle * 0.6);
                if (test.get() == null && selected.contains(Test.POWER) && oilC >= 80 && !warmedUp && curve.isEmpty() && !queue.isEmpty()) {
                    warmedUp = true;
                    prompt.set("Oil " + f0(oilC) + " °C — operating temperature reached. End load simulation to start the measurement");
                    bump();
                    if (assist.get()) { endLoadSim(); return; }
                }
            }
            case FLEX_PREP -> { if (gear == flexGear && v > 45) { a = Math.max(-6, Math.min(6, (55 - v) * 1.2)); force = Math.max(0, fDrive - fLoss); } else { force = roadLoad(v); a = (fDrive - fLoss - force) / MASS * 3.6; } }
            case FLEX_RUN -> { force = roadLoad(v); a = (fDrive - fLoss - force) / MASS * 3.6; }
            default -> { force = 0; a = (fDrive - fLoss - 0) / MASS * 3.6 - (throttle < 0.02 && s == Stage.DONE ? 4 : 0); }
        }
        if (gear == 0 || !engineOn) {
            double brake = s == Stage.COAST ? COAST_BRAKE : 0;   // controlled deceleration: known dyno brake force
            a = -(fLoss + brake) / MASS * 3.6 - (s == Stage.DONE ? 4 : 0);
            force = brake;
        }
        v = Math.max(0, v + a * sdt);
        if (gear > 0 && v * k > maxRpm() * 1.01 && s != Stage.ACCEL) v = maxRpm() / k;
        maxSpeed = Math.max(maxSpeed, v);
        wheelKw = s == Stage.ACCEL && throttle >= 0.95 ? Math.max(0, fDrive - fLoss) * v / 3.6 / 1000 : force * v / 3.6 / 1000;
        dragKw = fLoss * v / 3.6 / 1000;
        if (rpm > 0 && throttle > 0.3) oilC = Math.min(110, oilC + sdt * 0.02);
        logic(s, sdt);
    }

    private double idle() { return engineOn ? (diesel ? 800 : 750) : 0; }

    private void coastTo(double sdt, double target) {
        double fLoss = v > 0.1 ? lossForce(v) : 0;
        v = Math.max(target, v - (fLoss / MASS * 3.6 + 3) * sdt);
        rpm = gear > 0 && v > 1 ? v * rpmPerKmh(gear) : idle();
        wheelKw = 0;
        dragKw = fLoss * v / 3.6 / 1000;
    }

    private double startRpm() { return diesel ? 1300 : 1600; }

    private double discreteRpm() {
        double step = diesel ? 400 : 500;
        return startRpm() + 400 + discIdx * step;
    }

    private int discreteSteps() { return (int) Math.floor((ratedRpm * 1.02 - startRpm() - 400) / (diesel ? 400 : 500)) + 1; }

    /** Stage transitions. */
    private void logic(Stage s, double sdt) {
        switch (s) {
            case APPROACH -> {
                if (gear == measGear && throttle >= 0.95 && rpm >= startRpm() && rpm <= startRpm() + 600) {
                    if (method == Method.CONTINUOUS) stage(Stage.ACCEL, "FULL THROTTLE — dynamic measurement " + f1(accelRate) + " km/h/s up to max. rpm");
                    else stage(Stage.HOLD, "Discrete measurement — FULL THROTTLE, the dyno holds " + f0(discreteRpm()) + " rpm");
                }
            }
            case ACCEL -> {
                if (throttle < 0.95) {
                    if (stageT > 2 && !assist.get()) { decision.set(Decision.THROTTLE); phase.set(Phase.DECISION); prompt.set("Full throttle released during the measurement — repeat the run"); bump(); }
                    return;
                }
                wheelRaw.add(new double[]{rpm, v, wheelKw});
                if (slipping && v > 40) {
                    decision.set(Decision.SLIP);
                    phase.set(Phase.DECISION);
                    prompt.set("Tyre slip detected (roller speed ≠ wheel speed) — raise tyre pressure / tighten straps and repeat");
                    log("Tyre slip detected at " + f0(v) + " km/h");
                    bump();
                    return;
                }
                if (rpm >= maxRpm() * 0.995) {
                    stage(Stage.SHIFT, "Max. rpm reached — shift to N (declutch) and release the throttle. Do not brake!");
                    log("Max. rpm " + f0(rpm) + " at " + f0(v) + " km/h");
                }
            }
            case HOLD -> {
                double tgt = discreteRpm();
                if (Math.abs(rpm - tgt) < 40 && throttle >= 0.95) {
                    holdT += sdt;
                    if (holdT > 3) { holdSum += force * v / 3.6 / 1000; holdN++; }
                    if (holdT > 5) {
                        wheelRaw.add(new double[]{rpm, v, holdSum / Math.max(1, holdN)});
                        log("Step " + f0(tgt) + " rpm: " + f1(holdSum / Math.max(1, holdN)) + " kW wheel");
                        discIdx++;
                        if (discIdx >= discreteSteps()) stage(Stage.SHIFT, "Last step measured — shift to N and release the throttle. Coast down, do not brake!");
                        else stage(Stage.HOLD, "FULL THROTTLE — the dyno holds " + f0(discreteRpm()) + " rpm");
                    }
                }
            }
            case SHIFT -> { if (gear == 0 && throttle < 0.05) stage(Stage.COAST, "Coast-down — drag power is measured. Do not brake!"); }
            case COAST -> {
                drag.add(new double[]{v, dragKw});
                double stopAt = Math.max(15, startRpm() / rpmPerKmh(measGear) - 5);
                if (v <= stopAt) {
                    computeCurve();
                    results.put(Test.POWER, powerOk() ? "OK" : "NOT OK");
                    log(String.format(Locale.US, "Engine power %s: %.1f kW at %.0f rpm · %.0f Nm at %.0f rpm (%s)", standard.label, maxPower.corrected(), maxPower.rpm(),
                            maxTorque.torque(), maxTorque.rpm(), results.get(Test.POWER)));
                    stage(Stage.DONE, "Power measurement finished — brake the rollers to a standstill");
                }
            }
            case SPEEDO -> {
                double tgt = speedoTargets[speedoIdx];
                if (Math.abs(v - tgt) < 0.7) {
                    holdT += sdt;
                    indicated = obdSpeedo();
                    if (holdT > 3 && decision.get() == Decision.NONE) {
                        decision.set(Decision.SPEEDO_ENTRY);
                        phase.set(Phase.DECISION);
                        prompt.set("Roller speed " + f0(v) + " km/h — enter the speed shown on the speedometer (or read via OBD)");
                        bump();
                    }
                } else holdT = 0;
            }
            case FLEX_PREP -> {
                if (gear == flexGear && Math.abs(v - 55) < 3 && stageT > 2 && throttle >= 0.95) stage(Stage.FLEX_RUN, "FULL THROTTLE — time from 60 to 100 km/h");
            }
            case FLEX_RUN -> {
                if (flexStart < 0 && v >= 60) flexStart = testT;
                if (v >= 100 && flexStart >= 0) {
                    flexTime = testT - flexStart;
                    flexStart = -1;
                    results.put(Test.FLEX, "OK");
                    log(String.format(Locale.US, "Flexibility %d. gear 60–100 km/h: %.1f s", flexGear, flexTime));
                    stage(Stage.DONE, "Flexibility measured — release the throttle");
                } else if (stageT > 120) {
                    results.put(Test.FLEX, "NOT OK");
                    stage(Stage.DONE, "100 km/h not reached");
                }
            }
            case DONE -> {
                if (v < 1) {
                    v = 0;
                    gear = 0;
                    if (phase.get() == Phase.RUN && test.get() != null) nextTest();
                }
            }
            default -> { }
        }
    }

    /** Driver assist: follows the prompts (gear, throttle). */
    private void driver() {
        Stage s = stage.get();
        switch (s) {
            case APPROACH -> {
                int want = Math.min(measGear, Math.max(1, (int) Math.floor(v / 22) + 1));
                if (v > 8 && gear < want) gear = want;
                if (gear == 0) gear = 1;
                if (gear < measGear) throttle = 0.5;
                else if (rpm > startRpm() + 500) throttle = 0;       // too fast: let the rollers slow down
                else throttle = rpm >= startRpm() ? 1 : 0.5;
            }
            case ACCEL, HOLD -> throttle = 1;
            case SHIFT -> { gear = 0; throttle = 0; }
            case COAST -> { gear = 0; throttle = 0; }
            case SPEEDO -> {
                double tgt = speedoTargets[speedoIdx];
                int want = Math.min(gears, Math.max(1, (int) Math.floor(v / 25) + 1));
                if (gear < want) gear = want;
                if (gear == 0) gear = 1;
                throttle = Math.max(0.05, Math.min(1, 0.15 + (tgt - v) * 0.08 + lossForce(tgt) * tgt / 3.6 / 1000 / Math.max(1, ratedKw) * 2));
            }
            case FLEX_PREP -> {
                int want = v > 38 ? flexGear : Math.min(flexGear, Math.max(1, (int) Math.floor(v / 14) + 1));
                if (gear < want) gear = want;
                if (gear == 0) gear = 1;
                throttle = gear == flexGear && Math.abs(v - 55) < 3 && stageT > 2 ? 1 : v > 45 && gear == flexGear ? 0.3 : 0.6;
            }
            case FLEX_RUN -> throttle = 1;
            case LOADSIM -> {
                if (loadMode == LoadMode.SPEED || loadMode == LoadMode.RPM) {
                    if (gear == 0) gear = 1;
                    int want = Math.min(loadMode == LoadMode.RPM ? measGear : gears - 1, Math.max(1, (int) Math.floor(v / 22) + 1));
                    if (gear < want) gear = want;
                    throttle = 0.35;
                } else if (loadMode == LoadMode.FORCE) { if (gear == 0) gear = Math.min(3, gears); throttle = 0.6; }
            }
            case DONE -> throttle = 0;
            default -> { }
        }
    }

    // ------------------------------------------------------------------ evaluation

    private double dragAt(double kmh) {
        if (drag.isEmpty()) return lossForce(kmh) * kmh / 3.6 / 1000;
        double[] best = drag.getFirst();
        for (double[] d : drag) if (Math.abs(d[0] - kmh) < Math.abs(best[0] - kmh)) best = d;
        return best[1];
    }

    private void computeCurve() {
        curve.clear();
        wheelRaw.sort(Comparator.comparingDouble(a -> a[0]));
        double lastRpm = -1e9;
        for (double[] w : wheelRaw) {
            if (w[0] - lastRpm < (method == Method.CONTINUOUS ? 100 : 1)) continue;
            lastRpm = w[0];
            double noise = 1 + rnd.nextGaussian() * 0.004;
            double wheel = w[2] * noise;
            double d = dragAt(w[1]);
            double eng = wheel + d;
            double corr = eng * cf;
            double tq = corr * 9549 / Math.max(1, w[0]);
            curve.add(new Point(w[0], w[1], wheel, d, eng, corr, tq));
        }
        recompute();
    }

    private void recompute() {
        if (curve.isEmpty()) return;
        List<Point> c = new ArrayList<>();
        for (Point p : curve) { double corr = p.engine() * cf; c.add(new Point(p.rpm(), p.speed(), p.wheel(), p.drag(), p.engine(), corr, corr * 9549 / Math.max(1, p.rpm()))); }
        curve.clear();
        curve.addAll(c);
        maxPower = curve.stream().max(Comparator.comparingDouble(Point::corrected)).orElse(null);
        maxTorque = curve.stream().max(Comparator.comparingDouble(Point::torque)).orElse(null);
        if (!results.isEmpty() && results.containsKey(Test.POWER) && !"aborted".equals(results.get(Test.POWER))) results.put(Test.POWER, powerOk() ? "OK" : "NOT OK");
    }

    public double deviation() { return maxPower == null ? 0 : (maxPower.corrected() / ratedKw - 1) * 100; }

    public boolean powerOk() { return maxPower != null && deviation() >= -10 && deviation() <= 10; }

    public String diagnosis() {
        if (maxPower == null) return "";
        if (powerOk()) return "Engine power within ±10 % of the manufacturer's value";
        return "Engine power " + f1(deviation()) + " % below nominal — check " + (fault.isBlank() ? "air intake, fuel supply, ignition / injection" : fault);
    }

    private void finish() {
        test.set(null);
        stage.set(Stage.READY);
        throttle = 0;
        gear = 0;
        v = 0;
        engineOn = false;
        phase.set(Phase.RESULT);
        runs++;
        prefs.putInt("runs", runs);
        prompt.set(passed() ? "Measurement complete — release the straps, raise the lifting beam and drive off. Send the protocol"
                : "Measurement complete — values out of tolerance. Send the protocol");
        log("Finished · " + (passed() ? "OK" : "NOT OK"));
        bump();
    }

    public boolean passed() {
        for (Test t : selected) { String r = results.get(t); if (r == null || !r.equals("OK")) return false; }
        return true;
    }

    // ------------------------------------------------------------------ protocol

    public void toResult() {
        if (phase.get() == Phase.RUN && stage.get() == Stage.DONE && queue.isEmpty() || phase.get() == Phase.PREP && !results.isEmpty()) finish();
    }

    public void post(Runnable after) {
        if (phase.get() != Phase.RESULT) return;
        OilJob j = job.get();
        boolean ok = passed();
        if (j == null) {
            toast("Power test finished (" + (ok ? "OK" : "NOT OK") + ") — no work order, nothing sent to the DMS");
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
                Platform.runLater(() -> toast("Power test of order " + j.orderNo() + " sent to the DMS (" + (ok ? "OK" : "NOT OK") + ")"));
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

    public String payload(boolean ok) {
        String spec = make + " " + variant + " · " + fuel + (turbo ? " turbo" : "") + " · " + drive + " · " + f0(ratedKw) + " kW at " + f0(ratedRpm) + " rpm · VIN " + vin;
        LocalDateTime fin = LocalDateTime.now();
        StringBuilder x = new StringBuilder();
        x.append("<MEASUREMENTS TECHNICIAN=\"").append(esc(technician.get().name())).append("\" STATION=\"").append(sync.dLoc())
                .append("\" MODEL=\"").append(esc(model)).append("\" WORKSHOP=\"WorkshopNet Service Center\" SPEC=\"").append(esc(spec))
                .append("\" STARTED=\"").append((started == null ? fin : started).format(TS)).append("\" FINISHED=\"").append(fin.format(TS)).append("\">");
        String g = "Vehicle / set-up";
        Measurements.add(x, g, "Nominal engine power", f0(ratedKw), f0(ratedKw), f0(ratedKw), f0(ratedKw), "kW", true);
        Measurements.add(x, g, "Rated speed", f0(ratedRpm), f0(ratedRpm), f0(ratedRpm), f0(ratedRpm), "rpm", true);
        Measurements.add(x, g, "Drive / dyno", drive, drive, fourWdDyno ? "4WD dyno" : "2WD dyno", fourWdDyno ? "4WD dyno" : "2WD dyno", "type", true);
        Measurements.add(x, g, "RPM source", rpmSource.label, rpmSource.label, rpmSource.label, rpmSource.label, "source", true);
        Measurements.add(x, g, "Vehicle secured (straps, fan, extraction)", "checked", prepared() ? "checked" : "not checked", "checked", "checked", "check", prepared());
        Measurements.add(x, g, "Engine oil temperature", f0(oilStartC), f0(oilC), "80", "120", "°C", oilC >= 80 || !selected.contains(Test.POWER));
        g = "Ambient / correction";
        Measurements.add(x, g, "Ambient temperature", f1(ambientC), f1(ambientC), "-10.0", "45.0", "°C", true);
        Measurements.add(x, g, "Air pressure", f0(pressureHpa), f0(pressureHpa), "800", "1100", "hPa", true);
        Measurements.add(x, g, "Relative humidity", f0(humidity), f0(humidity), "0", "100", "%", true);
        Measurements.add(x, g, "Correction standard", standard.label, standard.label, standard.label, standard.label, "standard", true);
        Measurements.add(x, g, "Correction factor", "1.000", String.format(Locale.US, "%.3f", cf), "0.900", "1.100", "factor", cf >= 0.9 && cf <= 1.1);
        g = "Engine power";
        if (selected.contains(Test.POWER) && maxPower != null) {
            Measurements.add(x, g, "Measurement method", method.label + " · " + measGear + ". gear", method.label + " · " + measGear + ". gear", method.label, method.label, "method", true);
            Measurements.add(x, g, "Engine power (corrected)", f1(ratedKw), f1(maxPower.corrected()), f1(ratedKw * 0.9), f1(ratedKw * 1.1), "kW", powerOk());
            Measurements.add(x, g, "Deviation from nominal", "0.0", f1(deviation()), "-10.0", "10.0", "%", powerOk());
            Measurements.add(x, g, "Max. power at", f0(ratedRpm), f0(maxPower.rpm()), f0(ratedRpm * 0.85), f0(ratedRpm * 1.1), "rpm", true);
            Measurements.add(x, g, "Wheel power at max. power", f1(maxPower.wheel()), f1(maxPower.wheel()), "0.0", f1(ratedKw), "kW", true);
            Measurements.add(x, g, "Drag power at max. power", f1(maxPower.drag()), f1(maxPower.drag()), "0.0", f1(ratedKw * 0.35), "kW", true);
            Measurements.add(x, g, "Engine power (measured, uncorrected)", f1(maxPower.engine()), f1(maxPower.engine()), "0.0", f1(ratedKw * 1.2), "kW", true);
            Measurements.add(x, g, "Max. torque (corrected)", f0(nominalNm), f0(maxTorque.torque()), f0(nominalNm * 0.9), f0(nominalNm * 1.1), "Nm",
                    maxTorque.torque() >= nominalNm * 0.9);
            Measurements.add(x, g, "Max. torque at", f0(maxTorque.rpm()), f0(maxTorque.rpm()), f0(startRpm()), f0(ratedRpm), "rpm", true);
            Measurements.add(x, g, "Max. roller speed", f0(maxSpeed), f0(maxSpeed), "0", fourWdDyno ? "260" : "300", "km/h", true);
            Measurements.add(x, g, "Diagnosis", powerOk() ? "OK" : "power low", diagnosis(), "within ±10 %", "within ±10 %", "verdict", powerOk());
        } else if (selected.contains(Test.POWER)) {
            String r = results.getOrDefault(Test.POWER, "not performed");
            Measurements.add(x, g, "Engine power measurement", "planned", r, "performed", "performed", "step", false);
        } else Measurements.add(x, g, "Engine power measurement", "deselected", "deselected", "deselected", "deselected", "step", true);
        g = "Flexibility";
        if (selected.contains(Test.FLEX) && flexTime > 0)
            Measurements.add(x, g, "60–100 km/h in " + flexGear + ". gear", f1(flexTime), f1(flexTime), "0.0", "30.0", "s", flexTime <= 30);
        else if (selected.contains(Test.FLEX)) Measurements.add(x, g, "60–100 km/h", "planned", results.getOrDefault(Test.FLEX, "not performed"), "performed", "performed", "step", false);
        else Measurements.add(x, g, "60–100 km/h", "deselected", "deselected", "deselected", "deselected", "step", true);
        g = "Speedometer (ECE R39)";
        if (selected.contains(Test.SPEEDO) && !speedo.isEmpty()) {
            for (SpeedoPoint p : speedo)
                Measurements.add(x, g, "Indicated at " + f0(p.actual()) + " km/h", f0(p.actual()), f0(p.indicated()), f0(p.actual()), f0(p.actual() * 1.1 + 4), "km/h", p.ok());
        } else if (selected.contains(Test.SPEEDO)) Measurements.add(x, g, "Speedometer check", "planned", results.getOrDefault(Test.SPEEDO, "not performed"), "performed", "performed", "step", false);
        else Measurements.add(x, g, "Speedometer check", "deselected", "deselected", "deselected", "deselected", "step", true);
        for (String r : loadRecords) Measurements.add(x, "Load simulation", "Operating point", "recorded", r, "recorded", "recorded", "point", true);
        Measurements.add(x, "Vehicle / set-up", "Result", ok ? "OK" : "NOT OK", ok ? "OK" : "NOT OK", "OK", "OK", "verdict", ok);
        x.append("</MEASUREMENTS>");
        return x.toString();
    }

    // ------------------------------------------------------------------ helpers

    private boolean busyRun() { return phase.get() == Phase.RUN; }

    private void reset() {
        phase.set(Phase.IDLE);
        decision.set(Decision.NONE);
        stage.set(Stage.READY);
        test.set(null);
        selected.clear();
        selected.addAll(EnumSet.of(Test.POWER, Test.SPEEDO));
        method = Method.CONTINUOUS;
        curve.clear(); drag.clear(); wheelRaw.clear(); speedo.clear(); loadRecords.clear(); results.clear(); queue.clear();
        maxPower = maxTorque = null;
        flexTime = -1;
        v = throttle = rpm = force = wheelKw = dragKw = 0;
        gear = 0;
        engineOn = false;
        loadMode = LoadMode.NONE;
        warmedUp = false;
        started = null;
        log.clear();
    }

    private boolean claim() {
        OilJob j = job.get();
        if (j.state() == OilJob.State.MINE) return true;
        OilSync.Claim c = sync.claim(j);
        if (c.state() == OilSync.ClaimState.REJECTED) {
            toast("Order " + j.orderNo() + " is already on " + (c.takenBy() == null ? "another dyno" : c.takenBy()));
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

    void bump() { rev.set(rev.get() + 1); }

    void log(String s) { log.add(0, LocalDateTime.now().format(HM) + "  " + s); }

    public String condition() { return "cond=" + f2(cond) + (fault.isBlank() ? "" : " " + fault) + " slip=" + slipping + " speedo=" + f2(speedoBias) + " oil=" + f0(oilStartC); }

    public static String f2(double v) { return String.format(Locale.US, "%.2f", v); }

    public static String f1(double v) { return String.format(Locale.US, "%.1f", v); }

    public static String f0(double v) { return String.format(Locale.US, "%.0f", v); }

    static String esc(String s) { return s == null ? "" : s.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;"); }

    public void shutdown() {
        if (timer != null) timer.stop();
        sync.stop();
        bg.shutdownNow();
        sync.logout();
    }
}
