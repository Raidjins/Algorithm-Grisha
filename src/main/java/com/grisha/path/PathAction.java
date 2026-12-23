package com.grisha.path;

import java.util.LinkedHashSet;

/**
 * Действия (макро-ходы) планировщика: действие — это один связный приём движения,
 * который переводит Гришу из одной стоячей точки в другую за фиксированную стоимость.
 *
 * <p>Стоячая точка задаётся колонкой (x, z) и высотой ног {@code h16/16} блоков:
 * это позволяет ходить по плитам, ступеням, люкам, коврам, заборам и другим
 * неполным блокам. Каждое действие перечисляет переходы через {@link #expand}
 * и заранее отбрасывает невозможные: цель должна быть стоячей, а траектория
 * прыжка — проходить по реальным коллизионным коробкам.</p>
 */
public enum PathAction {
    /** Шаг в соседнюю клетку по земле: та же высота или подъём не выше 0.6 блока. */
    WALK,
    /** Прыжок вверх в соседнюю клетку (подъём до ~1.25 блока). */
    JUMP_UP,
    /** Спуск с края в соседнюю колонку на 1/16..2 блока. */
    DROP,
    /** Прыжок через пропасть на ту же высоту. */
    LEAP_FLAT,
    /** Прыжок через пропасть вверх (до ~1.25 блока). */
    LEAP_UP,
    /** Прыжок через пропасть вниз (на 1/16..2 блока). */
    LEAP_DOWN;

    /** Приёмник переходов: клетка назначения, высота ног в 1/16, тип шага и стоимость. */
    @FunctionalInterface
    public interface Sink {
        void accept(int x, int h16, int z, RouteStep.MoveType type, double cost);
    }

    /** Максимальная глубина спуска/прыжка вниз в единицах 1/16 блока (2 блока). */
    public static final int MAX_DROP_H16 = 32;
    /** Максимальный подъём шагом: 9/16 = 0.5625 ≤ 0.6 (атрибут STEP_HEIGHT). */
    public static final int STEP_UP_H16 = 9;
    /** Максимальный подъём прыжком: 20/16 = 1.25 (апекс прыжка ~1.252). */
    public static final int MAX_JUMP_H16 = 20;

    private static final int[][] HORIZONTAL = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    /** Дальность полёта по горизонтали: 2..4 блока по прямой, диагональ (2,2), (2,1) и (3,1). */
    private static final int[][] FLAT_OFFSETS = orbit(2, 0, 3, 0, 4, 0, 2, 2, 2, 1, 3, 1);
    /** Прыжки вверх: диагональ (1,1), через 1–2 клетки (2,0), (2,1), (2,2), (3,0). */
    private static final int[][] UP_OFFSETS = orbit(1, 1, 2, 0, 2, 1, 2, 2, 3, 0);
    /** Прыжки вниз: (1,1), (2,0), (2,1), (2,2), (3,0), (4,0). */
    private static final int[][] DOWN_OFFSETS = orbit(1, 1, 2, 0, 2, 1, 2, 2, 3, 0, 4, 0);

    private static final double WALK_COST = 1.0;
    /**
     * Цена прыжка за блок горизонтали. Прыжок вдвое дороже ходьбы не только из-за
     * «риска»: при весе эвристики 1.5 такой коэффициент гарантирует, что взвешенный A*
     * не станет прыгать по ровной земле вместо обычного шага.
     */
    private static final double LEAP_COST_PER_BLOCK = 2.0;
    private static final double VERTICAL_STEP_COST = 0.25;
    private static final double DROP_BASE_COST = 1.0;
    private static final double DROP_PER_BLOCK_COST = 0.3;
    private static final double LEAP_FLAT_OVERHEAD = 0.2;
    private static final double LEAP_UP_OVERHEAD = 0.5;
    private static final double LEAP_DOWN_OVERHEAD = 0.3;

    public void expand(PathWorld world, int x, int h16, int z, Sink sink) {
        switch (this) {
            case WALK -> expandWalk(world, x, h16, z, sink);
            case JUMP_UP -> expandLeap(world, x, h16, z, HORIZONTAL,
                h16 + 1, h16 + MAX_JUMP_H16, RouteStep.MoveType.JUMP_UP,
                0.0, VERTICAL_STEP_COST, sink);
            case DROP -> expandDrop(world, x, h16, z, sink);
            case LEAP_FLAT -> expandLeap(world, x, h16, z, FLAT_OFFSETS,
                h16, h16, RouteStep.MoveType.LEAP_FLAT,
                LEAP_FLAT_OVERHEAD, 0.0, sink);
            case LEAP_UP -> expandLeap(world, x, h16, z, UP_OFFSETS,
                h16 + 1, h16 + MAX_JUMP_H16, RouteStep.MoveType.LEAP_UP,
                LEAP_UP_OVERHEAD, VERTICAL_STEP_COST, sink);
            case LEAP_DOWN -> expandLeap(world, x, h16, z, DOWN_OFFSETS,
                h16 - MAX_DROP_H16, h16 - 1, RouteStep.MoveType.LEAP_DOWN,
                LEAP_DOWN_OVERHEAD, DROP_PER_BLOCK_COST, sink);
        }
    }

    private static void expandWalk(PathWorld world, int x, int h16, int z, Sink sink) {
        for (int[] dir : HORIZONTAL) {
            int nx = x + dir[0];
            int nz = z + dir[1];
            // Прямой подъём шагом не выше 0.6 плюс подъём по ступеням: до 1 блока
            // через одну-две промежуточные ступеньки, на которые реально можно встать.
            int maxH16 = h16 + 16;
            int[] heights = world.standingHeights(nx, nz, h16, maxH16);
            for (int th : heights) {
                if (th - h16 > STEP_UP_H16 && !canStepUpChain(world, x, h16, z, nx, nz, th)) {
                    continue;
                }
                if (!clearWalkPassage(world, x, z, nx, nz, th)) {
                    continue;
                }
                double cost = WALK_COST + VERTICAL_STEP_COST * ((th - h16) / 16.0);
                sink.accept(nx, th, nz, RouteStep.MoveType.WALK, cost);
            }
        }
    }

    /**
     * Можно ли подняться в соседнюю колонку на высоту th выше 0.6 блока (но не выше 1 блока)
     * по цепочке ступенек: на каждой промежуточной высоте должна быть опора в пределах
     * заступа хитбокса в соседнюю клетку и свободное место для хитбокса. Так Гриша ходит
     * по ступеням (нижняя плита 0.5 + верхняя половина 1.0), но не взбирается на полный
     * блок или стопку плит.
     */
    private static boolean canStepUpChain(PathWorld world, int x, int h16, int z,
                                          int nx, int nz, int th) {
        if (th - h16 > 16) {
            return false;
        }
        int dx = nx - x;
        int dz = nz - z;
        // Точка хитбокса при заступе на 0.2 блока вглубь соседней клетки.
        double px = nx + 0.5 - dx * HALF_WIDTH;
        double pz = nz + 0.5 - dz * HALF_WIDTH;
        return chainReach(world, px, pz, h16, th, 0);
    }

    private static final double HALF_WIDTH = PathGeometry.HALF_WIDTH;

    private static boolean chainReach(PathWorld world, double px, double pz,
                                      int curH16, int targetH16, int depth) {
        if (targetH16 - curH16 <= STEP_UP_H16) {
            return true;
        }
        if (depth >= 2) {
            return false;
        }
        int hiTop = Math.min(curH16 + STEP_UP_H16, targetH16 - 1);
        for (int hi = hiTop; hi > curH16; hi--) {
            double feetY = hi / 16.0;
            if (!PathGeometry.isFreeAt(world, px, feetY, pz)) {
                continue;
            }
            if (!PathGeometry.hasSupport(world, px, feetY, pz)) {
                continue;
            }
            if (chainReach(world, px, pz, hi, targetH16, depth + 1)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Свободен ли проход хитбокса от центра исходной клетки до центра соседней на высоте
     * ног назначения (после подъёма). Отсекает тонкие препятствия у границы клеток
     * (закрытые двери, открытые люки, стёкла, заборы), которые не пересекают центр клетки.
     */
    private static boolean clearWalkPassage(PathWorld world, int x, int z, int nx, int nz, int th) {
        double feetY = th / 16.0;
        double ax = x + 0.5;
        double az = z + 0.5;
        double bx = nx + 0.5;
        double bz = nz + 0.5;
        for (double t : PASSAGE_SAMPLES) {
            if (!PathGeometry.isFreeAt(world, ax + (bx - ax) * t, feetY, az + (bz - az) * t)) {
                return false;
            }
        }
        return true;
    }

    private static final double[] PASSAGE_SAMPLES = {0.2, 0.4, 0.5, 0.6, 0.8};

    private static void expandDrop(PathWorld world, int x, int h16, int z, Sink sink) {
        for (int[] dir : HORIZONTAL) {
            int nx = x + dir[0];
            int nz = z + dir[1];
            int[] heights = world.standingHeights(nx, nz, h16 - MAX_DROP_H16, h16 - 1);
            // Выбираем самую высокую достижимую точку приземления в этой колонке:
            // именно на неё Гриша упадёт, шагнув с края.
            for (int i = heights.length - 1; i >= 0; i--) {
                int th = heights[i];
                double dropBlocks = (h16 - th) / 16.0;
                if (!PathGeometry.isColumnClear(world, nx, nz, th / 16.0, h16 / 16.0 + PathGeometry.HEIGHT)) {
                    continue;
                }
                if (!clearDropEdge(world, dir[0], dir[1], nx, nz, h16, th)) {
                    continue;
                }
                double cost = DROP_BASE_COST + DROP_PER_BLOCK_COST * dropBlocks;
                sink.accept(nx, th, nz, RouteStep.MoveType.DROP, cost);
                break;
            }
        }
    }

    /**
     * Свободно ли место при сходе с края в клетку приземления: хитбокс, зайдя на 0.35 блока
     * вглубь соседней клетки, не должен задевать препятствия ни на высоте шага, ни на высоте
     * приземления (например, тонкую стенку или забор у самой границы).
     */
    private static boolean clearDropEdge(PathWorld world, int dx, int dz, int nx, int nz, int h16, int th) {
        double px = nx + 0.5 - dx * 0.15;
        double pz = nz + 0.5 - dz * 0.15;
        return PathGeometry.isFreeAt(world, px, h16 / 16.0, pz)
            && PathGeometry.isFreeAt(world, px, th / 16.0, pz);
    }

    /**
     * Перебирает прыжки по заданным горизонтальным смещениям во все стоячие точки
     * соседних колонок с высотой в диапазоне [minH16, maxH16]. Управляемый полёт
     * симулируется по реальным коробкам, поэтому цель должна действительно
     * достигаться приземлением в центр клетки.
     */
    private static void expandLeap(PathWorld world, int x, int h16, int z, int[][] offsets,
                                   int minH16, int maxH16, RouteStep.MoveType type,
                                   double overhead, double verticalCostPerBlock, Sink sink) {
        if (minH16 > maxH16) {
            return;
        }
        double sy = h16 / 16.0;
        for (int[] off : offsets) {
            int tx = x + off[0];
            int tz = z + off[1];
            int[] heights = world.standingHeights(tx, tz, minH16, maxH16);
            if (heights.length == 0) {
                continue;
            }
            double distance = Math.hypot(off[0], off[1]);
            for (int th : heights) {
                double ty = th / 16.0;
                if (!JumpPhysics.canLeap(world, x + 0.5, sy, z + 0.5, tx + 0.5, ty, tz + 0.5)) {
                    continue;
                }
                double cost = distance * LEAP_COST_PER_BLOCK + overhead
                    + verticalCostPerBlock * Math.abs(ty - sy);
                sink.accept(tx, th, tz, type, cost);
            }
        }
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
