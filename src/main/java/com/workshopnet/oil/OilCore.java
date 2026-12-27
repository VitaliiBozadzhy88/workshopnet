package com.workshopnet.oil;

import com.workshopnet.model.Dossier;
import com.workshopnet.model.OrderStatus;
import com.workshopnet.oil.OilCatalog.Fluid;
import javafx.animation.AnimationTimer;
import javafx.application.Platform;
import javafx.beans.property.*;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.prefs.Preferences;

/**
 * Shared engine of both oil-management station apps: bulk tanks with levels and reorder points,
 * dispense meters (hose reels), technicians with PINs, the dispense simulation (flow ramp, preset
 * slow-down and auto-stop, trigger pause), the transaction log and the NETMAN work-order link.
 */
public class OilCore {

    public static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    // ------------------------------------------------------------------ model

    public static final class Tank {
        public final String id;
        public final Fluid fluid;
        public final double capacity;
        public final double reorderAt;
        public final DoubleProperty level = new SimpleDoubleProperty();

        Tank(String id, Fluid fluid, double capacity, double reorderAt, double level) {
            this.id = id;
            this.fluid = fluid;
            this.capacity = capacity;
            this.reorderAt = reorderAt;
            this.level.set(level);
        }

        public double percent() { return level.get() / capacity * 100; }

        public boolean low() { return level.get() <= reorderAt; }

        public boolean critical() { return level.get() <= capacity * 0.08; }
    }

    public static final class Meter {
        public final int no;
        public final Tank tank;
        public final String bay;
        public final StringProperty state = new SimpleStringProperty("Idle");

        Meter(int no, Tank tank, String bay) {
            this.no = no;
            this.tank = tank;
            this.bay = bay;
        }

        public String label() { return "Meter " + no + " · " + tank.fluid.name(); }
    }

    public record Technician(String name, String pin, String role) {}

    public record Transaction(String time, String orderNo, int position, String technician, String fluid, String meter,
                              double preset, double dispensed, String mode, String result, String plate) {}

    public enum Phase { IDLE, READY, DISPENSING, PAUSED, DONE }

    // ------------------------------------------------------------------ state

    public final String model;
    public final OilSync sync;
    public final List<Tank> tanks = new ArrayList<>();
    public final List<Meter> meters = new ArrayList<>();
    public final List<Technician> technicians = List.of(
            new Technician("Max Mustermann", "1234", "Master technician"),
            new Technician("Tobias Reiter", "2222", "Technician"),
            new Technician("Ayse Demir", "3333", "Technician"),
            new Technician("Jan Kowalski", "4444", "Technician"),
            new Technician("Ivan Petrenko", "5555", "Technician"));
    public final ObservableList<OilJob> jobs = FXCollections.observableArrayList();
    public final ObservableList<Transaction> transactions = FXCollections.observableArrayList();
    public final BooleanProperty online = new SimpleBooleanProperty(false);
    public final StringProperty status = new SimpleStringProperty("Connecting…");

    // current dispense
    public final ObjectProperty<OilJob> job = new SimpleObjectProperty<>();
    public final ObjectProperty<Dossier> dossier = new SimpleObjectProperty<>();
    public final ObjectProperty<OilCatalog.Recommendation> recommendation = new SimpleObjectProperty<>();
    public final ObjectProperty<Technician> technician = new SimpleObjectProperty<>();
    public final ObjectProperty<Meter> meter = new SimpleObjectProperty<>();
    public final DoubleProperty preset = new SimpleDoubleProperty(0);
    public final DoubleProperty dispensed = new SimpleDoubleProperty(0);
    public final DoubleProperty flow = new SimpleDoubleProperty(0);
    public final ObjectProperty<Phase> phase = new SimpleObjectProperty<>(Phase.IDLE);
    public final DoubleProperty wasteDrained = new SimpleDoubleProperty(0);
    /** Simulation speed: 1 = real time. */
    public final DoubleProperty speed = new SimpleDoubleProperty(2);

    private final Preferences prefs;
    private final Path logFile;
    private final ScheduledExecutorService bg = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "oil-netman");
        t.setDaemon(true);
        return t;
    });
    private Consumer<String> notifier = s -> { };
    private LocalDateTime started;
    private double maxFlow;
    private boolean triggerHeld;
    private AnimationTimer timer;
    private Tank waste;

    public OilCore(String model, String host, int port, String dLoc, String prefsNode) {
        this.model = model;
        this.sync = new OilSync(host, port, dLoc);
        this.prefs = Preferences.userRoot().node(prefsNode + "/" + dLoc);
        this.logFile = Path.of(System.getProperty("user.home"), ".workshopnet", "oil", dLoc + "-transactions.csv");
        speed.set(prefs.getDouble("speed", 2));
        int i = 1;
        double[] caps = {1000, 1000, 600, 600, 400, 200};
        for (Fluid f : OilCatalog.BULK) {
            double cap = caps[i - 1];
            Tank t = new Tank("T" + i, f, cap, cap * 0.2, prefs.getDouble("tank." + f.code(), cap * (0.35 + 0.55 * ((i * 37) % 10) / 10.0)));
            tanks.add(t);
            meters.add(new Meter(i, t, i <= 3 ? "Bay 1-3 oil bar" : "Bay 4-6 oil bar"));
            i++;
        }
        waste = new Tank("W1", OilCatalog.WASTE, 1500, 1200, prefs.getDouble("tank.WASTE", 640));
        loadLog();
    }

    public Tank wasteTank() { return waste; }

    public void setNotifier(Consumer<String> n) { notifier = n; }

    public Optional<Tank> tankFor(Fluid f) {
        return tanks.stream().filter(t -> t.fluid.equals(f)).findFirst();
    }

    public Optional<Meter> meterFor(Fluid f) {
        return meters.stream().filter(m -> m.tank.fluid.equals(f)).findFirst();
    }

    public Optional<Technician> byPin(String pin) {
        return technicians.stream().filter(t -> t.pin().equals(pin)).findFirst();
    }

    // ------------------------------------------------------------------ NETMAN

    public void start() {
        bg.scheduleWithFixedDelay(this::refresh, 0, 10, TimeUnit.SECONDS);
        bg.scheduleWithFixedDelay(() -> sync.heartbeat(heartbeatInfo()), 1, 25, TimeUnit.SECONDS);
        sync.watchEvents(() -> bg.execute(this::refresh));
    }

    public void refreshNow() {
        bg.execute(this::refresh);
    }

    private void refresh() {
        try {
            List<OilJob> list = sync.fetch();
            list.sort(Comparator.comparing((OilJob j) -> j.state().ordinal() == 1 ? 0 : j.state().ordinal() + 1)
                    .thenComparing(OilJob::date, Comparator.reverseOrder()).thenComparing(OilJob::orderNo, Comparator.reverseOrder()));
            Platform.runLater(() -> {
                jobs.setAll(list);
                online.set(true);
                status.set("NETMAN " + sync.endpoint() + " · " + list.stream().filter(j -> j.state() == OilJob.State.NEW).count() + " open job(s)");
                OilJob cur = job.get();
                if (cur != null && phase.get() == Phase.IDLE) {
                    list.stream().filter(j -> j.orderNo().equals(cur.orderNo()) && j.position() == cur.position()).findFirst().ifPresent(job::set);
                }
            });
        } catch (Exception e) {
            Platform.runLater(() -> {
                online.set(false);
                status.set("NETMAN offline (" + sync.endpoint() + ") — retrying");
            });
        }
    }

    private String heartbeatInfo() {
        OilJob j = job.get();
        return model + (j != null && phase.get() != Phase.IDLE ? " · dispensing " + j.orderNo() : " · ready");
    }

    /** Selects a job: loads the vehicle dossier and the oil recommendation in the background. */
    public void select(OilJob j, Runnable whenLoaded) {
        if (phase.get() == Phase.DISPENSING || phase.get() == Phase.PAUSED) {
            notifier.accept("Finish the running dispense first.");
            return;
        }
        job.set(j);
        dossier.set(null);
        phase.set(Phase.IDLE);
        dispensed.set(0);
        flow.set(0);
        bg.execute(() -> {
            Dossier d = null;
            try { d = sync.dossier(j.orderNo()); } catch (Exception ignored) { }
            Dossier fd = d;
            OilCatalog.Recommendation rec = OilCatalog.recommend(fd, j.model());
            Platform.runLater(() -> {
                dossier.set(fd);
                recommendation.set(rec);
                preset.set(rec.litres());
                meterFor(rec.fluid()).ifPresent(meter::set);
                if (whenLoaded != null) whenLoaded.run();
            });
        });
    }

    /** Claims the job for this station; false when another station was first. */
    public boolean claim() {
        OilJob j = job.get();
        if (j == null) return false;
        if (j.state() == OilJob.State.MINE) return true;
        OilSync.Claim c = sync.claim(j);
        switch (c.state()) {
            case TAKEN -> {
                job.set(new OilJob(j.orderNo(), j.position(), j.dId(), j.description(), j.plate(), j.model(), j.owner(), j.vin(),
                        j.advisor(), j.date(), OilJob.State.MINE, sync.dLoc()));
                refreshNow();
                return true;
            }
            case REJECTED -> {
                notifier.accept("Order " + j.orderNo() + " is already in work at " + (c.takenBy() == null ? "another station" : c.takenBy()));
                refreshNow();
                return false;
            }
            default -> {
                notifier.accept("NETMAN not reachable — dispense is recorded locally.");
                return true;
            }
        }
    }

    // ------------------------------------------------------------------ dispensing

    /** Arms the meter (PIN checked, job claimed, meter and preset chosen). */
    public boolean arm() {
        if (technician.get() == null) { notifier.accept("Enter a technician PIN first."); return false; }
        if (meter.get() == null) { notifier.accept("Select a meter / fluid."); return false; }
        Tank t = meter.get().tank;
        if (t.level.get() < Math.max(0.5, preset.get())) {
            notifier.accept("Tank " + t.id + " (" + t.fluid.name() + ") has only " + fmt(t.level.get()) + " l — refill first.");
            return false;
        }
        if (job.get() != null && !claim()) return false;
        dispensed.set(0);
        flow.set(0);
        phase.set(Phase.READY);
        meter.get().state.set("Authorised");
        return true;
    }

    /** Trigger pressed (true) / released (false). With a preset the meter stops by itself. */
    public void trigger(boolean pressed) {
        triggerHeld = pressed;
        Phase p = phase.get();
        if (pressed && (p == Phase.READY || p == Phase.PAUSED)) {
            if (p == Phase.READY) {
                started = LocalDateTime.now();
                maxFlow = 8.2 + Math.random() * 1.4;
            }
            phase.set(Phase.DISPENSING);
            meter.get().state.set("Dispensing");
            runTimer();
        } else if (!pressed && p == Phase.DISPENSING) {
            phase.set(Phase.PAUSED);
            flow.set(0);
            meter.get().state.set("Paused");
        }
    }

    private void runTimer() {
        if (timer != null) return;
        timer = new AnimationTimer() {
            long last;

            @Override
            public void handle(long now) {
                if (last == 0) { last = now; return; }
                double dt = (now - last) / 1e9 * speed.get();
                last = now;
                if (phase.get() != Phase.DISPENSING) {
                    flow.set(0);
                    return;
                }
                double target = maxFlow;
                double left = preset.get() > 0 ? preset.get() - dispensed.get() : Double.MAX_VALUE;
                if (left < 0.35) target = 1.4;                      // preset meters close slowly at the end
                double f = flow.get() + (target - flow.get()) * Math.min(1, dt * 2.5);
                flow.set(f);
                double add = f / 60.0 * dt;
                Tank t = meter.get().tank;
                if (add >= left) add = left;
                add = Math.min(add, t.level.get());
                dispensed.set(dispensed.get() + add);
                t.level.set(t.level.get() - add);
                if (preset.get() > 0 && preset.get() - dispensed.get() < 0.0005) {
                    dispensed.set(preset.get() + Math.round((Math.random() - 0.3) * 2) / 100.0);
                    stopTimer();
                    complete();
                } else if (t.level.get() <= 0) {
                    stopTimer();
                    notifier.accept("Tank " + t.id + " empty — dispense stopped.");
                    complete();
                }
            }
        };
        timer.start();
    }

    private void stopTimer() {
        if (timer != null) timer.stop();
        timer = null;
        flow.set(0);
    }

    /** Ends an open (no preset) or paused dispense manually. */
    public void stop() {
        if (phase.get() == Phase.DISPENSING || phase.get() == Phase.PAUSED) {
            stopTimer();
            complete();
        }
    }

    private void complete() {
        phase.set(Phase.DONE);
        if (meter.get() != null) meter.get().state.set("Idle");
        saveLevels();
    }

    /** Cancels an armed or finished-but-not-posted dispense and gives the job back. */
    public void cancel() {
        stopTimer();
        OilJob j = job.get();
        if (j != null && j.state() == OilJob.State.MINE && dispensed.get() == 0) {
            bg.execute(() -> { sync.release(j, OrderStatus.NEW); refresh(); });
        }
        if (meter.get() != null) meter.get().state.set("Idle");
        phase.set(Phase.IDLE);
        dispensed.set(0);
    }

    /** Within the tolerance of the preset: −0.10 l … +0.15 l. */
    public boolean inTolerance() {
        return preset.get() <= 0 || (dispensed.get() >= preset.get() - 0.10 && dispensed.get() <= preset.get() + 0.15);
    }

    /** Records the transaction and posts it to the work order. */
    public void post(String mode, Runnable after) {
        OilJob j = job.get();
        Meter m = meter.get();
        Technician tech = technician.get();
        if (m == null || tech == null) return;
        LocalDateTime fin = LocalDateTime.now();
        boolean ok = inTolerance();
        double drained = wasteDrained.get();
        if (drained > 0) {
            waste.level.set(Math.min(waste.capacity, waste.level.get() + drained));
        }
        Transaction tr = new Transaction(fin.format(TS), j == null ? "—" : j.orderNo(), j == null ? 0 : j.position(), tech.name(),
                m.tank.fluid.name(), "Meter " + m.no, preset.get(), round(dispensed.get()), mode, ok ? "OK" : "NOT_OK",
                j == null ? "" : j.plate());
        transactions.add(0, tr);
        appendLog(tr);
        saveLevels();
        if (j == null) {
            notifier.accept("Dispense recorded (no work order): " + fmt(dispensed.get()) + " l " + m.tank.fluid.name());
            reset(after);
            return;
        }
        String xml = payload(j, m, tech, fin, ok, mode, drained);
        bg.execute(() -> {
            try {
                sync.storeResult(j, ok, xml);
                Platform.runLater(() -> notifier.accept("Posted to work order " + j.orderNo() + ": " + fmt(dispensed.get()) + " l "
                        + m.tank.fluid.name() + (ok ? "" : " — outside tolerance")));
            } catch (Exception e) {
                Platform.runLater(() -> notifier.accept("NETMAN: " + e.getMessage() + " — transaction kept locally."));
            }
            refresh();
            Platform.runLater(() -> reset(after));
        });
    }

    private void reset(Runnable after) {
        phase.set(Phase.IDLE);
        job.set(null);
        dossier.set(null);
        recommendation.set(null);
        dispensed.set(0);
        wasteDrained.set(0);
        if (after != null) after.run();
    }

    private String payload(OilJob j, Meter m, Technician tech, LocalDateTime fin, boolean ok, String mode, double drained) {
        Dossier d = dossier.get();
        String spec = d == null ? Objects.toString(j.model(), "") : (Objects.toString(d.v("make"), "") + " " + Objects.toString(d.v("variant"), "")).trim();
        double secs = Math.max(1, java.time.Duration.between(started == null ? fin : started, fin).toMillis() / 1000.0);
        double avg = dispensed.get() / (secs * speed.get()) * 60;
        StringBuilder x = new StringBuilder();
        x.append("<MEASUREMENTS TECHNICIAN=\"").append(esc(tech.name())).append("\" STATION=\"").append(sync.dLoc())
                .append("\" MODEL=\"").append(esc(model)).append("\" WORKSHOP=\"WorkshopNet Service Center\" SPEC=\"").append(esc(spec))
                .append("\" STARTED=\"").append((started == null ? fin : started).format(TS)).append("\" FINISHED=\"").append(fin.format(TS)).append("\">");
        OilCatalog.Recommendation rec = recommendation.get();
        String fluidName = m.tank.fluid.name() + " · " + m.tank.fluid.approvals();
        String recName = rec == null ? m.tank.fluid.name() : rec.fluid().name();
        boolean match = rec == null || rec.fluid().equals(m.tank.fluid);
        double recLitres = rec == null ? (preset.get() > 0 ? preset.get() : dispensed.get()) : rec.litres();
        double target = preset.get() > 0 ? preset.get() : recLitres;
        m(x, "Engine oil", "Fluid", recName, fluidName, recName, recName, "grade", match);
        m(x, "Engine oil", "Fill quantity (manufacturer)", fmt(recLitres), fmt(target), fmt(recLitres - 0.10), fmt(recLitres + 0.15), "l",
                Math.abs(target - recLitres) <= 0.15);
        m(x, "Dispense", "Preset quantity", fmt(recLitres), preset.get() > 0 ? fmt(preset.get()) : fmt(dispensed.get()), "0.00", fmt(m.tank.capacity), "l", true);
        m(x, "Dispense", "Dispensed quantity", "0.00", fmt(dispensed.get()), fmt(target - 0.10), fmt(target + 0.15), "l", ok);
        m(x, "Dispense", "Average flow", fmt(maxFlow), fmt(avg), "0.0", "12.0", "l/min", true);
        m(x, "Dispense", "Meter", "Meter " + m.no, "Meter " + m.no + " · " + m.bay, "Meter " + m.no, "Meter " + m.no, "hose reel", true);
        m(x, "Dispense", "Mode", mode, mode, mode, mode, "mode", true);
        m(x, "Tank " + m.tank.id, "Level", fmt(m.tank.level.get() + dispensed.get()), fmt(m.tank.level.get()), fmt(m.tank.reorderAt), fmt(m.tank.capacity), "l", true);
        if (drained > 0) m(x, "Waste oil", "Drained and collected", "0.00", fmt(drained), fmt(Math.max(0, recLitres - 1.0)), fmt(recLitres + 1.0), "l", true);
        x.append("</MEASUREMENTS>");
        return x.toString();
    }

    private static void m(StringBuilder x, String g, String n, String before, String after, String min, String max, String unit, boolean ok) {
        com.workshopnet.protocol.Measurements.add(x, g, n, before, after, min, max, unit, ok);
    }

    // ------------------------------------------------------------------ tanks & persistence

    public void refill(Tank t, double litres) {
        t.level.set(Math.min(t.capacity, t.level.get() + litres));
        saveLevels();
        notifier.accept("Delivery booked: " + fmt(litres) + " l " + t.fluid.name() + " → tank " + t.id);
    }

    public void emptyWaste() {
        waste.level.set(0);
        saveLevels();
        notifier.accept("Waste oil collected — tank W1 emptied.");
    }

    public void saveLevels() {
        for (Tank t : tanks) prefs.putDouble("tank." + t.fluid.code(), t.level.get());
        prefs.putDouble("tank.WASTE", waste.level.get());
        prefs.putDouble("speed", speed.get());
    }

    private void loadLog() {
        try {
            if (!Files.exists(logFile)) return;
            List<String> lines = Files.readAllLines(logFile, StandardCharsets.UTF_8);
            List<Transaction> list = new ArrayList<>();
            for (String l : lines) {
                String[] a = l.split(";", -1);
                if (a.length < 11) continue;
                list.add(new Transaction(a[0], a[1], Integer.parseInt(a[2]), a[3], a[4], a[5], Double.parseDouble(a[6]),
                        Double.parseDouble(a[7]), a[8], a[9], a[10]));
            }
            Collections.reverse(list);
            transactions.setAll(list.subList(0, Math.min(500, list.size())));
        } catch (Exception ignored) {
        }
    }

    private void appendLog(Transaction t) {
        try {
            Files.createDirectories(logFile.getParent());
            String line = String.join(";", t.time(), t.orderNo(), String.valueOf(t.position()), t.technician(), t.fluid(), t.meter(),
                    String.valueOf(t.preset()), String.valueOf(t.dispensed()), t.mode(), t.result(), t.plate()) + "\n";
            Files.writeString(logFile, line, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException ignored) {
        }
    }

    public Path logFile() { return logFile; }

    public void shutdown() {
        saveLevels();
        sync.stop();
        bg.shutdownNow();
        sync.logout();
    }

    // ------------------------------------------------------------------ helpers

    public static String fmt(double v) {
        return String.format(Locale.US, "%.2f", v);
    }

    static double round(double v) {
        return Math.round(v * 100) / 100.0;
    }

    static String esc(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;");
    }

    public double litresToday() {
        String today = java.time.LocalDate.now().toString();
        return transactions.stream().filter(t -> t.time().startsWith(today)).mapToDouble(Transaction::dispensed).sum();
    }

    public long jobsToday() {
        String today = java.time.LocalDate.now().toString();
        return transactions.stream().filter(t -> t.time().startsWith(today)).count();
    }

    public boolean triggerHeld() { return triggerHeld; }
}
