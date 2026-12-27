package com.workshopnet.balancer;

import javafx.application.Application;
import javafx.geometry.Rectangle2D;
import javafx.scene.Scene;
import javafx.scene.input.KeyEvent;
import javafx.stage.Screen;
import javafx.stage.Stage;

import java.util.Map;

/**
 * Hunter SmartWeight Elite wheel balancer station (Workshop-Net DId AWNTXWB000, mode SMART).
 * Optional arguments: --dloc=BALANC03 --host=localhost --port=8181 --model="Hunter SmartWeight Elite"
 */
public class SmartWeightApp extends Application {

    private BalancerCore core;

    @Override
    public void start(Stage stage) {
        com.workshopnet.Demo.install();
        Map<String, String> a = getParameters().getNamed();
        String model = a.getOrDefault("model", "Hunter SmartWeight Elite");
        core = new BalancerCore(model, BalancerCore.Mode.SMART, true, a.getOrDefault("host", "localhost"), Integer.parseInt(a.getOrDefault("port", "8181")),
                a.getOrDefault("dloc", "BALANC03"), "com/workshopnet/balancer/hunter");
        SmartWeightView view = new SmartWeightView(core);
        Rectangle2D vb = Screen.getPrimary().getVisualBounds();
        Scene scene = new Scene(view.getRoot(), Math.min(1440, vb.getWidth()), Math.min(900, vb.getHeight()));
        scene.getStylesheets().add(getClass().getResource("/css/hun.css").toExternalForm());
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
