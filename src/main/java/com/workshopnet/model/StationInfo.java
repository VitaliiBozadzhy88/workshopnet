package com.workshopnet.model;

/**
 * Live state of one station known to NETMAN (ListEquipment): registration, heartbeat and the
 * position it is working on (if any).
 */
public record StationInfo(String dLoc, String dId, String info, long lastSeenMs, boolean online,
                          String busyOrderNo, int busyPosition, String busyDId, String busySince) {
    public boolean busy() { return busyOrderNo != null && !busyOrderNo.isBlank(); }
}
