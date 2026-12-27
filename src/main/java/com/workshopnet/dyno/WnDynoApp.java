package com.workshopnet.dyno;

import javafx.application.Application;
import javafx.geometry.Rectangle2D;
import javafx.scene.Scene;
import javafx.scene.input.KeyEvent;
import javafx.stage.Screen;
import javafx.stage.Stage;

import java.util.Map;

/**
 * Generic Workshop-Net Dyno (4WD roller dynamometer) (Workshop-Net DId AWNTXPT000).
 * Optional arguments: --dloc=DYNO02 --host=localhost --port=8181 --model="Generic Workshop-Net Dyno"
 */
public class WnDynoApp extends Application {

    private DynoCore core;

    @Override
    public void start(Stage stage) {
        com.workshopnet.Demo.install();
        Map<String, String> a = getParameters().getNamed();
        String model = a.getOrDefault("model", "Generic Workshop-Net Dyno");
        core = new DynoCore(model, true, a.getOrDefault("host", "localhost"), Integer.parseInt(a.getOrDefault("port", "8181")),
                a.getOrDefault("dloc", "DYNO02"), "com/workshopnet/dyno");
        GenericDynoView view = new GenericDynoView(core);
        Rectangle2D vb = Screen.getPrimary().getVisualBounds();
        Scene scene = new Scene(view.getRoot(), Math.min(1480, vb.getWidth()), Math.min(920, vb.getHeight()));
        scene.getStylesheets().add(getClass().getResource("/css/gdy.css").toExternalForm());
        scene.addEventFilter(KeyEvent.KEY_PRESSED, e -> { if (view.handleKey(e)) e.consume(); });
        stage.setTitle(model + " — Power test | " + core.sync.dLoc());
        stage.setScene(scene);
        stage.setMinWidth(1240);
        stage.setMinHeight(780);
        stage.setOnHidden(e -> core.shutdown());
        stage.show();
        core.start();
    }

    public static void main(String[] args) { launch(args); }
}
