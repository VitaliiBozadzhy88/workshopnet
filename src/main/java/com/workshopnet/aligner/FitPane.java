package com.workshopnet.aligner;

import javafx.scene.layout.Pane;
import javafx.scene.layout.Region;
import javafx.scene.shape.Rectangle;
import javafx.scene.transform.Scale;

/**
 * Hosts a fixed-size design canvas (laid out in design pixels) and scales it uniformly
 * to the available space, centred. Keeps every overlay exactly where the design puts it.
 */
public class FitPane extends Region {
    private final Pane content;
    private final double designW;
    private final double designH;
    private final Scale scale = new Scale(1, 1, 0, 0);

    public FitPane(Pane content, double designW, double designH) {
        this.content = content;
        this.designW = designW;
        this.designH = designH;
        content.setMinSize(designW, designH);
        content.setPrefSize(designW, designH);
        content.setMaxSize(designW, designH);
        content.setClip(new Rectangle(designW, designH));
        content.getTransforms().add(scale);
        getChildren().add(content);
        getStyleClass().add("fit-pane");
    }

    public Pane getContent() { return content; }

    @Override
    protected void layoutChildren() {
        double w = getWidth(), h = getHeight();
        double s = Math.min(w / designW, h / designH);
        if (s <= 0) return;
        scale.setX(s);
        scale.setY(s);
        content.resizeRelocate(Math.round((w - designW * s) / 2), Math.round((h - designH * s) / 2), designW, designH);
    }

    @Override protected double computeMinWidth(double h) { return 100; }
    @Override protected double computeMinHeight(double w) { return 80; }
    @Override protected double computePrefWidth(double h) { return designW; }
    @Override protected double computePrefHeight(double w) { return designH; }
}
