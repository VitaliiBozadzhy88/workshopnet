package com.workshopnet.ui;

import com.workshopnet.model.*;
import com.workshopnet.service.WorkshopNetService;
import javafx.application.Platform;

import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Shared state of the DMS window: orders, stations and results as last received from NETMAN.
 * Views register listeners and redraw when the data changes (on the FX thread).
 */
public class LiveData {

    private final WorkshopNetService service;
    private List<Order> orders = new ArrayList<>();
    private Map<String, StationInfo> stations = new HashMap<>();
    private List<TestResult> results = new ArrayList<>();
    private final List<Runnable> orderListeners = new CopyOnWriteArrayList<>();
    private final List<Runnable> stationListeners = new CopyOnWriteArrayList<>();
    private final List<Runnable> resultListeners = new CopyOnWriteArrayList<>();

    private final javafx.beans.property.IntegerProperty busy = new javafx.beans.property.SimpleIntegerProperty();

    /** Number of NETMAN requests in flight (drives the top-bar preloader). */
    public javafx.beans.property.IntegerProperty busyProperty() { return busy; }

    /** Counts a request as busy until it completes. */
    public <T> java.util.concurrent.CompletableFuture<T> track(java.util.concurrent.CompletableFuture<T> f) {
        Platform.runLater(() -> busy.set(busy.get() + 1));
        f.whenComplete((r, e) -> Platform.runLater(() -> busy.set(Math.max(0, busy.get() - 1))));
        return f;
    }

    public LiveData(WorkshopNetService service) {
        this.service = service;
        try { orders = service.getLocalOrders(); } catch (Exception ignored) { }
    }

    public WorkshopNetService service() { return service; }

    public void onOrders(Runnable r) { orderListeners.add(r); }
    public void onStations(Runnable r) { stationListeners.add(r); }
    public void onResults(Runnable r) { resultListeners.add(r); }

    public List<Order> orders() { return orders; }
    public List<TestResult> results() { return results; }
    public Collection<StationInfo> stationInfos() { return stations.values(); }

    private Map<String, Order> byNo = new HashMap<>();

    public Optional<Order> order(String no) {
        if (no == null) return Optional.empty();
        Map<String, Order> m = byNo;
        if (m.size() != orders.size()) m = index();
        return Optional.ofNullable(m.get(no));
    }

    private Map<String, Order> index() {
        Map<String, Order> m = new HashMap<>();
        for (Order o : orders) m.put(o.getOrderNo(), o);
        byNo = m;
        return m;
    }

    /** Reloads one order after an event instead of the whole list. */
    public void refreshOrder(String no) {
        if (no == null || !service.isConnected()) { refreshOrders(); return; }
        track(service.fetchOrder(no)).thenAccept(o -> Platform.runLater(() -> {
            if (o == null) return;
            List<Order> list = new ArrayList<>(orders);
            boolean replaced = false;
            for (int i = 0; i < list.size(); i++) {
                if (no.equals(list.get(i).getOrderNo())) { list.set(i, o); replaced = true; break; }
            }
            if (!replaced) list.add(o);
            setOrders(list);
        })).exceptionally(ex -> null);
    }

    public void refreshAll() {
        refreshOrders();
        refreshStations();
        refreshResults();
    }

    public void refreshOrders() {
        if (!service.isConnected()) {
            try { setOrders(service.getLocalOrders()); } catch (Exception ignored) { }
            return;
        }
        track(service.fetchAllOrders())
                .thenAccept(list -> Platform.runLater(() -> setOrders(list)))
                .exceptionally(ex -> null);
    }

    private void setOrders(List<Order> list) {
        orders = new ArrayList<>(list);
        queues.clear();
        index();
        orderListeners.forEach(Runnable::run);
    }

    private volatile long stationsAt;

    /**
     * Station list for a page that is being opened: events keep it current while the stream is live,
     * so it is fetched again only when it is older than 10 seconds.
     */
    public void ensureStations() {
        if (!service.isLive() || !service.getFlag("event_stream", true) || System.currentTimeMillis() - stationsAt > 10_000) refreshStations();
    }

    public void refreshStations() {
        if (!service.isConnected()) return;
        track(service.fetchStations()).thenAccept(list -> Platform.runLater(() -> {
            stationsAt = System.currentTimeMillis();
            Map<String, StationInfo> m = new HashMap<>();
            for (StationInfo s : list) m.put(s.dLoc().toUpperCase(), s);
            stations = m;
            stationListeners.forEach(Runnable::run);
        })).exceptionally(ex -> null);
    }

    private volatile boolean resultsLoaded;

    /**
     * Loads results when the page opens, unless the NETMAN event stream already keeps them current
     * (every RESULT event reloads them), so opening Reports does not move the whole result list each time.
     */
    public void ensureResults() {
        if (!resultsLoaded || !service.isLive() || !service.getFlag("event_stream", true)) refreshResults();
    }

    public void refreshResults() {
        if (!service.isConnected()) return;
        track(service.fetchResults()).thenAccept(list -> Platform.runLater(() -> {
            resultsLoaded = true;
            results = new ArrayList<>(list);
            resultListeners.forEach(Runnable::run);
        })).exceptionally(ex -> null);
    }

    public StationInfo station(String dLoc) {
        return dLoc == null ? null : stations.get(dLoc.toUpperCase());
    }

    /** Free / Busy / Offline for a configured station. */
    public String stationStatus(String dLoc) {
        StationInfo s = station(dLoc);
        if (s == null || !s.online()) return "Offline";
        if (s.busy()) return "Busy";
        return "Free";
    }

    /** Configured equipment plus any station that logged in to NETMAN without being configured. */
    public List<EquipmentEntry> equipment() {
        List<EquipmentEntry> list = new ArrayList<>(service.getEquipment());
        Set<String> known = new HashSet<>();
        list.forEach(e -> known.add(e.dLoc().toUpperCase()));
        for (StationInfo s : stations.values()) {
            if (!known.contains(s.dLoc().toUpperCase())) {
                list.add(new EquipmentEntry(s.dLoc(), s.dLoc(), "-", s.dId() != null ? s.dId() : s.busyDId(),
                        s.info() == null || s.info().isBlank() ? "Unknown model" : s.info(), "", 81));
            }
        }
        return list;
    }

    public Optional<EquipmentEntry> equipment(String dLoc) {
        if (dLoc == null) return Optional.empty();
        return equipment().stream().filter(e -> e.dLoc().equalsIgnoreCase(dLoc)).findFirst();
    }

    /** Orders whose position of this DId family waits for this station (New, sent to all or to it). */
    public List<Order> queueFor(EquipmentEntry e) {
        return queues.computeIfAbsent(e.family() + "|" + e.dLoc().toUpperCase(), k -> scanQueue(e));
    }

    /** Waiting orders per station, computed once per order update (every equipment card asks for it). */
    private final Map<String, List<Order>> queues = new HashMap<>();

    private List<Order> scanQueue(EquipmentEntry e) {
        List<Order> out = new ArrayList<>();
        for (Order o : orders) {
            for (OrderPosition p : o.getPositions()) {
                if (p.getDId() == null || !p.getDId().startsWith(e.family())) continue;
                if (p.getStatus() != OrderStatus.NEW && p.getStatus() != OrderStatus.INTERRUPTED) continue;
                String a = p.getAssignedTo();
                if (a == null || a.isBlank() || a.equalsIgnoreCase(e.dLoc())) { out.add(o); break; }
            }
        }
        return List.copyOf(out);
    }
}
