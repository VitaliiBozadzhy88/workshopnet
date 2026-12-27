package com.workshopnet.aligner;

import javafx.scene.Node;

/** A screen that can be shown in the centre area of the aligner. */
public interface AlignerView {
    Node node();

    /** Called ~30 times per second to refresh live values. */
    void refresh(long now);
}
