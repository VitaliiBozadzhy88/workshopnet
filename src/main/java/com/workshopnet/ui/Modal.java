package com.workshopnet.ui;

import javafx.geometry.Insets;
import javafx.geometry.Rectangle2D;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.effect.ColorAdjust;
import javafx.scene.effect.Effect;
import javafx.scene.effect.GaussianBlur;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.StackPane;
import javafx.stage.Modality;
import javafx.stage.Screen;
import javafx.stage.Stage;
import javafx.stage.Window;

/**
 * Application-modal window with its own darker surface and accent frame; the window behind it is
 * dimmed and blurred while it is open. Size is given per dialog (wide dossier, A4 report) and
 * limited to the owner / screen. Built-in preloader overlay.
 */
public final class Modal {

    private final Stage stage = new Stage();
    private final BorderPane body = new BorderPane();
    private final StackPane wrapped;
    private final Window owner;

    public Modal(String title, double w, double h) {
        stage.initModality(Modality.APPLICATION_MODAL);
        owner = Window.getWindows().stream().filter(Window::isFocused).findFirst()
                .orElse(Window.getWindows().stream().findFirst().orElse(null));
        if (owner != null) stage.initOwner(owner);
        stage.setTitle(title);
        body.setPadding(new Insets(18));
        body.getStyleClass().add("modal-body");
        wrapped = Loading.wrap(body);
        wrapped.getStyleClass().add("modal-root");

        Rectangle2D vb = Screen.getPrimary().getVisualBounds();
        double maxW = owner != null ? Math.min(vb.getWidth(), owner.getWidth()) - 40 : vb.getWidth() - 40;
        double maxH = owner != null ? Math.min(vb.getHeight(), owner.getHeight()) - 40 : vb.getHeight() - 40;
        Scene scene = new Scene(wrapped, Math.min(w, maxW), Math.min(h, maxH));
        if (owner != null && owner.getScene() != null) scene.getStylesheets().addAll(owner.getScene().getStylesheets());
        scene.getStylesheets().add(Modal.class.getResource("/css/app.css").toExternalForm());
        scene.setOnKeyPressed(e -> { if (e.getCode() == javafx.scene.input.KeyCode.ESCAPE) stage.close(); });
        stage.setScene(scene);
        stage.setOnShown(e -> {
            if (owner != null) {
                stage.setX(owner.getX() + (owner.getWidth() - stage.getWidth()) / 2);
                stage.setY(owner.getY() + Math.max(20, (owner.getHeight() - stage.getHeight()) / 2));
            }
            dim(true);
        });
        stage.setOnHidden(e -> dim(false));
    }

    /** Dims and blurs the window behind (stacked modals keep the effect until the last one closes). */
    private void dim(boolean on) {
        if (owner == null || owner.getScene() == null) return;
        Parent root = owner.getScene().getRoot();
        Object depth = root.getProperties().getOrDefault("modal.depth", 0);
        int d = (Integer) depth + (on ? 1 : -1);
        root.getProperties().put("modal.depth", Math.max(0, d));
        if (d > 0 && on && d == 1) {
            root.getProperties().put("modal.effect", root.getEffect());
            ColorAdjust darker = new ColorAdjust(0, -0.2, -0.45, 0);
            darker.setInput(new GaussianBlur(5));
            root.setEffect(darker);
        } else if (d <= 0) {
            Object prev = root.getProperties().remove("modal.effect");
            root.setEffect(prev instanceof Effect ef ? ef : null);
        }
    }

    public Modal loading(String text) {
        Loading.set(wrapped, true, text);
        return this;
    }

    public Modal content(Node n) {
        body.setCenter(n);
        Loading.set(wrapped, false, null);
        return this;
    }

    public Modal bottom(Node n) {
        body.setBottom(n);
        BorderPane.setMargin(n, new Insets(12, 0, 0, 0));
        return this;
    }

    public Modal show() {
        stage.show();
        return this;
    }

    public Stage stage() { return stage; }

    public void close() { stage.close(); }
}
