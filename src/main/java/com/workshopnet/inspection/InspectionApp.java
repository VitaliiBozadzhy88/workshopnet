package com.workshopnet.inspection;

import javafx.application.Application;
import javafx.geometry.Rectangle2D;
import javafx.scene.Scene;
import javafx.scene.input.KeyEvent;
import javafx.stage.Screen;
import javafx.stage.Stage;

import java.util.Map;

/**
 * Generic Workshop-Net Visual Inspection — digital vehicle inspection (Workshop-Net DId AWNTXVI000).
 * Optional arguments: --dloc=VIS01 --host=localhost --port=8181 --model="Generic Workshop-Net Visual Inspection"
 */
public class InspectionApp extends Application {

    private InspectionCore core;

    @Override
    public void start(Stage stage) {
        com.workshopnet.Demo.install();
        Map<String, String> a = getParameters().getNamed();
        String model = a.getOrDefault("model", "Generic Workshop-Net Visual Inspection");
        core = new InspectionCore(model, a.getOrDefault("host", "localhost"), Integer.parseInt(a.getOrDefault("port", "8181")),
                a.getOrDefault("dloc", "VIS01"), "com/workshopnet/inspection");
        InspectionView view = new InspectionView(core);
        Rectangle2D vb = Screen.getPrimary().getVisualBounds();
        Scene scene = new Scene(view.getRoot(), Math.min(1500, vb.getWidth()), Math.min(940, vb.getHeight()));
        scene.getStylesheets().add(getClass().getResource("/css/inspection.css").toExternalForm());
        scene.addEventFilter(KeyEvent.KEY_PRESSED, e -> { if (view.handleKey(e)) e.consume(); });
        scene.addEventFilter(KeyEvent.KEY_RELEASED, e -> { if (view.handleKey(e)) e.consume(); });
        stage.setTitle(model + " — Vehicle inspection | " + core.sync.dLoc());
        stage.setScene(scene);
        stage.setMinWidth(1280);
        stage.setMinHeight(800);
        stage.setOnHidden(e -> core.shutdown());
        stage.show();
        core.start();
    }

    public static void main(String[] args) { launch(args); }
}
