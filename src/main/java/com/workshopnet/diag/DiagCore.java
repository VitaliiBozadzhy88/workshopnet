package com.workshopnet.diag;

import com.workshopnet.diag.DiagCatalog.*;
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
 * Vehicle diagnosis engine shared by the three diagnostic station apps (Workshop-Net DId family AWNTXDG).
 * Work flow as on the real testers:
 * <ol>
 *   <li>Work order → plug the VCI into the OBD socket (battery voltage is measured, connector position shown).</li>
 *   <li>Vehicle identification: VIN read from the engine control unit and compared with the order.</li>
 *   <li>Gateway security login (Cyber Security Management / SFD) for vehicles from model year 2020 on.</li>
 *   <li>Global scan of all control units → system overview with fault counts (read).</li>
 *   <li>Per control unit: identification, fault memory with freeze frame, likely causes and repair steps,
 *       actual values, actuator tests, adjustments / special functions / service reset, coding.</li>
 *   <li>Clear fault memory (delete) → control scan (read again): persistent faults return unless repaired.</li>
 *   <li>Protocol to the work order (StoreResult); every action is kept in the vehicle history.</li>
 * </ol>
 */
public class DiagCore {

    public static final String FAMILY = "AWNTXDG";
    public static final String DID = "AWNTXDG000";
    public static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    public static final DateTimeFormatter HM = DateTimeFormatter.ofPattern("HH:mm:ss");

    public enum Phase { IDLE, CONNECT, IDENTIFIED, SCANNING, SCANNED, RESULT }

    public enum Status {
        ACTIVE("active / static"), STORED("passive / stored"), SPORADIC("sporadic / intermittent");
        public final String label;
        Status(String l) { label = l; }
    }

    public record Technician(String name, String role) {}

    /** Control unit fitted in the vehicle (template + identification data). */
    public static final class Unit {
        public final Ecu ecu;
        public final String partNo, hw, sw, supplier, coding;
        public String scanState = "not scanned";
        public boolean scanned, responded = true;
        public String codingNow;
        Unit(Ecu ecu, String partNo, String hw, String sw, String supplier, String coding) {
            this.ecu = ecu; this.partNo = partNo; this.hw = hw; this.sw = sw; this.supplier = supplier; this.coding = coding; this.codingNow = coding;
        }
        public String name() { return ecu.name(); }
    }

    /** Fault code instance in a control unit. */
    public static final class Fault {
        public final Unit unit;
        public final Dtc dtc;
        public final Status status;
        public final int count, km;
        public final String firstSeen;
        public final Map<String, String> freeze;
        /** Fault is physically present: it comes back after clearing until it is repaired. */
        public final boolean persistent;
        public boolean repaired, cleared, present = true, returns;
        /** Status at the first scan and after the control scan. */
        public String before, after = "not re-read";
        Fault(Unit u, Dtc d, Status s, int count, int km, String first, Map<String, String> freeze, boolean persistent) {
            this.unit = u; this.dtc = d; this.status = s; this.count = count; this.km = km; this.firstSeen = first; this.freeze = freeze; this.persistent = persistent;
            this.before = s.label + " (" + count + "×)";
        }
        public String code() { return dtc.code(); }
    }

    /** Executed actuator test, service function or coding; also a Car History entry. */
    public record Action(String time, String unit, String kind, String name, String result, boolean ok) {}

    // ------------------------------------------------------------------ state

    public final String model, brand;
    public final OilSync sync;
    public final ObservableList<OilJob> jobs = FXCollections.observableArrayList();
    public final ObservableList<Unit> units = FXCollections.observableArrayList();
    public final ObservableList<Fault> faults = FXCollections.observableArrayList();
    public final ObservableList<Action> actions = FXCollections.observableArrayList();
    public final ObservableList<String> history = FXCollections.observableArrayList();
    public final List<Technician> technicians = List.of(new Technician("Max Mustermann", "Master technician"),
            new Technician("Tobias Reiter", "Diagnostic technician"), new Technician("Ayse Demir", "Technician"),
            new Technician("Jan Kowalski", "Technician"), new Technician("Ivan Petrenko", "Technician"));
    public final BooleanProperty online = new SimpleBooleanProperty(false);
    public final StringProperty status = new SimpleStringProperty("Connecting…");
    public final ObjectProperty<OilJob> job = new SimpleObjectProperty<>();
    public final ObjectProperty<Dossier> dossier = new SimpleObjectProperty<>();
    public final ObjectProperty<Technician> technician = new SimpleObjectProperty<>();
    public final BooleanProperty withoutOrder = new SimpleBooleanProperty(false);
    public final ObjectProperty<Phase> phase = new SimpleObjectProperty<>(Phase.IDLE);
    public final StringProperty prompt = new SimpleStringProperty("Select a work order and connect the VCI");
    /** VCI plugged / ignition on / engine running. */
    public final BooleanProperty vci = new SimpleBooleanProperty(), ignition = new SimpleBooleanProperty(), engine = new SimpleBooleanProperty();
    public final BooleanProperty secured = new SimpleBooleanProperty();
    public final DoubleProperty batteryV = new SimpleDoubleProperty();
    public final DoubleProperty scanProgress = new SimpleDoubleProperty();
    /** Running actuator / service function: name, progress 0..1, current step. */
    public final StringProperty running = new SimpleStringProperty();
    public final DoubleProperty runProgress = new SimpleDoubleProperty();
    public final StringProperty runStep = new SimpleStringProperty("");
    public final IntegerProperty tick = new SimpleIntegerProperty();
    /** Incremented on every structural change (scan, clear, action) — views rebuild their pages. */
    public final IntegerProperty rev = new SimpleIntegerProperty();
    public final DoubleProperty speed = new SimpleDoubleProperty(1.0);
    public final ObjectProperty<Unit> unit = new SimpleObjectProperty<>();
    public final ObjectProperty<Fault> fault = new SimpleObjectProperty<>();

    // vehicle
    public String vin = "", vinRead = "", make = "", variant = "", engineCode = "", fuel = "Petrol", year = "", gearbox = "";
    public int mileage, mileageEcu, scans, cleared, rescans;
    public boolean diesel, csmRequired, scanAfterClear, vinMatch;
    public String csmUser = "";
    public double obfcmLitres, obfcmKm;
    public List<Boolean> monitorsBefore = new ArrayList<>(), monitors = new ArrayList<>();
    public final Map<String, Double> snapBefore = new LinkedHashMap<>(), snapAfter = new LinkedHashMap<>();

    private final Preferences prefs;
    private final ScheduledExecutorService bg = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "dg-netman");
        t.setDaemon(true);
        return t;
    });
    private Consumer<String> notifier = s -> { };
    private AnimationTimer timer;
    private LocalDateTime started;
    private Random rnd = new Random();
    private double simT, scanT, runT, runTotal;
    private int scanIdx;
    private Runnable runDone;
    private List<String> runSteps = List.of();
    private final Map<String, double[]> trend = new HashMap<>();
    /** First-scan snapshot was taken with the engine stopped: retaken at idle once the engine runs. */
    private boolean snapBeforeCold;
    private double engineSince;

    public DiagCore(String model, String brand, String host, int port, String dLoc, String prefsNode) {
        this.model = model;
        this.brand = brand;
        this.sync = new OilSync(host, port, dLoc, FAMILY, DID);
        this.prefs = Preferences.userRoot().node(prefsNode + "/" + dLoc);
        speed.set(prefs.getDouble("speed", 1.0));
        String tech = prefs.get("technician", technicians.get(1).name());
        technician.set(technicians.stream().filter(x -> x.name().equals(tech)).findFirst().orElse(technicians.get(1)));
        technician.addListener((o, a, b) -> { if (b != null) prefs.put("technician", b.name()); });
        speed.addListener((o, a, b) -> prefs.putDouble("speed", b.doubleValue()));
    }

    public void setNotifier(Consumer<String> n) { notifier = n; }

    void toast(String s) { notifier.accept(s); }

    // ------------------------------------------------------------------ NETMAN

    public void start() {
        bg.scheduleWithFixedDelay(this::refresh, 0, 10, TimeUnit.SECONDS);
        bg.scheduleWithFixedDelay(() -> sync.heartbeat(model + (job.get() != null && phase.get() != Phase.IDLE ? " · diagnosing " + job.get().orderNo() : " · ready")),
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
        if (busy()) return false;
        if (j.state() == OilJob.State.TAKEN) { toast("Order " + j.orderNo() + " is already on " + j.takenBy()); return false; }
        if (j.state() == OilJob.State.DONE) { toast("Diagnosis of order " + j.orderNo() + " is already done."); return false; }
        reset();
        withoutOrder.set(false);
        job.set(j);
        dossier.set(null);
        vehicleFrom(null, j);
        bg.execute(() -> {
            Dossier d = null;
            try { d = sync.dossier(j.orderNo()); } catch (Exception ignored) { }
            Dossier fd = d;
            Platform.runLater(() -> {
                dossier.set(fd);
                vehicleFrom(fd, j);
                build(seeded(j.orderNo() + "/" + j.position()));
                phase.set(Phase.CONNECT);
                prompt.set("Plug the VCI into the diagnostic socket (" + obdPosition() + ") and switch the ignition on");
                bump();
            });
        });
        return true;
    }

    public void manual() {
        if (busy()) return;
        reset();
        job.set(null);
        dossier.set(null);
        withoutOrder.set(true);
        vehicleFrom(null, null);
        build(new Random());
        phase.set(Phase.CONNECT);
        prompt.set("Job without work order — plug the VCI into the diagnostic socket and switch the ignition on");
        bump();
    }

    public boolean busy() { return phase.get() == Phase.SCANNING || running.get() != null; }

    private void vehicleFrom(Dossier d, OilJob j) {
        String m = j == null ? "VW Golf 8 1.5 eTSI" : Objects.toString(j.model(), "");
        make = d != null && d.v("make") != null ? d.v("make") : m.contains(" ") ? m.substring(0, m.indexOf(' ')) : m;
        variant = d != null && d.v("variant") != null ? d.v("variant") : m.contains(" ") ? m.substring(m.indexOf(' ') + 1) : "";
        vin = j != null && j.vin() != null && !j.vin().isBlank() ? j.vin() : "WVWZZZCDZMW512047";
        engineCode = d != null && d.v("engine_code") != null ? d.v("engine_code") : "DADA";
        String f = d == null ? null : d.v("fuel");
        diesel = f != null ? f.toLowerCase().contains("diesel") : (variant + m).toUpperCase().matches(".*(TDI|CDI|DCI|HDI|D\\b|DIESEL|BLUE).*");
        fuel = f != null ? f : diesel ? "Diesel" : "Petrol";
        String g = d == null ? null : d.v("transmission");
        gearbox = g != null ? g : j == null ? "DSG automatic" : "Manual";
        String fr = d == null ? null : d.v("first_registration");
        year = fr != null && fr.length() >= 4 ? fr.substring(0, 4) : j == null ? "2021" : "2019";
        int y;
        try { y = Integer.parseInt(year); } catch (NumberFormatException e) { y = 2019; }
        csmRequired = y >= 2020;
        String km = d == null ? null : d.v("mileage");
        try { mileage = km == null ? 86420 : Integer.parseInt(km.replaceAll("[^0-9]", "")); } catch (NumberFormatException e) { mileage = 86420; }
    }

    public String obdPosition() {
        String mk = make.toLowerCase();
        if (mk.contains("bmw") || mk.contains("mini")) return "driver footwell, left of the steering column, behind a cover";
        if (mk.contains("mercedes")) return "driver footwell, under the dashboard on the left";
        if (mk.contains("renault") || mk.contains("dacia")) return "centre console, in front of the gear lever behind a cover";
        if (mk.contains("toyota") || mk.contains("lexus")) return "under the dashboard, left of the steering column";
        return "driver side, under the dashboard above the pedals";
    }

    // ------------------------------------------------------------------ vehicle model

    static Random seeded(String key) {
        long h = 1125899906842597L;
        for (char ch : key.toCharArray()) h = 31 * h + ch;
        h ^= h >>> 33; h *= 0xff51afd7ed558ccdL; h ^= h >>> 33; h *= 0xc4ceb9fe1a85ec53L; h ^= h >>> 33;
        return new Random(h);
    }

    private void build(Random r) {
        rnd = new Random(r.nextLong());
        units.clear();
        faults.clear();
        boolean auto = gearbox.toLowerCase().matches(".*(auto|dsg|dct|cvt|tiptronic|steptronic|at\\b|s tronic|edc).*");
        boolean epb = r.nextDouble() < 0.75, pdc = r.nextDouble() < 0.8, light = r.nextDouble() < 0.6;
        for (Ecu e : DiagCatalog.ECUS) {
            switch (e.fuel()) {
                case "AUTO" -> { if (!auto) continue; }
                case "EPB" -> { if (!epb) continue; }
                case "PDC" -> { if (!pdc) continue; }
                case "LIGHT" -> { if (!light) continue; }
                default -> { }
            }
            String prefix = switch (make.toLowerCase().replaceAll("[^a-z]", "")) {
                case "bmw", "mini" -> "61 35 ";
                case "mercedes", "mercedesbenz" -> "A 000 ";
                default -> "5Q0 ";
            };
            String pn = prefix + (100 + r.nextInt(899)) + " " + (100 + r.nextInt(899)) + " " + (char) ('A' + r.nextInt(8));
            String coding = String.format("%06X%06X", r.nextInt(0xFFFFFF), r.nextInt(0xFFFFFF));
            String sup = new String[]{"Bosch", "Continental", "ZF", "Hella", "Valeo", "Aptiv", "Denso"}[r.nextInt(7)];
            units.add(new Unit(e, pn, "H" + (10 + r.nextInt(80)), String.format("%04d", 1000 + r.nextInt(8999)), sup, coding));
        }
        // fault pattern: 2–5 faults, at most one per ECU except the engine
        List<Unit> pool = new ArrayList<>(units);
        Collections.shuffle(pool, r);
        int n = 2 + r.nextInt(4);
        int i = 0;
        for (Unit u : pool) {
            if (i >= n) break;
            List<Dtc> cand = u.ecu.dtcs().stream().filter(d -> diesel ? !d.code().equals("P0420") : !d.code().equals("P2002") && !d.code().equals("P0087")).toList();
            if (cand.isEmpty()) continue;
            Dtc d = cand.get(r.nextInt(cand.size()));
            double s = r.nextDouble();
            Status st = d.code().startsWith("U") ? Status.SPORADIC : s < 0.45 ? Status.ACTIVE : s < 0.8 ? Status.STORED : Status.SPORADIC;
            boolean persistent = st == Status.ACTIVE;
            int km = Math.max(1, mileage - r.nextInt(6000));
            Map<String, String> ff = new LinkedHashMap<>();
            ff.put("Mileage", String.format(Locale.US, "%,d km", km));
            ff.put("Date / time", LocalDateTime.now().minusDays(1 + r.nextInt(60)).withSecond(0).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")));
            ff.put("Engine speed", (780 + r.nextInt(2200)) + " rpm");
            ff.put("Coolant temperature", (40 + r.nextInt(55)) + " °C");
            ff.put("Vehicle speed", r.nextInt(110) + " km/h");
            ff.put("Supply voltage", String.format(Locale.US, "%.1f V", 12.2 + r.nextDouble() * 2.3));
            ff.put("Ambient temperature", (2 + r.nextInt(20)) + " °C");
            faults.add(new Fault(u, d, st, 1 + r.nextInt(st == Status.SPORADIC ? 9 : 40), km, ff.get("Date / time"), ff, persistent));
            i++;
        }
        mileageEcu = mileage + r.nextInt(3);
        vinRead = vin;
        vinMatch = true;
        batteryV.set(12.15 + r.nextDouble() * 0.55);
        obfcmKm = mileage * (0.92 + r.nextDouble() * 0.06);
        obfcmLitres = obfcmKm * (diesel ? 0.052 + r.nextDouble() * 0.01 : 0.064 + r.nextDouble() * 0.012);
        List<String> mons = monitorNames();
        monitorsBefore = new ArrayList<>();
        for (int k = 0; k < mons.size(); k++) monitorsBefore.add(r.nextDouble() < 0.88);
        // a present engine fault keeps its monitor incomplete
        if (faults.stream().anyMatch(f -> f.persistent && f.unit.ecu.id().equals("ENG"))) monitorsBefore.set(1, false);
        monitors = new ArrayList<>(monitorsBefore);
        if (!units.isEmpty()) unit.set(units.getFirst());
    }

    public List<String> monitorNames() { return diesel ? DiagCatalog.MONITORS_DIESEL : DiagCatalog.MONITORS_PETROL; }

    // ------------------------------------------------------------------ connection / identification

    /** VCI into the OBD socket + ignition on: measures the battery voltage and reads the VIN. */
    public void connect() {
        if (phase.get() != Phase.CONNECT) return;
        if (job.get() != null && !claim()) return;
        if (started == null) started = LocalDateTime.now();
        vci.set(true);
        ignition.set(true);
        log("VCI connected · battery " + f2(batteryV.get()) + " V");
        log("Vehicle identification: VIN " + vinRead + (vinMatch ? " = work order" : " ≠ work order"));
        phase.set(Phase.IDENTIFIED);
        prompt.set(make + " " + variant + " identified by VIN " + vinRead + " — " + (csmRequired && !secured.get()
                ? "gateway protected (model year " + year + "): log in to Cyber Security Management, then start the global scan"
                : "start the global scan of all control units"));
        if (batteryV.get() < 12.3) toast("Battery voltage " + f2(batteryV.get()) + " V — connect a battery charger / support unit before long functions");
        bump();
    }

    /** Cyber Security Management / gateway unlock (FCA SGW, VW SFD, Mercedes / Renault / Hyundai gateway). */
    public void login(String user) {
        if (!csmRequired) { toast("This vehicle has no protected diagnostic gateway"); return; }
        if (secured.get()) return;
        csmUser = user == null || user.isBlank() ? technician.get().name() : user;
        secured.set(true);
        log("Gateway security access granted · account " + csmUser + " · token valid 60 min");
        actions.add(new Action(now(), "Gateway", "Security", "Cyber Security Management login", "access granted (" + csmUser + ")", true));
        prompt.set("Gateway unlocked — writing functions (clear faults, actuators, adjustments, coding) are enabled");
        bump();
    }

    private boolean writeAllowed() {
        if (csmRequired && !secured.get()) {
            toast("Protected gateway — log in to Cyber Security Management first (read functions only)");
            return false;
        }
        return true;
    }

    public void setEngine(boolean on) {
        if (!vci.get()) { toast("Connect the VCI first"); return; }
        if (on && !engine.get()) engineSince = simT;
        engine.set(on);
        log(on ? "Engine started" : "Engine stopped");
        bump();
    }

    // ------------------------------------------------------------------ scanning

    /** Global scan (overall query) of all control units. */
    public void scan() {
        if (phase.get() == Phase.CONNECT) { connect(); if (phase.get() != Phase.IDENTIFIED) return; }
        if (phase.get() != Phase.IDENTIFIED && phase.get() != Phase.SCANNED) return;
        if (running.get() != null) return;
        for (Unit u : units) { u.scanned = false; u.scanState = "waiting"; }
        scanIdx = 0;
        scanT = 0;
        scanProgress.set(0);
        phase.set(Phase.SCANNING);
        prompt.set((scans == 0 ? "Global scan" : "Control scan") + " — reading identification and fault memory of " + units.size() + " control units…");
        bump();
    }

    private void scanStep(double dt) {
        scanT += dt;
        double per = 0.55;
        while (scanIdx < units.size() && scanT >= per * (scanIdx + 1)) {
            Unit u = units.get(scanIdx);
            u.scanned = true;
            long n = faults.stream().filter(f -> f.unit == u && (f.present || (f.cleared && f.returns))).count();
            u.scanState = n == 0 ? "no fault" : n + " fault" + (n > 1 ? "s" : "");
            scanIdx++;
            rev.set(rev.get() + 1);
        }
        scanProgress.set(Math.min(1, scanT / (per * units.size())));
        if (scanIdx >= units.size()) finishScan();
    }

    private void finishScan() {
        scans++;
        boolean control = cleared > 0 && scanAfterClear;
        if (control) {
            rescans++;
            for (Fault f : faults) {
                if (f.cleared && f.returns) { f.present = true; f.returns = false; f.after = "active again (" + (f.count + 1) + "×)"; }
                else if (f.cleared && !f.present) f.after = f.repaired ? "repaired, cleared" : "cleared, not returned";
                else if (f.present) f.after = f.status.label + " (" + f.count + "×)";
            }
            snapshot(snapAfter);
            scanAfterClear = false;
        } else if (scans == 1) {
            snapshot(snapBefore);
            snapBeforeCold = !engine.get();
        }
        long open = faults.stream().filter(f -> f.present).count();
        log((control ? "Control scan" : "Global scan") + ": " + units.size() + " control units, " + open + " fault code(s)");
        phase.set(Phase.SCANNED);
        prompt.set(open == 0 ? "No faults stored — " + (control ? "repair confirmed, send the protocol" : "vehicle OK, send the protocol or continue with functions")
                : open + " fault code(s) in " + faults.stream().filter(f -> f.present).map(f -> f.unit).distinct().count() + " control unit(s) — open a system, check causes, repair, then clear and re-scan");
        bump();
    }

    public List<Fault> faultsOf(Unit u) { return faults.stream().filter(f -> f.unit == u && f.present).toList(); }

    public List<Fault> openFaults() { return faults.stream().filter(f -> f.present).toList(); }

    /** Clears the fault memory of one unit (or all if null). Readiness monitors reset with it. */
    public void clear(Unit only) {
        if (phase.get() != Phase.SCANNED) { toast("Read the fault memory first (global scan)"); return; }
        if (!writeAllowed()) return;
        int n = 0;
        for (Fault f : faults) {
            if (!f.present || (only != null && f.unit != only)) continue;
            f.cleared = true;
            f.returns = f.persistent && !f.repaired;
            f.present = false;
            n++;
        }
        if (n == 0) { toast("No fault codes to clear" + (only == null ? "" : " in " + only.name())); return; }
        cleared++;
        scanAfterClear = true;
        if (only == null || only.ecu.id().equals("ENG")) for (int i = 0; i < monitors.size(); i++) monitors.set(i, false);
        for (Unit u : units) if (only == null || u == only) u.scanState = "cleared — re-scan";
        actions.add(new Action(now(), only == null ? "All systems" : only.name(), "Fault memory", "Clear fault memory", n + " code(s) cleared", true));
        log("Fault memory cleared" + (only == null ? " (all systems)" : " · " + only.name()) + " · " + n + " code(s)");
        prompt.set(n + " fault code(s) cleared — run the control scan (read again) to confirm the repair");
        bump();
    }

    /** Guided troubleshooting: repair carried out for this fault. */
    public void repaired(Fault f) {
        if (f == null || f.repaired) return;
        f.repaired = true;
        actions.add(new Action(now(), f.unit.name(), "Repair", f.code() + " " + f.dtc.component(), "repair confirmed", true));
        log("Repair confirmed · " + f.code() + " " + f.dtc.text());
        prompt.set("Repair of " + f.code() + " confirmed — clear the fault memory and re-scan");
        bump();
    }

    // ------------------------------------------------------------------ actuators / service functions / coding

    public void actuator(Unit u, Actuator a) {
        if (!ready() || !writeAllowed()) return;
        if (a.name().contains("Fuel pump") && engine.get()) { toast("Stop the engine for this actuator test"); return; }
        run(a.name(), List.of("Activating " + a.name(), a.description(), "Observe: " + a.observe()), a.seconds(), () -> {
            pendingActuator = new Object[]{u, a};
            prompt.set(a.name() + " finished — " + a.observe() + "? Confirm the result (OK / NOT OK)");
            bump();
        });
    }

    private Object[] pendingActuator;

    public boolean actuatorPending() { return pendingActuator != null; }

    public String pendingActuatorName() { return pendingActuator == null ? "" : ((Actuator) pendingActuator[1]).name(); }

    public void actuatorResult(boolean ok) {
        if (pendingActuator == null) return;
        Unit u = (Unit) pendingActuator[0];
        Actuator a = (Actuator) pendingActuator[1];
        pendingActuator = null;
        actions.add(new Action(now(), u.name(), "Actuator test", a.name(), ok ? "OK — " + a.observe().toLowerCase() : "NOT OK — no reaction", ok));
        log("Actuator test " + a.name() + ": " + (ok ? "OK" : "NOT OK"));
        prompt.set("Actuator test " + a.name() + " " + (ok ? "OK" : "NOT OK"));
        bump();
    }

    /** Fault codes fixed by a service function. */
    private static final Map<String, String> FIXES = Map.of(
            "Steering angle sensor calibration", "C0051", "Variant coding (write)", "B2477", "TPMS sensor learning", "C2109",
            "DPF forced regeneration", "P2002", "Throttle body adaptation", "P0101", "Crash data reset", "B1100",
            "Headlight basic setting", "B1A10", "Service mode (pad replacement)", "C10A4");

    public void service(Unit u, Service s, List<Boolean> checked) {
        if (!ready() || !writeAllowed()) return;
        if (checked.stream().anyMatch(b -> !b)) { toast("Confirm all preconditions first"); return; }
        if (s.name().contains("regeneration") && !engine.get()) { toast("Start the engine — the regeneration runs at increased idle speed"); return; }
        run(s.name(), s.steps(), s.seconds(), () -> {
            String fixed = FIXES.get(s.name());
            String extra = "";
            if (fixed != null) for (Fault f : faults) if (f.code().equals(fixed) && f.unit == u && !f.repaired) { f.repaired = true; extra = " · fixes " + fixed; }
            if (s.name().startsWith("Service interval reset")) extra = s.name().contains("oil") ? " · next service 15 000 km / 365 days" : " · next inspection 30 000 km / 730 days";
            actions.add(new Action(now(), u.name(), s.category(), s.name(), "completed" + extra, true));
            log(s.category() + ": " + s.name() + " completed" + extra);
            prompt.set(s.name() + " completed successfully" + extra);
            bump();
        });
    }

    /** Variant coding: writes the given coding string to the unit (fixes a lost coding). */
    public void writeCoding(Unit u, String coding) {
        if (!ready() || !writeAllowed()) return;
        String c = coding == null ? "" : coding.trim().toUpperCase();
        if (!c.matches("[0-9A-F]{12}")) { toast("Coding must be 12 hex digits"); return; }
        run("Variant coding", List.of("Read coding", "Write coding " + c, "Reset control unit", "Verify coding"), 6, () -> {
            String old = u.codingNow;
            u.codingNow = c;
            for (Fault f : faults) if (f.unit == u && f.code().equals("B2477")) f.repaired = true;
            actions.add(new Action(now(), u.name(), "Coding", "Variant coding", old + " → " + c, true));
            log("Coding " + u.name() + ": " + old + " → " + c);
            prompt.set("Coding written to " + u.name());
            bump();
        });
    }

    private boolean ready() {
        if (phase.get() != Phase.SCANNED && phase.get() != Phase.IDENTIFIED) { toast("Connect the vehicle and read the control units first"); return false; }
        if (running.get() != null) { toast(running.get() + " is still running"); return false; }
        if (pendingActuator != null) { toast("Confirm the result of " + pendingActuatorName() + " first"); return false; }
        return true;
    }

    private void run(String name, List<String> steps, double seconds, Runnable done) {
        running.set(name);
        runSteps = steps;
        runT = 0;
        runTotal = seconds;
        runDone = done;
        runProgress.set(0);
        runStep.set(steps.isEmpty() ? name : steps.getFirst());
        prompt.set(name + " running…");
        bump();
    }

    public void abortRun() {
        if (running.get() == null) return;
        log(running.get() + " aborted by the user");
        actions.add(new Action(now(), "—".equals(running.get()) ? "" : (unit.get() == null ? "" : unit.get().name()), "Function", running.get(), "aborted", false));
        running.set(null);
        runDone = null;
        prompt.set("Function aborted");
        bump();
    }

    // ------------------------------------------------------------------ live values

    /** Current actual value of a parameter (simulated, with fault influence). */
    public double value(Unit u, Param p) {
        double t = simT;
        double h = (p.id().hashCode() & 0xff) / 40.0;
        boolean eng = engine.get();
        String id = p.id();
        double v = p.base() + p.amp() * Math.sin(t * 1.3 + h) + p.amp() * 0.35 * Math.sin(t * 4.7 + h * 2);
        if (u.ecu.id().equals("ENG")) {
            if (!eng && Set.of("rpm", "maf", "map", "load", "inj", "ign", "stft").contains(id))
                return switch (id) { case "map" -> 1010; default -> 0; };
            if (!eng && id.equals("ubat")) v = batteryV.get() + 0.02 * Math.sin(t);
            if (!eng && id.equals("lam")) return 0;
            if (!eng && id.equals("fp")) v = 4.5;
            if (!eng && id.equals("ect")) v = 24;
        }
        if (id.equals("ub") || id.equals("ubg")) v = eng ? 14.1 + 0.05 * Math.sin(t) : batteryV.get();
        if (id.equals("odo")) return mileageEcu;
        if (id.equals("oil")) return 15000 - (mileage % 15000);
        if (id.equals("insp")) return 120 + (mileage % 200);
        if (id.equals("gear")) return eng ? 0 : 0;
        for (Fault f : faults) {
            if (f.unit != u || !(f.persistent && !f.repaired) || !f.dtc.params().contains(id)) continue;
            switch (f.code()) {
                case "P0171" -> { if (eng && id.equals("ltft")) v = 14.8 + 0.4 * Math.sin(t); if (eng && id.equals("stft")) v = 6 + 2 * Math.sin(t * 2); if (eng && id.equals("lam")) v = 1.06 + 0.02 * Math.sin(t * 3); }
                case "P0101" -> { if (eng && id.equals("maf")) v = 7.2 + 0.4 * Math.sin(t); }
                case "P0128" -> { if (id.equals("ect")) v = eng ? 71 + Math.sin(t) : 22; }
                case "P0087" -> { if (eng && id.equals("fp")) v = 31 + 2 * Math.sin(t); }
                case "P0300" -> { if (eng && id.equals("rpm")) v = 760 + 70 * Math.sin(t * 9); }
                case "C10A4" -> { if (id.equals("epbr")) v = 0; }
                case "B0001" -> { if (id.equals("ra")) v = 4.9; }
                case "B1100" -> { if (id.equals("rp")) v = 4.2; }
                case "B1318" -> { if (id.equals("ub") && !eng) v = 11.6; }
                case "B10AD" -> { if (id.equals("evap")) v = -38; }
                case "B1018" -> { if (id.equals("s1")) v = 0; }
                case "C2109" -> { if (id.equals("trr")) v = 0; }
                case "B1A10" -> { if (id.equals("lvr")) v = 38; }
                default -> { }
            }
        }
        return v;
    }

    public boolean inRange(Param p, double v) {
        if (p.min() == 0 && p.max() == 0) return true;
        return v >= p.min() - 1e-9 && v <= p.max() + 1e-9;
    }

    /** Short history of a parameter for the graph view. */
    public double[] trend(Unit u, Param p) {
        return trend.computeIfAbsent(u.ecu.id() + "." + p.id(), k -> new double[240]);
    }

    private void sampleTrends() {
        for (Unit u : units) {
            for (Param p : u.ecu.params()) {
                double[] a = trend.get(u.ecu.id() + "." + p.id());
                if (a == null) continue;
                System.arraycopy(a, 1, a, 0, a.length - 1);
                a[a.length - 1] = value(u, p);
            }
        }
    }

    private void snapshot(Map<String, Double> into) {
        into.clear();
        Unit eng = units.stream().filter(x -> x.ecu.id().equals("ENG")).findFirst().orElse(null);
        if (eng == null) return;
        for (Param p : eng.ecu.params()) if (Set.of("rpm", "ect", "ltft", "ubat", "maf").contains(p.id())) into.put(p.name(), value(eng, p));
    }

    public Param param(Unit u, String name) { return u.ecu.params().stream().filter(p -> p.name().equals(name)).findFirst().orElse(null); }

    public Unit unitById(String id) { return units.stream().filter(u -> u.ecu.id().equals(id)).findFirst().orElse(null); }

    // ------------------------------------------------------------------ flow

    /** Continue: connect → global scan → result → send. */
    public void next() {
        switch (phase.get()) {
            case CONNECT -> connect();
            case IDENTIFIED -> scan();
            case SCANNED -> toResult();
            default -> { }
        }
    }

    public void toResult() {
        if (phase.get() != Phase.SCANNED) return;
        if (scanAfterClear) { toast("Fault memory was cleared — run the control scan (read again) first"); return; }
        if (running.get() != null || pendingActuator != null) { toast("Finish the running function first"); return; }
        if (snapAfter.isEmpty()) snapshot(snapAfter);
        phase.set(Phase.RESULT);
        prompt.set(passed() ? "Diagnosis complete — no active faults. Send the protocol to the DMS"
                : "Diagnosis complete — " + openFaults().size() + " fault code(s) remain. Send the protocol to the DMS");
        log("Diagnosis protocol prepared");
        bump();
    }

    public void back() {
        if (phase.get() == Phase.RESULT) { phase.set(Phase.SCANNED); prompt.set("Back to the system overview"); bump(); }
    }

    public boolean passed() {
        return openFaults().isEmpty()
                && actions.stream().filter(a -> a.kind().equals("Actuator test")).allMatch(Action::ok);
    }

    public void cancel() {
        if (busy()) abortRun();
        OilJob j = job.get();
        if (j != null && j.state() == OilJob.State.MINE) bg.execute(() -> { sync.release(j, OrderStatus.NEW); refresh(); });
        reset();
        withoutOrder.set(false);
        job.set(null);
        dossier.set(null);
        prompt.set("Job cancelled — select a work order");
        bump();
    }

    private void reset() {
        units.clear();
        faults.clear();
        actions.clear();
        history.clear();
        trend.clear();
        snapBefore.clear();
        snapAfter.clear();
        phase.set(Phase.IDLE);
        vci.set(false);
        ignition.set(false);
        engine.set(false);
        secured.set(false);
        running.set(null);
        pendingActuator = null;
        scans = cleared = rescans = 0;
        snapBeforeCold = false;
        scanAfterClear = false;
        csmUser = "";
        started = null;
        unit.set(null);
        fault.set(null);
    }

    private boolean claim() {
        OilJob j = job.get();
        if (j.state() == OilJob.State.MINE) return true;
        OilSync.Claim c = sync.claim(j);
        if (c.state() == OilSync.ClaimState.REJECTED) {
            toast("Order " + j.orderNo() + " is already on " + (c.takenBy() == null ? "another tester" : c.takenBy()));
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

    private void bump() { rev.set(rev.get() + 1); }

    private void log(String s) { history.add(0, now() + "  " + s); }

    private static String now() { return LocalDateTime.now().format(HM); }

    // ------------------------------------------------------------------ simulation

    private void startTimer() {
        timer = new AnimationTimer() {
            long last;
            double acc;

            @Override
            public void handle(long now) {
                if (last == 0) { last = now; return; }
                double dt = Math.min(0.1, (now - last) / 1e9) * speed.get();
                last = now;
                step(dt);
                acc += dt;
                if (acc >= 0.1) { acc = 0; sampleTrends(); }
            }
        };
        timer.start();
    }

    void step(double dt) {
        simT += dt;
        if (phase.get() == Phase.SCANNING) scanStep(dt);
        if (running.get() != null) {
            runT += dt;
            double pr = Math.min(1, runT / runTotal);
            runProgress.set(pr);
            int i = Math.min(runSteps.size() - 1, (int) (pr * runSteps.size()));
            if (i >= 0 && !runSteps.isEmpty()) runStep.set((i + 1) + "/" + runSteps.size() + "  " + runSteps.get(i));
            if (pr >= 1) {
                running.set(null);
                Runnable d = runDone;
                runDone = null;
                if (d != null) d.run();
            }
        }
        if (snapBeforeCold && engine.get() && simT - engineSince > 3 && rescans == 0) { snapshot(snapBefore); snapBeforeCold = false; }
        if (vci.get()) batteryV.set(engine.get() ? 14.05 + 0.04 * Math.sin(simT * 2) : Math.max(11.9, batteryV.get() - 0.00002 * dt));
        tick.set(tick.get() + 1);
    }

    /** Test helper: advances the simulation without the FX pulse. */
    public void advance(double seconds) { for (double t = 0; t < seconds; t += 0.05) step(0.05); }

    // ------------------------------------------------------------------ protocol

    public void post(Runnable after) {
        OilJob j = job.get();
        if (phase.get() != Phase.RESULT) toResult();
        if (phase.get() != Phase.RESULT) return;
        boolean ok = passed();
        if (j == null) {
            toast("Diagnosis finished (" + (ok ? "OK" : "NOT OK") + ") — job without work order, nothing sent to the DMS");
            reset();
            withoutOrder.set(false);
            prompt.set("Select a work order and connect the VCI");
            bump();
            if (after != null) after.run();
            return;
        }
        String xml = payload(ok);
        bg.execute(() -> {
            try {
                sync.storeResult(j, ok, xml);
                Platform.runLater(() -> toast("Diagnosis of order " + j.orderNo() + " sent to the DMS (" + (ok ? "OK" : "NOT OK") + ")"));
            } catch (Exception e) {
                Platform.runLater(() -> toast("NETMAN: " + e.getMessage()));
            }
            refresh();
            Platform.runLater(() -> {
                reset();
                job.set(null);
                dossier.set(null);
                prompt.set("Select a work order and connect the VCI");
                bump();
                if (after != null) after.run();
            });
        });
    }

    public String payload(boolean ok) {
        OilJob j = job.get();
        String spec = (make + " " + variant).trim() + " · " + engineCode + " · " + fuel + " · VIN " + vinRead;
        LocalDateTime fin = LocalDateTime.now();
        StringBuilder x = new StringBuilder();
        x.append("<MEASUREMENTS TECHNICIAN=\"").append(esc(technician.get() == null ? "" : technician.get().name())).append("\" STATION=\"").append(sync.dLoc())
                .append("\" MODEL=\"").append(esc(model)).append("\" WORKSHOP=\"WorkshopNet Service Center\" SPEC=\"").append(esc(spec))
                .append("\" STARTED=\"").append((started == null ? fin : started).format(TS)).append("\" FINISHED=\"").append(fin.format(TS)).append("\">");
        String g = "Vehicle / connection";
        Measurements.add(x, g, "VIN (control unit)", vinRead, vinRead, j == null ? vin : nz(j.vin(), vin), j == null ? vin : nz(j.vin(), vin), "VIN", vinMatch);
        Measurements.add(x, g, "Battery voltage at VCI", f2(batteryV.get()), f2(batteryV.get()), "12.20", "14.80", "V", batteryV.get() >= 12.2);
        Measurements.add(x, g, "Mileage (instrument cluster)", String.valueOf(mileageEcu), String.valueOf(mileageEcu), String.valueOf(mileage), String.valueOf(mileage + 50), "km",
                Math.abs(mileageEcu - mileage) <= 50);
        String sec = csmRequired ? (secured.get() ? "access granted" : "not logged in") : "not required";
        Measurements.add(x, g, "Gateway security access", sec, sec, csmRequired ? "access granted" : "not required", csmRequired ? "access granted" : "not required", "state",
                !csmRequired || secured.get());
        long fb = faults.size(), fa = openFaults().size();
        Measurements.add(x, g, "Control units scanned", String.valueOf(units.size()), String.valueOf(units.size()), String.valueOf(units.size()), String.valueOf(units.size()), "ECU", true);
        Measurements.add(x, g, "Control units with faults", String.valueOf(faults.stream().map(f -> f.unit).distinct().count()),
                String.valueOf(openFaults().stream().map(f -> f.unit).distinct().count()), "0", "0", "ECU", fa == 0);
        Measurements.add(x, g, "Stored fault codes", String.valueOf(fb), String.valueOf(fa), "0", "0", "DTC", fa == 0);
        Measurements.add(x, g, "Scans (read / delete / read)", "1 scan(s)", scans + " scan(s), " + cleared + " clear", "1 scan(s)", "read – clear – read", "count", true);
        for (Fault f : faults) {
            String after = f.present ? (f.cleared ? f.after : f.status.label + " (" + f.count + "×)") : f.repaired ? "repaired, cleared" : "cleared, not returned";
            Measurements.add(x, "Fault memory · " + f.unit.name(), f.code() + " " + f.dtc.text(), f.before, after, "no fault", "no fault", "DTC", !f.present);
        }
        if (faults.isEmpty()) Measurements.add(x, "Fault memory", "All control units", "no fault", "no fault", "no fault", "no fault", "DTC", true);
        for (Action a : actions) {
            if (a.kind().equals("Fault memory") || a.kind().equals("Security")) continue;
            String exp = a.kind().equals("Actuator test") ? "OK" : a.kind().equals("Repair") ? "repair confirmed" : "completed";
            String res = a.kind().equals("Actuator test") ? (a.ok() ? "OK" : "NOT OK") : a.ok() ? exp : "aborted";
            Measurements.add(x, a.kind() + " · " + a.unit(), a.name(), "requested", res, exp, exp, a.kind().equals("Actuator test") ? "check" : "function", a.ok());
        }
        int mb = (int) monitorsBefore.stream().filter(b -> b).count(), ma = (int) monitors.stream().filter(b -> b).count();
        Measurements.add(x, "OBD", "Readiness monitors complete", String.valueOf(mb), String.valueOf(ma), "0", String.valueOf(monitors.size()), "monitors", true);
        String mil = openFaults().stream().anyMatch(f -> f.unit.ecu.id().equals("ENG") && f.persistent) ? "ON" : "OFF";
        String milB = faults.stream().anyMatch(f -> f.unit.ecu.id().equals("ENG") && f.persistent) ? "ON" : "OFF";
        Measurements.add(x, "OBD", "MIL status", milB, mil, "OFF", "OFF", "state", mil.equals("OFF"));
        Measurements.add(x, "OBD", "OBFCM fuel consumed (lifetime)", f0(obfcmLitres), f0(obfcmLitres), "0", f0(obfcmKm * 0.2), "l", true);
        Measurements.add(x, "OBD", "OBFCM average consumption", f1(obfcmLitres / obfcmKm * 100), f1(obfcmLitres / obfcmKm * 100), "2.0", "15.0", "l/100 km", true);
        Unit eng = unitById("ENG");
        if (eng != null) {
            for (String name : snapBefore.keySet()) {
                Param p = param(eng, name);
                double b = snapBefore.get(name), a = snapAfter.getOrDefault(name, b);
                Measurements.add(x, "Actual values · engine", name + (engine.get() ? "" : ""), fmt(p, b), fmt(p, a), fmt(p, p.min()), fmt(p, p.max()), p.unit().isEmpty() ? "value" : p.unit(),
                        inRange(p, a) || (a == 0 && p.base() > 0));
            }
        }
        Measurements.add(x, "Vehicle / connection", "Result", ok ? "OK" : "NOT OK", ok ? "OK" : "NOT OK", "OK", "OK", "verdict", ok);
        x.append("</MEASUREMENTS>");
        return x.toString();
    }

    // ------------------------------------------------------------------ helpers

    public static String fmt(Param p, double v) {
        return String.format(Locale.US, "%." + p.dec() + "f", v);
    }

    private static String nz(String s, String d) { return s == null || s.isBlank() ? d : s; }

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
