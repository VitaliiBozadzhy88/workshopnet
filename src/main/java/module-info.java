module com.workshopnet {
    requires javafx.controls;
    requires javafx.fxml;
    requires javafx.graphics;
    requires javafx.web;
    requires atlantafx.base;
    requires java.sql;
    requires java.net.http;
    requires java.xml;
    requires java.prefs;
    requires jdk.httpserver;

    opens com.workshopnet to javafx.fxml;
    opens com.workshopnet.ui to javafx.fxml;
    opens com.workshopnet.ui.controllers to javafx.fxml;
    opens com.workshopnet.model to javafx.base;

    exports com.workshopnet;
    exports com.workshopnet.model;
    exports com.workshopnet.protocol;
    exports com.workshopnet.service;
    exports com.workshopnet.server;
    exports com.workshopnet.ui;
    exports com.workshopnet.ui.controllers;
    exports com.workshopnet.db;
    exports com.workshopnet.alignment;
    exports com.workshopnet.equipment;
    exports com.workshopnet.aligner;
    exports com.workshopnet.oil;
    exports com.workshopnet.brake;
    exports com.workshopnet.emission;
    exports com.workshopnet.suspension;
    exports com.workshopnet.sideslip;
    exports com.workshopnet.headlight;
    exports com.workshopnet.balancer;
    exports com.workshopnet.diag;
    exports com.workshopnet.ac;
    exports com.workshopnet.atf;
    exports com.workshopnet.dyno;
    exports com.workshopnet.noise;
    exports com.workshopnet.tpms;
    exports com.workshopnet.coating;
    exports com.workshopnet.inspection;
    exports com.workshopnet.wn;
}
