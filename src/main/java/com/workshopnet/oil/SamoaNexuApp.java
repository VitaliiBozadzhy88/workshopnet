package com.workshopnet.oil;

import javafx.application.Application;
import javafx.geometry.Rectangle2D;
import javafx.scene.Scene;
import javafx.stage.Screen;
import javafx.stage.Stage;

import java.util.Map;

/**
 * SAMOA NEX·U· style oil-management station with U·track console (Workshop-Net DId AWNTXOM000).
 * Optional arguments: --dloc=OIL02 --host=localhost --port=8181 --model="Samoa NEX·U·"
 */
public class SamoaNexuApp extends Application {

    private OilCore core;

    @Override
    public void start(Stage stage) {
        com.workshopnet.Demo.install();
        Map<String, String> a = getParameters().getNamed();
        String model = a.getOrDefault("model", "Samoa NEX·U·");
        core = new OilCore(model, a.getOrDefault("host", "localhost"), Integer.parseInt(a.getOrDefault("port", "8181")),
                a.getOrDefault("dloc", "OIL02"), "com/workshopnet/oil/samoa");
        UTrackView view = new UTrackView(core);
        Rectangle2D vb = Screen.getPrimary().getVisualBounds();
        Scene scene = new Scene(view.getRoot(), Math.min(1440, vb.getWidth()), Math.min(900, vb.getHeight()));
        scene.getStylesheets().add(getClass().getResource("/css/utrack.css").toExternalForm());
        stage.setTitle(model + " U·track — Fluid Management | " + core.sync.dLoc());
        stage.setScene(scene);
        stage.setMinWidth(1200);
        stage.setMinHeight(760);
        stage.setOnHidden(e -> core.shutdown());
        stage.show();
        core.start();
    }

    public static void main(String[] args) { launch(args); }
}
