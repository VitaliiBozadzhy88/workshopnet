package com.workshopnet.aligner;

import atlantafx.base.theme.PrimerLight;
import javafx.application.Application;
import javafx.geometry.Rectangle2D;
import javafx.scene.Scene;
import javafx.scene.input.KeyEvent;
import javafx.stage.Screen;
import javafx.stage.Stage;

import java.util.Map;

/**
 * Bosch FWA 4430 / FWA 4630 wheel alignment station (Workshop-Net, polls NETMAN).
 * Optional arguments: --model="Bosch FWA 4430" --dloc=BOSCH01 --host=localhost --port=8181
 */
public class BoschAlignerApp extends Application {

    private BoschStation station;

    @Override
    public void start(Stage stage) {
        com.workshopnet.Demo.install();
        Application.setUserAgentStylesheet(new PrimerLight().getUserAgentStylesheet());
        Map<String, String> a = getParameters().getNamed();
        station = new BoschStation(a.getOrDefault("host", "localhost"), Integer.parseInt(a.getOrDefault("port", "8181")),
                a.getOrDefault("dloc", "BOSCH01"), a.get("model"));
        station.attach(stage, getHostServices());

        Rectangle2D vb = Screen.getPrimary().getVisualBounds();
        Scene scene = new Scene(station.getRoot(), Math.min(1440, vb.getWidth()), Math.min(900, vb.getHeight()));
        scene.getStylesheets().add(getClass().getResource("/css/bosch.css").toExternalForm());
        scene.addEventFilter(KeyEvent.KEY_PRESSED, e -> { if (station.handleKey(e)) e.consume(); });

        stage.setTitle(station.model() + " — Wheel alignment | " + station.core().prefs.dLoc);
        stage.setScene(scene);
        stage.setMinWidth(1150);
        stage.setMinHeight(720);
        stage.setOnHidden(e -> station.shutdown());
        stage.show();
        station.startPolling();
    }

    public static void main(String[] args) { launch(args); }
}
