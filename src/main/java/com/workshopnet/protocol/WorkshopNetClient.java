package com.workshopnet.protocol;

import com.workshopnet.model.ConnectionConfig;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;

/**
 * HTTP client for communicating with Workshop-Net Network Manager.
 */
public class WorkshopNetClient {

    private final ConnectionConfig config;
    private final HttpClient httpClient;
    private boolean connected = false;

    public WorkshopNetClient(ConnectionConfig config) {
        this.config = config;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }

    /**
     * Send an XML request synchronously and return the XML response.
     */
    public String sendRequest(String xmlBody) throws Exception {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(config.getEndpointUrl()))
                .header("Content-Type", "application/xml; charset=UTF-8")
                .POST(HttpRequest.BodyPublishers.ofString(xmlBody))
                .timeout(Duration.ofSeconds(30))
                .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

        if (response.statusCode() >= 200 && response.statusCode() < 300) {
            connected = true;
            return response.body();
        } else {
            throw new RuntimeException("HTTP " + response.statusCode() + ": " + response.body());
        }
    }

    /**
     * Send an XML request asynchronously.
     */
    public CompletableFuture<String> sendRequestAsync(String xmlBody) {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(config.getEndpointUrl()))
                .header("Content-Type", "application/xml; charset=UTF-8")
                .POST(HttpRequest.BodyPublishers.ofString(xmlBody))
                .timeout(Duration.ofSeconds(30))
                .build();

        return httpClient.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                .thenApply(response -> {
                    if (response.statusCode() >= 200 && response.statusCode() < 300) {
                        connected = true;
                        return response.body();
                    } else {
                        throw new RuntimeException("HTTP " + response.statusCode());
                    }
                });
    }

    /**
     * Test connection to Network Manager.
     */
    public boolean testConnection() {
        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(config.getBaseUrl()))
                    .timeout(Duration.ofSeconds(5))
                    .GET()
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            connected = response.statusCode() < 500;
            return connected;
        } catch (Exception e) {
            connected = false;
            return false;
        }
    }

    public boolean isConnected() { return connected; }

    public ConnectionConfig getConfig() { return config; }
}
