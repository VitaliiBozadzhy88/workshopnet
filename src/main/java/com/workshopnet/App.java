package com.workshopnet;

import atlantafx.base.theme.NordDark;
import com.workshopnet.db.DatabaseManager;
import com.workshopnet.model.ConnectionConfig;
import com.workshopnet.server.NetworkManager;
import com.workshopnet.service.WorkshopNetService;
import com.workshopnet.ui.MainWindow;
import javafx.application.Application;
import javafx.scene.Scene;
import javafx.stage.Stage;

public class App extends Application {

    private DatabaseManager db;
    private WorkshopNetService service;
    private NetworkManager netman;
    private MainWindow mainWindow;

    @Override
    public void start(Stage primaryStage) {
        com.workshopnet.Demo.install();
        Application.setUserAgentStylesheet(new NordDark().getUserAgentStylesheet());

        // Start embedded Network Manager (NETMAN) on port 8181
        // (skipped if standalone NETMAN is already running)
        int netmanPort = 8181;
        try (java.net.Socket testSocket = new java.net.Socket()) {
            testSocket.connect(new java.net.InetSocketAddress("localhost", netmanPort), 500);
            System.out.println("NETMAN already running on port " + netmanPort + " — using external");
        } catch (Exception notRunning) {
            try {
                netman = new NetworkManager(netmanPort);
                netman.start();
                System.out.println("Embedded NETMAN started on port " + netmanPort);
            } catch (Exception e) {
                System.err.println("Failed to start embedded NETMAN: " + e.getMessage());
            }
        }

        db = new DatabaseManager();
        try {
            db.initialize();
        } catch (Exception e) {
            System.err.println("Failed to initialize database: " + e.getMessage());
        }

        ConnectionConfig config = new ConnectionConfig();
        config.setNetmanHost("localhost");
        config.setNetmanPort(netmanPort);
        service = new WorkshopNetService(config, db);
        try {
            service.loadConnectionConfig();
        } catch (Exception ignored) {}

        mainWindow = new MainWindow(service);

        Scene scene = new Scene(mainWindow.getRoot(), 1440, 900);
        scene.getStylesheets().add(getClass().getResource("/css/app.css").toExternalForm());

        primaryStage.setTitle("WorkshopNet Manager v1.1 — DMS for Auto Workshops");
        primaryStage.setScene(scene);
        primaryStage.setMinWidth(1200);
        primaryStage.setMinHeight(700);
        primaryStage.show();
    }

    @Override
    public void stop() {
        if (mainWindow != null) mainWindow.shutdown();
        if (netman != null) netman.stop();
        if (db != null) db.close();
    }

    public static void main(String[] args) {
        launch(args);
    }
}
