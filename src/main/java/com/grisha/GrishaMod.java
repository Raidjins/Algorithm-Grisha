package com.grisha;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.menu.v1.ExtendedMenuType;
import net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class GrishaMod implements ModInitializer {
    public static final String MOD_ID = "grisha";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    public static final ResourceKey<EntityType<?>> GRISHA_KEY = ResourceKey.create(
        Registries.ENTITY_TYPE,
        Identifier.fromNamespaceAndPath(MOD_ID, "grisha")
    );

    public static final EntityType<GrishaEntity> GRISHA = Registry.register(
        BuiltInRegistries.ENTITY_TYPE,
        GRISHA_KEY,
        EntityType.Builder.of(GrishaEntity::new, MobCategory.MISC)
            .sized(0.6F, 1.8F)
            .clientTrackingRange(10)
            .noLootTable()
            .build(GRISHA_KEY)
    );

    /** Меню Гриши (клавиша I): открывается для ближайшего Гриши. */
    public static final ExtendedMenuType<GrishaMenu, GrishaMenuData> GRISHA_MENU = Registry.register(
        BuiltInRegistries.MENU,
        Identifier.fromNamespaceAndPath(MOD_ID, "grisha_menu"),
        new ExtendedMenuType<>(GrishaMenu::createClient, GrishaMenuData.STREAM_CODEC)
    );

    @Override
    public void onInitialize() {
        LOGGER.info("Grisha mod initializing");
        FabricDefaultAttributeRegistry.register(GRISHA, GrishaEntity.createAttributes());
        GrishaAutoSpawn.register();
        GrishaNetworking.register();

        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
            AiCommands.register(dispatcher));

        UseBlockCallback.EVENT.register((player, level, hand, hitResult) ->
            AiInteraction.onUseBlock(player, level, hand, hitResult));
    }
}
