package com.workshopnet.server;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

/**
 * Manages Workshop-Net service registrations.
 *
 * Each device (DMS, testing instrument, etc.) registers its services with NETMAN.
 * Services are identified by DId (Data Identifier) + DLoc (Data Location).
 * Stations repeat ServiceLogin as a heartbeat; a DLoc is online while its last login
 * is younger than {@link #ONLINE_WINDOW_MS}.
 */
public class ServiceRegistry {

    private static final Logger LOG = Logger.getLogger(ServiceRegistry.class.getName());
    public static final long ONLINE_WINDOW_MS = 30_000;

    private final Map<String, List<RegisteredService>> services = new ConcurrentHashMap<>();
    private final Map<String, Set<String>> locationServices = new ConcurrentHashMap<>();
    private final Map<String, Long> lastSeen = new ConcurrentHashMap<>();

    public record RegisteredService(
            String dId,
            String dLoc,
            int priority,
            int diQual,
            int doQual,
            String info,
            long registeredAt
    ) {}

    /** Register a service (login). Returns true when the DLoc was offline before this call. */
    public boolean registerService(String dId, String dLoc, int priority, int diQual, int doQual, String info) {
        boolean wasOnline = isOnline(dLoc);
        RegisteredService svc = new RegisteredService(dId, dLoc, priority, diQual, doQual, info,
                System.currentTimeMillis());

        services.computeIfAbsent(dId, k -> Collections.synchronizedList(new ArrayList<>()));
        services.get(dId).removeIf(s -> s.dLoc().equals(dLoc));
        services.get(dId).add(svc);
        services.get(dId).sort(Comparator.comparingInt(RegisteredService::priority));

        locationServices.computeIfAbsent(dLoc, k -> ConcurrentHashMap.newKeySet());
        locationServices.get(dLoc).add(dId);
        lastSeen.put(dLoc, System.currentTimeMillis());

        if (!wasOnline) LOG.info("Service registered: " + dId + " @ " + dLoc + " (priority=" + priority + ")");
        return !wasOnline;
    }

    /** Unregister a service (logout). */
    public void unregisterService(String dId, String dLoc) {
        List<RegisteredService> list = services.get(dId);
        if (list != null) list.removeIf(s -> s.dLoc().equals(dLoc));
        Set<String> locSvcs = locationServices.get(dLoc);
        if (locSvcs != null) {
            locSvcs.remove(dId);
            if (locSvcs.isEmpty()) lastSeen.remove(dLoc);
        }
        LOG.info("Service unregistered: " + dId + " @ " + dLoc);
    }

    public RegisteredService findBestReceiver(String dId, String excludeDLoc) {
        List<RegisteredService> list = services.get(dId);
        if (list == null) return null;
        return list.stream().filter(s -> !s.dLoc().equals(excludeDLoc)).findFirst().orElse(null);
    }

    public List<RegisteredService> getServices(String dId) {
        return services.getOrDefault(dId, Collections.emptyList());
    }

    /** All registrations, one per DId + DLoc. */
    public List<RegisteredService> getAllServices() {
        List<RegisteredService> all = new ArrayList<>();
        services.values().forEach(l -> { synchronized (l) { all.addAll(l); } });
        return all;
    }

    public Set<String> getLocationServices(String dLoc) {
        return locationServices.getOrDefault(dLoc, Collections.emptySet());
    }

    public Set<String> getAllLocations() { return locationServices.keySet(); }

    public Set<String> getAllServiceIds() { return services.keySet(); }

    public int getServiceCount() {
        return services.values().stream().mapToInt(List::size).sum();
    }

    public boolean isLocationActive(String dLoc) {
        Set<String> svcs = locationServices.get(dLoc);
        return svcs != null && !svcs.isEmpty();
    }

    public long lastSeen(String dLoc) { return lastSeen.getOrDefault(dLoc, 0L); }

    public boolean isOnline(String dLoc) {
        return System.currentTimeMillis() - lastSeen(dLoc) < ONLINE_WINDOW_MS;
    }

    /** DLocs registered with a DId of the same family (first 7 characters, e.g. AWNTXWA). */
    public List<String> locationsForFamily(String dId) {
        if (dId == null || dId.length() < 7) return List.of();
        String fam = dId.substring(0, 7);
        List<String> out = new ArrayList<>();
        for (RegisteredService s : getAllServices()) {
            if (s.dId() != null && s.dId().startsWith(fam) && !out.contains(s.dLoc())) out.add(s.dLoc());
        }
        return out;
    }
}
