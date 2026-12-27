package com.workshopnet.headlight;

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
 * Camera headlight tester engine shared by the three headlight station apps.
 * Sequence: vehicle data (headlamp type, nominal inclination, mounting height) → device alignment and
 * electronic levelling → left low beam (as found → adjust → store) → left high beam → right low beam →
 * right high beam → result → StoreResult to the work order (DId family AWNTXHL).
 * Positions are in % (cm per 10 m): vertical negative = downwards, horizontal positive = right.
 * The high beam is mechanically coupled to the low beam reflector, so adjusting the low beam moves it as well.
 */
public class HeadlightCore {

    public static final String FAMILY = "AWNTXHL";
    public static final String DID = "AWNTXHL000";
    public static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    /** Tolerances [%]: low beam cut-off vertical ±0.3 around nominal (adjustment) / ±0.5 (test), kink horizontal ±0.5, high beam centre ±0.5 / ±1.0. */
    public static final double LOW_V_TOL = 0.3, LOW_V_TEST = 0.5, LOW_H_TOL = 0.5, HIGH_V_TOL = 0.5, HIGH_H_TOL = 1.0;
    /** Luminous intensity [kcd]: low beam at 50 R ≥ 10, high beam maximum 20 … 215 per headlamp (ECE). */
    public static final double LOW_I_MIN = 10, HIGH_I_MIN = 20, HIGH_I_MAX = 215;

    public enum Side { LEFT("Left headlamp", "L"), RIGHT("Right headlamp", "R");
        public final String label, code;
        Side(String l, String c) { label = l; code = c; } }

    public enum Beam { LOW("Low beam"), HIGH("High beam");
        public final String label;
        Beam(String l) { label = l; } }

    public enum Step {
        VEHICLE("Vehicle data", null, null), ALIGN("Align device", null, null),
        LEFT_LOW("Left low beam", Side.LEFT, Beam.LOW), LEFT_HIGH("Left high beam", Side.LEFT, Beam.HIGH),
        RIGHT_LOW("Right low beam", Side.RIGHT, Beam.LOW), RIGHT_HIGH("Right high beam", Side.RIGHT, Beam.HIGH),
        RESULT("Result", null, null);
        public final String label;
        public final Side side;
        public final Beam beam;
        Step(String l, Side s, Beam b) { label = l; side = s; beam = b; }
        public boolean lamp() { return side != null; }
    }

    public enum Type { HALOGEN("Halogen"), XENON("Xenon"), LED("LED");
        public final String label;
        Type(String l) { label = l; } }

    /** Measured lamp: vertical / horizontal position [%], intensity [kcd], as found and final. */
    public record Lamp(Side side, Beam beam, double vBefore, double hBefore, double iBefore, double v, double h, double i) {}

    public record Technician(String name, String role) {}

    // ------------------------------------------------------------------ state

    public final String model;
    public final OilSync sync;
    public final ObservableList<OilJob> jobs = FXCollections.observableArrayList();
    public final ObservableList<Lamp> lamps = FXCollections.observableArrayList();
    public final List<Technician> technicians = List.of(new Technician("Max Mustermann", "Master technician"),
            new Technician("Tobias Reiter", "Technician"), new Technician("Ayse Demir", "Technician"),
            new Technician("Jan Kowalski", "Technician"), new Technician("Ivan Petrenko", "Technician"));
    public final BooleanProperty online = new SimpleBooleanProperty(false);
    public final StringProperty status = new SimpleStringProperty("Connecting…");
    public final ObjectProperty<OilJob> job = new SimpleObjectProperty<>();
    public final ObjectProperty<Dossier> dossier = new SimpleObjectProperty<>();
    public final ObjectProperty<Technician> technician = new SimpleObjectProperty<>();
    public final BooleanProperty withoutOrder = new SimpleBooleanProperty(false);

    public final ObjectProperty<Step> step = new SimpleObjectProperty<>(Step.VEHICLE);
    public final BooleanProperty active = new SimpleBooleanProperty(false);
    public final ObjectProperty<Type> type = new SimpleObjectProperty<>(Type.HALOGEN);
    /** Nominal cut-off inclination [%] (vehicle label / manufacturer, e.g. −1.2 %). */
    public final DoubleProperty nominal = new SimpleDoubleProperty(-1.2);
    /** Headlamp mounting height [cm]. */
    public final DoubleProperty height = new SimpleDoubleProperty(68);
    /** Device alignment: levelling compensation [%] and progress 0..1. */
    public final DoubleProperty level = new SimpleDoubleProperty();
    public final DoubleProperty alignProgress = new SimpleDoubleProperty();
    public final BooleanProperty aligned = new SimpleBooleanProperty(false);
    /** Live position of the lamp in front of the camera [%] and intensity [kcd]. */
    public final DoubleProperty v = new SimpleDoubleProperty(), h = new SimpleDoubleProperty(), intensity = new SimpleDoubleProperty();
    /** As-found values of the current lamp (captured with "Measure"). */
    public final BooleanProperty measured = new SimpleBooleanProperty(false);
    public final StringProperty prompt = new SimpleStringProperty("Select a work order and position the device in front of the vehicle");
    public final IntegerProperty tick = new SimpleIntegerProperty();
    public final DoubleProperty speed = new SimpleDoubleProperty(1.0);

    private final Preferences prefs;
    private final ScheduledExecutorService bg = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "hl-netman");
        t.setDaemon(true);
        return t;
    });
    private Consumer<String> notifier = s -> { };
    private AnimationTimer timer;
    private LocalDateTime started;
    private boolean aligning;
    private double floorTilt;
    /** Lamp profile: offset of each side [%] {vLow, hLow, vHighRel, hHighRel, iLow, iHigh}. */
    private final Map<Side, double[]> profile = new EnumMap<>(Side.class);
    private double[] asFound;
    private Random noise = new Random();

    public HeadlightCore(String model, String host, int port, String dLoc, String prefsNode) {
        this.model = model;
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
        bg.scheduleWithFixedDelay(() -> sync.heartbeat(model + (job.get() != null && active.get() ? " · testing " + job.get().orderNo() : " · ready")),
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

    public boolean select(OilJob j) {
        if (aligning) return false;
        if (j.state() == OilJob.State.TAKEN) {
            notifier.accept("Order " + j.orderNo() + " is already on " + j.takenBy());
            return false;
        }
        if (j.state() == OilJob.State.DONE) {
            notifier.accept("Headlight test of order " + j.orderNo() + " is already done.");
            return false;
        }
        resetTest();
        withoutOrder.set(false);
        job.set(j);
        dossier.set(null);
        Random r = seeded(j.orderNo() + "/" + j.position());
        buildProfile(r);
        active.set(true);
        prompt.set("Check headlamp type, nominal inclination and mounting height, then continue");
        bg.execute(() -> {
            Dossier d = null;
            try { d = sync.dossier(j.orderNo()); } catch (Exception ignored) { }
            Dossier fd = d;
            Platform.runLater(() -> { vehicleFrom(fd, r); dossier.set(fd); });
        });
        return true;
    }

    public void manual() {
        if (aligning) return;
        resetTest();
        job.set(null);
        dossier.set(null);
        withoutOrder.set(true);
        buildProfile(new Random());
        active.set(true);
        prompt.set("Test without work order — set headlamp type and nominal inclination, then continue");
    }

    private void vehicleFrom(Dossier d, Random r) {
        String eq = d == null ? "" : String.join(";", d.equipment()).toLowerCase(Locale.ROOT);
        type.set(eq.contains("led") ? Type.LED : eq.contains("xenon") ? Type.XENON : Type.HALOGEN);
        nominal.set(type.get() == Type.HALOGEN ? -1.2 : -1.0);
        height.set(62 + Math.round(r.nextDouble() * 14));
    }

    private static Random seeded(String key) {
        long hh = 1125899906842597L;
        for (char ch : key.toCharArray()) hh = 31 * hh + ch;
        hh ^= hh >>> 33; hh *= 0xff51afd7ed558ccdL; hh ^= hh >>> 33; hh *= 0xc4ceb9fe1a85ec53L; hh ^= hh >>> 33;
        return new Random(hh);
    }

    private void buildProfile(Random r) {
        noise = new Random(r.nextLong());
        floorTilt = (r.nextDouble() - 0.5) * 0.4;
        for (Side s : Side.values()) {
            double dv = (r.nextDouble() - 0.4) * 1.6;        // cut-off too high / too low
            double dh = (r.nextDouble() - 0.5) * 1.6;
            boolean weak = r.nextDouble() < 0.07;
            profile.put(s, new double[]{dv, dh, (r.nextDouble() - 0.5) * 0.3, (r.nextDouble() - 0.5) * 0.5,
                    (weak ? 7 : 14) + r.nextDouble() * 12, (weak ? 16 : 38) + r.nextDouble() * 60});
        }
    }

    // ------------------------------------------------------------------ operator actions

    public List<Step> sequence() { return List.of(Step.values()); }

    /** Continue: vehicle data → alignment → measure / store lamps → result. */
    public void next() {
        Step s = step.get();
        if (!active.get() || aligning) return;
        switch (s) {
            case VEHICLE -> {
                if (job.get() != null && !claim()) return;
                started = LocalDateTime.now();
                step.set(Step.ALIGN);
                prompt.set("Position the device square to the vehicle with the alignment laser, then start levelling");
            }
            case ALIGN -> {
                if (!aligned.get()) { align(); return; }
                go(Step.LEFT_LOW);
            }
            case LEFT_LOW, RIGHT_LOW, LEFT_HIGH, RIGHT_HIGH -> {
                if (!measured.get()) measure();
                else store();
            }
            default -> { }
        }
    }

    public void align() {
        if (step.get() != Step.ALIGN || aligning) return;
        aligning = true;
        alignProgress.set(0);
        prompt.set("Electronic levelling — compensating floor inclination…");
    }

    private void go(Step s) {
        step.set(s);
        measured.set(false);
        asFound = null;
        if (s.lamp()) {
            place(s);
            prompt.set("Move the device in front of the " + s.side.label.toLowerCase(Locale.ROOT) + ", switch on the "
                    + s.beam.label.toLowerCase(Locale.ROOT) + " and press Measure");
        }
    }

    /** Lamp image in front of the camera: as found, including the shift of earlier low beam adjustments. */
    private void place(Step s) {
        double[] p = profile.get(s.side);
        double vLow = nominal.get() + p[0], hLow = p[1];
        Optional<Lamp> low = lamp(s.side, Beam.LOW);
        if (s.beam == Beam.LOW) {
            v.set(vLow);
            h.set(hLow);
            intensity.set(p[4]);
        } else {
            double dv = low.map(l -> l.v() - l.vBefore()).orElse(0.0), dh = low.map(l -> l.h() - l.hBefore()).orElse(0.0);
            v.set(p[0] + p[2] + dv);
            h.set(p[1] + p[3] + dh);
            intensity.set(p[5]);
        }
    }

    /** Captures the as-found values of the current lamp. */
    public void measure() {
        Step s = step.get();
        if (!s.lamp() || measured.get()) return;
        double[] pr = profile.get(s.side);
        // as found = before any adjustment; the high beam moves with the low beam reflector, so its as-found
        // position is the original one and the measured one already includes the low beam correction
        asFound = s.beam == Beam.HIGH ? new double[]{round2(pr[0] + pr[2]), round2(pr[1] + pr[3]), intensity.get()}
                : new double[]{v.get(), h.get(), intensity.get()};
        measured.set(true);
        prompt.set(s.beam == Beam.LOW
                ? "As found " + pct(v.get()) + " / " + pct(h.get()) + " — turn the adjusting screws (arrow keys) until the cut-off is green, then Store"
                : "High beam centre " + pct(v.get()) + " / " + pct(h.get()) + " — check and Store (coupled to the low beam)");
    }

    /** Turning the adjusting screws: vertical / horizontal [% per step]. Only the low beam is adjustable. */
    public void adjust(double dv, double dh) {
        Step s = step.get();
        if (!s.lamp() || s.beam != Beam.LOW || !measured.get()) return;
        v.set(round2(v.get() + dv));
        h.set(round2(h.get() + dh));
    }

    public void store() {
        Step s = step.get();
        if (!s.lamp() || !measured.get()) return;
        lamps.removeIf(l -> l.side() == s.side && l.beam() == s.beam);
        lamps.add(new Lamp(s.side, s.beam, asFound[0], asFound[1], asFound[2], v.get(), h.get(), intensity.get()));
        int i = sequence().indexOf(s);
        Step n = sequence().get(i + 1);
        if (n == Step.RESULT) {
            step.set(Step.RESULT);
            measured.set(false);
            prompt.set(passed() ? "Headlight test passed — send the protocol to the DMS" : "Headlight test NOT passed — send the protocol to the DMS");
        } else go(n);
    }

    /** Back to the left low beam (repeat the measurement). */
    public void repeat() {
        if (!active.get() || aligning || !aligned.get()) return;
        lamps.clear();
        go(Step.LEFT_LOW);
    }

    public void cancel() {
        OilJob j = job.get();
        if (j != null && j.state() == OilJob.State.MINE && lamps.isEmpty()) bg.execute(() -> { sync.release(j, OrderStatus.NEW); refresh(); });
        resetTest();
        withoutOrder.set(false);
        job.set(null);
        dossier.set(null);
        prompt.set("Test cancelled — select a work order");
    }

    private void resetTest() {
        lamps.clear();
        step.set(Step.VEHICLE);
        active.set(false);
        aligned.set(false);
        aligning = false;
        alignProgress.set(0);
        level.set(0);
        measured.set(false);
        asFound = null;
        v.set(0);
        h.set(0);
        intensity.set(0);
        started = null;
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
        if (aligning) {
            alignProgress.set(Math.min(1, alignProgress.get() + dt / 2.5));
            level.set(floorTilt * alignProgress.get() + (noise.nextDouble() - 0.5) * 0.02 * (1 - alignProgress.get()));
            if (alignProgress.get() >= 1) {
                aligning = false;
                aligned.set(true);
                level.set(floorTilt);
                prompt.set("Device aligned · floor compensation " + pct(floorTilt) + " — continue with the left low beam");
            }
        } else if (step.get().lamp()) {
            // camera image noise
            intensity.set(Math.max(0, intensity.get() + (noise.nextDouble() - 0.5) * 0.06));
        }
        tick.set(tick.get() + 1);
    }

    // ------------------------------------------------------------------ evaluation

    public double targetV(Beam b) { return b == Beam.LOW ? nominal.get() : 0; }

    public boolean vOk(Beam b, double val, boolean test) {
        double tol = b == Beam.LOW ? (test ? LOW_V_TEST : LOW_V_TOL) : HIGH_V_TOL;
        return Math.abs(val - targetV(b)) <= tol + 1e-9;
    }

    public boolean hOk(Beam b, double val) { return Math.abs(val) <= (b == Beam.LOW ? LOW_H_TOL : HIGH_H_TOL) + 1e-9; }

    public boolean iOk(Beam b, double val) { return b == Beam.LOW ? val >= LOW_I_MIN : val >= HIGH_I_MIN && val <= HIGH_I_MAX; }

    public boolean ok(Lamp l) { return vOk(l.beam(), l.v(), true) && hOk(l.beam(), l.h()) && iOk(l.beam(), l.i()); }

    /** Live status of the lamp in front of the camera. */
    public boolean liveOk() {
        Step s = step.get();
        return s.lamp() && vOk(s.beam, v.get(), s.beam == Beam.HIGH) && hOk(s.beam, h.get()) && iOk(s.beam, intensity.get());
    }

    public boolean passed() { return lamps.size() == 4 && lamps.stream().allMatch(this::ok); }

    public Optional<Lamp> lamp(Side s, Beam b) { return lamps.stream().filter(l -> l.side() == s && l.beam() == b).findFirst(); }

    public void post(Runnable after) {
        OilJob j = job.get();
        boolean ok = passed();
        if (j == null) {
            notifier.accept("Headlight test finished (" + (ok ? "OK" : "NOT OK") + ") — test without work order, nothing sent to the DMS");
            resetTest();
            withoutOrder.set(false);
            prompt.set("Select a work order and position the device in front of the vehicle");
            if (after != null) after.run();
            return;
        }
        String xml = payload(ok);
        bg.execute(() -> {
            try {
                sync.storeResult(j, ok, xml);
                Platform.runLater(() -> notifier.accept("Headlight test of order " + j.orderNo() + " sent to the DMS (" + (ok ? "OK" : "NOT OK") + ")"));
            } catch (Exception e) {
                Platform.runLater(() -> notifier.accept("NETMAN: " + e.getMessage()));
            }
            refresh();
            Platform.runLater(() -> {
                resetTest();
                job.set(null);
                dossier.set(null);
                prompt.set("Select a work order and position the device in front of the vehicle");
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
                .append("\" MODEL=\"").append(esc(model)).append("\" WORKSHOP=\"WorkshopNet Service Center\" SPEC=\"").append(esc(spec + " · " + type.get().label))
                .append("\" STARTED=\"").append((started == null ? fin : started).format(TS)).append("\" FINISHED=\"").append(fin.format(TS)).append("\">");
        String t = type.get().label;
        Measurements.add(x, "Vehicle", "Headlamp type", t, t, t, t, "type", true);
        Measurements.add(x, "Vehicle", "Nominal inclination", f1(nominal.get()), f1(nominal.get()), f1(nominal.get()), f1(nominal.get()), "%", true);
        Measurements.add(x, "Vehicle", "Mounting height", f0(height.get()), f0(height.get()), "50", "120", "cm", height.get() >= 50 && height.get() <= 120);
        Measurements.add(x, "Device", "Floor compensation", "0.00", f2(level.get()), "-0.50", "0.50", "%", Math.abs(level.get()) <= 0.5);
        for (Lamp l : lamps) {
            String g = l.side().label + " · " + l.beam().label;
            if (l.beam() == Beam.LOW) {
                Measurements.add(x, g, "Cut-off vertical", f2(l.vBefore()), f2(l.v()), f2(nominal.get() - LOW_V_TEST), f2(nominal.get() + LOW_V_TEST), "%",
                        vOk(Beam.LOW, l.v(), true));
                Measurements.add(x, g, "Kink horizontal", f2(l.hBefore()), f2(l.h()), f2(-LOW_H_TOL), f2(LOW_H_TOL), "%", hOk(Beam.LOW, l.h()));
                Measurements.add(x, g, "Luminous intensity 50R", f1(l.iBefore()), f1(l.i()), f1(LOW_I_MIN), "50.0", "kcd", iOk(Beam.LOW, l.i()));
            } else {
                Measurements.add(x, g, "Centre vertical", f2(l.vBefore()), f2(l.v()), f2(-HIGH_V_TOL), f2(HIGH_V_TOL), "%", vOk(Beam.HIGH, l.v(), true));
                Measurements.add(x, g, "Centre horizontal", f2(l.hBefore()), f2(l.h()), f2(-HIGH_H_TOL), f2(HIGH_H_TOL), "%", hOk(Beam.HIGH, l.h()));
                Measurements.add(x, g, "Luminous intensity max", f1(l.iBefore()), f1(l.i()), f1(HIGH_I_MIN), f1(HIGH_I_MAX), "kcd", iOk(Beam.HIGH, l.i()));
            }
        }
        double total = lamps.stream().filter(l -> l.beam() == Beam.HIGH).mapToDouble(Lamp::i).sum();
        double totalBefore = lamps.stream().filter(l -> l.beam() == Beam.HIGH).mapToDouble(Lamp::iBefore).sum();
        Measurements.add(x, "Vehicle", "High beam total intensity", f1(totalBefore), f1(total), f1(2 * HIGH_I_MIN), "430.0", "kcd", total <= 430);
        Measurements.add(x, "Vehicle", "Result", ok ? "OK" : "NOT OK", ok ? "OK" : "NOT OK", "OK", "OK", "verdict", ok);
        x.append("</MEASUREMENTS>");
        return x.toString();
    }

    public static String pct(double v) { return (v >= 0 ? "+" : "") + String.format(Locale.US, "%.2f", v) + " %"; }

    private static double round2(double v) { return Math.round(v * 100) / 100.0; }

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
