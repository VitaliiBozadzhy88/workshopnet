package com.workshopnet.brake;

import javafx.application.Application;
import javafx.geometry.Rectangle2D;
import javafx.scene.Scene;
import javafx.scene.input.KeyEvent;
import javafx.stage.Screen;
import javafx.stage.Stage;

import java.util.Map;

/**
 * Beissbarth BD 4482 roller brake tester station (Workshop-Net DId AWNTXBR000).
 * Optional arguments: --dloc=BRAKE03 --host=localhost --port=8181 --model="Beissbarth BD 4482"
 */
public class BeissbarthBdApp extends Application {

    private BrakeCore core;

    @Override
    public void start(Stage stage) {
        com.workshopnet.Demo.install();
        Map<String, String> a = getParameters().getNamed();
        String model = a.getOrDefault("model", "Beissbarth BD 4482");
        core = new BrakeCore(model, a.getOrDefault("host", "localhost"), Integer.parseInt(a.getOrDefault("port", "8181")),
                a.getOrDefault("dloc", "BRAKE03"), "com/workshopnet/brake/beissbarth", 5.2, 6);
        IcPerformView view = new IcPerformView(core);
        Rectangle2D vb = Screen.getPrimary().getVisualBounds();
        Scene scene = new Scene(view.getRoot(), Math.min(1440, vb.getWidth()), Math.min(900, vb.getHeight()));
        scene.getStylesheets().add(getClass().getResource("/css/icperform.css").toExternalForm());
        scene.addEventFilter(KeyEvent.KEY_PRESSED, e -> { if (view.handleKey(e)) e.consume(); });
        scene.addEventFilter(KeyEvent.KEY_RELEASED, e -> { if (view.handleKey(e)) e.consume(); });
        stage.setTitle(model + " — ICperform brake tester | " + core.sync.dLoc());
        stage.setScene(scene);
        stage.setMinWidth(1200);
        stage.setMinHeight(760);
        stage.setOnHidden(e -> core.shutdown());
        stage.show();
        core.start();
    }

    public static void main(String[] args) { launch(args); }
}
