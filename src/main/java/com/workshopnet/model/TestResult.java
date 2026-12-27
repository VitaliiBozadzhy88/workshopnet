package com.workshopnet.model;

/**
 * A result stored by equipment through StoreResult. Lists carry the summary (technician, number of
 * values, values out of spec); {@code details} holds the measurement payload when it was loaded.
 */
public record TestResult(long id, String time, String orderNo, int position, String dId,
                         String dLoc, String result, String details, String technician, int values, int bad) {

    public TestResult(long id, String time, String orderNo, int position, String dId, String dLoc, String result, String details) {
        this(id, time, orderNo, position, dId, dLoc, result, details, null, 0, 0);
    }

    public boolean ok() { return result != null && result.equalsIgnoreCase("OK"); }

    public boolean hasDetails() { return details != null && details.contains("<MEASUREMENTS"); }

    public TestResult withDetails(String xml) {
        return new TestResult(id, time, orderNo, position, dId, dLoc, result, xml, technician, values, bad);
    }
}
