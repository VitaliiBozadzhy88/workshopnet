package com.workshopnet.inspection;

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
 * Digital vehicle inspection (multi-point / vehicle health check) — Workshop-Net DId AWNTXVI000.
 * <p>
 * Check-in (mileage, fuel, warning lamps, customer concern, damage walk-around with pins) → checklist in sections
 * (exterior &amp; lights, interior, engine bay, wheels &amp; tyres, brakes, underbody on the lift) → every item rated
 * green / amber / red with measured value, note and photos → summary with recommended work and estimate →
 * customer approval / decline per item → technician sign-off → protocol to the DMS.
 */
public class InspectionCore {

    public static final String FAMILY = "AWNTXVI";
    public static final String DID = "AWNTXVI000";
    public static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    public static final DateTimeFormatter HM = DateTimeFormatter.ofPattern("HH:mm:ss");

    public enum Phase { IDLE, CHECKIN, INSPECT, DECISION, RESULT }

    public enum Status { OPEN("not checked"), GREEN("OK"), AMBER("attention soon"), RED("urgent"), NA("not applicable");
        public final String label;
        Status(String l) { label = l; } }

    public enum Section { EXTERIOR("Exterior & lights", false), INTERIOR("Interior", false), ENGINE("Engine bay", false), TYRES("Wheels & tyres", false),
        BRAKES("Brakes", true), UNDER("Underbody (lift)", true);
        public final String label;
        public final boolean lift;
        Section(String l, boolean lift) { label = l; this.lift = lift; } }

    /** Measured items: direction of the limit. */
    public enum Kind { STATUS, LOW_BAD, HIGH_BAD }

    public enum Decision { NONE, LIFT_UP, PHOTO_MISSING }

    public enum Approval { NONE, APPROVED, DECLINED }

    public record Technician(String name, String role) {}

    public record Photo(String item, String time, int no) {}

    public record Pin(double x, double y, String type) {}

    public static final class Item {
        public final String id, name, unit, work;
        public final Section section;
        public final Kind kind;
        public final double amber, red, price;
        public Status status = Status.OPEN;
        public double value = Double.NaN;
        public String note = "";
        public final List<Photo> photos = new ArrayList<>();
        public Approval approval = Approval.NONE;
        Status tStatus = Status.GREEN;
        double tValue = Double.NaN;
        String tNote = "";
        Item(Section s, String id, String name, Kind k, String unit, double amber, double red, String work, double price) {
            section = s; this.id = id; this.name = name; kind = k; this.unit = unit; this.amber = amber; this.red = red; this.work = work; this.price = price;
        }
        public boolean measured() { return kind != Kind.STATUS; }
        public boolean finding() { return status == Status.AMBER || status == Status.RED; }
    }

    // ------------------------------------------------------------------ state

    public final String model;
    public final OilSync sync;
    public final ObservableList<OilJob> jobs = FXCollections.observableArrayList();
    public final ObservableList<String> log = FXCollections.observableArrayList();
    public final List<Technician> technicians = List.of(new Technician("Max Mustermann", "Master technician"),
            new Technician("Tobias Reiter", "Service technician"), new Technician("Jonas Berg", "Apprentice"));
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

    public String make = "", variant = "", vin = "", plate = "", year = "", owner = "", advisor = "", concern = "";
    public int mileage, mileageEntered;
    public int fuel = -1;
    public boolean lampsChecked, walkDone, liftUp, signed;
    public String lampsFound = "";
    public final List<Pin> pins = new ArrayList<>();
    private final List<Pin> truePins = new ArrayList<>();
    private String trueLamps = "";
    public final List<Item> items = new ArrayList<>();
    public Section section = Section.EXTERIOR;
    public Item current;

    public String task = "";
    public double taskT, taskDur;
    private Runnable taskDone;
    private final Deque<Item> queue = new ArrayDeque<>();
    public int photoNo;

    private final Preferences prefs;
    private final ScheduledExecutorService bg = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "vis-netman");
        t.setDaemon(true);
        return t;
    });
    private Consumer<String> notifier = s -> { };
    private AnimationTimer timer;
    private LocalDateTime started;
    private Random rnd = new Random();
    public int inspections;

    public InspectionCore(String model, String host, int port, String dLoc, String prefsNode) {
        this.model = model;
        this.sync = new OilSync(host, port, dLoc, FAMILY, DID);
        this.prefs = Preferences.userRoot().node(prefsNode + "/" + dLoc);
        speed.set(prefs.getDouble("speed", 1.0));
        String tech = prefs.get("technician", technicians.get(1).name());
        technician.set(technicians.stream().filter(x -> x.name().equals(tech)).findFirst().orElse(technicians.get(1)));
        technician.addListener((o, a, b) -> { if (b != null) prefs.put("technician", b.name()); });
        speed.addListener((o, a, b) -> prefs.putDouble("speed", b.doubleValue()));
        inspections = prefs.getInt("inspections", 2731);
    }

    public void setNotifier(Consumer<String> n) { notifier = n; }

    void toast(String s) { notifier.accept(s); }

    // ------------------------------------------------------------------ NETMAN

    public void start() {
        bg.scheduleWithFixedDelay(this::refresh, 0, 10, TimeUnit.SECONDS);
        bg.scheduleWithFixedDelay(() -> sync.heartbeat(model + (job.get() != null && phase.get() != Phase.IDLE ? " · inspection " + job.get().orderNo() : " · ready")),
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
        if (j.state() == OilJob.State.DONE) { toast("Inspection of order " + j.orderNo() + " is already done."); return false; }
        reset();
        job.set(j);
        bg.execute(() -> {
            Dossier d = null;
            try { d = sync.dossier(j.orderNo()); } catch (Exception ignored) { }
            Dossier fd = d;
            Platform.runLater(() -> {
                vehicle(fd, j, seeded("VI17:" + j.orderNo() + "/" + j.position()));
                if (job.get() != null && !claim()) return;
                started = LocalDateTime.now();
                phase.set(Phase.CHECKIN);
                prompt.set("Check-in: read the mileage, fuel level and warning lamps, walk around the vehicle and mark damage");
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
        started = LocalDateTime.now();
        phase.set(Phase.CHECKIN);
        prompt.set("Inspection without work order — check-in");
        bump();
    }

    public boolean busy() { return !task.isEmpty() || phase.get() == Phase.DECISION; }

    private void vehicle(Dossier d, OilJob j, Random r) {
        rnd = new Random(r.nextLong());
        String m = j == null ? "Skoda Octavia Combi (NX)" : Objects.toString(j.model(), "");
        make = d != null && d.v("make") != null ? d.v("make") : m.contains(" ") ? m.substring(0, m.indexOf(' ')) : m;
        vBody = d != null && d.v("body") != null ? d.v("body") : "";
        vWheelbase = d != null && d.v("wheelbase") != null ? d.v("wheelbase") : "";
        vColor = d != null && d.v("color") != null ? d.v("color") : "";
        variant = d != null && d.v("variant") != null ? d.v("variant") : m.contains(" ") ? m.substring(m.indexOf(' ') + 1) : m;
        vin = j != null && j.vin() != null && !j.vin().isBlank() ? j.vin() : "TMBJJ7NX5MY000417";
        plate = j == null ? "" : Objects.toString(j.plate(), "");
        owner = j == null ? "" : Objects.toString(j.owner(), "");
        advisor = j == null ? "" : Objects.toString(j.advisor(), "");
        String fr = d == null ? null : d.v("first_registration");
        year = fr != null && fr.length() >= 4 ? fr.substring(0, 4) : "2021";
        String mi = d == null ? null : d.v("mileage");
        try { mileage = mi != null ? Integer.parseInt(mi.replaceAll("[^0-9]", "")) : 48200; } catch (NumberFormatException e) { mileage = 48200; }
        mileage += 800 + r.nextInt(4000);
        int age = Math.max(1, 2026 - Integer.parseInt(year));
        double wear = Math.min(1, age / 25.0 + mileage / 500000.0);
        boolean neglected = age > 15 && r.nextDouble() < 0.7;
        String[] concerns = {"Squeaking noise when braking", "Annual inspection before HU", "Vehicle pulls to the left", "Lease return condition report",
                "Knocking over bumps at the front", "Warning lamp on the dashboard", "Pre-winter check"};
        concern = concerns[r.nextInt(concerns.length)];
        buildItems();
        // truth
        for (Item it : items) {
            it.tStatus = Status.GREEN;
            switch (it.id) {
                case "TFL", "TFR", "TRR", "TRL" -> it.tValue = round1(Math.max(1.0, 8.0 - 6.4 * ((mileage % 42000) / 42000.0) - r.nextDouble() * 0.9 + (it.id.startsWith("TR") ? 0.5 : 0) - (neglected ? 1.2 : 0)));
                case "PADF" -> it.tValue = round1(Math.max(1.5, 11 - 9 * ((mileage % 48000) / 48000.0) - r.nextDouble() * 1.2));
                case "PADR" -> it.tValue = round1(Math.max(1.8, 10 - 7.5 * ((mileage % 70000) / 70000.0) - r.nextDouble()));
                case "COOLF" -> it.tValue = -(36 - r.nextInt(neglected ? 24 : 6));
                case "BFW" -> it.tValue = round1(Math.min(4.2, ((age % 3) + 0.5) * 0.7 * (0.6 + r.nextDouble()) + (neglected ? 1.4 : 0)));
                case "BATT" -> it.tValue = Math.max(35, 100 - (age % 6) * 7 - r.nextInt(10) - (neglected ? 25 : 0));
                case "DOT" -> it.tValue = Math.min(12, Math.max(1, age > 6 ? 3 + r.nextInt(9) : 1 + r.nextInt(age + 1)));
                default -> { }
            }
            if (it.measured()) it.tStatus = rate(it, it.tValue);
            else {
                double p = r.nextDouble();
                double risk = (it.section == Section.UNDER || it.section == Section.BRAKES ? 0.38 : 0.14) * wear;
                if (it.id.equals("LAMPS")) p = 1;
                if (p < risk * 0.3) it.tStatus = Status.RED; else if (p < risk) it.tStatus = Status.AMBER;
                it.tNote = it.tStatus == Status.GREEN ? "" : defect(it, it.tStatus);
            }
        }
        Item spare = byId("SPARE");
        if (spare != null && r.nextDouble() < 0.3) spare.tStatus = Status.NA;
        int nPins = (int) Math.round(wear * 4 + r.nextDouble() * 2);
        String[] types = {"Scratch", "Dent", "Stone chip", "Scuff"};
        for (int i = 0; i < nPins; i++) truePins.add(new Pin(0.1 + r.nextDouble() * 0.8, 0.12 + r.nextDouble() * 0.76, types[r.nextInt(types.length)]));
        trueLamps = wear > 0.6 && r.nextDouble() < 0.6 ? "Engine (MIL)" : r.nextDouble() < 0.15 ? "Tyre pressure" : "";
        section = Section.EXTERIOR;
        current = items.get(0);
    }

    private static String defect(Item it, Status s) {
        boolean red = s == Status.RED;
        return switch (it.id) {
            case "HEAD" -> red ? "Low beam left inoperative" : "Headlight lens yellowed / aim low";
            case "IND" -> red ? "Indicator rear right inoperative" : "Indicator lens cracked";
            case "BRL" -> red ? "Third brake light inoperative" : "Brake light bulb dim";
            case "PLATE" -> red ? "Number plate light inoperative" : "Number plate light flickers";
            case "WIPER" -> red ? "Wiper blades torn, smearing" : "Wiper blades worn";
            case "SCREEN" -> red ? "Crack in the driver's field of view" : "Stone chip outside the field of view";
            case "BELT" -> red ? "Seat belt rear left does not retract" : "Seat belt webbing frayed";
            case "AUXB" -> red ? "Auxiliary belt cracked" : "Auxiliary belt glazed";
            case "HOSE" -> red ? "Coolant hose leaking" : "Coolant hose porous";
            case "LEAKT" -> red ? "Oil leak valve cover gasket, dripping" : "Oil sweating at the valve cover";
            case "DISCF", "DISCR" -> red ? "Discs below minimum thickness, scored" : "Discs with wear ridge";
            case "BHOSE" -> red ? "Brake hose cracked" : "Brake line light corrosion";
            case "TIE" -> red ? "Tie rod end play left" : "Tie rod boot cracked";
            case "ARMS" -> red ? "Lower control arm bush torn" : "Control arm bush cracked";
            case "SHOCK" -> red ? "Shock absorber front left leaking" : "Shock absorber misted";
            case "SPRING" -> red ? "Coil spring broken rear right" : "Spring corrosion";
            case "CV" -> red ? "CV boot torn, grease thrown" : "CV boot cracked";
            case "EXH" -> red ? "Exhaust mount broken, rear silencer loose" : "Exhaust heat shield rattling";
            case "CORR" -> red ? "Sill corrosion perforated" : "Surface corrosion underbody";
            case "FUEL" -> red ? "Fuel line chafed" : "Fuel line clip missing";
            case "LEAKB" -> red ? "Gearbox oil leak" : "Engine oil sweating oil pan";
            case "TYRED" -> red ? "Sidewall bulge front right" : "Uneven wear inner shoulder front";
            case "SPARE" -> red ? "Tyre repair kit sealant expired" : "Spare wheel pressure low";
            case "BFL" -> red ? "Brake fluid below MIN — check pads / leaks" : "Brake fluid near MIN";
            case "HORN" -> red ? "Horn inoperative" : "Horn weak";
            case "FOG" -> red ? "Rear fog light inoperative" : "Front fog light misaligned";
            case "WASH" -> red ? "Washer pump inoperative" : "Washer jets misaligned";
            case "MIRROR" -> red ? "Mirror glass broken" : "Mirror housing scratched";
            case "PBRAKE" -> red ? "Parking brake does not hold" : "Parking brake travel too long";
            case "AC" -> red ? "AC blows warm" : "AC cooling weak";
            case "ILIGHT" -> red ? "Interior light inoperative" : "Reading light inoperative";
            case "OIL" -> red ? "Engine oil below MIN" : "Engine oil dark, service due";
            case "COOL" -> red ? "Coolant below MIN" : "Coolant near MIN";
            case "WASHF" -> red ? "Washer fluid empty" : "Washer fluid low";
            default -> red ? it.name + " defective" : it.name + " worn";
        };
    }

    private void buildItems() {
        items.clear();
        Section s = Section.EXTERIOR;
        st(s, "HEAD", "Headlights low / high beam", "Bulb / lamp replacement", 45);
        st(s, "IND", "Indicators & hazard lights", "Bulb replacement", 18);
        st(s, "BRL", "Brake lights incl. third", "Bulb replacement", 22);
        st(s, "PLATE", "Tail, number plate & reversing lights", "Bulb replacement", 15);
        st(s, "FOG", "Fog lights", "Bulb replacement", 25);
        st(s, "HORN", "Horn", "Horn replacement", 65);
        st(s, "WIPER", "Wiper blades", "Wiper blades front", 42);
        st(s, "WASH", "Washer system", "Washer pump / jets", 55);
        st(s, "SCREEN", "Windscreen (chips / cracks)", "Windscreen repair / replacement", 120);
        st(s, "MIRROR", "Mirrors", "Mirror glass", 60);
        s = Section.INTERIOR;
        st(s, "LAMPS", "Warning lamps after engine start", "Diagnosis", 69);
        st(s, "BELT", "Seat belts & buckles", "Seat belt replacement", 180);
        st(s, "PBRAKE", "Parking brake travel / function", "Parking brake adjustment", 49);
        st(s, "AC", "Climate / AC function", "AC service", 119);
        st(s, "ILIGHT", "Interior lighting", "Bulb replacement", 12);
        s = Section.ENGINE;
        st(s, "OIL", "Engine oil level & condition", "Oil top-up / service", 39);
        st(s, "COOL", "Coolant level", "Coolant top-up", 19);
        add(new Item(s, "COOLF", "Coolant freeze protection", Kind.HIGH_BAD, "°C", -25, -15, "Coolant antifreeze correction", 49));
        st(s, "BFL", "Brake fluid level", "Brake fluid top-up", 15);
        add(new Item(s, "BFW", "Brake fluid water content", Kind.HIGH_BAD, "%", 2, 3, "Brake fluid change", 79));
        st(s, "WASHF", "Washer fluid", "Washer fluid top-up", 8);
        add(new Item(s, "BATT", "Battery state of health", Kind.LOW_BAD, "%", 75, 60, "Battery replacement", 189));
        st(s, "AUXB", "Auxiliary belt", "Auxiliary belt replacement", 95);
        st(s, "HOSE", "Coolant hoses", "Hose replacement", 85);
        st(s, "LEAKT", "Engine oil leaks (top)", "Valve cover gasket", 165);
        s = Section.TYRES;
        add(new Item(s, "TFL", "Tread depth front left", Kind.LOW_BAD, "mm", 3, 1.6, "Tyre replacement (axle pair)", 240));
        add(new Item(s, "TFR", "Tread depth front right", Kind.LOW_BAD, "mm", 3, 1.6, "Tyre replacement (axle pair)", 240));
        add(new Item(s, "TRR", "Tread depth rear right", Kind.LOW_BAD, "mm", 3, 1.6, "Tyre replacement (axle pair)", 240));
        add(new Item(s, "TRL", "Tread depth rear left", Kind.LOW_BAD, "mm", 3, 1.6, "Tyre replacement (axle pair)", 240));
        add(new Item(s, "DOT", "Tyre age (DOT)", Kind.HIGH_BAD, "years", 6, 10, "Tyre replacement (age)", 480));
        st(s, "TYRED", "Tyre damage / wear pattern", "Tyre replacement / alignment", 120);
        st(s, "SPARE", "Spare wheel / repair kit", "Repair kit", 35);
        s = Section.BRAKES;
        add(new Item(s, "PADF", "Brake pads front", Kind.LOW_BAD, "mm", 5, 3, "Brake pads front", 189));
        add(new Item(s, "PADR", "Brake pads rear", Kind.LOW_BAD, "mm", 5, 3, "Brake pads rear", 169));
        st(s, "DISCF", "Brake discs front", "Brake discs + pads front", 389);
        st(s, "DISCR", "Brake discs rear", "Brake discs + pads rear", 339);
        st(s, "BHOSE", "Brake hoses & lines", "Brake hose replacement", 129);
        s = Section.UNDER;
        st(s, "TIE", "Steering joints / tie rods", "Tie rod end + alignment", 219);
        st(s, "ARMS", "Control arms & bushes", "Control arm replacement + alignment", 349);
        st(s, "SHOCK", "Shock absorbers", "Shock absorbers (axle pair)", 520);
        st(s, "SPRING", "Springs", "Springs (axle pair)", 310);
        st(s, "CV", "Drive shafts / CV boots", "CV boot kit", 189);
        st(s, "EXH", "Exhaust system & mounts", "Exhaust mount / repair", 95);
        st(s, "CORR", "Underbody / sills corrosion", "Corrosion repair", 450);
        st(s, "FUEL", "Fuel & brake lines underbody", "Line repair", 140);
        st(s, "LEAKB", "Engine / gearbox leaks (bottom)", "Seal replacement", 260);
    }

    private void st(Section s, String id, String name, String work, double price) { add(new Item(s, id, name, Kind.STATUS, "status", 0, 0, work, price)); }

    private void add(Item it) { items.add(it); }

    public Item byId(String id) { return items.stream().filter(i -> i.id.equals(id)).findFirst().orElse(null); }

    public List<Item> items(Section s) { return items.stream().filter(i -> i.section == s).toList(); }

    public static Status rate(Item it, double v) {
        if (Double.isNaN(v)) return Status.OPEN;
        if (it.kind == Kind.LOW_BAD) return v < it.red ? Status.RED : v < it.amber ? Status.AMBER : Status.GREEN;
        if (it.kind == Kind.HIGH_BAD) return v >= it.red ? Status.RED : v >= it.amber ? Status.AMBER : Status.GREEN;
        return Status.GREEN;
    }

    // ------------------------------------------------------------------ check-in

    public void enterMileage(int km) { mileageEntered = km; bump(); }

    public void setFuel(int eighths) { fuel = eighths; bump(); }

    public void readCluster() {
        if (phase.get() != Phase.CHECKIN || !task.isEmpty()) return;
        run("Ignition on — reading the instrument cluster…", 2, () -> {
            mileageEntered = mileage;
            fuel = 2 + rnd.nextInt(5);
            lampsChecked = true;
            lampsFound = trueLamps;
            log("Check-in: " + mileage + " km · fuel " + fuel + "/8 · warning lamps: " + (trueLamps.isBlank() ? "none" : trueLamps));
            Item l = byId("LAMPS");
            if (!trueLamps.isBlank()) { l.tStatus = Status.AMBER; l.tNote = "Warning lamp on: " + trueLamps; }
        });
    }

    public void walkAround() {
        if (phase.get() != Phase.CHECKIN || !task.isEmpty()) return;
        run("Walk-around — documenting existing damage…", 3, () -> {
            for (Pin p : truePins) if (!pins.contains(p)) pins.add(p);
            walkDone = true;
            photoNo += pins.size();
            log("Walk-around: " + pins.size() + " existing damage(s) marked");
        });
    }

    public void addPin(double x, double y, String type) { if (phase.get() == Phase.CHECKIN || phase.get() == Phase.INSPECT) { pins.add(new Pin(x, y, type)); walkDone = true; bump(); } }

    public void removePin(Pin p) { pins.remove(p); bump(); }

    public boolean checkinDone() { return mileageEntered > 0 && fuel >= 0 && lampsChecked && walkDone; }

    public void startInspection() {
        if (phase.get() != Phase.CHECKIN || !task.isEmpty()) return;
        if (!checkinDone()) { toast("Complete the check-in: mileage, fuel, warning lamps and walk-around"); return; }
        phase.set(Phase.INSPECT);
        section = Section.EXTERIOR;
        current = items(section).get(0);
        prompt.set("Inspect: " + section.label + " — rate every item green / amber / red, add notes and photos");
        log("Inspection started · " + items.size() + " items");
        bump();
    }

    // ------------------------------------------------------------------ inspection

    private void run(String label, double dur, Runnable done) { task = label; taskT = 0; taskDur = dur; taskDone = done; bump(); }

    private void step(double dt) {
        if (!task.isEmpty()) {
            taskT += dt;
            if (taskT >= taskDur) { Runnable d = taskDone; task = ""; taskDone = null; if (d != null) d.run(); bump(); }
        }
    }

    public void choose(Section s) {
        if (phase.get() != Phase.INSPECT) return;
        if (s.lift && !liftUp) { section = s; requestLift(); return; }
        section = s;
        current = items(s).get(0);
        prompt.set("Inspect: " + s.label);
        bump();
    }

    public void choose(Item it) { current = it; bump(); }

    private void requestLift() {
        decision.set(Decision.LIFT_UP);
        phase.set(Phase.DECISION);
        prompt.set("Raise the vehicle: lift pads on the jacking points, raise to working height and check that the safety locks are engaged");
        bump();
    }

    public void liftConfirmed() {
        if (decision.get() != Decision.LIFT_UP) return;
        decision.set(Decision.NONE);
        phase.set(Phase.INSPECT);
        run("Raising the vehicle to working height…", 3, () -> {
            liftUp = true;
            log("Vehicle raised — safety locks engaged");
            current = items(section).get(0);
            prompt.set("Inspect: " + section.label);
            if (!queue.isEmpty()) inspectNext();
        });
    }

    public void lower() {
        if (!liftUp || !task.isEmpty() || phase.get() != Phase.INSPECT) return;
        run("Lowering the vehicle…", 2.5, () -> { liftUp = false; log("Vehicle lowered"); });
    }

    /** Technician inspects the item: the observed condition and measurement are entered. */
    public void inspect(Item it) {
        if (phase.get() != Phase.INSPECT || !task.isEmpty()) return;
        if (it.section.lift && !liftUp) { section = it.section; current = it; queue.addFirst(it); requestLift(); return; }
        current = it;
        run("Inspecting " + it.name + "…", it.measured() ? 1.4 : 0.9, () -> {
            if (it.measured()) { it.value = it.tValue; it.status = rate(it, it.value); }
            else it.status = it.tStatus;
            if (it.note.isBlank()) it.note = it.tNote;
            log(it.section.label + " · " + it.name + ": " + it.status.label + (it.measured() ? " (" + fmt(it) + ")" : "") + (it.note.isBlank() ? "" : " — " + it.note));
            if (it.finding() && autoPhoto) takePhoto(it);
            else inspectNext();
        });
    }

    public boolean autoPhoto = true;

    public void inspectSection() {
        if (phase.get() != Phase.INSPECT || !task.isEmpty()) return;
        queue.clear();
        for (Item it : items(section)) if (it.status == Status.OPEN) queue.add(it);
        inspectNext();
    }

    public void inspectAll() {
        if (phase.get() != Phase.INSPECT || !task.isEmpty()) return;
        queue.clear();
        for (Item it : items) if (it.status == Status.OPEN) queue.add(it);
        inspectNext();
    }

    private void inspectNext() {
        if (queue.isEmpty()) { prompt.set(openCount() == 0 ? "All items rated — review the summary, approvals and sign off" : "Section done — " + openCount() + " item(s) still open"); return; }
        Item n = queue.poll();
        if (n.section != section) section = n.section;
        inspect(n);
    }

    public void setStatus(Item it, Status s) { it.status = s; bump(); }

    public void setValue(Item it, double v) { it.value = v; it.status = rate(it, v); bump(); }

    public void setNote(Item it, String n) { it.note = n; }

    public void takePhoto(Item it) {
        if (!task.isEmpty() && !task.startsWith("Inspecting")) return;
        run("Taking photo of " + it.name + "…", 0.6, () -> {
            photoNo++;
            it.photos.add(new Photo(it.id, LocalDateTime.now().format(HM), photoNo));
            log("Photo #" + photoNo + " · " + it.name);
            if (!queue.isEmpty()) inspectNext(); else if (decision.get() == Decision.NONE && pendingFinish) { pendingFinish = false; finish(); }
        });
    }

    public long openCount() { return items.stream().filter(i -> i.status == Status.OPEN).count(); }

    public long count(Status s) { return items.stream().filter(i -> i.status == s).count(); }

    public List<Item> findings() { return items.stream().filter(Item::finding).sorted(Comparator.comparing((Item i) -> i.status == Status.RED ? 0 : 1)).toList(); }

    public List<Item> missingPhotos() { return findings().stream().filter(i -> i.photos.isEmpty() && !i.note.contains("no photo")).toList(); }

    private boolean pendingFinish;

    public void finish() {
        if (phase.get() != Phase.INSPECT || !task.isEmpty()) return;
        if (openCount() > 0) { toast(openCount() + " item(s) not rated yet"); return; }
        if (!missingPhotos().isEmpty()) {
            decision.set(Decision.PHOTO_MISSING);
            phase.set(Phase.DECISION);
            prompt.set(missingPhotos().size() + " amber / red finding(s) without photo evidence — the customer report needs a photo for every finding");
            bump();
            return;
        }
        if (liftUp) { run("Lowering the vehicle…", 2.5, () -> { liftUp = false; log("Vehicle lowered"); finish(); }); return; }
        phase.set(Phase.RESULT);
        prompt.set("Summary: " + count(Status.GREEN) + " green · " + count(Status.AMBER) + " amber · " + count(Status.RED) + " red — record the customer decision and sign off");
        log("Inspection finished · " + count(Status.RED) + " red · " + count(Status.AMBER) + " amber");
        bump();
    }

    public void takeMissingPhotos() {
        if (decision.get() != Decision.PHOTO_MISSING) return;
        decision.set(Decision.NONE);
        phase.set(Phase.INSPECT);
        queue.clear();
        List<Item> miss = missingPhotos();
        for (int i = 0; i < miss.size(); i++) {
            Item it = miss.get(i);
            it.photos.add(new Photo(it.id, LocalDateTime.now().format(HM), ++photoNo));
        }
        log(miss.size() + " missing photo(s) taken");
        finish();
    }

    public void finishWithoutPhotos() {
        if (decision.get() != Decision.PHOTO_MISSING) return;
        decision.set(Decision.NONE);
        phase.set(Phase.INSPECT);
        for (Item it : missingPhotos()) it.note = (it.note.isBlank() ? "" : it.note + " · ") + "no photo";
        log("Finished without photos for " + missingPhotos().size() + " finding(s)");
        finish();
    }

    public void approve(Item it, Approval a) { if (phase.get() == Phase.RESULT) { it.approval = a; bump(); } }

    public void approveAll(boolean redOnly) { for (Item it : findings()) if (!redOnly || it.status == Status.RED) it.approval = Approval.APPROVED; else if (it.approval == Approval.NONE) it.approval = Approval.DECLINED; bump(); }

    public void sign(boolean on) { signed = on; bump(); }

    public double estimate() { return findings().stream().mapToDouble(i -> i.price).sum(); }

    public double approvedTotal() { return findings().stream().filter(i -> i.approval == Approval.APPROVED).mapToDouble(i -> i.price).sum(); }

    public boolean passed() { return count(Status.RED) == 0; }

    public String diagnosis() {
        List<String> red = findings().stream().filter(i -> i.status == Status.RED).map(i -> i.name + (i.note.isBlank() ? "" : " (" + i.note + ")")).toList();
        List<String> amb = findings().stream().filter(i -> i.status == Status.AMBER).map(i -> i.name).toList();
        if (red.isEmpty() && amb.isEmpty()) return "No findings — vehicle in good condition";
        return (red.isEmpty() ? "" : "Urgent: " + String.join("; ", red)) + (amb.isEmpty() ? "" : (red.isEmpty() ? "" : " · ") + "Soon: " + String.join("; ", amb));
    }

    // ------------------------------------------------------------------ protocol

    public void post(Runnable after) {
        if (phase.get() != Phase.RESULT) return;
        if (!signed) { toast("Technician sign-off required"); return; }
        if (findings().stream().anyMatch(i -> i.approval == Approval.NONE)) { toast("Record the customer decision (approve / decline) for every finding"); return; }
        OilJob j = job.get();
        boolean ok = passed();
        if (j == null) {
            toast("Inspection finished (" + (ok ? "OK" : "NOT OK") + ") — no work order, nothing sent to the DMS");
            reset(); prompt.set("Select a work order"); bump();
            if (after != null) after.run();
            return;
        }
        inspections++;
        prefs.putInt("inspections", inspections);
        String xml = payload(ok);
        bg.execute(() -> {
            try {
                sync.storeResult(j, ok, xml);
                Platform.runLater(() -> toast("Inspection of order " + j.orderNo() + " sent to the DMS (" + (ok ? "OK" : "NOT OK") + ")"));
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
        String spec = make + " " + variant + " · " + year + " · " + mileageEntered + " km · VIN " + vin + " · concern: " + concern;
        LocalDateTime fin = LocalDateTime.now();
        StringBuilder x = new StringBuilder();
        x.append("<MEASUREMENTS TECHNICIAN=\"").append(esc(technician.get().name())).append("\" STATION=\"").append(sync.dLoc())
                .append("\" MODEL=\"").append(esc(model)).append("\" WORKSHOP=\"WorkshopNet Service Center\" SPEC=\"").append(esc(spec))
                .append("\" STARTED=\"").append((started == null ? fin : started).format(TS)).append("\" FINISHED=\"").append(fin.format(TS)).append("\">");
        String g = "Check-in";
        Measurements.add(x, g, "Mileage", String.valueOf(mileage), String.valueOf(mileageEntered), "0", "999999", "km", true);
        Measurements.add(x, g, "Fuel level", "0", fuel + "/8", "0/8", "8/8", "eighths", true);
        Measurements.add(x, g, "Warning lamps", "none", lampsFound.isBlank() ? "none" : lampsFound, "none", "none", "lamps", lampsFound.isBlank());
        Measurements.add(x, g, "Existing damage (walk-around)", "0", String.valueOf(pins.size()), "0", "99", "count", true);
        Measurements.add(x, g, "Customer concern", concern, concern, "recorded", "recorded", "text", true);
        for (Item it : items) {
            String after = it.measured() ? fmtV(it) + " · " + it.status.label : it.status.label + (it.note.isBlank() ? "" : " · " + it.note);
            String min = it.kind == Kind.LOW_BAD ? "red < " + fmtN(it.red) : it.kind == Kind.HIGH_BAD ? "green < " + fmtN(it.amber) : "OK";
            String max = it.kind == Kind.LOW_BAD ? "green ≥ " + fmtN(it.amber) : it.kind == Kind.HIGH_BAD ? "red ≥ " + fmtN(it.red) : "OK";
            String photos = it.photos.isEmpty() ? "" : " · " + it.photos.size() + " photo(s)";
            Measurements.add(x, it.section.label, it.name, "checked", after + photos + (it.finding() ? " · " + it.approval.name().toLowerCase() : ""), min, max, it.unit, it.status != Status.RED);
        }
        g = "Summary";
        Measurements.add(x, g, "Items green / amber / red / n.a.", String.valueOf(items.size()), count(Status.GREEN) + " / " + count(Status.AMBER) + " / " + count(Status.RED) + " / " + count(Status.NA),
                "0 red", "0 red", "count", passed());
        Measurements.add(x, g, "Recommended work (estimate)", "0", String.format(Locale.US, "%.2f", estimate()), "0", String.format(Locale.US, "%.2f", estimate()), "EUR", true);
        Measurements.add(x, g, "Approved by customer", "0", String.format(Locale.US, "%.2f", approvedTotal()), "0", String.format(Locale.US, "%.2f", estimate()), "EUR", true);
        Measurements.add(x, g, "Photos", "0", String.valueOf(photoNo), "0", "999", "count", true);
        Measurements.add(x, g, "Technician sign-off", "required", signed ? technician.get().name() : "missing", "signed", "signed", "signature", signed);
        Measurements.add(x, g, "Findings", ok ? "none urgent" : "urgent", diagnosis(), "no red finding", "no red finding", "verdict", ok);
        Measurements.add(x, g, "Overall result", ok ? "OK" : "NOT OK", ok ? "OK" : "NOT OK", "OK", "OK", "verdict", ok);
        x.append("</MEASUREMENTS>");
        return x.toString();
    }

    // ------------------------------------------------------------------ helpers

    public static String fmt(Item it) { return fmtV(it); }

    static String fmtV(Item it) { return Double.isNaN(it.value) ? "not measured" : fmtN(it.value) + " " + it.unit; }

    static String fmtN(double v) { return v == Math.rint(v) ? String.format(Locale.US, "%.0f", v) : String.format(Locale.US, "%.1f", v); }

    private static double round1(double v) { return Math.round(v * 10) / 10.0; }

    private void reset() {
        phase.set(Phase.IDLE);
        decision.set(Decision.NONE);
        items.clear();
        pins.clear();
        truePins.clear();
        queue.clear();
        mileageEntered = 0;
        fuel = -1;
        lampsChecked = walkDone = liftUp = signed = false;
        lampsFound = trueLamps = "";
        photoNo = 0;
        task = "";
        taskDone = null;
        current = null;
        pendingFinish = false;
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
        return "red=" + items.stream().filter(i -> i.tStatus == Status.RED).map(i -> i.id).toList() + " amber=" + items.stream().filter(i -> i.tStatus == Status.AMBER).map(i -> i.id).toList()
                + " pins=" + truePins.size() + " lamps=" + trueLamps;
    }

    static String esc(String s) { return s == null ? "" : s.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;"); }

    public void shutdown() {
        if (timer != null) timer.stop();
        sync.stop();
        bg.shutdownNow();
        sync.logout();
    }
}
