package com.workshopnet.model;

public class ConnectionConfig {
    private String netmanHost = "192.168.1.1";
    private int netmanPort = 81;
    private String dLoc = "OFFICE1";
    private String countryCode = "DEU";
    private String brandId = "V";
    private String dealer = "47111";
    private String serviceName = "ORDER00000";
    private String endpointPath = "/WorkshopOrder.bb";

    public ConnectionConfig() {}

    public String getBaseUrl() {
        return "http://" + netmanHost + ":" + netmanPort;
    }

    public String getEndpointUrl() {
        return getBaseUrl() + endpointPath;
    }

    // Getters and setters
    public String getNetmanHost() { return netmanHost; }
    public void setNetmanHost(String netmanHost) { this.netmanHost = netmanHost; }

    public int getNetmanPort() { return netmanPort; }
    public void setNetmanPort(int netmanPort) { this.netmanPort = netmanPort; }

    public String getDLoc() { return dLoc; }
    public void setDLoc(String dLoc) { this.dLoc = dLoc; }

    public String getCountryCode() { return countryCode; }
    public void setCountryCode(String countryCode) { this.countryCode = countryCode; }

    public String getBrandId() { return brandId; }
    public void setBrandId(String brandId) { this.brandId = brandId; }

    public String getDealer() { return dealer; }
    public void setDealer(String dealer) { this.dealer = dealer; }

    public String getServiceName() { return serviceName; }
    public void setServiceName(String serviceName) { this.serviceName = serviceName; }

    public String getEndpointPath() { return endpointPath; }
    public void setEndpointPath(String endpointPath) { this.endpointPath = endpointPath; }
}
