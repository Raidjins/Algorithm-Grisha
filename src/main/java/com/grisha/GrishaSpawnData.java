package com.grisha;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.resources.Identifier;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

/**
 * Флаг мира «Гриша уже появился при создании мира». Хранится в данных мира
 * (data/grisha/spawned.dat), поэтому автоспавн срабатывает один раз, а убитый
 * или удалённый Гриша заново при загрузке мира не появляется.
 */
public final class GrishaSpawnData extends SavedData {
    private static final Codec<GrishaSpawnData> CODEC = RecordCodecBuilder.create(instance ->
        instance.group(Codec.BOOL.fieldOf("spawned").forGetter(GrishaSpawnData::hasSpawned))
            .apply(instance, GrishaSpawnData::new));

    public static final SavedDataType<GrishaSpawnData> TYPE = new SavedDataType<>(
        Identifier.fromNamespaceAndPath(GrishaMod.MOD_ID, "spawned"),
        GrishaSpawnData::new,
        CODEC,
        DataFixTypes.SAVED_DATA_WORLD_CLOCKS);

    private boolean spawned;

    public GrishaSpawnData() {
        this(false);
    }

    public GrishaSpawnData(boolean spawned) {
        this.spawned = spawned;
    }

    public boolean hasSpawned() {
        return this.spawned;
    }

    public void setSpawned(boolean spawned) {
        if (this.spawned != spawned) {
            this.spawned = spawned;
            this.setDirty();
        }
    }
}
