package com.workshopnet.aligner;

import javafx.animation.FadeTransition;
import javafx.animation.PauseTransition;
import javafx.animation.ScaleTransition;
import javafx.geometry.Pos;
import javafx.scene.Cursor;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.effect.DropShadow;
import javafx.scene.image.ImageView;
import javafx.scene.layout.Pane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.Rectangle;
import javafx.util.Duration;

/**
 * "Vehicle View" — the main WinAlign-style screen.
 * Laid out on a 1311 x 737 design canvas (the centre area of main_alignment_screen.png):
 * the suspension picture, live Camber / Caster / Toe values beside each wheel with an
 * edit / lock icon, the thrust angle, and the ExpressAlign® Procedure panel.
 */
public class VehicleView implements AlignerView {

    public static final double W = 1311;
    public static final double H = 737;

    static final Color RED = Color.web("#ff1d1d");
    static final Color GREEN = Color.web("#2df52a");
    static final Color GRAY = Color.web("#d8d8d8");

    // Row centre Y for front (camber, caster, toe) and rear (camber, toe)
    private static final double[] FRONT_ROWS = {62, 117, 174};
    private static final double[] REAR_ROWS = {622, 677};

    private final AlignerController ctl;
    private final FitPane fit;
    private final Pane canvas = new Pane();

    private final Label[][] values = new Label[4][3];
    private final ImageView[][] icons = new ImageView[4][3];
    private final Rectangle[][] highlights = new Rectangle[4][3];
    private final String[][] lastText = new String[4][3];
    private final Label thrustValue = new Label();
    private final Label banner = new Label();
    private final VBox procedurePanel = new VBox();
    private final Button[] procedureButtons = new Button[ProcedureStep.PANEL.length];
    private ProcedureStep lastStep;

    public VehicleView(AlignerController ctl) {
        this.ctl = ctl;
        canvas.getStyleClass().add("vehicle-canvas");
        ImageView bg = new ImageView(Assets.img("center_vehicle.png"));
        bg.setFitWidth(W);
        bg.setFitHeight(H);
        canvas.getChildren().add(bg);

        DropShadow shadow = new DropShadow(6, 1.5, 1.5, Color.rgb(0, 0, 0, 0.55));

        for (int w = 0; w < 4; w++) {
            for (int a = 0; a < 3; a++) {
                if (w >= 2 && a == WheelSensor.CASTER) continue;
                double rowY = w < 2 ? FRONT_ROWS[a] : REAR_ROWS[a == WheelSensor.TOE ? 1 : 0];
                double textX, iconX;
                Pos align;
                switch (w) {
                    case 0 -> { textX = 6; iconX = 214; align = Pos.CENTER_RIGHT; }      // FL: text, icon
                    case 1 -> { textX = 924; iconX = 896; align = Pos.CENTER_LEFT; }     // FR: icon, text
                    case 2 -> { textX = 205; iconX = 414; align = Pos.CENTER_RIGHT; }    // RL
                    default -> { textX = 602; iconX = 807; align = Pos.CENTER_RIGHT; }   // RR
                }
                Rectangle hl = new Rectangle(Math.min(textX, iconX) - 6, rowY - 30, 242, 60);
                hl.setArcWidth(14);
                hl.setArcHeight(14);
                hl.setFill(Color.rgb(255, 235, 59, 0.22));
                hl.setStroke(Color.web("#ffeb3b"));
                hl.setStrokeWidth(3);
                hl.setVisible(false);
                hl.setMouseTransparent(true);
                highlights[w][a] = hl;

                Label v = new Label("--");
                v.getStyleClass().add("vv-value");
                v.setAlignment(align);
                v.setPrefSize(204, 56);
                v.setLayoutX(textX);
                v.setLayoutY(rowY - 28);
                v.setEffect(shadow);
                v.setTextFill(GRAY);
                v.setCursor(Cursor.HAND);
                values[w][a] = v;

                ImageView ic = new ImageView(Assets.img("icon_edit.png"));
                ic.setFitWidth(27);
                ic.setFitHeight(26);
                ic.setLayoutX(iconX);
                ic.setLayoutY(rowY - 13);
                ic.setCursor(Cursor.HAND);
                icons[w][a] = ic;

                final int fw = w, fa = a;
                v.setOnMouseClicked(e -> ctl.selectAngle(fw, fa));
                ic.setOnMouseClicked(e -> ctl.selectAngle(fw, fa));
                canvas.getChildren().addAll(hl, v, ic);
            }
        }

        thrustValue.getStyleClass().add("vv-value");
        thrustValue.setAlignment(Pos.CENTER);
        thrustValue.setPrefSize(220, 56);
        thrustValue.setLayoutX(458);
        thrustValue.setLayoutY(514 - 28);
        thrustValue.setEffect(shadow);
        thrustValue.setTextFill(GRAY);
        canvas.getChildren().add(thrustValue);

        buildProcedurePanel();

        banner.getStyleClass().add("vv-banner");
        banner.setAlignment(Pos.CENTER);
        banner.setPrefSize(560, 74);
        banner.setLayoutX(W / 2 - 280 - 90);
        banner.setLayoutY(420);
        banner.setVisible(false);
        banner.setMouseTransparent(true);
        canvas.getChildren().add(banner);

        fit = new FitPane(canvas, W, H);
        fit.getStyleClass().add("vehicle-fit");
    }

    private void buildProcedurePanel() {
        procedurePanel.getStyleClass().add("procedure-panel");
        procedurePanel.setLayoutX(1006);
        procedurePanel.setLayoutY(200);
        procedurePanel.setPrefWidth(302);
        Label title = new Label("ExpressAlign® Procedure");
        title.getStyleClass().add("procedure-title");
        title.setMaxWidth(Double.MAX_VALUE);
        procedurePanel.getChildren().add(title);
        for (int i = 0; i < ProcedureStep.PANEL.length; i++) {
            ProcedureStep s = ProcedureStep.PANEL[i];
            Button b = new Button(s.panelLabel);
            b.setId("procedure-" + s.name().toLowerCase().replace('_', '-'));
            b.getStyleClass().add("procedure-item");
            b.setMaxWidth(Double.MAX_VALUE);
            b.setAlignment(Pos.CENTER_LEFT);
            b.setFocusTraversable(false);
            b.setOnAction(e -> ctl.procedureClicked(s));
            procedureButtons[i] = b;
            procedurePanel.getChildren().add(b);
        }
        canvas.getChildren().add(procedurePanel);
    }

    /** Shows a short banner in the middle of the picture (e.g. "ALL IN SPEC"). */
    public void showBanner(String text, boolean good) {
        banner.setText(text);
        banner.getStyleClass().removeAll("vv-banner-good", "vv-banner-info");
        banner.getStyleClass().add(good ? "vv-banner-good" : "vv-banner-info");
        banner.setVisible(true);
        banner.setOpacity(0);
        FadeTransition in = new FadeTransition(Duration.millis(250), banner);
        in.setToValue(1);
        PauseTransition hold = new PauseTransition(Duration.millis(1800));
        FadeTransition out = new FadeTransition(Duration.millis(400), banner);
        out.setToValue(0);
        out.setOnFinished(e -> banner.setVisible(false));
        in.setOnFinished(e -> hold.play());
        hold.setOnFinished(e -> out.play());
        in.play();
    }

    /** Short "pop" when an angle locks into spec. */
    public void flash(int wheel, int angle) {
        Label l = values[wheel][angle];
        if (l == null) return;
        ScaleTransition st = new ScaleTransition(Duration.millis(160), l);
        st.setFromX(1); st.setFromY(1);
        st.setToX(1.25); st.setToY(1.25);
        st.setAutoReverse(true);
        st.setCycleCount(2);
        st.play();
    }

    @Override
    public Node node() { return fit; }

    @Override
    public void refresh(long now) {
        AlignmentSession s = ctl.session();
        boolean show = s.isLoaded() && s.isMeasured();
        int[] active = ctl.activeTarget();
        ProcedureStep step = ctl.step();
        double pulse = 0.55 + 0.45 * Math.abs(Math.sin(now / 260_000_000.0));

        for (int w = 0; w < 4; w++) {
            WheelSensor ws = s.sensors[w];
            for (int a = 0; a < 3; a++) {
                Label l = values[w][a];
                if (l == null) continue;
                String text = show ? AlignmentSession.fmt(a, ws.get(a)) : "--";
                if (!text.equals(lastText[w][a])) {
                    l.setText(text);
                    lastText[w][a] = text;
                }
                l.setTextFill(!show ? GRAY : ws.isInSpec(a) ? GREEN : RED);

                boolean inStep = show && step.isAdjust() && containsTarget(step, w, a);
                boolean locked = inStep && ws.isLocked(a);
                icons[w][a].setImage(Assets.img(locked ? "check_ok.png" : "icon_edit.png"));
                icons[w][a].setOpacity(show ? 1 : 0.5);

                boolean isActive = active != null && active[0] == w && active[1] == a;
                highlights[w][a].setVisible(isActive || (inStep && !locked));
                if (isActive) {
                    highlights[w][a].setOpacity(pulse);
                    highlights[w][a].setStroke(Color.web("#ffeb3b"));
                    highlights[w][a].setStrokeWidth(3);
                } else if (inStep) {
                    highlights[w][a].setOpacity(0.55);
                    highlights[w][a].setStroke(Color.rgb(255, 255, 255, 0.6));
                    highlights[w][a].setStrokeWidth(1.5);
                }
            }
        }

        thrustValue.setText(show ? AlignmentSession.fmt2(s.thrustAngle()) : "--");
        thrustValue.setTextFill(!show ? GRAY : s.thrustInSpec() ? GREEN : RED);

        if (step != lastStep) {
            updateProcedurePanel(step);
            lastStep = step;
        }
    }

    private void updateProcedurePanel(ProcedureStep step) {
        for (int i = 0; i < procedureButtons.length; i++) {
            ProcedureStep ps = ProcedureStep.PANEL[i];
            Button b = procedureButtons[i];
            b.getStyleClass().removeAll("procedure-item-active", "procedure-item-done", "procedure-item-next");
            if (ps == step) b.getStyleClass().add("procedure-item-active");
            else if (step.ordinal() > ps.ordinal() && step.ordinal() >= ProcedureStep.ADJUST_REAR.ordinal())
                b.getStyleClass().add("procedure-item-done");
            else if (step.next() == ps) b.getStyleClass().add("procedure-item-next");
        }
    }

    static boolean containsTarget(ProcedureStep step, int w, int a) {
        for (int[] t : step.targets) if (t[0] == w && t[1] == a) return true;
        return false;
    }
}
