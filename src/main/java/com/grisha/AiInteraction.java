package com.grisha;

import com.grisha.path.MinecraftPathWorld;
import com.grisha.path.PathPlanner;
import com.grisha.path.RouteStep;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Обработка клика палочкой по блоку: выбирает ближайшего Гришу, подбирает
 * достижимую цель рядом с кликнутым блоком и запускает взвешенный A*.
 */
public final class AiInteraction {
    /** Сколько ближайших клеток-кандидатов максимум проверять планировщиком. */
    private static final int MAX_GOAL_ATTEMPTS = 16;

    private AiInteraction() {
    }

    public static InteractionResult onUseBlock(Player player, Level level, InteractionHand hand, BlockHitResult hit) {
        if (player.getItemInHand(hand).getItem() != Items.STICK) {
            return InteractionResult.PASS;
        }
        if (level.isClientSide() || !(level instanceof ServerLevel serverLevel)
            || !(player instanceof ServerPlayer serverPlayer)) {
            return InteractionResult.PASS;
        }
        if (player.isSpectator()) {
            return InteractionResult.PASS;
        }
        handleClick(serverLevel, serverPlayer, hit);
        return InteractionResult.SUCCESS_SERVER;
    }

    private static void handleClick(ServerLevel level, ServerPlayer player, BlockHitResult hit) {
        Vec3 playerPos = player.position();
        AABB search = new AABB(playerPos.x - 96.0, playerPos.y - 48.0, playerPos.z - 96.0,
            playerPos.x + 96.0, playerPos.y + 48.0, playerPos.z + 96.0);
        List<GrishaEntity> grishas = level.getEntitiesOfClass(GrishaEntity.class, search);
        if (grishas.isEmpty()) {
            player.sendSystemMessage(Component.literal("Гриша не найден. Создай его командой /ai spawn."));
            return;
        }

        GrishaEntity grisha = grishas.get(0);
        double bestDistance = Double.MAX_VALUE;
        for (GrishaEntity candidate : grishas) {
            double distance = candidate.distanceToSqr(player);
            if (distance < bestDistance) {
                bestDistance = distance;
                grisha = candidate;
            }
        }

        BlockPos clicked = hit.getBlockPos();
        Direction face = hit.getDirection();
        MinecraftPathWorld world = new MinecraftPathWorld(level);

        BlockPos feet = BlockPos.containing(grisha.getX(), grisha.getY() + 1.0E-3, grisha.getZ());
        if (!grisha.onGround() || !world.isStandable(feet.getX(), feet.getY(), feet.getZ())) {
            player.sendSystemMessage(Component.literal(
                "Гриша сейчас не стоит на земле — подожди секунду и кликни снова."));
            return;
        }

        List<BlockPos> candidates = collectGoalCandidates(world, clicked, face);
        if (candidates.isEmpty()) {
            player.sendSystemMessage(Component.literal("Рядом с этим блоком нет места, куда можно встать."));
            return;
        }

        List<RouteStep> foundPath = null;
        BlockPos foundGoal = null;
        int attempts = 0;
        for (BlockPos goal : candidates) {
            if (attempts >= MAX_GOAL_ATTEMPTS) {
                break;
            }
            if (goal.equals(feet)) {
                player.sendSystemMessage(Component.literal("Гриша уже на месте."));
                return;
            }
            attempts++;
            List<RouteStep> path = PathPlanner.findPath(world, feet.getX(), feet.getY(), feet.getZ(),
                goal.getX(), goal.getY(), goal.getZ());
            if (path != null) {
                foundPath = path;
                foundGoal = goal;
                break;
            }
        }

        if (foundPath == null) {
            player.sendSystemMessage(Component.literal("Гриша не смог найти путь к этому месту."));
            return;
        }

        grisha.setRoute(foundPath, foundGoal);
        final int steps = foundPath.size() - 1;
        player.sendSystemMessage(Component.literal("Гриша строит маршрут: шагов " + steps + "."));
    }

    /**
     * Клетки, где можно встать рядом с кликнутым блоком, в порядке приоритета:
     * сначала клетка над блоком и клетка перед кликнутой гранью, затем ближайшие
     * подходящие клетки в радиусе 2 блоков.
     */
    private static List<BlockPos> collectGoalCandidates(MinecraftPathWorld world, BlockPos clicked, Direction face) {
        List<BlockPos> ordered = new ArrayList<>();
        Set<BlockPos> seen = new LinkedHashSet<>();

        BlockPos above = clicked.above();
        BlockPos inFront = clicked.relative(face);
        addIfStandable(world, ordered, seen, above);
        addIfStandable(world, ordered, seen, inFront);
        for (int dy = -1; dy <= 1; dy++) {
            addIfStandable(world, ordered, seen, above.offset(0, dy, 0));
        }

        // Точка на кликнутой грани (чуть снаружи блока) для сортировки кандидатов по близости.
        double fx = clicked.getX() + 0.5 + face.getStepX() * 0.5;
        double fy = clicked.getY() + 0.5 + face.getStepY() * 0.5;
        double fz = clicked.getZ() + 0.5 + face.getStepZ() * 0.5;

        List<BlockPos> around = new ArrayList<>();
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                for (int dy = -2; dy <= 2; dy++) {
                    BlockPos pos = clicked.offset(dx, dy, dz);
                    if (seen.contains(pos)) {
                        continue;
                    }
                    if (world.isStandable(pos.getX(), pos.getY(), pos.getZ())) {
                        around.add(pos);
                    }
                }
            }
        }
        around.sort(Comparator.comparingDouble(pos -> {
            double dx = pos.getX() + 0.5 - fx;
            double dy = pos.getY() - fy;
            double dz = pos.getZ() + 0.5 - fz;
            return dx * dx + dy * dy + dz * dz;
        }));
        ordered.addAll(around);
        return ordered;
    }

    private static void addIfStandable(MinecraftPathWorld world, List<BlockPos> ordered, Set<BlockPos> seen, BlockPos pos) {
        BlockPos immutable = pos.immutable();
        if (seen.add(immutable) && world.isStandable(immutable.getX(), immutable.getY(), immutable.getZ())) {
            ordered.add(immutable);
        }
    }
}
