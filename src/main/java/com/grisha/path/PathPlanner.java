package com.grisha.path;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

/**
 * Action-based Weighted A*: f(n) = g(n) + weight * h(n).
 *
 * <p>Узел поиска — стоячая точка: колонка (x, z) и высота ног, кратная 1/16 блока.
 * Рёбра задаются не «соседями», а действиями {@link PathAction}: шаг (в т.ч. подъём
 * на плиту/ступеньку не выше 0.6), прыжок вверх, спуск с края, прыжок через пропасть
 * на ту же высоту / вверх / вниз. У каждого действия своя стоимость и своя проверка
 * выполнимости по коллизионным коробкам блоков.</p>
 *
 * <p>Эвристика h = sqrt(dx² + dz²) + 0.25·|dy| допустима (не превышает стоимости любого
 * действия), а множитель weight &gt; 1 делает поиск жаднее и быстрее: по теории
 * взвешенного A* найденный путь не дороже оптимального более чем в weight раз.</p>
 */
public final class PathPlanner {
    public static final double DEFAULT_WEIGHT = 1.5;
    public static final int DEFAULT_MAX_EXPANSIONS = 12000;
    /** Вес вертикальной составляющей эвристики (не больше минимальной удельной цены подъёма/спуска). */
    public static final double VERTICAL_HEURISTIC = 0.25;

    private static final PathAction[] ACTIONS = PathAction.values();

    private PathPlanner() {
    }

    /** Совместимый вариант: старт и цель на высоте целых блоков (ноги на y). */
    public static List<RouteStep> findPath(PathWorld world, int sx, int sy, int sz, int gx, int gy, int gz) {
        return findPath(world, Spot.at(sx, sy * 16, sz), Spot.at(gx, gy * 16, gz),
            DEFAULT_WEIGHT, DEFAULT_MAX_EXPANSIONS);
    }

    public static List<RouteStep> findPath(PathWorld world, Spot start, Spot goal) {
        return findPath(world, start, goal, DEFAULT_WEIGHT, DEFAULT_MAX_EXPANSIONS);
    }

    /** Ищет маршрут от стартовой стоячей точки до целевой. */
    public static List<RouteStep> findPath(PathWorld world, Spot start, Spot goal,
                                           double weight, int maxExpansions) {
        // За время одного поиска каждая клетка мира читается не больше одного раза,
        // а стоячие высоты колонок кэшируются по полосам.
        SearchWorld cached = new SearchWorld(world);
        if (!PathGeometry.isStanding(cached, start.x(), start.z(), start.h16())
            || !PathGeometry.isStanding(cached, goal.x(), goal.z(), goal.h16())) {
            return null;
        }
        if (start.x() == goal.x() && start.z() == goal.z() && start.h16() == goal.h16()) {
            return List.of(RouteStep.at(start.x(), start.h16(), start.z(), RouteStep.MoveType.WALK));
        }

        Map<Long, Double> bestG = new HashMap<>();
        Set<Long> closed = new HashSet<>();
        PriorityQueue<Node> open = new PriorityQueue<>(
            Comparator.comparingDouble((Node n) -> n.f)
                .thenComparingDouble((Node n) -> -n.g)
        );

        bestG.put(key(start.x(), start.h16(), start.z()), 0.0);
        open.add(new Node(start.x(), start.h16(), start.z(), 0.0,
            weight * heuristic(start.x(), start.h16(), start.z(), goal.x(), goal.h16(), goal.z()),
            null, RouteStep.MoveType.WALK));

        int expansions = 0;
        Node goalNode = null;

        while (!open.isEmpty() && expansions < maxExpansions) {
            Node current = open.poll();
            long currentKey = key(current.x, current.h16, current.z);
            Double currentBest = bestG.get(currentKey);
            if (currentBest == null || current.g > currentBest) {
                continue; // устаревшая запись в очереди
            }
            if (!closed.add(currentKey)) {
                continue;
            }
            expansions++;

            if (current.x == goal.x() && current.z == goal.z() && current.h16 == goal.h16()) {
                goalNode = current;
                break;
            }

            PathAction.Sink sink = (nx, nh16, nz, type, stepCost) ->
                tryPush(bestG, closed, open, current, nx, nh16, nz, type, stepCost,
                    goal.x(), goal.h16(), goal.z(), weight);
            for (PathAction action : ACTIONS) {
                action.expand(cached, current.x, current.h16, current.z, sink);
            }
        }

        if (goalNode == null) {
            return null;
        }
        return reconstruct(goalNode);
    }

    private static void tryPush(Map<Long, Double> bestG, Set<Long> closed, PriorityQueue<Node> open,
                                Node parent, int x, int h16, int z, RouteStep.MoveType type, double stepCost,
                                int gx, int gh16, int gz, double weight) {
        long k = key(x, h16, z);
        if (closed.contains(k)) {
            return;
        }
        double newG = parent.g + stepCost;
        Double old = bestG.get(k);
        if (old == null || newG < old) {
            bestG.put(k, newG);
            double f = newG + weight * heuristic(x, h16, z, gx, gh16, gz);
            open.add(new Node(x, h16, z, newG, f, parent, type));
        }
    }

    private static List<RouteStep> reconstruct(Node goal) {
        List<RouteStep> reversed = new ArrayList<>();
        Node node = goal;
        while (node != null) {
            reversed.add(RouteStep.at(node.x, node.h16, node.z, node.moveType));
            node = node.parent;
        }
        Collections.reverse(reversed);
        return reversed;
    }

    static double heuristic(int x, int h16, int z, int gx, int gh16, int gz) {
        double dx = gx - x;
        double dz = gz - z;
        return Math.sqrt(dx * dx + dz * dz) + VERTICAL_HEURISTIC * Math.abs(gh16 - h16) / 16.0;
    }

    private static long key(int x, int h16, int z) {
        return (((long) x & 0xFFFFFFL) << 40)
            | (((long) z & 0xFFFFFFL) << 16)
            | ((long) h16 & 0xFFFFL);
    }

    private static final class Node {
        final int x;
        final int h16;
        final int z;
        final double g;
        final double f;
        final Node parent;
        final RouteStep.MoveType moveType;

        Node(int x, int h16, int z, double g, double f, Node parent, RouteStep.MoveType moveType) {
            this.x = x;
            this.h16 = h16;
            this.z = z;
            this.g = g;
            this.f = f;
            this.parent = parent;
            this.moveType = moveType;
        }
    }
}
