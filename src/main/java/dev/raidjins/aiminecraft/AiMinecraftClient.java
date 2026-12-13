package dev.raidjins.aiminecraft;

import dev.raidjins.aiminecraft.config.ApiConfig;
import dev.raidjins.aiminecraft.gui.ApiSettingsScreen;
import dev.raidjins.aiminecraft.ai.AiApiClient;
import dev.raidjins.aiminecraft.task.InventoryCraftingTask;
import dev.raidjins.aiminecraft.task.BlockPlacementTask;
import dev.raidjins.aiminecraft.task.ResourceGatheringTask;
import dev.raidjins.aiminecraft.task.ResourceGatheringTask.ResourceKind;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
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
            ResourceGatheringTask.tick(client);
            InventoryCraftingTask.tick(client);
            BlockPlacementTask.tick(client);
        });
    }

    private static void executeAiCommand(String command) {
        Minecraft client = Minecraft.getInstance();
        if (client.player == null) {
            return;
        }

        if (!client.hasSingleplayerServer()) {
            client.player.sendSystemMessage(
                    Component.literal("AI-команды доступны только в одиночном мире."));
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
            if (ResourceGatheringTask.isActive() || InventoryCraftingTask.isActive()
                    || BlockPlacementTask.isActive()) {
                ResourceGatheringTask.stop(client, "Задача остановлена.");
                InventoryCraftingTask.stop(client, "Крафт остановлен.");
                BlockPlacementTask.stop(client, "Размещение блока остановлено.");
            } else if (wasPlanning) {
                client.player.sendSystemMessage(Component.literal("Ожидание ответа ИИ остановлено."));
            } else {
                client.player.sendSystemMessage(Component.literal("Нет активной задачи."));
            }
            return;
        }

        if (command.equalsIgnoreCase("status")) {
            String status = ResourceGatheringTask.isActive()
                    ? ResourceGatheringTask.getStatus()
                    : BlockPlacementTask.isActive()
                            ? BlockPlacementTask.getStatus()
                            : InventoryCraftingTask.getStatus();
            client.player.sendSystemMessage(Component.literal(status));
            return;
        }

        if (command.isBlank()) {
            client.player.sendSystemMessage(
                    Component.literal("Использование: //ai <задача>, //ai status или //ai stop"));
            return;
        }

        if (ResourceGatheringTask.isActive() || InventoryCraftingTask.isActive()
                || BlockPlacementTask.isActive() || planningTask) {
            client.player.sendSystemMessage(
                    Component.literal("Дождись завершения текущей задачи или останови её: //ai stop"));
            return;
        }

        if (ApiConfig.getApiKey().isBlank()) {
            client.player.sendSystemMessage(
                    Component.literal("Сначала укажи API-ключ в кнопке AI API главного меню."));
            return;
        }

        client.player.sendSystemMessage(Component.literal("ИИ анализирует задачу..."));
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
                client.player.sendSystemMessage(
                        Component.literal("Не удалось получить план от ИИ. Проверь API и настройки."));
                return;
            }
            switch (plan.action()) {
                case "gather_wood" -> ResourceGatheringTask.start(client, ResourceKind.WOOD);
                case "gather_stone" -> ResourceGatheringTask.start(client, ResourceKind.STONE);
                case "open_inventory" -> {
                    client.gui.setScreen(new InventoryScreen(client.player));
                    client.player.sendSystemMessage(Component.literal("Открыл инвентарь."));
                }
                case "craft" -> InventoryCraftingTask.start(client, plan.item());
                case "place_block" -> BlockPlacementTask.start(client, plan.item());
                default -> client.player.sendSystemMessage(
                        Component.literal("Эта задача пока не поддерживается."));
            }
        }));
    }
}
