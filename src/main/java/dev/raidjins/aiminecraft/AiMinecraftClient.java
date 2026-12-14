package dev.raidjins.aiminecraft;

import dev.raidjins.aiminecraft.config.ApiConfig;
import dev.raidjins.aiminecraft.gui.ApiSettingsScreen;
import dev.raidjins.aiminecraft.gui.GrishaRenderer;
import dev.raidjins.aiminecraft.gui.NpcControlScreen;
import dev.raidjins.aiminecraft.ai.AiApiClient;
import dev.raidjins.aiminecraft.ai.AiStep;
import dev.raidjins.aiminecraft.task.InventoryCraftingTask;
import dev.raidjins.aiminecraft.task.BlockPlacementTask;
import dev.raidjins.aiminecraft.task.ResourceGatheringTask;
import dev.raidjins.aiminecraft.task.StructureNavigationTask;
import dev.raidjins.aiminecraft.task.NpcAgentManager;
import dev.raidjins.aiminecraft.task.GrishaEntityType;
import dev.raidjins.aiminecraft.task.ResourceGatheringTask.ResourceKind;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents;
import net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.InteractionResult;
import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

public final class AiMinecraftClient implements ClientModInitializer {
    public static final String MOD_ID = "ai_minecraft";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);
    private static boolean planningTask;
    private static long planningRequestId;
    private static ClientLevel planningLevel;
    private static List<AiStep> plannedSteps = List.of();
    private static int plannedStepIndex;
    private static boolean awaitingStep;
    private static KeyMapping npcScreenKey;

    @Override
    public void onInitializeClient() {
        ApiConfig.load();
        GrishaEntityType.registerAttributes();
        EntityRendererRegistry.register(GrishaEntityType.GRISHA, GrishaRenderer::new);
        npcScreenKey = new KeyMapping(
                "key.ai_minecraft.npc", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_I,
                KeyMapping.Category.MISC);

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

        UseBlockCallback.EVENT.register((player, world, hand, hitResult) -> {
            if (!NpcAgentManager.isPathStick(player.getItemInHand(hand))) {
                return InteractionResult.PASS;
            }
            if (world.isClientSide() && player == Minecraft.getInstance().player
                    && Minecraft.getInstance().hasSingleplayerServer()) {
                NpcAgentManager.navigateToBlock(Minecraft.getInstance(), hitResult.getBlockPos());
            }
            return InteractionResult.SUCCESS;
        });

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (planningTask && (client.player == null || client.level != planningLevel)) {
                planningTask = false;
                planningRequestId++;
            }
            ResourceGatheringTask.tick(client);
            InventoryCraftingTask.tick(client);
            BlockPlacementTask.tick(client);
            StructureNavigationTask.tick(client);
            advancePlan(client);
            NpcAgentManager.tick(client);
            renderRouteMarkers(client);
            if (npcScreenKey.consumeClick() && client.player != null
                    && client.gui.screen() == null && client.hasSingleplayerServer()) {
                client.gui.setScreen(new NpcControlScreen());
            }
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

        if (command.equalsIgnoreCase("spawn")) {
            NpcAgentManager.spawn(client);
            return;
        }

        if (command.equalsIgnoreCase("stick")) {
            NpcAgentManager.givePathStick(client);
            return;
        }

        if (command.equalsIgnoreCase("npc stop")) {
            NpcAgentManager.stop(client);
            return;
        }

        if (command.equalsIgnoreCase("npc stay") || command.equalsIgnoreCase("stay")) {
            NpcAgentManager.setFollowing(client, false);
            return;
        }

        if (command.equalsIgnoreCase("npc follow") || command.equalsIgnoreCase("follow")) {
            NpcAgentManager.setFollowing(client, true);
            return;
        }

        if (command.equalsIgnoreCase("come") || command.equalsIgnoreCase("ко мне")
                || command.equalsIgnoreCase("иди ко мне") || command.equalsIgnoreCase("приди ко мне")
                || command.equalsIgnoreCase("npc come")) {
            NpcAgentManager.comeToOwner(client);
            return;
        }

        if (command.equalsIgnoreCase("stop")) {
            boolean wasPlanning = planningTask;
            boolean wasSequencing = !plannedSteps.isEmpty();
            planningTask = false;
            planningRequestId++;
            plannedSteps = List.of();
            plannedStepIndex = 0;
            awaitingStep = false;
            if (ResourceGatheringTask.isActive() || InventoryCraftingTask.isActive()
                    || BlockPlacementTask.isActive() || StructureNavigationTask.isActive()) {
                ResourceGatheringTask.stop(client, "Задача остановлена.");
                InventoryCraftingTask.stop(client, "Крафт остановлен.");
                BlockPlacementTask.stop(client, "Размещение блока остановлено.");
                StructureNavigationTask.stop(client, "Навигация остановлена.");
            } else if (wasPlanning) {
                client.player.sendSystemMessage(Component.literal("Ожидание ответа ИИ остановлено."));
            } else if (wasSequencing) {
                client.player.sendSystemMessage(Component.literal("Цепочка задач остановлена."));
            } else {
                client.player.sendSystemMessage(Component.literal("Нет активной задачи."));
            }
            return;
        }

        if (command.equalsIgnoreCase("status")) {
            String status = ResourceGatheringTask.isActive()
                    ? ResourceGatheringTask.getStatus()
                    : StructureNavigationTask.isActive()
                            ? StructureNavigationTask.getStatus()
                    : BlockPlacementTask.isActive()
                            ? BlockPlacementTask.getStatus()
                            : InventoryCraftingTask.getStatus();
            if (awaitingStep && !plannedSteps.isEmpty()) {
                status = "Цепочка: шаг " + (plannedStepIndex + 1) + " из " + plannedSteps.size()
                        + ". " + status;
            }
            client.player.sendSystemMessage(Component.literal(status));
            return;
        }

        if (command.isBlank()) {
            client.player.sendSystemMessage(
                    Component.literal("Использование: //ai <задача>, //ai spawn, //ai npc stay/follow, "
                            + "//ai npc stop, //ai stick, //ai иди ко мне, //ai status или //ai stop"));
            return;
        }

        if (ResourceGatheringTask.isActive() || InventoryCraftingTask.isActive()
                || BlockPlacementTask.isActive() || StructureNavigationTask.isActive()
                || planningTask || !plannedSteps.isEmpty()) {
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
            if (plan.steps().size() == 1 && plan.steps().get(0).action().equals("unsupported")) {
                client.player.sendSystemMessage(Component.literal("Эта задача пока не поддерживается."));
                return;
            }
            plannedSteps = plan.steps();
            plannedStepIndex = 0;
            awaitingStep = false;
            startNextStep(client);
        }));
    }

    private static void advancePlan(Minecraft client) {
        if (!awaitingStep || plannedSteps.isEmpty() || isStepActive()) {
            return;
        }

        AiStep current = plannedSteps.get(plannedStepIndex);
        if (!didStepSucceed(current)) {
            plannedSteps = List.of();
            plannedStepIndex = 0;
            awaitingStep = false;
            if (client.player != null) {
                client.player.sendSystemMessage(Component.literal(
                        "Цепочка остановлена: шаг \"" + current.action() + "\" не выполнен."));
            }
            return;
        }
        plannedStepIndex++;
        awaitingStep = false;
        startNextStep(client);
    }

    private static void startNextStep(Minecraft client) {
        while (plannedStepIndex < plannedSteps.size()) {
            AiStep step = plannedSteps.get(plannedStepIndex);
            switch (step.action()) {
                case "gather_wood" -> ResourceGatheringTask.start(client, ResourceKind.WOOD);
                case "gather_stone" -> ResourceGatheringTask.start(client, ResourceKind.STONE);
                case "open_inventory" -> {
                    client.gui.setScreen(new InventoryScreen(client.player));
                    client.player.sendSystemMessage(Component.literal("Открыл инвентарь."));
                    plannedStepIndex++;
                    continue;
                }
                case "craft" -> InventoryCraftingTask.start(client, step.item());
                case "place_block" -> BlockPlacementTask.start(client, step.item());
                case "go_to_structure" -> StructureNavigationTask.start(client, step.item());
                default -> {
                    plannedSteps = List.of();
                    plannedStepIndex = 0;
                    if (client.player != null) {
                        client.player.sendSystemMessage(
                                Component.literal("Эта задача пока не поддерживается."));
                    }
                    return;
                }
            }
            if (!isStepActive()) {
                plannedSteps = List.of();
                plannedStepIndex = 0;
                awaitingStep = false;
                return;
            }
            awaitingStep = true;
            if (plannedSteps.size() > 1 && client.player != null) {
                client.player.sendSystemMessage(Component.literal(
                        "Шаг " + (plannedStepIndex + 1) + " из " + plannedSteps.size() + " запущен."));
            }
            return;
        }

        plannedSteps = List.of();
        plannedStepIndex = 0;
        awaitingStep = false;
        if (client.player != null) {
            client.player.sendSystemMessage(Component.literal("Все шаги задачи выполнены."));
        }
    }

    private static boolean isStepActive() {
        return ResourceGatheringTask.isActive() || InventoryCraftingTask.isActive()
                || BlockPlacementTask.isActive() || StructureNavigationTask.isActive();
    }

    private static boolean didStepSucceed(AiStep step) {
        return switch (step.action()) {
            case "gather_wood", "gather_stone" -> ResourceGatheringTask.completedSuccessfully();
            case "craft" -> InventoryCraftingTask.completedSuccessfully();
            case "place_block" -> BlockPlacementTask.completedSuccessfully();
            case "go_to_structure" -> StructureNavigationTask.completedSuccessfully();
            default -> false;
        };
    }

    private static void renderRouteMarkers(Minecraft client) {
        if (client.level == null || client.player == null || client.player.tickCount % 4 != 0) {
            return;
        }
        List<BlockPos> route = NpcAgentManager.getClientView().route();
        int stride = Math.max(1, route.size() / 48);
        for (int index = 0; index < route.size(); index += stride) {
            BlockPos waypoint = route.get(index);
            if (client.player.distanceToSqr(waypoint.getX() + 0.5, waypoint.getY() + 0.2,
                    waypoint.getZ() + 0.5) <= 64 * 64) {
                client.level.addParticle(ParticleTypes.END_ROD,
                        waypoint.getX() + 0.5, waypoint.getY() + 0.15, waypoint.getZ() + 0.5,
                        0.0, 0.015, 0.0);
            }
        }
    }
}
