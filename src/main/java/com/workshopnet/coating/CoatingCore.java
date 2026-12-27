package com.workshopnet.coating;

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
 * Paint / coating thickness survey — Workshop-Net DId AWNTXCT000.
 * <p>
 * Dual-probe gauge: magnetic induction on steel (Fe), eddy current on aluminium (NFe), automatic substrate
 * detection incl. galvanised steel (Fe+Zn). Workflow: vehicle and panel materials from the on-tool database →
 * zero on the Fe / NFe plates and verify with reference foils → measure every panel at 5 points (4 corners +
 * centre) → classify each panel against the factory reference band (thin / original / repainted / filler /
 * replaced) → body map and protocol. Plastic parts (bumpers) cannot be measured with Fe / NFe probes.
 */
public class CoatingCore {

    public static final String FAMILY = "AWNTXCT";
    public static final String DID = "AWNTXCT000";
    public static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    public static final DateTimeFormatter HM = DateTimeFormatter.ofPattern("HH:mm:ss");
    public static final int POINTS = 5;

    public enum Phase { IDLE, SETUP, CALIBRATE, MEASURE, DECISION, RESULT }

    public enum Substrate { FE("Fe · steel"), NFE("NFe · aluminium"), ZN("Fe+Zn · galvanised steel"), PLASTIC("Plastic (not measurable)");
        public final String label;
        Substrate(String l) { label = l; } }

    public enum Verdict { NONE("not measured"), THIN("thin — polished / clear coat worn"), ORIGINAL("original paint"),
        REPAINT("repainted (second paint layer)"), FILLER("repainted with body filler"), HEAVY("heavy filler / major repair"), REPLACED("panel replaced"), NA("not measurable");
        public final String label;
        Verdict(String l) { label = l; } }

    public enum Decision { NONE, CAL_FAIL, OUTLIER, SUBSTRATE }

    public enum Mode { SINGLE("Single"), CONTINUOUS("Continuous (max)"), AVERAGE("Average of 5");
        public final String label;
        Mode(String l) { label = l; } }

    public record Technician(String name, String role) {}

    /** Car body panel. x/y/w/h are the position on the unfolded body map (0..1). */
    public static final class Panel {
        public final String id, name;
        public final double x, y, w, h;
        public Substrate material;
        public final double[] points = new double[POINTS];
        public final Substrate[] sub = new Substrate[POINTS];
        public int measured;
        public String note = "";
        public boolean substrateConfirmed;
        Panel(String id, String name, double x, double y, double w, double h, Substrate m) { this.id = id; this.name = name; this.x = x; this.y = y; this.w = w; this.h = h; this.material = m; }
        public boolean measurable() { return material != Substrate.PLASTIC; }
        public boolean done() { return !measurable() || measured >= POINTS; }
        public double avg() { if (measured == 0) return Double.NaN; double s = 0; for (int i = 0; i < measured; i++) s += points[i]; return s / measured; }
        public double max() { double m = 0; for (int i = 0; i < measured; i++) m = Math.max(m, points[i]); return measured == 0 ? Double.NaN : m; }
        public double min() { double m = 1e9; for (int i = 0; i < measured; i++) m = Math.min(m, points[i]); return measured == 0 ? Double.NaN : m; }
    }

    // ------------------------------------------------------------------ state

    public final String model;
    public final OilSync sync;
    public final ObservableList<OilJob> jobs = FXCollections.observableArrayList();
    public final ObservableList<String> log = FXCollections.observableArrayList();
    public final List<Technician> technicians = List.of(new Technician("Max Mustermann", "Master technician"),
            new Technician("Sandra Keller", "Vehicle appraiser"), new Technician("Tobias Reiter", "Body technician"));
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

    /** Body type, wheelbase and paint from the vehicle master data (3D view). */

    public String vBody = "", vWheelbase = "", vColor = "";

    public String make = "", variant = "", vin = "", plate = "", year = "", color = "", mileage = "";
    public double refMin = 90, refMax = 160;
    public Mode mode = Mode.SINGLE;
    public final List<Panel> panels = new ArrayList<>();
    public Panel current;
    public int point;

    // calibration
    public boolean zeroFe, zeroNfe, foilFe, foilNfe;
    public double foilFeRead = Double.NaN, foilNfeRead = Double.NaN;
    public static final double FOIL = 250;
    private double probeErr;

    // live probe
    public double live = Double.NaN;
    public Substrate liveSub;
    public String task = "";
    public double taskT, taskDur;
    private Runnable taskDone;
    public boolean auto;

    // seeded truth
    private final Map<String, double[]> truth = new HashMap<>();
    private final Map<String, Substrate> truthSub = new HashMap<>();
    private final Preferences prefs;
    private final ScheduledExecutorService bg = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "coat-netman");
        t.setDaemon(true);
        return t;
    });
    private Consumer<String> notifier = s -> { };
    private AnimationTimer timer;
    private LocalDateTime started;
    private Random rnd = new Random();
    public int surveys;
    private String scenario = "";

    public CoatingCore(String model, String host, int port, String dLoc, String prefsNode) {
        this.model = model;
        this.sync = new OilSync(host, port, dLoc, FAMILY, DID);
        this.prefs = Preferences.userRoot().node(prefsNode + "/" + dLoc);
        speed.set(prefs.getDouble("speed", 1.0));
        String tech = prefs.get("technician", technicians.get(1).name());
        technician.set(technicians.stream().filter(x -> x.name().equals(tech)).findFirst().orElse(technicians.get(1)));
        technician.addListener((o, a, b) -> { if (b != null) prefs.put("technician", b.name()); });
        speed.addListener((o, a, b) -> prefs.putDouble("speed", b.doubleValue()));
        surveys = prefs.getInt("surveys", 388);
    }

    public void setNotifier(Consumer<String> n) { notifier = n; }

    void toast(String s) { notifier.accept(s); }

    // ------------------------------------------------------------------ NETMAN

    public void start() {
        bg.scheduleWithFixedDelay(this::refresh, 0, 10, TimeUnit.SECONDS);
        bg.scheduleWithFixedDelay(() -> sync.heartbeat(model + (job.get() != null && phase.get() != Phase.IDLE ? " · paint survey " + job.get().orderNo() : " · ready")),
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

    // ------------------------------------------------------------------ vehicle

    public boolean select(OilJob j) {
        if (busy()) return false;
        if (j.state() == OilJob.State.TAKEN) { toast("Order " + j.orderNo() + " is already on " + j.takenBy()); return false; }
        if (j.state() == OilJob.State.DONE) { toast("Paint survey of order " + j.orderNo() + " is already done."); return false; }
        reset();
        job.set(j);
        bg.execute(() -> {
            Dossier d = null;
            try { d = sync.dossier(j.orderNo()); } catch (Exception ignored) { }
            Dossier fd = d;
            Platform.runLater(() -> {
                vehicle(fd, j, seeded("CT160:" + j.orderNo() + "/" + j.position()));
                phase.set(Phase.SETUP);
                prompt.set("Check vehicle, colour and panel materials, then zero and verify the gauge");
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
        prompt.set("Survey without work order — check the vehicle data");
        bump();
    }

    public boolean busy() { return !task.isEmpty() || phase.get() == Phase.DECISION; }

    private void vehicle(Dossier d, OilJob j, Random r) {
        rnd = new Random(r.nextLong());
        String m = j == null ? "Audi A4 Avant (B9)" : Objects.toString(j.model(), "");
        make = d != null && d.v("make") != null ? d.v("make") : m.contains(" ") ? m.substring(0, m.indexOf(' ')) : m;
        vBody = d != null && d.v("body") != null ? d.v("body") : "";
        vWheelbase = d != null && d.v("wheelbase") != null ? d.v("wheelbase") : "";
        vColor = d != null && d.v("color") != null ? d.v("color") : "";
        variant = d != null && d.v("variant") != null ? d.v("variant") : m.contains(" ") ? m.substring(m.indexOf(' ') + 1) : m;
        vin = j != null && j.vin() != null && !j.vin().isBlank() ? j.vin() : "WAUZZZF41KA000417";
        plate = j == null ? "" : Objects.toString(j.plate(), "");
        String fr = d == null ? null : d.v("first_registration");
        year = fr != null && fr.length() >= 4 ? fr.substring(0, 4) : "2019";
        color = d == null || d.v("color") == null ? "Metallic" : d.v("color");
        mileage = d == null || d.v("mileage") == null ? "" : d.v("mileage");
        String all = (make + " " + variant).toLowerCase();
        boolean alu = all.contains("w213") || all.contains("e 220") || all.contains("e65") || all.contains("a4");
        refMin = all.contains("e65") || all.contains("bmw") ? 100 : all.contains("mercedes") ? 95 : all.contains("ford") ? 85 : 80;
        refMax = refMin + (all.contains("mercedes") || all.contains("bmw") ? 80 : 70);
        buildPanels(alu, all);
        // scenario
        double x = r.nextDouble();
        scenario = x < 0.25 ? "ACCIDENT" : x < 0.50 ? "REPAINT" : x < 0.65 ? "POLISHED" : x < 0.8 ? "REPLACED" : "";
        List<Panel> meas = panels.stream().filter(Panel::measurable).toList();
        Panel a = meas.get(r.nextInt(meas.size())), b = meas.get(r.nextInt(meas.size()));
        probeErr = r.nextDouble() < 0.3 ? 9 + r.nextDouble() * 6 : (r.nextDouble() - 0.5) * 3;
        for (Panel p : panels) {
            double base = refMin + (refMax - refMin) * (0.25 + r.nextDouble() * 0.45);
            double[] t = new double[POINTS];
            for (int i = 0; i < POINTS; i++) t[i] = base + (r.nextDouble() - 0.5) * 18;
            truth.put(p.id, t);
            truthSub.put(p.id, p.material);
        }
        switch (scenario) {
            case "ACCIDENT" -> {
                Panel n = neighbour(a);
                for (Panel p : List.of(a, n)) { double[] t = truth.get(p.id); for (int i = 0; i < POINTS; i++) t[i] = 230 + r.nextDouble() * 70; }
                double[] t = truth.get(a.id);
                t[2] = 650 + r.nextDouble() * 500; t[3] = 420 + r.nextDouble() * 200;
            }
            case "REPAINT" -> { double[] t = truth.get(a.id); for (int i = 0; i < POINTS; i++) t[i] = 220 + r.nextDouble() * 70; }
            case "POLISHED" -> { double[] t = truth.get(a.id); for (int i = 0; i < POINTS; i++) t[i] = 55 + r.nextDouble() * 15; }
            case "REPLACED" -> {
                if (a.material == Substrate.FE) truthSub.put(a.id, Substrate.ZN);
                double[] t = truth.get(a.id); for (int i = 0; i < POINTS; i++) t[i] = refMin + 40 + r.nextDouble() * 30;
            }
            default -> { }
        }
        if (!scenario.isEmpty() && r.nextDouble() < 0.5 && b != a) { double[] t = truth.get(b.id); for (int i = 0; i < POINTS; i++) t[i] = 190 + r.nextDouble() * 40; }
        current = panels.stream().filter(Panel::measurable).findFirst().orElse(null);
        point = 0;
    }

    private Panel neighbour(Panel a) {
        return switch (a.id) {
            case "FLW" -> byId("FLD"); case "FLD" -> byId("RLD"); case "RLD" -> byId("RLQ"); case "RLQ" -> byId("RLD");
            case "FRW" -> byId("FRD"); case "FRD" -> byId("RRD"); case "RRD" -> byId("RRQ"); case "RRQ" -> byId("RRD");
            case "BON" -> byId("FLW"); case "ROOF" -> byId("BON"); case "BOOT" -> byId("RLQ"); case "LS" -> byId("FLD"); case "RS" -> byId("FRD");
            default -> a;
        };
    }

    public Panel byId(String id) { return panels.stream().filter(p -> p.id.equals(id)).findFirst().orElse(null); }

    private void buildPanels(boolean alu, String all) {
        panels.clear();
        Substrate front = alu ? Substrate.NFE : Substrate.FE;
        // unfolded body map: left side top row, roof/bonnet/boot middle, right side bottom row
        panels.add(new Panel("FB", "Front bumper", 0.02, 0.36, 0.07, 0.28, Substrate.PLASTIC));
        panels.add(new Panel("BON", "Bonnet", 0.10, 0.34, 0.20, 0.32, front));
        panels.add(new Panel("ROOF", "Roof", 0.42, 0.34, 0.24, 0.32, Substrate.FE));
        panels.add(new Panel("BOOT", all.contains("avant") || all.contains("galaxy") || all.contains("golf") || all.contains("scénic") || all.contains("astra") ? "Tailgate" : "Boot lid",
                0.78, 0.34, 0.11, 0.32, alu && all.contains("w213") ? Substrate.NFE : Substrate.FE));
        panels.add(new Panel("RB", "Rear bumper", 0.91, 0.36, 0.07, 0.28, Substrate.PLASTIC));
        panels.add(new Panel("FLW", "Front left wing", 0.10, 0.04, 0.17, 0.25, front));
        panels.add(new Panel("FLD", "Front left door", 0.28, 0.04, 0.20, 0.25, Substrate.FE));
        panels.add(new Panel("RLD", "Rear left door", 0.49, 0.04, 0.18, 0.25, Substrate.FE));
        panels.add(new Panel("RLQ", "Rear left quarter panel", 0.68, 0.04, 0.20, 0.25, Substrate.FE));
        panels.add(new Panel("LS", "Left sill", 0.28, 0.29, 0.39, 0.04, Substrate.FE));
        panels.add(new Panel("RS", "Right sill", 0.28, 0.67, 0.39, 0.04, Substrate.FE));
        panels.add(new Panel("FRW", "Front right wing", 0.10, 0.71, 0.17, 0.25, front));
        panels.add(new Panel("FRD", "Front right door", 0.28, 0.71, 0.20, 0.25, Substrate.FE));
        panels.add(new Panel("RRD", "Rear right door", 0.49, 0.71, 0.18, 0.25, Substrate.FE));
        panels.add(new Panel("RRQ", "Rear right quarter panel", 0.68, 0.71, 0.20, 0.25, Substrate.FE));
    }

    public void setReference(double min, double max) { if (phase.get() == Phase.SETUP || phase.get() == Phase.CALIBRATE) { refMin = min; refMax = Math.max(min + 10, max); bump(); } }

    public void setMode(Mode m) { mode = m; bump(); }

    public void begin() {
        if (phase.get() != Phase.SETUP) return;
        if (job.get() != null && !claim()) return;
        started = LocalDateTime.now();
        phase.set(Phase.CALIBRATE);
        prompt.set("Zero the probe on the Fe and NFe plates, then verify with the " + f0(FOIL) + " µm reference foil");
        log("Survey started · " + make + " " + variant + " · factory reference " + f0(refMin) + "–" + f0(refMax) + " µm");
        bump();
    }

    // ------------------------------------------------------------------ calibration

    private void run(String label, double dur, Runnable done) { task = label; taskT = 0; taskDur = dur; taskDone = done; bump(); }

    private void step(double dt) {
        if (!task.isEmpty()) {
            taskT += dt;
            if (taskT >= taskDur) { Runnable d = taskDone; task = ""; taskDone = null; if (d != null) d.run(); bump(); }
        }
    }

    public void zero(Substrate s) {
        if (phase.get() != Phase.CALIBRATE || !task.isEmpty()) return;
        run("Zeroing on the " + (s == Substrate.FE ? "Fe" : "NFe") + " plate…", 1.5, () -> {
            if (s == Substrate.FE) zeroFe = true; else zeroNfe = true;
            live = 0; liveSub = s;
            log("Zero " + (s == Substrate.FE ? "Fe" : "NFe") + " · 0.0 µm");
        });
    }

    public void verifyFoil(Substrate s) {
        if (phase.get() != Phase.CALIBRATE || !task.isEmpty()) return;
        if (s == Substrate.FE && !zeroFe || s == Substrate.NFE && !zeroNfe) { toast("Zero the probe on the " + (s == Substrate.FE ? "Fe" : "NFe") + " plate first"); return; }
        run("Measuring the " + f0(FOIL) + " µm foil on " + (s == Substrate.FE ? "Fe" : "NFe") + "…", 1.5, () -> {
            double read = Math.round((FOIL + (s == Substrate.FE ? probeErr : probeErr * 0.6) + (rnd.nextDouble() - 0.5)) * 10) / 10.0;
            live = read; liveSub = s;
            if (s == Substrate.FE) { foilFeRead = read; foilFe = true; } else { foilNfeRead = read; foilNfe = true; }
            log("Foil " + f0(FOIL) + " µm on " + (s == Substrate.FE ? "Fe" : "NFe") + ": " + f1(read) + " µm (tolerance ±" + f1(tol(FOIL)) + ")");
            if (Math.abs(read - FOIL) > tol(FOIL)) {
                decision.set(Decision.CAL_FAIL);
                phase.set(Phase.DECISION);
                prompt.set("Foil reading " + f1(read) + " µm outside ±" + f1(tol(FOIL)) + " µm — clean the probe and the foil, adjust (2-point calibration) and repeat");
            } else if (calibrated()) prompt.set("Gauge verified — start measuring: 5 points per panel (4 corners + centre)");
        });
    }

    /** Gauge accuracy ±(3 % + 2 µm). */
    public static double tol(double v) { return 0.03 * v + 2; }

    public boolean calibrated() { return zeroFe && zeroNfe && foilFe && foilNfe && Math.abs(foilFeRead - FOIL) <= tol(FOIL) && Math.abs(foilNfeRead - FOIL) <= tol(FOIL); }

    public void adjust() {
        if (decision.get() != Decision.CAL_FAIL) return;
        probeErr = (rnd.nextDouble() - 0.5) * 2;
        foilFe = foilNfe = false;
        foilFeRead = foilNfeRead = Double.NaN;
        decision.set(Decision.NONE);
        phase.set(Phase.CALIBRATE);
        log("2-point calibration (0 / " + f0(FOIL) + " µm) adjusted");
        prompt.set("Calibration adjusted — verify the foil on Fe and NFe again");
        bump();
    }

    public void startMeasuring() {
        if (phase.get() != Phase.CALIBRATE || !task.isEmpty()) return;
        if (!calibrated()) { toast("Zero and verify the gauge on Fe and NFe first"); return; }
        phase.set(Phase.MEASURE);
        prompt.set("Measure " + current.name + " — point 1 of 5 (" + pointName(0) + ")");
        bump();
    }

    // ------------------------------------------------------------------ measuring

    public static String pointName(int i) { return switch (i) { case 0 -> "upper front corner"; case 1 -> "upper rear corner"; case 2 -> "centre"; case 3 -> "lower front corner"; default -> "lower rear corner"; }; }

    public void choose(Panel p) {
        if (phase.get() != Phase.MEASURE || !task.isEmpty()) return;
        current = p;
        point = p.measured;
        prompt.set(p.measurable() ? "Measure " + p.name + " — point " + Math.min(POINTS, point + 1) + " of 5" : p.name + ": plastic — not measurable with Fe/NFe probe (visual assessment only)");
        bump();
    }

    public void measurePoint() {
        if (phase.get() != Phase.MEASURE || !task.isEmpty() || current == null) return;
        Panel p = current;
        if (!p.measurable()) { toast(p.name + " is plastic — use visual assessment"); nextPanel(); return; }
        if (p.measured >= POINTS) { nextPanel(); return; }
        int i = p.measured;
        run("Probe on " + p.name + " · " + pointName(i) + "…", 0.7, () -> {
            double t = truth.get(p.id)[i];
            double read = Math.max(1, Math.round((t + (rnd.nextDouble() - 0.5) * 4 + probeErr * t / FOIL) * 10) / 10.0);
            Substrate s = truthSub.get(p.id);
            p.points[i] = read;
            p.sub[i] = s;
            p.measured++;
            live = read;
            liveSub = s;
            point = p.measured;
            log(p.name + " P" + (i + 1) + ": " + f1(read) + " µm · " + s.label);
            if (s != p.material && !p.substrateConfirmed) {
                decision.set(Decision.SUBSTRATE);
                phase.set(Phase.DECISION);
                prompt.set(p.name + ": substrate " + s.label + " detected, database says " + p.material.label + " — panel probably replaced");
                auto = false;
                return;
            }
            if (p.measured >= 3) {
                double med = median(p);
                if (read > med * 2.5 && read > 300 && !p.note.contains("outlier")) {
                    decision.set(Decision.OUTLIER);
                    phase.set(Phase.DECISION);
                    prompt.set(p.name + " P" + (i + 1) + ": " + f0(read) + " µm is " + f1(read / med) + "× the panel median — local filler spot? Repeat the point or accept");
                    auto = false;
                    return;
                }
            }
            if (p.measured >= POINTS) {
                log(p.name + " → " + verdict(p).label + " (avg " + f0(p.avg()) + " µm, max " + f0(p.max()) + " µm)");
                nextPanel();
            } else prompt.set("Measure " + p.name + " — point " + (p.measured + 1) + " of 5 (" + pointName(p.measured) + ")");
            if (auto && phase.get() == Phase.MEASURE) measurePoint();
        });
    }

    private static double median(Panel p) {
        double[] a = Arrays.copyOf(p.points, p.measured);
        Arrays.sort(a);
        return a[a.length / 2];
    }

    public void measurePanel() { auto = true; measurePoint(); }

    private void nextPanel() {
        Panel n = panels.stream().filter(x -> x.measurable() && x.measured < POINTS).findFirst().orElse(null);
        if (n == null) { auto = false; prompt.set("All panels measured — review the body map and finish the survey"); bump(); return; }
        current = n;
        point = n.measured;
        prompt.set("Measure " + n.name + " — point " + (point + 1) + " of 5 (" + pointName(point) + ")");
        bump();
    }

    public void repeatPoint() {
        if (decision.get() != Decision.OUTLIER) return;
        Panel p = current;
        p.measured--;
        double[] t = truth.get(p.id);
        // re-measure: filler spot is real → same value range; probe-tilt artefacts disappear
        decision.set(Decision.NONE);
        phase.set(Phase.MEASURE);
        p.note = t[p.measured] > 300 ? "outlier repeated — confirmed (local filler)" : "outlier repeated";
        log(p.name + " P" + (p.measured + 1) + " repeated");
        measurePoint();
    }

    public void acceptOutlier() {
        if (decision.get() != Decision.OUTLIER) return;
        Panel p = current;
        p.note = "outlier accepted (local filler)";
        decision.set(Decision.NONE);
        phase.set(Phase.MEASURE);
        log(p.name + ": local filler spot accepted");
        if (p.measured >= POINTS) nextPanel(); else prompt.set("Measure " + p.name + " — point " + (p.measured + 1) + " of 5");
        bump();
    }

    public void confirmSubstrate(boolean replaced) {
        if (decision.get() != Decision.SUBSTRATE) return;
        Panel p = current;
        p.substrateConfirmed = true;
        if (replaced) p.note = (p.note.isBlank() ? "" : p.note + "; ") + "substrate differs — replaced panel";
        decision.set(Decision.NONE);
        phase.set(Phase.MEASURE);
        log(p.name + ": " + (replaced ? "replaced panel confirmed" : "substrate accepted"));
        if (p.measured >= POINTS) nextPanel(); else prompt.set("Measure " + p.name + " — point " + (p.measured + 1) + " of 5");
        bump();
    }

    public void clearPanel(Panel p) {
        if (phase.get() != Phase.MEASURE || !task.isEmpty()) return;
        p.measured = 0;
        p.note = "";
        p.substrateConfirmed = false;
        choose(p);
    }

    public boolean allDone() { return panels.stream().allMatch(Panel::done); }

    public void finish() {
        if (phase.get() != Phase.MEASURE || !task.isEmpty()) return;
        if (!allDone()) { toast("Measure all panels first (" + panels.stream().filter(p -> !p.done()).count() + " open)"); return; }
        phase.set(Phase.RESULT);
        surveys++;
        prefs.putInt("surveys", surveys);
        prompt.set(passed() ? "No repair indications — send the protocol" : "Repair indications found — " + diagnosis());
        log("Survey finished · " + summary());
        bump();
    }

    // ------------------------------------------------------------------ evaluation

    public Verdict verdict(Panel p) {
        if (!p.measurable()) return Verdict.NA;
        if (p.measured == 0) return Verdict.NONE;
        boolean zn = false;
        for (int i = 0; i < p.measured; i++) if (p.sub[i] != p.material) zn = true;
        double avg = p.avg(), max = p.max();
        if (max > 1000) return Verdict.HEAVY;
        if (max > 300) return Verdict.FILLER;
        if (avg > refMax * 1.3) return Verdict.REPAINT;
        if (zn) return Verdict.REPLACED;
        if (avg < refMin * 0.75) return Verdict.THIN;
        return Verdict.ORIGINAL;
    }

    public long count(Verdict v) { return panels.stream().filter(p -> verdict(p) == v).count(); }

    public String summary() {
        return count(Verdict.ORIGINAL) + " original · " + count(Verdict.THIN) + " thin · " + count(Verdict.REPAINT) + " repainted · "
                + (count(Verdict.FILLER) + count(Verdict.HEAVY)) + " filler · " + count(Verdict.REPLACED) + " replaced · " + count(Verdict.NA) + " plastic";
    }

    public boolean passed() { return count(Verdict.FILLER) + count(Verdict.HEAVY) + count(Verdict.REPLACED) == 0; }

    public String diagnosis() {
        List<String> l = new ArrayList<>();
        for (Panel p : panels) {
            Verdict v = verdict(p);
            if (v == Verdict.FILLER || v == Verdict.HEAVY || v == Verdict.REPLACED || v == Verdict.REPAINT || v == Verdict.THIN)
                l.add(p.name + ": " + v.label + " (max " + f0(p.max()) + " µm)");
        }
        if (l.isEmpty()) return "All measured panels within the factory band " + f0(refMin) + "–" + f0(refMax) + " µm — original paint";
        return String.join("; ", l);
    }

    // ------------------------------------------------------------------ protocol

    public void post(Runnable after) {
        if (phase.get() != Phase.RESULT) return;
        OilJob j = job.get();
        boolean ok = passed();
        if (j == null) {
            toast("Survey finished (" + (ok ? "OK" : "NOT OK") + ") — no work order, nothing sent to the DMS");
            reset(); prompt.set("Select a work order"); bump();
            if (after != null) after.run();
            return;
        }
        String xml = payload(ok);
        bg.execute(() -> {
            try {
                sync.storeResult(j, ok, xml);
                Platform.runLater(() -> toast("Paint survey of order " + j.orderNo() + " sent to the DMS (" + (ok ? "OK" : "NOT OK") + ")"));
            } catch (Exception e) {
                Platform.runLater(() -> toast("NETMAN: " + e.getMessage()));
            }
            refresh();
            Platform.runLater(() -> { reset(); job.set(null); prompt.set("Select a work order"); bump(); if (after != null) after.run(); });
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
        String spec = make + " " + variant + " · " + year + " · " + color + " · factory band " + f0(refMin) + "–" + f0(refMax) + " µm · VIN " + vin;
        LocalDateTime fin = LocalDateTime.now();
        StringBuilder x = new StringBuilder();
        x.append("<MEASUREMENTS TECHNICIAN=\"").append(esc(technician.get().name())).append("\" STATION=\"").append(sync.dLoc())
                .append("\" MODEL=\"").append(esc(model)).append("\" WORKSHOP=\"WorkshopNet Service Center\" SPEC=\"").append(esc(spec))
                .append("\" STARTED=\"").append((started == null ? fin : started).format(TS)).append("\" FINISHED=\"").append(fin.format(TS)).append("\">");
        String g = "Gauge";
        Measurements.add(x, g, "Zero Fe / NFe", "0.0", "0.0", "0.0", "0.0", "µm", zeroFe && zeroNfe);
        Measurements.add(x, g, "Reference foil on Fe", f1(FOIL), f1(foilFeRead), f1(FOIL - tol(FOIL)), f1(FOIL + tol(FOIL)), "µm", Math.abs(foilFeRead - FOIL) <= tol(FOIL));
        Measurements.add(x, g, "Reference foil on NFe", f1(FOIL), f1(foilNfeRead), f1(FOIL - tol(FOIL)), f1(FOIL + tol(FOIL)), "µm", Math.abs(foilNfeRead - FOIL) <= tol(FOIL));
        Measurements.add(x, g, "Factory reference band", f0(refMin) + "–" + f0(refMax), f0(refMin) + "–" + f0(refMax), f0(refMin), f0(refMax), "µm", true);
        for (Panel p : panels) {
            Verdict v = verdict(p);
            if (!p.measurable()) {
                Measurements.add(x, "Body panels", p.name, "plastic", "visual only", "plastic", "plastic", "material", true);
                continue;
            }
            boolean good = v == Verdict.ORIGINAL || v == Verdict.THIN || v == Verdict.REPAINT;
            Measurements.add(x, "Body panels", p.name + " · average", f0((refMin + refMax) / 2), f0(p.avg()), f0(refMin), f0(refMax), "µm", good);
            Measurements.add(x, "Body panels", p.name + " · max / assessment", f0(refMax), f0(p.max()) + " µm · " + v.label + (p.note.isBlank() ? "" : " · " + p.note),
                    f0(refMin), f0(refMax), "µm", good);
        }
        Measurements.add(x, "Result", "Panels", "15", summary(), "15", "15", "count", true);
        Measurements.add(x, "Result", "Assessment", ok ? "no repair indication" : "repair indication", diagnosis(), "original paint", "original paint", "verdict", ok);
        Measurements.add(x, "Result", "Overall result", ok ? "OK" : "NOT OK", ok ? "OK" : "NOT OK", "OK", "OK", "verdict", ok);
        x.append("</MEASUREMENTS>");
        return x.toString();
    }

    // ------------------------------------------------------------------ helpers

    private void reset() {
        phase.set(Phase.IDLE);
        decision.set(Decision.NONE);
        panels.clear();
        truth.clear();
        truthSub.clear();
        current = null;
        point = 0;
        zeroFe = zeroNfe = foilFe = foilNfe = false;
        foilFeRead = foilNfeRead = Double.NaN;
        live = Double.NaN;
        liveSub = null;
        task = "";
        taskDone = null;
        auto = false;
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

    public String condition() { return "scenario=" + (scenario.isBlank() ? "clean" : scenario) + " probeErr=" + f1(probeErr) + " band=" + f0(refMin) + "-" + f0(refMax); }

    public static String f1(double v) { return Double.isNaN(v) ? "0.0" : String.format(Locale.US, "%.1f", v); }

    public static String f0(double v) { return Double.isNaN(v) ? "0" : String.format(Locale.US, "%.0f", v); }

    static String esc(String s) { return s == null ? "" : s.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;"); }

    public void shutdown() {
        if (timer != null) timer.stop();
        sync.stop();
        bg.shutdownNow();
        sync.logout();
    }
}
