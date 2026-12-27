package com.workshopnet.tpms;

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
 * Tyre pressure monitoring service — Workshop-Net DId AWNTXTP000 (handheld TPMS tool + OBD VCI).
 * <p>
 * Workflow of a universal TPMS service tool:
 * <ol>
 *   <li>Vehicle selection (VIN / make-model-year) → TPMS system: direct (wheel sensors, 433.92 MHz),
 *       indirect (ABS wheel-speed based) or not fitted; OE sensor, relearn procedure, placard pressures.</li>
 *   <li>Check sensors: LF (125 kHz) trigger at each wheel in the order FL → FR → RR → RL; the sensor answers with
 *       ID, pressure, temperature, battery status, mode and frequency.</li>
 *   <li>OBD: read the sensor IDs stored in the TPMS ECU and the DTCs, compare with the activated IDs.</li>
 *   <li>Program universal sensors: copy by activation, copy by OBD, manual ID input, auto create.</li>
 *   <li>Relearn: OBD relearn, stationary (trigger each wheel in learn mode, horn confirmation) or automatic
 *       (drive); not needed when the original ID was cloned.</li>
 *   <li>Pressure: adjust every tyre to the placard value (cold); indirect systems: store pressures and calibrate.</li>
 *   <li>Final check: trigger all wheels again, DTCs and warning lamp before the vehicle is released.</li>
 * </ol>
 */
public class TpmsCore {

    public static final String FAMILY = "AWNTXTP";
    public static final String DID = "AWNTXTP000";
    public static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    public static final DateTimeFormatter HM = DateTimeFormatter.ofPattern("HH:mm:ss");
    public static final double TOL = 0.1;

    public enum Phase { IDLE, SETUP, SERVICE, DECISION, RESULT }

    public enum Wheel { FL("Front left"), FR("Front right"), RR("Rear right"), RL("Rear left");
        public final String label;
        Wheel(String l) { label = l; }
        public boolean front() { return this == FL || this == FR; } }

    public enum SystemType { DIRECT("Direct TPMS (wheel sensors)"), INDIRECT("Indirect TPMS (ABS wheel speed)"), NONE("No TPMS fitted");
        public final String label;
        SystemType(String l) { label = l; } }

    public enum Relearn { OBD("OBD relearn (write IDs to the ECU)"), STATIONARY("Stationary relearn (learn mode, trigger each wheel)"),
        AUTO("Automatic relearn (drive > 25 km/h)"), INIT("Store pressures + calibration drive"), NONE("—");
        public final String label;
        Relearn(String l) { label = l; } }

    public enum Method { COPY_ACTIVATION("Copy by activation"), COPY_OBD("Copy by OBD"), MANUAL("Manual ID input"), AUTO_CREATE("Auto create (new ID)");
        public final String label;
        Method(String l) { label = l; } }

    public enum Decision { NONE, NO_RESPONSE, ID_MISMATCH, INSTALL, LEARN_MODE }

    public enum Unit { BAR("bar", 1), PSI("psi", 14.5038), KPA("kPa", 100);
        public final String label;
        public final double k;
        Unit(String l, double k) { label = l; this.k = k; } }

    public record Technician(String name, String role) {}

    /** The physical sensor in a wheel. */
    public static final class Sensor {
        public String id;
        public int battery;
        public boolean dead, universal;
        public String maker;
        Sensor(String id, int battery, String maker) { this.id = id; this.battery = battery; this.maker = maker; }
    }

    /** A sensor telegram received by the tool. */
    public record Reading(String id, double pressure, double temp, int battery, String mode, String freq, String maker, String time) {
        public boolean lowBattery() { return battery < 20; }
    }

    public record Dtc(String code, String text) {}

    // ------------------------------------------------------------------ state

    public final String model;
    public final OilSync sync;
    public final ObservableList<OilJob> jobs = FXCollections.observableArrayList();
    public final ObservableList<String> log = FXCollections.observableArrayList();
    public final List<Technician> technicians = List.of(new Technician("Max Mustermann", "Master technician"),
            new Technician("Tobias Reiter", "Tyre technician"), new Technician("Jonas Berg", "Apprentice"));
    public final BooleanProperty online = new SimpleBooleanProperty(false);
    public final StringProperty status = new SimpleStringProperty("Connecting…");
    public final ObjectProperty<OilJob> job = new SimpleObjectProperty<>();
    public final ObjectProperty<Technician> technician = new SimpleObjectProperty<>();
    public final ObjectProperty<Phase> phase = new SimpleObjectProperty<>(Phase.IDLE);
    public final ObjectProperty<Decision> decision = new SimpleObjectProperty<>(Decision.NONE);
    public final StringProperty prompt = new SimpleStringProperty("Select a work order");
    public final DoubleProperty speed = new SimpleDoubleProperty(1.0);
    public final IntegerProperty tick = new SimpleIntegerProperty();
    public final IntegerProperty rev = new SimpleIntegerProperty();
    public Unit unit = Unit.BAR;

    // vehicle / database
    /** Body type, wheelbase and paint from the vehicle master data (3D view). */
    public String vBody = "", vWheelbase = "", vColor = "";
    public String make = "", variant = "", vin = "", plate = "", year = "", tyreSize = "";
    public SystemType system = SystemType.NONE;
    public Relearn relearn = Relearn.NONE;
    public String oeSensor = "", freq = "433.92 MHz", obdLocation = "Driver side, below the steering column", valve = "", nutTorque = "", ecuName = "";
    public double placardFront = 2.2, placardRear = 2.2;

    // physical state
    public final EnumMap<Wheel, Sensor> sensors = new EnumMap<>(Wheel.class);
    public final EnumMap<Wheel, String> ecuIds = new EnumMap<>(Wheel.class);
    public final EnumMap<Wheel, Double> tyreP = new EnumMap<>(Wheel.class);
    public final EnumMap<Wheel, Double> tyreT = new EnumMap<>(Wheel.class);

    // tool knowledge
    public final EnumMap<Wheel, Reading> first = new EnumMap<>(Wheel.class);
    public final EnumMap<Wheel, Reading> last = new EnumMap<>(Wheel.class);
    public final EnumMap<Wheel, Integer> attempts = new EnumMap<>(Wheel.class);
    public final EnumMap<Wheel, Boolean> defective = new EnumMap<>(Wheel.class);
    public final EnumMap<Wheel, String> replaced = new EnumMap<>(Wheel.class);
    public final EnumMap<Wheel, Double> pBefore = new EnumMap<>(Wheel.class);
    public final EnumMap<Wheel, String> ecuRead = new EnumMap<>(Wheel.class);
    public final EnumMap<Wheel, Reading> finalRead = new EnumMap<>(Wheel.class);
    public final List<Dtc> dtcs = new ArrayList<>();
    public final List<Dtc> dtcsBefore = new ArrayList<>();
    public boolean obd, ecuReadDone, dtcRead, relearnDone, initDone, calibrated, finalDone, lampBefore;
    public String relearnUsed = "";
    public int programmed;
    public String lastTelegram = "";

    // programming
    public Wheel progWheel = Wheel.FL;
    public Method method = Method.COPY_ACTIVATION;
    public String manualId = "";
    private String pendingId = "";
    private boolean pendingRelearn;

    // stationary learn
    public boolean learnMode;
    public final EnumSet<Wheel> learned = EnumSet.noneOf(Wheel.class);

    // drive simulation
    public double driveKmh, driveMin;
    public boolean driving;

    // task runner
    public String task = "";
    public double taskT, taskDur;
    public Wheel taskWheel;
    private Runnable taskDone;
    public boolean checkAll;
    public Wheel focus = Wheel.FL;

    // seeded scenario
    private String scenario = "";
    private Wheel faultWheel = Wheel.RL;
    private final Preferences prefs;
    private final ScheduledExecutorService bg = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "tpms-netman");
        t.setDaemon(true);
        return t;
    });
    private Consumer<String> notifier = s -> { };
    private AnimationTimer timer;
    private LocalDateTime started;
    private Random rnd = new Random();
    public int services;

    public TpmsCore(String model, String host, int port, String dLoc, String prefsNode) {
        this.model = model;
        this.sync = new OilSync(host, port, dLoc, FAMILY, DID);
        this.prefs = Preferences.userRoot().node(prefsNode + "/" + dLoc);
        speed.set(prefs.getDouble("speed", 1.0));
        String tech = prefs.get("technician", technicians.get(1).name());
        technician.set(technicians.stream().filter(x -> x.name().equals(tech)).findFirst().orElse(technicians.get(1)));
        technician.addListener((o, a, b) -> { if (b != null) prefs.put("technician", b.name()); });
        speed.addListener((o, a, b) -> prefs.putDouble("speed", b.doubleValue()));
        unit = Unit.valueOf(prefs.get("unit", Unit.BAR.name()));
        services = prefs.getInt("services", 1204);
    }

    public void setNotifier(Consumer<String> n) { notifier = n; }

    void toast(String s) { notifier.accept(s); }

    // ------------------------------------------------------------------ NETMAN

    public void start() {
        bg.scheduleWithFixedDelay(this::refresh, 0, 10, TimeUnit.SECONDS);
        bg.scheduleWithFixedDelay(() -> sync.heartbeat(model + (job.get() != null && phase.get() != Phase.IDLE ? " · TPMS service " + job.get().orderNo() : " · ready")),
                1, 25, TimeUnit.SECONDS);
        sync.watchEvents(() -> bg.execute(this::refresh));
        timer = new AnimationTimer() {
            long last;

            @Override
            public void handle(long now) {
                if (last == 0) { last = now; return; }
                double dt = Math.min(0.1, (now - last) / 1e9);
                last = now;
                step(dt * speed.get());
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
        if (j.state() == OilJob.State.DONE) { toast("TPMS service of order " + j.orderNo() + " is already done."); return false; }
        reset();
        job.set(j);
        bg.execute(() -> {
            Dossier d = null;
            try { d = sync.dossier(j.orderNo()); } catch (Exception ignored) { }
            Dossier fd = d;
            Platform.runLater(() -> {
                vehicle(fd, j, seeded("TP153:" + j.orderNo() + "/" + j.position()));
                phase.set(Phase.SETUP);
                prompt.set("Check the vehicle selection and the TPMS system data, then start the service");
                bump();
            });
        });
        return true;
    }

    public void manual() {
        if (busy()) return;
        reset();
        job.set(null);
        vehicle(null, null, new Random());
        phase.set(Phase.SETUP);
        prompt.set("Service without work order — check the vehicle selection");
        bump();
    }

    public boolean busy() { return !task.isEmpty() || driving || phase.get() == Phase.DECISION; }

    private void vehicle(Dossier d, OilJob j, Random r) {
        rnd = new Random(r.nextLong());
        String m = j == null ? "Mercedes-Benz C 200 (W206)" : Objects.toString(j.model(), "");
        make = d != null && d.v("make") != null ? d.v("make") : m.contains(" ") ? m.substring(0, m.indexOf(' ')) : m;
        vBody = d != null && d.v("body") != null ? d.v("body") : "";
        vWheelbase = d != null && d.v("wheelbase") != null ? d.v("wheelbase") : "";
        vColor = d != null && d.v("color") != null ? d.v("color") : "";
        variant = d != null && d.v("variant") != null ? d.v("variant") : m.contains(" ") ? m.substring(m.indexOf(' ') + 1) : m;
        vin = j != null && j.vin() != null && !j.vin().isBlank() ? j.vin() : "W1K2060421R000417";
        plate = j == null ? "" : Objects.toString(j.plate(), "");
        String fr = d == null ? null : d.v("first_registration");
        year = fr != null && fr.length() >= 4 ? fr.substring(0, 4) : "2022";
        tyreSize = d == null || d.v("tyres_front") == null ? "225/45 R17" : d.v("tyres_front");
        lookup(make, variant, Integer.parseInt(year));
        // scenario
        double x = r.nextDouble();
        faultWheel = Wheel.values()[r.nextInt(4)];
        int age = Math.max(0, 2026 - Integer.parseInt(year));
        scenario = system != SystemType.DIRECT ? "" : x < 0.22 ? "DEAD" : x < 0.40 ? "SET" : x < 0.55 ? "ROTATED" : x < 0.72 ? "LOWBATT" : "";
        boolean leak = r.nextDouble() < 0.45;
        Wheel leakWheel = Wheel.values()[r.nextInt(4)];
        for (Wheel w : Wheel.values()) {
            double pl = placard(w);
            double p = pl - 0.05 - r.nextDouble() * 0.25;
            if (leak && w == leakWheel) p = pl - 0.55 - r.nextDouble() * 0.4;
            tyreP.put(w, round2(p));
            tyreT.put(w, 14.0 + r.nextInt(8));
            int batt = age > 12 ? 8 + r.nextInt(18) : Math.max(20, 100 - age * 7 - r.nextInt(15));
            String id = hexId(r);
            sensors.put(w, new Sensor(id, batt, oeMaker()));
            ecuIds.put(w, id);
        }
        if (system == SystemType.DIRECT) {
            switch (scenario) {
                case "DEAD" -> { Sensor s = sensors.get(faultWheel); s.dead = true; s.battery = 0; }
                case "LOWBATT" -> sensors.get(faultWheel).battery = 6 + r.nextInt(8);
                case "SET" -> { for (Wheel w : Wheel.values()) { Sensor s = sensors.get(w); s.id = hexId(r); s.battery = 92 + r.nextInt(8); } }
                case "ROTATED" -> {
                    String fl = sensors.get(Wheel.FL).id, fr2 = sensors.get(Wheel.FR).id;
                    sensors.get(Wheel.FL).id = sensors.get(Wheel.RL).id; sensors.get(Wheel.RL).id = fl;
                    sensors.get(Wheel.FR).id = sensors.get(Wheel.RR).id; sensors.get(Wheel.RR).id = fr2;
                }
                default -> { }
            }
            for (Wheel w : Wheel.values()) if (sensors.get(w).dead) dtcs.add(new Dtc(dtcNoSignal(w), "Tyre pressure sensor " + w.label.toLowerCase() + ": no signal"));
            if (scenario.equals("SET")) dtcs.add(new Dtc("C0775", "Tyre pressure sensors not learned / unknown sensor IDs"));
            for (Wheel w : Wheel.values()) if (sensors.get(w).battery > 0 && sensors.get(w).battery < 20) dtcs.add(new Dtc(dtcNoSignal(w).replace("C07", "C17"), "Tyre pressure sensor " + w.label.toLowerCase() + ": battery low"));
        }
        if (system == SystemType.INDIRECT && leak) dtcs.add(new Dtc("C1A50", "Deflation detected — tyre pressure low, calibration required"));
        lampBefore = lampOn();
        for (Wheel w : Wheel.values()) { attempts.put(w, 0); defective.put(w, false); pBefore.put(w, tyreP.get(w)); }
    }

    /** On-tool vehicle database (excerpt). */
    private void lookup(String mk, String var, int yr) {
        String all = (mk + " " + var).toLowerCase();
        valve = "Clamp-in, aluminium valve stem";
        nutTorque = "4.0 Nm (valve nut) · 0.4 Nm (valve core)";
        if (all.contains("bmw") && all.contains("e65")) {
            system = SystemType.DIRECT; relearn = Relearn.AUTO; ecuName = "RDC control unit (BMW E65)";
            oeSensor = "BMW 36 23 6 750 476 · Beru/Huf RDC · 433.92 MHz"; placardFront = 2.3; placardRear = 2.6;
            obdLocation = "Driver footwell, left of the steering column";
        } else if (all.contains("e 220") || all.contains("w213")) {
            system = SystemType.DIRECT; relearn = Relearn.AUTO; ecuName = "Tyre pressure monitor (Mercedes W213)";
            oeSensor = "Mercedes A 000 905 21 02 · Huf · 433.92 MHz"; placardFront = 2.5; placardRear = 2.8;
            obdLocation = "Driver footwell, below the dashboard";
        } else if (all.contains("galaxy")) {
            system = SystemType.INDIRECT; relearn = Relearn.INIT; ecuName = "ABS module (deflation detection)";
            oeSensor = "none — ABS wheel-speed sensors"; valve = "Rubber snap-in valve"; nutTorque = "—"; placardFront = 2.3; placardRear = 2.5;
            obdLocation = "Below the dashboard, left of the steering column";
        } else if (yr >= 2014) {
            system = SystemType.DIRECT; relearn = Relearn.STATIONARY; ecuName = "TPMS ECU";
            oeSensor = "Schrader EZ-sensor class · 433.92 MHz"; placardFront = 2.4; placardRear = 2.4;
        } else {
            system = SystemType.NONE; relearn = Relearn.NONE; ecuName = "—";
            oeSensor = "—"; valve = "Rubber snap-in valve"; nutTorque = "—";
            placardFront = all.contains("golf") ? 2.1 : all.contains("a 160") ? 2.0 : 2.2;
            placardRear = all.contains("golf") ? 1.9 : all.contains("a 160") ? 2.0 : 2.1;
        }
        freq = system == SystemType.DIRECT ? "433.92 MHz" : "—";
    }

    private String oeMaker() { return oeSensor.contains("Beru") ? "Beru/Huf" : oeSensor.contains("Huf") ? "Huf" : oeSensor.contains("Schrader") ? "Schrader" : "OE"; }

    public double placard(Wheel w) { return w.front() ? placardFront : placardRear; }

    public void setUnit(Unit u) { unit = u; prefs.put("unit", u.name()); bump(); }

    public void setPlacard(double f, double r) { if (phase.get() == Phase.SETUP) { placardFront = f; placardRear = r; bump(); } }

    public void begin() {
        if (phase.get() != Phase.SETUP) return;
        if (job.get() != null && !claim()) return;
        started = LocalDateTime.now();
        phase.set(Phase.SERVICE);
        log("Service started · " + make + " " + variant + " · " + system.label + (system == SystemType.DIRECT ? " · " + freq : ""));
        prompt.set(switch (system) {
            case DIRECT -> "Check sensors: hold the tool against the sidewall above the valve and trigger FL → FR → RR → RL";
            case INDIRECT -> "Indirect system: connect the OBD VCI, read the DTCs, then adjust the pressures and store them";
            case NONE -> "No TPMS: check and adjust the tyre pressures to the placard values";
        });
        bump();
    }

    // ------------------------------------------------------------------ task runner

    private void run(String label, double dur, Wheel w, Runnable done) {
        task = label;
        taskT = 0;
        taskDur = dur;
        taskWheel = w;
        taskDone = done;
        bump();
    }

    private void step(double dt) {
        if (!task.isEmpty()) {
            taskT += dt;
            if (taskT >= taskDur) {
                Runnable d = taskDone;
                task = "";
                taskDone = null;
                taskWheel = null;
                if (d != null) d.run();
                bump();
            }
        }
        if (driving) {
            driveKmh += ((driveMin < 0.5 ? 60 : 55 + 25 * Math.sin(driveMin)) - driveKmh) * Math.min(1, dt * 0.8);
            if (driveKmh > 25) driveMin += dt * 0.5;
            double need = relearnUsed.equals("calibration") ? 12 : 10;
            if (driveMin >= need) { driving = false; driveKmh = 0; driveDone(); }
        }
    }

    // ------------------------------------------------------------------ check sensors

    public void trigger(Wheel w) {
        if (phase.get() != Phase.SERVICE || !task.isEmpty() || driving) return;
        if (system != SystemType.DIRECT) { toast(system == SystemType.NONE ? "No TPMS sensors on this vehicle" : "Indirect TPMS — no wheel sensors to trigger"); return; }
        focus = w;
        boolean learning = learnMode;
        run("Triggering " + w + " (LF 125 kHz)…", 2.2, w, () -> {
            Sensor s = sensors.get(w);
            if (s.dead) {
                attempts.merge(w, 1, Integer::sum);
                lastTelegram = w + ": no response";
                log(w + ": no response (attempt " + attempts.get(w) + ")");
                if (attempts.get(w) >= 3) {
                    decision.set(Decision.NO_RESPONSE);
                    phase.set(Phase.DECISION);
                    prompt.set("Sensor " + w + " does not respond after 3 triggers — sensor battery empty or sensor damaged");
                    checkAll = false;
                } else if (checkAll) trigger(w);
                return;
            }
            double p = tyreP.get(w) + (rnd.nextDouble() - 0.5) * 0.04;
            Reading rd = new Reading(s.id, round2(p), tyreT.get(w) + rnd.nextInt(2), s.battery, learning ? "Learn" : finalPhase ? "Drive" : "Park", freq, s.maker,
                    LocalDateTime.now().format(HM));
            last.put(w, rd);
            if (!first.containsKey(w)) first.put(w, rd);
            if (finalPhase) finalRead.put(w, rd);
            attempts.put(w, 0);
            lastTelegram = w + "  ID " + rd.id() + "  " + fmtP(rd.pressure()) + "  " + f0(rd.temp()) + "°C  batt " + rd.battery() + "%";
            log(w + ": ID " + rd.id() + " · " + fmtP(rd.pressure()) + " · " + f0(rd.temp()) + " °C · battery " + rd.battery() + " % · " + rd.freq());
            if (learning) {
                learned.add(w);
                log("Horn beep — ECU learned " + w);
                if (learned.size() == 4) stationaryDone(); else prompt.set("Horn sounded — trigger the next wheel: " + Wheel.values()[w.ordinal() + 1]);
                return;
            }
            if (checkAll) {
                if (w.ordinal() < 3) { trigger(Wheel.values()[w.ordinal() + 1]); return; }
                checkAll = false;
                if (finalPhase) { afterFinal(); return; }
                prompt.set("All wheels triggered — connect the OBD VCI and compare the IDs with the ECU");
            }
        });
    }

    public void checkAll() {
        if (system != SystemType.DIRECT) { trigger(Wheel.FL); return; }
        checkAll = true;
        trigger(Wheel.FL);
    }

    public void retry() {
        if (decision.get() != Decision.NO_RESPONSE) return;
        Wheel w = focus;
        attempts.put(w, 0);
        decision.set(Decision.NONE);
        phase.set(Phase.SERVICE);
        trigger(w);
    }

    public void markDefective() {
        if (decision.get() != Decision.NO_RESPONSE) return;
        Wheel w = focus;
        defective.put(w, true);
        progWheel = w;
        method = Method.COPY_OBD;
        decision.set(Decision.NONE);
        phase.set(Phase.SERVICE);
        log(w + " marked defective — replace with a programmable sensor");
        prompt.set(w + " defective. Continue with the other wheels, read the ECU IDs and program a new sensor (copy by OBD)");
        if (finalPhase) { finalDefect = true; afterFinal(); return; }
        if (w.ordinal() < 3) { checkAll = true; trigger(Wheel.values()[w.ordinal() + 1]); }
        bump();
    }

    // ------------------------------------------------------------------ OBD

    public void connectObd() {
        if (phase.get() != Phase.SERVICE || !task.isEmpty()) return;
        if (system == SystemType.NONE) { toast("No TPMS ECU on this vehicle"); return; }
        if (obd) { readEcu(); return; }
        run("Connecting VCI · " + obdLocation + "…", 2.0, null, () -> {
            obd = true;
            log("OBD VCI connected · " + ecuName);
            readEcu();
        });
    }

    public void readEcu() {
        if (!obd || !task.isEmpty()) return;
        run("Reading ECU sensor IDs and DTCs…", 3.0, null, () -> {
            if (system == SystemType.DIRECT) for (Wheel w : Wheel.values()) ecuRead.put(w, ecuIds.get(w));
            ecuReadDone = true;
            dtcRead = true;
            if (dtcsBefore.isEmpty() && !initialDtcsLogged) { dtcsBefore.addAll(dtcs); initialDtcsLogged = true; }
            log("ECU read · " + dtcs.size() + " DTC(s)" + (system == SystemType.DIRECT ? " · IDs " + String.join(" ", ecuIds.values()) : ""));
            if (system == SystemType.DIRECT && mismatchKnown() && !relearnDone) {
                decision.set(Decision.ID_MISMATCH);
                phase.set(Phase.DECISION);
                prompt.set(mismatchText());
            } else {
                Wheel dw = null;
                for (Wheel w : Wheel.values()) if (defective.get(w) && replaced.get(w) == null) { dw = w; break; }
                prompt.set(system != SystemType.DIRECT ? "DTCs read — adjust the pressures"
                        : dw != null ? "ECU IDs read — " + dw + " defective: program a universal sensor by copy by OBD (ECU ID " + ecuIds.get(dw) + "), no relearn needed"
                        : "ECU IDs read — IDs match the activated sensors");
            }
        });
    }

    private boolean initialDtcsLogged;

    public void clearDtcs() {
        if (!obd || !task.isEmpty()) return;
        run("Clearing DTCs…", 2.0, null, () -> {
            int n = dtcs.size();
            dtcs.clear();
            refreshFaults();
            log("DTCs cleared (" + n + ")" + (dtcs.isEmpty() ? "" : " — " + dtcs.size() + " fault(s) still present"));
        });
    }

    /** Faults that are present again after clearing (cause not repaired). */
    private void refreshFaults() {
        if (system == SystemType.DIRECT) {
            for (Wheel w : Wheel.values()) if (sensors.get(w).dead) dtcs.add(new Dtc(dtcNoSignal(w), "Tyre pressure sensor " + w.label.toLowerCase() + ": no signal"));
            if (!idsMatch()) dtcs.add(new Dtc("C0775", "Tyre pressure sensors not learned / unknown sensor IDs"));
        }
        if (system == SystemType.INDIRECT && !calibrated && !pressuresOk()) dtcs.add(new Dtc("C1A50", "Deflation detected — tyre pressure low, calibration required"));
    }

    public void mismatchOk() {
        if (decision.get() != Decision.ID_MISMATCH) return;
        decision.set(Decision.NONE);
        phase.set(Phase.SERVICE);
        prompt.set("Relearn required: " + relearn.label);
        bump();
    }

    /** Activated IDs (read this session) that differ from the ECU IDs. */
    public boolean mismatchKnown() {
        if (!ecuReadDone) return false;
        for (Wheel w : Wheel.values()) {
            Reading rd = last.get(w);
            if (rd != null && !rd.id().equals(ecuIds.get(w))) return true;
        }
        return false;
    }

    public boolean idMatches(Wheel w) { return last.containsKey(w) && last.get(w).id().equals(ecuIds.get(w)); }

    private String mismatchText() {
        long n = Arrays.stream(Wheel.values()).filter(w -> last.containsKey(w) && !idMatches(w)).count();
        Set<String> ecu = new HashSet<>(ecuIds.values());
        boolean rotated = Arrays.stream(Wheel.values()).filter(w -> last.containsKey(w)).allMatch(w -> ecu.contains(last.get(w).id())) && n > 0;
        return rotated ? n + " sensor ID(s) stored at another position — wheels rotated: relearn the positions (" + relearn.label + ")"
                : n + " activated sensor ID(s) unknown to the ECU (new wheel set / new sensors) — relearn required (" + relearn.label + ")";
    }

    // ------------------------------------------------------------------ programming

    public void setProg(Wheel w, Method m, String id) { progWheel = w; method = m; manualId = id == null ? "" : id.toUpperCase(); bump(); }

    public void program() {
        if (phase.get() != Phase.SERVICE || !task.isEmpty() || system != SystemType.DIRECT) return;
        Wheel w = progWheel;
        String id;
        switch (method) {
            case COPY_ACTIVATION -> {
                if (!first.containsKey(w)) { toast("Copy by activation: trigger the original " + w + " sensor first (it must still transmit)"); return; }
                id = first.get(w).id();
            }
            case COPY_OBD -> {
                if (!ecuReadDone) { toast("Copy by OBD: connect the VCI and read the ECU IDs first"); return; }
                id = ecuIds.get(w);
            }
            case MANUAL -> {
                if (!manualId.matches("[0-9A-F]{8}")) { toast("Enter the 8-digit hexadecimal sensor ID"); return; }
                id = manualId;
            }
            default -> id = hexId(rnd);
        }
        pendingId = id;
        pendingRelearn = method == Method.AUTO_CREATE || !id.equals(ecuIds.get(w));
        run("Programming universal sensor (" + method.label + ") · ID " + id + "…", 4.0, w, () -> {
            log("Universal sensor programmed for " + w + " · " + method.label + " · ID " + pendingId);
            decision.set(Decision.INSTALL);
            phase.set(Phase.DECISION);
            prompt.set("Install the programmed sensor in " + w.label.toLowerCase() + ": dismount the tyre, fit the sensor (" + nutTorque + "), mount and inflate");
        });
    }

    public void installed() {
        if (decision.get() != Decision.INSTALL) return;
        Wheel w = progWheel;
        Sensor s = new Sensor(pendingId, 100, "Workshop-Net uni-sensor");
        s.universal = true;
        sensors.put(w, s);
        replaced.put(w, method.label);
        defective.put(w, false);
        programmed++;
        decision.set(Decision.NONE);
        phase.set(Phase.SERVICE);
        log("Sensor installed at " + w + (pendingRelearn ? " — new ID, relearn required" : " — original ID cloned, no relearn required"));
        prompt.set(pendingRelearn ? "New ID at " + w + " — perform the relearn: " + relearn.label : "Original ID cloned at " + w + " — no relearn required. Trigger " + w + " to confirm");
        bump();
    }

    // ------------------------------------------------------------------ relearn

    public boolean relearnNeeded() { return system == SystemType.DIRECT && !idsMatch(); }

    public boolean idsMatch() {
        for (Wheel w : Wheel.values()) if (!sensors.get(w).id.equals(ecuIds.get(w))) return false;
        return true;
    }

    public void relearnObd() {
        if (phase.get() != Phase.SERVICE || !task.isEmpty() || system != SystemType.DIRECT) return;
        if (!obd) { toast("Connect the OBD VCI first"); return; }
        for (Wheel w : Wheel.values()) if (!last.containsKey(w) || !last.get(w).id().equals(sensors.get(w).id)) { toast("Trigger all four sensors first — the tool needs every ID (" + w + " missing)"); return; }
        run("OBD relearn: writing 4 sensor IDs to the ECU…", 6.0, null, () -> {
            for (Wheel w : Wheel.values()) ecuIds.put(w, sensors.get(w).id);
            relearnDone = true;
            relearnUsed = "OBD relearn";
            log("OBD relearn finished — ECU accepted 4 IDs");
            prompt.set("OBD relearn done — clear the DTCs, adjust the pressures and run the final check");
        });
    }

    public void startLearnMode() {
        if (phase.get() != Phase.SERVICE || !task.isEmpty() || system != SystemType.DIRECT) return;
        decision.set(Decision.LEARN_MODE);
        phase.set(Phase.DECISION);
        prompt.set("Ignition ON (engine off) and activate the learn mode as described for this vehicle — the horn sounds twice, then trigger FL → FR → RR → RL");
        bump();
    }

    public void learnModeActive() {
        if (decision.get() != Decision.LEARN_MODE) return;
        learnMode = true;
        learned.clear();
        decision.set(Decision.NONE);
        phase.set(Phase.SERVICE);
        log("Learn mode active (horn ×2)");
        prompt.set("Learn mode: trigger FL — wait for the horn");
        bump();
    }

    private void stationaryDone() {
        learnMode = false;
        for (Wheel w : Wheel.values()) ecuIds.put(w, sensors.get(w).id);
        relearnDone = true;
        relearnUsed = "Stationary relearn";
        log("Stationary relearn finished — learn mode closed (horn)");
        prompt.set("Relearn done — adjust the pressures and run the final check");
    }

    public void startDrive() {
        if (phase.get() != Phase.SERVICE || !task.isEmpty() || driving) return;
        if (system == SystemType.INDIRECT) {
            if (!initDone) { toast("Store the pressures (initialise) first"); return; }
            relearnUsed = "calibration";
        } else if (system == SystemType.DIRECT) relearnUsed = "Automatic relearn (drive)";
        else return;
        driving = true;
        driveMin = 0;
        driveKmh = 0;
        log(system == SystemType.INDIRECT ? "Calibration drive started" : "Relearn drive started (sensors in drive mode, > 25 km/h)");
        prompt.set(system == SystemType.INDIRECT ? "Calibration drive — drive at normal speeds until the system reports calibrated" : "Relearn drive — drive above 25 km/h until all four positions are learned");
        bump();
    }

    private void driveDone() {
        if (system == SystemType.INDIRECT) {
            calibrated = true;
            log("Calibration finished after " + f0(driveMin) + " min");
            prompt.set("Indirect TPMS calibrated — run the final check");
        } else {
            for (Wheel w : Wheel.values()) ecuIds.put(w, sensors.get(w).id);
            relearnDone = true;
            log("Automatic relearn finished after " + f0(driveMin) + " min — 4 positions learned");
            prompt.set("Relearn done — clear the DTCs and run the final check");
        }
        bump();
    }

    // ------------------------------------------------------------------ pressure

    public void inflate(Wheel w) {
        if (phase.get() != Phase.SERVICE || !task.isEmpty()) return;
        double target = placard(w);
        double from = tyreP.get(w);
        run((from < target ? "Inflating " : "Deflating ") + w + " to " + fmtP(target) + "…", 1.2 + Math.abs(target - from) * 3, w, () -> {
            tyreP.put(w, round2(target + (rnd.nextDouble() - 0.5) * 0.04));
            log(w + ": pressure set " + fmtP(from) + " → " + fmtP(tyreP.get(w)) + " (placard " + fmtP(target) + ", cold)");
            if (system == SystemType.INDIRECT) { initDone = false; calibrated = false; }
        });
    }

    public void inflateAll() {
        for (Wheel w : Wheel.values()) if (Math.abs(tyreP.get(w) - placard(w)) > TOL / 2) { inflate(w); return; }
        toast("All tyres are at the placard pressure");
    }

    public void nudge(Wheel w, double d) {
        if (phase.get() != Phase.SERVICE || !task.isEmpty()) return;
        tyreP.put(w, round2(Math.max(0, tyreP.get(w) + d)));
        if (system == SystemType.INDIRECT) { initDone = false; calibrated = false; }
        bump();
    }

    public boolean pressureOk(Wheel w) { return Math.abs(tyreP.get(w) - placard(w)) <= TOL + 1e-9; }

    public boolean pressuresOk() { for (Wheel w : Wheel.values()) if (!pressureOk(w)) return false; return true; }

    /** Indirect: store the current pressures as reference (via OBD or vehicle menu). */
    public void initialise() {
        if (phase.get() != Phase.SERVICE || !task.isEmpty() || system != SystemType.INDIRECT) return;
        if (!pressuresOk()) { toast("Adjust all tyres to the placard pressure before storing"); return; }
        run("Storing tyre pressures (initialise deflation detection)…", 2.5, null, () -> {
            initDone = true;
            calibrated = false;
            log("Pressures stored — calibration drive required");
            prompt.set("Pressures stored — start the calibration drive");
        });
    }

    // ------------------------------------------------------------------ final check

    public boolean finalPhase;
    private boolean finalDefect;

    public void finalCheck() {
        if (phase.get() != Phase.SERVICE || !task.isEmpty() || driving) return;
        finalPhase = true;
        finalDefect = false;
        finalRead.clear();
        log("Final check started");
        if (system == SystemType.DIRECT) { checkAll = true; trigger(Wheel.FL); }
        else afterFinal();
    }

    private void afterFinal() {
        Runnable fin = () -> {
            finalDone = true;
            refreshFaultsKeep();
            phase.set(Phase.RESULT);
            services++;
            prefs.putInt("services", services);
            prompt.set(passed() ? "TPMS service OK — send the protocol" : "TPMS service NOT OK — " + diagnosis());
            log("Finished · " + (passed() ? "OK" : "NOT OK"));
            bump();
        };
        if (system == SystemType.NONE) { fin.run(); return; }
        if (!obd) { obd = true; log("OBD VCI connected"); }
        run("Final check: reading DTCs and warning lamp status…", 2.5, null, fin);
    }

    private void refreshFaultsKeep() {
        List<Dtc> keep = new ArrayList<>();
        for (Dtc d : dtcs) if (stillValid(d)) keep.add(d);
        dtcs.clear();
        dtcs.addAll(keep);
        // causes still present add their DTCs again
        List<Dtc> now = new ArrayList<>();
        if (system == SystemType.DIRECT) {
            for (Wheel w : Wheel.values()) if (sensors.get(w).dead) now.add(new Dtc(dtcNoSignal(w), "Tyre pressure sensor " + w.label.toLowerCase() + ": no signal"));
            if (!idsMatch()) now.add(new Dtc("C0775", "Tyre pressure sensors not learned / unknown sensor IDs"));
            for (Wheel w : Wheel.values()) { Sensor sn = sensors.get(w); if (!sn.dead && !sn.universal && sn.battery < 20) now.add(new Dtc(dtcNoSignal(w).replace("C07", "C17"), "Tyre pressure sensor " + w.label.toLowerCase() + ": battery low")); }
        }
        if (system == SystemType.INDIRECT && !calibrated) now.add(new Dtc("C1A51", "Deflation detection not calibrated"));
        for (Dtc d : now) if (dtcs.stream().noneMatch(x -> x.code().equals(d.code()))) dtcs.add(d);
    }

    private boolean stillValid(Dtc d) {
        return false;
    }

    public boolean lampOn() {
        return switch (system) {
            case NONE -> false;
            case DIRECT -> sensors.values().stream().anyMatch(s -> s.dead) || !idsMatch() || Arrays.stream(Wheel.values()).anyMatch(w -> tyreP.get(w) < placard(w) * 0.8) || !onlyBatteryDtcs();
            case INDIRECT -> !calibrated && (Arrays.stream(Wheel.values()).anyMatch(w -> tyreP.get(w) < placard(w) * 0.8) || !dtcs.isEmpty());
        };
    }

    /** Sensor still transmitting but battery below 20 % and not yet replaced. */
    public boolean lowBattery(Wheel w) { Sensor sn = sensors.get(w); return system == SystemType.DIRECT && !sn.dead && !sn.universal && sn.battery < 20 && last.containsKey(w); }

    public boolean lowBatteryLeft() { return system == SystemType.DIRECT && sensors.values().stream().anyMatch(s -> !s.dead && s.battery < 20); }

    public boolean passed() {
        if (!pressuresOk()) return false;
        return switch (system) {
            case NONE -> true;
            case DIRECT -> finalDone && finalRead.size() == 4 && idsMatch() && onlyBatteryDtcs() && !lampOn() && !lowBatteryLeft();
            case INDIRECT -> initDone && calibrated;
        };
    }

    private boolean onlyBatteryDtcs() { return dtcs.stream().allMatch(d -> d.code().startsWith("C17")); }

    public String diagnosis() {
        List<String> l = new ArrayList<>();
        if (!pressuresOk()) for (Wheel w : Wheel.values()) if (!pressureOk(w)) l.add(w + " pressure " + fmtP(tyreP.get(w)) + " (placard " + fmtP(placard(w)) + ")");
        if (system == SystemType.DIRECT) {
            for (Wheel w : Wheel.values()) if (sensors.get(w).dead) l.add(w + " sensor defective (no signal)");
            if (!idsMatch()) l.add("sensor IDs not learned by the ECU");
            for (Wheel w : Wheel.values()) if (!sensors.get(w).dead && sensors.get(w).battery < 20) l.add(w + " sensor battery " + sensors.get(w).battery + " % — replace the sensor");
        }
        if (system == SystemType.INDIRECT && !(initDone && calibrated)) l.add("indirect TPMS not initialised / calibrated");
        if (l.isEmpty()) return switch (system) {
            case NONE -> "Tyre pressures set to the placard values (no TPMS fitted)";
            case DIRECT -> "All sensors transmit, IDs learned, no DTCs, warning lamp off" + (programmed > 0 ? " · " + programmed + " sensor(s) replaced" : "");
            case INDIRECT -> "Pressures stored and deflation detection calibrated, warning lamp off";
        };
        return String.join("; ", l);
    }

    // ------------------------------------------------------------------ guided sequence

    public enum Step { BEGIN, CHECK, OBD, PROGRAM, RELEARN, CLEAR, PRESSURE, INIT, CALIBRATE, FINAL, DECIDE, SEND, WAIT }

    public Step nextStep() {
        Phase ph = phase.get();
        if (ph == Phase.SETUP) return Step.BEGIN;
        if (ph == Phase.DECISION) return Step.DECIDE;
        if (ph == Phase.RESULT) return Step.SEND;
        if (ph != Phase.SERVICE || !task.isEmpty() || driving) return Step.WAIT;
        switch (system) {
            case DIRECT -> {
                for (Wheel w : Wheel.values()) if (!last.containsKey(w) && !defective.get(w)) return Step.CHECK;
                if (!ecuReadDone) return Step.OBD;
                for (Wheel w : Wheel.values()) if (defective.get(w) && replaced.get(w) == null) return Step.PROGRAM;
                for (Wheel w : Wheel.values()) if (lowBattery(w)) return Step.PROGRAM;
                for (Wheel w : Wheel.values()) if (replaced.containsKey(w) && (!last.containsKey(w) || !last.get(w).id().equals(sensors.get(w).id))) return Step.CHECK;
                if (relearnNeeded()) return Step.RELEARN;
                if (!onlyBatteryDtcs()) return Step.CLEAR;
                if (!pressuresOk()) return Step.PRESSURE;
                return Step.FINAL;
            }
            case INDIRECT -> {
                if (!ecuReadDone) return Step.OBD;
                if (!pressuresOk()) return Step.PRESSURE;
                if (!initDone) return Step.INIT;
                if (!calibrated) return Step.CALIBRATE;
                if (!dtcs.isEmpty()) return Step.CLEAR;
                return Step.FINAL;
            }
            default -> { return pressuresOk() ? Step.FINAL : Step.PRESSURE; }
        }
    }

    public String nextLabel() {
        return switch (nextStep()) {
            case BEGIN -> "Start service ▶";
            case CHECK -> "Check sensors ▶";
            case OBD -> "Read ECU (OBD) ▶";
            case PROGRAM -> "Program sensor ▶";
            case RELEARN -> "Relearn ▶";
            case CLEAR -> "Clear DTCs ▶";
            case PRESSURE -> "Set pressures ▶";
            case INIT -> "Store pressures ▶";
            case CALIBRATE -> "Calibration drive ▶";
            case FINAL -> "Final check ▶";
            case DECIDE -> "Confirm ▶";
            case SEND -> job.get() == null ? "Finish" : "Send to DMS ▶";
            case WAIT -> "working…";
        };
    }

    public void next() {
        switch (nextStep()) {
            case BEGIN -> begin();
            case CHECK -> {
                Wheel miss = null;
                for (Wheel w : Wheel.values()) if (!defective.get(w) && (!last.containsKey(w) || replaced.containsKey(w) && !last.get(w).id().equals(sensors.get(w).id))) { miss = w; break; }
                if (miss == Wheel.FL && last.isEmpty()) checkAll(); else if (miss != null) trigger(miss);
            }
            case OBD -> connectObd();
            case PROGRAM -> {
                Wheel dw = null;
                for (Wheel w : Wheel.values()) if (defective.get(w) && replaced.get(w) == null) { dw = w; break; }
                if (dw != null) { progWheel = dw; method = Method.COPY_OBD; }
                else { for (Wheel w : Wheel.values()) if (lowBattery(w)) { progWheel = w; break; } method = Method.COPY_ACTIVATION; }
                program();
            }
            case RELEARN -> {
                switch (relearn) {
                    case OBD -> relearnObd();
                    case STATIONARY -> { if (learnMode) { for (Wheel w : Wheel.values()) if (!learned.contains(w)) { trigger(w); break; } } else startLearnMode(); }
                    default -> startDrive();
                }
            }
            case CLEAR -> clearDtcs();
            case PRESSURE -> inflateAll();
            case INIT -> initialise();
            case CALIBRATE -> startDrive();
            case FINAL -> finalCheck();
            case DECIDE -> {
                switch (decision.get()) {
                    case NO_RESPONSE -> markDefective();
                    case ID_MISMATCH -> mismatchOk();
                    case INSTALL -> installed();
                    case LEARN_MODE -> learnModeActive();
                    default -> { }
                }
            }
            case SEND -> post(null);
            default -> { }
        }
    }

    // ------------------------------------------------------------------ protocol

    public void post(Runnable after) {
        if (phase.get() != Phase.RESULT) return;
        OilJob j = job.get();
        boolean ok = passed();
        if (j == null) {
            toast("TPMS service finished (" + (ok ? "OK" : "NOT OK") + ") — no work order, nothing sent to the DMS");
            reset();
            prompt.set("Select a work order");
            bump();
            if (after != null) after.run();
            return;
        }
        String xml = payload(ok);
        bg.execute(() -> {
            try {
                sync.storeResult(j, ok, xml);
                Platform.runLater(() -> toast("TPMS service of order " + j.orderNo() + " sent to the DMS (" + (ok ? "OK" : "NOT OK") + ")"));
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
        OilJob j = job.get();
        if (j != null && j.state() == OilJob.State.MINE && phase.get() != Phase.RESULT) bg.execute(() -> { sync.release(j, OrderStatus.NEW); refresh(); });
        reset();
        job.set(null);
        prompt.set("Job cancelled — select a work order");
        bump();
    }

    public String payload(boolean ok) {
        String spec = make + " " + variant + " · " + year + " · " + system.label + " · placard " + f1(placardFront) + " / " + f1(placardRear) + " bar · VIN " + vin;
        LocalDateTime fin = LocalDateTime.now();
        StringBuilder x = new StringBuilder();
        x.append("<MEASUREMENTS TECHNICIAN=\"").append(esc(technician.get().name())).append("\" STATION=\"").append(sync.dLoc())
                .append("\" MODEL=\"").append(esc(model)).append("\" WORKSHOP=\"WorkshopNet Service Center\" SPEC=\"").append(esc(spec))
                .append("\" STARTED=\"").append((started == null ? fin : started).format(TS)).append("\" FINISHED=\"").append(fin.format(TS)).append("\">");
        String g = "TPMS system";
        Measurements.add(x, g, "System type", system.label, system.label, system.label, system.label, "type", true);
        if (system == SystemType.DIRECT) {
            Measurements.add(x, g, "RF frequency", freq, freq, freq, freq, "MHz", true);
            Measurements.add(x, g, "OE sensor", oeSensor, oeSensor, oeSensor, oeSensor, "part", true);
        }
        if (system != SystemType.NONE) {
            Measurements.add(x, g, "Relearn procedure", relearn.label, relearnUsed.isBlank() ? "not required" : relearnUsed, relearn.label, relearn.label, "procedure", true);
            Measurements.add(x, g, "Warning lamp", lampBefore ? "on" : "off", lampOn() ? "on" : "off", "off", "off", "lamp", !lampOn());
            Measurements.add(x, g, "DTCs in TPMS ECU", String.valueOf(dtcsBefore.size()), String.valueOf(dtcs.size()), "0", "0", "count", dtcs.isEmpty() || onlyBatteryDtcs());
        }
        Measurements.add(x, g, "Placard pressure front / rear (cold)", f1(placardFront) + " / " + f1(placardRear), f1(placardFront) + " / " + f1(placardRear),
                f1(placardFront) + " / " + f1(placardRear), f1(placardFront) + " / " + f1(placardRear), "bar", true);
        for (Wheel w : Wheel.values()) {
            g = w.label;
            double pl = placard(w);
            Measurements.add(x, g, "Tyre pressure (cold)", f2(pBefore.get(w)), f2(tyreP.get(w)), f2(pl - TOL), f2(pl + TOL), "bar", pressureOk(w));
            if (system == SystemType.DIRECT) {
                Reading a = first.get(w), b = finalRead.get(w);
                Sensor s = sensors.get(w);
                Measurements.add(x, g, "Sensor ID", a == null ? "no response" : a.id(), b == null ? (s.dead ? "no response" : "not checked") : b.id(),
                        ecuIds.get(w), ecuIds.get(w), "hex", b != null && b.id().equals(ecuIds.get(w)));
                Measurements.add(x, g, "Sensor battery", a == null ? "0" : String.valueOf(a.battery()), b == null ? "0" : String.valueOf(b.battery()), "20", "100", "%",
                        b != null && b.battery() >= 20);
                Measurements.add(x, g, "Sensor temperature", a == null ? "0" : f0(a.temp()), b == null ? "0" : f0(b.temp()), "-40", "125", "°C", b != null);
                Measurements.add(x, g, "Sensor", s.universal ? "replaced" : "OE", s.universal ? "universal sensor · " + replaced.get(w) : "OE sensor kept", "OE / universal", "OE / universal", "status", true);
            }
        }
        if (system == SystemType.DIRECT)
            Measurements.add(x, "TPMS system", "Sensors replaced / programmed", "0", String.valueOf(programmed), "0", "4", "count", true);
        if (system == SystemType.INDIRECT) {
            Measurements.add(x, "TPMS system", "Pressures stored (initialise)", "required", initDone ? "done" : "not done", "done", "done", "step", initDone);
            Measurements.add(x, "TPMS system", "Calibration drive", "required", calibrated ? "done" : "not done", "done", "done", "step", calibrated);
        }
        Measurements.add(x, "Result", "Diagnosis", ok ? "OK" : "fault", diagnosis(), "no fault", "no fault", "verdict", ok);
        Measurements.add(x, "Result", "Overall result", ok ? "OK" : "NOT OK", ok ? "OK" : "NOT OK", "OK", "OK", "verdict", ok);
        x.append("</MEASUREMENTS>");
        return x.toString();
    }

    // ------------------------------------------------------------------ helpers

    private void reset() {
        phase.set(Phase.IDLE);
        decision.set(Decision.NONE);
        sensors.clear(); ecuIds.clear(); tyreP.clear(); tyreT.clear();
        first.clear(); last.clear(); attempts.clear(); defective.clear(); replaced.clear(); pBefore.clear(); ecuRead.clear(); finalRead.clear();
        dtcs.clear(); dtcsBefore.clear();
        obd = ecuReadDone = dtcRead = relearnDone = initDone = calibrated = finalDone = lampBefore = false;
        initialDtcsLogged = false;
        finalPhase = finalDefect = false;
        relearnUsed = "";
        programmed = 0;
        lastTelegram = "";
        learnMode = false;
        learned.clear();
        driving = false;
        driveKmh = driveMin = 0;
        task = "";
        taskDone = null;
        checkAll = false;
        focus = Wheel.FL;
        manualId = "";
        method = Method.COPY_ACTIVATION;
        progWheel = Wheel.FL;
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

    private static String hexId(Random r) { return String.format("%08X", r.nextInt() & 0x7FFFFFFF | 0x10000000); }

    private static String dtcNoSignal(Wheel w) { return switch (w) { case FL -> "C0750"; case FR -> "C0755"; case RL -> "C0760"; case RR -> "C0765"; }; }

    private static double round2(double v) { return Math.round(v * 100) / 100.0; }

    public String fmtP(double bar) { return String.format(Locale.US, unit == Unit.BAR ? "%.2f %s" : "%.0f %s", bar * unit.k, unit.label); }

    void bump() { rev.set(rev.get() + 1); }

    void log(String s) { log.add(0, LocalDateTime.now().format(HM) + "  " + s); }

    public String condition() { return "system=" + system + " scenario=" + (scenario.isBlank() ? "clean" : scenario + "@" + faultWheel) + " p=" + tyreP + " batt=" + sensors.values().stream().map(s -> s.battery).toList(); }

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
