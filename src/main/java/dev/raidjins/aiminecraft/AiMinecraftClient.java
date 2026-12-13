package dev.raidjins.aiminecraft;

import dev.raidjins.aiminecraft.config.ApiConfig;
import dev.raidjins.aiminecraft.gui.ApiSettingsScreen;
import dev.raidjins.aiminecraft.task.WoodGatheringTask;
import dev.raidjins.aiminecraft.ai.AiApiClient;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class AiMinecraftClient implements ClientModInitializer {
    public static final String MOD_ID = "ai_minecraft";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);
    private static boolean planningTask;
    private static long planningRequestId;
    private static ClientLevel planningLevel;

    @Override
    public void onInitializeClient() {
        ApiConfig.load();

        ScreenEvents.AFTER_INIT.register((client, screen, scaledWidth, scaledHeight) -> {
            if (screen instanceof TitleScreen) {
                Button apiButton = Button.builder(Component.literal("AI API"),
                                button -> client.gui.setScreen(new ApiSettingsScreen(screen)))
                        .bounds(10, 10, 90, 20)
                        .build();
                Screens.getWidgets(screen).add(apiButton);
            }
        });

        ClientSendMessageEvents.ALLOW_CHAT.register(message -> {
            if (!message.equals("//ai") && !message.startsWith("//ai ")) {
                return true;
            }

            executeAiCommand(message.substring(4).trim());
            return false;
        });

        ClientSendMessageEvents.ALLOW_COMMAND.register(command -> {
            String normalized = command.startsWith("/") ? command.substring(1) : command;
            if (!normalized.equals("ai") && !normalized.startsWith("ai ")) {
                return true;
            }

            executeAiCommand(normalized.substring(2).trim());
            return false;
        });

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (planningTask && (client.player == null || client.level != planningLevel)) {
                planningTask = false;
                planningRequestId++;
            }
            WoodGatheringTask.tick(client);
        });
    }

    private static void executeAiCommand(String command) {
        Minecraft client = Minecraft.getInstance();
        if (client.player == null) {
            return;
        }

        if (!client.hasSingleplayerServer()) {
            client.player.displayClientMessage(
                    Component.literal("AI-команды доступны только в одиночном мире."), false);
            return;
        }

        handleAiCommand(command);
    }

    private static void handleAiCommand(String command) {
        Minecraft client = Minecraft.getInstance();
        if (client.player == null) {
            return;
        }

        if (command.equalsIgnoreCase("stop")) {
            boolean wasPlanning = planningTask;
            planningTask = false;
            planningRequestId++;
            if (WoodGatheringTask.isActive()) {
                WoodGatheringTask.stop(client, "Задача остановлена.");
            } else if (wasPlanning) {
                client.player.displayClientMessage(Component.literal("Ожидание ответа ИИ остановлено."), false);
            } else {
                client.player.displayClientMessage(Component.literal("Нет активной задачи."), false);
            }
            return;
        }

        if (command.equalsIgnoreCase("status")) {
            client.player.displayClientMessage(Component.literal(WoodGatheringTask.getStatus()), false);
            return;
        }

        if (command.isBlank()) {
            client.player.displayClientMessage(
                    Component.literal("Использование: //ai <задача>, //ai status или //ai stop"), false);
            return;
        }

        if (WoodGatheringTask.isActive() || planningTask) {
            client.player.displayClientMessage(Component.literal("Дождись завершения текущей задачи или останови её: //ai stop"), false);
            return;
        }

        if (ApiConfig.getApiKey().isBlank()) {
            client.player.displayClientMessage(
                    Component.literal("Сначала укажи API-ключ в кнопке AI API главного меню."), false);
            return;
        }

        client.player.displayClientMessage(Component.literal("ИИ анализирует задачу..."), false);
        planningTask = true;
        planningLevel = client.level;
        long requestId = ++planningRequestId;
        ClientLevel requestedLevel = planningLevel;
        AiApiClient.plan(command).whenComplete((plan, error) -> client.execute(() -> {
            if (requestId != planningRequestId) {
                return;
            }
            planningTask = false;
            planningLevel = null;
            if (client.player == null || client.level != requestedLevel || !client.hasSingleplayerServer()) {
                return;
            }
            if (error != null) {
                LOGGER.warn("AI task planning failed", error);
                client.player.displayClientMessage(
                        Component.literal("Не удалось получить план от ИИ. Проверь API и настройки."), false);
                return;
            }
            if (!plan.gatherWood()) {
                client.player.displayClientMessage(
                        Component.literal("Пока поддерживается только задача добычи дерева."), false);
                return;
            }
            WoodGatheringTask.start(client);
        }));
    }
}
