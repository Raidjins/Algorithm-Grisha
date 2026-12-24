package com.grisha;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;

/** Данные, которые сервер передаёт клиенту вместе с открытием меню Гриши. */
public record GrishaMenuData(int entityId) {
    public static final StreamCodec<RegistryFriendlyByteBuf, GrishaMenuData> STREAM_CODEC =
        StreamCodec.composite(ByteBufCodecs.VAR_INT, GrishaMenuData::entityId, GrishaMenuData::new);
}
