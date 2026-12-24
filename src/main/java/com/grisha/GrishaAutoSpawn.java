package com.grisha;

import com.grisha.path.MinecraftPathWorld;
import com.grisha.path.Spot;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * Автоспавн Гриши при создании мира: один раз при первом запуске нового мира
 * (после полной загрузки мира, когда точка появления уже известна) ставит Гришу
 * на поверхность рядом с точкой появления в обычном мире.
 */
public final class GrishaAutoSpawn {
    /** Смещения колонок-кандидатов вокруг точки появления мира: сначала сама точка, потом ближайшие. */
    private static final int[][] OFFSETS = {
        {0, 0},
        {1, 0}, {-1, 0}, {0, 1}, {0, -1},
        {1, 1}, {-1, 1}, {1, -1}, {-1, -1},
        {2, 0}, {-2, 0}, {0, 2}, {0, -2},
        {2, 1}, {-2, 1}, {2, -1}, {-2, -1},
        {1, 2}, {-1, 2}, {1, -2}, {-1, -2},
        {2, 2}, {-2, 2}, {2, -2}, {-2, -2}
    };

    private GrishaAutoSpawn() {
    }

    public static void register() {
        ServerLifecycleEvents.SERVER_STARTED.register(GrishaAutoSpawn::onServerStarted);
    }

    private static void onServerStarted(MinecraftServer server) {
        ServerLevel level = server.overworld();
        if (level == null) {
            return;
        }
        GrishaSpawnData data = level.getDataStorage().computeIfAbsent(GrishaSpawnData.TYPE);
        if (data.hasSpawned()) {
            return;
        }
        if (containsGrisha(level)) {
            // Мир существовал до автоспавна или Гришу уже создали вручную — второго не ставим.
            data.setSpawned(true);
            return;
        }
        if (spawnNearWorldSpawn(level)) {
            data.setSpawned(true);
        }
    }

    private static boolean containsGrisha(ServerLevel level) {
        for (Entity entity : level.getAllEntities()) {
            if (entity instanceof GrishaEntity) {
                return true;
            }
        }
        return false;
    }

    private static boolean spawnNearWorldSpawn(ServerLevel level) {
        BlockPos spawn = level.getRespawnData().pos();
        MinecraftPathWorld world = new MinecraftPathWorld(level);
        for (int[] offset : OFFSETS) {
            int x = spawn.getX() + offset[0];
            int z = spawn.getZ() + offset[1];
            // Чанк у точки появления должен быть загружен, чтобы высоты и коллизии были готовы.
            level.getChunkAt(new BlockPos(x, spawn.getY(), z));

            Spot spot = findLandingSpot(level, world, x, z, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES);
            if (spot == null) {
                spot = findLandingSpot(level, world, x, z, Heightmap.Types.MOTION_BLOCKING);
            }
            if (spot == null) {
                continue;
            }

            GrishaEntity grisha = new GrishaEntity(GrishaMod.GRISHA, level);
            grisha.snapTo(x + 0.5, spot.feetY(), z + 0.5, 0.0F, 0.0F);
            grisha.setYHeadRot(0.0F);
            grisha.setYBodyRot(0.0F);
            if (level.addFreshEntity(grisha)) {
                GrishaMod.LOGGER.info("Grisha spawned at world creation near {}, {}, {}",
                    x + 0.5, spot.feetY(), z + 0.5);
                return true;
            }
        }
        return false;
    }

    /**
     * Ищет высоту для стояния в колонке (x, z) в пределах ±1 блока от поверхности:
     * подходит трава, снег, плиты, ступени и другие неполные блоки на сетке 1/16.
     */
    private static Spot findLandingSpot(ServerLevel level, MinecraftPathWorld world, int x, int z,
                                        Heightmap.Types heightmap) {
        int topY = level.getHeight(heightmap, x, z);
        int baseH16 = topY * 16;
        int[] heights = world.standingHeights(x, z, baseH16 - 16, baseH16 + 16);
        if (heights.length == 0) {
            return null;
        }
        return Spot.at(x, heights[0], z);
    }
}
