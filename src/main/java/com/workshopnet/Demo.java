package com.workshopnet;

import javafx.application.Platform;
import javafx.collections.ListChangeListener;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonType;
import javafx.stage.Stage;
import javafx.stage.Window;

/**
 * Online demo mode, switched on with {@code -Dworkshopnet.demo=true} or {@code WORKSHOPNET_DEMO=1}.
 * Every window title starts with [DEMO], and printing, saving and exporting are replaced by a notice
 * that points to the full version.
 */
public final class Demo {

    public static final String FULL_VERSION_URL = "bozadzhyengineering.com/contact/?product=AUTOMOTIVE";
    private static boolean installed;

    private Demo() {}

    public static boolean enabled() {
        return Boolean.getBoolean("workshopnet.demo") || "1".equals(System.getenv("WORKSHOPNET_DEMO"));
    }

    /** Puts [DEMO] in the title of every window shown from now on. Call once from Application.start; no-op outside demo mode. */
    public static void install() {
        if (!enabled() || installed) return;
        installed = true;
        Window.getWindows().addListener((ListChangeListener<Window>) c -> {
            while (c.next()) {
                for (Window w : c.getAddedSubList()) Platform.runLater(() -> decorate(w));
            }
        });
        for (Window w : Window.getWindows()) Platform.runLater(() -> decorate(w));
    }

    private static void decorate(Window w) {
        if (w instanceof Stage s && s.getTitle() != null && !s.getTitle().startsWith("[DEMO]")) {
            s.setTitle("[DEMO] " + s.getTitle());
            s.titleProperty().addListener((o, a, b) -> {
                if (b != null && !b.startsWith("[DEMO]")) s.setTitle("[DEMO] " + b);
            });
        }
    }

    /**
     * Returns true in demo mode after telling the user that {@code what} is part of the full version.
     * Use as {@code if (Demo.blocked("Printing")) return;}.
     */
    public static boolean blocked(String what) {
        if (!enabled()) return false;
        Alert a = new Alert(Alert.AlertType.INFORMATION, what + " is part of the full version.\n\n"
                + "Request it, set up for your workshop, at\n" + FULL_VERSION_URL, ButtonType.OK);
        a.setTitle("WorkshopNet demo");
        a.setHeaderText("Not available in the online demo");
        a.show();
        return true;
    }
}
