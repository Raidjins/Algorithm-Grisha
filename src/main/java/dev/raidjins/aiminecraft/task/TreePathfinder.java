package dev.raidjins.aiminecraft.task;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

final class TreePathfinder {
    private static final int HORIZONTAL_LIMIT = 96;
    private static final int VERTICAL_LIMIT = 32;
    private static final int NODE_LIMIT = 100000;

    private TreePathfinder() {
    }

    static List<BlockPos> findPath(Level level, BlockPos start, BlockPos log) {
        Set<BlockPos> goals = new HashSet<>();
        for (Direction direction : Direction.Plane.HORIZONTAL) {
            BlockPos offset = new BlockPos(direction.getStepX(), 0, direction.getStepZ());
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

            for (Move move : neighbors(current)) {
                BlockPos neighbor = move.position();
                if (!withinBounds(walkableStart, neighbor)
                        || !isStandable(level, neighbor)
                        || !canMove(level, current, neighbor)) {
                    continue;
                }
                int newCost = costs.get(current) + move.cost();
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
        List<Move> result = new ArrayList<>(24);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) {
                    continue;
                }
                boolean diagonal = dx != 0 && dz != 0;
                for (int dy = -2; dy <= 2; dy++) {
                    int cost = diagonal ? 14 : 10;
                    if (dy > 0) {
                        cost += dy * 12;
                    } else if (dy < 0) {
                        cost += dy * -2;
                    }
                    result.add(new Move(position.offset(dx, dy, dz), cost));
                }
            }
        }
        return result;
    }

    private static boolean canMove(Level level, BlockPos from, BlockPos to) {
        if (from.getX() != to.getX() && from.getZ() != to.getZ()) {
            BlockPos xCorner = new BlockPos(to.getX(), from.getY(), from.getZ());
            BlockPos zCorner = new BlockPos(from.getX(), from.getY(), to.getZ());
            if (!isPassable(level, xCorner) || !isPassable(level, zCorner)) {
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

    private record Move(BlockPos position, int cost) {
    }
}
