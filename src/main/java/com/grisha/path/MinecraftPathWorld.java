package com.grisha.path;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;

/** Реализация PathWorld поверх ServerLevel: читает реальные блоки мира. */
public final class MinecraftPathWorld implements PathWorld {
    private final ServerLevel level;
    private final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();

    public MinecraftPathWorld(ServerLevel level) {
        this.level = level;
    }

    private boolean inHeight(int y) {
        return y >= this.level.getMinY() && y < this.level.getMaxY();
    }

    @Override
    public boolean isPassable(int x, int y, int z) {
        if (!this.inHeight(y)) {
            return false;
        }
        this.cursor.set(x, y, z);
        if (!this.level.isLoaded(this.cursor)) {
            return false; // незагруженные чанки не трогаем
        }
        BlockState state = this.level.getBlockState(this.cursor);
        if (!state.getCollisionShape(this.level, this.cursor, CollisionContext.empty()).isEmpty()) {
            return false;
        }
        // Жидкости считаем непроходимыми, чтобы Гриша не утонул.
        return state.getFluidState().isEmpty();
    }

    @Override
    public boolean isSupport(int x, int y, int z) {
        if (!this.inHeight(y)) {
            return false;
        }
        this.cursor.set(x, y, z);
        if (!this.level.isLoaded(this.cursor)) {
            return false;
        }
        BlockState state = this.level.getBlockState(this.cursor);
        // Только полные блоки: на плитах и ступеньках сетка высот "поплыла" бы.
        return state.isCollisionShapeFullBlock(this.level, this.cursor);
    }
}
