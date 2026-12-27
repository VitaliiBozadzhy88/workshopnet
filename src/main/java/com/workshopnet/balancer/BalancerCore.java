package com.workshopnet.balancer;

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
 * Wheel balancer engine shared by the three balancer station apps. Per wheel (FL, FR, RL, RR):
 * rim data (gauge arm / sonar / vision) → measuring spin → weights in the correction positions
 * (automatic stop in position or turning the wheel by hand, laser / pointer at the weight position) →
 * check spin → next wheel → result → StoreResult to the work order (DId family AWNTXWB).
 * <ul>
 *   <li>{@link Mode#DYNAMIC}: classic two-plane balancing, residual ≤ 5 g per plane.</li>
 *   <li>{@link Mode#ONE_PLANE}: one weight when the couple imbalance is small (Beissbarth One Plane Balancing).</li>
 *   <li>{@link Mode#SMART}: static / couple thresholds instead of per-plane limits, fewer and smaller weights (Hunter SmartWeight).</li>
 * </ul>
 */
public class BalancerCore {

    public static final String FAMILY = "AWNTXWB";
    public static final String DID = "AWNTXWB000";
    public static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    /** Residual limit per plane [g] (classic), static / couple limits [g] (SmartWeight), weight increment [g]. */
    public static final double PLANE_LIMIT = 5, STATIC_LIMIT = 7, COUPLE_LIMIT = 20, STEP_G = 5, POS_TOL = 3;

    public enum Mode { DYNAMIC, ONE_PLANE, SMART }

    public enum Wheel {
        FL("Front left"), FR("Front right"), RL("Rear left"), RR("Rear right");
        public final String label;
        Wheel(String l) { label = l; }
    }

    public enum Phase { IDLE, DATA, READY, SPINNING, WEIGHTS, CHECKED, RESULT }

    public enum WeightType {
        CLIP("Clip-on / clip-on"), ALU2("Adhesive / adhesive (ALU 2)"), ALU3("Clip-on inner / adhesive outer (ALU 3)");
        public final String label;
        WeightType(String l) { label = l; }
    }

    /** One correction weight: plane (0 inner, 1 outer, 2 centre / behind the spokes), mass [g], angle on the rim [°], placed? */
    public static final class Weight {
        public final int plane;
        public final double grams, angle;
        public boolean placed;
        public double placedAt;
        Weight(int plane, double grams, double angle) { this.plane = plane; this.grams = grams; this.angle = angle; }
    }

    public record WheelResult(Wheel wheel, double diameter, double width, double offset, WeightType type,
                              double inBefore, double outBefore, double staticBefore, double coupleBefore,
                              double inAfter, double outAfter, double staticAfter, double coupleAfter,
                              double weightsGrams, int weightCount, double classicGrams) {}

    public record Technician(String name, String role) {}

    // ------------------------------------------------------------------ state

    public final String model;
    public final Mode mode;
    public final boolean autoData;
    public final OilSync sync;
    public final ObservableList<OilJob> jobs = FXCollections.observableArrayList();
    public final ObservableList<WheelResult> results = FXCollections.observableArrayList();
    public final List<Technician> technicians = List.of(new Technician("Max Mustermann", "Master technician"),
            new Technician("Tobias Reiter", "Technician"), new Technician("Ayse Demir", "Technician"),
            new Technician("Jan Kowalski", "Technician"), new Technician("Ivan Petrenko", "Technician"));
    public final BooleanProperty online = new SimpleBooleanProperty(false);
    public final StringProperty status = new SimpleStringProperty("Connecting…");
    public final ObjectProperty<OilJob> job = new SimpleObjectProperty<>();
    public final ObjectProperty<Dossier> dossier = new SimpleObjectProperty<>();
    public final ObjectProperty<Technician> technician = new SimpleObjectProperty<>();
    public final BooleanProperty withoutOrder = new SimpleBooleanProperty(false);

    public final ObjectProperty<Phase> phase = new SimpleObjectProperty<>(Phase.IDLE);
    public final ObjectProperty<Wheel> wheel = new SimpleObjectProperty<>(Wheel.FL);
    public final ObjectProperty<WeightType> weightType = new SimpleObjectProperty<>(WeightType.ALU2);
    public final DoubleProperty diameter = new SimpleDoubleProperty(16), width = new SimpleDoubleProperty(6.5), offset = new SimpleDoubleProperty(120);
    /** Shaft speed [rpm] and wheel angle [°] (0 = correction position at 12 o'clock / laser line). */
    public final DoubleProperty rpm = new SimpleDoubleProperty(), angle = new SimpleDoubleProperty();
    /** Displayed imbalance [g] per plane and angles [°]; static / couple [g]. */
    public final DoubleProperty inner = new SimpleDoubleProperty(), outer = new SimpleDoubleProperty();
    public final DoubleProperty innerAngle = new SimpleDoubleProperty(), outerAngle = new SimpleDoubleProperty();
    public final DoubleProperty staticG = new SimpleDoubleProperty(), coupleG = new SimpleDoubleProperty();
    public final BooleanProperty checkSpin = new SimpleBooleanProperty(false);
    public final ObservableList<Weight> weights = FXCollections.observableArrayList();
    public final StringProperty prompt = new SimpleStringProperty("Select a work order and clamp the first wheel");
    public final IntegerProperty tick = new SimpleIntegerProperty();
    public final DoubleProperty speed = new SimpleDoubleProperty(1.0);

    private final Preferences prefs;
    private final ScheduledExecutorService bg = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "wb-netman");
        t.setDaemon(true);
        return t;
    });
    private Consumer<String> notifier = s -> { };
    private AnimationTimer timer;
    private LocalDateTime started;
    private double spinTime, targetAngle = Double.NaN;
    private final Map<Wheel, double[]> profile = new EnumMap<>(Wheel.class); // {in g, in °, out g, out °}
    /** Current imbalance vectors of the clamped wheel: {x, y} per plane [g]. */
    private double[] uIn = new double[2], uOut = new double[2];
    private double[] firstSpin;
    private Random noise = new Random();

    public BalancerCore(String model, Mode mode, boolean autoData, String host, int port, String dLoc, String prefsNode) {
        this.model = model;
        this.mode = mode;
        this.autoData = autoData;
        this.sync = new OilSync(host, port, dLoc, FAMILY, DID);
        this.prefs = Preferences.userRoot().node(prefsNode + "/" + dLoc);
        speed.set(prefs.getDouble("speed", 1.0));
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
        bg.scheduleWithFixedDelay(() -> sync.heartbeat(model + (job.get() != null && phase.get() != Phase.IDLE ? " · balancing " + job.get().orderNo() : " · ready")),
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

    public boolean select(OilJob j) {
        if (phase.get() == Phase.SPINNING) return false;
        if (j.state() == OilJob.State.TAKEN) {
            notifier.accept("Order " + j.orderNo() + " is already on " + j.takenBy());
            return false;
        }
        if (j.state() == OilJob.State.DONE) {
            notifier.accept("Wheel balancing of order " + j.orderNo() + " is already done.");
            return false;
        }
        resetTest();
        withoutOrder.set(false);
        job.set(j);
        dossier.set(null);
        buildProfile(seeded(j.orderNo() + "/" + j.position()));
        bg.execute(() -> {
            Dossier d = null;
            try { d = sync.dossier(j.orderNo()); } catch (Exception ignored) { }
            Dossier fd = d;
            Platform.runLater(() -> { dossier.set(fd); tyreFrom(fd); clampWheel(Wheel.FL); });
        });
        return true;
    }

    public void manual() {
        if (phase.get() == Phase.SPINNING) return;
        resetTest();
        job.set(null);
        dossier.set(null);
        withoutOrder.set(true);
        buildProfile(new Random());
        clampWheel(Wheel.FL);
    }

    /** Rim size from the tyre size in the vehicle data, e.g. "205/55 R16". */
    private void tyreFrom(Dossier d) {
        String t = d == null ? null : d.v("tyres_front");
        double dia = 16;
        if (t != null) {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("R\\s?(\\d{2})").matcher(t);
            if (m.find()) dia = Double.parseDouble(m.group(1));
        }
        rimDiameter = dia;
        rimWidth = dia >= 18 ? 8.0 : dia >= 17 ? 7.5 : dia >= 16 ? 6.5 : 6.0;
        weightType.set(dia >= 16 ? WeightType.ALU2 : WeightType.CLIP);
    }

    private double rimDiameter = 16, rimWidth = 6.5;

    private static Random seeded(String key) {
        long h = 1125899906842597L;
        for (char ch : key.toCharArray()) h = 31 * h + ch;
        h ^= h >>> 33; h *= 0xff51afd7ed558ccdL; h ^= h >>> 33; h *= 0xc4ceb9fe1a85ec53L; h ^= h >>> 33;
        return new Random(h);
    }

    private void buildProfile(Random r) {
        noise = new Random(r.nextLong());
        for (Wheel w : Wheel.values()) {
            double base = 15 + r.nextDouble() * 45;
            double a = r.nextDouble() * 360;
            double inG = base * (0.6 + r.nextDouble() * 0.6), outG = base * (0.5 + r.nextDouble() * 0.7);
            // mostly static imbalance (planes in phase), some wheels with couple
            double b = r.nextDouble() < 0.7 ? a + (r.nextDouble() - 0.5) * 110 : a + 120 + r.nextDouble() * 120;
            profile.put(w, new double[]{inG, a, outG, b % 360});
        }
    }

    private void clampWheel(Wheel w) {
        wheel.set(w);
        double[] p = profile.get(w);
        uIn = vec(p[0], p[1]);
        uOut = vec(p[2], p[3]);
        firstSpin = null;
        weights.clear();
        checkSpin.set(false);
        inner.set(0);
        outer.set(0);
        staticG.set(0);
        coupleG.set(0);
        angle.set(noise.nextDouble() * 360);
        targetAngle = Double.NaN;
        diameter.set(0);
        width.set(0);
        offset.set(0);
        phase.set(Phase.DATA);
        prompt.set(w.label + " wheel clamped — " + (autoData ? "lower the wheel guard: rim data are measured automatically"
                : "touch the rim with the gauge arm (diameter, distance) and enter the width"));
    }

    // ------------------------------------------------------------------ operator actions

    /** Rim data: gauge arm / sonar / vision system. */
    public void measureData() {
        if (phase.get() != Phase.DATA) return;
        diameter.set(rimDiameter);
        width.set(rimWidth);
        offset.set(Math.round(110 + noise.nextDouble() * 40));
        phase.set(Phase.READY);
        if (job.get() != null && !claim()) { phase.set(Phase.DATA); return; }
        if (started == null) started = LocalDateTime.now();
        prompt.set("Rim " + f1(diameter.get()) + "\" × " + f1(width.get()) + "\", distance " + f0(offset.get()) + " mm · " + weightType.get().label
                + " — close the wheel guard / press START");
    }

    /** Measuring or check spin. */
    public void spin() {
        Phase p = phase.get();
        if (p == Phase.DATA) { measureData(); if (phase.get() != Phase.READY) return; }
        if (phase.get() != Phase.READY && phase.get() != Phase.WEIGHTS) return;
        if (phase.get() == Phase.WEIGHTS && weights.stream().anyMatch(w -> !w.placed)) {
            notifier.accept("Place all weights first (or remove the remaining ones from the list)");
            return;
        }
        checkSpin.set(firstSpin != null);
        spinTime = 0;
        targetAngle = Double.NaN;
        phase.set(Phase.SPINNING);
        prompt.set(checkSpin.get() ? "Check spin…" : "Measuring spin…");
    }

    /** Turns the wheel by hand [°]. */
    public void turn(double deg) {
        if (phase.get() == Phase.SPINNING) return;
        angle.set(norm(angle.get() + deg));
        targetAngle = Double.NaN;
    }

    /** Stop in position: turns the wheel so that the next weight is at the correction position. */
    public void position() {
        Weight w = nextWeight();
        if (w == null || phase.get() != Phase.WEIGHTS) return;
        targetAngle = norm(-w.angle);
    }

    public Weight nextWeight() { return weights.stream().filter(w -> !w.placed).findFirst().orElse(null); }

    /** Angle error of the next weight to the correction position [°]. */
    public double positionError() {
        Weight w = nextWeight();
        if (w == null) return 0;
        return wrap(w.angle + angle.get());
    }

    public boolean inPosition() { return nextWeight() != null && Math.abs(positionError()) <= POS_TOL; }

    /** Applies the next weight at the correction position (wherever the wheel is turned). */
    public void place() {
        Weight w = nextWeight();
        if (w == null || phase.get() != Phase.WEIGHTS) return;
        if (!inPosition()) {
            notifier.accept("Turn the wheel to the correction position first (" + (positionError() > 0 ? "◀ " : "▶ ") + f0(Math.abs(positionError())) + "°)");
            return;
        }
        double at = norm(-angle.get());
        w.placed = true;
        w.placedAt = at;
        double[] add = vec(w.grams, at);
        if (w.plane == 0) { uIn[0] += add[0]; uIn[1] += add[1]; }
        else if (w.plane == 1) { uOut[0] += add[0]; uOut[1] += add[1]; }
        else { uIn[0] += add[0] / 2; uIn[1] += add[1] / 2; uOut[0] += add[0] / 2; uOut[1] += add[1] / 2; }
        int i = weights.indexOf(w);
        weights.set(i, w);
        Weight n = nextWeight();
        prompt.set(n == null ? "All weights placed — close the wheel guard for the check spin"
                : "Weight placed · next: " + f0(n.grams) + " g " + planeName(n.plane) + " — position the wheel");
    }

    /** Continue: data → spin → (weights) → check → next wheel → result. */
    public void next() {
        switch (phase.get()) {
            case DATA -> measureData();
            case READY -> spin();
            case WEIGHTS -> {
                Weight w = nextWeight();
                if (w == null) spin();
                else if (!inPosition()) position();
                else place();
            }
            case CHECKED -> {
                int i = wheel.get().ordinal();
                if (i < 3) clampWheel(Wheel.values()[i + 1]);
                else {
                    phase.set(Phase.RESULT);
                    prompt.set(passed() ? "All four wheels balanced — send the protocol to the DMS" : "Balancing not completed — send the protocol to the DMS");
                }
            }
            default -> { }
        }
    }

    /** Repeats the current wheel from the measuring spin (weights stay on the wheel). */
    public void respin() {
        if (phase.get() == Phase.CHECKED || phase.get() == Phase.WEIGHTS) {
            results.removeIf(r -> r.wheel() == wheel.get());
            weights.clear();
            phase.set(Phase.READY);
            spin();
        }
    }

    public void cancel() {
        OilJob j = job.get();
        if (j != null && j.state() == OilJob.State.MINE && results.isEmpty()) bg.execute(() -> { sync.release(j, OrderStatus.NEW); refresh(); });
        resetTest();
        withoutOrder.set(false);
        job.set(null);
        dossier.set(null);
        prompt.set("Job cancelled — select a work order");
    }

    private void resetTest() {
        results.clear();
        weights.clear();
        phase.set(Phase.IDLE);
        wheel.set(Wheel.FL);
        rpm.set(0);
        inner.set(0);
        outer.set(0);
        staticG.set(0);
        coupleG.set(0);
        checkSpin.set(false);
        firstSpin = null;
        started = null;
    }

    private boolean claim() {
        OilJob j = job.get();
        if (j.state() == OilJob.State.MINE) return true;
        OilSync.Claim c = sync.claim(j);
        if (c.state() == OilSync.ClaimState.REJECTED) {
            notifier.accept("Order " + j.orderNo() + " is already on " + (c.takenBy() == null ? "another balancer" : c.takenBy()));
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
        if (phase.get() == Phase.SPINNING) {
            spinTime += dt;
            double t = spinTime, total = 4.7;
            double r = t < 1.4 ? 200 * t / 1.4 : t < 3.2 ? 200 : Math.max(0, 200 * (total - t) / (total - 3.2));
            rpm.set(r);
            angle.set(norm(angle.get() + r * 6 * dt / Math.max(1, speed.get())));
            if (t >= total) finishSpin();
        } else if (!Double.isNaN(targetAngle)) {
            double e = wrap(targetAngle - angle.get());
            double stepDeg = Math.signum(e) * Math.min(Math.abs(e), 220 * dt);
            angle.set(norm(angle.get() + stepDeg));
            if (Math.abs(e) < 0.3) { angle.set(targetAngle); targetAngle = Double.NaN; }
        }
        tick.set(tick.get() + 1);
    }

    private void finishSpin() {
        rpm.set(0);
        double[] in = new double[]{uIn[0] + (noise.nextDouble() - 0.5) * 0.6, uIn[1] + (noise.nextDouble() - 0.5) * 0.6};
        double[] out = new double[]{uOut[0] + (noise.nextDouble() - 0.5) * 0.6, uOut[1] + (noise.nextDouble() - 0.5) * 0.6};
        double gi = len(in), go = len(out);
        inner.set(gi);
        outer.set(go);
        innerAngle.set(ang(in));
        outerAngle.set(ang(out));
        double[] st = new double[]{in[0] + out[0], in[1] + out[1]};
        double[] cp = new double[]{(in[0] - out[0]) / 2, (in[1] - out[1]) / 2};
        staticG.set(len(st));
        coupleG.set(len(cp) * 2);
        if (firstSpin == null) {
            firstSpin = new double[]{gi, go, len(st), len(cp) * 2};
            planWeights(in, out, st);
            if (weights.isEmpty()) {
                finishWheel(0, 0, gi, go);
                return;
            }
            phase.set(Phase.WEIGHTS);
            Weight w = nextWeight();
            prompt.set("Imbalance inner " + f0(gi) + " g · outer " + f0(go) + " g — " + (weights.size() == 1 && w.plane == 2 ? "one weight: " : weights.size() + " weight(s): ")
                    + f0(w.grams) + " g " + planeName(w.plane) + (weights.size() > 1 ? " first" : "") + "; position the wheel and apply");
        } else {
            double used = weights.stream().mapToDouble(x -> x.grams).sum();
            finishWheel(used, weights.size(), gi, go);
        }
    }

    /** Weights for the measured imbalance (correction weight = opposite of the imbalance, rounded to 5 g). */
    private void planWeights(double[] in, double[] out, double[] st) {
        weights.clear();
        double gi = len(in), go = len(out), couple = len(new double[]{(in[0] - out[0]) / 2, (in[1] - out[1]) / 2}) * 2;
        boolean single = switch (mode) {
            case DYNAMIC -> false;
            case ONE_PLANE -> couple <= COUPLE_LIMIT;
            case SMART -> couple <= COUPLE_LIMIT;
        };
        if (single) {
            double g = round5(len(st));
            if (len(st) > (mode == Mode.SMART ? STATIC_LIMIT : PLANE_LIMIT) && g > 0)
                weights.add(new Weight(2, g, norm(ang(st) + 180)));
        } else {
            double limit = mode == Mode.SMART ? STATIC_LIMIT : PLANE_LIMIT;
            if (gi > limit) weights.add(new Weight(0, Math.max(STEP_G, round5(gi)), norm(ang(in) + 180)));
            if (go > limit) weights.add(new Weight(1, Math.max(STEP_G, round5(go)), norm(ang(out) + 180)));
        }
    }

    private void finishWheel(double used, int count, double gi, double go) {
        // reference: conventional two-plane balancing with the weights rounded up to the next 5 g in each plane
        double classic = (firstSpin[0] > PLANE_LIMIT ? Math.ceil(firstSpin[0] / STEP_G) * STEP_G : 0)
                + (firstSpin[1] > PLANE_LIMIT ? Math.ceil(firstSpin[1] / STEP_G) * STEP_G : 0);
        WheelResult r = new WheelResult(wheel.get(), diameter.get(), width.get(), offset.get(), weightType.get(),
                firstSpin[0], firstSpin[1], firstSpin[2], firstSpin[3], gi, go, staticG.get(), coupleG.get(), used, count, classic);
        results.removeIf(x -> x.wheel() == r.wheel());
        results.add(r);
        phase.set(Phase.CHECKED);
        boolean ok = wheelOk(r);
        prompt.set(wheel.get().label + ": " + (ok ? "balanced ✔" : "residual too high ✘ — respin") + " · inner " + f0(gi) + " g · outer " + f0(go) + " g"
                + (wheel.get().ordinal() < 3 ? " — clamp the next wheel" : " — continue to the result"));
    }

    // ------------------------------------------------------------------ evaluation

    public boolean wheelOk(WheelResult r) {
        return mode == Mode.SMART ? r.staticAfter() <= STATIC_LIMIT && r.coupleAfter() <= COUPLE_LIMIT
                : mode == Mode.ONE_PLANE ? r.staticAfter() <= PLANE_LIMIT + 2 && r.coupleAfter() <= COUPLE_LIMIT
                : r.inAfter() <= PLANE_LIMIT && r.outAfter() <= PLANE_LIMIT;
    }

    public boolean passed() { return results.size() == 4 && results.stream().allMatch(this::wheelOk); }

    public Optional<WheelResult> result(Wheel w) { return results.stream().filter(r -> r.wheel() == w).findFirst(); }

    public double usedGrams() { return results.stream().mapToDouble(WheelResult::weightsGrams).sum(); }

    public double classicGrams() { return results.stream().mapToDouble(WheelResult::classicGrams).sum(); }

    public void post(Runnable after) {
        OilJob j = job.get();
        boolean ok = passed();
        if (j == null) {
            notifier.accept("Balancing finished (" + (ok ? "OK" : "NOT OK") + ") — job without work order, nothing sent to the DMS");
            resetTest();
            withoutOrder.set(false);
            prompt.set("Select a work order and clamp the first wheel");
            if (after != null) after.run();
            return;
        }
        String xml = payload(ok);
        bg.execute(() -> {
            try {
                sync.storeResult(j, ok, xml);
                Platform.runLater(() -> notifier.accept("Wheel balancing of order " + j.orderNo() + " sent to the DMS (" + (ok ? "OK" : "NOT OK") + ")"));
            } catch (Exception e) {
                Platform.runLater(() -> notifier.accept("NETMAN: " + e.getMessage()));
            }
            refresh();
            Platform.runLater(() -> {
                resetTest();
                job.set(null);
                dossier.set(null);
                prompt.set("Select a work order and clamp the first wheel");
                if (after != null) after.run();
            });
        });
    }

    String payload(boolean ok) {
        Dossier d = dossier.get();
        OilJob j = job.get();
        String spec = d == null ? Objects.toString(j.model(), "") : (Objects.toString(d.v("make"), "") + " " + Objects.toString(d.v("variant"), "")).trim();
        if (d != null && d.v("tyres_front") != null) spec += " · " + d.v("tyres_front");
        LocalDateTime fin = LocalDateTime.now();
        StringBuilder x = new StringBuilder();
        x.append("<MEASUREMENTS TECHNICIAN=\"").append(esc(technician.get() == null ? "" : technician.get().name())).append("\" STATION=\"").append(sync.dLoc())
                .append("\" MODEL=\"").append(esc(model)).append("\" WORKSHOP=\"WorkshopNet Service Center\" SPEC=\"").append(esc(spec))
                .append("\" STARTED=\"").append((started == null ? fin : started).format(TS)).append("\" FINISHED=\"").append(fin.format(TS)).append("\">");
        String lim = f0(mode == Mode.SMART ? STATIC_LIMIT : PLANE_LIMIT);
        for (WheelResult r : results) {
            String g = r.wheel().label;
            Measurements.add(x, g, "Rim diameter", f1(r.diameter()), f1(r.diameter()), "8.0", "32.0", "in", true);
            Measurements.add(x, g, "Rim width", f1(r.width()), f1(r.width()), "1.0", "20.0", "in", true);
            Measurements.add(x, g, "Rim distance", f0(r.offset()), f0(r.offset()), "25", "500", "mm", true);
            Measurements.add(x, g, "Weight type", r.type().label, r.type().label, r.type().label, r.type().label, "mode", true);
            Measurements.add(x, g, "Imbalance inner", f0(r.inBefore()), f0(r.inAfter()), "0", f0(mode == Mode.DYNAMIC ? PLANE_LIMIT : COUPLE_LIMIT), "g",
                    mode != Mode.DYNAMIC || r.inAfter() <= PLANE_LIMIT);
            Measurements.add(x, g, "Imbalance outer", f0(r.outBefore()), f0(r.outAfter()), "0", f0(mode == Mode.DYNAMIC ? PLANE_LIMIT : COUPLE_LIMIT), "g",
                    mode != Mode.DYNAMIC || r.outAfter() <= PLANE_LIMIT);
            Measurements.add(x, g, "Static imbalance", f0(r.staticBefore()), f0(r.staticAfter()), "0", lim, "g", mode == Mode.DYNAMIC || r.staticAfter() <= Double.parseDouble(lim) + (mode == Mode.ONE_PLANE ? 2 : 0));
            Measurements.add(x, g, "Couple imbalance", f0(r.coupleBefore()), f0(r.coupleAfter()), "0", f0(COUPLE_LIMIT), "g", mode == Mode.DYNAMIC || r.coupleAfter() <= COUPLE_LIMIT);
            Measurements.add(x, g, "Weights applied", "0", f0(r.weightsGrams()), "0", "200", "g", true);
            Measurements.add(x, g, "Number of weights", "0", String.valueOf(r.weightCount()), "0", "2", "pcs", r.weightCount() <= 2);
        }
        Measurements.add(x, "Vehicle", "Total weights", f0(mode == Mode.DYNAMIC ? usedGrams() : classicGrams()), f0(usedGrams()), "0", "800", "g", true);
        if (mode != Mode.DYNAMIC)
            Measurements.add(x, "Vehicle", "Weight saving vs. two-plane", "0", f0(Math.max(0, classicGrams() - usedGrams())), "0", f0(Math.max(0, classicGrams())), "g", true);
        String m = switch (mode) { case DYNAMIC -> "Dynamic, 2 planes"; case ONE_PLANE -> "One Plane Balancing"; case SMART -> "SmartWeight"; };
        Measurements.add(x, "Vehicle", "Balancing mode", m, m, m, m, "mode", true);
        Measurements.add(x, "Vehicle", "Result", ok ? "OK" : "NOT OK", ok ? "OK" : "NOT OK", "OK", "OK", "verdict", ok);
        x.append("</MEASUREMENTS>");
        return x.toString();
    }

    // ------------------------------------------------------------------ helpers

    public static String planeName(int plane) { return plane == 0 ? "inner" : plane == 1 ? "outer" : "centre (behind the spokes)"; }

    private static double[] vec(double g, double deg) { return new double[]{g * Math.cos(Math.toRadians(deg)), g * Math.sin(Math.toRadians(deg))}; }

    private static double len(double[] v) { return Math.hypot(v[0], v[1]); }

    private static double ang(double[] v) { return norm(Math.toDegrees(Math.atan2(v[1], v[0]))); }

    static double norm(double a) { a %= 360; return a < 0 ? a + 360 : a; }

    static double wrap(double a) { a = norm(a); return a > 180 ? a - 360 : a; }

    private static double round5(double g) { return Math.round(g / STEP_G) * STEP_G; }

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
