package com.workshopnet.ui;

import com.workshopnet.model.Order;
import com.workshopnet.model.OrderPosition;
import com.workshopnet.model.OrderStatus;
import com.workshopnet.model.OrderType;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.scene.shape.Circle;
import javafx.util.Duration;

import java.util.Locale;

/** Small shared UI helpers: status colours, dots, badges, labels, formatting. */
public final class Ui {

    /**
     * Wraps a view's redraw for data listeners: runs it at once while the view is on screen, otherwise only marks the view
     * as stale and redraws it once, the next time it is shown. Hidden pages then cost nothing when NETMAN events arrive.
     */
    public static Runnable whenShown(javafx.scene.Node view, Runnable redraw) {
        boolean[] stale = {false};
        view.sceneProperty().addListener((o, a, scene) -> {
            if (scene != null && stale[0]) {
                stale[0] = false;
                redraw.run();
            }
        });
        return () -> {
            if (view.getScene() != null) redraw.run();
            else stale[0] = true;
        };
    }


    private Ui() { }

    public static String statusColor(String status) {
        return switch (status == null ? "" : status) {
            case "Active", "OK", "Free" -> "#32CD32";
            case "New" -> "#1E90FF";
            case "Interrupted", "Busy" -> "#FFA500";
            case "Cancelled", "NOT_OK", "Not OK" -> "#FF3B30";
            case "Offline" -> "#BF616A";
            case "Closed", "Finished" -> "#8C8C8C";
            default -> "#81A1C1";
        };
    }

    /** Badge background, same palette the dashboard used before. */
    public static String badgeColor(OrderStatus s) {
        return switch (s == null ? OrderStatus.NEW : s) {
            case ACTIVE -> "#4CAF50";
            case NEW -> "#2196F3";
            case CLOSED, FINISHED -> "#666666";
            case INTERRUPTED -> "#FF9800";
            case CANCELLED -> "#F44336";
        };
    }

    public static Circle dot(String status, double r) {
        return new Circle(r, Color.web(statusColor(status)));
    }

    /** Coloured dot followed by the status word. */
    public static HBox statusLabel(String status) {
        HBox b = new HBox(6, dot(status, 5), new Label(status));
        b.setAlignment(Pos.CENTER_LEFT);
        return b;
    }

    public static Label badge(OrderStatus s) {
        Label l = new Label(s == null ? "New" : s.getLabel());
        l.getStyleClass().add("badge");
        l.setStyle("-fx-background-color: " + badgeColor(s) + ";");
        return l;
    }

    public static Label resultBadge(boolean ok) {
        Label l = new Label(ok ? "OK" : "Not OK");
        l.getStyleClass().add("badge");
        l.setStyle("-fx-background-color: " + (ok ? "#4CAF50" : "#F44336") + ";");
        return l;
    }

    public static Label title(String text) {
        Label l = new Label(text);
        l.getStyleClass().add("page-title");
        return l;
    }

    public static Label section(String text) {
        Label l = new Label(text);
        l.getStyleClass().add("section-title");
        return l;
    }

    public static Label muted(String text) {
        Label l = new Label(text);
        l.getStyleClass().add("muted");
        return l;
    }

    public static Region spacer() {
        Region r = new Region();
        HBox.setHgrow(r, Priority.ALWAYS);
        return r;
    }

    public static VBox panel(Node... children) {
        VBox v = new VBox(10, children);
        v.getStyleClass().add("panel");
        v.setPadding(new Insets(14));
        return v;
    }

    /** Small "label over value" pair used on cards. */
    public static VBox kv(String label, String value) {
        Label l = new Label(label);
        l.getStyleClass().add("kv-label");
        Label v = new Label(value == null || value.isBlank() ? "-" : value);
        v.getStyleClass().add("kv-value");
        return new VBox(2, l, v);
    }

    public static Tooltip tip(String text) {
        Tooltip t = new Tooltip(text);
        t.setShowDelay(Duration.millis(150));
        t.setShowDuration(Duration.seconds(30));
        t.getStyleClass().add("icon-tip");
        return t;
    }

    public static String typeWord(OrderType t) {
        if (t == null) return "Normal";
        return switch (t) {
            case NORMAL -> "Normal";
            case WARRANTY -> "Warranty";
            case OFFER -> "Offer";
            case NEW_EQUIPMENT -> "New equipment";
        };
    }

    public static String money(Order o) {
        if (o.getOrderValue() == null || o.getOrderValue().getGrossAmount() <= 0) return "-";
        return String.format(Locale.GERMANY, "%,.2f %s", o.getOrderValue().getGrossAmount(),
                o.getOrderValue().getCurrency() == null ? "EUR" : o.getOrderValue().getCurrency());
    }

    public static double amount(Order o) {
        return o.getOrderValue() == null ? 0 : o.getOrderValue().getGrossAmount();
    }

    /** Station that has a position of the order in work (first Active position). */
    public static OrderPosition activePosition(Order o) {
        for (OrderPosition p : o.getPositions()) if (p.getStatus() == OrderStatus.ACTIVE) return p;
        return null;
    }

    /** Station working on the order now, or the station that finished its last position. */
    public record Worker(String dLoc, String dId, boolean active, String since, String finished) {}

    public static Worker worker(Order o) {
        OrderPosition a = activePosition(o);
        if (a != null && a.getStartedBy() != null) return new Worker(a.getStartedBy(), a.getDId(), true, a.getStartedAt(), null);
        OrderPosition last = null;
        String lastKey = "";
        for (OrderPosition p : o.getPositions()) {
            if (p.getStartedBy() == null || p.getStartedBy().isBlank()) continue;
            String key = p.getFinishedAt() != null ? p.getFinishedAt() : nz(p.getStartedAt());
            if (last == null || key.compareTo(lastKey) >= 0) { last = p; lastKey = key; }
        }
        return last == null ? null : new Worker(last.getStartedBy(), last.getDId(), false, last.getStartedAt(), last.getFinishedAt());
    }

    public static String takenBy(Order o) {
        Worker w = worker(o);
        return w == null ? "" : w.dLoc();
    }

    public static int done(Order o) {
        int n = 0;
        for (OrderPosition p : o.getPositions()) {
            if (p.getStatus() == OrderStatus.CLOSED || p.getStatus() == OrderStatus.FINISHED) n++;
        }
        return n;
    }

    /** Mini progress: bar + "done/total". */
    public static HBox progress(Order o) {
        int total = o.getPositions().size(), d = done(o);
        javafx.scene.control.ProgressBar pb = new javafx.scene.control.ProgressBar(total == 0 ? 0 : d / (double) total);
        pb.setPrefWidth(46);
        pb.setMinWidth(30);
        pb.getStyleClass().add("mini-progress");
        Label l = new Label(d + "/" + total);
        l.getStyleClass().add("muted");
        HBox h = new HBox(8, pb, l);
        h.setAlignment(Pos.CENTER_LEFT);
        return h;
    }

    public static String nz(String s) { return s == null ? "" : s; }
}
