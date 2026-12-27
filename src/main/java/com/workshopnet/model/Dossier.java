package com.workshopnet.model;

import java.util.List;
import java.util.Map;

/**
 * Everything known about an order and its vehicle (GetDossier): the order, full vehicle data with
 * equipment, the customer with contacts and other vehicles, ownership history, comments, every order
 * of the vehicle with results and events.
 */
public record Dossier(Order order,
                      Map<String, String> vehicle,
                      List<String> equipment,
                      Map<String, String> customer,
                      List<Map<String, String>> customerVehicles,
                      List<Map<String, String>> owners,
                      List<Map<String, String>> comments,
                      List<Order> history,
                      List<TestResult> results,
                      List<NetEvent> events) {

    public String v(String key) {
        String s = vehicle == null ? null : vehicle.get(key.toUpperCase());
        return s == null || s.isBlank() ? null : s;
    }

    public String c(String key) {
        String s = customer == null ? null : customer.get(key.toUpperCase());
        return s == null || s.isBlank() ? null : s;
    }
}
