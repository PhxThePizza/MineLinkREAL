package com.github.copilot.wstunnel;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.api.ClientModInitializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;

public final class WSTunnelClient implements ClientModInitializer {
    public static final Logger LOGGER = LoggerFactory.getLogger("WSTunnel");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    public static Config config = new Config();

    @Override
    public void onInitializeClient() {
        try {
            config = loadConfig();
            WSTunnelRouter.initialize(config);
            LOGGER.info("WSTunnel initialized; gateway: {}", redactUrl(config.gatewayUrl));
        } catch (Exception error) {
            LOGGER.error("WSTunnel configuration failed", error);
            config = new Config();
        }
    }

    private static Config loadConfig() throws Exception {
        Path path = net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir().resolve("wstunnel.json");
        if (!Files.exists(path)) {
            Files.createDirectories(path.getParent());
            Files.writeString(path, GSON.toJson(new Config()));
        }
        Config loaded = GSON.fromJson(Files.readString(path), Config.class);
        return loaded == null ? new Config() : loaded;
    }

    private static String redactUrl(String url) {
        return url == null ? "" : url.replaceAll("(?i)(token|password|secret)=[^& ]*", "$1=<redacted>");
    }

    public static final class Config {
        public String gatewayUrl = "";
        public int connectionTimeoutSeconds = 15;
        public String authenticationToken = "";
        public String logging = "INFO";
        public int maxBufferedBytes = 4194304;
    }
}
