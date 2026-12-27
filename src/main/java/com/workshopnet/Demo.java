package com.workshopnet;

import javafx.application.Platform;
import javafx.collections.ListChangeListener;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Label;
import javafx.scene.layout.StackPane;
import javafx.stage.Stage;
import javafx.stage.Window;

/**
 * Online demo mode, switched on with {@code -Dworkshopnet.demo=true} or {@code WORKSHOPNET_DEMO=1}.
 * Every window carries a DEMO mark, and printing, saving and exporting are replaced by a notice
 * that points to the full version.
 */
public final class Demo {

    public static final String FULL_VERSION_URL = "bozadzhyengineering.com/contact/?product=AUTOMOTIVE";
    private static final String MARK = "demo-mark";
    private static boolean installed;

    private Demo() {}

    public static boolean enabled() {
        return Boolean.getBoolean("workshopnet.demo") || "1".equals(System.getenv("WORKSHOPNET_DEMO"));
    }

    /** Marks every window shown from now on. Call once from Application.start; no-op outside demo mode. */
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
        Scene scene = w.getScene();
        if (scene != null) mark(scene);
        w.sceneProperty().addListener((o, a, b) -> { if (b != null) mark(b); });
    }

    private static void mark(Scene scene) {
        Parent root = scene.getRoot();
        if (root == null || MARK.equals(root.getId())) return;
        if (root.getScene() != null && root.getScene().getWindow() instanceof Stage st && st.getOwner() != null) return;
        Label tag = new Label("DEMO · sample data · full version: " + FULL_VERSION_URL);
        tag.setMouseTransparent(true);
        tag.setStyle("-fx-background-color: rgba(245,158,11,0.88); -fx-text-fill: #111; -fx-font-weight: bold;"
                + "-fx-font-size: 11px; -fx-padding: 3 10 3 10; -fx-background-radius: 0 0 6 6;");
        StackPane wrap = new StackPane();
        wrap.setId(MARK);
        scene.setRoot(wrap);
        wrap.getChildren().addAll(root, tag);
        StackPane.setAlignment(tag, Pos.TOP_CENTER);
        StackPane.setMargin(tag, Insets.EMPTY);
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
