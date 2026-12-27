package com.workshopnet.oil;

import javafx.collections.ListChangeListener;
import javafx.collections.ObservableList;
import javafx.scene.control.SelectionModel;

/**
 * Keeps the technician's selected work order selected while the station refreshes its order list
 * from NETMAN (every 10 s and on DMS events). The order is matched by order number and position.
 */
public final class JobSelection {
    private JobSelection() { }

    public static void keep(SelectionModel<OilJob> sel, ObservableList<OilJob> items) {
        final String[] key = {null};
        final boolean[] restoring = {false};
        sel.selectedItemProperty().addListener((o, a, b) -> {
            if (restoring[0]) return;
            if (b != null) key[0] = b.orderNo() + "/" + b.position();
        });
        items.addListener((ListChangeListener<OilJob>) c -> {
            if (key[0] == null) return;
            for (int i = 0; i < items.size(); i++) {
                OilJob j = items.get(i);
                if (key[0].equals(j.orderNo() + "/" + j.position())) {
                    int idx = i;
                    restoring[0] = true;
                    try { sel.clearAndSelect(idx); } finally { restoring[0] = false; }
                    return;
                }
            }
        });
    }
}
