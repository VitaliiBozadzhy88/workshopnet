package com.workshopnet.aligner;

import javafx.scene.image.Image;
import javafx.scene.image.ImageView;

import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

/** Loads and caches images from /images/aligner/. */
public final class Assets {
    private static final Map<String, Image> CACHE = new HashMap<>();

    private Assets() {}

    public static Image img(String name) {
        return CACHE.computeIfAbsent(name, n -> {
            try (InputStream in = Assets.class.getResourceAsStream("/images/aligner/" + n)) {
                if (in == null) {
                    System.err.println("Missing image: " + n);
                    return null;
                }
                return new Image(in);
            } catch (Exception e) {
                System.err.println("Failed to load image " + n + ": " + e.getMessage());
                return null;
            }
        });
    }

    public static ImageView view(String name, double w, double h) {
        ImageView iv = new ImageView(img(name));
        iv.setFitWidth(w);
        iv.setFitHeight(h);
        iv.setPreserveRatio(true);
        iv.setSmooth(true);
        return iv;
    }
}
