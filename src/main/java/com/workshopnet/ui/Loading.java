package com.workshopnet.ui;

import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressIndicator;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

/** Preloader for everything that waits for NETMAN: an overlay for panes and a spinner for buttons. */
public final class Loading {

    private Loading() { }

    /** Content with a translucent overlay (spinner + text) that {@link #set} shows and hides. */
    public static StackPane wrap(Node content) {
        ProgressIndicator pi = new ProgressIndicator();
        pi.setPrefSize(46, 46);
        Label text = new Label("Loading…");
        text.getStyleClass().add("muted");
        VBox box = new VBox(10, pi, text);
        box.setAlignment(Pos.CENTER);
        box.getStyleClass().add("loading-overlay");
        box.setVisible(false);
        box.setManaged(false);
        StackPane sp = new StackPane(content, box);
        sp.getProperties().put("loading.overlay", box);
        sp.getProperties().put("loading.text", text);
        box.prefWidthProperty().bind(sp.widthProperty());
        box.prefHeightProperty().bind(sp.heightProperty());
        return sp;
    }

    public static void set(StackPane wrapped, boolean on, String text) {
        VBox box = (VBox) wrapped.getProperties().get("loading.overlay");
        Label l = (Label) wrapped.getProperties().get("loading.text");
        if (box == null) return;
        if (text != null) l.setText(text);
        box.setVisible(on);
        box.setManaged(on);
        if (on) box.toFront();
    }

    /** Disables the button and shows a small spinner in it while busy. */
    public static void button(Button b, boolean busy) {
        if (busy) {
            ProgressIndicator pi = new ProgressIndicator();
            pi.setPrefSize(14, 14);
            pi.setMaxSize(14, 14);
            b.getProperties().put("loading.graphic", b.getGraphic());
            b.setGraphic(pi);
            b.setDisable(true);
        } else {
            Object g = b.getProperties().remove("loading.graphic");
            b.setGraphic(g instanceof Node n ? n : null);
            b.setDisable(false);
        }
    }
}
