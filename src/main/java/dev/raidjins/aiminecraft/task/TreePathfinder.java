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
    private static final int HORIZONTAL_LIMIT = 32;
    private static final int VERTICAL_LIMIT = 8;
    private static final int NODE_LIMIT = 6000;

    private TreePathfinder() {
    }

    static List<BlockPos> findPath(Level level, BlockPos start, BlockPos log) {
        Set<BlockPos> goals = new HashSet<>();
        for (BlockPos offset : List.of(
                new BlockPos(1, 0, 0), new BlockPos(-1, 0, 0),
                new BlockPos(0, 0, 1), new BlockPos(0, 0, -1))) {
            BlockPos goal = log.offset(offset);
            if (isStandable(level, goal)) {
                goals.add(goal);
            }
        }
        if (goals.isEmpty()) {
            return List.of();
        }

        BlockPos walkableStart = findNearbyStandable(level, start);
        if (walkableStart == null) {
            return List.of();
        }
        if (goals.contains(walkableStart)) {
            return List.of(walkableStart);
        }

        Map<BlockPos, Integer> costs = new HashMap<>();
        Map<BlockPos, BlockPos> previous = new HashMap<>();
        Set<BlockPos> visited = new HashSet<>();
        PriorityQueue<QueueNode> frontier = new PriorityQueue<>(Comparator.comparingInt(QueueNode::score));
        costs.put(walkableStart, 0);
        frontier.add(new QueueNode(walkableStart, heuristic(walkableStart, goals)));

        int expanded = 0;
        while (!frontier.isEmpty() && expanded < NODE_LIMIT) {
            BlockPos current = frontier.remove().position();
            if (!visited.add(current)) {
                continue;
            }
            expanded++;
            if (goals.contains(current)) {
                return reconstruct(previous, current);
            }

            for (BlockPos neighbor : neighbors(current)) {
                if (!withinBounds(walkableStart, neighbor) || !isStandable(level, neighbor)) {
                    continue;
                }
                int newCost = costs.get(current) + 1 + Math.abs(neighbor.getY() - current.getY());
                if (newCost >= costs.getOrDefault(neighbor, Integer.MAX_VALUE)) {
                    continue;
                }
                costs.put(neighbor, newCost);
                previous.put(neighbor, current);
                frontier.add(new QueueNode(neighbor, newCost + heuristic(neighbor, goals)));
            }
        }
        return List.of();
    }

    private static BlockPos findNearbyStandable(Level level, BlockPos origin) {
        if (isStandable(level, origin)) {
            return origin;
        }
        for (int offset = 1; offset <= 2; offset++) {
            BlockPos above = origin.above(offset);
            if (isStandable(level, above)) {
                return above;
            }
            BlockPos below = origin.below(offset);
            if (isStandable(level, below)) {
                return below;
            }
        }
        return null;
    }

    private static List<BlockPos> neighbors(BlockPos position) {
        List<BlockPos> result = new ArrayList<>(12);
        for (BlockPos horizontal : List.of(
                new BlockPos(1, 0, 0), new BlockPos(-1, 0, 0),
                new BlockPos(0, 0, 1), new BlockPos(0, 0, -1))) {
            BlockPos sameLevel = position.offset(horizontal);
            result.add(sameLevel);
            result.add(sameLevel.above());
            result.add(sameLevel.below());
        }
        return result;
    }

    private static boolean withinBounds(BlockPos start, BlockPos position) {
        return Math.abs(position.getX() - start.getX()) <= HORIZONTAL_LIMIT
                && Math.abs(position.getZ() - start.getZ()) <= HORIZONTAL_LIMIT
                && Math.abs(position.getY() - start.getY()) <= VERTICAL_LIMIT;
    }

    private static boolean isStandable(Level level, BlockPos feet) {
        if (!level.hasChunkAt(feet) || !level.hasChunkAt(feet.above(2))) {
            return false;
        }
        BlockState feetState = level.getBlockState(feet);
        BlockState headState = level.getBlockState(feet.above());
        BlockState floorState = level.getBlockState(feet.below());
        return feetState.getCollisionShape(level, feet).isEmpty()
                && headState.getCollisionShape(level, feet.above()).isEmpty()
                && !floorState.getCollisionShape(level, feet.below()).isEmpty()
                && feetState.getFluidState().isEmpty()
                && headState.getFluidState().isEmpty();
    }

    private static int heuristic(BlockPos position, Set<BlockPos> goals) {
        return goals.stream()
                .mapToInt(goal -> Math.abs(goal.getX() - position.getX())
                        + Math.abs(goal.getY() - position.getY())
                        + Math.abs(goal.getZ() - position.getZ()))
                .min()
                .orElse(Integer.MAX_VALUE);
    }

    private static List<BlockPos> reconstruct(Map<BlockPos, BlockPos> previous, BlockPos target) {
        List<BlockPos> path = new ArrayList<>();
        BlockPos current = target;
        path.add(current);
        while (previous.containsKey(current)) {
            current = previous.get(current);
            path.add(current);
        }
        java.util.Collections.reverse(path);
        return path;
    }

    private record QueueNode(BlockPos position, int score) {
    }
}
