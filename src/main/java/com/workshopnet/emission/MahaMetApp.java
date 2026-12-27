package com.workshopnet.emission;

import javafx.application.Application;
import javafx.geometry.Rectangle2D;
import javafx.scene.Scene;
import javafx.scene.input.KeyEvent;
import javafx.stage.Screen;
import javafx.stage.Stage;

import java.util.Map;

/**
 * MAHA MET 6.3 exhaust emission tester station (Workshop-Net DId family AWNTXEM).
 * Optional arguments: --dloc=EMISS02 --host=localhost --port=8181 --model="MAHA MET 6.3"
 */
public class MahaMetApp extends Application {

    private EmissionCore core;

    @Override
    public void start(Stage stage) {
        com.workshopnet.Demo.install();
        Map<String, String> a = getParameters().getNamed();
        String model = a.getOrDefault("model", "MAHA MET 6.3");
        core = new EmissionCore(model, a.getOrDefault("host", "localhost"), Integer.parseInt(a.getOrDefault("port", "8181")),
                a.getOrDefault("dloc", "EMISS02"), "com/workshopnet/emission/maha");
        MahaView view = new MahaView(core);
        Rectangle2D vb = Screen.getPrimary().getVisualBounds();
        Scene scene = new Scene(view.getRoot(), Math.min(1440, vb.getWidth()), Math.min(900, vb.getHeight()));
        scene.getStylesheets().add(getClass().getResource("/css/maha.css").toExternalForm());
        scene.addEventFilter(KeyEvent.KEY_PRESSED, e -> { if (view.handleKey(e)) e.consume(); });
        scene.addEventFilter(KeyEvent.KEY_RELEASED, e -> { if (view.handleKey(e)) e.consume(); });
        stage.setTitle(model + " — Emission tester (EUROSYSTEM) | " + core.sync.dLoc());
        stage.setScene(scene);
        stage.setMinWidth(1200);
        stage.setMinHeight(760);
        stage.setOnHidden(e -> core.shutdown());
        stage.show();
        core.start();
    }

    public static void main(String[] args) { launch(args); }
}
