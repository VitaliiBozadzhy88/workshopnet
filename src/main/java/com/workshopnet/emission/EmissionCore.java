package com.workshopnet.emission;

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
 * Exhaust emission test engine (German AU procedure) shared by both emission station apps:
 * vehicle identification with limits, visual inspection, device checks (zero, leak, HC residue,
 * opacimeter heat-up), engine temperature, OBD, idle speed, then for petrol the gas analysis at
 * increased idle (CO, CO2, HC, O2, lambda) and for diesel cut-off speed, free accelerations with
 * opacity k and particle count (Euro 6). Posts the protocol to the work order (DId family AWNTXEM).
 */
public class EmissionCore {

    public static final String FAMILY = "AWNTXEM";
    public static final String DID = "AWNTXEM000";
    public static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    public enum Fuel { PETROL, DIESEL }

    public enum Step {
        ID("Vehicle identification"), VISUAL("Visual inspection"), PREP("Device check"), TEMP("Engine temperature"),
        OBD("OBD check"), IDLE("Idle speed"), HIGH_IDLE("Increased idle — gas analysis"), CUTOFF("Cut-off speed"),
        FREE_ACC("Free accelerations — opacity"), PN("Particle count"), RESULT("Result");
        public final String label;
        Step(String l) { label = l; }
    }

    /** Status of one test step. */
    public enum State { OPEN, RUNNING, PASSED, FAILED }

    public record Technician(String name, String role) {}

    /** Limits for the vehicle (from the AU data for its emission class). */
    public record Limits(double idleMin, double idleMax, double hiMin, double hiMax, double coMax, double lambdaMin, double lambdaMax,
                         double cutMin, double cutMax, double kMax, double pnMax, double oilMin) {}

    public record Acceleration(int no, double k, double rpmMax, double secondsToCutoff) {}

    // ------------------------------------------------------------------ state

    public final String model;
    public final OilSync sync;
    public final ObservableList<OilJob> jobs = FXCollections.observableArrayList();
    public final List<Technician> technicians = List.of(new Technician("Max Mustermann", "AU-certified master"),
            new Technician("Tobias Reiter", "AU-certified technician"), new Technician("Ayse Demir", "AU-certified technician"));
    public final BooleanProperty online = new SimpleBooleanProperty(false);
    public final StringProperty status = new SimpleStringProperty("Connecting…");
    public final ObjectProperty<OilJob> job = new SimpleObjectProperty<>();
    public final ObjectProperty<Dossier> dossier = new SimpleObjectProperty<>();
    public final ObjectProperty<Technician> technician = new SimpleObjectProperty<>();
    public final ObjectProperty<Fuel> fuel = new SimpleObjectProperty<>(Fuel.PETROL);
    public final StringProperty euro = new SimpleStringProperty("Euro 6");
    public final ObjectProperty<Limits> limits = new SimpleObjectProperty<>();
    public final ObjectProperty<Step> step = new SimpleObjectProperty<>(Step.ID);
    public final Map<Step, ObjectProperty<State>> states = new EnumMap<>(Step.class);
    public final StringProperty prompt = new SimpleStringProperty("Select a work order");
    public final IntegerProperty tick = new SimpleIntegerProperty();
    public final DoubleProperty speed = new SimpleDoubleProperty(2);

    // live values
    public final DoubleProperty rpm = new SimpleDoubleProperty(), oilTemp = new SimpleDoubleProperty(20);
    public final DoubleProperty co = new SimpleDoubleProperty(), co2 = new SimpleDoubleProperty(), hc = new SimpleDoubleProperty();
    public final DoubleProperty o2 = new SimpleDoubleProperty(20.9), lambda = new SimpleDoubleProperty(), k = new SimpleDoubleProperty();
    public final DoubleProperty pn = new SimpleDoubleProperty();
    public final DoubleProperty stableSeconds = new SimpleDoubleProperty();
    public final BooleanProperty throttle = new SimpleBooleanProperty(false);
    /** Trend of the gas values / opacity: {t, co, hc/100, lambda, rpm/1000, k}. */
    public final List<double[]> trend = new ArrayList<>();
    public final ObservableList<Acceleration> accelerations = FXCollections.observableArrayList();

    // recorded values
    public final Map<String, String> visual = new LinkedHashMap<>();
    public final Map<String, Double> rec = new LinkedHashMap<>();
    /** First reading of each recorded value at the start of its measuring step (BEFORE column). */
    public final Map<String, Double> first = new LinkedHashMap<>();
    public final StringProperty obdMil = new SimpleStringProperty("—"), obdReadiness = new SimpleStringProperty("—"), obdDtc = new SimpleStringProperty("—");

    private final Preferences prefs;
    private final ScheduledExecutorService bg = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "emission-netman");
        t.setDaemon(true);
        return t;
    });
    private Consumer<String> notifier = s -> { };
    private AnimationTimer timer;
    private double t, stepTime, accTime;
    private boolean accRunning, accReady;
    private double accFactor = 1;
    private double accPeakK, accPeakRpm;
    private LocalDateTime started;
    // vehicle profile
    private double idleNominal = 760, cutNominal = 4800, lambdaNominal = 1.0, coNominal = 0.05, hcNominal = 25, kNominal = 0.18, pnNominal = 20000;
    private boolean milOn, readinessIncomplete;
    private String dtc = "";

    public EmissionCore(String model, String host, int port, String dLoc, String prefsNode) {
        this.model = model;
        this.sync = new OilSync(host, port, dLoc, FAMILY, DID);
        this.prefs = Preferences.userRoot().node(prefsNode + "/" + dLoc);
        for (Step s : Step.values()) states.put(s, new SimpleObjectProperty<>(State.OPEN));
        String tech = prefs.get("technician", technicians.getFirst().name());
        technician.set(technicians.stream().filter(x -> x.name().equals(tech)).findFirst().orElse(technicians.getFirst()));
        technician.addListener((o, a, b) -> { if (b != null) prefs.put("technician", b.name()); });
        speed.set(prefs.getDouble("speed", 2));
        speed.addListener((o, a, b) -> prefs.putDouble("speed", b.doubleValue()));
        profile(new Random(), "Euro 6", Fuel.PETROL);
    }

    public void setNotifier(Consumer<String> n) { notifier = n; }

    /** Steps of the current fuel type, in order. */
    public List<Step> sequence() {
        List<Step> l = new ArrayList<>(List.of(Step.ID, Step.VISUAL, Step.PREP, Step.TEMP, Step.OBD, Step.IDLE));
        if (fuel.get() == Fuel.PETROL) l.add(Step.HIGH_IDLE);
        else {
            l.add(Step.CUTOFF);
            l.add(Step.FREE_ACC);
            if (euro.get().contains("6")) l.add(Step.PN);
        }
        l.add(Step.RESULT);
        return l;
    }

    // ------------------------------------------------------------------ NETMAN

    public void start() {
        bg.scheduleWithFixedDelay(this::refresh, 0, 10, TimeUnit.SECONDS);
        bg.scheduleWithFixedDelay(() -> sync.heartbeat(model + (job.get() != null ? " · AU " + job.get().orderNo() : " · ready")), 1, 25, TimeUnit.SECONDS);
        sync.watchEvents(() -> bg.execute(this::refresh));
        timer = new AnimationTimer() {
            long last;

            @Override
            public void handle(long now) {
                if (last == 0) { last = now; return; }
                double dt = Math.min(0.1, (now - last) / 1e9) * speed.get();
                last = now;
                simulate(dt);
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
                status.set("NETMAN " + sync.endpoint() + " · " + list.stream().filter(j -> j.state() == OilJob.State.NEW).count() + " open AU");
            });
        } catch (Exception e) {
            Platform.runLater(() -> { online.set(false); status.set("NETMAN offline (" + sync.endpoint() + ")"); });
        }
    }

    /** Loads a job: claims it, reads the vehicle and prepares limits and the test sequence. */
    public boolean select(OilJob j) {
        if (j.state() != OilJob.State.MINE) {
            OilSync.Claim c = sync.claim(j);
            if (c.state() == OilSync.ClaimState.REJECTED) {
                notifier.accept("Order " + j.orderNo() + " is already on " + (c.takenBy() == null ? "another tester" : c.takenBy()));
                refreshNow();
                return false;
            }
            if (c.state() == OilSync.ClaimState.TAKEN) {
                j = new OilJob(j.orderNo(), j.position(), j.dId(), j.description(), j.plate(), j.model(), j.owner(), j.vin(), j.advisor(),
                        j.date(), OilJob.State.MINE, sync.dLoc());
                refreshNow();
            }
        }
        OilJob fj = j;
        reset();
        job.set(fj);
        fuel.set("AWNTXEM050".equals(fj.dId()) ? Fuel.DIESEL : Fuel.PETROL);
        started = LocalDateTime.now();
        bg.execute(() -> {
            Dossier d = null;
            try { d = sync.dossier(fj.orderNo()); } catch (Exception ignored) { }
            Dossier fd = d;
            Platform.runLater(() -> {
                if (fd != null && fd.v("fuel") != null) fuel.set(fd.v("fuel").toLowerCase(Locale.ROOT).contains("diesel") ? Fuel.DIESEL : Fuel.PETROL);
                String e = fd == null || fd.v("emission_class") == null ? "Euro 4" : fd.v("emission_class");
                euro.set(e);
                dossier.set(fd);
                profile(seeded(fj.orderNo() + "/" + fj.position()), e, fuel.get());
                go(Step.ID);
            });
        });
        return true;
    }

    /** Test without a work order (fuel chosen by the technician). */
    public void manual(Fuel f, String emissionClass) {
        reset();
        job.set(null);
        fuel.set(f);
        euro.set(emissionClass);
        started = LocalDateTime.now();
        profile(new Random(), emissionClass, f);
        go(Step.ID);
    }

    /** Stable per-order vehicle behaviour: the same order always shows the same engine. */
    private static Random seeded(String key) {
        long h = 1125899906842597L;
        for (char ch : key.toCharArray()) h = 31 * h + ch;
        h ^= h >>> 33; h *= 0xff51afd7ed558ccdL; h ^= h >>> 33; h *= 0xc4ceb9fe1a85ec53L; h ^= h >>> 33;
        return new Random(h);
    }

    private void profile(Random r, String e, Fuel f) {
        boolean e6 = e.contains("6"), e5 = e.contains("5");
        if (f == Fuel.PETROL) {
            idleNominal = 680 + r.nextInt(140);
            lambdaNominal = r.nextDouble() < 0.08 ? 0.93 + r.nextDouble() * 0.02 : 0.995 + r.nextDouble() * 0.012;
            coNominal = lambdaNominal < 0.97 ? 0.6 + r.nextDouble() * 0.8 : 0.01 + r.nextDouble() * 0.06;
            hcNominal = lambdaNominal < 0.97 ? 140 + r.nextInt(120) : 8 + r.nextInt(30);
            limits.set(new Limits(600, 900, 2500, 3000, 0.2, 0.97, 1.03, 0, 0, 0, 0, 60));
        } else {
            idleNominal = 740 + r.nextInt(120);
            cutNominal = 4600 + r.nextInt(500);
            double kMax = e6 ? 0.7 : e5 ? 1.5 : 2.5;
            kNominal = r.nextDouble() < 0.1 ? kMax * (1.1 + r.nextDouble() * 0.6) : kMax * (0.1 + r.nextDouble() * 0.35);
            pnNominal = r.nextDouble() < 0.08 ? 300_000 + r.nextInt(500_000) : 3_000 + r.nextInt(60_000);
            limits.set(new Limits(700, 950, 0, 0, 0, 0, 0, 4400, 5300, kMax, 250_000, 80));
        }
        milOn = r.nextDouble() < 0.06;
        readinessIncomplete = r.nextDouble() < 0.05;
        dtc = milOn ? (f == Fuel.PETROL ? "P0171 System too lean (bank 1)" : "P2002 DPF efficiency below threshold") : "";
    }

    private void reset() {
        for (Step s : Step.values()) states.get(s).set(State.OPEN);
        rec.clear();
        first.clear();
        visual.clear();
        accelerations.clear();
        accRunning = false;
        accReady = false;
        trend.clear();
        obdMil.set("—");
        obdReadiness.set("—");
        obdDtc.set("—");
        rpm.set(0);
        oilTemp.set(20 + Math.random() * 40);
        co.set(0); co2.set(0); hc.set(0); o2.set(20.9); lambda.set(0); k.set(0); pn.set(0);
        stableSeconds.set(0);
        t = 0;
        step.set(Step.ID);
    }

    // ------------------------------------------------------------------ sequence control

    public void go(Step s) {
        step.set(s);
        stepTime = 0;
        stableSeconds.set(0);
        if (states.get(s).get() == State.OPEN) states.get(s).set(State.RUNNING);
        prompt.set(switch (s) {
            case ID -> "Check vehicle data and limits, then continue";
            case VISUAL -> "Visual inspection: exhaust system, MIL lamp, smoke — confirm each item";
            case PREP -> fuel.get() == Fuel.PETROL ? "Device check: zero calibration, leak test, HC residue — probe in fresh air"
                    : "Device check: opacimeter heat-up and zero — probe in fresh air";
            case TEMP -> "Insert the oil temperature probe; run the engine until ≥ " + (int) limits.get().oilMin() + " °C";
            case OBD -> "Connect the OBD cable — reading MIL status, readiness codes and fault memory";
            case IDLE -> "Engine at idle — measuring idle speed";
            case HIGH_IDLE -> "Insert the exhaust probe. Hold the engine at " + (int) limits.get().hiMin() + "–" + (int) limits.get().hiMax() + " rpm (hold THROTTLE)";
            case CUTOFF -> "Full throttle until the governor cuts off, then release";
            case FREE_ACC -> "Free accelerations: full throttle (hold) until cut-off, release, wait for idle — at least 3 times";
            case PN -> "Particle counter probe in the tailpipe — engine at idle, measuring 30 s";
            case RESULT -> passed() ? "AU passed — send the protocol to the DMS" : "AU NOT passed — send the protocol to the DMS";
        });
        if (s == Step.RESULT) states.get(Step.RESULT).set(passed() ? State.PASSED : State.FAILED);
    }

    /** Continues to the next step when the current one is complete. */
    public void next() {
        Step s = step.get();
        State st = states.get(s).get();
        if (s == Step.ID) states.get(s).set(State.PASSED);
        if (s == Step.VISUAL) {
            if (visual.size() < visualItems().size()) { notifier.accept("Confirm all visual inspection items"); return; }
            states.get(s).set(visual.containsValue("Not OK") ? State.FAILED : State.PASSED);
        }
        if (s == Step.FREE_ACC && accelerations.size() < 3) { notifier.accept("At least 3 free accelerations are required"); return; }
        if (s == Step.FREE_ACC) finishAcc();
        if (states.get(s).get() == State.RUNNING && s != Step.ID && s != Step.VISUAL && s != Step.FREE_ACC) {
            notifier.accept("Step not finished yet");
            return;
        }
        List<Step> seq = sequence();
        int i = seq.indexOf(s);
        if (i >= 0 && i < seq.size() - 1) go(seq.get(i + 1));
    }

    public List<String> visualItems() {
        return fuel.get() == Fuel.PETROL
                ? List.of("Exhaust system complete and tight", "Catalytic converter present", "MIL lamp function (on with ignition, off after start)", "No visible smoke")
                : List.of("Exhaust system complete and tight", "Particle filter present", "MIL lamp function (on with ignition, off after start)", "Engine without oil leaks");
    }

    public void visual(String item, boolean ok) {
        visual.put(item, ok ? "OK" : "Not OK");
    }

    public void throttle(boolean held) {
        throttle.set(held);
    }

    // ------------------------------------------------------------------ simulation

    private void simulate(double dt) {
        Step s = step.get();
        t += dt;
        stepTime += dt;
        Limits lim = limits.get();
        boolean engineOn = job.get() != null || states.get(Step.ID).get() != State.OPEN;
        boolean engineRunning = engineOn && s.ordinal() >= Step.TEMP.ordinal() && s != Step.RESULT;
        // rpm
        double target;
        if (!engineRunning) target = 0;
        else if (s == Step.HIGH_IDLE && throttle.get()) target = 2750 + 120 * Math.sin(t * 1.7);
        else if ((s == Step.CUTOFF || s == Step.FREE_ACC) && throttle.get()) target = cutNominal + 60;
        else if (s == Step.TEMP && throttle.get()) target = 2200;
        else target = idleNominal + 15 * Math.sin(t * 3);
        double rate = target > rpm.get() ? (fuel.get() == Fuel.DIESEL && throttle.get() ? 3800 : 1600) : 2200;
        rpm.set(rpm.get() + Math.signum(target - rpm.get()) * Math.min(Math.abs(target - rpm.get()), rate * dt));
        if (engineRunning) oilTemp.set(Math.min(lim.oilMin() + 14, oilTemp.get() + dt * (throttle.get() ? 3.5 : 1.6)));

        switch (s) {
            case PREP -> {
                if (stepTime > 6 && states.get(s).get() == State.RUNNING) {
                    states.get(s).set(State.PASSED);
                    rec.put("hc_residue", 3.0 + Math.random() * 4);
                    prompt.set(fuel.get() == Fuel.PETROL ? "Zero calibration OK · leak test OK · HC residue " + Math.round(rec.get("hc_residue")) + " ppm — continue"
                            : "Opacimeter at operating temperature · zero OK — continue");
                }
            }
            case TEMP -> {
                first.putIfAbsent("oil_temp", oilTemp.get());
                if (oilTemp.get() >= lim.oilMin() && states.get(s).get() == State.RUNNING) {
                    states.get(s).set(State.PASSED);
                    rec.put("oil_temp", oilTemp.get());
                    prompt.set("Oil temperature " + Math.round(oilTemp.get()) + " °C reached — continue");
                }
            }
            case OBD -> {
                if (stepTime > 4 && states.get(s).get() == State.RUNNING) {
                    obdMil.set(milOn ? "ON" : "OFF");
                    obdReadiness.set(readinessIncomplete ? "incomplete (catalyst, O2 sensor)" : "complete");
                    obdDtc.set(dtc.isEmpty() ? "no stored faults" : dtc);
                    states.get(s).set(milOn || readinessIncomplete ? State.FAILED : State.PASSED);
                    prompt.set("OBD read — continue");
                }
            }
            case IDLE -> {
                if (stepTime > 1) first.putIfAbsent("idle", rpm.get());
                if (stepTime > 5 && states.get(s).get() == State.RUNNING) {
                    rec.put("idle", rpm.get());
                    states.get(s).set(rpm.get() >= lim.idleMin() && rpm.get() <= lim.idleMax() ? State.PASSED : State.FAILED);
                    prompt.set("Idle speed " + Math.round(rpm.get()) + " rpm — continue");
                }
            }
            case HIGH_IDLE -> gases(dt, lim);
            case CUTOFF -> {
                if (rpm.get() > cutNominal - 300) first.putIfAbsent("cutoff", rpm.get());
                if (rpm.get() > cutNominal - 30 && states.get(s).get() == State.RUNNING) {
                    rec.put("cutoff", rpm.get() + 40);
                    states.get(s).set(rec.get("cutoff") >= lim.cutMin() && rec.get("cutoff") <= lim.cutMax() ? State.PASSED : State.FAILED);
                    prompt.set("Cut-off speed " + Math.round(rec.get("cutoff")) + " rpm — release the throttle and continue");
                }
            }
            case FREE_ACC -> freeAcc(dt);
            case PN -> {
                if (stepTime > 2) first.putIfAbsent("pn", pn.get());
                double v = pnNominal * (0.9 + 0.2 * Math.random());
                pn.set(pn.get() + (v - pn.get()) * Math.min(1, dt));
                if (stepTime > 12 && states.get(s).get() == State.RUNNING) {
                    rec.put("pn", pn.get());
                    states.get(s).set(pn.get() <= lim.pnMax() ? State.PASSED : State.FAILED);
                    prompt.set("Particle count " + Math.round(pn.get()) + " #/cm³ — continue");
                }
            }
            default -> { }
        }
        if (s == Step.HIGH_IDLE || s == Step.FREE_ACC || s == Step.CUTOFF || s == Step.PN) {
            trend.add(new double[]{t, co.get(), hc.get(), lambda.get(), rpm.get(), k.get()});
            if (trend.size() > 3000) trend.removeFirst();
        }
        tick.set(tick.get() + 1);
    }

    /** Gas values follow the engine with the sample transport delay; stable 10 s in the rpm window records them. */
    private void gases(double dt, Limits lim) {
        boolean inWindow = rpm.get() >= lim.hiMin() && rpm.get() <= lim.hiMax();
        double probe = Math.min(1, stepTime / 4.0);           // probe inserted / transport delay
        double lam = (inWindow ? lambdaNominal : lambdaNominal - 0.004) + noise(0.003);
        double cTarget = probe * (inWindow ? coNominal : coNominal * 1.4) * (1 + noise(0.06));
        double hTarget = probe * hcNominal * (1 + noise(0.08));
        double co2Target = probe * 14.6 * (1 + noise(0.005));
        double o2Target = 20.9 - probe * (20.9 - (lam > 1 ? 0.35 + (lam - 1) * 18 : 0.05));
        double f = Math.min(1, dt * 1.2);
        co.set(co.get() + (cTarget - co.get()) * f);
        hc.set(hc.get() + (hTarget - hc.get()) * f);
        co2.set(co2.get() + (co2Target - co2.get()) * f);
        o2.set(o2.get() + (o2Target - o2.get()) * f);
        lambda.set(probe < 0.6 ? 0 : lam);
        if (inWindow && probe >= 1 && !first.containsKey("co")) {
            first.put("hi_rpm", rpm.get());
            first.put("co", co.get());
            first.put("co2", co2.get());
            first.put("hc", hc.get());
            first.put("o2", o2.get());
            first.put("lambda", lambda.get());
        }
        if (inWindow && probe >= 1) stableSeconds.set(stableSeconds.get() + dt);
        else if (!inWindow) stableSeconds.set(0);
        if (stableSeconds.get() >= 10 && states.get(Step.HIGH_IDLE).get() == State.RUNNING) {
            rec.put("hi_rpm", rpm.get());
            rec.put("co", co.get());
            rec.put("co2", co2.get());
            rec.put("hc", hc.get());
            rec.put("o2", o2.get());
            rec.put("lambda", lambda.get());
            boolean ok = co.get() <= lim.coMax() && lambda.get() >= lim.lambdaMin() && lambda.get() <= lim.lambdaMax();
            states.get(Step.HIGH_IDLE).set(ok ? State.PASSED : State.FAILED);
            prompt.set("Values recorded at " + Math.round(rpm.get()) + " rpm — release the throttle and continue");
        }
    }

    private void freeAcc(double dt) {
        double r = rpm.get();
        if (!throttle.get() && !accRunning && r < idleNominal + 200) accReady = true;
        if (throttle.get() && !accRunning && accReady) {
            accRunning = true;
            accReady = false;
            accTime = 0;
            accPeakK = 0;
            accPeakRpm = 0;
            accFactor = (0.92 + 0.16 * Math.random()) * (accelerations.isEmpty() ? 1.25 : 1.0);
        }
        if (accRunning) {
            accTime += dt;
            double frac = Math.max(0, Math.min(1, (r - idleNominal) / (cutNominal - idleNominal)));
            double target = throttle.get() ? kNominal * accFactor * Math.min(1, frac * 1.15) : kNominal * accFactor * frac * 0.5;
            k.set(k.get() + (target - k.get()) * Math.min(1, dt * 5));
            accPeakK = Math.max(accPeakK, k.get());
            accPeakRpm = Math.max(accPeakRpm, r);
            if (!throttle.get() && r < idleNominal + 150) {
                accRunning = false;
                accReady = true;
                accelerations.add(new Acceleration(accelerations.size() + 1, accPeakK, accPeakRpm, accTime));
                prompt.set("Acceleration " + accelerations.size() + ": k = " + f2(accPeakK) + " m⁻¹" + (accelerations.size() >= 3 ? " — repeat or continue" : " — accelerate again"));
            }
        } else {
            k.set(k.get() * Math.max(0, 1 - dt * 2));
        }
    }

    private void finishAcc() {
        List<Acceleration> last = accelerations.subList(Math.max(0, accelerations.size() - 3), accelerations.size());
        double mean = last.stream().mapToDouble(Acceleration::k).average().orElse(0);
        double spread = last.stream().mapToDouble(Acceleration::k).max().orElse(0) - last.stream().mapToDouble(Acceleration::k).min().orElse(0);
        rec.put("k_mean", mean);
        rec.put("k_spread", spread);
        states.get(Step.FREE_ACC).set(mean <= limits.get().kMax() ? State.PASSED : State.FAILED);
    }

    private static double noise(double a) { return (Math.random() - 0.5) * 2 * a; }

    // ------------------------------------------------------------------ evaluation

    public boolean passed() {
        for (Step s : sequence()) {
            if (s == Step.RESULT) continue;
            if (states.get(s).get() == State.FAILED) return false;
        }
        return true;
    }

    public void post(Runnable after) {
        OilJob j = job.get();
        boolean ok = passed();
        if (j == null) {
            notifier.accept("AU finished (" + (ok ? "passed" : "NOT passed") + ") — test without work order, nothing sent to the DMS");
            reset();
            prompt.set("Test without work order finished — select a work order");
            if (after != null) after.run();
            return;
        }
        String xml = payload(ok);
        bg.execute(() -> {
            try {
                sync.storeResult(j, ok, xml);
                Platform.runLater(() -> notifier.accept("AU protocol of order " + j.orderNo() + " sent to the DMS (" + (ok ? "passed" : "NOT passed") + ")"));
            } catch (Exception e) {
                Platform.runLater(() -> notifier.accept("NETMAN: " + e.getMessage()));
            }
            refresh();
            Platform.runLater(() -> {
                reset();
                job.set(null);
                dossier.set(null);
                prompt.set("Select a work order");
                if (after != null) after.run();
            });
        });
    }

    /** Releases the job (New) without a result. */
    public void cancel() {
        OilJob j = job.get();
        if (j != null) bg.execute(() -> { sync.release(j, OrderStatus.NEW); refresh(); });
        reset();
        job.set(null);
        dossier.set(null);
        prompt.set("Test cancelled — select a work order");
    }

    String payload(boolean ok) {
        Dossier d = dossier.get();
        OilJob j = job.get();
        Limits l = limits.get();
        String spec = d == null ? Objects.toString(j.model(), "") : (Objects.toString(d.v("make"), "") + " " + Objects.toString(d.v("variant"), "")).trim();
        LocalDateTime fin = LocalDateTime.now();
        StringBuilder x = new StringBuilder();
        x.append("<MEASUREMENTS TECHNICIAN=\"").append(esc(technician.get() == null ? "" : technician.get().name())).append("\" STATION=\"").append(sync.dLoc())
                .append("\" MODEL=\"").append(esc(model)).append("\" WORKSHOP=\"WorkshopNet Service Center\" SPEC=\"").append(esc(spec + " · " + euro.get()))
                .append("\" STARTED=\"").append((started == null ? fin : started).format(TS)).append("\" FINISHED=\"").append(fin.format(TS)).append("\">");
        String dossierFuel = d == null || d.v("fuel") == null ? (fuel.get() == Fuel.PETROL ? "Petrol" : "Diesel") : d.v("fuel");
        String fuelText = fuel.get() == Fuel.PETROL ? "Petrol (G-Kat)" : "Diesel";
        String dossierClass = d == null || d.v("emission_class") == null ? euro.get() : d.v("emission_class");
        m(x, "Identification", "Fuel", dossierFuel, fuelText, fuelText, fuelText, "fuel", true);
        m(x, "Identification", "Emission class", dossierClass, euro.get(), euro.get(), euro.get(), "class", true);
        visual.forEach((k2, v) -> m(x, "Visual inspection", k2, v, v, "OK", "OK", "check", "OK".equals(v)));
        m(x, "OBD", "MIL status", "ON (ignition)", obdMil.get(), "OFF", "OFF", "state", !"ON".equals(obdMil.get()));
        m(x, "OBD", "Readiness codes", obdReadiness.get(), obdReadiness.get(), "complete", "complete", "status", !obdReadiness.get().startsWith("incomplete"));
        m(x, "OBD", "Fault memory", obdDtc.get(), obdDtc.get(), "no stored faults", "no stored faults", "DTC", obdDtc.get().startsWith("no"));
        if (rec.containsKey("oil_temp")) m(x, "Engine", "Oil temperature", f0(before("oil_temp")), f0(rec.get("oil_temp")), f0(l.oilMin()), "130", "°C", true);
        if (rec.containsKey("idle")) m(x, "Engine", "Idle speed", f0(before("idle")), f0(rec.get("idle")), f0(l.idleMin()), f0(l.idleMax()), "rpm",
                rec.get("idle") >= l.idleMin() && rec.get("idle") <= l.idleMax());
        if (fuel.get() == Fuel.PETROL) {
            if (rec.containsKey("hc_residue")) m(x, "Device", "HC residue", f0(rec.get("hc_residue")), f0(rec.get("hc_residue")), "0", "20", "ppm",
                    rec.get("hc_residue") <= 20);
            if (rec.containsKey("co")) {
                m(x, "Increased idle", "Engine speed", f0(before("hi_rpm")), f0(rec.get("hi_rpm")), f0(l.hiMin()), f0(l.hiMax()), "rpm", true);
                m(x, "Increased idle", "CO", f2(before("co")), f2(rec.get("co")), "0.00", f2(l.coMax()), "%vol", rec.get("co") <= l.coMax());
                m(x, "Increased idle", "CO2", f1(before("co2")), f1(rec.get("co2")), "0.0", "18.0", "%vol", true);
                m(x, "Increased idle", "HC", f0(before("hc")), f0(rec.get("hc")), "0", "9999", "ppm", true);
                m(x, "Increased idle", "O2", f2(before("o2")), f2(rec.get("o2")), "0.00", "22.00", "%vol", true);
                m(x, "Increased idle", "Lambda", f3(before("lambda")), f3(rec.get("lambda")), f2(l.lambdaMin()), f2(l.lambdaMax()), "λ",
                        rec.get("lambda") >= l.lambdaMin() && rec.get("lambda") <= l.lambdaMax());
            }
        } else {
            if (rec.containsKey("cutoff")) m(x, "Engine", "Cut-off speed", f0(before("cutoff")), f0(rec.get("cutoff")), f0(l.cutMin()), f0(l.cutMax()), "rpm",
                    rec.get("cutoff") >= l.cutMin() && rec.get("cutoff") <= l.cutMax());
            for (Acceleration a : accelerations)
                m(x, "Free accelerations", "Acceleration " + a.no() + " k", f2(a.k()), f2(a.k()), "0.00", f2(l.kMax()), "m⁻¹", a.k() <= l.kMax());
            if (rec.containsKey("k_mean")) {
                double[] firstThree = accelerations.stream().limit(3).mapToDouble(Acceleration::k).toArray();
                double fm = java.util.Arrays.stream(firstThree).average().orElse(rec.get("k_mean"));
                double fs = firstThree.length == 0 ? rec.get("k_spread") : java.util.Arrays.stream(firstThree).max().getAsDouble() - java.util.Arrays.stream(firstThree).min().getAsDouble();
                m(x, "Opacity", "Mean k (last 3)", f2(fm), f2(rec.get("k_mean")), "0.00", f2(l.kMax()), "m⁻¹", rec.get("k_mean") <= l.kMax());
                m(x, "Opacity", "Spread k (last 3)", f2(fs), f2(rec.get("k_spread")), "0.00", "0.50", "m⁻¹", true);
            }
            if (rec.containsKey("pn")) m(x, "Particle count", "PN idle", f0(before("pn")), f0(rec.get("pn")), "0", f0(l.pnMax()), "#/cm³", rec.get("pn") <= l.pnMax());
        }
        m(x, "Result", "AU result", ok ? "passed" : "not passed", ok ? "passed" : "not passed",
                "passed", "passed", "verdict", ok);
        x.append("</MEASUREMENTS>");
        return x.toString();
    }

    private static void m(StringBuilder x, String g, String n, String before, String after, String min, String max, String unit, boolean ok) {
        com.workshopnet.protocol.Measurements.add(x, g, n, before, after, min, max, unit, ok);
    }

    private double before(String key) { return first.getOrDefault(key, rec.getOrDefault(key, 0.0)); }

    static String f1(double v) { return String.format(Locale.US, "%.1f", v); }

    static String f3(double v) { return String.format(Locale.US, "%.3f", v); }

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
