package com.workshopnet.ui.controllers;

import com.workshopnet.model.Dossier;
import com.workshopnet.ui.*;
import javafx.application.Platform;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.layout.VBox;

/** Order / vehicle dossier in a modal: opens at once with a preloader, then shows everything NETMAN knows. */
public final class OrderDossierDialog {

    private OrderDossierDialog() { }

    public static void showOrder(String orderNo, LiveData live, Notifier notifier) {
        open(orderNo, null, live, notifier);
    }

    public static void showVehicle(String vin, LiveData live, Notifier notifier) {
        open(null, vin, live, notifier);
    }

    private static void open(String orderNo, String vin, LiveData live, Notifier notifier) {
        Modal m = new Modal(orderNo != null ? "Order " + orderNo : "Vehicle " + vin, 1360, 940);
        m.show();
        load(m, orderNo, vin, live, notifier);
    }

    private static void load(Modal m, String orderNo, String vin, LiveData live, Notifier notifier) {
        m.loading(orderNo != null ? "Loading order " + orderNo + ", vehicle, customer and history…" : "Loading vehicle " + vin + "…");
        live.track(live.service().fetchDossier(orderNo, vin)).whenComplete((d, ex) -> Platform.runLater(() -> {
            if (ex != null || d == null) {
                Button retry = new Button("Retry");
                retry.getStyleClass().add("accent");
                retry.setOnAction(e -> load(m, orderNo, vin, live, notifier));
                VBox box = new VBox(12, Ui.title("Could not load the dossier"),
                        Ui.muted(ex != null ? rootMessage(ex) : "No data returned"), retry);
                box.setAlignment(Pos.CENTER);
                m.content(box);
                return;
            }
            DossierView view = new DossierView(live, notifier,
                    no -> showOrder(no, live, notifier),
                    () -> load(m, orderNo, vin, live, notifier));
            m.stage().setTitle(title(d, orderNo));
            m.content(view.build(d, orderNo != null));
        }));
    }

    private static String title(Dossier d, String orderNo) {
        String veh = Ui.nz(d.v("make")) + " " + Ui.nz(d.v("variant") != null ? d.v("variant") : d.v("model"));
        return (orderNo != null ? "Order " + orderNo + " · " : "") + veh.trim() + (d.v("license_plate") != null ? " · " + d.v("license_plate") : "");
    }

    private static String rootMessage(Throwable t) {
        while (t.getCause() != null) t = t.getCause();
        return t.getMessage() == null ? t.toString() : t.getMessage();
    }
}
