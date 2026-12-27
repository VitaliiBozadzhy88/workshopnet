package com.workshopnet.suspension;

import com.workshopnet.model.Dossier;
import com.workshopnet.model.OrderStatus;
import com.workshopnet.oil.OilJob;
import com.workshopnet.oil.OilSync;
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
 * Suspension (shock absorber) tester engine shared by the three suspension station apps.
 * <ul>
 *   <li><b>EUSAMA</b> (Beissbarth SA 640, Bosch SDL 430): the plate is shaken at ~25 Hz with a fixed stroke,
 *   the motor is switched off and the frequency runs down through the wheel resonance. The adhesion value
 *   is the minimum dynamic wheel contact force in % of the static wheel load. Left and right wheel are
 *   tested one after the other.</li>
 *   <li><b>LEHR</b> (MAHA MSD 3000): controlled sweep 10 → 5 Hz with both sides at the same time; the
 *   amplitude response gives the natural frequency and Lehr's damping ratio D.</li>
 * </ul>
 * Sequence per axle: drive on → weighing (hour-glass) → shaking → wheel(s) measured → drive off;
 * front axle, rear axle, result → StoreResult to the work order (DId family AWNTXSP).
 */
public class SuspensionCore {

    public static final String FAMILY = "AWNTXSP";
    public static final String DID = "AWNTXSP000";
    public static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    public enum Method { EUSAMA, LEHR }

    public enum Axle {
        FRONT("Front axle"), REAR("Rear axle");
        public final String label;
        Axle(String l) { label = l; }
    }

    public enum Side {
        LEFT("left", "L"), RIGHT("right", "R");
        public final String label, code;
        Side(String l, String c) { label = l; code = c; }
    }

    public enum Phase { IDLE, DRIVE_ON, WEIGHING, SPIN_UP, MEASURING, AXLE_DONE, RESULT }

    /** One point of the measured response: frequency [Hz] and value (adhesion % or amplitude mm). */
    public record Point(double f, double v) {}

    /** Result of one wheel. */
    public record WheelResult(Axle axle, Side side, double weightKg, double adhesion, double resonanceHz, double damping,
                              double amplitudeMm, List<Point> curve) {}

    public record AxleResult(Axle axle, WheelResult left, WheelResult right) {
        public double weightKg() { return left.weightKg() + right.weightKg(); }
        public double diff(Method m) {
            double a = m == Method.EUSAMA ? left.adhesion() : left.damping(), b = m == Method.EUSAMA ? right.adhesion() : right.damping();
            double mx = Math.max(a, b);
            return mx <= 0 ? 0 : Math.abs(a - b) / mx * 100;
        }
    }

    public record Technician(String name, String role) {}

    /** EUSAMA: ≥ 40 % good, 20–39 % sufficient, < 20 % poor; difference on one axle ≤ 20 %. */
    public static final double EUSAMA_GOOD = 40, EUSAMA_MIN = 20, DIFF_LIMIT = 20;
    /** Lehr's damping ratio: ≥ 0.10 OK, 0.08–0.10 borderline (warning), < 0.08 failed; difference ≤ 25 %. */
    public static final double LEHR_MIN = 0.10, LEHR_WARN = 0.08, LEHR_DIFF_LIMIT = 25;

    // ------------------------------------------------------------------ state

    public final String model;
    public final Method method;
    public final double startHz, endHz;
    public final OilSync sync;
    public final ObservableList<OilJob> jobs = FXCollections.observableArrayList();
    public final ObservableList<AxleResult> results = FXCollections.observableArrayList();
    public final List<Technician> technicians = List.of(new Technician("Max Mustermann", "Master technician"),
            new Technician("Tobias Reiter", "Technician"), new Technician("Ayse Demir", "Technician"),
            new Technician("Jan Kowalski", "Technician"), new Technician("Ivan Petrenko", "Technician"));
    public final BooleanProperty online = new SimpleBooleanProperty(false);
    public final StringProperty status = new SimpleStringProperty("Connecting…");
    public final ObjectProperty<OilJob> job = new SimpleObjectProperty<>();
    public final ObjectProperty<Dossier> dossier = new SimpleObjectProperty<>();
    public final ObjectProperty<Technician> technician = new SimpleObjectProperty<>();
    /** True while a test without work order is set up or running. */
    public final BooleanProperty withoutOrder = new SimpleBooleanProperty(false);

    public final ObjectProperty<Phase> phase = new SimpleObjectProperty<>(Phase.IDLE);
    public final ObjectProperty<Axle> axle = new SimpleObjectProperty<>(Axle.FRONT);
    /** Wheel being shaken (EUSAMA); null while both sides run (LEHR) or nothing runs. */
    public final ObjectProperty<Side> side = new SimpleObjectProperty<>();
    public final DoubleProperty weightL = new SimpleDoubleProperty(), weightR = new SimpleDoubleProperty();
    public final DoubleProperty frequency = new SimpleDoubleProperty();
    /** Live value per side: adhesion % (EUSAMA) or amplitude mm (LEHR). */
    public final DoubleProperty liveL = new SimpleDoubleProperty(), liveR = new SimpleDoubleProperty();
    /** Running minimum adhesion (EUSAMA) or maximum amplitude (LEHR) of the running measurement. */
    public final DoubleProperty peakL = new SimpleDoubleProperty(), peakR = new SimpleDoubleProperty();
    /** Dynamic wheel force for the live oscillation display [N]. */
    public final DoubleProperty forceL = new SimpleDoubleProperty(), forceR = new SimpleDoubleProperty();
    /** Hour-glass 0..1 while weighing. */
    public final DoubleProperty hourglass = new SimpleDoubleProperty();
    public final StringProperty prompt = new SimpleStringProperty("Select a work order and drive onto the plates");
    public final IntegerProperty tick = new SimpleIntegerProperty();
    public final DoubleProperty speed = new SimpleDoubleProperty(1.5);
    /** Response curves of the running axle (frequency → value) per side. */
    public final List<Point> curveL = new ArrayList<>(), curveR = new ArrayList<>();
    /** Live scope trace: {t, static force L, dynamic amplitude L, static force R, dynamic amplitude R} [N]. */
    public final List<double[]> scope = new ArrayList<>();

    private final Preferences prefs;
    private final ScheduledExecutorService bg = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "susp-netman");
        t.setDaemon(true);
        return t;
    });
    private Consumer<String> notifier = s -> { };
    private AnimationTimer timer;
    private double phaseTime, t, plateAngle;
    private LocalDateTime started;
    private WheelResult pendingLeft;

    // vehicle profile: per axle {weightL, weightR}; per wheel {adhesion, resonance, damping, natural frequency}
    private double frontLoad = 870, rearLoad = 610;
    private final Map<String, double[]> wheel = new HashMap<>();

    public SuspensionCore(String model, Method method, String host, int port, String dLoc, String prefsNode) {
        this.model = model;
        this.method = method;
        this.startHz = method == Method.EUSAMA ? 25 : 10;
        this.endHz = method == Method.EUSAMA ? 3 : 5;
        this.sync = new OilSync(host, port, dLoc, FAMILY, DID);
        this.prefs = Preferences.userRoot().node(prefsNode + "/" + dLoc);
        speed.set(prefs.getDouble("speed", 1.5));
        String tech = prefs.get("technician", technicians.getFirst().name());
        technician.set(technicians.stream().filter(x -> x.name().equals(tech)).findFirst().orElse(technicians.getFirst()));
        technician.addListener((o, a, b) -> { if (b != null) prefs.put("technician", b.name()); });
        speed.addListener((o, a, b) -> prefs.putDouble("speed", b.doubleValue()));
        buildProfile(new Random());
    }

    public void setNotifier(Consumer<String> n) { notifier = n; }

    public boolean simultaneous() { return method == Method.LEHR; }

    // ------------------------------------------------------------------ NETMAN

    public void start() {
        bg.scheduleWithFixedDelay(this::refresh, 0, 10, TimeUnit.SECONDS);
        bg.scheduleWithFixedDelay(() -> sync.heartbeat(model + (job.get() != null && phase.get() != Phase.IDLE ? " · testing " + job.get().orderNo() : " · ready")),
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
                status.set("NETMAN " + sync.endpoint() + " · " + list.stream().filter(j -> j.state() == OilJob.State.NEW).count() + " open test(s)");
            });
        } catch (Exception e) {
            Platform.runLater(() -> {
                online.set(false);
                status.set("NETMAN offline (" + sync.endpoint() + ")");
            });
        }
    }

    /** Selects a work order and loads the vehicle data (weights) in the background. */
    public boolean select(OilJob j) {
        if (running()) {
            notifier.accept("Finish or cancel the running test first.");
            return false;
        }
        if (j.state() == OilJob.State.TAKEN) {
            notifier.accept("Order " + j.orderNo() + " is already on " + j.takenBy());
            return false;
        }
        if (j.state() == OilJob.State.DONE) {
            notifier.accept("Suspension test of order " + j.orderNo() + " is already done.");
            return false;
        }
        resetTest();
        withoutOrder.set(false);
        job.set(j);
        dossier.set(null);
        bg.execute(() -> {
            Dossier d = null;
            try { d = sync.dossier(j.orderNo()); } catch (Exception ignored) { }
            Dossier fd = d;
            Platform.runLater(() -> {
                vehicleFrom(fd, j);
                dossier.set(fd);
                prompt.set("Drive the front axle straight onto the test plates");
            });
        });
        return true;
    }

    /** Test without a work order (result is not sent to the DMS). */
    public void manual() {
        if (running()) return;
        resetTest();
        job.set(null);
        dossier.set(null);
        withoutOrder.set(true);
        buildProfile(new Random());
        prompt.set("Test without work order — drive the front axle onto the test plates");
    }

    public boolean running() {
        Phase p = phase.get();
        return p == Phase.WEIGHING || p == Phase.SPIN_UP || p == Phase.MEASURING;
    }

    private void vehicleFrom(Dossier d, OilJob j) {
        double kerb = 1450;
        if (d != null && d.v("curb_weight") != null) {
            try { kerb = Double.parseDouble(d.v("curb_weight").replaceAll("[^0-9.]", "")); } catch (Exception ignored) { }
        }
        String body = d == null ? "" : Objects.toString(d.v("body"), "");
        String drive = d == null ? "" : Objects.toString(d.v("drive"), "");
        double front = body.contains("Van") ? 0.52 : drive.startsWith("Rear") ? 0.52 : 0.6;
        kerb += 80;
        frontLoad = kerb * front;
        rearLoad = kerb - frontLoad;
        buildProfile(seeded(j.orderNo() + "/" + j.position()));
    }

    private static Random seeded(String key) {
        long h = 1125899906842597L;
        for (char ch : key.toCharArray()) h = 31 * h + ch;
        h ^= h >>> 33; h *= 0xff51afd7ed558ccdL; h ^= h >>> 33; h *= 0xc4ceb9fe1a85ec53L; h ^= h >>> 33;
        return new Random(h);
    }

    private void buildProfile(Random r) {
        wheel.clear();
        for (Axle a : Axle.values()) {
            double base = a == Axle.FRONT ? 58 + r.nextDouble() * 22 : 52 + r.nextDouble() * 22;
            for (Side s : Side.values()) {
                double adh = base + (r.nextDouble() - 0.5) * 10;
                if (r.nextDouble() < 0.08) adh = 12 + r.nextDouble() * 22;      // worn shock absorber
                adh = Math.max(5, Math.min(92, adh));
                double res = 13 + r.nextDouble() * 4;                              // wheel hop resonance [Hz]
                double damp = Math.max(0.04, 0.03 + adh / 100 * 0.32 + (r.nextDouble() - 0.5) * 0.03); // Lehr D
                double fn = 6.6 + r.nextDouble() * 1.8;                            // body/axle natural frequency [Hz]
                wheel.put(a.name() + s.name(), new double[]{adh, res, damp, fn});
            }
        }
        double split = 0.49 + r.nextDouble() * 0.02;
        wheel.put("SPLIT", new double[]{split});
    }

    private double[] w(Axle a, Side s) { return wheel.get(a.name() + s.name()); }

    private double axleLoad(Axle a) { return a == Axle.FRONT ? frontLoad : rearLoad; }

    private double sideLoad(Axle a, Side s) {
        double split = wheel.get("SPLIT")[0];
        return axleLoad(a) * (s == Side.LEFT ? split : 1 - split);
    }

    /** Relative contact force (EUSAMA) at frequency f: dips to the adhesion value at the wheel resonance. */
    private double adhesionAt(double[] p, double f) {
        double dip = (1 - p[0] / 100) * Math.exp(-Math.pow((f - p[1]) / 2.4, 2));
        double hi = 0.04 * Math.max(0, (f - 18) / 7);
        return Math.max(0.02, 1 - dip - hi) * 100;
    }

    /** Plate/axle amplitude (LEHR) at frequency f [mm] for a 3 mm excitation stroke. */
    private double amplitudeAt(double[] p, double f) {
        double rr = f / p[3], d = p[2];
        return 3.0 / Math.sqrt(Math.pow(1 - rr * rr, 2) + Math.pow(2 * d * rr, 2));
    }

    // ------------------------------------------------------------------ operator actions

    /** Vehicle drives onto the plates (remote control / automatic detection). */
    public void driveOn() {
        Phase p = phase.get();
        if (p != Phase.IDLE && p != Phase.DRIVE_ON && p != Phase.AXLE_DONE) return;
        if (p == Phase.AXLE_DONE) {
            if (results.size() >= 2) return;
            axle.set(Axle.REAR);
        }
        if (job.get() != null && !claim()) return;
        if (started == null) started = LocalDateTime.now();
        curveL.clear();
        curveR.clear();
        scope.clear();
        pendingLeft = null;
        peakL.set(0);
        peakR.set(0);
        liveL.set(0);
        liveR.set(0);
        side.set(null);
        phaseTime = 0;
        phase.set(Phase.WEIGHING);
        prompt.set(axle.get().label + " on the plates — weighing, keep the vehicle still (no brake, gear in neutral)");
    }

    /** Repeats the measurement of the current axle. */
    public void repeatAxle() {
        if (running() || results.isEmpty()) return;
        AxleResult last = results.getLast();
        results.removeLast();
        axle.set(last.axle());
        phase.set(Phase.DRIVE_ON);
        driveOn();
    }

    /** Continues: drive-on of the next axle or the result. */
    public void next() {
        Phase p = phase.get();
        if (p == Phase.IDLE || p == Phase.DRIVE_ON) { driveOn(); return; }
        if (p == Phase.AXLE_DONE) {
            if (results.size() >= 2) {
                phase.set(Phase.RESULT);
                prompt.set(passed() ? "Suspension test passed — send the protocol to the DMS" : "Suspension test NOT passed — send the protocol to the DMS");
            } else driveOn();
        }
    }

    public void cancel() {
        OilJob j = job.get();
        if (j != null && j.state() == OilJob.State.MINE && results.isEmpty()) bg.execute(() -> { sync.release(j, OrderStatus.NEW); refresh(); });
        resetTest();
        withoutOrder.set(false);
        job.set(null);
        dossier.set(null);
        prompt.set("Test cancelled — select a work order");
    }

    private void resetTest() {
        results.clear();
        curveL.clear();
        curveR.clear();
        scope.clear();
        axle.set(Axle.FRONT);
        side.set(null);
        phase.set(Phase.IDLE);
        weightL.set(0);
        weightR.set(0);
        frequency.set(0);
        liveL.set(0);
        liveR.set(0);
        peakL.set(0);
        peakR.set(0);
        forceL.set(0);
        forceR.set(0);
        hourglass.set(0);
        started = null;
        pendingLeft = null;
    }

    private boolean claim() {
        OilJob j = job.get();
        if (j.state() == OilJob.State.MINE) return true;
        OilSync.Claim c = sync.claim(j);
        if (c.state() == OilSync.ClaimState.REJECTED) {
            notifier.accept("Order " + j.orderNo() + " is already on " + (c.takenBy() == null ? "another tester" : c.takenBy()));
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

    // ------------------------------------------------------------------ simulation

    private void startTimer() {
        timer = new AnimationTimer() {
            long last;

            @Override
            public void handle(long now) {
                if (last == 0) { last = now; return; }
                double dt = Math.min(0.1, (now - last) / 1e9) * speed.get();
                last = now;
                step(dt);
            }
        };
        timer.start();
    }

    private void step(double dt) {
        t += dt;
        phaseTime += dt;
        Phase p = phase.get();
        Axle a = axle.get();
        switch (p) {
            case WEIGHING -> {
                double k = Math.min(1, dt * 4);
                weightL.set(weightL.get() + (sideLoad(a, Side.LEFT) - weightL.get()) * k + (Math.random() - 0.5) * 2);
                weightR.set(weightR.get() + (sideLoad(a, Side.RIGHT) - weightR.get()) * k + (Math.random() - 0.5) * 2);
                hourglass.set(Math.min(1, phaseTime / 3.0));
                if (phaseTime >= 3.0) {
                    weightL.set(sideLoad(a, Side.LEFT));
                    weightR.set(sideLoad(a, Side.RIGHT));
                    side.set(simultaneous() ? null : Side.LEFT);
                    phaseTime = 0;
                    phase.set(Phase.SPIN_UP);
                    prompt.set(simultaneous() ? "Both plates running up to " + f0(startHz) + " Hz…"
                            : "Shaker plate " + Side.LEFT.label + " running up to " + f0(startHz) + " Hz…");
                }
            }
            case SPIN_UP -> {
                frequency.set(Math.min(startHz, frequency.get() + dt * startHz / 1.4));
                oscillate(dt, a);
                if (frequency.get() >= startHz) {
                    phaseTime = 0;
                    phase.set(Phase.MEASURING);
                    prompt.set(method == Method.EUSAMA ? "Motor off — frequency runs down through the wheel resonance (" + sideText() + ")"
                            : "Controlled sweep " + f0(startHz) + " → " + f0(endHz) + " Hz, both sides measured simultaneously");
                }
            }
            case MEASURING -> {
                double f = method == Method.EUSAMA ? Math.max(endHz, startHz * Math.exp(-phaseTime / 2.6))
                        : Math.max(endHz, startHz - (startHz - endHz) * phaseTime / 7.0);
                frequency.set(f);
                oscillate(dt, a);
                record(a, f);
                if (f <= endHz + 1e-6) finishWheel(a);
            }
            default -> {
                frequency.set(Math.max(0, frequency.get() - dt * 30));
                forceL.set(weightL.get() * 9.81);
                forceR.set(weightR.get() * 9.81);
            }
        }
        if (scope.size() > 400) scope.subList(0, scope.size() - 400).clear();
        tick.set(tick.get() + 1);
    }

    private String sideText() { return side.get() == null ? "both sides" : side.get().label + " wheel"; }

    private void oscillate(double dt, Axle a) {
        double f = frequency.get();
        plateAngle += 2 * Math.PI * Math.min(f, 2.5) * dt / Math.max(1, speed.get());
        double[] e = new double[5];
        e[0] = t;
        for (Side s : Side.values()) {
            boolean active = simultaneous() || side.get() == s;
            double st = (s == Side.LEFT ? weightL : weightR).get() * 9.81;
            double rel = method == Method.EUSAMA ? adhesionAt(w(a, s), Math.max(f, 0.1)) / 100 : 1 - Math.min(0.6, amplitudeAt(w(a, s), Math.max(f, 0.1)) / 30);
            double amp = active ? st * (1 - rel) * Math.min(1, f / 4) : 0;
            (s == Side.LEFT ? forceL : forceR).set(st + amp * Math.sin(plateAngle + (s == Side.RIGHT ? 0.6 : 0)));
            e[s == Side.LEFT ? 1 : 3] = st;
            e[s == Side.LEFT ? 2 : 4] = amp;
        }
        scope.add(e);
    }

    private void record(Axle a, double f) {
        for (Side s : Side.values()) {
            if (!simultaneous() && side.get() != s) continue;
            double v = method == Method.EUSAMA ? adhesionAt(w(a, s), f) + (Math.random() - 0.5) * 0.6 : amplitudeAt(w(a, s), f) * (1 + (Math.random() - 0.5) * 0.01);
            (s == Side.LEFT ? liveL : liveR).set(v);
            DoubleProperty peak = s == Side.LEFT ? peakL : peakR;
            List<Point> c = s == Side.LEFT ? curveL : curveR;
            if (c.isEmpty()) peak.set(v);
            else peak.set(method == Method.EUSAMA ? Math.min(peak.get(), v) : Math.max(peak.get(), v));
            c.add(new Point(f, v));
        }
    }

    private void finishWheel(Axle a) {
        if (simultaneous()) {
            results.add(new AxleResult(a, wheelResult(a, Side.LEFT), wheelResult(a, Side.RIGHT)));
            axleDone(a);
            return;
        }
        Side s = side.get();
        if (s == Side.LEFT) {
            pendingLeft = wheelResult(a, Side.LEFT);
            side.set(Side.RIGHT);
            phaseTime = 0;
            frequency.set(0);
            phase.set(Phase.SPIN_UP);
            prompt.set("Left wheel: " + f0(pendingLeft.adhesion()) + " % — shaker plate right running up…");
        } else {
            results.add(new AxleResult(a, pendingLeft, wheelResult(a, Side.RIGHT)));
            pendingLeft = null;
            axleDone(a);
        }
    }

    private void axleDone(Axle a) {
        side.set(null);
        phaseTime = 0;
        phase.set(Phase.AXLE_DONE);
        AxleResult r = results.getLast();
        String v = method == Method.EUSAMA ? "L " + f0(r.left().adhesion()) + " % · R " + f0(r.right().adhesion()) + " %"
                : "D L " + f2(r.left().damping()) + " · R " + f2(r.right().damping());
        prompt.set(a.label + " done (" + v + ") — " + (results.size() >= 2 ? "drive off and continue to the result" : "drive off and drive on with the rear axle"));
    }

    private WheelResult wheelResult(Axle a, Side s) {
        List<Point> c = new ArrayList<>(s == Side.LEFT ? curveL : curveR);
        double[] p = w(a, s);
        double weight = s == Side.LEFT ? weightL.get() : weightR.get();
        if (method == Method.EUSAMA) {
            Point min = c.stream().min(Comparator.comparingDouble(Point::v)).orElse(new Point(p[1], p[0]));
            return new WheelResult(a, s, weight, min.v(), min.f(), p[2], 0, c);
        }
        Point max = c.stream().max(Comparator.comparingDouble(Point::v)).orElse(new Point(p[3], 3));
        // Lehr's damping ratio from the resonance magnification: Amax / A0 ≈ 1 / (2 D)
        double d = Math.max(0.02, 3.0 / max.v() / 2 * (1 + (Math.random() - 0.5) * 0.02));
        return new WheelResult(a, s, weight, 0, max.f(), d, max.v(), c);
    }

    // ------------------------------------------------------------------ evaluation

    public enum Grade { GOOD, SUFFICIENT, POOR }

    public Grade grade(WheelResult w) {
        if (method == Method.EUSAMA) return w.adhesion() >= EUSAMA_GOOD ? Grade.GOOD : w.adhesion() >= EUSAMA_MIN ? Grade.SUFFICIENT : Grade.POOR;
        return w.damping() >= LEHR_MIN ? Grade.GOOD : w.damping() >= LEHR_WARN ? Grade.SUFFICIENT : Grade.POOR;
    }

    public double diffLimit() { return method == Method.EUSAMA ? DIFF_LIMIT : LEHR_DIFF_LIMIT; }

    public boolean axleOk(AxleResult r) {
        return grade(r.left()) != Grade.POOR && grade(r.right()) != Grade.POOR && r.diff(method) <= diffLimit();
    }

    public boolean passed() {
        if (results.size() < 2) return false;
        return results.stream().allMatch(this::axleOk);
    }

    public Optional<AxleResult> result(Axle a) { return results.stream().filter(r -> r.axle() == a).findFirst(); }

    public double totalWeightKg() { return results.stream().mapToDouble(AxleResult::weightKg).sum(); }

    /** Sends the test to the work order (closes the position). */
    public void post(Runnable after) {
        OilJob j = job.get();
        boolean ok = passed();
        if (j == null) {
            notifier.accept("Suspension test finished (" + (ok ? "OK" : "NOT OK") + ") — test without work order, nothing sent to the DMS");
            resetTest();
            withoutOrder.set(false);
            prompt.set("Select a work order and drive onto the plates");
            if (after != null) after.run();
            return;
        }
        String xml = payload(ok);
        bg.execute(() -> {
            try {
                sync.storeResult(j, ok, xml);
                Platform.runLater(() -> notifier.accept("Suspension test of order " + j.orderNo() + " sent to the DMS (" + (ok ? "OK" : "NOT OK") + ")"));
            } catch (Exception e) {
                Platform.runLater(() -> notifier.accept("NETMAN: " + e.getMessage()));
            }
            refresh();
            Platform.runLater(() -> {
                resetTest();
                job.set(null);
                dossier.set(null);
                prompt.set("Select a work order and drive onto the plates");
                if (after != null) after.run();
            });
        });
    }

    String payload(boolean ok) {
        Dossier d = dossier.get();
        OilJob j = job.get();
        String spec = d == null ? Objects.toString(j.model(), "") : (Objects.toString(d.v("make"), "") + " " + Objects.toString(d.v("variant"), "")).trim();
        LocalDateTime fin = LocalDateTime.now();
        StringBuilder x = new StringBuilder();
        x.append("<MEASUREMENTS TECHNICIAN=\"").append(esc(technician.get() == null ? "" : technician.get().name())).append("\" STATION=\"").append(sync.dLoc())
                .append("\" MODEL=\"").append(esc(model)).append("\" WORKSHOP=\"WorkshopNet Service Center\" SPEC=\"").append(esc(spec))
                .append("\" STARTED=\"").append((started == null ? fin : started).format(TS)).append("\" FINISHED=\"").append(fin.format(TS)).append("\">");
        for (AxleResult r : results) {
            String g = r.axle().label;
            m(x, g, "Axle weight", f0(r.weightKg()), f0(r.weightKg()), "0", "2500", "kg", true);
            for (WheelResult w : List.of(r.left(), r.right())) {
                String s = w.side().label;
                m(x, g, "Wheel load " + s, f0(w.weightKg()), f0(w.weightKg()), "0", "1250", "kg", true);
                if (method == Method.EUSAMA) {
                    // BEFORE: contact force at the start of the run-down (excitation frequency), AFTER: minimum at resonance
                    String start = w.curve().isEmpty() ? f0(w.adhesion()) : f0(w.curve().getFirst().v());
                    m(x, g, "Adhesion (EUSAMA) " + s, start, f0(w.adhesion()), f0(EUSAMA_MIN), "100", "%", grade(w) != Grade.POOR);
                    m(x, g, "Resonance frequency " + s, f1(startHz), f1(w.resonanceHz()), "10.0", "20.0", "Hz", true);
                } else {
                    String start = w.curve().isEmpty() ? f1(w.amplitudeMm()) : f1(w.curve().getFirst().v());
                    m(x, g, "Damping ratio (Lehr) " + s, f2(w.damping()), f2(w.damping()), f2(LEHR_MIN), "0.50", "D", grade(w) != Grade.POOR);
                    m(x, g, "Natural frequency " + s, f1(startHz), f1(w.resonanceHz()), f1(endHz), f1(startHz), "Hz", true);
                    m(x, g, "Max. amplitude " + s, start, f1(w.amplitudeMm()), "0.0", "15.0", "mm", true);
                }
            }
            m(x, g, "Difference left/right", f0(r.diff(method)), f0(r.diff(method)), "0", f0(diffLimit()), "%", r.diff(method) <= diffLimit());
        }
        m(x, "Vehicle", "Test weight", f0(totalWeightKg()), f0(totalWeightKg()), "0", "3500", "kg", true);
        String meth = method == Method.EUSAMA ? "EUSAMA " + f0(startHz) + "→" + f0(endHz) + " Hz" : "Lehr damping, sweep " + f0(startHz) + "→" + f0(endHz) + " Hz";
        m(x, "Vehicle", "Test method", meth, meth, meth, meth, "method", true);
        m(x, "Vehicle", "Result", ok ? "OK" : "NOT OK", ok ? "OK" : "NOT OK", "OK", "OK", "verdict", ok);
        x.append("</MEASUREMENTS>");
        return x.toString();
    }

    private static void m(StringBuilder x, String g, String n, String before, String after, String min, String max, String unit, boolean ok) {
        com.workshopnet.protocol.Measurements.add(x, g, n, before, after, min, max, unit, ok);
    }

    public static String f2(double v) { return String.format(Locale.US, "%.2f", v); }

    public static String f1(double v) { return String.format(Locale.US, "%.1f", v); }

    public static String f0(double v) { return String.format(Locale.US, "%.0f", v); }

    static String esc(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;");
    }

    public void shutdown() {
        if (timer != null) timer.stop();
        sync.stop();
        bg.shutdownNow();
        sync.logout();
    }
}
