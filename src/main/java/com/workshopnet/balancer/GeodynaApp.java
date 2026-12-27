package com.workshopnet.balancer;

import javafx.application.Application;
import javafx.geometry.Rectangle2D;
import javafx.scene.Scene;
import javafx.scene.input.KeyEvent;
import javafx.stage.Screen;
import javafx.stage.Stage;

import java.util.Map;

/**
 * Hofmann geodyna 7600 wheel balancer station (Workshop-Net DId AWNTXWB000, mode DYNAMIC).
 * Optional arguments: --dloc=BALANC01 --host=localhost --port=8181 --model="Hofmann geodyna 7600"
 */
public class GeodynaApp extends Application {

    private BalancerCore core;

    @Override
    public void start(Stage stage) {
        com.workshopnet.Demo.install();
        Map<String, String> a = getParameters().getNamed();
        String model = a.getOrDefault("model", "Hofmann geodyna 7600");
        core = new BalancerCore(model, BalancerCore.Mode.DYNAMIC, false, a.getOrDefault("host", "localhost"), Integer.parseInt(a.getOrDefault("port", "8181")),
                a.getOrDefault("dloc", "BALANC01"), "com/workshopnet/balancer/hofmann");
        GeodynaView view = new GeodynaView(core);
        Rectangle2D vb = Screen.getPrimary().getVisualBounds();
        Scene scene = new Scene(view.getRoot(), Math.min(1440, vb.getWidth()), Math.min(900, vb.getHeight()));
        scene.getStylesheets().add(getClass().getResource("/css/geo.css").toExternalForm());
        scene.addEventFilter(KeyEvent.KEY_PRESSED, e -> { if (view.handleKey(e)) e.consume(); });
        stage.setTitle(model + " — Wheel balancer | " + core.sync.dLoc());
        stage.setScene(scene);
        stage.setMinWidth(1200);
        stage.setMinHeight(760);
        stage.setOnHidden(e -> core.shutdown());
        stage.show();
        core.start();
    }

    public static void main(String[] args) { launch(args); }
}
