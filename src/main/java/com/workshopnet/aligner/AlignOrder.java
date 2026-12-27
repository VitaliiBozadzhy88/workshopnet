package com.workshopnet.aligner;

import java.time.LocalDateTime;

/** A wheel-alignment job received from NETMAN (or created as a demo). */
public class AlignOrder {

    public enum Status { NEW, IN_PROGRESS, COMPLETE }

    private final String orderNo;
    private final String model;
    private final String plate;
    private final String owner;
    private final String vin;
    private final boolean fromNetman;
    private final LocalDateTime receivedAt = LocalDateTime.now();
    private Status status = Status.NEW;
    private LocalDateTime completedAt;
    private String result = "";

    public AlignOrder(String orderNo, String model, String plate, String owner, String vin, boolean fromNetman) {
        this.orderNo = orderNo;
        this.model = model != null && !model.isBlank() ? model : "Unknown vehicle";
        this.plate = plate != null ? plate : "";
        this.owner = owner != null ? owner : "";
        this.vin = vin != null ? vin : "";
        this.fromNetman = fromNetman;
    }

    public String orderNo() { return orderNo; }
    public String model() { return model; }
    public String plate() { return plate; }
    public String owner() { return owner; }
    public String vin() { return vin; }
    public boolean fromNetman() { return fromNetman; }
    public LocalDateTime receivedAt() { return receivedAt; }
    public Status status() { return status; }
    public LocalDateTime completedAt() { return completedAt; }
    public String result() { return result; }

    public void setStatus(Status s) {
        status = s;
        if (s == Status.COMPLETE) completedAt = LocalDateTime.now();
    }

    public void setResult(String r) { result = r; }

    public String statusLabel() {
        return switch (status) {
            case NEW -> "New";
            case IN_PROGRESS -> "In Progress";
            case COMPLETE -> "Complete";
        };
    }
}
