package com.workshopnet.model;

/** A station configured in the DMS (Equipment page, device map). */
public record EquipmentEntry(String dLoc, String name, String bay, String dId, String model, String ip, int port,
                             String serial, String firmware, String calibrationDue, String installed) {

    public EquipmentEntry(String dLoc, String name, String bay, String dId, String model, String ip, int port) {
        this(dLoc, name, bay, dId, model, ip, port, null, null, null, null);
    }

    /** DId family, e.g. AWNTXWA for every wheel aligner. */
    public String family() { return dId != null && dId.length() >= 7 ? dId.substring(0, 7) : String.valueOf(dId); }

    /** Manufacturer = first word of the model. */
    public String manufacturer() { return model == null || model.isBlank() ? "-" : model.split(" ")[0]; }
}
