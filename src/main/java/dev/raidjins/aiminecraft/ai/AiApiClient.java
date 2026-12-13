package dev.raidjins.aiminecraft.ai;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.raidjins.aiminecraft.config.ApiConfig;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;

public final class AiApiClient {
    private static final HttpClient HTTP_CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    private AiApiClient() {
    }

    public static CompletableFuture<AiPlan> plan(String userCommand) {
        String systemPrompt = """
                Classify a Minecraft single-player task and return only JSON with string fields "action" and "item".
                Allowed actions: "gather_wood", "gather_stone", "open_inventory", "craft", "place_block", "unsupported".
                Use "gather_wood" for collecting a tree log; "gather_stone" for mining stone or deepslate.
                Use "open_inventory" only when asked to open the inventory.
                For crafting, use action "craft" and item exactly one of:
                "planks", "sticks", "crafting_table", "wooden_pickaxe", "stone_pickaxe".
                For placing a block, use action "place_block" and item exactly one of:
                "dirt", "cobblestone", "stone", "oak_planks", "spruce_planks",
                "birch_planks", "jungle_planks", "acacia_planks", "dark_oak_planks",
                "crafting_table", "oak_log".
                For actions other than "craft", set item to an empty string.
                Never return code, commands, explanations, or instructions.
                """;
        return request(systemPrompt, userCommand).thenApply(AiApiClient::parsePlan);
    }

    public static CompletableFuture<Void> testConnection(String baseUrl, String model, String apiKey) {
        return request(baseUrl, model, apiKey, "Reply with the single word OK.", "OK")
                .thenApply(ignored -> null);
    }

    private static CompletableFuture<JsonObject> request(String systemPrompt, String userPrompt) {
        return request(ApiConfig.getBaseUrl(), ApiConfig.getModel(), ApiConfig.getApiKey(),
                systemPrompt, userPrompt);
    }

    private static CompletableFuture<JsonObject> request(
            String baseUrl, String model, String apiKey, String systemPrompt, String userPrompt) {
        if (apiKey == null || apiKey.isBlank()) {
            return CompletableFuture.failedFuture(new IllegalStateException("API key is missing"));
        }

        final URI uri;
        try {
            String normalizedBase = baseUrl.trim().replaceAll("/+$", "");
            if (!normalizedBase.startsWith("https://")) {
                return CompletableFuture.failedFuture(
                        new IllegalArgumentException("The API endpoint must use HTTPS"));
            }
            String endpoint = normalizedBase.endsWith("/chat/completions")
                    ? normalizedBase
                    : normalizedBase + "/chat/completions";
            uri = URI.create(endpoint);
            if (uri.getHost() == null) {
                throw new IllegalArgumentException("Invalid API endpoint");
            }
        } catch (RuntimeException exception) {
            return CompletableFuture.failedFuture(exception);
        }

        JsonObject body = new JsonObject();
        body.addProperty("model", model);
        JsonArray messages = new JsonArray();
        messages.add(message("system", systemPrompt));
        messages.add(message("user", userPrompt));
        body.add("messages", messages);

        HttpRequest.Builder requestBuilder = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofSeconds(30))
                .header("Authorization", "Bearer " + apiKey)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString()));
        if ("openrouter.ai".equalsIgnoreCase(uri.getHost())) {
            requestBuilder.header("X-OpenRouter-Title", "AI Minecraft");
        }

        return HTTP_CLIENT.sendAsync(requestBuilder.build(), HttpResponse.BodyHandlers.ofString())
                .thenApply(response -> {
                    if (response.statusCode() < 200 || response.statusCode() >= 300) {
                        throw new IllegalStateException("AI API returned HTTP " + response.statusCode());
                    }
                    return JsonParser.parseString(response.body()).getAsJsonObject();
                });
    }

    private static JsonObject message(String role, String content) {
        JsonObject message = new JsonObject();
        message.addProperty("role", role);
        message.addProperty("content", content);
        return message;
    }

    private static AiPlan parsePlan(JsonObject response) {
        String content = response.getAsJsonArray("choices")
                .get(0).getAsJsonObject()
                .getAsJsonObject("message")
                .get("content").getAsString();
        JsonObject result = JsonParser.parseString(content.trim()).getAsJsonObject();
        String action = result.get("action").getAsString();
        String item = result.has("item") && result.get("item").isJsonPrimitive()
                ? result.get("item").getAsString()
                : "";
        boolean valid = switch (action) {
            case "gather_wood", "gather_stone", "open_inventory", "unsupported" -> true;
            case "craft" -> switch (item) {
                case "planks", "sticks", "crafting_table", "wooden_pickaxe", "stone_pickaxe" -> true;
                default -> false;
            };
            case "place_block" -> switch (item) {
                case "dirt", "cobblestone", "stone", "oak_planks", "spruce_planks",
                        "birch_planks", "jungle_planks", "acacia_planks", "dark_oak_planks",
                        "crafting_table", "oak_log" -> true;
                default -> false;
            };
            default -> false;
        };
        return valid ? new AiPlan(action, item) : new AiPlan("unsupported", "");
    }

    public record AiPlan(String action, String item) {
    }
}
