package com.grisha.client;

import com.grisha.GrishaEntity;
import com.grisha.GrishaMenu;
import com.grisha.GrishaMod;
import com.grisha.GrishaNetworking;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.MenuScreens;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.renderer.entity.EntityRenderers;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Entity;
import org.lwjgl.glfw.GLFW;

public class GrishaModClient implements ClientModInitializer {
    public static final KeyMapping.Category KEY_CATEGORY =
        KeyMapping.Category.register(Identifier.fromNamespaceAndPath(GrishaMod.MOD_ID, "grisha"));

    private static KeyMapping openMenuKey;
    private static KeyMapping quickMenuKey;

    @Override
    public void onInitializeClient() {
        EntityRenderers.register(GrishaMod.GRISHA, GrishaRenderer::new);
        MenuScreens.register(GrishaMod.GRISHA_MENU, GrishaMenuScreen::new);

        // Клиент ищет Гришу по id сущности, чтобы меню могло показать его модель и здоровье.
        GrishaMenu.setClientEntityResolver(id -> {
            Minecraft minecraft = Minecraft.getInstance();
            if (minecraft.level != null && minecraft.level.getEntity(id) instanceof GrishaEntity grisha) {
                return grisha;
            }
            return null;
        });

        openMenuKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
            "key.grisha.menu", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_I, KEY_CATEGORY));
        quickMenuKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
            "key.grisha.quick_menu", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_Z, KEY_CATEGORY));

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (openMenuKey.consumeClick()) {
                if (client.player != null && client.gui.screen() == null
                    && ClientPlayNetworking.canSend(GrishaNetworking.OpenMenuPayload.TYPE)) {
                    ClientPlayNetworking.send(GrishaNetworking.OpenMenuPayload.INSTANCE);
                }
            }
            while (quickMenuKey.consumeClick()) {
                if (client.player != null && client.level != null && client.gui.screen() == null) {
                    openQuickMenu(client);
                }
            }
        });
    }

    /** Открывает визуальное меню быстрых действий (Z) для ближайшего Гриши; всё считается на клиенте. */
    private static void openQuickMenu(Minecraft client) {
        GrishaEntity nearest = null;
        double bestDistance = Double.MAX_VALUE;
        for (Entity entity : client.level.entitiesForRendering()) {
            if (entity instanceof GrishaEntity grisha && grisha.isAlive() && !grisha.isRemoved()) {
                double distance = grisha.distanceToSqr(client.player);
                if (distance < bestDistance) {
                    bestDistance = distance;
                    nearest = grisha;
                }
            }
        }
        if (nearest == null) {
            client.player.sendOverlayMessage(Component.translatable("message.grisha.not_found"));
            return;
        }
        client.gui.setScreen(new GrishaQuickMenuScreen(nearest));
    }

    /** true, если нажата клавиша открытия меню Гриши (по умолчанию I). */
    public static boolean isOpenMenuKey(KeyEvent event) {
        return openMenuKey != null && openMenuKey.matches(event);
    }

    /** true, если нажата клавиша меню быстрых действий (по умолчанию Z). */
    public static boolean isQuickMenuKey(KeyEvent event) {
        return quickMenuKey != null && quickMenuKey.matches(event);
    }
}
