package dev.raidjins.aiminecraft.task;

import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.feline.Cat;
import net.minecraft.world.level.Level;

public final class GrishaEntity extends Cat {
    public GrishaEntity(EntityType<? extends Cat> entityType, Level level) {
        super(entityType, level);
    }
}
