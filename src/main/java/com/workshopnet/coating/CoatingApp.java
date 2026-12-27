package com.workshopnet.coating;

import javafx.application.Application;
import javafx.geometry.Rectangle2D;
import javafx.scene.Scene;
import javafx.scene.input.KeyEvent;
import javafx.stage.Screen;
import javafx.stage.Stage;

import java.util.Map;

/**
 * Generic Workshop-Net Coating Gauge — paint / coating thickness survey (Workshop-Net DId AWNTXCT000).
 * Optional arguments: --dloc=COAT01 --host=localhost --port=8181 --model="Generic Workshop-Net Coating Gauge"
 */
public class CoatingApp extends Application {

    private CoatingCore core;

    @Override
    public void start(Stage stage) {
        com.workshopnet.Demo.install();
        Map<String, String> a = getParameters().getNamed();
        String model = a.getOrDefault("model", "Generic Workshop-Net Coating Gauge");
        core = new CoatingCore(model, a.getOrDefault("host", "localhost"), Integer.parseInt(a.getOrDefault("port", "8181")),
                a.getOrDefault("dloc", "COAT01"), "com/workshopnet/coating");
        CoatingView view = new CoatingView(core);
        Rectangle2D vb = Screen.getPrimary().getVisualBounds();
        Scene scene = new Scene(view.getRoot(), Math.min(1500, vb.getWidth()), Math.min(940, vb.getHeight()));
        scene.getStylesheets().add(getClass().getResource("/css/coating.css").toExternalForm());
        scene.addEventFilter(KeyEvent.KEY_PRESSED, e -> { if (view.handleKey(e)) e.consume(); });
        scene.addEventFilter(KeyEvent.KEY_RELEASED, e -> { if (view.handleKey(e)) e.consume(); });
        stage.setTitle(model + " — Paint survey | " + core.sync.dLoc());
        stage.setScene(scene);
        stage.setMinWidth(1280);
        stage.setMinHeight(800);
        stage.setOnHidden(e -> core.shutdown());
        stage.show();
        core.start();
    }

    public static void main(String[] args) { launch(args); }
}
