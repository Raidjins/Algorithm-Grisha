package com.grisha;

import com.grisha.path.MinecraftPathWorld;
import com.grisha.path.PathGeometry;
import com.grisha.path.PathPlanner;
import com.grisha.path.RouteStep;
import com.grisha.path.Spot;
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
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Обработка клика палочкой по блоку: выбирает ближайшего Гришу, подбирает
 * достижимую стоячую точку рядом с кликнутым блоком (включая верх неполных блоков:
 * плит, ступеней, люков, заборов) и запускает взвешенный A*.
 */
public final class AiInteraction {
    /** Сколько ближайших стоячих точек-кандидатов максимум проверять планировщиком. */
    private static final int MAX_GOAL_ATTEMPTS = 20;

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

        Spot start = grisha.onGround()
            ? PathGeometry.findStandingSpot(world, grisha.getX(), grisha.getY(), grisha.getZ())
            : null;
        if (start == null) {
            player.sendSystemMessage(Component.literal(
                "Гриша сейчас не стоит на земле — подожди секунду и кликни снова."));
            return;
        }

        List<Spot> candidates = collectGoalCandidates(world, clicked, face);
        if (candidates.isEmpty()) {
            player.sendSystemMessage(Component.literal("Рядом с этим блоком нет места, куда можно встать."));
            return;
        }

        List<RouteStep> foundPath = null;
        Spot foundGoal = null;
        int attempts = 0;
        for (Spot goal : candidates) {
            if (attempts >= MAX_GOAL_ATTEMPTS) {
                break;
            }
            if (goal.equals(start)) {
                player.sendSystemMessage(Component.literal("Гриша уже на месте."));
                return;
            }
            attempts++;
            List<RouteStep> path = PathPlanner.findPath(world, start, goal);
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

        // Новый приказ палочкой заменяет режим следования за игроком.
        grisha.cancelFollowing();
        grisha.setRoute(foundPath, foundGoal);
        final int steps = foundPath.size() - 1;
        player.sendSystemMessage(Component.literal("Гриша строит маршрут: шагов " + steps + "."));
    }

    /**
     * Стоячие точки (колонка + дробная высота ног) рядом с кликнутым блоком в порядке приоритета:
     * верх кликнутого блока (в т.ч. плиты, люка, забора), клетка перед кликнутой гранью,
     * затем ближайшие подходящие точки в радиусе 2 блоков по горизонтали.
     */
    private static List<Spot> collectGoalCandidates(MinecraftPathWorld world, BlockPos clicked, Direction face) {
        List<Spot> ordered = new ArrayList<>();
        Set<Spot> seen = new HashSet<>();
        int baseH16 = clicked.getY() * 16;

        // 1. Верх кликнутого блока: его колонка, высоты от основания блока до верха забора (1.5).
        addHeightsDescending(world, ordered, seen, clicked.getX(), clicked.getZ(), baseH16, baseH16 + 24);

        // 2. Колонка перед кликнутой гранью: пол на уровне низа блока (или чуть ниже) и рядом.
        BlockPos inFront = clicked.relative(face);
        List<Spot> front = new ArrayList<>();
        int[] frontHeights = world.standingHeights(inFront.getX(), inFront.getZ(), baseH16 - 16, baseH16 + 24);
        for (int h16 : frontHeights) {
            Spot spot = Spot.at(inFront.getX(), h16, inFront.getZ());
            if (!seen.contains(spot)) {
                front.add(spot);
            }
        }
        front.sort(Comparator.comparingInt(spot -> Math.abs(spot.h16() - baseH16)));
        for (Spot spot : front) {
            if (seen.add(spot)) {
                ordered.add(spot);
            }
        }

        // Точка на кликнутой грани (чуть снаружи блока) для сортировки кандидатов по близости.
        double fx = clicked.getX() + 0.5 + face.getStepX() * 0.5;
        double fy = clicked.getY() + 0.5 + face.getStepY() * 0.5;
        double fz = clicked.getZ() + 0.5 + face.getStepZ() * 0.5;

        // 3. Все остальные стоячие точки в колонках радиуса 2 и по высоте ±2 блока от кликнутого.
        List<Spot> around = new ArrayList<>();
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                int x = clicked.getX() + dx;
                int z = clicked.getZ() + dz;
                int[] heights = world.standingHeights(x, z, baseH16 - 32, baseH16 + 32);
                for (int h16 : heights) {
                    Spot spot = Spot.at(x, h16, z);
                    if (!seen.contains(spot)) {
                        around.add(spot);
                    }
                }
            }
        }
        around.sort(Comparator.comparingDouble((Spot spot) -> {
            double dx = spot.centerX() - fx;
            double dy = spot.feetY() - fy;
            double dz = spot.centerZ() - fz;
            return dx * dx + dy * dy + dz * dz;
        }));
        for (Spot spot : around) {
            if (seen.add(spot)) {
                ordered.add(spot);
            }
        }
        return ordered;
    }

    private static void addHeightsDescending(MinecraftPathWorld world, List<Spot> ordered, Set<Spot> seen,
                                             int x, int z, int minH16, int maxH16) {
        int[] heights = world.standingHeights(x, z, minH16, maxH16);
        for (int i = heights.length - 1; i >= 0; i--) {
            Spot spot = Spot.at(x, heights[i], z);
            if (seen.add(spot)) {
                ordered.add(spot);
            }
        }
    }
}
