package com.workshopnet.model;

/**
 * One entry of the NETMAN event stream (GetEvents).
 * Types: CREATED, CLAIMED, HIDDEN, REJECTED, ASSIGNED, RELEASED, STATUS, RESULT, ONLINE, OFFLINE.
 */
public record NetEvent(long seq, String time, String type, String orderNo, int position,
                       String dId, String dLoc, String details) {

    /** The event type in words, as shown in the UI. */
    public String label() {
        return switch (type == null ? "" : type) {
            case "CREATED" -> "Order created";
            case "CLAIMED" -> "Taken into work";
            case "HIDDEN" -> "Hidden on station";
            case "REJECTED" -> "Start rejected";
            case "ASSIGNED" -> "Sent to equipment";
            case "RELEASED" -> "Released by station";
            case "STATUS" -> "Status changed";
            case "RESULT" -> "Result stored";
            case "ONLINE" -> "Equipment online";
            case "OFFLINE" -> "Equipment offline";
            default -> type;
        };
    }

    /** True for events that change orders or positions. */
    public boolean touchesOrders() {
        return switch (type == null ? "" : type) {
            case "CREATED", "CLAIMED", "ASSIGNED", "RELEASED", "STATUS", "RESULT" -> true;
            default -> false;
        };
    }

    /** Clock time hh:mm:ss of the event. */
    public String clock() {
        if (time == null) return "";
        int t = time.indexOf('T') >= 0 ? time.indexOf('T') : time.indexOf(' ');
        String s = t >= 0 ? time.substring(t + 1) : time;
        return s.length() > 8 ? s.substring(0, 8) : s;
    }
}
