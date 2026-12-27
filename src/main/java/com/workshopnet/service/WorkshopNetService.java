package com.workshopnet.service;

import com.workshopnet.db.DatabaseManager;
import com.workshopnet.model.*;
import com.workshopnet.protocol.*;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * Main service layer — coordinates protocol, database, and UI operations.
 *
 * Live updates: {@link #startLiveEvents()} keeps one long-polling GetEvents request open to NETMAN.
 * Every event (order taken into work, result stored, station online/offline, …) reaches the
 * listeners within a few milliseconds of the change.
 */
public class WorkshopNetService {

    private final ConnectionConfig config;
    private final WorkshopNetClient client;
    private final WorkshopNetXmlBuilder xmlBuilder;
    private final WorkshopNetXmlParser xmlParser;
    private final DatabaseManager db;

    private final List<Consumer<NetEvent>> eventListeners = new CopyOnWriteArrayList<>();
    private final List<Consumer<Boolean>> liveListeners = new CopyOnWriteArrayList<>();
    private final List<NetEvent> eventHistory = Collections.synchronizedList(new ArrayList<>());
    private volatile Thread liveThread;
    private volatile boolean liveRunning;
    private volatile boolean liveConnected;
    private volatile long lastEventSeq = -1;

    public WorkshopNetService(ConnectionConfig config, DatabaseManager db) {
        this.config = config;
        this.client = new WorkshopNetClient(config);
        this.xmlBuilder = new WorkshopNetXmlBuilder(config);
        this.xmlParser = new WorkshopNetXmlParser();
        this.db = db;
    }

    // --- Connection ---

    public boolean testConnection() { return client.testConnection(); }

    public boolean isConnected() { return client.isConnected(); }

    // --- Orders: Fetch from Network Manager ---

    public CompletableFuture<List<Order>> fetchAllOrders() {
        String xml = xmlBuilder.buildListOrderRequest();
        return client.sendRequestAsync(xml).thenApply(response -> {
            String error = xmlParser.parseError(response);
            if (error != null) throw new RuntimeException(error);
            List<Order> orders = xmlParser.parseOrderList(response);
            CompletableFuture.runAsync(() -> {
                try { db.saveOrders(orders); } catch (Exception ignored) { }
            });
            return orders;
        });
    }

    public CompletableFuture<Order> fetchOrder(String orderNo) {
        String xml = xmlBuilder.buildGetOrderRequest(orderNo);
        return client.sendRequestAsync(xml).thenApply(response -> {
            String error = xmlParser.parseError(response);
            if (error != null) throw new RuntimeException(error);
            Order order = xmlParser.parseSingleOrder(response);
            if (order != null) {
                try { db.saveOrder(order); } catch (Exception ignored) {}
            }
            return order;
        });
    }

    // --- Orders: Local DB ---

    public List<Order> getLocalOrders() throws Exception { return db.getAllOrders(); }

    public List<Order> getActiveOrders() throws Exception { return db.getActiveOrders(); }

    public List<Order> searchOrders(String query) throws Exception { return db.searchOrders(query); }

    public void saveLocal(Order order) throws Exception {
        db.saveOrder(order);
        db.logActivity("SAVE_LOCAL", order.getOrderNo(), "Saved with " + order.getPositions().size() + " positions");
    }

    // --- Vehicle Lookup ---

    public CompletableFuture<Order> lookupByVin(String vin) {
        String xml = xmlBuilder.buildGetVehicleRequest(vin);
        return client.sendRequestAsync(xml).thenApply(response -> {
            String error = xmlParser.parseError(response);
            if (error != null) throw new RuntimeException(error);
            return xmlParser.parseSingleOrder(response);
        });
    }

    /** All orders of a vehicle (GetVehicle returns every order with that VIN). */
    public CompletableFuture<List<Order>> ordersForVin(String vin) {
        return client.sendRequestAsync(xmlBuilder.buildGetVehicleRequest(vin)).thenApply(response -> {
            String error = xmlParser.parseError(response);
            if (error != null) throw new RuntimeException(error);
            return xmlParser.parseOrderList(response);
        });
    }

    public CompletableFuture<List<Order>> searchByPlate(String plate) {
        String xml = xmlBuilder.buildSearchByPlateRequest(plate);
        return client.sendRequestAsync(xml).thenApply(response -> {
            String error = xmlParser.parseError(response);
            if (error != null) throw new RuntimeException(error);
            return xmlParser.parseOrderList(response);
        });
    }

    public CompletableFuture<List<Order>> searchRemote(String query) {
        return client.sendRequestAsync(xmlBuilder.buildSearchRequest(query)).thenApply(response -> {
            String error = xmlParser.parseError(response);
            if (error != null) throw new RuntimeException(error);
            return xmlParser.parseOrderList(response);
        });
    }

    // --- Create & Send Orders ---

    public CompletableFuture<String> createAndSendOrder(Order order) {
        return createAndSendOrder(order, null);
    }

    public CompletableFuture<String> createAndSendOrder(Order order, String targetDLoc) {
        String xml = xmlBuilder.buildCreateOrderRequest(order, targetDLoc);
        return client.sendRequestAsync(xml).thenApply(response -> {
            String error = xmlParser.parseError(response);
            if (error != null) throw new RuntimeException(error);
            try {
                db.saveOrder(order);
                db.logActivity("CREATE_ORDER", order.getOrderNo(), "Created with " + order.getPositions().size() + " positions");
            } catch (Exception ignored) {}
            return response;
        });
    }

    /** Sends a position to one station, or to every matching station with "ALL". */
    public CompletableFuture<String> startOrderOnEquipment(String orderNo, int position, String targetDLoc) {
        String xml = xmlBuilder.buildStartOrderRequest(orderNo, position, targetDLoc);
        return client.sendRequestAsync(xml).thenApply(response -> {
            String error = xmlParser.parseError(response);
            if (error != null) throw new RuntimeException(error);
            try { db.logActivity("START_ORDER", orderNo, "Position " + position + " sent to " + targetDLoc); } catch (Exception ignored) {}
            return response;
        });
    }

    public CompletableFuture<String> updateOrderStatus(String orderNo, int position, OrderStatus newStatus) {
        String xml = xmlBuilder.buildUpdateOrderStatusRequest(orderNo, position, newStatus);
        return client.sendRequestAsync(xml).thenApply(response -> {
            String error = xmlParser.parseError(response);
            if (error != null) throw new RuntimeException(error);
            try { db.logActivity("UPDATE_STATUS", orderNo, "Position " + position + " -> " + newStatus); } catch (Exception ignored) {}
            return response;
        });
    }

    /** Releases a position held by a station (for example one that went offline) back to the queue. */
    public CompletableFuture<String> releasePosition(String orderNo, int position, String ownerDLoc) {
        String xml = xmlBuilder.buildReleaseRequest(orderNo, position, ownerDLoc);
        return client.sendRequestAsync(xml).thenApply(response -> {
            String error = xmlParser.parseError(response);
            if (error != null) throw new RuntimeException(error);
            try { db.logActivity("RELEASE", orderNo, "Position " + position + " released from " + ownerDLoc); } catch (Exception ignored) {}
            return response;
        });
    }

    // --- Dossier, history, comments ---

    public CompletableFuture<Dossier> fetchDossier(String orderNo, String vin) {
        return client.sendRequestAsync(xmlBuilder.buildGetDossierRequest(orderNo, vin)).thenApply(response -> {
            String error = xmlParser.parseError(response);
            if (error != null) throw new RuntimeException(error);
            return xmlParser.parseDossier(response);
        });
    }

    public CompletableFuture<List<NetEvent>> fetchOrderEvents(String orderNo) {
        return client.sendRequestAsync(xmlBuilder.buildOrderEventsRequest(orderNo)).thenApply(response -> {
            String error = xmlParser.parseError(response);
            if (error != null) throw new RuntimeException(error);
            return xmlParser.parseEvents(response);
        });
    }

    public CompletableFuture<String> addComment(String customerRef, String vin, String orderNo, String text) {
        String author = getSetting("advisor_name", config.getDLoc());
        return client.sendRequestAsync(xmlBuilder.buildAddCommentRequest(customerRef, vin, orderNo, author, text)).thenApply(response -> {
            String error = xmlParser.parseError(response);
            if (error != null) throw new RuntimeException(error);
            return response;
        });
    }

    // --- Reports & equipment ---

    public CompletableFuture<List<TestResult>> fetchResults() {
        return client.sendRequestAsync(xmlBuilder.buildListResultsRequest(100000)).thenApply(response -> {
            String error = xmlParser.parseError(response);
            if (error != null) throw new RuntimeException(error);
            return xmlParser.parseResults(response);
        });
    }

    /** One result with its measurement payload (for the report). */
    public CompletableFuture<TestResult> fetchResult(TestResult r) {
        if (r.hasDetails()) return CompletableFuture.completedFuture(r);
        return client.sendRequestAsync(xmlBuilder.buildGetResultRequest(r.id())).thenApply(response -> {
            String error = xmlParser.parseError(response);
            if (error != null) throw new RuntimeException(error);
            List<TestResult> l = xmlParser.parseResults(response);
            return l.isEmpty() ? r : r.withDetails(l.getFirst().details());
        });
    }

    public CompletableFuture<List<StationInfo>> fetchStations() {
        return client.sendRequestAsync(xmlBuilder.buildListEquipmentRequest()).thenApply(response -> {
            String error = xmlParser.parseError(response);
            if (error != null) throw new RuntimeException(error);
            return xmlParser.parseStations(response);
        });
    }

    public List<EquipmentEntry> getEquipment() {
        try { return db.listEquipment(); } catch (Exception e) { return List.of(); }
    }

    public void saveEquipment(EquipmentEntry e) throws Exception { db.saveEquipment(e); }

    public void deleteEquipment(String dLoc) throws Exception { db.deleteEquipment(dLoc); }

    // --- Live events (long polling) ---

    public void addEventListener(Consumer<NetEvent> l) { eventListeners.add(l); }

    /** Called with true/false whenever the event stream connects or drops. */
    public void addLiveListener(Consumer<Boolean> l) { liveListeners.add(l); }

    public boolean isLive() { return liveConnected; }

    public long getLastEventSeq() { return lastEventSeq; }

    /** Newest-last copy of the events received in this session (plus the history loaded at start). */
    public List<NetEvent> getEventHistory() {
        synchronized (eventHistory) { return new ArrayList<>(eventHistory); }
    }

    public synchronized void startLiveEvents() {
        if (liveRunning) return;
        liveRunning = true;
        liveThread = new Thread(this::liveLoop, "netman-events");
        liveThread.setDaemon(true);
        liveThread.start();
    }

    public synchronized void stopLiveEvents() {
        liveRunning = false;
        if (liveThread != null) liveThread.interrupt();
    }

    private void liveLoop() {
        while (liveRunning) {
            try {
                String xml;
                if (lastEventSeq < 0) {
                    xml = client.sendRequest(xmlBuilder.buildGetEventsRequest(-1, 0, 300));
                } else {
                    xml = client.sendRequest(xmlBuilder.buildGetEventsRequest(lastEventSeq, 20_000, 500));
                }
                String error = xmlParser.parseError(xml);
                if (error != null) throw new RuntimeException(error);
                boolean initial = lastEventSeq < 0;
                List<NetEvent> events = xmlParser.parseEvents(xml);
                long last = xmlParser.parseLastEvent(xml);
                setLive(true);
                for (NetEvent e : events) {
                    if (e.seq() <= lastEventSeq) continue;
                    eventHistory.add(e);
                    lastEventSeq = e.seq();
                    if (!initial) for (Consumer<NetEvent> l : eventListeners) l.accept(e);
                }
                if (initial) lastEventSeq = Math.max(last, lastEventSeq);
                while (eventHistory.size() > 2000) eventHistory.removeFirst();
            } catch (Exception e) {
                setLive(false);
                try { Thread.sleep(3000); } catch (InterruptedException ie) { return; }
            }
        }
    }

    private void setLive(boolean v) {
        if (liveConnected != v) {
            liveConnected = v;
            for (Consumer<Boolean> l : liveListeners) l.accept(v);
        }
    }

    // --- Settings ---

    public String getSetting(String key, String def) {
        try { return db.getSetting(key, def); } catch (Exception e) { return def; }
    }

    public boolean getFlag(String key, boolean def) {
        return Boolean.parseBoolean(getSetting(key, String.valueOf(def)));
    }

    public void putSetting(String key, String value) {
        try { db.saveSetting(key, value); } catch (Exception ignored) {}
    }

    public void saveConnectionConfig() throws Exception {
        db.saveSetting("netman_host", config.getNetmanHost());
        db.saveSetting("netman_port", String.valueOf(config.getNetmanPort()));
        db.saveSetting("endpoint_path", config.getEndpointPath());
        db.saveSetting("dloc", config.getDLoc());
        db.saveSetting("country_code", config.getCountryCode());
        db.saveSetting("brand_id", config.getBrandId());
        db.saveSetting("dealer", config.getDealer());
        db.saveSetting("service_name", config.getServiceName());
    }

    public void loadConnectionConfig() throws Exception {
        config.setNetmanHost(db.getSetting("netman_host", config.getNetmanHost()));
        config.setNetmanPort(Integer.parseInt(db.getSetting("netman_port", String.valueOf(config.getNetmanPort()))));
        config.setEndpointPath(db.getSetting("endpoint_path", config.getEndpointPath()));
        config.setDLoc(db.getSetting("dloc", config.getDLoc()));
        config.setCountryCode(db.getSetting("country_code", config.getCountryCode()));
        config.setBrandId(db.getSetting("brand_id", config.getBrandId()));
        config.setDealer(db.getSetting("dealer", config.getDealer()));
        config.setServiceName(db.getSetting("service_name", config.getServiceName()));
    }

    public ConnectionConfig getConfig() { return config; }
}
