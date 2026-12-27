package com.workshopnet.diag;

import javafx.application.Application;
import javafx.geometry.Rectangle2D;
import javafx.scene.Scene;
import javafx.scene.input.KeyEvent;
import javafx.stage.Screen;
import javafx.stage.Stage;

import java.util.Map;

/**
 * Beissbarth diagnosis station (ICperform style) (Workshop-Net DId AWNTXDG000).
 * Optional arguments: --dloc=DIAG03 --host=localhost --port=8181 --model="Beissbarth ICperform Diagnosis"
 */
public class BeissbarthDiagApp extends Application {

    private DiagCore core;

    @Override
    public void start(Stage stage) {
        com.workshopnet.Demo.install();
        Map<String, String> a = getParameters().getNamed();
        String model = a.getOrDefault("model", "Beissbarth ICperform Diagnosis");
        core = new DiagCore(model, "beissbarth", a.getOrDefault("host", "localhost"), Integer.parseInt(a.getOrDefault("port", "8181")),
                a.getOrDefault("dloc", "DIAG03"), "com/workshopnet/diag/beissbarth");
        BeissbarthDiagView view = new BeissbarthDiagView(core);
        Rectangle2D vb = Screen.getPrimary().getVisualBounds();
        Scene scene = new Scene(view.getRoot(), Math.min(1480, vb.getWidth()), Math.min(920, vb.getHeight()));
        scene.getStylesheets().add(getClass().getResource("/css/bdiag.css").toExternalForm());
        scene.addEventFilter(KeyEvent.KEY_PRESSED, e -> { if (view.handleKey(e)) e.consume(); });
        stage.setTitle(model + " — Vehicle diagnosis | " + core.sync.dLoc());
        stage.setScene(scene);
        stage.setMinWidth(1240);
        stage.setMinHeight(780);
        stage.setOnHidden(e -> core.shutdown());
        stage.show();
        core.start();
    }

    public static void main(String[] args) { launch(args); }
}
