package com.workshopnet.brake;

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
 * Roller brake tester engine shared by both brake station apps: weighing, roller run-up,
 * rolling resistance, ovality (out-of-roundness), brake force build-up per wheel with slip
 * shut-off and peak hold, front axle → rear axle → parking brake, evaluation against limits
 * (difference, efficiency) and StoreResult to the work order (DId family AWNTXBR).
 */
public class BrakeCore {

    public static final String FAMILY = "AWNTXBR";
    public static final String DID = "AWNTXBR000";
    public static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final double G = 9.81;

    public enum Axle {
        FRONT("Front axle"), REAR("Rear axle"), PARKING("Parking brake");
        public final String label;
        Axle(String l) { label = l; }
    }

    public enum Phase { IDLE, DRIVE_ON, RUNUP, ROLLING, READY, BRAKING, PEAK, AXLE_DONE, RESULT }

    /** Measured values of one axle (or of the parking brake). */
    public record AxleResult(Axle axle, double weightL, double weightR, double rollL, double rollR, double ovalL, double ovalR,
                             double maxL, double maxR, double diff, double pedalN, boolean slip) {
        public double sum() { return maxL + maxR; }
    }

    /** Limits used for the evaluation (EU / German inspection practice for passenger cars). */
    public static final double DIFF_LIMIT = 25, DIFF_WARN = 20, SERVICE_MIN = 58, PARKING_MIN = 16, OVAL_LIMIT = 20, ROLL_LIMIT = 0.30;

    public record Technician(String name, String role) {}

    // ------------------------------------------------------------------ state

    public final String model;
    public final double testSpeed;
    public final double scaleKn;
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

    public final ObjectProperty<Phase> phase = new SimpleObjectProperty<>(Phase.IDLE);
    public final ObjectProperty<Axle> axle = new SimpleObjectProperty<>(Axle.FRONT);
    public final DoubleProperty forceL = new SimpleDoubleProperty(), forceR = new SimpleDoubleProperty();
    public final DoubleProperty maxL = new SimpleDoubleProperty(), maxR = new SimpleDoubleProperty();
    public final DoubleProperty rollL = new SimpleDoubleProperty(), rollR = new SimpleDoubleProperty();
    public final DoubleProperty ovalL = new SimpleDoubleProperty(), ovalR = new SimpleDoubleProperty();
    public final DoubleProperty weightL = new SimpleDoubleProperty(), weightR = new SimpleDoubleProperty();
    public final DoubleProperty diff = new SimpleDoubleProperty();
    public final DoubleProperty pedal = new SimpleDoubleProperty();
    public final DoubleProperty pedalN = new SimpleDoubleProperty();
    public final DoubleProperty rollerSpeed = new SimpleDoubleProperty();
    public final BooleanProperty slipL = new SimpleBooleanProperty(), slipR = new SimpleBooleanProperty();
    public final BooleanProperty autoPedal = new SimpleBooleanProperty(true);
    public final BooleanProperty fourWd = new SimpleBooleanProperty(false);
    public final StringProperty prompt = new SimpleStringProperty("Select a work order and drive onto the rollers");
    /** Increments on every simulation frame (for curves and dials). */
    public final IntegerProperty tick = new SimpleIntegerProperty();
    /** Brake force curve of the running axle: {t, L, R}. */
    public final List<double[]> curve = new ArrayList<>();
    public final DoubleProperty speed = new SimpleDoubleProperty(1.5);

    private final Preferences prefs;
    private final ScheduledExecutorService bg = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "brake-netman");
        t.setDaemon(true);
        return t;
    });
    private Consumer<String> notifier = s -> { };
    private AnimationTimer timer;
    private boolean pedalHeld;
    private double phaseTime, t;
    private LocalDateTime started;

    // vehicle / brake profile
    private double frontLoad = 870, rearLoad = 610, mu = 0.82;
    private final Map<Axle, double[]> profile = new EnumMap<>(Axle.class); // {imbalance, ovalL, ovalR, rollL, rollR, capacity}
    private double peakDiff;
    private double ovalTime;

    public BrakeCore(String model, String host, int port, String dLoc, String prefsNode, double testSpeed, double scaleKn) {
        this.model = model;
        this.testSpeed = testSpeed;
        this.scaleKn = scaleKn;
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

    /** Selects a job; loads vehicle data (weights) in the background. */
    public void select(OilJob j) {
        if (phase.get() != Phase.IDLE && phase.get() != Phase.RESULT) {
            notifier.accept("Finish or cancel the running test first.");
            return;
        }
        resetTest();
        job.set(j);
        dossier.set(null);
        bg.execute(() -> {
            Dossier d = null;
            try { d = sync.dossier(j.orderNo()); } catch (Exception ignored) { }
            Dossier fd = d;
            Platform.runLater(() -> {
                dossier.set(fd);
                vehicleFrom(fd, j);
                prompt.set("Drive the front axle onto the rollers, then press START");
            });
        });
    }

    private void vehicleFrom(Dossier d, OilJob j) {
        double kerb = 1450;
        if (d != null && d.v("curb_weight") != null) {
            try { kerb = Double.parseDouble(d.v("curb_weight").replaceAll("[^0-9.]", "")); } catch (Exception ignored) { }
        }
        String body = d == null ? "" : Objects.toString(d.v("body"), "");
        String drive = d == null ? "" : Objects.toString(d.v("drive"), "");
        double front = body.contains("Van") ? 0.52 : drive.startsWith("Rear") ? 0.52 : 0.6;
        kerb += 80; // driver
        frontLoad = kerb * front;
        rearLoad = kerb - frontLoad;
        fourWd.set(drive.startsWith("All"));
        buildProfile(new Random(Objects.hash(j.orderNo(), j.position())));
    }

    private void buildProfile(Random r) {
        mu = 0.78 + r.nextDouble() * 0.1;
        for (Axle a : Axle.values()) {
            double imb = r.nextDouble() < 0.1 ? 0.27 + r.nextDouble() * 0.15 : 0.02 + r.nextDouble() * 0.12;
            double oL = r.nextDouble() < 0.07 ? 18 + r.nextDouble() * 12 : 2 + r.nextDouble() * 8;
            double oR = 2 + r.nextDouble() * 8;
            double rL = 0.05 + r.nextDouble() * 0.12, rR = 0.05 + r.nextDouble() * 0.12;
            if (r.nextDouble() < 0.05) rL = 0.35 + r.nextDouble() * 0.2;
            double cap = a == Axle.PARKING ? (r.nextDouble() < 0.1 ? 0.35 : 0.75 + r.nextDouble() * 0.4) : 1.25 + r.nextDouble() * 0.3;
            profile.put(a, new double[]{r.nextBoolean() ? imb : -imb, oL, oR, rL, rR, cap});
        }
    }

    // ------------------------------------------------------------------ test sequence

    /** START: weigh the axle on the rollers, run up the motors, measure rolling resistance. */
    public void startAxle() {
        Phase p = phase.get();
        if (p != Phase.IDLE && p != Phase.AXLE_DONE) return;
        if (job.get() == null && p == Phase.IDLE) {
            notifier.accept("Testing without a work order — result is kept on this station.");
        }
        if (p == Phase.IDLE) {
            if (job.get() != null && !claim()) return;
            started = LocalDateTime.now();
            results.clear();
            axle.set(Axle.FRONT);
        }
        clearLive();
        phase.set(Phase.DRIVE_ON);
        phaseTime = 0;
        prompt.set("Weighing " + axle.get().label.toLowerCase(Locale.ROOT) + "…");
    }

    /** Pedal pressed (manual mode) — the brake force builds up while held. */
    public void pedal(boolean held) {
        pedalHeld = held;
        if (held && phase.get() == Phase.READY) phase.set(Phase.BRAKING);
    }

    /** Ends a braking run without wheel slip (manual store, e.g. vehicles with ABS / weak parking brake). */
    public void store() {
        if (phase.get() == Phase.BRAKING || (phase.get() == Phase.READY && (maxL.get() > 0.3 || maxR.get() > 0.3))) finishAxle(false);
    }

    /** Next step after an axle: rear axle, parking brake, then the evaluation. */
    public void next() {
        if (phase.get() != Phase.AXLE_DONE) return;
        Axle a = axle.get();
        if (a == Axle.FRONT) {
            axle.set(Axle.REAR);
            startAxle();
        } else if (a == Axle.REAR) {
            axle.set(Axle.PARKING);
            clearLive();
            phase.set(Phase.RUNUP);
            phaseTime = 0;
            prompt.set("Parking brake: rollers start — pull the handbrake slowly");
        } else {
            phase.set(Phase.RESULT);
            rollerSpeed.set(0);
            prompt.set(passed() ? "Test complete — PASSED" : "Test complete — NOT OK");
        }
    }

    /** Repeats the current axle. */
    public void repeat() {
        if (phase.get() == Phase.AXLE_DONE || phase.get() == Phase.PEAK) {
            results.removeIf(r -> r.axle() == axle.get());
            clearLive();
            phase.set(Phase.RUNUP);
            phaseTime = 0;
        }
    }

    public void cancel() {
        OilJob j = job.get();
        if (j != null && j.state() == OilJob.State.MINE && results.isEmpty()) bg.execute(() -> { sync.release(j, OrderStatus.NEW); refresh(); });
        resetTest();
        prompt.set("Test cancelled");
    }

    private void resetTest() {
        results.clear();
        clearLive();
        axle.set(Axle.FRONT);
        phase.set(Phase.IDLE);
        rollerSpeed.set(0);
    }

    private void clearLive() {
        forceL.set(0); forceR.set(0); maxL.set(0); maxR.set(0); diff.set(0); pedal.set(0); pedalN.set(0);
        ovalL.set(0); ovalR.set(0); slipL.set(false); slipR.set(false);
        curve.clear();
        t = 0;
        peakDiff = 0;
        ovalTime = 0;
        pedalHeld = false;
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
        Phase p = phase.get();
        Axle a = axle.get();
        double load = a == Axle.FRONT ? frontLoad : rearLoad;
        double[] pr = profile.get(a);
        phaseTime += dt;
        switch (p) {
            case DRIVE_ON -> {
                double w = load / 2 * Math.min(1, phaseTime / 0.8);
                weightL.set(w * (1 + pr[0] * 0.04));
                weightR.set(w * (1 - pr[0] * 0.04));
                if (phaseTime > 1.2) { phase.set(Phase.RUNUP); phaseTime = 0; prompt.set("Rollers starting — keep feet off the pedal"); }
            }
            case RUNUP -> {
                if (a == Axle.PARKING) { weightL.set(rearLoad / 2); weightR.set(rearLoad / 2); }
                rollerSpeed.set(Math.min(testSpeed, rollerSpeed.get() + testSpeed * dt / 1.2));
                if (rollerSpeed.get() >= testSpeed) { phase.set(Phase.ROLLING); phaseTime = 0; prompt.set("Measuring rolling resistance…"); }
            }
            case ROLLING -> {
                forceL.set(pr[3] * Math.min(1, phaseTime / 0.6) + noise(0.008));
                forceR.set(pr[4] * Math.min(1, phaseTime / 0.6) + noise(0.008));
                if (phaseTime > 1.5) {
                    rollL.set(pr[3]);
                    rollR.set(pr[4]);
                    phase.set(Phase.READY);
                    phaseTime = 0;
                    prompt.set(autoPedal.get() ? (a == Axle.PARKING ? "Pull the parking brake slowly until the wheels lock"
                            : "Press the brake pedal slowly — hold lightly for ovality, then up to the slip point")
                            : "Hold BRAKE PEDAL to build up brake force");
                    if (autoPedal.get()) phase.set(Phase.BRAKING);
                }
            }
            case READY, BRAKING -> braking(dt, a, load, pr);
            case PEAK -> {
                rollerSpeed.set(Math.max(0, rollerSpeed.get() - testSpeed * dt * 3));
                forceL.set(Math.max(0, forceL.get() - dt * 6));
                forceR.set(Math.max(0, forceR.get() - dt * 6));
                if (phaseTime > 3) {
                    phase.set(Phase.AXLE_DONE);
                    phaseTime = 0;
                    prompt.set(a == Axle.PARKING ? "Parking brake measured — NEXT shows the result" : a.label + " measured — NEXT for the " + (a == Axle.FRONT ? "rear axle" : "parking brake"));
                }
            }
            default -> { }
        }
        tick.set(tick.get() + 1);
    }

    private void braking(double dt, Axle a, double load, double[] pr) {
        t += dt;
        double grip = mu * load / 2 * G / 1000;             // kN per wheel until slip
        double gainStrong = grip * (a == Axle.PARKING ? pr[5] * 0.9 : pr[5]);
        double gL = pr[0] >= 0 ? gainStrong : gainStrong * (1 + pr[0]);
        double gR = pr[0] >= 0 ? gainStrong * (1 - pr[0]) : gainStrong;
        // pedal
        if (autoPedal.get()) {
            double target = t < 1.5 ? t / 1.5 * 0.22 : t < 4.5 ? 0.22 : 0.22 + (t - 4.5) * 0.17;
            pedal.set(Math.min(1, target));
        } else {
            pedal.set(Math.max(0, Math.min(1, pedal.get() + (pedalHeld ? 0.3 : -0.9) * dt)));
        }
        pedalN.set(pedal.get() * (a == Axle.PARKING ? 320 : 480));
        double ripple = Math.sin(t * 2 * Math.PI / 0.62);
        double ripR = Math.sin(t * 2 * Math.PI / 0.64 + 1.3);
        double fl = pr[3] + pedal.get() * gL * (1 + pr[1] / 200 * ripple) + noise(0.01);
        double fr = pr[4] + pedal.get() * gR * (1 + pr[2] / 200 * ripR) + noise(0.01);
        boolean sL = fl >= grip, sR = fr >= grip;
        forceL.set(Math.min(fl, grip));
        forceR.set(Math.min(fr, grip));
        if (forceL.get() > maxL.get()) maxL.set(forceL.get());
        if (forceR.get() > maxR.get()) maxR.set(forceR.get());
        double big = Math.max(forceL.get(), forceR.get());
        if (big > 0.6) {
            double d = Math.abs(forceL.get() - forceR.get()) / big * 100;
            peakDiff = Math.max(peakDiff, d * 0.6 + peakDiff * 0.4);
            diff.set(d);
        }
        // ovality: the force swing per wheel revolution is evaluated while the pedal is held lightly
        if (a != Axle.PARKING && pedal.get() > 0.12 && pedal.get() < 0.35) {
            ovalTime += dt;
            double k = Math.min(1, ovalTime / 1.2);
            ovalL.set(pr[1] * k * (1 + noise(0.03)));
            ovalR.set(pr[2] * k * (1 + noise(0.03)));
        }
        curve.add(new double[]{t, forceL.get(), forceR.get()});
        if (curve.size() > 4000) curve.removeFirst();
        if (sL || sR) {
            slipL.set(sL);
            slipR.set(sR);
            finishAxle(true);
        } else if (pedal.get() >= 1 && autoPedal.get()) {
            finishAxle(false);   // full pedal without slip (weak parking brake)
        }
    }

    private void finishAxle(boolean slip) {
        Axle a = axle.get();
        double d = Math.max(maxL.get(), maxR.get()) <= 0 ? 0 : Math.abs(maxL.get() - maxR.get()) / Math.max(maxL.get(), maxR.get()) * 100;
        diff.set(Math.max(d, Math.min(peakDiff, d + 4)));
        results.removeIf(r -> r.axle() == a);
        results.add(new AxleResult(a, weightL.get(), weightR.get(), rollL.get(), rollR.get(), a == Axle.PARKING ? 0 : ovalL.get(),
                a == Axle.PARKING ? 0 : ovalR.get(), maxL.get(), maxR.get(), diff.get(), pedalN.get(), slip));
        phase.set(Phase.PEAK);
        phaseTime = 0;
        pedal.set(0);
        prompt.set(slip ? "Slip detected — motors switched off · peak values held" : "Values stored");
    }

    private static double noise(double a) {
        return (Math.random() - 0.5) * 2 * a;
    }

    /** Brake force per wheel at which the current axle's wheels start to slip on the rollers (kN). */
    public double slipLimit() {
        double load = axle.get() == Axle.FRONT ? frontLoad : rearLoad;
        return mu * load / 2 * G / 1000;
    }

    // ------------------------------------------------------------------ evaluation

    public Optional<AxleResult> result(Axle a) {
        return results.stream().filter(r -> r.axle() == a).findFirst();
    }

    public double totalWeightKg() {
        double f = result(Axle.FRONT).map(r -> r.weightL() + r.weightR()).orElse(frontLoad);
        double r = result(Axle.REAR).map(x -> x.weightL() + x.weightR()).orElse(rearLoad);
        return f + r;
    }

    public double serviceEfficiency() {
        double sum = result(Axle.FRONT).map(AxleResult::sum).orElse(0.0) + result(Axle.REAR).map(AxleResult::sum).orElse(0.0);
        return sum * 1000 / (totalWeightKg() * G) * 100;
    }

    public double parkingEfficiency() {
        return result(Axle.PARKING).map(AxleResult::sum).orElse(0.0) * 1000 / (totalWeightKg() * G) * 100;
    }

    public boolean passed() {
        for (AxleResult r : results) {
            if (r.axle() != Axle.PARKING && r.diff() > DIFF_LIMIT) return false;
            if (Math.max(r.ovalL(), r.ovalR()) > OVAL_LIMIT) return false;
            if (Math.max(r.rollL(), r.rollR()) > ROLL_LIMIT) return false;
        }
        return serviceEfficiency() >= SERVICE_MIN && parkingEfficiency() >= PARKING_MIN;
    }

    /** Sends the test to the work order (closes the position). */
    public void post(Runnable after) {
        OilJob j = job.get();
        boolean ok = passed();
        if (j == null) {
            notifier.accept("Test finished (" + (ok ? "OK" : "NOT OK") + ") — no work order selected.");
            resetTest();
            if (after != null) after.run();
            return;
        }
        String xml = payload(ok);
        bg.execute(() -> {
            try {
                sync.storeResult(j, ok, xml);
                Platform.runLater(() -> notifier.accept("Brake test of order " + j.orderNo() + " sent to the DMS (" + (ok ? "OK" : "NOT OK") + ")"));
            } catch (Exception e) {
                Platform.runLater(() -> notifier.accept("NETMAN: " + e.getMessage()));
            }
            refresh();
            Platform.runLater(() -> {
                resetTest();
                job.set(null);
                dossier.set(null);
                prompt.set("Select a work order and drive onto the rollers");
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
            if (r.axle() != Axle.PARKING) {
                String w = f0(r.weightL() + r.weightR());
                m(x, g, "Axle weight", w, w, "0", "4000", "kg", true);
                m(x, g, "Rolling resistance left", f2(r.rollL()), f2(r.rollL()), "0.00", f2(ROLL_LIMIT), "kN", r.rollL() <= ROLL_LIMIT);
                m(x, g, "Rolling resistance right", f2(r.rollR()), f2(r.rollR()), "0.00", f2(ROLL_LIMIT), "kN", r.rollR() <= ROLL_LIMIT);
                m(x, g, "Ovality left", f0(r.ovalL()), f0(r.ovalL()), "0", f0(OVAL_LIMIT), "%", r.ovalL() <= OVAL_LIMIT);
                m(x, g, "Ovality right", f0(r.ovalR()), f0(r.ovalR()), "0", f0(OVAL_LIMIT), "%", r.ovalR() <= OVAL_LIMIT);
            }
            m(x, g, "Brake force left", f2(r.maxL()), f2(r.maxL()), "0.00", f2(scaleKn), "kN", true);
            m(x, g, "Brake force right", f2(r.maxR()), f2(r.maxR()), "0.00", f2(scaleKn), "kN", true);
            m(x, g, "Difference left/right", f0(r.diff()), f0(r.diff()), "0", f0(DIFF_LIMIT), "%", r.axle() == Axle.PARKING || r.diff() <= DIFF_LIMIT);
            String pedalMax = r.axle() == Axle.PARKING ? "400" : "500";
            m(x, g, r.axle() == Axle.PARKING ? "Lever force" : "Pedal force", f0(r.pedalN()), f0(r.pedalN()), "0", pedalMax, "N", r.pedalN() <= Double.parseDouble(pedalMax));
        }
        m(x, "Vehicle", "Test weight", f0(totalWeightKg()), f0(totalWeightKg()), "0", "3500", "kg", true);
        m(x, "Vehicle", "Service brake efficiency", f0(serviceEfficiency()), f0(serviceEfficiency()), f0(SERVICE_MIN), "100", "%", serviceEfficiency() >= SERVICE_MIN);
        m(x, "Vehicle", "Parking brake efficiency", f0(parkingEfficiency()), f0(parkingEfficiency()), f0(PARKING_MIN), "100", "%", parkingEfficiency() >= PARKING_MIN);
        String sp = String.format(Locale.US, "%.1f", testSpeed);
        m(x, "Vehicle", "Test speed", sp, sp, sp, sp, "km/h", true);
        x.append("</MEASUREMENTS>");
        return x.toString();
    }

    private static void m(StringBuilder x, String g, String n, String before, String after, String min, String max, String unit, boolean ok) {
        com.workshopnet.protocol.Measurements.add(x, g, n, before, after, min, max, unit, ok);
    }

    public static String f2(double v) { return String.format(Locale.US, "%.2f", v); }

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
