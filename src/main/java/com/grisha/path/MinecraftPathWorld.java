package com.grisha.path;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.List;

/** Реализация PathWorld поверх ServerLevel: читает реальные коллизионные формы блоков. */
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
    public double[] collisionBoxes(int x, int y, int z) {
        if (!this.inHeight(y)) {
            return FULL_BOX;
        }
        this.cursor.set(x, y, z);
        if (!this.level.isLoaded(this.cursor)) {
            return FULL_BOX; // незагруженные чанки не трогаем
        }
        BlockState state = this.level.getBlockState(this.cursor);
        VoxelShape shape = state.getCollisionShape(this.level, this.cursor, CollisionContext.empty());
        if (shape.isEmpty()) {
            return EMPTY_BOXES;
        }
        if (state.isCollisionShapeFullBlock(this.level, this.cursor)) {
            return FULL_BOX;
        }
        List<AABB> parts = shape.toAabbs();
        double[] boxes = new double[parts.size() * 6];
        int i = 0;
        for (AABB part : parts) {
            boxes[i++] = part.minX;
            boxes[i++] = part.minY;
            boxes[i++] = part.minZ;
            boxes[i++] = part.maxX;
            boxes[i++] = part.maxY;
            boxes[i++] = part.maxZ;
        }
        return boxes;
    }

    @Override
    public boolean isHazard(int x, int y, int z) {
        if (!this.inHeight(y)) {
            return false;
        }
        this.cursor.set(x, y, z);
        if (!this.level.isLoaded(this.cursor)) {
            return false;
        }
        // Жидкости считаем опасными, чтобы Гриша не утонул.
        return !this.level.getBlockState(this.cursor).getFluidState().isEmpty();
    }
}
