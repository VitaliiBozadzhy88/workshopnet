package com.workshopnet.noise;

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
 * Stationary (near-field) vehicle noise test — Workshop-Net DId AWNTXNL000.
 * <p>
 * Method after ISO 5130 / UN R51 Annex 3 (stationary test) as used for the periodic technical inspection:
 * <ul>
 *   <li>Precision sound level meter (IEC 61672-1 class 1), A-weighting, time weighting F, max hold.</li>
 *   <li>Field calibration with an acoustic calibrator (94.0 dB, 1 kHz) at the start and the end of each series;
 *       the series is valid only if both checks differ by ≤ 0.5 dB.</li>
 *   <li>Background noise measured for 10 s; it must be at least 10 dB below the level to be measured
 *       (registration value U.1); correction 0.5 … 0.0 dB for a difference of 10 … 15 dB.</li>
 *   <li>Microphone 0.5 m from the exhaust outlet, 45° to the flow axis, at outlet height (≥ 0.2 m).</li>
 *   <li>Target engine speed: ¾ S if S ≤ 5000 rpm, 3750 rpm if 5000 &lt; S &lt; 7500 rpm, ½ S if S ≥ 7500 rpm
 *       (S = rated engine speed); hold within ±5 % for at least 1 s, then release the throttle rapidly;
 *       the maximum LAF during hold and deceleration is the reading.</li>
 *   <li>Three valid readings per outlet within 2 dB; result = highest reading, background-corrected.</li>
 *   <li>Verdict: result ≤ U.1 + 5 dB(A) (tolerance for wear / measurement).</li>
 *   <li>Optional horn check (UN R28): 93 … 112 dB(A) at 7 m in front of the vehicle.</li>
 * </ul>
 * Physics: exhaust level rises with ~38·log10(rpm), plus seeded exhaust condition (leak, defective silencer,
 * aftermarket system), energetic sum with background, exponential F time weighting (τ = 125 ms) and a
 * synthetic 1/3-octave A-weighted spectrum for diagnosis.
 */
public class NoiseCore {

    public static final String FAMILY = "AWNTXNL";
    public static final String DID = "AWNTXNL000";
    public static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    public static final DateTimeFormatter HM = DateTimeFormatter.ofPattern("HH:mm:ss");
    public static final double CAL_LEVEL = 94.0;
    public static final double[] BANDS = {25, 31.5, 40, 50, 63, 80, 100, 125, 160, 200, 250, 315, 400, 500, 630, 800, 1000, 1250, 1600, 2000,
            2500, 3150, 4000, 5000, 6300, 8000, 10000};
    /** A-weighting [dB] at the 1/3-octave centre frequencies (IEC 61672-1). */
    public static final double[] AW = {-44.7, -39.4, -34.6, -30.2, -26.2, -22.5, -19.1, -16.1, -13.4, -10.9, -8.6, -6.6, -4.8, -3.2, -1.9, -0.8, 0,
            0.6, 1.0, 1.2, 1.3, 1.2, 1.0, 0.5, -0.1, -1.1, -2.5};

    public enum Phase { IDLE, SETUP, PREP, RUN, DECISION, RESULT }

    public enum Stage { READY, CAL, BGN, SETTLE, APPROACH, HOLD, RELEASE, PAUSE, HORN, CAL_END, DONE }

    public enum Decision { NONE, CAL_DRIFT, BACKGROUND, RPM_OUT, SPREAD, MIC_MOVE, HORN_POS }

    public enum RpmSource { OBD("OBD (VCI)"), CLAMP("Trigger clamp"), OPTICAL("Optical sensor"), VIBRATION("Vibration / acoustic sensor");
        public final String label;
        RpmSource(String l) { label = l; } }

    public enum Outlet { REAR("Rear, horizontal"), SIDE("Side exit"), UP("Upwards (vertical stack)");
        public final String label;
        Outlet(String l) { label = l; } }

    public record Technician(String name, String role) {}

    /** One reading of the stationary test. */
    public record Run(int outlet, int no, double rpmMin, double rpmMax, double holdS, double lmax, boolean valid, String note) {}

    // ------------------------------------------------------------------ state

    public final String model;
    public final OilSync sync;
    public final ObservableList<OilJob> jobs = FXCollections.observableArrayList();
    public final ObservableList<String> log = FXCollections.observableArrayList();
    public final List<Technician> technicians = List.of(new Technician("Max Mustermann", "Master technician"),
            new Technician("Tobias Reiter", "Service technician"), new Technician("Lena Vogt", "Inspector"));
    public final BooleanProperty online = new SimpleBooleanProperty(false);
    public final StringProperty status = new SimpleStringProperty("Connecting…");
    public final ObjectProperty<OilJob> job = new SimpleObjectProperty<>();
    public final ObjectProperty<Technician> technician = new SimpleObjectProperty<>();
    public final BooleanProperty withoutOrder = new SimpleBooleanProperty(false);
    public final ObjectProperty<Phase> phase = new SimpleObjectProperty<>(Phase.IDLE);
    public final ObjectProperty<Decision> decision = new SimpleObjectProperty<>(Decision.NONE);
    public final ObjectProperty<Stage> stage = new SimpleObjectProperty<>(Stage.READY);
    public final StringProperty prompt = new SimpleStringProperty("Select a work order");
    public final BooleanProperty assist = new SimpleBooleanProperty(true);
    public final DoubleProperty speed = new SimpleDoubleProperty(1.0);
    public final IntegerProperty tick = new SimpleIntegerProperty();
    public final IntegerProperty rev = new SimpleIntegerProperty();

    // vehicle
    /** Body type, wheelbase and paint from the vehicle master data (3D view). */
    public String vBody = "", vWheelbase = "", vColor = "";
    public String make = "", variant = "", vin = "", plate = "", year = "", fuel = "Petrol", engineCode = "";
    public double ratedKw = 80, ratedRpm = 6000, idleRpm = 800, refLevel = 80, refRpm = 3750;
    public int cylinders = 4, outlets = 1;
    public Outlet outletType = Outlet.REAR;
    public double outletHeight = 0.32;
    public boolean diesel, turbo, refFromPapers = true;
    public RpmSource rpmSource = RpmSource.OBD;

    // programme / options
    public boolean hornTest = true;
    public int runsPerOutlet = 3;
    public String slm = "Class 1 · IEC 61672-1 · ½\" free-field microphone";

    // checklist
    public boolean warm, neutral, micPlaced, windscreen, clearZone, auxOff;

    // instrument / ambient
    public double calStart = Double.NaN, calEnd = Double.NaN, sensDev, bgLevel = Double.NaN, ambientC = 20, humidity = 50;
    public boolean calAdjusted, bgAccepted, bgIndicative;

    // live
    public double rpm, throttle, laf = 35, lmaxRun, stageT, holdT, inBandT, bgNow = 50;
    public boolean engineOn, horn;
    public int outlet = 1, runNo = 1;
    public final List<double[]> history = new ArrayList<>(); // {t, laf, rpm}
    public double simT;

    // results
    public final List<Run> runs = new ArrayList<>();
    public double hornLmax = Double.NaN;
    public int series;

    // seeded condition
    private String fault = "";
    private double offset, bgBase = 52, bgCompressor, hornLevel = 100, flutter;
    private boolean compressor, rattle;
    private double runBias;
    private final Preferences prefs;
    private final ScheduledExecutorService bg = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "noise-netman");
        t.setDaemon(true);
        return t;
    });
    private Consumer<String> notifier = s -> { };
    private AnimationTimer timer;
    private LocalDateTime started;
    private Random rnd = new Random();
    private double ms = 1e3, bgMax, calSum, calN, prevThrottle, overrun, rpmMinHold, rpmMaxHold;

    public NoiseCore(String model, String host, int port, String dLoc, String prefsNode) {
        this.model = model;
        this.sync = new OilSync(host, port, dLoc, FAMILY, DID);
        this.prefs = Preferences.userRoot().node(prefsNode + "/" + dLoc);
        speed.set(prefs.getDouble("speed", 1.0));
        String tech = prefs.get("technician", technicians.get(1).name());
        technician.set(technicians.stream().filter(x -> x.name().equals(tech)).findFirst().orElse(technicians.get(1)));
        technician.addListener((o, a, b) -> { if (b != null) prefs.put("technician", b.name()); });
        speed.addListener((o, a, b) -> prefs.putDouble("speed", b.doubleValue()));
        series = prefs.getInt("series", 642);
        hornTest = prefs.getBoolean("horn", true);
    }

    public void setNotifier(Consumer<String> n) { notifier = n; }

    void toast(String s) { notifier.accept(s); }

    // ------------------------------------------------------------------ NETMAN

    public void start() {
        bg.scheduleWithFixedDelay(this::refresh, 0, 10, TimeUnit.SECONDS);
        bg.scheduleWithFixedDelay(() -> sync.heartbeat(model + (job.get() != null && phase.get() == Phase.RUN ? " · noise test " + job.get().orderNo() : " · ready")),
                1, 25, TimeUnit.SECONDS);
        sync.watchEvents(() -> bg.execute(this::refresh));
        timer = new AnimationTimer() {
            long last;

            @Override
            public void handle(long now) {
                if (last == 0) { last = now; return; }
                double dt = Math.min(0.1, (now - last) / 1e9);
                last = now;
                double sdt = dt * speed.get();
                int n = (int) Math.ceil(sdt / 0.02);
                for (int i = 0; i < n; i++) step(sdt / n);
                tick.set(tick.get() + 1);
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
        if (j.state() == OilJob.State.DONE) { toast("Noise test of order " + j.orderNo() + " is already done."); return false; }
        reset();
        withoutOrder.set(false);
        job.set(j);
        bg.execute(() -> {
            Dossier d = null;
            try { d = sync.dossier(j.orderNo()); } catch (Exception ignored) { }
            Dossier fd = d;
            Platform.runLater(() -> {
                vehicle(fd, j, seeded("NL44:" + j.orderNo() + "/" + j.position()));
                phase.set(Phase.SETUP);
                prompt.set("Enter U.1 (stationary noise) and U.2 (engine speed) from the registration certificate, check outlets and rated speed");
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

    public boolean busy() { return phase.get() == Phase.RUN || phase.get() == Phase.DECISION || stage.get() == Stage.CAL || stage.get() == Stage.BGN; }

    private void vehicle(Dossier d, OilJob j, Random r) {
        rnd = new Random(r.nextLong());
        String m = j == null ? "VW Golf 8 1.5 TSI" : Objects.toString(j.model(), "");
        make = d != null && d.v("make") != null ? d.v("make") : m.contains(" ") ? m.substring(0, m.indexOf(' ')) : m;
        vBody = d != null && d.v("body") != null ? d.v("body") : "";
        vWheelbase = d != null && d.v("wheelbase") != null ? d.v("wheelbase") : "";
        vColor = d != null && d.v("color") != null ? d.v("color") : "";
        variant = d != null && d.v("variant") != null ? d.v("variant") : m.contains(" ") ? m.substring(m.indexOf(' ') + 1) : m;
        vin = j != null && j.vin() != null && !j.vin().isBlank() ? j.vin() : "WVWZZZCDZMW512047";
        plate = j == null ? "" : Objects.toString(j.plate(), "");
        engineCode = d == null || d.v("engine_code") == null ? "" : d.v("engine_code");
        String fr = d == null ? null : d.v("first_registration");
        year = fr != null && fr.length() >= 4 ? fr.substring(0, 4) : "2020";
        String f = d == null || d.v("fuel") == null ? "" : d.v("fuel").toLowerCase();
        String all = (make + " " + variant).toLowerCase();
        diesel = f.contains("diesel") || all.matches(".*(tdi|cdi|dci|hdi|crdi|tdci|\\bd\\b|diesel|\\d{3}d\\b).*");
        turbo = diesel || all.matches(".*(tsi|tfsi|turbo|ecoboost|\\bt\\b|\\d\\.\\dt).*");
        fuel = diesel ? "Diesel" : "Petrol";
        String kw = d == null ? null : d.v("power_kw");
        try { ratedKw = kw != null ? Double.parseDouble(kw.replaceAll("[^0-9.]", "")) : 85; } catch (NumberFormatException e) { ratedKw = 85; }
        cylinders = all.matches(".*(745|750|v8|n62|amg 63).*") || engineCode.startsWith("N62") ? 8 : all.matches(".*(v6|3\\.0|330|530).*") ? 6 : 4;
        ratedRpm = diesel ? 4000 : turbo ? 5500 : cylinders == 8 ? 6100 : 6000;
        idleRpm = diesel ? 820 : cylinders == 8 ? 650 : 750;
        outlets = ratedKw >= 140 || cylinders >= 8 ? 2 : 1;
        outletType = Outlet.REAR;
        outletHeight = 0.28 + r.nextInt(12) / 100.0;
        refRpm = targetRpm(ratedRpm);
        double base = diesel ? 77 : turbo ? 79 : cylinders == 8 ? 84 : 80;
        refLevel = base + r.nextInt(3) - 1;
        refFromPapers = true;
        rpmSource = Integer.parseInt(year) >= 2005 ? RpmSource.OBD : diesel ? RpmSource.VIBRATION : RpmSource.CLAMP;
        // seeded condition
        double x = r.nextDouble();
        double y = r.nextDouble();
        if (x < 0.15) { fault = "LEAK"; offset = 7 + y * 3; }
        else if (x < 0.27) { fault = "SILENCER"; offset = 5 + y * 3; }
        else if (x < 0.36) { fault = "SPORT"; offset = 3 + y * 3; }
        else { fault = ""; offset = -4 + y * 5; }
        bgBase = 47 + r.nextDouble() * 9;
        compressor = r.nextDouble() < 0.18;
        rattle = r.nextDouble() < 0.2;
        bgCompressor = compressor ? 70 + r.nextDouble() * 4 : 0;
        sensDev = r.nextDouble() < 0.2 ? (r.nextBoolean() ? 1 : -1) * (0.6 + r.nextDouble() * 0.3) : (r.nextDouble() - 0.5) * 0.3;
        hornLevel = r.nextDouble() < 0.14 ? 86 + r.nextDouble() * 5 : 96 + r.nextDouble() * 9;
        ambientC = 17 + r.nextInt(8);
        humidity = 35 + r.nextInt(35);
        warm = neutral = micPlaced = windscreen = clearZone = auxOff = false;
        rpm = 0;
        engineOn = false;
    }

    /** Target engine speed for M/N vehicles (UN R51 Annex 3 / ISO 5130). */
    public static double targetRpm(double s) { return s <= 5000 ? 0.75 * s : s < 7500 ? 3750 : 0.5 * s; }

    public double target() { return refFromPapers && refRpm > 0 ? refRpm : targetRpm(ratedRpm); }

    public double limit() { return refLevel + 5; }

    // ------------------------------------------------------------------ setup

    public void setReference(double level, double atRpm) { if (phase.get() == Phase.SETUP || phase.get() == Phase.PREP && !started()) { refLevel = level; refRpm = atRpm; bump(); } }

    public void setRated(double s) { if (phase.get() == Phase.SETUP) { ratedRpm = s; if (!refFromPapers) refRpm = targetRpm(s); bump(); } }

    public void setRefFromPapers(boolean on) { if (phase.get() == Phase.SETUP) { refFromPapers = on; if (!on) refRpm = targetRpm(ratedRpm); bump(); } }

    public void setOutlets(int n) { if (phase.get() == Phase.SETUP) { outlets = Math.max(1, Math.min(2, n)); bump(); } }

    public void setOutletType(Outlet o) { if (phase.get() == Phase.SETUP) { outletType = o; bump(); } }

    public void setOutletHeight(double h) { if (phase.get() == Phase.SETUP) { outletHeight = h; bump(); } }

    public void setRpmSource(RpmSource s) { rpmSource = s; bump(); }

    public void setHornTest(boolean on) { if (phase.get() == Phase.SETUP || phase.get() == Phase.PREP) { hornTest = on; prefs.putBoolean("horn", on); bump(); } }

    public void setAssist(boolean on) { assist.set(on); bump(); }

    private boolean started() { return !runs.isEmpty(); }

    /** SETUP → PREP. */
    public void prepare() {
        if (phase.get() != Phase.SETUP) return;
        if (refLevel < 50 || refLevel > 120) { toast("Enter a valid U.1 value (50 … 120 dB(A))"); return; }
        if (job.get() != null && !claim()) return;
        if (started == null) started = LocalDateTime.now();
        phase.set(Phase.PREP);
        prompt.set("Calibrate the sound level meter (94 dB / 1 kHz), position the microphone, measure the background noise");
        log("Preparation · " + make + " " + variant + " · U.1 " + f0(refLevel) + " dB(A) at " + f0(refRpm) + " rpm · " + outlets + " outlet(s)");
        bump();
    }

    public void check(String item, boolean on) {
        switch (item) {
            case "warm" -> warm = on;
            case "neutral" -> neutral = on;
            case "mic" -> micPlaced = on;
            case "windscreen" -> windscreen = on;
            case "zone" -> clearZone = on;
            case "aux" -> auxOff = on;
            default -> { }
        }
        bump();
    }

    public boolean checklistOk() { return warm && neutral && micPlaced && windscreen && clearZone && auxOff; }

    public boolean prepared() { return checklistOk() && !Double.isNaN(calStart) && Math.abs(calStart - CAL_LEVEL) <= 0.5 && (!Double.isNaN(bgLevel) && bgAccepted); }

    /** Field calibration with the acoustic calibrator. */
    public void calibrate() {
        if (phase.get() != Phase.PREP || stage.get() != Stage.READY) return;
        calSum = 0; calN = 0;
        stageT = 0;
        stage.set(Stage.CAL);
        prompt.set("Calibrator on the microphone — 94.0 dB at 1 kHz … reading");
        log("Calibration check started");
        bump();
    }

    public void adjustSensitivity() {
        if (decision.get() != Decision.CAL_DRIFT) return;
        log(String.format(Locale.US, "Sensitivity adjusted by %+.1f dB", -(calStart - CAL_LEVEL)));
        sensDev = 0;
        calAdjusted = true;
        decision.set(Decision.NONE);
        phase.set(Phase.PREP);
        stage.set(Stage.READY);
        calibrate();
    }

    public void startEngine() {
        if (engineOn) return;
        engineOn = true;
        rpm = idleRpm;
        log("Engine started · idle " + f0(idleRpm) + " rpm");
        bump();
    }

    /** Background noise, 10 s, same microphone position. */
    public void measureBackground() {
        if (phase.get() != Phase.PREP || stage.get() != Stage.READY) return;
        if (Double.isNaN(calStart) || Math.abs(calStart - CAL_LEVEL) > 0.5) { toast("Calibrate the sound level meter first"); return; }
        bgMax = 0;
        stageT = 0;
        boolean wasOn = engineOn;
        engineOn = false;
        if (wasOn) log("Engine off for the background measurement");
        stage.set(Stage.BGN);
        prompt.set("Background noise — 10 s, engine off, same microphone position");
        bump();
    }

    public void repeatBackground() {
        if (decision.get() != Decision.BACKGROUND) return;
        compressor = false;
        log("Background source switched off (compressor) — repeating");
        decision.set(Decision.NONE);
        phase.set(Phase.PREP);
        stage.set(Stage.READY);
        measureBackground();
    }

    public void acceptBackground() {
        if (decision.get() != Decision.BACKGROUND) return;
        bgAccepted = true;
        bgIndicative = true;
        log("Background accepted although less than 10 dB below U.1 — result is indicative only");
        decision.set(Decision.NONE);
        phase.set(Phase.PREP);
        stage.set(Stage.READY);
        prompt.set("Background accepted (indicative). Complete the checklist and start the measurement");
        bump();
    }

    public double bgDiff() { return refLevel - bgLevel; }

    /** Background correction per the 10 … 15 dB table. */
    public static double correction(double diff) {
        if (Double.isNaN(diff) || diff >= 15) return 0;
        if (diff < 10) return 0.5;
        return Math.round((15 - diff) * 0.1 * 10) / 10.0;
    }

    /** PREP → RUN. */
    public void startMeasurement() {
        if (phase.get() != Phase.PREP || stage.get() != Stage.READY) return;
        if (!prepared()) { toast("Complete the checklist, the calibration and the background measurement first"); return; }
        startEngine();
        outlet = 1;
        runNo = 1;
        runs.clear();
        phase.set(Phase.RUN);
        settle();
    }

    private void settle() {
        stage(Stage.SETTLE, "Engine at idle — outlet " + outlet + " of " + outlets + ", reading " + runNo + ": raise the engine speed to " + f0(target()) + " rpm (±5 %)");
        lmaxRun = 0;
        holdT = 0;
        inBandT = 0;
        runBias = rnd.nextGaussian() * 0.3 + (rattle && outlet == 1 && runNo == 2 ? 2.7 : 0);
    }

    public void setThrottle(double t) { throttle = Math.max(0, Math.min(1, t)); }

    /** Technician releases the throttle (Space). */
    public void release() {
        if (stage.get() == Stage.HOLD || stage.get() == Stage.APPROACH) {
            if (stage.get() == Stage.HOLD && holdT >= 1.0) { throttle = 0; stage(Stage.RELEASE, "Throttle released — deceleration to idle, maximum level is held"); }
            else { throttle = 0; invalid("released before the engine speed was held for 1 s"); }
        }
    }

    public void sound(boolean on) { horn = on && stage.get() == Stage.HORN; }

    public void confirm() {
        Decision d = decision.get();
        switch (d) {
            case RPM_OUT -> { decision.set(Decision.NONE); phase.set(Phase.RUN); settle(); }
            case SPREAD -> { decision.set(Decision.NONE); phase.set(Phase.RUN); runNo++; settle(); }
            case MIC_MOVE -> { decision.set(Decision.NONE); phase.set(Phase.RUN); log("Microphone at outlet " + outlet); settle(); }
            case HORN_POS -> { decision.set(Decision.NONE); phase.set(Phase.RUN); stage(Stage.HORN, "Sound the horn for 2 s (H) — measurement at 7 m"); lmaxRun = 0; }
            case CAL_DRIFT -> adjustSensitivity();
            case BACKGROUND -> repeatBackground();
            default -> { }
        }
        bump();
    }

    public void skipHorn() {
        if (decision.get() == Decision.HORN_POS || stage.get() == Stage.HORN) {
            hornTest = false;
            decision.set(Decision.NONE);
            phase.set(Phase.RUN);
            log("Horn check skipped");
            endCalibration();
        }
    }

    public void abort() {
        if (phase.get() != Phase.RUN && phase.get() != Phase.DECISION) return;
        throttle = 0;
        horn = false;
        decision.set(Decision.NONE);
        log("Measurement aborted by the technician");
        phase.set(Phase.PREP);
        stage.set(Stage.READY);
        prompt.set("Measurement stopped — start again when ready");
        bump();
    }

    // ------------------------------------------------------------------ simulation

    private void stage(Stage s, String msg) {
        stage.set(s);
        stageT = 0;
        prompt.set(msg);
        bump();
    }

    private double vehicleLevel() {
        if (!engineOn) return 0;
        double l = refLevel + offset + 38 * Math.log10(Math.max(300, rpm) / refRpm) + 2.0 * (throttle - 0.3) + overrun + flutter + (stage.get() == Stage.HOLD || stage.get() == Stage.RELEASE ? runBias : 0);
        if (stage.get() == Stage.HORN || decision.get() == Decision.HORN_POS) l -= 23; // microphone 7 m in front
        return l;
    }

    private double background() {
        double c = compressor ? bgCompressor : 0;
        return 10 * Math.log10(Math.pow(10, bgNow / 10) + (c > 0 ? Math.pow(10, c / 10) : 0));
    }

    /** Sound level currently arriving at the microphone (without calibration error). */
    public double trueLevel() {
        if (stage.get() == Stage.CAL || stage.get() == Stage.CAL_END) return CAL_LEVEL;
        double e = Math.pow(10, background() / 10);
        double lv = vehicleLevel();
        if (lv > 0) e += Math.pow(10, lv / 10);
        if (horn) e += Math.pow(10, hornLevel / 10);
        return 10 * Math.log10(e);
    }

    private void step(double dt) {
        simT += dt;
        // background random walk and exhaust flutter
        bgNow += (bgBase - bgNow) * dt * 0.8 + (rnd.nextDouble() - 0.5) * 2.2 * Math.sqrt(dt * 10);
        flutter += (-flutter * 4 + (rnd.nextDouble() - 0.5) * 6) * dt;
        // engine
        if (engineOn) {
            Stage s = stage.get();
            if (assist.get() && phase.get() == Phase.RUN) driver(dt);
            double lim = diesel ? ratedRpm * 1.12 : ratedRpm * 1.08;
            double cmd = idleRpm + throttle * (lim - idleRpm);
            double tau = cmd > rpm ? 0.45 : 0.7;
            rpm += (cmd - rpm) * Math.min(1, dt / tau);
            if (prevThrottle - throttle > 0.3 && rpm > idleRpm * 2) overrun = 1.2;
            overrun = Math.max(0, overrun - dt * 3);
            prevThrottle = throttle;
            if (s == Stage.HORN && horn) hornT += dt;
        } else rpm = Math.max(0, rpm - dt * 2000);
        // F time weighting (τ = 125 ms) on the squared pressure
        double lin = Math.pow(10, (trueLevel() + sensDev) / 10);
        ms += (lin - ms) * (1 - Math.exp(-dt / 0.125));
        laf = 10 * Math.log10(ms);
        history.add(new double[]{simT, laf, rpm});
        while (!history.isEmpty() && simT - history.get(0)[0] > 20) history.remove(0);
        stageT += dt;
        logic(dt);
    }

    private double hornT;

    private void driver(double dt) {
        Stage s = stage.get();
        double lim = diesel ? ratedRpm * 1.12 : ratedRpm * 1.08;
        double base = (target() - idleRpm) / (lim - idleRpm);
        switch (s) {
            case SETTLE -> throttle = 0;
            case APPROACH -> throttle = Math.max(0, Math.min(1, base + 0.0005 * (target() - rpm)));
            case HOLD -> { throttle = Math.max(0, Math.min(1, base + 0.0005 * (target() - rpm))); if (holdT >= 1.5) release(); }
            case HORN -> { if (stageT > 1.0 && stageT < 3.0) horn = true; else horn = false; throttle = 0; }
            default -> throttle = 0;
        }
    }

    private boolean inBand() { return Math.abs(rpm - target()) <= 0.05 * target(); }

    private void logic(double dt) {
        Stage s = stage.get();
        Phase ph = phase.get();
        if (ph == Phase.DECISION) return;
        switch (s) {
            case CAL -> {
                if (stageT > 1.5) { calSum += laf; calN++; }
                if (stageT >= 4) {
                    double reading = Math.round(calSum / calN * 10) / 10.0;
                    log("Calibration: " + f1(reading) + " dB (nominal 94.0 dB)");
                    if (Math.abs(reading - CAL_LEVEL) > 0.5) {
                        calStart = reading;
                        decision.set(Decision.CAL_DRIFT);
                        phase.set(Phase.DECISION);
                        stage.set(Stage.READY);
                        prompt.set("Calibration reading " + f1(reading) + " dB deviates by " + f1(reading - CAL_LEVEL) + " dB (> 0.5 dB) — adjust the sensitivity and repeat");
                    } else {
                        calStart = reading;
                        stage.set(Stage.READY);
                        prompt.set("Calibration OK (" + f1(reading) + " dB). Position the microphone and measure the background noise");
                    }
                    bump();
                }
            }
            case BGN -> {
                if (stageT > 1.5) bgMax = Math.max(bgMax, laf);
                if (stageT >= 11.5) {
                    bgLevel = Math.round(bgMax * 10) / 10.0;
                    log("Background noise " + f1(bgLevel) + " dB(A) (max over 10 s) · " + f1(bgDiff()) + " dB below U.1");
                    if (bgDiff() < 10) {
                        decision.set(Decision.BACKGROUND);
                        phase.set(Phase.DECISION);
                        stage.set(Stage.READY);
                        prompt.set("Background " + f1(bgLevel) + " dB(A) is only " + f1(bgDiff()) + " dB below U.1 (≥ 10 dB required) — switch off noise sources and repeat");
                    } else {
                        stage.set(Stage.READY);
                        bgAccepted = true;
                        bgIndicative = false;
                        prompt.set("Background OK (" + f1(bgDiff()) + " dB below U.1, correction " + f1(correction(bgDiff())) + " dB). Complete the checklist and start");
                    }
                    bump();
                }
            }
            case SETTLE -> { if (stageT >= 1.5) stage(Stage.APPROACH, "Raise the engine speed to " + f0(target()) + " rpm and hold it (±5 %) for at least 1 s"); }
            case APPROACH -> {
                inBandT = inBand() ? inBandT + dt : 0;
                if (inBandT >= 0.4) {
                    holdT = 0;
                    lmaxRun = laf;
                    rpmMinHold = rpmMaxHold = rpm;
                    stage(Stage.HOLD, "HOLD " + f0(target()) + " rpm — then release the throttle rapidly (Space)");
                }
                if (stageT > 25) invalid("target engine speed not reached");
            }
            case HOLD -> {
                holdT += dt;
                lmaxRun = Math.max(lmaxRun, laf);
                rpmMinHold = Math.min(rpmMinHold, rpm);
                rpmMaxHold = Math.max(rpmMaxHold, rpm);
                if (holdT > 0.8 && holdT - dt <= 0.8) lastDominant = dominantBand();
                if (!inBand() && holdT > 0.15) invalid("engine speed left the ±5 % band during the hold (" + f0(rpm) + " rpm)");
                else if (holdT > 6 && !assist.get()) invalid("hold longer than 6 s");
            }
            case RELEASE -> {
                lmaxRun = Math.max(lmaxRun, laf);
                if (rpm < idleRpm + 120) record();
            }
            case PAUSE -> { if (stageT >= 1.2) next(); }
            case HORN -> {
                if (horn) lmaxRun = Math.max(lmaxRun, laf);
                if (!horn && hornT > 1.5) {
                    hornLmax = Math.round(lmaxRun * 10) / 10.0;
                    log("Horn " + f1(hornLmax) + " dB(A) at 7 m · " + (hornOk() ? "OK" : "NOT OK") + " (93 … 112 dB(A))");
                    hornT = 0;
                    endCalibration();
                }
                if (stageT > 15 && !assist.get() && hornT == 0) toast("Press and hold H (horn) for 2 s");
            }
            case CAL_END -> {
                if (stageT > 1.5) { calSum += laf; calN++; }
                if (stageT >= 4) {
                    calEnd = Math.round(calSum / calN * 10) / 10.0;
                    log("Final calibration " + f1(calEnd) + " dB · drift " + f1(calEnd - calStart) + " dB " + (calValid() ? "(≤ 0.5 dB, series valid)" : "(> 0.5 dB — series invalid)"));
                    finish();
                }
            }
            default -> { }
        }
    }

    private void invalid(String why) {
        throttle = 0;
        runs.add(new Run(outlet, runNo, rpmMinHold, rpmMaxHold, holdT, lmaxRun, false, why));
        log("Reading " + outlet + "/" + runNo + " invalid — " + why);
        decision.set(Decision.RPM_OUT);
        phase.set(Phase.DECISION);
        stage.set(Stage.PAUSE);
        prompt.set("Reading invalid: " + why + ". Return to idle and repeat the reading");
        bump();
    }

    private void record() {
        double l = Math.round(lmaxRun * 10) / 10.0;
        runs.add(new Run(outlet, runNo, rpmMinHold, rpmMaxHold, holdT, l, true, ""));
        log(String.format(Locale.US, "Outlet %d reading %d: %.1f dB(A) · %.0f–%.0f rpm · hold %.1f s", outlet, runNo, l, rpmMinHold, rpmMaxHold, holdT));
        stage(Stage.PAUSE, "Reading " + runNo + ": " + f1(l) + " dB(A) — engine back to idle");
    }

    private void next() {
        List<Run> v = valid(outlet);
        if (v.size() >= runsPerOutlet) {
            List<Run> last = v.subList(v.size() - runsPerOutlet, v.size());
            double spread = spread(last);
            if (spread > 2.0 && v.size() < 6) {
                decision.set(Decision.SPREAD);
                phase.set(Phase.DECISION);
                prompt.set("Spread of the last " + runsPerOutlet + " readings " + f1(spread) + " dB (> 2 dB) — make an additional reading");
                bump();
                return;
            }
            if (outlet < outlets) {
                outlet++;
                runNo = 1;
                decision.set(Decision.MIC_MOVE);
                phase.set(Phase.DECISION);
                prompt.set("Move the microphone to outlet " + outlet + " (0.5 m, 45°, outlet height) and confirm");
                bump();
                return;
            }
            throttle = 0;
            if (hornTest) {
                decision.set(Decision.HORN_POS);
                phase.set(Phase.DECISION);
                prompt.set("Horn check (UN R28): place the microphone 7 m in front of the vehicle, height 0.5 … 1.5 m, and confirm");
                bump();
                return;
            }
            endCalibration();
            return;
        }
        runNo++;
        settle();
    }

    private void endCalibration() {
        engineOn = false;
        throttle = 0;
        horn = false;
        calSum = 0; calN = 0;
        sensDev += (rnd.nextDouble() - 0.5) * 0.3;
        stage(Stage.CAL_END, "Final calibration check — calibrator on the microphone (94.0 dB / 1 kHz)");
    }

    private void finish() {
        stage.set(Stage.DONE);
        phase.set(Phase.RESULT);
        series++;
        prefs.putInt("series", series);
        prompt.set(passed() ? "Stationary noise within the limit — send the protocol" : "Test NOT OK — " + diagnosis());
        log("Finished · " + (passed() ? "OK" : "NOT OK"));
        bump();
    }

    // ------------------------------------------------------------------ evaluation

    public List<Run> valid(int o) { return runs.stream().filter(r -> r.outlet() == o && r.valid()).toList(); }

    public List<Run> accepted(int o) { List<Run> v = valid(o); return v.size() <= runsPerOutlet ? v : v.subList(v.size() - runsPerOutlet, v.size()); }

    public static double spread(List<Run> l) {
        return l.isEmpty() ? 0 : l.stream().mapToDouble(Run::lmax).max().orElse(0) - l.stream().mapToDouble(Run::lmax).min().orElse(0);
    }

    /** Highest accepted reading of an outlet. */
    public double outletMax(int o) { return accepted(o).stream().mapToDouble(Run::lmax).max().orElse(Double.NaN); }

    public double measured() {
        double m = Double.NaN;
        for (int o = 1; o <= outlets; o++) { double x = outletMax(o); if (!Double.isNaN(x) && (Double.isNaN(m) || x > m)) m = x; }
        return m;
    }

    public double corr() { return Double.isNaN(measured()) ? 0 : correction(measured() - bgLevel); }

    /** Final result in dB(A), background-corrected, rounded to the integer (as entered in U.1). */
    public double result() { return Double.isNaN(measured()) ? Double.NaN : Math.round(measured() - corr()); }

    public boolean noiseOk() { return !Double.isNaN(result()) && result() <= limit(); }

    public boolean hornOk() { return !Double.isNaN(hornLmax) && hornLmax >= 93 && hornLmax <= 112; }

    public boolean calValid() { return !Double.isNaN(calEnd) && Math.abs(calEnd - calStart) <= 0.5; }

    public boolean passed() { return noiseOk() && (!hornTest || hornOk()) && calValid(); }

    public String diagnosis() {
        if (Double.isNaN(result())) return "";
        double d = result() - refLevel;
        String noise;
        if (noiseOk()) noise = d > 3 ? "Within the limit but " + f0(d) + " dB above U.1 — check silencer condition" : "Stationary noise within U.1 + 5 dB(A)";
        else noise = "Stationary noise " + f0(d) + " dB above U.1 (limit +5 dB) — " + switch (fault) {
            case "LEAK" -> "exhaust leak (high-frequency hiss 2–6 kHz): check joints, gaskets and flex pipe";
            case "SILENCER" -> "rear silencer defective / packing blown out (low-frequency boom 63–250 Hz)";
            case "SPORT" -> "non-approved aftermarket exhaust — check approval / ABE";
            default -> "check the exhaust system";
        };
        if (hornTest && !Double.isNaN(hornLmax) && !hornOk()) noise += "; horn " + f1(hornLmax) + " dB(A) below 93 dB(A) — check horn / relay / contacts";
        if (!Double.isNaN(calEnd) && !calValid()) noise += "; final calibration drift > 0.5 dB — series invalid, repeat";
        return noise;
    }

    /** 1/3-octave A-weighted band levels of the current sound (energy-consistent with the LAF). */
    public double[] spectrum() {
        double[] e = new double[BANDS.length];
        double fire = Math.max(10, rpm / 60.0 * cylinders / 2.0);
        double tot = 0;
        for (int i = 0; i < BANDS.length; i++) {
            double f = BANDS[i];
            double lin = 0;
            if (engineOn) {
                double sh = -6 * Math.abs(Math.log(f / fire) / Math.log(2)) * 0.9 - (f > 500 ? 4 * Math.log(f / 500) / Math.log(2) : 0);
                for (int h = 2; h <= 3; h++) sh = Math.max(sh, -4 - 7 * Math.abs(Math.log(f / (fire * h)) / Math.log(2)));
                if (fault.equals("LEAK") && f >= 1600 && f <= 6300) sh += 11;
                if (fault.equals("SILENCER") && f >= 50 && f <= 250) sh += 7;
                if (fault.equals("SPORT") && f >= 80 && f <= 400) sh += 5;
                lin += Math.pow(10, (sh + AW[i]) / 10) * Math.pow(10, vehicleLevel() / 10);
            }
            lin += Math.pow(10, (-14 + AW[i] * 0.5) / 10) * Math.pow(10, background() / 10);
            if (horn) lin += Math.pow(10, ((f >= 315 && f <= 630 ? 0 : f >= 800 && f <= 2500 ? -6 : -22) + AW[i]) / 10) * Math.pow(10, hornLevel / 10);
            if (stage.get() == Stage.CAL || stage.get() == Stage.CAL_END) lin = f == 1000 ? Math.pow(10, CAL_LEVEL / 10) : Math.pow(10, 30.0 / 10);
            e[i] = lin;
            tot += lin;
        }
        double k = Math.pow(10, laf / 10) / Math.max(1e-9, tot);
        double[] out = new double[BANDS.length];
        for (int i = 0; i < BANDS.length; i++) out[i] = 10 * Math.log10(Math.max(1e-3, e[i] * k));
        return out;
    }

    public double dominantBand() {
        double[] s = spectrum();
        int bi = 0;
        for (int i = 1; i < s.length; i++) if (s[i] > s[bi]) bi = i;
        return BANDS[bi];
    }

    // ------------------------------------------------------------------ protocol

    public void post(Runnable after) {
        if (phase.get() != Phase.RESULT) return;
        OilJob j = job.get();
        boolean ok = passed();
        if (j == null) {
            toast("Noise test finished (" + (ok ? "OK" : "NOT OK") + ") — no work order, nothing sent to the DMS");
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
                Platform.runLater(() -> toast("Noise test of order " + j.orderNo() + " sent to the DMS (" + (ok ? "OK" : "NOT OK") + ")"));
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
        if (phase.get() == Phase.RUN || phase.get() == Phase.DECISION) abort();
        OilJob j = job.get();
        if (j != null && j.state() == OilJob.State.MINE && phase.get() != Phase.RESULT) bg.execute(() -> { sync.release(j, OrderStatus.NEW); refresh(); });
        reset();
        withoutOrder.set(false);
        job.set(null);
        prompt.set("Job cancelled — select a work order");
        bump();
    }

    public String payload(boolean ok) {
        String spec = make + " " + variant + " · " + fuel + " · " + cylinders + " cyl. · S " + f0(ratedRpm) + " rpm · U.1 " + f0(refLevel) + " dB(A) at " + f0(refRpm) + " rpm · VIN " + vin;
        LocalDateTime fin = LocalDateTime.now();
        StringBuilder x = new StringBuilder();
        x.append("<MEASUREMENTS TECHNICIAN=\"").append(esc(technician.get().name())).append("\" STATION=\"").append(sync.dLoc())
                .append("\" MODEL=\"").append(esc(model)).append("\" WORKSHOP=\"WorkshopNet Service Center\" SPEC=\"").append(esc(spec))
                .append("\" STARTED=\"").append((started == null ? fin : started).format(TS)).append("\" FINISHED=\"").append(fin.format(TS)).append("\">");
        String g = "Vehicle / set-up";
        Measurements.add(x, g, "Stationary noise U.1 (registration)", f0(refLevel), f0(refLevel), f0(refLevel), f0(limit()), "dB(A)", true);
        Measurements.add(x, g, "Engine speed U.2 (registration)", f0(refRpm), f0(refRpm), f0(refRpm * 0.95), f0(refRpm * 1.05), "rpm", true);
        Measurements.add(x, g, "Rated engine speed S", f0(ratedRpm), f0(ratedRpm), f0(ratedRpm), f0(ratedRpm), "rpm", true);
        Measurements.add(x, g, "Exhaust outlets", String.valueOf(outlets), String.valueOf(outlets), "1", "2", "count", true);
        Measurements.add(x, g, "Microphone position", "0.5 m · 45° · " + f2(outletHeight) + " m", "0.5 m · 45° · " + f2(outletHeight) + " m", "0.5 m · 45°", "0.5 m · 45°", "position", micPlaced);
        Measurements.add(x, g, "RPM source", rpmSource.label, rpmSource.label, rpmSource.label, rpmSource.label, "source", true);
        Measurements.add(x, g, "Preparation checklist", "complete", checklistOk() ? "complete" : "incomplete", "complete", "complete", "check", checklistOk());
        g = "Instrument";
        Measurements.add(x, g, "Sound level meter", slm, slm, "Class 1", "Class 1", "type", true);
        Measurements.add(x, g, "Frequency / time weighting", "A / F", "A / F", "A / F", "A / F", "weighting", true);
        Measurements.add(x, g, "Calibration before series", f1(CAL_LEVEL), f1(calStart), "93.5", "94.5", "dB", Math.abs(calStart - CAL_LEVEL) <= 0.5);
        Measurements.add(x, g, "Calibration after series", f1(calStart), Double.isNaN(calEnd) ? "not done" : f1(calEnd), f1(calStart - 0.5), f1(calStart + 0.5), "dB", calValid());
        Measurements.add(x, g, "Calibration drift", "0.0", Double.isNaN(calEnd) ? "not done" : f1(calEnd - calStart), "-0.5", "0.5", "dB", calValid());
        g = "Ambient";
        Measurements.add(x, g, "Background noise (max, 10 s)", f1(bgLevel), f1(bgLevel), "0.0", f1(refLevel - 10), "dB(A)", !bgIndicative);
        Measurements.add(x, g, "Distance to U.1", f1(bgDiff()), f1(bgDiff()), "10.0", f1(refLevel), "dB", !bgIndicative);
        Measurements.add(x, g, "Background correction", "0.0", f1(corr()), "0.0", "0.5", "dB", true);
        Measurements.add(x, g, "Ambient temperature", f0(ambientC), f0(ambientC), "-5", "40", "°C", true);
        Measurements.add(x, g, "Relative humidity", f0(humidity), f0(humidity), "0", "100", "%", true);
        for (int o = 1; o <= outlets; o++) {
            g = outlets > 1 ? "Exhaust outlet " + o : "Exhaust outlet";
            List<Run> acc = accepted(o);
            int n = 1;
            for (Run r : acc)
                Measurements.add(x, g, "Reading " + n++ + " at " + f0(r.rpmMin()) + "–" + f0(r.rpmMax()) + " rpm", f1(r.lmax()), f1(r.lmax()), f1(outletMax(o) - 2), f1(limit()), "dB(A)", true);
            if (acc.isEmpty()) Measurements.add(x, g, "Readings", "planned", "not performed", "3", "3", "step", false);
            else Measurements.add(x, g, "Spread of readings", f1(spread(acc)), f1(spread(acc)), "0.0", "2.0", "dB", spread(acc) <= 2.0);
            final int oo = o;
            long inv = runs.stream().filter(r -> r.outlet() == oo && !r.valid()).count();
            Measurements.add(x, g, "Invalid readings (repeated)", String.valueOf(inv), String.valueOf(inv), "0", "5", "count", true);
        }
        g = "Result";
        double res = result();
        Measurements.add(x, g, "Stationary noise (corrected)", f0(refLevel), Double.isNaN(res) ? "not measured" : f0(res), "0", f0(limit()), "dB(A)", noiseOk());
        Measurements.add(x, g, "Difference to U.1", "0", Double.isNaN(res) ? "not measured" : String.format(Locale.US, "%+.0f", res - refLevel), "-20", "+5", "dB", noiseOk());
        Measurements.add(x, g, "Dominant 1/3-octave band at hold", f0(lastDominant) + " Hz", f0(lastDominant) + " Hz", "25 Hz", "10 kHz", "Hz", true);
        Measurements.add(x, g, "Diagnosis", noiseOk() ? "OK" : "too loud", diagnosis(), "within U.1 + 5 dB(A)", "within U.1 + 5 dB(A)", "verdict", noiseOk());
        g = "Horn (UN R28)";
        if (hornTest) Measurements.add(x, g, "Horn level at 7 m", "93 … 112", Double.isNaN(hornLmax) ? "not measured" : f1(hornLmax), "93.0", "112.0", "dB(A)", hornOk());
        else Measurements.add(x, g, "Horn check", "deselected", "deselected", "deselected", "deselected", "step", true);
        Measurements.add(x, "Result", "Overall result", ok ? "OK" : "NOT OK", ok ? "OK" : "NOT OK", "OK", "OK", "verdict", ok);
        x.append("</MEASUREMENTS>");
        return x.toString();
    }

    public double lastDominant = 250;

    // ------------------------------------------------------------------ helpers

    private void reset() {
        phase.set(Phase.IDLE);
        decision.set(Decision.NONE);
        stage.set(Stage.READY);
        runs.clear();
        history.clear();
        calStart = calEnd = bgLevel = hornLmax = Double.NaN;
        calAdjusted = bgAccepted = bgIndicative = false;
        throttle = rpm = 0;
        engineOn = horn = false;
        outlet = runNo = 1;
        hornT = 0;
        hornTest = prefs.getBoolean("horn", true);
        lastDominant = 250;
        started = null;
        log.clear();
    }

    private boolean claim() {
        OilJob j = job.get();
        if (j.state() == OilJob.State.MINE) return true;
        OilSync.Claim c = sync.claim(j);
        if (c.state() == OilSync.ClaimState.REJECTED) {
            toast("Order " + j.orderNo() + " is already on " + (c.takenBy() == null ? "another station" : c.takenBy()));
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

    static Random seeded(String key) {
        long h = 1125899906842597L;
        for (char ch : key.toCharArray()) h = 31 * h + ch;
        h ^= h >>> 33; h *= 0xff51afd7ed558ccdL; h ^= h >>> 33; h *= 0xc4ceb9fe1a85ec53L; h ^= h >>> 33;
        return new Random(h);
    }

    void bump() { rev.set(rev.get() + 1); }

    void log(String s) { log.add(0, LocalDateTime.now().format(HM) + "  " + s); }

    public String condition() {
        return "fault=" + (fault.isBlank() ? "none" : fault) + (rattle ? " rattle" : "") + " offset=" + f1(offset) + " bg=" + f0(bgBase) + (compressor ? " compressor" : "") + " sens=" + f2(sensDev) + " horn=" + f0(hornLevel);
    }

    public String fault() { return fault; }

    public static String f2(double v) { return String.format(Locale.US, "%.2f", v); }

    public static String f1(double v) { return Double.isNaN(v) ? "—" : String.format(Locale.US, "%.1f", v); }

    public static String f0(double v) { return Double.isNaN(v) ? "—" : String.format(Locale.US, "%.0f", v); }

    static String esc(String s) { return s == null ? "" : s.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;"); }

    public void shutdown() {
        if (timer != null) timer.stop();
        sync.stop();
        bg.shutdownNow();
        sync.logout();
    }
}
