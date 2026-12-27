package com.workshopnet.sideslip;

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
 * Side slip (toe) tester engine shared by both side slip station apps. The vehicle rolls straight
 * over a laterally free test plate at 5–7 km/h; the lateral plate travel over the plate length gives
 * the side slip in m/km (+ toe-in / convergent, − toe-out / divergent). Front axle, then rear axle,
 * then the result → StoreResult to the work order (DId family AWNTXSS).
 * A drive-over outside the speed window or with a stop on the plate is rejected and must be repeated.
 */
public class SideSlipCore {

    public static final String FAMILY = "AWNTXSS";
    public static final String DID = "AWNTXSS000";
    public static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    /** Side slip evaluation [m/km]: |s| ≤ 5 good, ≤ 7 acceptable, > 7 adjust toe. Speed window 5–7 km/h. */
    public static final double GOOD = 5, LIMIT = 7, RANGE = 20, V_MIN = 5, V_MAX = 7;

    public enum Axle {
        FRONT("Front axle"), REAR("Rear axle");
        public final String label;
        Axle(String l) { label = l; }
    }

    public enum Phase { IDLE, READY, CROSSING, AXLE_DONE, RESULT }

    public record Point(double pos, double mm) {}

    /** One accepted drive-over. {@code firstSlip} is the slip of the first (rejected or repeated) run of this axle. */
    public record AxleResult(Axle axle, double speedKmh, double travelMm, double slip, double firstSlip, List<Point> trace) {
        public double toeDeg() { return Math.toDegrees(slip / 1000.0); }
    }

    public record Technician(String name, String role) {}

    // ------------------------------------------------------------------ state

    public final String model;
    /** Effective plate length [m]: travel [mm] / length [m] = side slip [m/km]. */
    public final double plateLength;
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
    public final BooleanProperty withoutOrder = new SimpleBooleanProperty(false);

    public final ObjectProperty<Phase> phase = new SimpleObjectProperty<>(Phase.IDLE);
    public final ObjectProperty<Axle> axle = new SimpleObjectProperty<>(Axle.FRONT);
    /** Crawl speed the driver will use for the next drive-over [km/h]. */
    public final DoubleProperty driveSpeed = new SimpleDoubleProperty(6.0);
    /** Live values while crossing. */
    public final DoubleProperty position = new SimpleDoubleProperty();   // 0..1 over the plate
    public final DoubleProperty travel = new SimpleDoubleProperty();     // lateral plate travel [mm]
    public final DoubleProperty slip = new SimpleDoubleProperty();       // [m/km]
    public final DoubleProperty speedNow = new SimpleDoubleProperty();   // [km/h]
    public final StringProperty prompt = new SimpleStringProperty("Select a work order and drive slowly onto the side slip plate");
    public final IntegerProperty tick = new SimpleIntegerProperty();
    public final DoubleProperty speed = new SimpleDoubleProperty(1.0);
    public final List<Point> trace = new ArrayList<>();
    /** Number of rejected drive-overs of this test. */
    public final IntegerProperty rejected = new SimpleIntegerProperty();

    private final Preferences prefs;
    private final ScheduledExecutorService bg = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "slip-netman");
        t.setDaemon(true);
        return t;
    });
    private Consumer<String> notifier = s -> { };
    private AnimationTimer timer;
    private LocalDateTime started;
    private double crossSpeed;
    private final Map<Axle, Double> profile = new EnumMap<>(Axle.class);
    private final Map<Axle, Double> firstRun = new EnumMap<>(Axle.class);
    private Random noise = new Random();

    public SideSlipCore(String model, double plateLength, String host, int port, String dLoc, String prefsNode) {
        this.model = model;
        this.plateLength = plateLength;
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

    public boolean select(OilJob j) {
        if (phase.get() == Phase.CROSSING) {
            notifier.accept("Finish the drive-over first.");
            return false;
        }
        if (j.state() == OilJob.State.TAKEN) {
            notifier.accept("Order " + j.orderNo() + " is already on " + j.takenBy());
            return false;
        }
        if (j.state() == OilJob.State.DONE) {
            notifier.accept("Side slip test of order " + j.orderNo() + " is already done.");
            return false;
        }
        resetTest();
        withoutOrder.set(false);
        job.set(j);
        dossier.set(null);
        buildProfile(seeded(j.orderNo() + "/" + j.position()));
        phase.set(Phase.READY);
        prompt.set("Drive straight onto the plate with the front axle at 5–7 km/h — do not steer or brake");
        bg.execute(() -> {
            Dossier d = null;
            try { d = sync.dossier(j.orderNo()); } catch (Exception ignored) { }
            Dossier fd = d;
            Platform.runLater(() -> dossier.set(fd));
        });
        return true;
    }

    public void manual() {
        if (phase.get() == Phase.CROSSING) return;
        resetTest();
        job.set(null);
        dossier.set(null);
        withoutOrder.set(true);
        buildProfile(new Random());
        phase.set(Phase.READY);
        prompt.set("Test without work order — drive straight onto the plate with the front axle at 5–7 km/h");
    }

    private static Random seeded(String key) {
        long h = 1125899906842597L;
        for (char ch : key.toCharArray()) h = 31 * h + ch;
        h ^= h >>> 33; h *= 0xff51afd7ed558ccdL; h ^= h >>> 33; h *= 0xc4ceb9fe1a85ec53L; h ^= h >>> 33;
        return new Random(h);
    }

    private void buildProfile(Random r) {
        noise = new Random(r.nextLong());
        double f = r.nextDouble() < 0.12 ? (r.nextBoolean() ? 1 : -1) * (7.5 + r.nextDouble() * 5) : -1.5 + r.nextDouble() * 6.5;
        double rr = -2.5 + r.nextDouble() * 5;
        profile.put(Axle.FRONT, f);
        profile.put(Axle.REAR, rr);
    }

    // ------------------------------------------------------------------ operator actions

    /** The vehicle rolls over the plate with the current crawl speed. */
    public void driveOver() {
        Phase p = phase.get();
        if (p == Phase.IDLE || p == Phase.CROSSING || p == Phase.RESULT) return;
        if (p == Phase.AXLE_DONE) {
            if (results.size() >= 2) return;
            axle.set(Axle.REAR);
        }
        if (job.get() != null && !claim()) return;
        if (started == null) started = LocalDateTime.now();
        crossSpeed = driveSpeed.get() * (0.97 + noise.nextDouble() * 0.06);
        trace.clear();
        position.set(0);
        travel.set(0);
        slip.set(0);
        speedNow.set(crossSpeed);
        phase.set(Phase.CROSSING);
        prompt.set(axle.get().label + " rolling over the plate at " + f1(crossSpeed) + " km/h…");
    }

    /** Repeats the current axle (or the last measured one). */
    public void repeat() {
        if (phase.get() == Phase.CROSSING) return;
        if (phase.get() == Phase.AXLE_DONE || phase.get() == Phase.RESULT) {
            if (results.isEmpty()) return;
            AxleResult last = results.removeLast();
            axle.set(last.axle());
        }
        phase.set(Phase.READY);
        prompt.set("Reverse and drive over again with the " + axle.get().label.toLowerCase(Locale.ROOT) + " at 5–7 km/h");
    }

    public void next() {
        Phase p = phase.get();
        if (p == Phase.READY) { driveOver(); return; }
        if (p == Phase.AXLE_DONE) {
            if (results.size() >= 2) {
                phase.set(Phase.RESULT);
                prompt.set(passed() ? "Side slip test passed — send the protocol to the DMS" : "Side slip out of tolerance — toe adjustment required; send the protocol to the DMS");
            } else driveOver();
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
        trace.clear();
        firstRun.clear();
        axle.set(Axle.FRONT);
        phase.set(Phase.IDLE);
        position.set(0);
        travel.set(0);
        slip.set(0);
        speedNow.set(0);
        rejected.set(0);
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
        if (phase.get() == Phase.CROSSING) {
            Axle a = axle.get();
            double v = crossSpeed / 3.6;                                  // m/s
            double dist = 0.5 + plateLength + 0.5;                        // approach, plate, run-out [m]
            double pos = position.get() + v * dt / dist;
            position.set(Math.min(1, pos));
            double onPlate = Math.max(0, Math.min(1, (pos * dist - 0.5) / plateLength));
            double target = profile.get(a) * plateLength;                 // full lateral travel [mm]
            double mm = (pos * dist < 0.5 ? 0 : target * onPlate) + (noise.nextDouble() - 0.5) * 0.08;
            if (pos * dist > 0.5 + plateLength) mm = target;              // plate held at the end position until the compensation plate resets
            travel.set(mm);
            slip.set(onPlate > 0.05 ? mm / (plateLength * onPlate) : 0);
            trace.add(new Point(pos * dist, mm));
            if (pos >= 1) finishCrossing(a, target);
        }
        tick.set(tick.get() + 1);
    }

    private void finishCrossing(Axle a, double fullTravel) {
        double s = fullTravel / plateLength + (noise.nextDouble() - 0.5) * 0.2;
        firstRun.putIfAbsent(a, s);
        if (crossSpeed < V_MIN || crossSpeed > V_MAX) {
            rejected.set(rejected.get() + 1);
            phase.set(Phase.READY);
            String why = crossSpeed < V_MIN ? "too slow" : "too fast";
            notifier.accept("Drive-over " + why + " (" + f1(crossSpeed) + " km/h) — measurement rejected");
            prompt.set("Measurement rejected: " + f1(crossSpeed) + " km/h is " + why + ". Reverse and drive over again at 5–7 km/h");
            return;
        }
        results.add(new AxleResult(a, crossSpeed, fullTravel, s, firstRun.get(a), new ArrayList<>(trace)));
        slip.set(s);
        phase.set(Phase.AXLE_DONE);
        prompt.set(a.label + ": " + signed(s) + " m/km (" + direction(s) + ") — "
                + (results.size() >= 2 ? "continue to the result" : "drive over with the rear axle"));
    }

    // ------------------------------------------------------------------ evaluation

    public static String direction(double s) { return Math.abs(s) < 0.5 ? "straight" : s > 0 ? "toe-in" : "toe-out"; }

    public static boolean ok(double s) { return Math.abs(s) <= LIMIT; }

    public boolean passed() { return results.size() >= 2 && results.stream().allMatch(r -> ok(r.slip())); }

    public Optional<AxleResult> result(Axle a) { return results.stream().filter(r -> r.axle() == a).findFirst(); }

    public void post(Runnable after) {
        OilJob j = job.get();
        boolean ok = passed();
        if (j == null) {
            notifier.accept("Side slip test finished (" + (ok ? "OK" : "NOT OK") + ") — test without work order, nothing sent to the DMS");
            resetTest();
            withoutOrder.set(false);
            prompt.set("Select a work order and drive slowly onto the side slip plate");
            if (after != null) after.run();
            return;
        }
        String xml = payload(ok);
        bg.execute(() -> {
            try {
                sync.storeResult(j, ok, xml);
                Platform.runLater(() -> notifier.accept("Side slip test of order " + j.orderNo() + " sent to the DMS (" + (ok ? "OK" : "NOT OK") + ")"));
            } catch (Exception e) {
                Platform.runLater(() -> notifier.accept("NETMAN: " + e.getMessage()));
            }
            refresh();
            Platform.runLater(() -> {
                resetTest();
                job.set(null);
                dossier.set(null);
                prompt.set("Select a work order and drive slowly onto the side slip plate");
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
        double toeLimit = Math.toDegrees(LIMIT / 1000.0);
        for (AxleResult r : results) {
            String g = r.axle().label;
            Measurements.add(x, g, "Drive-over speed", f1(r.speedKmh()), f1(r.speedKmh()), f1(V_MIN), f1(V_MAX), "km/h", true);
            Measurements.add(x, g, "Lateral plate travel", "0.0", f1(r.travelMm()), f1(-LIMIT * plateLength), f1(LIMIT * plateLength), "mm", ok(r.slip()));
            Measurements.add(x, g, "Side slip", signed(r.firstSlip()), signed(r.slip()), "-" + f1(LIMIT), "+" + f1(LIMIT), "m/km", ok(r.slip()));
            Measurements.add(x, g, "Toe equivalent", f2(Math.toDegrees(r.firstSlip() / 1000.0)), f2(r.toeDeg()), f2(-toeLimit), f2(toeLimit), "°", ok(r.slip()));
        }
        Measurements.add(x, "Vehicle", "Plate length", f2(plateLength), f2(plateLength), f2(plateLength), f2(plateLength), "m", true);
        Measurements.add(x, "Vehicle", "Rejected drive-overs", "0", String.valueOf(rejected.get()), "0", "3", "runs", true);
        Measurements.add(x, "Vehicle", "Result", ok ? "OK" : "NOT OK", ok ? "OK" : "NOT OK", "OK", "OK", "verdict", ok);
        x.append("</MEASUREMENTS>");
        return x.toString();
    }

    public static String signed(double v) { return (v >= 0 ? "+" : "") + String.format(Locale.US, "%.1f", v); }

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
