package com.workshopnet.ac;

import javafx.application.Application;
import javafx.geometry.Rectangle2D;
import javafx.scene.Scene;
import javafx.scene.input.KeyEvent;
import javafx.stage.Screen;
import javafx.stage.Stage;

import java.util.Map;

/**
 * Dometic WAECO ASC 5500 G RPA A/C service unit (R1234yf) (Workshop-Net DId AWNTXAC000).
 * Optional arguments: --dloc=AC03 --host=localhost --port=8181 --model="Waeco ASC 5500 G RPA"
 */
public class AscApp extends Application {

    private AcCore core;

    @Override
    public void start(Stage stage) {
        com.workshopnet.Demo.install();
        Map<String, String> a = getParameters().getNamed();
        String model = a.getOrDefault("model", "Waeco ASC 5500 G RPA");
        core = new AcCore(model, "waeco", "R1234yf", a.getOrDefault("host", "localhost"), Integer.parseInt(a.getOrDefault("port", "8181")),
                a.getOrDefault("dloc", "AC03"), "com/workshopnet/ac/waeco");
        AscView view = new AscView(core);
        Rectangle2D vb = Screen.getPrimary().getVisualBounds();
        Scene scene = new Scene(view.getRoot(), Math.min(1480, vb.getWidth()), Math.min(920, vb.getHeight()));
        scene.getStylesheets().add(getClass().getResource("/css/asc.css").toExternalForm());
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
