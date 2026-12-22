package com.grisha.path;

import java.util.LinkedHashSet;

/**
 * Действия (макро-ходы) планировщика: действие — это один связный приём движения,
 * который переводит Гришу из одной клетки (где стоят ноги) в другую за фиксированную
 * стоимость. Взвешенный A* перебирает именно действия, а не просто соседние клетки.
 *
 * <p>Каждое действие само перечисляет свои переходы через {@link #expand} и заранее
 * отбрасывает невозможные: цель должна быть standable, а вся баллистическая траектория
 * прыжка — проходить по свободным клеткам.</p>
 */
public enum PathAction {
    /** Шаг на соседнюю клетку по земле (4 стороны). */
    WALK,
    /** Прыжок вверх на соседний блок (+1 по Y). */
    JUMP_UP,
    /** Спуск вниз с края на 1..MAX_DROP блоков в соседнюю колонку. */
    DROP,
    /** Прыжок через пропасть на ту же высоту (до 3 пустых клеток, 4 по прямой). */
    LEAP_FLAT,
    /** Прыжок через пропасть вверх на 1 блок. */
    LEAP_UP,
    /** Прыжок через пропасть вниз на 1–2 блока. */
    LEAP_DOWN;

    /** Приёмник переходов: клетка назначения, тип шага маршрута и стоимость действия. */
    @FunctionalInterface
    public interface Sink {
        void accept(int x, int y, int z, RouteStep.MoveType type, double cost);
    }

    public static final int MAX_DROP = 2;

    private static final int[][] HORIZONTAL = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    /** Дальность полёта по горизонтали: 2..4 блока по прямой, диагональ (2,2), (2,1) и (3,1). */
    private static final int[][] FLAT_OFFSETS = orbit(2, 0, 3, 0, 4, 0, 2, 2, 2, 1, 3, 1);
    /** Прыжки вверх: диагональ (1,1), через 1–2 клетки (2,0), (2,1), (2,2), (3,0). */
    private static final int[][] UP_OFFSETS = orbit(1, 1, 2, 0, 2, 1, 2, 2, 3, 0);
    /** Прыжки вниз (на 1 и на 2 блока): (1,1), (2,0), (2,1), (2,2), (3,0), (4,0). */
    private static final int[][] DOWN_OFFSETS = orbit(1, 1, 2, 0, 2, 1, 2, 2, 3, 0, 4, 0);

    private static final double WALK_COST = 1.0;
    /**
     * Цена прыжка за блок горизонтали. Прыжок вдвое дороже ходьбы не только из-за
     * «риска»: при весе эвристики 1.5 такой коэффициент гарантирует, что взвешенный A*
     * не станет прыгать по ровной земле вместо обычного шага (жадность поиска
     * компенсируется завышенной ценой прыжка). Прыжки выбираются, когда без них
     * путь длиннее, дороже или вообще невозможен.
     */
    private static final double LEAP_COST_PER_BLOCK = 2.0;
    private static final double JUMP_UP_OVERHEAD = 0.0;
    private static final double DROP_BASE_COST = 1.0;
    private static final double DROP_PER_BLOCK_COST = 0.3;
    private static final double LEAP_FLAT_OVERHEAD = 0.2;
    private static final double LEAP_UP_OVERHEAD = 0.5;
    private static final double LEAP_DOWN_OVERHEAD = 0.3;

    public void expand(PathWorld world, int x, int y, int z, Sink sink) {
        switch (this) {
            case WALK -> expandWalk(world, x, y, z, sink);
            case JUMP_UP -> {
                // Стоимость 2.0 * 1.0 + 0 = 2.0 — вдвое дороже обычного шага на блок вверх.
                for (int[] dir : HORIZONTAL) {
                    tryLeap(world, x, y, z, dir[0], 1, dir[1], JUMP_UP_OVERHEAD,
                        RouteStep.MoveType.JUMP_UP, sink);
                }
            }
            case DROP -> expandDrop(world, x, y, z, sink);
            case LEAP_FLAT -> {
                for (int[] off : FLAT_OFFSETS) {
                    tryLeap(world, x, y, z, off[0], 0, off[1], LEAP_FLAT_OVERHEAD,
                        RouteStep.MoveType.LEAP_FLAT, sink);
                }
            }
            case LEAP_UP -> {
                for (int[] off : UP_OFFSETS) {
                    tryLeap(world, x, y, z, off[0], 1, off[1], LEAP_UP_OVERHEAD,
                        RouteStep.MoveType.LEAP_UP, sink);
                }
            }
            case LEAP_DOWN -> {
                for (int oy = 1; oy <= MAX_DROP; oy++) {
                    double overhead = LEAP_DOWN_OVERHEAD + DROP_PER_BLOCK_COST * oy;
                    for (int[] off : DOWN_OFFSETS) {
                        tryLeap(world, x, y, z, off[0], -oy, off[1], overhead,
                            RouteStep.MoveType.LEAP_DOWN, sink);
                    }
                }
            }
        }
    }

    private static void expandWalk(PathWorld world, int x, int y, int z, Sink sink) {
        for (int[] dir : HORIZONTAL) {
            int nx = x + dir[0];
            int nz = z + dir[1];
            if (world.isStandable(nx, y, nz)) {
                sink.accept(nx, y, nz, RouteStep.MoveType.WALK, WALK_COST);
            }
        }
    }

    private static void expandDrop(PathWorld world, int x, int y, int z, Sink sink) {
        for (int[] dir : HORIZONTAL) {
            int nx = x + dir[0];
            int nz = z + dir[1];
            // Входим в соседнюю колонку на текущей высоте, поэтому две клетки должны быть свободны.
            if (!world.isPassable(nx, y, nz) || !world.isPassable(nx, y + 1, nz)) {
                continue;
            }
            for (int drop = 1; drop <= MAX_DROP; drop++) {
                int ty = y - drop;
                if (!world.isStandable(nx, ty, nz)) {
                    // Если на этой высоте стоит непроходимый блок — ниже падать нельзя.
                    if (!world.isPassable(nx, ty, nz)) {
                        break;
                    }
                    continue;
                }
                boolean clear = true;
                for (int yy = ty + 2; yy <= y + 1; yy++) {
                    if (!world.isPassable(nx, yy, nz)) {
                        clear = false;
                        break;
                    }
                }
                if (clear) {
                    double cost = DROP_BASE_COST + DROP_PER_BLOCK_COST * drop;
                    sink.accept(nx, ty, nz, RouteStep.MoveType.DROP, cost);
                    break; // берём самую высокую достижимую точку приземления в этой колонке
                }
            }
        }
    }

    /**
     * Пробует прыжок со смещением (ox, oy, oz) от текущей клетки: цель standable,
     * управляемый полёт из центра текущей клетки в центр цели приводит к приземлению
     * точно в цель. Стоимость = 2.0 × длина полёта по горизонтали + наценка действия.
     */
    private static void tryLeap(PathWorld world, int x, int y, int z, int ox, int oy, int oz,
                                double overhead, RouteStep.MoveType type, Sink sink) {
        int tx = x + ox;
        int ty = y + oy;
        int tz = z + oz;
        if (!world.isStandable(tx, ty, tz)) {
            return;
        }
        if (!JumpPhysics.canLeap(world, x + 0.5, y, z + 0.5, tx + 0.5, ty, tz + 0.5)) {
            return;
        }
        double distance = Math.hypot(ox, oz);
        sink.accept(tx, ty, tz, type, distance * LEAP_COST_PER_BLOCK + overhead);
    }

    /**
     * Строит набор смещений по горизонтали: для каждой пары (ox, oz) из аргументов
     * добавляет все повороты и отражения (и перестановку координат).
     */
    private static int[][] orbit(int... pairs) {
        LinkedHashSet<Long> seen = new LinkedHashSet<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            int ox = pairs[i];
            int oz = pairs[i + 1];
            for (int sx = -1; sx <= 1; sx += 2) {
                for (int sz = -1; sz <= 1; sz += 2) {
                    addOffset(seen, sx * ox, sz * oz);
                    addOffset(seen, sx * oz, sz * ox);
                }
            }
        }
        int[][] result = new int[seen.size()][2];
        int i = 0;
        for (long key : seen) {
            result[i][0] = (int) (key >> 16) - 16;
            result[i][1] = (int) (key & 0xFFFFL) - 16;
            i++;
        }
        return result;
    }

    private static void addOffset(LinkedHashSet<Long> seen, int ox, int oz) {
        if (ox == 0 && oz == 0) {
            return;
        }
        seen.add(((long) (ox + 16) << 16) | (long) (oz + 16));
    }
}
