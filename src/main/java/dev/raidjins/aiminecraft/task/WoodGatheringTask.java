package dev.raidjins.aiminecraft.task;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

public final class WoodGatheringTask {
    private enum State {
        IDLE,
        WALKING,
        MINING
    }

    private static final int SEARCH_RADIUS = 24;
    private static final int MAX_STUCK_TICKS = 100;
    private static final int MAX_MINING_TICKS = 20 * 30;

    private static State state = State.IDLE;
    private static List<BlockPos> path = List.of();
    private static int pathIndex;
    private static BlockPos targetLog;
    private static int stuckTicks;
    private static int miningTicks;
    private static Vec3 lastPosition;

    private WoodGatheringTask() {
    }

    public static void start(Minecraft client) {
        if (client.player == null || client.level == null) {
            return;
        }

        BlockPos log = findNearestLog(client.level, client.player.blockPosition());
        if (log == null) {
            tell(client, "Не нашёл дерево в радиусе " + SEARCH_RADIUS + " блоков.");
            return;
        }

        List<BlockPos> route = TreePathfinder.findPath(client.level, client.player.blockPosition(), log);
        if (route.isEmpty()) {
            tell(client, "Нашёл дерево, но не смог построить безопасный маршрут.");
            return;
        }

        targetLog = log;
        path = route;
        pathIndex = route.size() > 1 ? 1 : 0;
        state = State.WALKING;
        stuckTicks = 0;
        miningTicks = 0;
        lastPosition = client.player.position();
        tell(client, "Нашёл дерево. Иду по маршруту.");
    }

    public static void tick(Minecraft client) {
        if (state == State.IDLE) {
            return;
        }
        if (client.player == null || client.level == null || client.gameMode == null) {
            stop(client, "Задача остановлена: игровой мир закрыт.");
            return;
        }

        if (client.level.getBlockState(targetLog).isAir()) {
            stop(client, "Дерево добыто.");
            return;
        }

        if (state == State.WALKING) {
            tickWalking(client);
        } else if (state == State.MINING) {
            tickMining(client);
        }
    }

    private static void tickWalking(Minecraft client) {
        var player = client.player;
        releaseAttack(client);
        if (pathIndex >= path.size()) {
            state = State.MINING;
            tell(client, "Добрался до дерева. Начинаю добычу.");
            return;
        }

        BlockPos waypoint = path.get(pathIndex);
        double dx = waypoint.getX() + 0.5 - player.getX();
        double dz = waypoint.getZ() + 0.5 - player.getZ();
        double horizontalDistance = Math.sqrt(dx * dx + dz * dz);
        if (horizontalDistance < 0.32 && Math.abs(player.getY() - waypoint.getY()) < 0.9) {
            pathIndex++;
            return;
        }

        float yaw = (float) (Mth.atan2(dz, dx) * (180.0 / Math.PI)) - 90.0F;
        player.setYRot(yaw);
        player.setXRot(0.0F);
        client.options.keyUp.setDown(true);
        client.options.keyJump.setDown(waypoint.getY() > player.blockPosition().getY());

        if (player.position().distanceToSqr(lastPosition) < 0.0025) {
            stuckTicks++;
        } else {
            stuckTicks = 0;
            lastPosition = player.position();
        }
        if (stuckTicks > MAX_STUCK_TICKS) {
            stop(client, "Маршрут заблокирован. Задача остановлена.");
        }
    }

    private static void tickMining(Minecraft client) {
        releaseMovement(client);
        var player = client.player;
        Vec3 target = Vec3.atCenterOf(targetLog);
        double distanceSquared = player.position().distanceToSqr(target);
        if (distanceSquared > 25.0) {
            stop(client, "Дерево оказалось вне досягаемости. Задача остановлена.");
            return;
        }

        double dx = target.x - player.getX();
        double dy = target.y - player.getEyeY();
        double dz = target.z - player.getZ();
        double horizontalDistance = Math.sqrt(dx * dx + dz * dz);
        player.setYRot((float) (Mth.atan2(dz, dx) * (180.0 / Math.PI)) - 90.0F);
        player.setXRot((float) (-(Mth.atan2(dy, horizontalDistance) * (180.0 / Math.PI))));
        client.options.keyAttack.setDown(true);

        miningTicks++;
        if (miningTicks > MAX_MINING_TICKS) {
            stop(client, "Не удалось добыть дерево за отведённое время.");
        }
    }

    private static BlockPos findNearestLog(Level level, BlockPos center) {
        BlockPos nearest = null;
        double nearestDistance = Double.MAX_VALUE;
        int minY = Math.max(level.getMinBuildHeight(), center.getY() - 6);
        int maxY = Math.min(level.getMaxBuildHeight() - 1, center.getY() + 18);

        for (int x = center.getX() - SEARCH_RADIUS; x <= center.getX() + SEARCH_RADIUS; x++) {
            for (int z = center.getZ() - SEARCH_RADIUS; z <= center.getZ() + SEARCH_RADIUS; z++) {
                if ((x - center.getX()) * (x - center.getX())
                        + (z - center.getZ()) * (z - center.getZ()) > SEARCH_RADIUS * SEARCH_RADIUS) {
                    continue;
                }
                for (int y = minY; y <= maxY; y++) {
                    BlockPos candidate = new BlockPos(x, y, z);
                    if (!level.hasChunkAt(candidate) || !level.getBlockState(candidate).is(BlockTags.LOGS)) {
                        continue;
                    }
                    double distance = center.distSqr(candidate);
                    if (distance < nearestDistance) {
                        nearest = candidate;
                        nearestDistance = distance;
                    }
                }
            }
        }
        return nearest;
    }

    public static boolean isActive() {
        return state != State.IDLE;
    }

    public static String getStatus() {
        return switch (state) {
            case IDLE -> "Сейчас нет активной задачи.";
            case WALKING -> "Иду к дереву: шаг маршрута " + (pathIndex + 1) + " из " + path.size() + ".";
            case MINING -> "Добываю дерево.";
        };
    }

    public static void stop(Minecraft client, String message) {
        releaseInputs(client);
        boolean wasActive = state != State.IDLE;
        state = State.IDLE;
        path = List.of();
        pathIndex = 0;
        targetLog = null;
        stuckTicks = 0;
        miningTicks = 0;
        lastPosition = null;
        if (wasActive && client.player != null && message != null) {
            tell(client, message);
        }
    }

    private static void releaseInputs(Minecraft client) {
        releaseMovement(client);
        releaseAttack(client);
    }

    private static void releaseMovement(Minecraft client) {
        client.options.keyUp.setDown(false);
        client.options.keyJump.setDown(false);
    }

    private static void releaseAttack(Minecraft client) {
        client.options.keyAttack.setDown(false);
    }

    private static void tell(Minecraft client, String message) {
        if (client.player != null) {
            client.player.displayClientMessage(Component.literal(message), false);
        }
    }
}
