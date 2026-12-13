package dev.raidjins.aiminecraft.task;

import dev.raidjins.aiminecraft.AiMinecraftClient;
import net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;

public final class GrishaEntityType {
    public static final Identifier ID = Identifier.parse("ai_minecraft:grisha");
    public static final EntityType<GrishaEntity> GRISHA = Registry.register(
            BuiltInRegistries.ENTITY_TYPE,
            ID,
            EntityType.Builder.of(GrishaEntity::new, MobCategory.CREATURE)
                    .sized(0.6F, 1.8F)
                    .clientTrackingRange(10)
                    .build(ResourceKey.create(Registries.ENTITY_TYPE, ID)));

    private GrishaEntityType() {
    }

    public static void registerAttributes() {
        FabricDefaultAttributeRegistry.register(GRISHA, GrishaEntity.createAttributes());
        AiMinecraftClient.LOGGER.info("Registered Grisha NPC entity type");
    }
}
