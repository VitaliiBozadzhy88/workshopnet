package com.workshopnet.ui.controllers;

import com.workshopnet.model.ConnectionConfig;
import com.workshopnet.service.WorkshopNetService;
import com.workshopnet.ui.Notifier;
import com.workshopnet.ui.Ui;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.scene.shape.Circle;

import java.util.*;

public class SettingsController {

    private final WorkshopNetService service;
    private final Notifier notifier;
    private final Runnable reconnect;
    private final VBox view = new VBox(15);
    private final Map<String, CheckBox> flags = new LinkedHashMap<>();

    public SettingsController(WorkshopNetService service, Notifier notifier, Runnable reconnect) {
        this.service = service;
        this.notifier = notifier;
        this.reconnect = reconnect;
        build();
    }

    private void build() {
        view.setPadding(new Insets(5));
        ConnectionConfig cfg = service.getConfig();

        TextField host = new TextField(cfg.getNetmanHost());
        host.setPromptText("IP or hostname");
        TextField port = new TextField(String.valueOf(cfg.getNetmanPort()));
        port.setPrefWidth(90);
        port.setMaxWidth(90);
        TextField endpoint = new TextField(cfg.getEndpointPath());
        Button test = new Button("Test Connection");
        Circle dot = new Circle(6, Color.GRAY);
        Label testLabel = new Label();
        test.setOnAction(e -> {
            apply(cfg, host, port, endpoint);
            test.setDisable(true);
            testLabel.setText("Testing...");
            new Thread(() -> {
                boolean ok = service.testConnection();
                javafx.application.Platform.runLater(() -> {
                    dot.setFill(ok ? Color.LIMEGREEN : Color.RED);
                    testLabel.setText(ok ? "Connected!" : "Connection failed");
                    test.setDisable(false);
                });
            }).start();
        });
        HBox testBox = new HBox(10, test, dot, testLabel);
        testBox.setAlignment(Pos.CENTER_LEFT);
        TitledPane conn = section("Network Manager Connection", grid(
                new String[]{"Host:", "Port:", "Endpoint Path:", ""}, host, port, endpoint, testBox));

        TextField fallback = new TextField(service.getSetting("fallback_refresh", "30"));
        fallback.setPrefWidth(70);
        fallback.setMaxWidth(70);
        HBox fb = new HBox(8, fallback, Ui.muted("seconds, if the event stream is lost"));
        fb.setAlignment(Pos.CENTER_LEFT);
        TitledPane liveP = section("Live Updates", grid(new String[]{"Event stream:", "Fallback refresh:", "Connect on start:"},
                flag("event_stream", true, "Receive NETMAN events instantly (orders, stations, results)"), fb,
                flag("connect_on_start", true, "Connect automatically when the program starts")));

        TitledPane notif = section("Notifications", grid(
                new String[]{"Taken into work:", "Result stored:", "Result Not OK:", "", "Equipment online/offline:"},
                flag("notify_claimed", true, "Show a notification"),
                flag("notify_result", true, "Show a notification for OK results"),
                flag("notify_not_ok", true, "Show a notification"),
                flag("not_ok_sticky", true, "Keep Not OK notifications until closed"),
                flag("notify_offline", true, "Show a notification")));

        TextField dloc = new TextField(cfg.getDLoc());
        TextField country = new TextField(cfg.getCountryCode());
        TextField brand = new TextField(cfg.getBrandId());
        TextField dealer = new TextField(cfg.getDealer());
        TextField svc = new TextField(cfg.getServiceName());
        TitledPane identity = section("Workshop Identity", grid(
                new String[]{"DLoc (Location ID):", "Country Code:", "Brand ID:", "Dealer Code:", "Service Name:"},
                dloc, country, brand, dealer, svc));

        Map<String, TextField> report = new LinkedHashMap<>();
        String[][] rf = {{"workshop_name", "Workshop name:", "WorkshopNet Service Center"}, {"workshop_address", "Address:", "Industrivej 12, 2600 Glostrup"},
                {"workshop_phone", "Phone:", "+45 43 00 00 00"}, {"master_technician", "Master technician:", "Master technician"},
                {"advisor_name", "Service advisor (comments):", cfg.getDLoc()}};
        for (String[] f : rf) {
            TextField t = new TextField(service.getSetting(f[0], f[2]));
            report.put(f[0], t);
        }
        TitledPane reportP = section("Reports & Signature", grid(
                Arrays.stream(rf).map(f -> f[1]).toArray(String[]::new), report.values().toArray(new Node[0])));

        Button save = new Button("Save Settings");
        save.getStyleClass().add("accent");
        save.setOnAction(e -> {
            try {
                apply(cfg, host, port, endpoint);
                cfg.setDLoc(dloc.getText().trim());
                cfg.setCountryCode(country.getText().trim());
                cfg.setBrandId(brand.getText().trim());
                cfg.setDealer(dealer.getText().trim());
                cfg.setServiceName(svc.getText().trim());
                service.saveConnectionConfig();
                flags.forEach((k, cb) -> service.putSetting(k, String.valueOf(cb.isSelected())));
                report.forEach((k, t) -> service.putSetting(k, t.getText().trim()));
                service.putSetting("fallback_refresh", fallback.getText().trim().matches("\\d+") ? fallback.getText().trim() : "30");
                notifier.success("Settings saved", "Connection: " + cfg.getEndpointUrl());
                reconnect.run();
            } catch (Exception ex) {
                notifier.error("Settings not saved", ex.getMessage());
            }
        });
        HBox saveBox = new HBox(save);
        saveBox.setAlignment(Pos.CENTER_RIGHT);

        VBox about = new VBox(5, new Label("WorkshopNet Manager v2.7.2"), new Label("DMS for Workshop-Net compatible auto workshops"),
                new Label("Protocol: XMLMSG DTD 1.4.0.0 / WorkshopOrder 1.4.1.0"), new Label("Live updates: NETMAN GetEvents (long polling)"),
                new Label("Charts: Apache ECharts"), new Label("Workshop-Net is powered by EGEA Network"));
        about.setPadding(new Insets(15));
        TitledPane aboutP = new TitledPane("About", about);
        aboutP.setExpanded(false);

        HBox cols = new HBox(15, new VBox(15, conn, liveP, identity), new VBox(15, reportP, notif, aboutP));
        ((VBox) cols.getChildren().get(0)).setPrefWidth(620);
        ((VBox) cols.getChildren().get(1)).setPrefWidth(480);
        HBox.setHgrow(cols.getChildren().get(0), Priority.ALWAYS);
        view.getChildren().addAll(Ui.title("Settings"), cols, saveBox);
    }

    private static void apply(ConnectionConfig cfg, TextField host, TextField port, TextField endpoint) {
        cfg.setNetmanHost(host.getText().trim());
        try { cfg.setNetmanPort(Integer.parseInt(port.getText().trim())); } catch (NumberFormatException ignored) { }
        cfg.setEndpointPath(endpoint.getText().trim());
    }

    private CheckBox flag(String key, boolean def, String text) {
        CheckBox cb = new CheckBox(text);
        cb.setSelected(service.getFlag(key, def));
        flags.put(key, cb);
        return cb;
    }

    private static TitledPane section(String title, Node content) {
        TitledPane tp = new TitledPane(title, content);
        tp.setExpanded(true);
        return tp;
    }

    private static GridPane grid(String[] labels, Node... fields) {
        GridPane g = new GridPane();
        g.setHgap(15);
        g.setVgap(10);
        g.setPadding(new Insets(15));
        g.getColumnConstraints().addAll(new ColumnConstraints(170), new ColumnConstraints());
        for (int i = 0; i < labels.length; i++) {
            g.add(new Label(labels[i]), 0, i);
            g.add(fields[i], 1, i);
        }
        return g;
    }

    public Node getView() { return view; }
}
