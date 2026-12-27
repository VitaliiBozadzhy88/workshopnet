package com.workshopnet.model;

public class OrderValue {
    private String currency = "EUR";
    private double grossAmount;
    private double taxAmount;
    private String taxCode;
    private double wagesAmount;
    private double materialAmount;
    private double agencyGoodsAmount;

    public OrderValue() {}

    public double getNetTotal() {
        return wagesAmount + materialAmount + agencyGoodsAmount;
    }

    public String getCurrency() { return currency; }
    public void setCurrency(String currency) { this.currency = currency; }

    public double getGrossAmount() { return grossAmount; }
    public void setGrossAmount(double grossAmount) { this.grossAmount = grossAmount; }

    public double getTaxAmount() { return taxAmount; }
    public void setTaxAmount(double taxAmount) { this.taxAmount = taxAmount; }

    public String getTaxCode() { return taxCode; }
    public void setTaxCode(String taxCode) { this.taxCode = taxCode; }

    public double getWagesAmount() { return wagesAmount; }
    public void setWagesAmount(double wagesAmount) { this.wagesAmount = wagesAmount; }

    public double getMaterialAmount() { return materialAmount; }
    public void setMaterialAmount(double materialAmount) { this.materialAmount = materialAmount; }

    public double getAgencyGoodsAmount() { return agencyGoodsAmount; }
    public void setAgencyGoodsAmount(double agencyGoodsAmount) { this.agencyGoodsAmount = agencyGoodsAmount; }
}
