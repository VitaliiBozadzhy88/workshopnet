package com.workshopnet.wn;

import javafx.animation.AnimationTimer;
import javafx.animation.FadeTransition;
import javafx.geometry.Insets;
import javafx.geometry.Point2D;
import javafx.geometry.Pos;
import javafx.scene.Cursor;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.*;
import javafx.scene.paint.*;
import javafx.scene.shape.Circle;
import javafx.scene.shape.Line;
import javafx.scene.shape.StrokeLineCap;
import javafx.util.Duration;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.*;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * Vehicle photo panel for the station apps: the real vehicle (make / model) as a cut-out photo on a uniform studio
 * backdrop, four corner views (front left, rear left, rear right, front right; drag sideways to walk around the car),
 * and status markers with call-out labels at named anchors (wheels, brakes, panels, engine, exhaust, underbody …).
 * <p>
 * Photos are prepared once by {@code tools/carphotos/prepare_car_photos.py} into {@code photos/<key>/} (working
 * directory or {@code ~/WorkshopNet/photos}): {@code front_l.png … rear_r.png}, {@code views.properties} (body
 * geometry per view) and {@code credits.txt}. A marker can be moved with Shift + drag; the correction is stored in
 * {@code views.properties}.
 */
public class CarPanel extends VBox {

    public static final String[] VIEWS = {"front_l", "rear_l", "rear_r", "front_r"};
    private static final String[] VIEW_LABEL = {"Front L", "Rear L", "Rear R", "Front R"};

    /** Model folder for make + variant (demo fleet; any other vehicle: make_firstword). */
    private static final String[][] INDEX = {
            {"audi.*a4.*avant", "audi_a4_avant_b9"}, {"audi.*q5", "audi_q5_fy"}, {"bmw.*(320d|g21).*touring|bmw.*touring", "bmw_g21"},
            {"bmw.*(e65|745|735|730)", "bmw_e65"}, {"bmw.*x3", "bmw_x3_g01"}, {"ford.*focus", "ford_focus_mk4_turnier"},
            {"ford.*galaxy", "ford_galaxy_mk3"}, {"ford.*transit", "ford_transit_custom"}, {"mercedes.*(w168|a 160|a 140)", "mb_w168"},
            {"mercedes.*a 1[78]0|mercedes.*w177", "mb_w177"}, {"mercedes.*c 2[0-9]0.*t-modell|mercedes.*s205", "mb_s205"},
            {"mercedes.*(w213|e 2[0-9]0)", "mb_w213"}, {"mercedes.*sprinter", "mb_sprinter_907"}, {"opel.*astra g", "opel_astra_g"},
            {"opel.*corsa f", "opel_corsa_f"}, {"renault.*kangoo", "renault_kangoo_3"}, {"renault.*sc[eé]nic", "renault_megane_scenic_1"},
            {"skoda.*enyaq|škoda.*enyaq", "skoda_enyaq"}, {"(skoda|škoda).*octavia", "skoda_octavia_4_combi"}, {"toyota.*rav4", "toyota_rav4_xa50"},
            {"volkswagen.*golf iv|vw.*golf iv|golf 4", "vw_golf_4"}, {"volkswagen.*golf viii|golf 8", "vw_golf_8"}, {"volkswagen.*id\\.4", "vw_id4"},
            {"volkswagen.*passat", "vw_passat_b8_variant"}, {"volkswagen.*polo", "vw_polo_6"}, {"volkswagen.*tiguan", "vw_tiguan_2"},
            {"tesla.*model 3", "tesla_model3"}, {"hyundai.*tucson", "hyundai_tucson_nx4"}, {"seat.*leon|cupra.*leon", "seat_leon_4_st"}};

    /** Body anchor: u 0 = front … 1 = rear, z 0 = ground … 1 = roof, side L / R / C, end F (front views) / R (rear views) / any. */
    private record A(double u, double z, char side, char end) { }

    private static final Map<String, A> ANCHORS = new HashMap<>();

    static {
        String[][] t = {
                {"ENGINE", ".10", ".63", "C", "F"}, {"BATTERY", ".15", ".64", "C", "F"}, {"BON", ".12", ".66", "C", "F"}, {"WINDSCREEN", ".30", ".84", "C", "F"},
                {"ROOF", ".52", ".98", "C", "-"}, {"HEADLIGHTS", ".02", ".52", "C", "F"}, {"FB", ".00", ".30", "C", "F"}, {"TAILLIGHTS", ".985", ".62", "C", "R"},
                {"RB", "1.0", ".30", "C", "R"}, {"BOOT", ".93", ".78", "C", "R"}, {"SPARE", ".90", ".55", "C", "R"}, {"EXHAUST", "1.0", ".12", "C", "R"},
                {"EXHAUST_2", ".985", ".12", "C", "R"}, {"INTERIOR", ".45", ".70", "C", "-"}, {"MIRROR_L", ".30", ".68", "L", "-"}, {"OBD", ".36", ".50", "L", "-"},
                {"UNDER_FRONT", ".20", ".05", "C", "-"}, {"UNDER_MID", ".50", ".04", "C", "-"}, {"UNDER_REAR", ".80", ".05", "C", "-"},
                {"GEARBOX", ".33", ".06", "C", "-"}, {"FUEL", ".62", ".06", "C", "-"}};
        for (String[] r : t) ANCHORS.put(r[0], new A(Double.parseDouble(r[1]), Double.parseDouble(r[2]), r[3].charAt(0), r[4].charAt(0)));
        for (char s : new char[]{'L', 'R'}) {
            ANCHORS.put("F" + s + "W", new A(.12, .52, s, '-'));
            ANCHORS.put("F" + s + "D", new A(.38, .46, s, '-'));
            ANCHORS.put("R" + s + "D", new A(.60, .46, s, '-'));
            ANCHORS.put("R" + s + "Q", new A(.84, .56, s, '-'));
            ANCHORS.put(s + "S", new A(.50, .13, s, '-'));
        }
    }

    /** Geometry of one view (normalised to the image). */
    private static final class Geo {
        String face = "front", side = "L", credit = "", creditFull = "";
        double x0, x1, y0, y1, nx, ny, nr, fx, fy, fr;
        boolean mirrored;
        Image img;
        final Map<String, Point2D> fix = new HashMap<>();
    }

    private static final class Mk {
        String anchor, label;
        Color color;
        boolean pulse;
        final Circle dot = new Circle(9), halo = new Circle(16);
        final Label tag = new Label();
        final Line lead = new Line();
        double sx, sy;
        boolean visible;
    }

    // ------------------------------------------------------------------ state

    private final Label title = new Label(), credit = new Label(), hidden = new Label();
    private final FlowPane legend = new FlowPane(12, 4);
    private final HBox viewBar = new HBox(5);
    private final Pane stage = new Pane();
    private final Canvas back = new Canvas();
    private final ImageView photo = new ImageView();
    private final Pane overlay = new Pane();
    private final VBox fallback = new VBox(10);
    private final FlowPane chips = new FlowPane(8, 6);
    private final Map<String, Geo> views = new LinkedHashMap<>();
    private final Map<String, Mk> markers = new LinkedHashMap<>();
    private final List<Button> viewButtons = new ArrayList<>();
    private Path folder;
    private String key = "", vehicleKey = "", view = "front_l", make = "", model = "";
    private boolean manualView, lift, rollerF, rollerR, spin, mic, micOk;
    private double ix, iy, iw, ih, dragX, spinPhase;
    private Consumer<String> onClick = id -> { };
    private java.util.function.BiConsumer<Double, Double> onPhotoClick;
    private boolean compact, labels = true;
    private final HBox titleBar;
    private final AnimationTimer timer;

    public CarPanel(double w, double h) {
        getStyleClass().add("wn-car");
        title.getStyleClass().add("wn-car-title");
        titleBar = new HBox(title);
        titleBar.getStyleClass().add("wn-car-bar");
        titleBar.setPadding(new Insets(5, 10, 2, 10));
        for (int i = 0; i < VIEWS.length; i++) {
            String v = VIEWS[i];
            Button b = new Button(VIEW_LABEL[i]);
            b.getStyleClass().add("wn-car-btn");
            b.setFocusTraversable(false);
            b.setMinWidth(Region.USE_PREF_SIZE);
            b.setOnAction(e -> { manualView = true; show(v, true); });
            viewButtons.add(b);
            viewBar.getChildren().add(b);
        }
        Region g = new Region();
        HBox.setHgrow(g, Priority.ALWAYS);
        hidden.getStyleClass().add("wn-car-legend");
        hidden.setStyle("-fx-text-fill: #7a4f00; -fx-font-weight: bold;");
        viewBar.getChildren().addAll(g, hidden);
        viewBar.getStyleClass().add("wn-car-bar");
        viewBar.setStyle("-fx-background-radius: 0; -fx-padding: 2 8 5 8;");
        viewBar.setAlignment(Pos.CENTER_LEFT);

        photo.setPreserveRatio(true);
        photo.setSmooth(true);
        overlay.setPickOnBounds(false);
        stage.getChildren().addAll(back, photo, overlay, fallback);
        stage.setPrefSize(w, h);
        stage.setMinSize(240, 200);
        javafx.scene.shape.Rectangle clip = new javafx.scene.shape.Rectangle();
        clip.widthProperty().bind(stage.widthProperty());
        clip.heightProperty().bind(stage.heightProperty());
        stage.setClip(clip);
        stage.widthProperty().addListener((o, a, b) -> relayout());
        stage.heightProperty().addListener((o, a, b) -> relayout());
        stage.setCursor(Cursor.H_RESIZE);
        stage.setOnMousePressed(e -> dragX = e.getX());
        stage.setOnMouseReleased(e -> {
            double dx = e.getX() - dragX;
            if (Math.abs(dx) > 50 && !e.isShiftDown()) { manualView = true; rotate(dx < 0 ? 1 : -1); return; }
            if (Math.abs(dx) < 4 && onPhotoClick != null && iw > 0) {
                double[] uv = carPoint((e.getX() - ix) / iw, (e.getY() - iy) / ih);
                if (uv != null) onPhotoClick.accept(uv[0], uv[1]);
            }
        });
        VBox.setVgrow(stage, Priority.ALWAYS);

        fallback.setAlignment(Pos.CENTER);
        fallback.setPadding(new Insets(16));
        fallback.setVisible(false);

        legend.setPadding(new Insets(4, 8, 2, 8));
        legend.setAlignment(Pos.CENTER_LEFT);
        legend.prefWrapLengthProperty().bind(widthProperty().subtract(20));
        credit.getStyleClass().add("wn-car-legend");
        credit.setStyle("-fx-text-fill: #5a6075; -fx-font-size: 10px;");
        credit.setPadding(new Insets(0, 8, 6, 8));
        credit.setWrapText(true);
        getChildren().addAll(titleBar, viewBar, stage, legend, credit);
        setMinWidth(260);

        timer = new AnimationTimer() {
            @Override
            public void handle(long now) {
                double t = now / 1e9;
                for (Mk m : markers.values()) if (m.pulse && m.visible) { double s = 1 + 0.35 * (0.5 + 0.5 * Math.sin(t * 5)); m.halo.setScaleX(s); m.halo.setScaleY(s); m.halo.setOpacity(1.15 - s * 0.6); }
                if (spin && (rollerF || rollerR)) { spinPhase = (spinPhase + 0.9) % 40; drawBack(); }
            }
        };
        timer.start();
    }

    // ------------------------------------------------------------------ vehicle / photos

    public static String keyFor(String make, String model) { return keyFor(make, model, 0); }

    /** Model folder; the year separates generations that share a model name (Galaxy Mk2 / Mk3, C-Class S205 / S206). */
    public static String keyFor(String make, String model, int year) {
        String s = norm(make + " " + model);
        if (s.contains("galaxy") && year > 0) return year < 2015 ? "ford_galaxy_mk2" : "ford_galaxy_mk3";
        if (s.matches(".*mercedes.*c [0-9]{3}.*t-modell.*") && year > 0) return year >= 2021 ? "mb_s206" : "mb_s205";
        for (String[] r : INDEX) if (Pattern.compile(r[0]).matcher(s).find()) return r[1];
        String[] w = s.split("[^a-z0-9]+");
        return (w.length > 1 ? w[0] + "_" + w[1] : s).replaceAll("[^a-z0-9_]", "");
    }

    static String norm(String s) { return Normalizer.normalize(s == null ? "" : s, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT); }

    public static List<Path> photoDirs() {
        return List.of(Path.of("photos"), Path.of(System.getProperty("user.home"), "WorkshopNet", "photos"));
    }

    /**
     * Vehicle to show (loads its photos on change).
     *
     * @return true when the vehicle changed (markers are cleared)
     */
    public boolean vehicle(String make, String model, String body, String wheelbase, String colour, int outlets) {
        int year = 0;
        if (model != null && model.contains("|")) {
            try { year = Integer.parseInt(model.substring(model.lastIndexOf('|') + 1).trim()); } catch (NumberFormatException ignored) { }
            model = model.substring(0, model.lastIndexOf('|'));
        }
        String k = make + "|" + model + "|" + year;
        if (k.equals(vehicleKey)) return false;
        vehicleKey = k;
        this.make = make == null ? "" : make;
        this.model = model == null ? "" : model;
        key = keyFor(make, model, year);
        views.clear();
        markers.clear();
        overlay.getChildren().clear();
        manualView = false;
        folder = null;
        for (Path d : photoDirs()) if (Files.isRegularFile(d.resolve(key).resolve("views.properties"))) { folder = d.resolve(key); break; }
        if (folder != null) load(folder);
        boolean has = !views.isEmpty();
        title.setText((this.make + " " + this.model).trim() + (colour == null || colour.isBlank() ? "" : "   ·   " + colour));
        viewBar.setVisible(has && !compact);
        viewBar.setManaged(has && !compact);
        photo.setVisible(has);
        fallback.setVisible(!has);
        if (!has) buildFallback();
        view = views.containsKey("front_l") ? "front_l" : views.isEmpty() ? "front_l" : views.keySet().iterator().next();
        show(view, false);
        return true;
    }

    public boolean hasPhoto() { return !views.isEmpty(); }

    public String photoKey() { return key; }

    private void load(Path dir) {
        Properties p = new Properties();
        try (Reader r = Files.newBufferedReader(dir.resolve("views.properties"))) { p.load(r); } catch (IOException e) { return; }
        Map<String, String> credits = new HashMap<>();
        try {
            for (String l : Files.readAllLines(dir.resolve("credits.txt"))) { int i = l.indexOf(':'); if (i > 0) credits.put(l.substring(0, i).trim(), l.substring(i + 1).trim()); }
        } catch (IOException ignored) { }
        for (String v : VIEWS) {
            Path f = dir.resolve(v + ".png");
            if (!Files.isRegularFile(f) || p.getProperty(v + ".x0") == null) continue;
            Geo g = new Geo();
            g.face = p.getProperty(v + ".face", "front");
            g.side = p.getProperty(v + ".side", "L");
            g.mirrored = Boolean.parseBoolean(p.getProperty(v + ".mirrored", "false"));
            g.x0 = d(p, v + ".x0"); g.x1 = d(p, v + ".x1"); g.y0 = d(p, v + ".y0"); g.y1 = d(p, v + ".y1");
            g.nx = d(p, v + ".nx"); g.ny = d(p, v + ".ny"); g.nr = d(p, v + ".nr"); g.fx = d(p, v + ".fx"); g.fy = d(p, v + ".fy"); g.fr = d(p, v + ".fr");
            for (String n : p.stringPropertyNames()) if (n.startsWith(v + ".anchor.")) {
                String[] xy = p.getProperty(n).split(",");
                g.fix.put(n.substring((v + ".anchor.").length()), new Point2D(Double.parseDouble(xy[0]), Double.parseDouble(xy[1])));
            }
            String other = v.endsWith("_l") ? v.substring(0, v.length() - 1) + "r" : v.substring(0, v.length() - 1) + "l";
            String c = credits.getOrDefault(v, credits.getOrDefault(other, ""));
            java.util.regex.Matcher cm = Pattern.compile("\" by (.*?), ([^,]*(?:CC|GFDL|Public domain|PD)[^,]*), Wikimedia Commons").matcher(c);
            g.credit = c.isEmpty() ? "" : "Photo" + (g.mirrored ? " (mirrored)" : "") + ": " + (cm.find() ? cm.group(1).replace("©", "").trim() + " · " + cm.group(2).trim() + " · Wikimedia Commons" : c);
            g.creditFull = c;
            try (InputStream in = Files.newInputStream(f)) { g.img = new Image(in); } catch (IOException e) { continue; }
            views.put(v, g);
        }
    }

    private static double d(Properties p, String k) { try { return Double.parseDouble(p.getProperty(k, "0")); } catch (NumberFormatException e) { return 0; } }

    private void saveFix(String v, String anchor, Point2D q) {
        if (folder == null) return;
        Path f = folder.resolve("views.properties");
        try {
            List<String> lines = new ArrayList<>(Files.readAllLines(f));
            String k = v + ".anchor." + anchor + "=";
            lines.removeIf(l -> l.startsWith(k));
            lines.add(k + String.format(Locale.US, "%.4f,%.4f", q.getX(), q.getY()));
            Files.write(f, lines);
        } catch (IOException ignored) { }
    }

    private void buildFallback() {
        Label big = new Label((make + " " + model).trim());
        big.setStyle("-fx-font-size: 18px; -fx-font-weight: bold; -fx-text-fill: #0a305d;");
        Label hint = new Label("No photo of this vehicle on this workstation yet (folder photos/" + key + ").\nRun once:  python3 tools/carphotos/prepare_car_photos.py --contact <your e-mail>");
        hint.setStyle("-fx-text-fill: #4f566b; -fx-font-size: 12px;");
        hint.setWrapText(true);
        big.setWrapText(true);
        for (Region r : List.of(hint, big, chips)) r.maxWidthProperty().bind(stage.widthProperty().subtract(36));
        hint.setMinHeight(Region.USE_PREF_SIZE);
        chips.setAlignment(Pos.CENTER);
        chips.prefWrapLengthProperty().bind(stage.widthProperty().subtract(60));
        if (compact) { big.setStyle("-fx-font-size: 13px; -fx-font-weight: bold; -fx-text-fill: #0a305d;"); fallback.getChildren().setAll(big, chips); }
        else fallback.getChildren().setAll(big, hint, chips);
    }

    // ------------------------------------------------------------------ views

    public void view(String v) { if (views.containsKey(v)) { manualView = true; show(v, true); } }

    /** Shortcut for apps: front or rear of the car, left side preferred. */
    public void face(boolean rear) { view(rear ? "rear_l" : "front_l"); }

    private void rotate(int dir) {
        List<String> ring = new ArrayList<>();
        for (String v : VIEWS) if (views.containsKey(v)) ring.add(v);
        if (ring.size() < 2) return;
        int i = Math.max(0, ring.indexOf(view));
        show(ring.get((i + dir + ring.size()) % ring.size()), true);
    }

    private void show(String v, boolean fade) {
        view = v;
        Geo g = views.get(v);
        for (int i = 0; i < VIEWS.length; i++) {
            Button b = viewButtons.get(i);
            b.setDisable(!views.containsKey(VIEWS[i]));
            b.setStyle(VIEWS[i].equals(v) ? "-fx-border-color: #f2df2a; -fx-border-width: 2.5; -fx-background-color: linear-gradient(to bottom, #f7f5e2, #dcdacb);" : "");
        }
        if (g != null) {
            photo.setImage(g.img);
            credit.setText(g.credit);
            credit.setTooltip(g.creditFull.isEmpty() ? null : new javafx.scene.control.Tooltip(g.creditFull));
            if (fade) { FadeTransition ft = new FadeTransition(Duration.millis(260), photo); ft.setFromValue(0.25); ft.setToValue(1); ft.play(); }
        } else credit.setText("");
        relayout();
    }

    /** Pick the view that shows most of the important markers (unless the user chose one). */
    private void autoView() {
        if (manualView || views.size() < 2) return;
        String best = view;
        double bs = -1;
        for (String v : VIEWS) {
            Geo g = views.get(v);
            if (g == null) continue;
            double s = 0;
            for (Mk m : markers.values()) if (pos(g, m.anchor) != null) s += weight(m.color);
            if (mic && g.face.equals("rear")) s += 4;
            if (s > bs + 0.01) { bs = s; best = v; }
        }
        if (!best.equals(view)) show(best, false);
    }

    private static double weight(Color c) {
        double r = c.getRed(), gr = c.getGreen(), b = c.getBlue();
        if (r > 0.7 && gr < 0.4) return 3;      // red
        if (r > 0.7 && gr > 0.4 && b < 0.4) return 2; // amber / yellow
        return 1;
    }

    // ------------------------------------------------------------------ anchors → image

    /** Normalised image position of an anchor in a view, or null when it cannot be seen there. */
    private Point2D pos(Geo g, String anchor) {
        if (g.fix.containsKey(anchor)) return g.fix.get(anchor);
        char vis = g.side.charAt(0);
        boolean front = g.face.equals("front");
        int dir = g.nx > g.fx ? 1 : -1;                    // +1: near end on the right
        double xNear = dir > 0 ? g.x1 : g.x0, xFar = dir > 0 ? g.x0 : g.x1;
        if (anchor.startsWith("PIN:")) {
            String[] uv = anchor.substring(4).split(",");
            double u = Double.parseDouble(uv[0]), v = Double.parseDouble(uv[1]);
            char s = v < 0.35 ? 'L' : v > 0.65 ? 'R' : 'C';
            if (s != 'C' && s != vis) return null;
            return map(g, front ? u : 1 - u, s == 'C' ? 0.9 : 0.5, xNear, xFar);
        }
        if (anchor.startsWith("WHEEL_") || anchor.startsWith("BRAKE_") || anchor.startsWith("VALVE_")) {
            String w = anchor.substring(anchor.indexOf('_') + 1);
            if (w.length() < 2 || w.charAt(1) != vis) return null;
            boolean frontAxle = w.charAt(0) == 'F';
            boolean near = frontAxle == front;
            double x = near ? g.nx : g.fx, y = near ? g.ny : g.fy, r = near ? g.nr : g.fr;
            if (anchor.startsWith("VALVE_")) y -= 0.55 * r;
            if (anchor.startsWith("BRAKE_")) x += (near ? -dir : dir) * 0.0;
            return new Point2D(x, y);
        }
        A a = ANCHORS.get(anchor);
        if (a == null) return null;
        if (a.side() != 'C' && a.side() != vis) return null;
        if (a.end() == 'F' && !front || a.end() == 'R' && front) return null;
        double t = front ? a.u() : 1 - a.u();
        return map(g, t, a.z(), xNear, xFar);
    }

    /** t 0 = near end … 1 = far end, z 0 = ground … 1 = roof. */
    private static Point2D map(Geo g, double t, double z, double xNear, double xFar) {
        double x;
        if (t <= 0.2) x = xNear + (g.nx - xNear) * t / 0.2;
        else if (t <= 0.8) x = g.nx + (g.fx - g.nx) * (t - 0.2) / 0.6;
        else x = g.fx + (xFar - g.fx) * (t - 0.8) / 0.2;
        double gn = g.ny + g.nr, gf = g.fy + g.fr;
        double ground = gn + (gf - gn) * (t - 0.2) / 0.6;
        double hn = gn - g.y0, hf = hn * (g.fr / Math.max(1e-4, g.nr));
        double h = hn + (hf - hn) * Math.max(0, Math.min(1, (t - 0.2) / 0.6));
        return new Point2D(x, ground - z * h);
    }

    // ------------------------------------------------------------------ markers API

    public void clearMarkers() { markers.clear(); overlay.getChildren().clear(); chips.getChildren().clear(); hidden.setText(""); }

    public void removeMarker(String id) { if (markers.remove(id) != null) relayout(); }

    /** Status marker at an anchor (see class doc; "PIN:u,v" = damage pin, u along the length, v across). */
    public void marker(String id, String anchor, Color c, String label, boolean pulse) {
        Mk m = markers.computeIfAbsent(id, k -> new Mk());
        m.anchor = anchor;
        m.color = c;
        m.label = label;
        m.pulse = pulse;
        style(m);
        m.dot.setOnMouseClicked(e -> onClick.accept(id));
        final double[] start = new double[2];
        m.dot.setOnMousePressed(e -> { start[0] = e.getSceneX(); start[1] = e.getSceneY(); e.consume(); });
        m.dot.setOnMouseDragged(e -> {
            if (!e.isShiftDown() || iw <= 0) return;
            Point2D q = overlay.sceneToLocal(e.getSceneX(), e.getSceneY());
            m.dot.setCenterX(q.getX()); m.dot.setCenterY(q.getY()); m.halo.setCenterX(q.getX()); m.halo.setCenterY(q.getY());
            e.consume();
        });
        m.dot.setOnMouseReleased(e -> {
            if (!e.isShiftDown() || iw <= 0) return;
            Point2D q = overlay.sceneToLocal(e.getSceneX(), e.getSceneY());
            Point2D n = new Point2D((q.getX() - ix) / iw, (q.getY() - iy) / ih);
            Geo g = views.get(view);
            if (g != null) { g.fix.put(anchor, n); saveFix(view, anchor, n); }
            relayout();
            e.consume();
        });
        relayoutLater();
    }

    public void markerText(String id, String text) {
        Mk m = markers.get(id);
        if (m == null || Objects.equals(text, m.label)) return;
        m.label = text;
        m.tag.setText(text);
        if (!hasPhoto()) relayoutLater();
    }

    public void markerColor(String id, Color c) {
        Mk m = markers.get(id);
        if (m == null || c.equals(m.color)) return;
        m.color = c;
        style(m);
        if (!hasPhoto()) relayoutLater();
    }

    public void setOnMarkerClick(Consumer<String> c) { onClick = c == null ? id -> { } : c; }

    /** Click on the vehicle photo: (u along the length 0 = front … 1 = rear, v across 0 = left … 1 = right). */
    public void setOnPhotoClick(java.util.function.BiConsumer<Double, Double> c) { onPhotoClick = c; stage.setCursor(c == null ? Cursor.H_RESIZE : Cursor.CROSSHAIR); }

    /** Small panel without header, view buttons and labels (side bars). */
    public void setCompact(boolean on) {
        compact = on;
        labels = !on;
        for (Region r : List.of(titleBar, viewBar, legend)) { r.setVisible(!on); r.setManaged(!on); }
        credit.setStyle(credit.getStyle() + (on ? " -fx-font-size: 9px;" : ""));
        relayout();
    }

    /** Inverse of the anchor mapping for a click on the photo (null outside the vehicle). */
    private double[] carPoint(double px, double py) {
        Geo g = views.get(view);
        if (g == null || px < Math.min(g.x0, g.x1) || px > Math.max(g.x0, g.x1) || py < g.y0 || py > g.y1) return null;
        int dir = g.nx > g.fx ? 1 : -1;
        double xNear = dir > 0 ? g.x1 : g.x0, xFar = dir > 0 ? g.x0 : g.x1;
        double t = 0;
        for (int i = 0; i <= 200; i++) {
            double tt = i / 200.0;
            Point2D q = map(g, tt, 0.5, xNear, xFar);
            if (Math.abs(q.getX() - px) < Math.abs(map(g, t, 0.5, xNear, xFar).getX() - px)) t = tt;
        }
        Point2D ground = map(g, t, 0, xNear, xFar), roof = map(g, t, 1, xNear, xFar);
        double z = (ground.getY() - py) / Math.max(1e-4, ground.getY() - roof.getY());
        double u = g.face.equals("front") ? t : 1 - t;
        double v = z > 0.78 ? 0.5 : g.side.equals("L") ? 0.12 : 0.88;
        return new double[]{Math.max(0.02, Math.min(0.98, u)), v};
    }

    private void style(Mk m) {
        Color c = m.color;
        m.dot.setFill(new RadialGradient(0, 0, 0.35, 0.35, 0.8, true, CycleMethod.NO_CYCLE, new Stop(0, c.deriveColor(0, 0.6, 1.5, 1)), new Stop(1, c)));
        m.dot.setStroke(Color.WHITE);
        m.dot.setStrokeWidth(2.5);
        m.dot.setEffect(new javafx.scene.effect.DropShadow(6, Color.color(0, 0, 0, 0.55)));
        m.dot.setCursor(Cursor.HAND);
        m.halo.setFill(c.deriveColor(0, 1, 1, 0.28));
        m.halo.setStroke(c.deriveColor(0, 1, 1, 0.7));
        m.halo.setMouseTransparent(true);
        m.tag.setText(m.label == null ? "" : m.label);
        m.tag.setStyle("-fx-background-color: linear-gradient(to bottom, #ffffff, #eef0f4); -fx-border-color: " + hex(c)
                + " #8f93a3 #8f93a3 #8f93a3; -fx-border-width: 0 0 0 5; -fx-padding: 3 8; -fx-font-size: 12px; -fx-font-weight: bold; -fx-text-fill: #1b2033;"
                + " -fx-background-radius: 3; -fx-effect: dropshadow(gaussian, rgba(0,0,0,0.30), 4, 0, 0, 1);");
        m.tag.setMouseTransparent(true);
        m.lead.setStroke(c.deriveColor(0, 1, 0.8, 0.9));
        m.lead.setStrokeWidth(1.6);
        m.lead.setStrokeLineCap(StrokeLineCap.ROUND);
        m.lead.setMouseTransparent(true);
    }

    private boolean pending;

    private void relayoutLater() {
        if (pending) return;
        pending = true;
        javafx.application.Platform.runLater(() -> { pending = false; autoView(); relayout(); });
    }

    // ------------------------------------------------------------------ lift / rollers / microphone

    public void setLift(boolean on) { if (lift != on) { lift = on; relayout(); } }

    public void setRollers(boolean front, boolean rear) { if (rollerF != front || rollerR != rear) { rollerF = front; rollerR = rear; relayout(); } }

    public void setSpin(boolean on) { if (spin != on) { spin = on; drawBack(); } }

    /** Sound level meter microphone at the exhaust outlet (rear views). */
    public void setMicrophone(boolean on, boolean placedOk) { if (mic != on || micOk != placedOk) { mic = on; micOk = placedOk; relayoutLater(); } }

    // ------------------------------------------------------------------ layout & drawing

    private void relayout() {
        double W = stage.getWidth(), H = stage.getHeight();
        if (W <= 0 || H <= 0) return;
        fallback.resizeRelocate(0, 0, W, H);
        back.setWidth(W);
        back.setHeight(H);
        Geo g = views.get(view);
        overlay.getChildren().clear();
        if (g == null) {
            iw = ih = 0;
            drawBack();
            chips.getChildren().clear();
            Set<String> seen = new HashSet<>();
            for (Mk m : markers.values()) if (seen.add(m.label + "|" + m.color)) chips.getChildren().add(chip(m));
            return;
        }
        double side = compact || W < 640 ? 6 : Math.min(W * 0.17, 175), top = compact ? 6 : W < 640 ? 8 + 30 * Math.max(1, (markers.size() + 1) / 2) : 10, bottom = H * (lift ? 0.30 : 0.10);
        double aw = W - 2 * side, ah = H - top - bottom;
        double ar = g.img.getWidth() / g.img.getHeight();
        iw = Math.min(aw, ah * ar);
        ih = iw / ar;
        ix = (W - iw) / 2;
        iy = top + (ah - ih) * (lift ? 0.35 : 0.62);
        photo.setFitWidth(iw);
        photo.setFitHeight(ih);
        photo.relocate(ix, iy);
        drawBack();
        // markers
        List<Mk> left = new ArrayList<>(), right = new ArrayList<>();
        int hiddenN = 0;
        Map<String, Integer> stack = new HashMap<>();
        for (Mk m : markers.values()) {
            Point2D p = pos(g, m.anchor);
            m.visible = p != null;
            if (p == null) { hiddenN++; continue; }
            int k = stack.merge(String.format(Locale.US, "%.3f/%.3f", p.getX(), p.getY()), 1, Integer::sum) - 1;
            m.sx = ix + p.getX() * iw + k * 14;
            m.sy = iy + p.getY() * ih - k * 14;
            (m.sx < ix + iw / 2 ? left : right).add(m);
        }
        hidden.setText(hiddenN == 0 ? "" : hiddenN + " hidden");
        hidden.setTooltip(new javafx.scene.control.Tooltip(hiddenN + " point(s) on the other side of the vehicle · drag or choose a view"));
        if (labels) { placeColumn(left, true, W, H); placeColumn(right, false, W, H); }
        for (Mk m : markers.values()) {
            if (!m.visible) continue;
            m.dot.setCenterX(m.sx); m.dot.setCenterY(m.sy);
            m.halo.setCenterX(m.sx); m.halo.setCenterY(m.sy);
            overlay.getChildren().addAll(m.lead, m.halo, m.dot);
            if (labels && m.label != null && !m.label.isEmpty()) { overlay.getChildren().remove(m.tag); overlay.getChildren().add(m.tag); }
            else { overlay.getChildren().removeAll(m.tag, m.lead); javafx.scene.control.Tooltip.install(m.dot, new javafx.scene.control.Tooltip(m.label == null ? m.anchor : m.label)); }
        }
        if (mic && g.face.equals("rear")) drawMic(g);
    }

    /** Call-out labels in a column beside the photo, spread so that they never overlap. */
    private void placeColumn(List<Mk> col, boolean leftSide, double W, double H) {
        col.removeIf(m -> m.label == null || m.label.isEmpty());
        col.sort(Comparator.comparingDouble(m -> m.sy));
        double gap = 30, y = 8;
        double[] ys = new double[col.size()];
        boolean narrow = W < 640;
        for (int i = 0; i < col.size(); i++) { ys[i] = narrow ? y : Math.max(y, col.get(i).sy - 12); y = ys[i] + gap; }
        double over = y - gap - (H - 30);
        if (over > 0) for (int i = 0; i < ys.length; i++) ys[i] = Math.max(4, ys[i] - over);
        for (int i = 0; i < col.size(); i++) {
            Mk m = col.get(i);
            if (!overlay.getChildren().contains(m.tag)) overlay.getChildren().add(m.tag);
            m.tag.applyCss();
            double tw = Math.min(m.tag.prefWidth(-1) + 2, Math.max(W * 0.46, (W - iw) / 2 + iw * 0.10 - 10));
            m.tag.setMaxWidth(tw);
            double tx = leftSide ? 6 : W - tw - 6;
            m.tag.resizeRelocate(tx, ys[i], tw, 24);
            double lx = leftSide ? tx + tw : tx, ly = ys[i] + 12;
            m.lead.setStartX(lx); m.lead.setStartY(ly);
            m.lead.setEndX(m.sx); m.lead.setEndY(m.sy);
        }
    }

    private javafx.scene.Node chip(Mk m) {
        Circle c = new Circle(6, m.color);
        c.setStroke(Color.web("#2a3046"));
        Label l = new Label(m.label == null || m.label.isBlank() ? m.anchor : m.label);
        l.setStyle("-fx-font-size: 12px; -fx-font-weight: bold; -fx-text-fill: #1b2033;");
        HBox h = new HBox(6, c, l);
        h.setAlignment(Pos.CENTER_LEFT);
        h.setStyle("-fx-background-color: linear-gradient(to bottom, #ffffff, #eef0f4); -fx-padding: 4 9; -fx-background-radius: 12; -fx-border-color: #8f93a3; -fx-border-radius: 12;");
        return h;
    }

    private void drawBack() {
        double W = back.getWidth(), H = back.getHeight();
        GraphicsContext gc = back.getGraphicsContext2D();
        gc.clearRect(0, 0, W, H);
        // studio backdrop: light grey cyclorama with a soft floor
        gc.setFill(new LinearGradient(0, 0, 0, 1, true, CycleMethod.NO_CYCLE, new Stop(0, Color.web("#f4f5f8")), new Stop(0.62, Color.web("#dfe2e9")), new Stop(1, Color.web("#c3c7d2"))));
        gc.fillRect(0, 0, W, H);
        gc.setFill(new RadialGradient(0, 0, 0.5, 0.35, 0.65, true, CycleMethod.NO_CYCLE, new Stop(0, Color.color(1, 1, 1, 0.75)), new Stop(1, Color.color(1, 1, 1, 0))));
        gc.fillRect(0, 0, W, H);
        Geo g = views.get(view);
        if (g == null || iw <= 0) return;
        double gy = iy + Math.max(g.ny + g.nr, g.fy + g.fr) * ih;
        double floorY = lift ? H - H * 0.06 : gy;
        // floor line / horizon
        gc.setStroke(Color.color(0.45, 0.48, 0.56, 0.35));
        gc.setLineWidth(1);
        gc.strokeLine(0, floorY + 2, W, floorY + 2);
        if (lift) drawLift(g, gy, floorY);
        // contact shadow
        double sx0 = ix + Math.min(g.x0, g.x1) * iw, sx1 = ix + Math.max(g.x0, g.x1) * iw;
        double shY = lift ? floorY : gy;
        gc.setFill(new RadialGradient(0, 0, 0.5, 0.5, 0.5, true, CycleMethod.NO_CYCLE, new Stop(0, Color.color(0, 0, 0, lift ? 0.18 : 0.45)), new Stop(1, Color.color(0, 0, 0, 0))));
        gc.fillOval(sx0 - 0.04 * iw, shY - 0.05 * ih, (sx1 - sx0) + 0.08 * iw, 0.12 * ih);
        if (rollerF || rollerR) drawRollers(g, gc);
    }

    private void drawLift(Geo g, double gy, double floorY) {
        GraphicsContext gc = back.getGraphicsContext2D();
        double xa = ix + Math.min(g.nx, g.fx) * iw, xb = ix + Math.max(g.nx, g.fx) * iw;
        double armY = gy - 0.10 * ih;
        Paint post = new LinearGradient(0, 0, 1, 0, true, CycleMethod.NO_CYCLE, new Stop(0, Color.web("#0e3868")), new Stop(0.5, Color.web("#2f6fd0")), new Stop(1, Color.web("#0e3868")));
        double pw = Math.max(16, iw * 0.035);
        for (double x : new double[]{ix - pw * 1.4, ix + iw + pw * 0.4}) {
            gc.setFill(post);
            gc.fillRect(x, armY - ih * 0.55, pw, floorY - (armY - ih * 0.55));
            gc.setFill(Color.web("#f2c81a"));
            gc.fillRect(x, armY - 6, pw, 10);
        }
        gc.setFill(new LinearGradient(0, 0, 0, 1, true, CycleMethod.NO_CYCLE, new Stop(0, Color.web("#8a93a3")), new Stop(1, Color.web("#495057"))));
        gc.fillRoundRect(ix - pw * 0.6, armY, (xa - ix) + pw * 0.6 + (xb - xa) * 0.28, 12, 6, 6);
        gc.fillRoundRect(xb - (xb - xa) * 0.28, armY, ix + iw - xb + (xb - xa) * 0.28 + pw * 0.6, 12, 6, 6);
        gc.setFill(Color.web("#f2c81a"));
        gc.setFont(javafx.scene.text.Font.font("Arial", javafx.scene.text.FontWeight.BOLD, 12));
        gc.fillText("LIFT ▲", ix - pw * 1.4, armY - ih * 0.55 - 6);
    }

    private void drawRollers(Geo g, GraphicsContext gc) {
        boolean front = g.face.equals("front");
        for (boolean near : new boolean[]{true, false}) {
            boolean frontAxle = near == front;
            if (frontAxle ? !rollerF : !rollerR) continue;
            double x = ix + (near ? g.nx : g.fx) * iw, y = iy + ((near ? g.ny + g.nr : g.fy + g.fr)) * ih, r = (near ? g.nr : g.fr) * ih;
            for (int k = -1; k <= 1; k += 2) {
                double rx = x + k * r * 0.62, rr = r * 0.42;
                gc.setFill(new LinearGradient(0, 0, 0, 1, true, CycleMethod.NO_CYCLE, new Stop(0, Color.web("#c9ced4")), new Stop(0.5, Color.web("#8a93a3")), new Stop(1, Color.web("#3b4250"))));
                gc.fillOval(rx - rr, y - rr * 0.35, rr * 2, rr * 1.2);
                gc.setStroke(Color.web("#2b3038"));
                gc.setLineWidth(1);
                gc.strokeOval(rx - rr, y - rr * 0.35, rr * 2, rr * 1.2);
                if (spin) {
                    gc.setStroke(Color.color(1, 1, 1, 0.55));
                    for (int s = 0; s < 4; s++) {
                        double ph = ((spinPhase + s * 10) % 40) / 40.0;
                        double sx = rx - rr + ph * rr * 2;
                        gc.strokeLine(sx, y - rr * 0.25, sx, y + rr * 0.75);
                    }
                }
            }
        }
        gc.setFill(Color.color(0.17, 0.19, 0.22, 0.85));
        double py = iy + Math.max(g.ny + g.nr, g.fy + g.fr) * ih;
        gc.fillRect(ix - 10, py + 6, iw + 20, 5);
    }

    private void drawMic(Geo g) {
        Point2D p = pos(g, "EXHAUST");
        if (p == null) return;
        double x = ix + p.getX() * iw, y = iy + p.getY() * ih;
        int dir = g.nx > g.fx ? 1 : -1;            // rear end near camera → exhaust near the near end
        double mx = x + dir * 0.09 * iw, my = y;
        Color c = micOk ? Color.web("#2f9e44") : Color.web("#f08c00");
        Line stand = new Line(mx, my + 8, mx, my + 0.16 * ih);
        stand.setStroke(Color.web("#2b2f36")); stand.setStrokeWidth(3);
        Line l1 = new Line(mx, my + 0.16 * ih, mx - 14, my + 0.20 * ih), l2 = new Line(mx, my + 0.16 * ih, mx + 14, my + 0.20 * ih);
        for (Line l : List.of(l1, l2)) { l.setStroke(Color.web("#2b2f36")); l.setStrokeWidth(2.5); }
        Circle head = new Circle(mx, my, 10, Color.web("#5c6370"));
        head.setStroke(c); head.setStrokeWidth(3);
        Line axis = new Line(mx, my, x, y);
        axis.getStrokeDashArray().addAll(5.0, 4.0);
        axis.setStroke(c); axis.setStrokeWidth(1.8);
        Label t = new Label("mic 0.5 m · 45°");
        t.setStyle("-fx-font-size: 11px; -fx-font-weight: bold; -fx-text-fill: " + hex(c) + ";");
        t.relocate(mx + 14 * dir - (dir < 0 ? 90 : 0), my + 0.10 * ih);
        overlay.getChildren().addAll(0, List.of(axis, stand, l1, l2, head, t));
    }

    /** Legend entries: label, colour. */
    public void legend(Object... pairs) {
        legend.getChildren().clear();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            Circle c = new Circle(6, (Color) pairs[i + 1]);
            c.setStroke(Color.web("#2a3046"));
            Label l = new Label((String) pairs[i]);
            l.getStyleClass().add("wn-car-legend");
            HBox e = new HBox(5, c, l);
            e.setAlignment(Pos.CENTER_LEFT);
            legend.getChildren().add(e);
        }
        Label h = new Label(hasPhoto() ? "drag = walk around · Shift + drag a point = correct it" : "");
        h.getStyleClass().add("wn-car-legend");
        h.setStyle("-fx-text-fill: #5a6075;");
        legend.getChildren().add(h);
    }

    static String hex(Color c) { return String.format("#%02x%02x%02x", (int) (c.getRed() * 255), (int) (c.getGreen() * 255), (int) (c.getBlue() * 255)); }

}
