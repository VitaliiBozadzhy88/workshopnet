package com.workshopnet.model;

public enum OrderStatus {
    NEW("New"),
    ACTIVE("Active"),
    INTERRUPTED("Interrupted"),
    CANCELLED("Cancelled"),
    CLOSED("Closed"),
    FINISHED("Finished");

    private final String label;

    OrderStatus(String label) {
        this.label = label;
    }

    public String getLabel() { return label; }

    public static OrderStatus fromString(String s) {
        if (s == null) return NEW;
        for (OrderStatus status : values()) {
            if (status.label.equalsIgnoreCase(s) || status.name().equalsIgnoreCase(s)) {
                return status;
            }
        }
        return NEW;
    }

    @Override
    public String toString() { return label; }
}
