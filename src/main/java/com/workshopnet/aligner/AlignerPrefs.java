package com.workshopnet.aligner;

import java.util.prefs.Preferences;

/** ExpressAlign® preferences, persisted with java.util.prefs. */
public class AlignerPrefs {
    private final Preferences P;

    public double coarseStep;
    public double fineStep;
    public boolean autoAdvance;
    public boolean autoSwitchView;
    public String host;
    public int port;
    public String dLoc;
    public int pollSeconds;
    public String shopName;
    public String technician;
    /** Equipment model shown by brand stations (e.g. "Bosch FWA 4630"). */
    public String model;

    public AlignerPrefs(String host, int port, String dLoc) {
        this("com/workshopnet/aligner", host, port, dLoc, "WorkshopNet Aligner");
    }

    /** Preferences stored under their own node, so every station keeps its own settings. */
    public AlignerPrefs(String node, String host, int port, String dLoc, String model) {
        P = Preferences.userRoot().node(node);
        coarseStep = P.getDouble("coarseStep", 0.05);
        fineStep = P.getDouble("fineStep", 0.01);
        autoAdvance = P.getBoolean("autoAdvance", true);
        autoSwitchView = P.getBoolean("autoSwitchView", true);
        this.host = P.get("host", host);
        this.port = P.getInt("port", port);
        this.dLoc = P.get("dLoc", dLoc);
        pollSeconds = P.getInt("pollSeconds", 5);
        shopName = P.get("shopName", "WorkshopNet Service Center");
        technician = P.get("technician", "Technician");
        this.model = P.get("model", model);
    }

    public void save() {
        P.putDouble("coarseStep", coarseStep);
        P.putDouble("fineStep", fineStep);
        P.putBoolean("autoAdvance", autoAdvance);
        P.putBoolean("autoSwitchView", autoSwitchView);
        P.put("host", host);
        P.putInt("port", port);
        P.put("dLoc", dLoc);
        P.putInt("pollSeconds", pollSeconds);
        P.put("shopName", shopName);
        P.put("technician", technician);
        if (model != null) P.put("model", model);
    }
}
