package com.workshopnet.headlight;

import javafx.application.Application;
import javafx.geometry.Rectangle2D;
import javafx.scene.Scene;
import javafx.scene.input.KeyEvent;
import javafx.stage.Screen;
import javafx.stage.Stage;

import java.util.Map;

/**
 * Beissbarth MLD 815 headlight tester station (Workshop-Net DId AWNTXHL000).
 * Optional arguments: --dloc=HEAD02 --host=localhost --port=8181 --model="Beissbarth MLD 815"
 */
public class Mld815App extends Application {

    private HeadlightCore core;

    @Override
    public void start(Stage stage) {
        com.workshopnet.Demo.install();
        Map<String, String> a = getParameters().getNamed();
        String model = a.getOrDefault("model", "Beissbarth MLD 815");
        core = new HeadlightCore(model, a.getOrDefault("host", "localhost"), Integer.parseInt(a.getOrDefault("port", "8181")),
                a.getOrDefault("dloc", "HEAD02"), "com/workshopnet/headlight/beissbarth");
        Mld815View view = new Mld815View(core);
        Rectangle2D vb = Screen.getPrimary().getVisualBounds();
        Scene scene = new Scene(view.getRoot(), Math.min(1440, vb.getWidth()), Math.min(900, vb.getHeight()));
        scene.getStylesheets().add(getClass().getResource("/css/sa.css").toExternalForm());
        scene.addEventFilter(KeyEvent.KEY_PRESSED, e -> { if (view.handleKey(e)) e.consume(); });
        stage.setTitle(model + " — Digital headlight tester | " + core.sync.dLoc());
        stage.setScene(scene);
        stage.setMinWidth(1200);
        stage.setMinHeight(760);
        stage.setOnHidden(e -> core.shutdown());
        stage.show();
        core.start();
    }

    public static void main(String[] args) { launch(args); }
}
