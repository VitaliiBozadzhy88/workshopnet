package com.workshopnet.equipment;

/**
 * Represents a connected Workshop-Net equipment device.
 */
public class EquipmentDevice {
    private String dLoc;            // Workshop-Net location ID
    private String name;            // User-given name
    private EquipmentType type;
    private String model;           // Manufacturer + model
    private String ipAddress;
    private int port = 81;
    private String serialNumber;
    private boolean online;
    private long lastSeen;

    public EquipmentDevice() {}

    public EquipmentDevice(String dLoc, String name, EquipmentType type, String model) {
        this.dLoc = dLoc;
        this.name = name;
        this.type = type;
        this.model = model;
    }

    public String getDLoc() { return dLoc; }
    public void setDLoc(String v) { dLoc = v; }
    public String getName() { return name; }
    public void setName(String v) { name = v; }
    public EquipmentType getType() { return type; }
    public void setType(EquipmentType v) { type = v; }
    public String getModel() { return model; }
    public void setModel(String v) { model = v; }
    public String getIpAddress() { return ipAddress; }
    public void setIpAddress(String v) { ipAddress = v; }
    public int getPort() { return port; }
    public void setPort(int v) { port = v; }
    public String getSerialNumber() { return serialNumber; }
    public void setSerialNumber(String v) { serialNumber = v; }
    public boolean isOnline() { return online; }
    public void setOnline(boolean v) { online = v; }
    public long getLastSeen() { return lastSeen; }
    public void setLastSeen(long v) { lastSeen = v; }

    @Override
    public String toString() {
        return name + " (" + model + ") @ " + dLoc;
    }
}
