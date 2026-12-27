package com.workshopnet.ui;

import com.workshopnet.model.Order;

/** Lets one page open another (e.g. the device map opens an order on the dashboard). */
public interface Navigator {
    void showOrder(String orderNo);
    void newOrderFor(Order vehicleTemplate);
    void showPage(String key);
}
