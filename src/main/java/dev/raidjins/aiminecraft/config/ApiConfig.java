package dev.raidjins.aiminecraft.config;

import dev.raidjins.aiminecraft.AiMinecraftClient;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

public final class ApiConfig {
    private static final Path CONFIG_FILE =
            FabricLoader.getInstance().getConfigDir().resolve("ai-minecraft.properties");
    private static volatile String apiKey = "";
    private static String baseUrl = "https://api.openai.com/v1";
    private static String model = "gpt-4o-mini";

    private ApiConfig() {
    }

    public static synchronized void load() {
        if (!Files.exists(CONFIG_FILE)) {
            return;
        }

        Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(CONFIG_FILE, StandardCharsets.UTF_8)) {
            properties.load(reader);
            baseUrl = properties.getProperty("baseUrl", baseUrl);
            model = properties.getProperty("model", model);
        } catch (IOException exception) {
            AiMinecraftClient.LOGGER.error("Could not read AI Minecraft configuration", exception);
        }
    }

    public static synchronized void save(String newBaseUrl, String newModel) throws IOException {
        baseUrl = newBaseUrl.trim();
        model = newModel.trim();

        Properties properties = new Properties();
        properties.setProperty("baseUrl", baseUrl);
        properties.setProperty("model", model);

        Files.createDirectories(CONFIG_FILE.getParent());
        try (Writer writer = Files.newBufferedWriter(CONFIG_FILE, StandardCharsets.UTF_8)) {
            properties.store(writer, "AI Minecraft settings. API keys are never stored here.");
        }
    }

    public static String getApiKey() {
        return apiKey;
    }

    public static void setApiKey(String newApiKey) {
        apiKey = newApiKey == null ? "" : newApiKey.trim();
    }

    public static String getBaseUrl() {
        return baseUrl;
    }

    public static String getModel() {
        return model;
    }
}
