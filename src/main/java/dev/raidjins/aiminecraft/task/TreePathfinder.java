package dev.raidjins.aiminecraft.task;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

final class TreePathfinder {
    private static final int HORIZONTAL_LIMIT = 96;
    private static final int VERTICAL_LIMIT = 32;
    private static final int NODE_LIMIT = 100000;
    private static final double HEURISTIC_WEIGHT = 1.5;
    private static final int MAX_JUMP_DISTANCE = 3;
    private static final double JUMP_ARC_HEIGHT = 1.25;

    private TreePathfinder() {
    }

    static List<BlockPos> findPath(Level level, BlockPos start, BlockPos log) {
        return positions(findRouteToLog(level, start, log));
    }

    static List<PathStep> findRouteToLog(Level level, BlockPos start, BlockPos log) {
        return findRouteToLog(level, start, log, Set.of());
    }

    static List<PathStep> findRouteToLog(
            Level level, BlockPos start, BlockPos log, Set<JumpEdge> failedJumps) {
        Set<BlockPos> goals = new HashSet<>();
        for (int dx = -4; dx <= 4; dx++) {
            for (int dz = -4; dz <= 4; dz++) {
                for (int dy = -4; dy <= 1; dy++) {
                    BlockPos goal = log.offset(dx, dy, dz);
                    if (withinReach(goal, log) && isStandable(level, goal)) {
                        goals.add(goal);
                    }
                }
            }
        }
        return findPathToGoals(level, start, goals, failedJumps);
    }

    static List<BlockPos> findPathToBlock(Level level, BlockPos start, BlockPos target) {
        return positions(findRouteToBlock(level, start, target));
    }

    static List<PathStep> findRouteToBlock(Level level, BlockPos start, BlockPos target) {
        return findRouteToBlock(level, start, target, Set.of());
    }

    static List<PathStep> findRouteToBlock(
            Level level, BlockPos start, BlockPos target, Set<JumpEdge> failedJumps) {
        Set<BlockPos> goals = new HashSet<>();
        for (int dx = -3; dx <= 3; dx++) {
            for (int dy = -3; dy <= 3; dy++) {
                for (int dz = -3; dz <= 3; dz++) {
                    int distanceSquared = dx * dx + dy * dy + dz * dz;
                    if (distanceSquared == 0 || distanceSquared > 9) {
                        continue;
                    }
                    BlockPos goal = target.offset(dx, dy, dz);
                    if (isStandable(level, goal)) {
                        goals.add(goal);
                    }
                }
            }
        }
        return findPathToGoals(level, start, goals, failedJumps);
    }

    private static List<PathStep> findPathToGoals(
            Level level, BlockPos start, Set<BlockPos> goals, Set<JumpEdge> failedJumps) {
        if (goals.isEmpty()) {
            return List.of();
        }

        BlockPos walkableStart = findNearbyStandable(level, start);
        if (walkableStart == null) {
            return List.of();
        }
        if (goals.contains(walkableStart)) {
            return List.of(new PathStep(walkableStart, MoveAction.START, walkableStart));
        }

        Map<BlockPos, Integer> costs = new HashMap<>();
        Map<BlockPos, PreviousMove> previous = new HashMap<>();
        PriorityQueue<QueueNode> frontier = new PriorityQueue<>(Comparator.comparingDouble(QueueNode::score));
        costs.put(walkableStart, 0);
        frontier.add(new QueueNode(walkableStart,
                HEURISTIC_WEIGHT * heuristic(walkableStart, goals), 0));

        int expanded = 0;
        while (!frontier.isEmpty() && expanded < NODE_LIMIT) {
            QueueNode currentNode = frontier.remove();
            BlockPos current = currentNode.position();
            if (currentNode.pathCost() != costs.getOrDefault(current, Integer.MAX_VALUE)) {
                continue;
            }
            expanded++;
            if (goals.contains(current)) {
                return reconstruct(previous, current);
            }

            for (Move move : neighbors(current)) {
                BlockPos neighbor = move.position();
                if (!withinBounds(walkableStart, neighbor)
                        || !isStandable(level, neighbor)
                        || isFailedJump(current, neighbor, move.action(), failedJumps)
                        || !canMove(level, current, move)) {
                    continue;
                }

                int newCost = costs.get(current) + move.cost();
                if (newCost >= costs.getOrDefault(neighbor, Integer.MAX_VALUE)) {
                    continue;
                }
                costs.put(neighbor, newCost);
                previous.put(neighbor, new PreviousMove(current, move.action()));
                frontier.add(new QueueNode(neighbor,
                        newCost + HEURISTIC_WEIGHT * heuristic(neighbor, goals), newCost));
            }
        }
        return List.of();
    }

    private static boolean isFailedJump(
            BlockPos from, BlockPos to, MoveAction action, Set<JumpEdge> failedJumps) {
        return (action == MoveAction.JUMP || action == MoveAction.PARKOUR_JUMP)
                && failedJumps.contains(new JumpEdge(from, to));
    }

    private static BlockPos findNearbyStandable(Level level, BlockPos origin) {
        for (int dy = 0; dy >= -2; dy--) {
            for (int radius = 0; radius <= 2; radius++) {
                for (int dx = -radius; dx <= radius; dx++) {
                    for (int dz = -radius; dz <= radius; dz++) {
                        if (Math.max(Math.abs(dx), Math.abs(dz)) != radius) {
                            continue;
                        }
                        BlockPos candidate = origin.offset(dx, dy, dz);
                        if (isStandable(level, candidate)) {
                            return candidate;
                        }
                    }
                }
            }
        }
        return null;
    }

    private static List<Move> neighbors(BlockPos position) {
        List<Move> result = new ArrayList<>(96);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) {
                    continue;
                }
                boolean diagonal = dx != 0 && dz != 0;
                for (int dy = -2; dy <= 1; dy++) {
                    MoveAction action = dy > 0 ? MoveAction.JUMP : dy < 0 ? MoveAction.DROP : MoveAction.WALK;
                    int cost = (diagonal ? 14 : 10) + switch (action) {
                        case START -> 0;
                        case WALK -> 0;
                        case JUMP -> 18 + dy * 12;
                        case DROP -> 6 + -dy * 8;
                        case PARKOUR_JUMP -> 30;
                    };
                    result.add(new Move(position.offset(dx, dy, dz), action, cost));
                }
            }
        }
        int maxJumpDistanceSquared = MAX_JUMP_DISTANCE * MAX_JUMP_DISTANCE;
        for (int dx = -MAX_JUMP_DISTANCE; dx <= MAX_JUMP_DISTANCE; dx++) {
            for (int dz = -MAX_JUMP_DISTANCE; dz <= MAX_JUMP_DISTANCE; dz++) {
                int distanceSquared = dx * dx + dz * dz;
                if (distanceSquared < 4 || distanceSquared > maxJumpDistanceSquared) {
                    continue;
                }
                int horizontalCost = (int) Math.ceil(Math.sqrt(distanceSquared) * 10);
                for (int dy = -1; dy <= 1; dy++) {
                    int extraDistanceCost = Math.max(0, distanceSquared - 4) * 20;
                    int cost = horizontalCost + 30 + extraDistanceCost + Math.abs(dy) * 15;
                    result.add(new Move(position.offset(dx, dy, dz), MoveAction.PARKOUR_JUMP, cost));
                }
            }
        }
        return result;
    }

    private static boolean canMove(Level level, BlockPos from, Move move) {
        BlockPos to = move.position();
        if (move.action() == MoveAction.PARKOUR_JUMP) {
            return canJump(level, from, to);
        }
        if (from.getX() != to.getX() && from.getZ() != to.getZ()) {
            BlockPos xCorner = new BlockPos(to.getX(), from.getY(), from.getZ());
            BlockPos zCorner = new BlockPos(from.getX(), from.getY(), to.getZ());
            BlockPos xCornerAtTo = new BlockPos(to.getX(), to.getY(), from.getZ());
            BlockPos zCornerAtTo = new BlockPos(from.getX(), to.getY(), to.getZ());
            if (!isPassable(level, xCorner) || !isPassable(level, zCorner)
                    || !isPassable(level, xCornerAtTo) || !isPassable(level, zCornerAtTo)) {
                return false;
            }
        }
        int fall = from.getY() - to.getY();
        if (fall > 1) {
            for (int y = to.getY() + 1; y < from.getY(); y++) {
                BlockPos between = new BlockPos(to.getX(), y, to.getZ());
                if (!isPassable(level, between)) {
                    return false;
                }
            }
        }
        return isSafeFloor(level, to.below());
    }

    private static boolean canJump(Level level, BlockPos from, BlockPos to) {
        double dx = to.getX() - from.getX();
        double dz = to.getZ() - from.getZ();
        double horizontalDistance = Math.sqrt(dx * dx + dz * dz);
        if (Math.abs(to.getY() - from.getY()) > 1 || horizontalDistance > MAX_JUMP_DISTANCE) {
            return false;
        }

        int samples = (int) Math.ceil(horizontalDistance * 4);
        double[][] bodySamples = {
                {0.0, 0.0}, {0.28, 0.0}, {-0.28, 0.0}, {0.0, 0.28}, {0.0, -0.28},
                {0.2, 0.2}, {0.2, -0.2}, {-0.2, 0.2}, {-0.2, -0.2}
        };
        for (int sample = 1; sample < samples; sample++) {
            double progress = sample / (double) samples;
            double x = from.getX() + 0.5 + dx * progress;
            double z = from.getZ() + 0.5 + dz * progress;
            double y = from.getY() + (to.getY() - from.getY()) * progress
                    + JUMP_ARC_HEIGHT * 4 * progress * (1 - progress);
            for (double[] offset : bodySamples) {
                BlockPos feet = new BlockPos(
                        (int) Math.floor(x + offset[0]), (int) Math.floor(y),
                        (int) Math.floor(z + offset[1]));
                if (!isPassable(level, feet)) {
                    return false;
                }
            }
        }
        return isSafeFloor(level, to.below());
    }

    private static boolean isPassable(Level level, BlockPos position) {
        return level.hasChunkAt(position)
                && level.getBlockState(position).getCollisionShape(level, position).isEmpty()
                && level.getBlockState(position.above()).getCollisionShape(level, position.above()).isEmpty();
    }

    private static boolean isSafeFloor(Level level, BlockPos floor) {
        if (!level.hasChunkAt(floor)) {
            return false;
        }
        BlockState state = level.getBlockState(floor);
        return state.getFluidState().isEmpty()
                && !state.is(net.minecraft.world.level.block.Blocks.WATER)
                && !state.is(net.minecraft.world.level.block.Blocks.LAVA)
                && !state.is(net.minecraft.world.level.block.Blocks.FIRE)
                && !state.is(net.minecraft.world.level.block.Blocks.POWDER_SNOW)
                && !state.is(net.minecraft.world.level.block.Blocks.MAGMA_BLOCK)
                && !state.is(net.minecraft.world.level.block.Blocks.CAMPFIRE)
                && !state.is(net.minecraft.world.level.block.Blocks.SOUL_CAMPFIRE)
                && !state.is(net.minecraft.world.level.block.Blocks.CACTUS);
    }

    private static boolean withinBounds(BlockPos start, BlockPos position) {
        return Math.abs(position.getX() - start.getX()) <= HORIZONTAL_LIMIT
                && Math.abs(position.getZ() - start.getZ()) <= HORIZONTAL_LIMIT
                && Math.abs(position.getY() - start.getY()) <= VERTICAL_LIMIT;
    }

    private static boolean isStandable(Level level, BlockPos feet) {
        if (!level.hasChunkAt(feet) || !level.hasChunkAt(feet.above())) {
            return false;
        }
        BlockState feetState = level.getBlockState(feet);
        BlockState headState = level.getBlockState(feet.above());
        BlockState floorState = level.getBlockState(feet.below());
        return feetState.getCollisionShape(level, feet).isEmpty()
                && headState.getCollisionShape(level, feet.above()).isEmpty()
                && !floorState.getCollisionShape(level, feet.below()).isEmpty()
                && isSafeFloor(level, feet.below())
                && feetState.getFluidState().isEmpty()
                && headState.getFluidState().isEmpty();
    }

    private static int heuristic(BlockPos position, Set<BlockPos> goals) {
        return goals.stream()
                .mapToInt(goal -> {
                    int dx = Math.abs(goal.getX() - position.getX());
                    int dz = Math.abs(goal.getZ() - position.getZ());
                    int diagonal = Math.min(dx, dz);
                    return diagonal * 14 + (Math.max(dx, dz) - diagonal) * 10
                            + Math.abs(goal.getY() - position.getY()) * 10;
                })
                .min()
                .orElse(Integer.MAX_VALUE);
    }

    private static List<PathStep> reconstruct(Map<BlockPos, PreviousMove> previous, BlockPos target) {
        List<PathStep> path = new ArrayList<>();
        BlockPos current = target;
        while (previous.containsKey(current)) {
            PreviousMove move = previous.get(current);
            path.add(new PathStep(current, move.action(), move.from()));
            current = move.from();
        }
        path.add(new PathStep(current, MoveAction.START, current));
        java.util.Collections.reverse(path);
        return path;
    }

    private static List<BlockPos> positions(List<PathStep> route) {
        return route.stream().map(PathStep::position).toList();
    }

    private record QueueNode(BlockPos position, double score, int pathCost) {
    }

    private record Move(BlockPos position, MoveAction action, int cost) {
    }

    private record PreviousMove(BlockPos from, MoveAction action) {
    }

    enum MoveAction {
        START,
        WALK,
        JUMP,
        DROP,
        PARKOUR_JUMP
    }

    record PathStep(BlockPos position, MoveAction action, BlockPos from) {
    }

    record JumpEdge(BlockPos from, BlockPos to) {
    }

    private static boolean withinReach(BlockPos first, BlockPos second) {
        double dx = first.getX() - second.getX();
        double dy = first.getY() - second.getY();
        double dz = first.getZ() - second.getZ();
        return dx * dx + dy * dy + dz * dz <= 20.25;
    }
}
