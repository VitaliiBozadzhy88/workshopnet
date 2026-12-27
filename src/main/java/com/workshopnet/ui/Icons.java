package com.workshopnet.ui;

import com.workshopnet.model.ServiceType;
import javafx.geometry.Pos;
import javafx.scene.control.Tooltip;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.StackPane;
import javafx.scene.paint.Color;
import javafx.scene.shape.Circle;

import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

/**
 * Work / equipment icons by NETMAN DId (images/works/&lt;DID&gt;.png).
 * A DId without its own picture uses its family (first 7 characters + 000), e.g. AWNTXOM011 → AWNTXOM000.
 * Icons never show their name; it is in the tooltip together with the DId and status.
 */
public final class Icons {

    private static final Map<String, Image> CACHE = new HashMap<>();

    private Icons() { }

    public static Image image(String dId) {
        String key = resolve(dId);
        return CACHE.computeIfAbsent(key, k -> {
            InputStream in = Icons.class.getResourceAsStream("/images/works/" + k + ".png");
            if (in == null) in = Icons.class.getResourceAsStream("/images/works/UNKNOWN.png");
            return in == null ? null : new Image(in);
        });
    }

    private static String resolve(String dId) {
        if (dId == null || dId.isBlank()) return "UNKNOWN";
        String d = dId.trim().toUpperCase();
        if (Icons.class.getResource("/images/works/" + d + ".png") != null) return d;
        if (d.length() >= 7) {
            String fam = d.substring(0, 7) + "000";
            if (Icons.class.getResource("/images/works/" + fam + ".png") != null) return fam;
        }
        return "UNKNOWN";
    }

    /** PNG of the icon as a data: URI (for charts and reports). */
    public static String dataUri(String dId) {
        try (InputStream in = Icons.class.getResourceAsStream("/images/works/" + resolve(dId) + ".png")) {
            if (in == null) return "";
            return "data:image/png;base64," + java.util.Base64.getEncoder().encodeToString(in.readAllBytes());
        } catch (Exception e) {
            return "";
        }
    }

    /** Human name of a DId (ServiceType label, family label, or the DId itself). */
    public static String name(String dId) {
        ServiceType st = ServiceType.fromDId(dId);
        if (st != null) return st.getLabel();
        if (dId != null && dId.length() >= 7) {
            ServiceType fam = ServiceType.fromDId(dId.substring(0, 7) + "000");
            if (fam != null) return fam.getLabel();
        }
        return dId == null ? "Unknown work" : dId;
    }

    /**
     * Icon tile: rounded box, border and corner dot in the status colour (no status → neutral),
     * tooltip "Name / DId · status / extra".
     */
    public static StackPane tile(String dId, String status, double size, String extra) {
        ImageView iv = new ImageView(image(dId));
        iv.setFitWidth(size * 0.64);
        iv.setFitHeight(size * 0.64);
        iv.setPreserveRatio(true);
        iv.setSmooth(true);
        StackPane box = new StackPane(iv);
        box.getStyleClass().add("icon-tile");
        box.setMinSize(size, size);
        box.setPrefSize(size, size);
        box.setMaxSize(size, size);
        String col = status != null ? Ui.statusColor(status) : "#4C566A";
        box.setStyle("-fx-border-color: " + col + "; -fx-background-color: linear-gradient(to bottom right, "
                + DeviceColors.rgba(dId, 0.30) + ", " + DeviceColors.rgba(dId, 0.10) + ");"
                + " -fx-background-radius: " + size * 0.2 + "; -fx-border-radius: " + size * 0.2 + ";");
        if (status != null) {
            Circle c = new Circle(size > 40 ? 6 : 4.5, Color.web(col));
            c.setStroke(Color.web("#2E3440"));
            c.setStrokeWidth(2);
            StackPane.setAlignment(c, Pos.BOTTOM_RIGHT);
            c.setTranslateX(size > 40 ? 5 : 4);
            c.setTranslateY(size > 40 ? 5 : 4);
            box.getChildren().add(c);
        }
        StringBuilder t = new StringBuilder(name(dId)).append('\n').append(dId == null ? "" : dId);
        if (status != null) t.append(" · ").append(status);
        if (extra != null && !extra.isBlank()) t.append('\n').append(extra);
        Tooltip.install(box, Ui.tip(t.toString()));
        return box;
    }

    public static StackPane tile(String dId, String status, double size) {
        return tile(dId, status, size, null);
    }
}
