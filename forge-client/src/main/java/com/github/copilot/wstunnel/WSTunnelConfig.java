package com.github.copilot.wstunnel;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

public final class WSTunnelConfig {
    public String gatewayUrl = "";
    public String authenticationToken = "";
    public int connectionTimeoutSeconds = 15;
    public int maxBufferedBytes = 4194304;

    public static WSTunnelConfig load(Path path) throws Exception {
        Gson gson = new GsonBuilder().setPrettyPrinting().create();
        if (Files.notExists(path)) {
            WSTunnelConfig defaults = new WSTunnelConfig();
            Files.createDirectories(path.getParent());
            try (Writer writer = Files.newBufferedWriter(path, StandardCharsets.UTF_8)) {
                gson.toJson(defaults, writer);
            }
            throw new IllegalStateException("Created missing config at " + path + "; set gatewayUrl and restart Minecraft");
        }
        try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            WSTunnelConfig config = gson.fromJson(reader, WSTunnelConfig.class);
            return config == null ? new WSTunnelConfig() : config;
        }
    }

    public static String redactGateway(String url) {
        if (url == null || url.isBlank()) return "<disabled>";
        return url;
    }
}
