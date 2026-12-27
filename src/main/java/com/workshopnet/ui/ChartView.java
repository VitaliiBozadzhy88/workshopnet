package com.workshopnet.ui;

import javafx.concurrent.Worker;
import javafx.scene.layout.StackPane;
import javafx.scene.paint.Color;
import javafx.scene.web.WebView;

/**
 * An Apache ECharts chart (the engine behind pyecharts) inside a WebView.
 * {@link #setOption(String)} takes an ECharts option object as JSON.
 */
public class ChartView extends StackPane {

    private final WebView web = new WebView();
    private boolean loaded;
    private String pending;

    public ChartView(double height) {
        web.setContextMenuEnabled(false);
        web.setPageFill(Color.TRANSPARENT);
        web.setPrefHeight(height);
        web.setMinHeight(height);
        setMinHeight(height);
        setPrefHeight(height);
        getChildren().add(web);
        web.getEngine().getLoadWorker().stateProperty().addListener((o, a, s) -> {
            if (s == Worker.State.SUCCEEDED) {
                loaded = true;
                if (pending != null) run(pending, 0);
            }
        });
        var url = ChartView.class.getResource("/web/chart.html");
        if (url != null) web.getEngine().load(url.toExternalForm());
    }

    public void setOption(String json) {
        if (json.equals(lastRendered)) return;
        pending = json;
        if (loaded) run(json, 0);
    }

    private String lastRendered;

    private void run(String json, int attempt) {
        try {
            Object ready = web.getEngine().executeScript("typeof render === 'function' && typeof echarts !== 'undefined'");
            if (!Boolean.TRUE.equals(ready)) {
                if (attempt < 20) {
                    javafx.animation.PauseTransition p = new javafx.animation.PauseTransition(javafx.util.Duration.millis(150));
                    p.setOnFinished(e -> { if (json.equals(pending)) run(json, attempt + 1); });
                    p.play();
                }
                return;
            }
            web.getEngine().executeScript("render(" + json + ")");
            lastRendered = json;
        } catch (Exception e) {
            System.err.println("Chart render failed: " + e.getMessage());
        }
    }

    /** Escapes a Java string for use inside a JSON string literal. */
    public static String js(String s) {
        if (s == null) return "\"\"";
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\"";
    }
}
