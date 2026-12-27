package com.workshopnet.aligner;

import atlantafx.base.theme.PrimerLight;
import javafx.application.Application;
import javafx.geometry.Rectangle2D;
import javafx.scene.Cursor;
import javafx.scene.Scene;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseEvent;
import javafx.stage.Screen;
import javafx.stage.Stage;
import javafx.stage.StageStyle;

/**
 * Standalone Wheel Alignment Station (WorkshopNet Aligner, ExpressAlign® style).
 * Receives alignment orders from NETMAN, measures / adjusts the vehicle and sends results back.
 *
 * The window is undecorated: the title bar of the design (logo, vehicle, ? _ [] X) is part of the UI.
 * Drag the title bar to move, double-click it to maximize, drag the window edges to resize.
 */
public class WheelAlignerApp extends Application {

    private static final double EDGE = 6;
    private AlignerController controller;

    @Override
    public void start(Stage stage) {
        com.workshopnet.Demo.install();
        Application.setUserAgentStylesheet(new PrimerLight().getUserAgentStylesheet());

        controller = new AlignerController("localhost", 8181, getParameters().getNamed().getOrDefault("dloc", "ALIGN01"));
        controller.attach(stage, getHostServices());

        Rectangle2D vb = Screen.getPrimary().getVisualBounds();
        double w = Math.min(1500, vb.getWidth());
        double h = Math.min(940, vb.getHeight());
        Scene scene = new Scene(controller.getRoot(), w, h);
        scene.getStylesheets().add(getClass().getResource("/css/aligner.css").toExternalForm());

        // F4 / F1 / arrow keys / Tab — filter so buttons and tables never swallow them while adjusting
        scene.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            if (controller.handleKey(e)) e.consume();
        });

        installResize(stage, scene);

        stage.initStyle(StageStyle.UNDECORATED);
        stage.setTitle("WorkshopNet Aligner - ExpressAlign | " + controller.prefs().dLoc);
        stage.setScene(scene);
        stage.setMinWidth(1150);
        stage.setMinHeight(760);
        stage.setOnHidden(e -> controller.shutdown());
        stage.show();
        stage.centerOnScreen();

        controller.startPolling();
    }

    /** Edge-drag resizing for the undecorated window. */
    private void installResize(Stage stage, Scene scene) {
        final double[] start = new double[6];
        final Cursor[] mode = {Cursor.DEFAULT};
        scene.addEventFilter(MouseEvent.MOUSE_MOVED, e -> {
            if (controller.isWindowMaximized()) { scene.setCursor(Cursor.DEFAULT); return; }
            mode[0] = cursorFor(e.getSceneX(), e.getSceneY(), scene.getWidth(), scene.getHeight());
            scene.setCursor(mode[0]);
        });
        scene.addEventFilter(MouseEvent.MOUSE_PRESSED, e -> {
            if (mode[0] == Cursor.DEFAULT) return;
            start[0] = e.getScreenX(); start[1] = e.getScreenY();
            start[2] = stage.getX(); start[3] = stage.getY();
            start[4] = stage.getWidth(); start[5] = stage.getHeight();
            e.consume();
        });
        scene.addEventFilter(MouseEvent.MOUSE_DRAGGED, e -> {
            Cursor c = mode[0];
            if (c == Cursor.DEFAULT || controller.isWindowMaximized()) return;
            double dx = e.getScreenX() - start[0], dy = e.getScreenY() - start[1];
            boolean east = c == Cursor.E_RESIZE || c == Cursor.NE_RESIZE || c == Cursor.SE_RESIZE;
            boolean west = c == Cursor.W_RESIZE || c == Cursor.NW_RESIZE || c == Cursor.SW_RESIZE;
            boolean south = c == Cursor.S_RESIZE || c == Cursor.SE_RESIZE || c == Cursor.SW_RESIZE;
            boolean north = c == Cursor.N_RESIZE || c == Cursor.NE_RESIZE || c == Cursor.NW_RESIZE;
            if (east) stage.setWidth(Math.max(stage.getMinWidth(), start[4] + dx));
            if (south) stage.setHeight(Math.max(stage.getMinHeight(), start[5] + dy));
            if (west) {
                double nw = Math.max(stage.getMinWidth(), start[4] - dx);
                stage.setX(start[2] + start[4] - nw);
                stage.setWidth(nw);
            }
            if (north) {
                double nh = Math.max(stage.getMinHeight(), start[5] - dy);
                stage.setY(start[3] + start[5] - nh);
                stage.setHeight(nh);
            }
            e.consume();
        });
        scene.addEventFilter(MouseEvent.MOUSE_RELEASED, e -> {
            if (mode[0] != Cursor.DEFAULT) e.consume();
            mode[0] = Cursor.DEFAULT;
        });
    }

    private static Cursor cursorFor(double x, double y, double w, double h) {
        boolean l = x < EDGE, r = x > w - EDGE, t = y < EDGE, b = y > h - EDGE;
        if (t && l) return Cursor.NW_RESIZE;
        if (t && r) return Cursor.NE_RESIZE;
        if (b && l) return Cursor.SW_RESIZE;
        if (b && r) return Cursor.SE_RESIZE;
        if (l) return Cursor.W_RESIZE;
        if (r) return Cursor.E_RESIZE;
        if (t) return Cursor.N_RESIZE;
        if (b) return Cursor.S_RESIZE;
        return Cursor.DEFAULT;
    }

    public static void main(String[] args) {
        launch(args);
    }
}
