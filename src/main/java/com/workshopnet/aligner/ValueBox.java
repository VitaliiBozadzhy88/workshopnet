package com.workshopnet.aligner;

import javafx.geometry.Pos;
import javafx.scene.control.Label;

/** Coloured value cell (green = in spec, red = out of spec, gray = no data), WinAlign style. */
public class ValueBox extends Label {

    public enum State { OK, BAD, NONE, INFO }

    private State state;

    public ValueBox(double width) {
        getStyleClass().add("value-box");
        setAlignment(Pos.CENTER);
        setPrefWidth(width);
        setMinWidth(width);
        set("--", State.NONE);
    }

    public void set(String text, State s) {
        if (!text.equals(getText())) setText(text);
        if (s != state) {
            getStyleClass().removeAll("value-box-ok", "value-box-bad", "value-box-none", "value-box-info");
            getStyleClass().add(switch (s) {
                case OK -> "value-box-ok";
                case BAD -> "value-box-bad";
                case NONE -> "value-box-none";
                case INFO -> "value-box-info";
            });
            state = s;
        }
    }

    public void set(String text, boolean ok) {
        set(text, ok ? State.OK : State.BAD);
    }
}
