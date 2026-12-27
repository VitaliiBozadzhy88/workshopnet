package com.workshopnet.ac;

import javafx.application.Application;
import javafx.geometry.Rectangle2D;
import javafx.scene.Scene;
import javafx.scene.input.KeyEvent;
import javafx.stage.Screen;
import javafx.stage.Stage;

import java.util.Map;

/**
 * Bosch ACS 863 A/C service unit (R1234yf) (Workshop-Net DId AWNTXAC000).
 * Optional arguments: --dloc=AC01 --host=localhost --port=8181 --model="Bosch ACS 863"
 */
public class AcsApp extends Application {

    private AcCore core;

    @Override
    public void start(Stage stage) {
        com.workshopnet.Demo.install();
        Map<String, String> a = getParameters().getNamed();
        String model = a.getOrDefault("model", "Bosch ACS 863");
        core = new AcCore(model, "bosch", "R1234yf", a.getOrDefault("host", "localhost"), Integer.parseInt(a.getOrDefault("port", "8181")),
                a.getOrDefault("dloc", "AC01"), "com/workshopnet/ac/bosch");
        AcsView view = new AcsView(core);
        Rectangle2D vb = Screen.getPrimary().getVisualBounds();
        Scene scene = new Scene(view.getRoot(), Math.min(1480, vb.getWidth()), Math.min(920, vb.getHeight()));
        scene.getStylesheets().add(getClass().getResource("/css/acs.css").toExternalForm());
        scene.addEventFilter(KeyEvent.KEY_PRESSED, e -> { if (view.handleKey(e)) e.consume(); });
        stage.setTitle(model + " — A/C service | " + core.sync.dLoc());
        stage.setScene(scene);
        stage.setMinWidth(1240);
        stage.setMinHeight(780);
        stage.setOnHidden(e -> core.shutdown());
        stage.show();
        core.start();
    }

    public static void main(String[] args) { launch(args); }
}
