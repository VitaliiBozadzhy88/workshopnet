package com.workshopnet.model;

public class OrderPosition {
    private int positionNumber;
    private ServiceType serviceType;
    private String dId;
    private OrderStatus status;
    private String result;
    private String description;
    /** DLoc of the station that took this position into work (NETMAN claim). */
    private String startedBy;
    private String startedAt;
    private String finishedAt;
    /** DLoc the DMS sent this position to; empty = every matching station. */
    private String assignedTo;

    public OrderPosition() {}

    public OrderPosition(int positionNumber, ServiceType serviceType) {
        this.positionNumber = positionNumber;
        this.serviceType = serviceType;
        this.dId = serviceType.getDId();
        this.description = serviceType.getLabel();
        this.status = OrderStatus.NEW;
    }

    public int getPositionNumber() { return positionNumber; }
    public void setPositionNumber(int positionNumber) { this.positionNumber = positionNumber; }

    public ServiceType getServiceType() { return serviceType; }
    public void setServiceType(ServiceType serviceType) { this.serviceType = serviceType; }

    public String getDId() { return dId; }
    public void setDId(String dId) { this.dId = dId; }

    public OrderStatus getStatus() { return status; }
    public void setStatus(OrderStatus status) { this.status = status; }

    public String getResult() { return result; }
    public void setResult(String result) { this.result = result; }

    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    public String getStartedBy() { return startedBy; }
    public void setStartedBy(String startedBy) { this.startedBy = startedBy; }

    public String getStartedAt() { return startedAt; }
    public void setStartedAt(String startedAt) { this.startedAt = startedAt; }

    public String getFinishedAt() { return finishedAt; }
    public void setFinishedAt(String finishedAt) { this.finishedAt = finishedAt; }

    public String getAssignedTo() { return assignedTo; }
    public void setAssignedTo(String assignedTo) { this.assignedTo = assignedTo; }
}
