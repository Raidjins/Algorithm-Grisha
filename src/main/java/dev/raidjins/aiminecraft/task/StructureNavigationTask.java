package dev.raidjins.aiminecraft.task;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public final class StructureNavigationTask {
    private static final int SEARCH_RADIUS = 80;
    private static final int MAX_STUCK_TICKS = 60;

    private static String targetKind = "";
    private static BlockPos target;
    private static List<BlockPos> path = List.of();
    private static int pathIndex;
    private static int stuckTicks;
    private static Vec3 lastPosition;
    private static boolean active;
    private static boolean completedSuccessfully;

    private StructureNavigationTask() {
    }

    public static void start(Minecraft client, String structure) {
        if (client.player == null || client.level == null) {
            return;
        }
        if (client.gui.screen() != null) {
            client.gui.setScreen(null);
        }
        completedSuccessfully = false;
        BlockPos destination = switch (structure) {
            case "crafting_table" -> findNearestBlock(client, Blocks.CRAFTING_TABLE);
            case "village" -> findVillageLandmark(client);
            default -> null;
        };
        if (destination == null) {
            tell(client, structure.equals("village")
                    ? "Не нашёл деревню в загруженной области."
                    : "Не нашёл верстак в загруженной области.");
            return;
        }

        List<BlockPos> route = TreePathfinder.findPathToBlock(
                client.level, client.player.blockPosition(), destination);
        if (route.isEmpty()) {
            tell(client, "Не получилось построить безопасный маршрут к цели.");
            return;
        }

        targetKind = structure;
        target = destination;
        path = route;
        pathIndex = route.size() > 1 ? 1 : 0;
        stuckTicks = 0;
        lastPosition = client.player.position();
        completedSuccessfully = false;
        active = true;
        tell(client, structure.equals("village")
                ? "Нашёл ориентир деревни. Иду к нему (" + route.size() + " шагов)."
                : "Нашёл верстак. Иду к нему (" + route.size() + " шагов).");
    }

    public static void tick(Minecraft client) {
        if (!active) {
            return;
        }
        if (client.player == null || client.level == null || client.gameMode == null) {
            stop(client, "Навигация остановлена: мир закрыт.");
            return;
        }
        if (client.player.blockPosition().distSqr(target) <= 16.0) {
            completedSuccessfully = true;
            stop(client, targetKind.equals("village")
                    ? "Дошёл до ориентира деревни."
                    : "Дошёл до верстака.");
            return;
        }
        if (pathIndex >= path.size()) {
            stop(client, "Маршрут закончился раньше, чем удалось дойти до цели.");
            return;
        }

        var player = client.player;
        BlockPos waypoint = path.get(pathIndex);
        double dx = waypoint.getX() + 0.5 - player.getX();
        double dz = waypoint.getZ() + 0.5 - player.getZ();
        if (Math.sqrt(dx * dx + dz * dz) < 0.32
                && Math.abs(player.getY() - waypoint.getY()) < 0.9) {
            pathIndex++;
            return;
        }

        player.setYRot((float) (Mth.atan2(dz, dx) * (180.0 / Math.PI)) - 90.0F);
        player.setXRot(0.0F);
        client.options.keyUp.setDown(true);
        boolean needsJump = waypoint.getY() > player.blockPosition().getY();
        client.options.keyJump.setDown(needsJump && player.onGround());
        client.options.keySprint.setDown(!needsJump
                && player.position().distanceToSqr(Vec3.atCenterOf(path.get(path.size() - 1))) > 36.0);

        if (player.position().distanceToSqr(lastPosition) < 0.0025) {
            stuckTicks++;
        } else {
            stuckTicks = 0;
            lastPosition = player.position();
        }
        if (stuckTicks >= MAX_STUCK_TICKS) {
            List<BlockPos> reroute = TreePathfinder.findPathToBlock(
                    client.level, player.blockPosition(), target);
            if (reroute.isEmpty()) {
                stop(client, "Маршрут заблокирован, не удалось найти обход.");
                return;
            }
            path = reroute;
            pathIndex = reroute.size() > 1 ? 1 : 0;
            stuckTicks = 0;
            lastPosition = player.position();
        }
    }

    private static BlockPos findNearestBlock(Minecraft client, net.minecraft.world.level.block.Block block) {
        BlockPos center = client.player.blockPosition();
        BlockPos nearest = null;
        double nearestDistance = Double.POSITIVE_INFINITY;
        int minY = Math.max(client.level.getMinY(), center.getY() - 32);
        int maxY = Math.min(client.level.getMaxY() - 1, center.getY() + 48);

        for (int x = center.getX() - SEARCH_RADIUS; x <= center.getX() + SEARCH_RADIUS; x++) {
            for (int z = center.getZ() - SEARCH_RADIUS; z <= center.getZ() + SEARCH_RADIUS; z++) {
                int dx = x - center.getX();
                int dz = z - center.getZ();
                if (dx * dx + dz * dz > SEARCH_RADIUS * SEARCH_RADIUS) {
                    continue;
                }
                if (!client.level.hasChunkAt(new BlockPos(x, center.getY(), z))) {
                    continue;
                }
                for (int y = minY; y <= maxY; y++) {
                    BlockPos candidate = new BlockPos(x, y, z);
                    if (client.level.getBlockState(candidate).is(block)) {
                        double distance = center.distSqr(candidate);
                        if (distance < nearestDistance) {
                            nearest = candidate;
                            nearestDistance = distance;
                        }
                    }
                }
            }
        }
        return nearest;
    }

    private static BlockPos findVillageLandmark(Minecraft client) {
        BlockPos center = client.player.blockPosition();
        List<BlockPos> beds = new ArrayList<>();
        BlockPos nearestBell = null;
        double nearestBellDistance = Double.POSITIVE_INFINITY;
        int minY = Math.max(client.level.getMinY(), center.getY() - 32);
        int maxY = Math.min(client.level.getMaxY() - 1, center.getY() + 48);

        for (int x = center.getX() - SEARCH_RADIUS; x <= center.getX() + SEARCH_RADIUS; x++) {
            for (int z = center.getZ() - SEARCH_RADIUS; z <= center.getZ() + SEARCH_RADIUS; z++) {
                int dx = x - center.getX();
                int dz = z - center.getZ();
                if (dx * dx + dz * dz > SEARCH_RADIUS * SEARCH_RADIUS) {
                    continue;
                }
                if (!client.level.hasChunkAt(new BlockPos(x, center.getY(), z))) {
                    continue;
                }
                for (int y = minY; y <= maxY; y++) {
                    BlockPos candidate = new BlockPos(x, y, z);
                    var state = client.level.getBlockState(candidate);
                    if (state.is(Blocks.BELL)) {
                        double distance = center.distSqr(candidate);
                        if (distance < nearestBellDistance) {
                            nearestBell = candidate;
                            nearestBellDistance = distance;
                        }
                    } else if (state.is(BlockTags.BEDS)) {
                        beds.add(candidate);
                    }
                }
            }
        }
        if (nearestBell != null) {
            return nearestBell;
        }

        return beds.stream()
                .filter(bed -> beds.stream().filter(other -> bed.distSqr(other) <= 1024.0).limit(3).count() >= 3)
                .min(Comparator.comparingDouble(center::distSqr))
                .orElse(null);
    }

    public static boolean isActive() {
        return active;
    }

    public static boolean completedSuccessfully() {
        return completedSuccessfully;
    }

    public static String getStatus() {
        return active
                ? "Иду к " + (targetKind.equals("village") ? "ориентиру деревни" : "верстаку")
                        + ": шаг " + (pathIndex + 1) + " из " + path.size() + "."
                : "Сейчас нет активной навигации.";
    }

    public static void stop(Minecraft client, String message) {
        boolean wasActive = active;
        active = false;
        targetKind = "";
        target = null;
        path = List.of();
        pathIndex = 0;
        stuckTicks = 0;
        lastPosition = null;
        if (client.options != null) {
            client.options.keyUp.setDown(false);
            client.options.keyJump.setDown(false);
            client.options.keySprint.setDown(false);
        }
        if (wasActive && client.player != null && message != null) {
            tell(client, message);
        }
    }

    private static void tell(Minecraft client, String message) {
        if (client.player != null) {
            client.player.sendSystemMessage(Component.literal(message));
        }
    }
}
