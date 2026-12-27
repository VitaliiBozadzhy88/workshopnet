package com.workshopnet.model;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

public class Order {
    private String orderNo;
    private String brandId;
    private String countryCode;
    private String dealer;
    private String region;
    private OrderType orderType;
    private OrderStatus status;
    private LocalDate date;
    private String serviceAdvisor;
    private String customerRef;
    private String vehicleRef; // VIN
    private String oid;
    private OrderValue orderValue;
    private List<OrderPosition> positions = new ArrayList<>();

    // Vehicle details (from extended vehicle data)
    private String licensePlate;
    private String ownerName;
    private String vehicleModel;
    private String typeKey;
    private String emissionCode;
    private String kbaCode;

    public Order() {}

    public Order(String orderNo, String brandId, String countryCode, String dealer) {
        this.orderNo = orderNo;
        this.brandId = brandId;
        this.countryCode = countryCode;
        this.dealer = dealer;
        this.date = LocalDate.now();
        this.status = OrderStatus.NEW;
    }

    // Getters and setters
    public String getOrderNo() { return orderNo; }
    public void setOrderNo(String orderNo) { this.orderNo = orderNo; }

    public String getBrandId() { return brandId; }
    public void setBrandId(String brandId) { this.brandId = brandId; }

    public String getCountryCode() { return countryCode; }
    public void setCountryCode(String countryCode) { this.countryCode = countryCode; }

    public String getDealer() { return dealer; }
    public void setDealer(String dealer) { this.dealer = dealer; }

    public String getRegion() { return region; }
    public void setRegion(String region) { this.region = region; }

    public OrderType getOrderType() { return orderType; }
    public void setOrderType(OrderType orderType) { this.orderType = orderType; }

    public OrderStatus getStatus() { return status; }
    public void setStatus(OrderStatus status) { this.status = status; }

    public LocalDate getDate() { return date; }
    public void setDate(LocalDate date) { this.date = date; }

    public String getServiceAdvisor() { return serviceAdvisor; }
    public void setServiceAdvisor(String serviceAdvisor) { this.serviceAdvisor = serviceAdvisor; }

    public String getCustomerRef() { return customerRef; }
    public void setCustomerRef(String customerRef) { this.customerRef = customerRef; }

    public String getVehicleRef() { return vehicleRef; }
    public void setVehicleRef(String vehicleRef) { this.vehicleRef = vehicleRef; }

    public String getOid() { return oid; }
    public void setOid(String oid) { this.oid = oid; }

    public OrderValue getOrderValue() { return orderValue; }
    public void setOrderValue(OrderValue orderValue) { this.orderValue = orderValue; }

    public List<OrderPosition> getPositions() { return positions; }
    public void setPositions(List<OrderPosition> positions) { this.positions = positions; }
    public void addPosition(OrderPosition position) { this.positions.add(position); }

    public String getLicensePlate() { return licensePlate; }
    public void setLicensePlate(String licensePlate) { this.licensePlate = licensePlate; }

    public String getOwnerName() { return ownerName; }
    public void setOwnerName(String ownerName) { this.ownerName = ownerName; }

    public String getVehicleModel() { return vehicleModel; }
    public void setVehicleModel(String vehicleModel) { this.vehicleModel = vehicleModel; }

    public String getTypeKey() { return typeKey; }
    public void setTypeKey(String typeKey) { this.typeKey = typeKey; }

    public String getEmissionCode() { return emissionCode; }
    public void setEmissionCode(String emissionCode) { this.emissionCode = emissionCode; }

    public String getKbaCode() { return kbaCode; }
    public void setKbaCode(String kbaCode) { this.kbaCode = kbaCode; }

    @Override
    public String toString() {
        return "Order{" + orderNo + " [" + status + "] " + vehicleRef + "}";
    }
}
