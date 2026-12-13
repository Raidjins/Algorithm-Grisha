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
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

public final class AiApiClient {
    private static final HttpClient HTTP_CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    private AiApiClient() {
    }

    public static CompletableFuture<AiPlan> plan(String userCommand) {
        String systemPrompt = """
                Turn the user's Minecraft single-player request into an ordered JSON plan:
                {"steps":[{"action":"...","item":"..."}]}.
                Return 1 to 8 steps, in the order they must be performed. Decompose multi-part requests
                into steps. Include necessary material preparation and placement steps where needed:
                logs -> planks -> crafting table -> place crafting table -> sticks -> pickaxe.
                Allowed actions:
                - "gather_wood" (item must be "")
                - "gather_stone" (item must be "")
                - "open_inventory" (item must be "")
                - "craft" with item one of "planks", "sticks", "crafting_table", "wooden_pickaxe", "stone_pickaxe"
                - "place_block" with item one of "dirt", "cobblestone", "stone", "oak_planks", "spruce_planks",
                  "birch_planks", "jungle_planks", "acacia_planks", "dark_oak_planks", "crafting_table", "oak_log"
                - "go_to_structure" with item "crafting_table" or "village".
                For an action without an item, use an empty string. If the task is unsupported, return
                {"steps":[{"action":"unsupported","item":""}]}.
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
        if (!result.has("steps") || !result.get("steps").isJsonArray()) {
            return AiPlan.unsupported();
        }
        JsonArray stepsJson = result.getAsJsonArray("steps");
        if (stepsJson.size() == 0 || stepsJson.size() > 8) {
            return AiPlan.unsupported();
        }
        List<AiStep> steps = new ArrayList<>();
        for (var element : stepsJson) {
            if (!element.isJsonObject()) {
                return AiPlan.unsupported();
            }
            JsonObject step = element.getAsJsonObject();
            if (!step.has("action") || !step.get("action").isJsonPrimitive()
                    || !step.getAsJsonPrimitive("action").isString()
                    || !step.has("item") || !step.get("item").isJsonPrimitive()
                    || !step.getAsJsonPrimitive("item").isString()) {
                return AiPlan.unsupported();
            }
            String action = step.get("action").getAsString();
            String item = step.get("item").getAsString();
            if (!isValidStep(action, item)) {
                return AiPlan.unsupported();
            }
            steps.add(new AiStep(action, item));
        }
        return new AiPlan(List.copyOf(steps));
    }

    private static boolean isValidStep(String action, String item) {
        return switch (action) {
            case "gather_wood", "gather_stone", "open_inventory", "unsupported" -> item.isEmpty();
            case "craft" -> List.of(
                    "planks", "sticks", "crafting_table", "wooden_pickaxe", "stone_pickaxe").contains(item);
            case "place_block" -> List.of(
                    "dirt", "cobblestone", "stone", "oak_planks", "spruce_planks",
                    "birch_planks", "jungle_planks", "acacia_planks", "dark_oak_planks",
                    "crafting_table", "oak_log").contains(item);
            case "go_to_structure" -> List.of("crafting_table", "village").contains(item);
            default -> false;
        };
    }

    public record AiPlan(List<AiStep> steps) {
        private static AiPlan unsupported() {
            return new AiPlan(List.of(new AiStep("unsupported", "")));
        }
    }
}
