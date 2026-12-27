package com.workshopnet.model;

public enum OrderType {
    NORMAL("N", "Normal", "Normal"),
    WARRANTY("G", "Warranty", "Warranty"),
    OFFER("Angebot", "Normal", "Normal"),
    NEW_EQUIPMENT("NE", "Normal", "Normal");

    private final String code;
    private final String action;
    private final String type;

    OrderType(String code, String action, String type) {
        this.code = code;
        this.action = action;
        this.type = type;
    }

    public String getCode() { return code; }
    public String getAction() { return action; }
    public String getType() { return type; }

    public static OrderType fromCode(String code) {
        if (code == null) return NORMAL;
        for (OrderType t : values()) {
            if (t.code.equalsIgnoreCase(code)) return t;
        }
        return NORMAL;
    }

    @Override
    public String toString() { return code + " (" + action + ")"; }
}
