package dev.raidjins.aiminecraft.task;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Set;

public final class ResourceGatheringTask {
    private enum State {
        IDLE,
        WALKING,
        MINING
    }

    public enum ResourceKind {
        WOOD,
        STONE
    }

    private static final int SEARCH_RADIUS = 80;
    private static final int MAX_STUCK_TICKS = 100;
    private static final int MAX_MINING_TICKS = 20 * 30;
    private static final int MAX_TARGET_CANDIDATES = 32;

    private static State state = State.IDLE;
    private static ResourceKind kind;
    private static List<BlockPos> path = List.of();
    private static int pathIndex;
    private static BlockPos targetBlock;
    private static int stuckTicks;
    private static int miningTicks;
    private static int selectedHotbarSlotBeforeTask = -1;
    private static Vec3 lastPosition;
    private static final ArrayDeque<BlockPos> pendingTreeTargets = new ArrayDeque<>();
    private static final Set<BlockPos> activeTreeLogs = new HashSet<>();
    private static BlockPos activelyMinedBlock;
    private static boolean completedSuccessfully;

    private ResourceGatheringTask() {
    }

    public static void start(Minecraft client, ResourceKind resourceKind) {
        if (client.player == null || client.level == null) {
            return;
        }
        completedSuccessfully = false;
        if (client.gui.screen() != null) {
            client.gui.setScreen(null);
        }

        if (resourceKind == ResourceKind.STONE && !selectPickaxe(client)) {
            tell(client, "Для добычи камня положи кирку в панель быстрого доступа.");
            return;
        }

        pendingTreeTargets.clear();
        activeTreeLogs.clear();
        List<BlockPos> targets = findTargetCandidates(client.level, client.player.blockPosition(), resourceKind);
        if (targets.isEmpty()) {
            restoreSelectedSlot(client);
            tell(client, "Не нашёл доступный блок в загруженной области радиусом " + SEARCH_RADIUS + " блоков.");
            return;
        }

        BlockPos target = null;
        List<BlockPos> route = List.of();
        Set<BlockPos> consideredLogs = new HashSet<>();
        for (BlockPos candidate : targets) {
            if (resourceKind == ResourceKind.WOOD) {
                if (!consideredLogs.add(candidate)) {
                    continue;
                }
                List<BlockPos> cluster = findWoodCluster(client.level, candidate);
                consideredLogs.addAll(cluster);
                for (BlockPos log : cluster) {
                    route = TreePathfinder.findPath(client.level, client.player.blockPosition(), log);
                    if (!route.isEmpty()) {
                        target = log;
                        activeTreeLogs.addAll(cluster);
                        for (BlockPos otherLog : cluster) {
                            if (!otherLog.equals(target)) {
                                pendingTreeTargets.addLast(otherLog);
                            }
                        }
                        break;
                    }
                }
                if (target != null) {
                    break;
                }
            } else {
                route = TreePathfinder.findPath(client.level, client.player.blockPosition(), candidate);
                if (!route.isEmpty()) {
                    target = candidate;
                    break;
                }
            }
        }
        if (target == null) {
            restoreSelectedSlot(client);
            tell(client, "Не получилось построить маршрут ни к одному из ближайших блоков.");
            return;
        }

        kind = resourceKind;
        targetBlock = target;
        path = route;
        pathIndex = route.size() > 1 ? 1 : 0;
        state = State.WALKING;
        stuckTicks = 0;
        miningTicks = 0;
        lastPosition = client.player.position();
        tell(client, "Нашёл " + resourceName() + ". Маршрут: " + route.size() + " шагов.");
    }

    public static void tick(Minecraft client) {
        if (state == State.IDLE) {
            return;
        }
        if (client.player == null || client.level == null || client.gameMode == null) {
            stop(client, "Задача остановлена: игровой мир закрыт.");
            return;
        }

        if (isTargetGone(client.level.getBlockState(targetBlock))) {
            stopBreaking(client);
            activeTreeLogs.remove(targetBlock);
            if (kind == ResourceKind.WOOD && advanceToNextTreeBlock(client)) {
                return;
            }
            boolean allTreeLogsReachable = kind != ResourceKind.WOOD
                    || activeTreeLogs.stream()
                            .noneMatch(pos -> client.level.getBlockState(pos).is(BlockTags.LOGS));
            completedSuccessfully = allTreeLogsReachable;
            stop(client, allTreeLogsReachable
                    ? "Добыча " + resourceName() + " завершена."
                    : "Часть брёвен дерева осталась недоступна, задача остановлена.");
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
            tell(client, "Добрался до блока. Начинаю добычу.");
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
        boolean needsJump = waypoint.getY() > player.blockPosition().getY();
        client.options.keyJump.setDown(needsJump && player.onGround());
        double remainingDistance = player.position().distanceToSqr(Vec3.atCenterOf(path.get(path.size() - 1)));
        client.options.keySprint.setDown(!needsJump && remainingDistance > 36.0);

        if (player.position().distanceToSqr(lastPosition) < 0.0025) {
            stuckTicks++;
        } else {
            stuckTicks = 0;
            lastPosition = player.position();
        }
        if (stuckTicks > MAX_STUCK_TICKS) {
            List<BlockPos> reroute = TreePathfinder.findPath(
                    client.level, player.blockPosition(), targetBlock);
            if (reroute.isEmpty()) {
                stop(client, "Маршрут заблокирован. Задача остановлена.");
                return;
            }
            path = reroute;
            pathIndex = reroute.size() > 1 ? 1 : 0;
            stuckTicks = 0;
            lastPosition = player.position();
        }
    }

    private static void tickMining(Minecraft client) {
        releaseMovement(client);
        var player = client.player;
        Vec3 target = Vec3.atCenterOf(targetBlock);
        Vec3 eyePosition = new Vec3(player.getX(), player.getEyeY(), player.getZ());
        double distanceSquared = eyePosition.distanceToSqr(target);
        if (distanceSquared > 20.25) {
            stop(client, resourceName() + " оказалось вне досягаемости. Задача остановлена.");
            return;
        }

        double dx = target.x - player.getX();
        double dy = target.y - player.getEyeY();
        double dz = target.z - player.getZ();
        double horizontalDistance = Math.sqrt(dx * dx + dz * dz);
        player.setYRot((float) (Mth.atan2(dz, dx) * (180.0 / Math.PI)) - 90.0F);
        player.setXRot((float) (-(Mth.atan2(dy, horizontalDistance) * (180.0 / Math.PI))));

        net.minecraft.world.phys.HitResult hit = player.pick(4.5, 1.0F, false);
        if (kind == ResourceKind.WOOD
                && hit instanceof net.minecraft.world.phys.BlockHitResult blockHit
                && client.level.getBlockState(blockHit.getBlockPos()).is(BlockTags.LOGS)
                && activeTreeLogs.contains(blockHit.getBlockPos())
                && !blockHit.getBlockPos().equals(targetBlock)) {
            targetBlock = blockHit.getBlockPos();
            target = Vec3.atCenterOf(targetBlock);
            dx = target.x - player.getX();
            dy = target.y - player.getEyeY();
            dz = target.z - player.getZ();
            horizontalDistance = Math.sqrt(dx * dx + dz * dz);
            player.setYRot((float) (Mth.atan2(dz, dx) * (180.0 / Math.PI)) - 90.0F);
            player.setXRot((float) (-(Mth.atan2(dy, horizontalDistance) * (180.0 / Math.PI))));
        }

        net.minecraft.core.Direction hitFace = hit instanceof net.minecraft.world.phys.BlockHitResult blockHit
                ? blockHit.getDirection()
                : net.minecraft.core.Direction.UP;
        if (!targetBlock.equals(activelyMinedBlock)) {
            stopBreaking(client);
            client.gameMode.startDestroyBlock(targetBlock, hitFace);
            activelyMinedBlock = targetBlock;
        } else {
            client.gameMode.continueDestroyBlock(targetBlock, hitFace);
        }

        miningTicks++;
        if (miningTicks > MAX_MINING_TICKS) {
            stop(client, "Не удалось добыть " + resourceName() + " за отведённое время.");
        }
    }

    private static boolean advanceToNextTreeBlock(Minecraft client) {
        while (!pendingTreeTargets.isEmpty()) {
            BlockPos next = pendingTreeTargets.removeFirst();
            if (!client.level.getBlockState(next).is(BlockTags.LOGS)) {
                continue;
            }
            List<BlockPos> route = TreePathfinder.findPath(
                    client.level, client.player.blockPosition(), next);
            if (route.isEmpty()) {
                continue;
            }
            targetBlock = next;
            path = route;
            pathIndex = route.size() > 1 ? 1 : 0;
            miningTicks = 0;
            state = State.WALKING;
            stuckTicks = 0;
            lastPosition = client.player.position();
            tell(client, "Перехожу к следующему бревну дерева.");
            return true;
        }
        return false;
    }

    private static List<BlockPos> findWoodCluster(Level level, BlockPos seed) {
        ArrayDeque<BlockPos> queue = new ArrayDeque<>();
        Set<BlockPos> visited = new HashSet<>();
        List<BlockPos> cluster = new ArrayList<>();
        queue.add(seed);
        visited.add(seed);

        while (!queue.isEmpty() && cluster.size() < 512) {
            BlockPos current = queue.removeFirst();
            if (!level.getBlockState(current).is(BlockTags.LOGS)) {
                continue;
            }
            cluster.add(current);
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        if (dx == 0 && dy == 0 && dz == 0) {
                            continue;
                        }
                        BlockPos neighbor = current.offset(dx, dy, dz);
                        if (visited.add(neighbor)
                                && neighbor.distManhattan(seed) <= 24
                                && level.hasChunkAt(neighbor)
                                && level.getBlockState(neighbor).is(BlockTags.LOGS)) {
                            queue.add(neighbor);
                        }
                    }
                }
            }
        }

        cluster.sort(java.util.Comparator
                .comparingInt((BlockPos pos) -> pos.getY())
                .thenComparingInt(pos -> pos.distManhattan(seed)));
        return cluster;
    }

    private static List<BlockPos> findTargetCandidates(Level level, BlockPos center, ResourceKind resourceKind) {
        java.util.PriorityQueue<TargetCandidate> nearest =
                new java.util.PriorityQueue<>(java.util.Comparator.comparingDouble(TargetCandidate::distance).reversed());
        int minY = Math.max(level.getMinY(), center.getY() - 32);
        int maxY = Math.min(level.getMaxY() - 1, center.getY() + 48);

        for (int x = center.getX() - SEARCH_RADIUS; x <= center.getX() + SEARCH_RADIUS; x++) {
            for (int z = center.getZ() - SEARCH_RADIUS; z <= center.getZ() + SEARCH_RADIUS; z++) {
                if ((x - center.getX()) * (x - center.getX())
                        + (z - center.getZ()) * (z - center.getZ()) > SEARCH_RADIUS * SEARCH_RADIUS) {
                    continue;
                }
                if (!level.hasChunkAt(new BlockPos(x, center.getY(), z))) {
                    continue;
                }
                for (int y = minY; y <= maxY; y++) {
                    BlockPos candidate = new BlockPos(x, y, z);
                    if (!isTarget(level.getBlockState(candidate), resourceKind)
                            || (resourceKind == ResourceKind.STONE
                            && (y < center.getY() - 2 || !hasExposedSide(level, candidate)))) {
                        continue;
                    }
                    double distance = center.distSqr(candidate);
                    nearest.add(new TargetCandidate(candidate, distance));
                    if (nearest.size() > MAX_TARGET_CANDIDATES) {
                        nearest.remove();
                    }
                }
            }
        }
        return nearest.stream()
                .sorted(java.util.Comparator.comparingDouble(TargetCandidate::distance))
                .map(TargetCandidate::position)
                .toList();
    }

    private static boolean hasExposedSide(Level level, BlockPos target) {
        for (net.minecraft.core.Direction direction : net.minecraft.core.Direction.Plane.HORIZONTAL) {
            BlockPos neighbor = target.relative(direction);
            if (level.hasChunkAt(neighbor)
                    && level.getBlockState(neighbor).getCollisionShape(level, neighbor).isEmpty()) {
                return true;
            }
        }
        return false;
    }

    private static boolean isTarget(net.minecraft.world.level.block.state.BlockState state, ResourceKind resourceKind) {
        return switch (resourceKind) {
            case WOOD -> state.is(BlockTags.LOGS);
            case STONE -> state.is(Blocks.STONE) || state.is(Blocks.DEEPSLATE);
        };
    }

    private static boolean isTargetGone(net.minecraft.world.level.block.state.BlockState state) {
        return kind == ResourceKind.WOOD
                ? !state.is(BlockTags.LOGS)
                : !state.is(Blocks.STONE) && !state.is(Blocks.DEEPSLATE);
    }

    private static boolean selectPickaxe(Minecraft client) {
        for (int slot = 0; slot < 9; slot++) {
            ItemStack stack = client.player.getInventory().getItem(slot);
            if (stack.is(ItemTags.PICKAXES)) {
                selectedHotbarSlotBeforeTask = client.player.getInventory().getSelectedSlot();
                client.player.getInventory().setSelectedSlot(slot);
                return true;
            }
        }
        return false;
    }

    private static void restoreSelectedSlot(Minecraft client) {
        if (selectedHotbarSlotBeforeTask >= 0 && client.player != null) {
            client.player.getInventory().setSelectedSlot(selectedHotbarSlotBeforeTask);
        }
        selectedHotbarSlotBeforeTask = -1;
    }

    private static String resourceName() {
        return kind == ResourceKind.STONE ? "камень" : "дерево";
    }

    public static boolean isActive() {
        return state != State.IDLE;
    }

    public static boolean completedSuccessfully() {
        return completedSuccessfully;
    }

    public static String getStatus() {
        return switch (state) {
            case IDLE -> "Сейчас нет активной задачи.";
            case WALKING -> "Иду за " + resourceName() + ": шаг " + (pathIndex + 1) + " из " + path.size() + ".";
            case MINING -> "Добываю " + resourceName() + ".";
        };
    }

    public static void stop(Minecraft client, String message) {
        releaseInputs(client);
        stopBreaking(client);
        boolean wasActive = state != State.IDLE;
        state = State.IDLE;
        path = List.of();
        pathIndex = 0;
        targetBlock = null;
        stuckTicks = 0;
        miningTicks = 0;
        lastPosition = null;
        restoreSelectedSlot(client);
        kind = null;
        pendingTreeTargets.clear();
        activeTreeLogs.clear();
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
        client.options.keySprint.setDown(false);
    }

    private static void releaseAttack(Minecraft client) {
        client.options.keyAttack.setDown(false);
    }

    private static void stopBreaking(Minecraft client) {
        if (activelyMinedBlock != null && client.gameMode != null) {
            client.gameMode.stopDestroyBlock();
        }
        activelyMinedBlock = null;
    }

    private static void tell(Minecraft client, String message) {
        if (client.player != null) {
            client.player.sendSystemMessage(Component.literal(message));
        }
    }

    private record TargetCandidate(BlockPos position, double distance) {
    }
}
