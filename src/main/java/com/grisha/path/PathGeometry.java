package com.grisha.path;

import java.util.Arrays;
import java.util.TreeSet;

/**
 * Геометрия стояния по коллизионным коробкам: где можно стоять, какая опора под ногами
 * и не мешает ли что-то хитбоксу Гриши. Планировщик считает, что Гриша может присесть,
 * поэтому проверки прохода используют высоту 1.5 блока ({@link #HEIGHT}), а стоя
 * он занимает 1.8 блока ({@link #STAND_HEIGHT}).
 *
 * <p>Состояние планировщика — центр клетки (x+0.5, z+0.5) и высота ног, кратная 1/16 блока.
 * Когда Гриша стоит по центру клетки, его хитбокс целиком лежит в пределах этой клетки
 * (0.2..0.8 по горизонтали), поэтому опору и препятствия достаточно искать в её колонке.
 * Для проверок в движении (край блока, полёт) используются общие запросы по области.</p>
 */
public final class PathGeometry {
    public static final double HALF_WIDTH = JumpPhysics.HALF_WIDTH;
    /** Высота хитбокса, с которой планируются проходы и полёт (в приседе). */
    public static final double HEIGHT = JumpPhysics.HEIGHT;
    /** Высота хитбокса стоя: если она не помещается, Гриша приседает. */
    public static final double STAND_HEIGHT = JumpPhysics.STAND_HEIGHT;
    /** Максимальная высота, на которую Гриша может подняться шагом (атрибут STEP_HEIGHT). */
    public static final double STEP_HEIGHT = 0.6;
    public static final double EPS = 1.0E-6;
    /** Допуск совпадения верхней грани коробки с высотой ног (высоты кратны 1/16). */
    public static final double SUPPORT_TOLERANCE = 1.0E-4;

    private PathGeometry() {
    }

    /** Можно ли стоять в клетке (x, z) ногами на высоте h16/16 блока. */
    public static boolean isStanding(PathWorld world, int x, int z, int h16) {
        double feetY = h16 / 16.0;
        int cy0 = floor(feetY + EPS);
        int cy1 = floor(feetY + HEIGHT - EPS);
        for (int cy = cy0; cy <= cy1; cy++) {
            if (world.isHazard(x, cy, z)) {
                return false;
            }
        }
        double cx = x + 0.5;
        double cz = z + 0.5;
        if (!hasSupport(world, cx, feetY, cz)) {
            return false;
        }
        double minX = cx - HALF_WIDTH + EPS;
        double maxX = cx + HALF_WIDTH - EPS;
        double minZ = cz - HALF_WIDTH + EPS;
        double maxZ = cz + HALF_WIDTH - EPS;
        double bottom = feetY + EPS;
        double top = feetY + HEIGHT - EPS;
        // Заборы и стены (высота 1.5) лежат в клетке ниже ног и заходят выше её границы.
        int cyBox0 = floor(feetY - EPS) - 1;
        int cyBox1 = floor(feetY + HEIGHT - EPS);
        for (int cy = cyBox0; cy <= cyBox1; cy++) {
            double[] boxes = world.collisionBoxes(x, cy, z);
            for (int i = 0; i < boxes.length; i += 6) {
                double bx1 = x + boxes[i + 3];
                double bx0 = x + boxes[i];
                double bz1 = z + boxes[i + 5];
                double bz0 = z + boxes[i + 2];
                if (bx1 <= minX || bx0 >= maxX || bz1 <= minZ || bz0 >= maxZ) {
                    continue;
                }
                double by0 = cy + boxes[i + 1];
                double by1 = cy + boxes[i + 4];
                if (by1 > bottom && by0 < top) {
                    return false; // пересечение с хитбоксом выше ног
                }
            }
        }
        return true;
    }

    /**
     * Все высоты (в 1/16 блока), на которых можно стоять по центру клетки (x, z),
     * в диапазоне [minH16, maxH16], по возрастанию.
     */
    public static int[] standingHeights(PathWorld world, int x, int z, int minH16, int maxH16) {
        if (minH16 > maxH16) {
            return new int[0];
        }
        double minY = minH16 / 16.0 - SUPPORT_TOLERANCE;
        double maxY = maxH16 / 16.0 + SUPPORT_TOLERANCE;
        double cx = x + 0.5;
        double cz = z + 0.5;
        double minX = cx - HALF_WIDTH + EPS;
        double maxX = cx + HALF_WIDTH - EPS;
        double minZ = cz - HALF_WIDTH + EPS;
        double maxZ = cz + HALF_WIDTH - EPS;
        TreeSet<Integer> candidates = new TreeSet<>();
        int cy0 = floor(minY) - 1;
        int cy1 = floor(maxY);
        for (int cy = cy0; cy <= cy1; cy++) {
            double[] boxes = world.collisionBoxes(x, cy, z);
            for (int i = 0; i < boxes.length; i += 6) {
                double bx1 = x + boxes[i + 3];
                double bx0 = x + boxes[i];
                double bz1 = z + boxes[i + 5];
                double bz0 = z + boxes[i + 2];
                if (bx1 <= minX || bx0 >= maxX || bz1 <= minZ || bz0 >= maxZ) {
                    continue;
                }
                double top = cy + boxes[i + 4];
                if (top < minY || top > maxY) {
                    continue;
                }
                int h16 = (int) Math.round(top * 16.0);
                if (Math.abs(top - h16 / 16.0) > SUPPORT_TOLERANCE) {
                    continue; // высота не ложится на сетку 1/16
                }
                if (h16 >= minH16 && h16 <= maxH16) {
                    candidates.add(h16);
                }
            }
        }
        int[] result = new int[candidates.size()];
        int count = 0;
        for (int h16 : candidates) {
            if (isStanding(world, x, z, h16)) {
                result[count++] = h16;
            }
        }
        return Arrays.copyOf(result, count);
    }

    /**
     * Есть ли под ногами опора на высоте feetY в точке (x, z): какая-либо коробка
     * с верхней гранью на этой высоте пересекает след хитбокса.
     */
    public static boolean hasSupport(PathWorld world, double x, double feetY, double z) {
        double minX = x - HALF_WIDTH + EPS;
        double maxX = x + HALF_WIDTH - EPS;
        double minZ = z - HALF_WIDTH + EPS;
        double maxZ = z + HALF_WIDTH - EPS;
        int cx0 = floor(minX);
        int cx1 = floor(maxX);
        int cz0 = floor(minZ);
        int cz1 = floor(maxZ);
        int cy0 = floor(feetY - EPS) - 2;
        int cy1 = floor(feetY + EPS);
        for (int cx = cx0; cx <= cx1; cx++) {
            for (int cz = cz0; cz <= cz1; cz++) {
                for (int cy = cy0; cy <= cy1; cy++) {
                    double[] boxes = world.collisionBoxes(cx, cy, cz);
                    for (int i = 0; i < boxes.length; i += 6) {
                        double bx1 = cx + boxes[i + 3];
                        double bx0 = cx + boxes[i];
                        double bz1 = cz + boxes[i + 5];
                        double bz0 = cz + boxes[i + 2];
                        if (bx1 <= minX || bx0 >= maxX || bz1 <= minZ || bz0 >= maxZ) {
                            continue;
                        }
                        double top = cy + boxes[i + 4];
                        if (Math.abs(top - feetY) <= SUPPORT_TOLERANCE) {
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }

    /**
     * Свободен ли хитбокс с центром (x, z) и ногами на высоте feetY (высота {@link #HEIGHT},
     * т.е. в приседе): нет пересекающих коллизионных коробок и жидкостей. В отличие от
     * {@link #isStanding}, не требует опоры под ногами — используется для промежуточных
     * точек шага.
     */
    public static boolean isFreeAt(PathWorld world, double x, double feetY, double z) {
        return isFreeAt(world, x, feetY, z, HEIGHT);
    }

    /** То же для произвольной высоты хитбокса (например, {@link #STAND_HEIGHT} — стоя). */
    public static boolean isFreeAt(PathWorld world, double x, double feetY, double z, double height) {
        double minX = x - HALF_WIDTH + EPS;
        double maxX = x + HALF_WIDTH - EPS;
        double minZ = z - HALF_WIDTH + EPS;
        double maxZ = z + HALF_WIDTH - EPS;
        int cx0 = floor(minX);
        int cx1 = floor(maxX);
        int cz0 = floor(minZ);
        int cz1 = floor(maxZ);
        int hazardCy0 = floor(feetY + EPS);
        int hazardCy1 = floor(feetY + height - EPS);
        for (int cx = cx0; cx <= cx1; cx++) {
            for (int cz = cz0; cz <= cz1; cz++) {
                for (int cy = hazardCy0; cy <= hazardCy1; cy++) {
                    if (world.isHazard(cx, cy, cz)) {
                        return false;
                    }
                }
            }
        }
        return hasHeadroom(world, x, feetY, z, height);
    }

    /**
     * Есть ли место для хитбокса высотой height с ногами на высоте feetY и центром (x, z):
     * проверяются только коллизионные коробки блоков, жидкости и прочие опасные клетки
     * не учитываются. По этой проверке Гриша решает, нужно ли присесть.
     */
    public static boolean hasHeadroom(PathWorld world, double x, double feetY, double z, double height) {
        double minX = x - HALF_WIDTH + EPS;
        double maxX = x + HALF_WIDTH - EPS;
        double minZ = z - HALF_WIDTH + EPS;
        double maxZ = z + HALF_WIDTH - EPS;
        int cx0 = floor(minX);
        int cx1 = floor(maxX);
        int cz0 = floor(minZ);
        int cz1 = floor(maxZ);
        int boxCy0 = floor(feetY - EPS) - 1;
        int boxCy1 = floor(feetY + height - EPS);
        double bottom = feetY + EPS;
        double top = feetY + height - EPS;
        for (int cx = cx0; cx <= cx1; cx++) {
            for (int cz = cz0; cz <= cz1; cz++) {
                for (int cy = boxCy0; cy <= boxCy1; cy++) {
                    double[] boxes = world.collisionBoxes(cx, cy, cz);
                    for (int i = 0; i < boxes.length; i += 6) {
                        double bx1 = cx + boxes[i + 3];
                        double bx0 = cx + boxes[i];
                        double bz1 = cz + boxes[i + 5];
                        double bz0 = cz + boxes[i + 2];
                        if (bx1 <= minX || bx0 >= maxX || bz1 <= minZ || bz0 >= maxZ) {
                            continue;
                        }
                        double by0 = cy + boxes[i + 1];
                        double by1 = cy + boxes[i + 4];
                        if (by1 > bottom && by0 < top) {
                            return false;
                        }
                    }
                }
            }
        }
        return true;
    }

    /**
     * Свободна ли колонка (x, z) для хитбокса по центру клетки в диапазоне высот
     * [bottom, top]: нет пересекающих коробок и жидкостей.
     */
    public static boolean isColumnClear(PathWorld world, int x, int z, double bottom, double top) {
        if (top <= bottom + EPS) {
            return true;
        }
        double cx = x + 0.5;
        double cz = z + 0.5;
        double minX = cx - HALF_WIDTH + EPS;
        double maxX = cx + HALF_WIDTH - EPS;
        double minZ = cz - HALF_WIDTH + EPS;
        double maxZ = cz + HALF_WIDTH - EPS;
        double byLo = bottom + EPS;
        double byHi = top - EPS;
        int hazardCy0 = floor(byLo);
        int hazardCy1 = floor(byHi);
        int boxCy0 = floor(byLo) - 1;
        int boxCy1 = floor(byHi);
        for (int cy = boxCy0; cy <= boxCy1; cy++) {
            if (cy >= hazardCy0 && cy <= hazardCy1 && world.isHazard(x, cy, z)) {
                return false;
            }
            double[] boxes = world.collisionBoxes(x, cy, z);
            for (int i = 0; i < boxes.length; i += 6) {
                double bx1 = x + boxes[i + 3];
                double bx0 = x + boxes[i];
                double bz1 = z + boxes[i + 5];
                double bz0 = z + boxes[i + 2];
                if (bx1 <= minX || bx0 >= maxX || bz1 <= minZ || bz0 >= maxZ) {
                    continue;
                }
                double by0 = cy + boxes[i + 1];
                double by1 = cy + boxes[i + 4];
                if (by1 > byLo && by0 < byHi) {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * Находит стоячую точку в клетке, где сейчас находится сущность (по центру её клетки
     * и высоте ног с точностью до 1/16). Возвращает null, если в центре клетки встать нельзя.
     */
    public static Spot findStandingSpot(PathWorld world, double px, double feetY, double pz) {
        int x = floor(px);
        int z = floor(pz);
        int h16 = (int) Math.round(feetY * 16.0);
        if (isStanding(world, x, z, h16)) {
            return Spot.at(x, h16, z);
        }
        for (int d = 1; d <= 2; d++) {
            if (isStanding(world, x, z, h16 + d)) {
                return Spot.at(x, h16 + d, z);
            }
            if (isStanding(world, x, z, h16 - d)) {
                return Spot.at(x, h16 - d, z);
            }
        }
        return null;
    }

    static int floor(double value) {
        return (int) Math.floor(value);
    }
}
