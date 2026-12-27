package com.workshopnet.ui;

import javafx.animation.FadeTransition;
import javafx.animation.PauseTransition;
import javafx.beans.property.IntegerProperty;
import javafx.beans.property.SimpleIntegerProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.scene.shape.Circle;
import javafx.scene.paint.Color;
import javafx.util.Duration;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;

/**
 * In-window notifications (top-right of the content area). They never block the work:
 * each closes by itself after a few seconds unless it is sticky. The last 50 are kept for the bell menu.
 */
public class Notifier {

    public enum Kind { SUCCESS, INFO, WARNING, ERROR }

    public record Entry(String time, Kind kind, String title, String text) {}

    private final VBox layer = new VBox(10);
    private final ObservableList<Entry> history = FXCollections.observableArrayList();
    private final IntegerProperty unread = new SimpleIntegerProperty();

    public Notifier() {
        layer.setAlignment(Pos.TOP_RIGHT);
        layer.setPadding(new Insets(14, 18, 0, 0));
        layer.setPickOnBounds(false);
        layer.setMaxWidth(420);
        layer.setMouseTransparent(false);
    }

    public VBox layer() { return layer; }
    public ObservableList<Entry> history() { return history; }
    public IntegerProperty unreadProperty() { return unread; }
    public void markRead() { unread.set(0); }

    public void show(Kind kind, String title, String text, boolean sticky) {
        history.addFirst(new Entry(LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss")), kind, title, text));
        while (history.size() > 50) history.removeLast();
        unread.set(unread.get() + 1);

        String color = switch (kind) {
            case SUCCESS -> "#A3BE8C";
            case INFO -> "#88C0D0";
            case WARNING -> "#EBCB8B";
            case ERROR -> "#BF616A";
        };
        Circle dot = new Circle(6, Color.web(color));
        Label t = new Label(title);
        t.getStyleClass().add("notif-title");
        Label x = new Label(text);
        x.getStyleClass().add("notif-text");
        x.setWrapText(true);
        x.setMaxWidth(320);
        VBox body = new VBox(3, t, x);
        Button close = new Button("×");
        close.getStyleClass().add("notif-close");
        HBox card = new HBox(12, dot, body, Ui.spacer(), close);
        card.setAlignment(Pos.TOP_LEFT);
        card.getStyleClass().add("notif");
        card.setStyle("-fx-border-color: transparent transparent transparent " + color + ";");
        card.setMaxWidth(400);
        card.setPrefWidth(400);
        close.setOnAction(e -> layer.getChildren().remove(card));
        layer.getChildren().addFirst(card);
        while (layer.getChildren().size() > 4) layer.getChildren().removeLast();
        if (!sticky) {
            PauseTransition wait = new PauseTransition(Duration.seconds(7));
            wait.setOnFinished(e -> {
                FadeTransition f = new FadeTransition(Duration.millis(400), card);
                f.setToValue(0);
                f.setOnFinished(ev -> layer.getChildren().remove(card));
                f.play();
            });
            wait.play();
        }
    }

    public void success(String title, String text) { show(Kind.SUCCESS, title, text, false); }
    public void info(String title, String text) { show(Kind.INFO, title, text, false); }
    public void warn(String title, String text) { show(Kind.WARNING, title, text, false); }
    public void error(String title, String text) { show(Kind.ERROR, title, text, true); }
}
