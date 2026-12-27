package com.workshopnet.oil;

/**
 * One oil-service job of a work order, as a station sees it.
 *
 * @param state    NEW (free for this station), MINE (in work here), TAKEN (in work at another station), DONE
 * @param takenBy  DLoc of the station that works on it, or the DLoc it was sent to
 */
public record OilJob(String orderNo, int position, String dId, String description, String plate, String model,
                     String owner, String vin, String advisor, String date, State state, String takenBy) {

    public enum State { NEW, MINE, TAKEN, DONE }

    public String title() {
        return orderNo + " · " + (plate == null ? "" : plate);
    }
}
