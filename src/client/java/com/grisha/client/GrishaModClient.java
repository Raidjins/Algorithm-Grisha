package com.grisha.client;

import com.grisha.GrishaMod;
import net.fabricmc.api.ClientModInitializer;
import net.minecraft.client.renderer.entity.EntityRenderers;

public class GrishaModClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        EntityRenderers.register(GrishaMod.GRISHA, GrishaRenderer::new);
    }
}
