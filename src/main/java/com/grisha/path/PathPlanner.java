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
 * <p>Узел поиска — клетка, в которой Гриша стоит ногами. Рёбра задаются не «соседями»,
 * а действиями {@link PathAction}: шаг, прыжок вверх, спуск с края, прыжок через пропасть
 * на ту же высоту / вверх / вниз. У каждого действия своя стоимость и своя проверка
 * выполнимости (включая баллистику прыжка).</p>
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

    public static List<RouteStep> findPath(PathWorld world, int sx, int sy, int sz, int gx, int gy, int gz) {
        return findPath(world, sx, sy, sz, gx, gy, gz, DEFAULT_WEIGHT, DEFAULT_MAX_EXPANSIONS);
    }

    /**
     * Ищет маршрут от стартовой клетки до целевой.
     *
     * @return список шагов, начиная со стартовой клетки (первый элемент — старт, последний — цель),
     *         либо {@code null}, если путь не найден.
     */
    public static List<RouteStep> findPath(PathWorld world, int sx, int sy, int sz,
                                           int gx, int gy, int gz, double weight, int maxExpansions) {
        if (!world.isStandable(sx, sy, sz) || !world.isStandable(gx, gy, gz)) {
            return null;
        }
        if (sx == gx && sy == gy && sz == gz) {
            return List.of(new RouteStep(sx, sy, sz, RouteStep.MoveType.WALK));
        }

        // За время одного поиска каждая клетка читается из мира не больше одного раза.
        PathWorld cached = new CachedWorld(world);
        Map<Long, Double> bestG = new HashMap<>();
        Set<Long> closed = new HashSet<>();
        PriorityQueue<Node> open = new PriorityQueue<>(
            Comparator.comparingDouble((Node n) -> n.f)
                .thenComparingDouble((Node n) -> -n.g)
        );

        bestG.put(key(sx, sy, sz), 0.0);
        open.add(new Node(sx, sy, sz, 0.0, weight * heuristic(sx, sy, sz, gx, gy, gz), null, RouteStep.MoveType.WALK));

        int expansions = 0;
        Node goalNode = null;

        while (!open.isEmpty() && expansions < maxExpansions) {
            Node current = open.poll();
            long currentKey = key(current.x, current.y, current.z);
            Double currentBest = bestG.get(currentKey);
            if (currentBest == null || current.g > currentBest) {
                continue; // устаревшая запись в очереди
            }
            if (!closed.add(currentKey)) {
                continue;
            }
            expansions++;

            if (current.x == gx && current.y == gy && current.z == gz) {
                goalNode = current;
                break;
            }

            PathAction.Sink sink = (nx, ny, nz, type, stepCost) ->
                tryPush(bestG, closed, open, current, nx, ny, nz, type, stepCost, gx, gy, gz, weight);
            for (PathAction action : ACTIONS) {
                action.expand(cached, current.x, current.y, current.z, sink);
            }
        }

        if (goalNode == null) {
            return null;
        }
        return reconstruct(goalNode);
    }

    private static void tryPush(Map<Long, Double> bestG, Set<Long> closed, PriorityQueue<Node> open,
                                Node parent, int x, int y, int z, RouteStep.MoveType type, double stepCost,
                                int gx, int gy, int gz, double weight) {
        long k = key(x, y, z);
        if (closed.contains(k)) {
            return;
        }
        double newG = parent.g + stepCost;
        Double old = bestG.get(k);
        if (old == null || newG < old) {
            bestG.put(k, newG);
            double f = newG + weight * heuristic(x, y, z, gx, gy, gz);
            open.add(new Node(x, y, z, newG, f, parent, type));
        }
    }

    private static List<RouteStep> reconstruct(Node goal) {
        List<RouteStep> reversed = new ArrayList<>();
        Node node = goal;
        while (node != null) {
            reversed.add(new RouteStep(node.x, node.y, node.z, node.moveType));
            node = node.parent;
        }
        Collections.reverse(reversed);
        return reversed;
    }

    static double heuristic(int x, int y, int z, int gx, int gy, int gz) {
        double dx = gx - x;
        double dz = gz - z;
        return Math.sqrt(dx * dx + dz * dz) + VERTICAL_HEURISTIC * Math.abs(gy - y);
    }

    private static long key(int x, int y, int z) {
        return (((long) x & 0x3FFFFFFL) << 38)
            | (((long) z & 0x3FFFFFFL) << 12)
            | ((long) y & 0xFFFL);
    }

    private static final class Node {
        final int x;
        final int y;
        final int z;
        final double g;
        final double f;
        final Node parent;
        final RouteStep.MoveType moveType;

        Node(int x, int y, int z, double g, double f, Node parent, RouteStep.MoveType moveType) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.g = g;
            this.f = f;
            this.parent = parent;
            this.moveType = moveType;
        }
    }

    /** Кэш чтения блоков на время одного поиска. */
    private static final class CachedWorld implements PathWorld {
        private final PathWorld delegate;
        private final Map<Long, Boolean> passable = new HashMap<>();
        private final Map<Long, Boolean> support = new HashMap<>();

        CachedWorld(PathWorld delegate) {
            this.delegate = delegate;
        }

        @Override
        public boolean isPassable(int x, int y, int z) {
            long k = key(x, y, z);
            Boolean value = this.passable.get(k);
            if (value == null) {
                value = this.delegate.isPassable(x, y, z);
                this.passable.put(k, value);
            }
            return value;
        }

        @Override
        public boolean isSupport(int x, int y, int z) {
            long k = key(x, y, z);
            Boolean value = this.support.get(k);
            if (value == null) {
                value = this.delegate.isSupport(x, y, z);
                this.support.put(k, value);
            }
            return value;
        }
    }
}
