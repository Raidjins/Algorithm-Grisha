package com.grisha;

import net.fabricmc.fabric.api.menu.v1.ExtendedMenuProvider;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;

/** Сетевые пакеты Гриши: открытие меню (I) и действия из меню быстрых действий (Z). */
public final class GrishaNetworking {
    private GrishaNetworking() {
    }

    /** Пустой пакет от клиента: «открой меню ближайшего Гриши». */
    public record OpenMenuPayload() implements CustomPacketPayload {
        public static final OpenMenuPayload INSTANCE = new OpenMenuPayload();
        public static final Type<OpenMenuPayload> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(GrishaMod.MOD_ID, "open_menu"));
        public static final StreamCodec<RegistryFriendlyByteBuf, OpenMenuPayload> STREAM_CODEC =
            StreamCodec.unit(INSTANCE);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /**
     * Пакет быстрого меню (Z): действие для конкретного Гриши.
     * {@link #ACTION_FOLLOW} — идти за игроком (стрелочка), {@link #ACTION_STOP} — остановиться (крестик).
     */
    public record QuickActionPayload(int entityId, int action) implements CustomPacketPayload {
        public static final int ACTION_FOLLOW = 0;
        public static final int ACTION_STOP = 1;
        public static final Type<QuickActionPayload> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(GrishaMod.MOD_ID, "quick_action"));
        public static final StreamCodec<RegistryFriendlyByteBuf, QuickActionPayload> STREAM_CODEC =
            StreamCodec.composite(
                ByteBufCodecs.VAR_INT, QuickActionPayload::entityId,
                ByteBufCodecs.VAR_INT, QuickActionPayload::action,
                QuickActionPayload::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public static void register() {
        PayloadTypeRegistry.serverboundPlay().register(OpenMenuPayload.TYPE, OpenMenuPayload.STREAM_CODEC);
        ServerPlayNetworking.registerGlobalReceiver(OpenMenuPayload.TYPE, (payload, context) ->
            context.server().execute(() -> openMenu(context.player())));
        PayloadTypeRegistry.serverboundPlay().register(QuickActionPayload.TYPE, QuickActionPayload.STREAM_CODEC);
        ServerPlayNetworking.registerGlobalReceiver(QuickActionPayload.TYPE, (payload, context) ->
            context.server().execute(() -> handleQuickAction(context.player(), payload)));
    }

    /** Выполняет действие из меню быстрых действий для указанного Гриши (если он рядом и жив). */
    private static void handleQuickAction(ServerPlayer player, QuickActionPayload payload) {
        if (!(player.level().getEntity(payload.entityId()) instanceof GrishaEntity grisha)
            || !grisha.isAlive() || grisha.isRemoved()) {
            return;
        }
        // Меню клиентское и видит только прогруженных сущностей; лишний пакет издалека отбрасываем.
        if (player.distanceToSqr(grisha) > 256.0 * 256.0) {
            return;
        }
        if (payload.action() == QuickActionPayload.ACTION_FOLLOW) {
            grisha.startFollowing(player);
            player.sendOverlayMessage(Component.translatable("message.grisha.following"));
        } else if (payload.action() == QuickActionPayload.ACTION_STOP) {
            grisha.stopFollowing();
            player.sendOverlayMessage(Component.translatable("message.grisha.stopped"));
        }
    }

    /** Ищет ближайшего живого Гришу в мире игрока (на любой дистанции) и открывает его меню. */
    public static void openMenu(ServerPlayer player) {
        ServerLevel level = player.level();
        GrishaEntity nearest = null;
        double bestDistance = Double.MAX_VALUE;
        for (Entity entity : level.getAllEntities()) {
            if (entity instanceof GrishaEntity grisha && grisha.isAlive() && !grisha.isRemoved()) {
                double distance = grisha.distanceToSqr(player);
                if (distance < bestDistance) {
                    bestDistance = distance;
                    nearest = grisha;
                }
            }
        }
        if (nearest == null) {
            player.sendOverlayMessage(Component.translatable("message.grisha.not_found"));
            return;
        }
        GrishaEntity target = nearest;
        player.openMenu(new ExtendedMenuProvider<GrishaMenuData>() {
            @Override
            public GrishaMenuData getScreenOpeningData(ServerPlayer p) {
                return new GrishaMenuData(target.getId());
            }

            @Override
            public Component getDisplayName() {
                return Component.translatable("container.grisha.title");
            }

            @Override
            public AbstractContainerMenu createMenu(int containerId, Inventory inventory, Player p) {
                return new GrishaMenu(containerId, inventory, target);
            }
        });
    }
}
