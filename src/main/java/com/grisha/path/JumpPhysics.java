package com.grisha.path;

/**
 * Чистая математика полёта сущности Minecraft (без зависимостей от классов игры)
 * и упор хитбокса в коллизионные коробки блоков. Используется и планировщиком
 * (симуляция траектории прыжка), и проверками ходьбы/спуска.
 *
 * <p>Модель полёта повторяет ванильную ({@code LivingEntity.travelInAir} в 26.2}):
 * каждый тик позиция сдвигается на текущую скорость (с упором в коробки: сначала по Y,
 * затем по X/Z), после чего вертикальная скорость становится
 * {@code (v - 0.08) * 0.98}, а горизонтальная — {@code v * 0.91}. В тик отрыва
 * вертикальная скорость равна {@code 0.42}.</p>
 */
public final class JumpPhysics {
    /** Сила тяжести по умолчанию (атрибут gravity). */
    public static final double GRAVITY = 0.08;
    /** Множитель вертикальной скорости за тик в воздухе. */
    public static final double VERTICAL_DRAG = 0.98;
    /** Множитель горизонтальной скорости за тик в воздухе. */
    public static final double HORIZONTAL_DRAG = 0.91;
    /** Начальная вертикальная скорость обычного прыжка (атрибут jump_strength = 0.42). */
    public static final double JUMP_VELOCITY = 0.42;
    /** Максимальная горизонтальная скорость подруливания в полёте (блоков за тик). */
    public static final double MAX_STEER_SPEED = 0.85;
    /** Половина ширины хитбокса Гриши. */
    public static final double HALF_WIDTH = 0.3;
    /**
     * Расчётная высота хитбокса для планировщика и полёта: 1.5 блока, как в приседе.
     * Гриша умеет приседать и проходить в проём высотой 1.5 блока (под верхним полублоком),
     * поэтому все проверки прохода и траектории используют эту высоту.
     */
    public static final double HEIGHT = 1.5;
    /** Высота хитбокса Гриши стоя, без приседания. */
    public static final double STAND_HEIGHT = 1.8;
    /** Допуск касания граней коробок. */
    static final double EPS = 1.0E-6;

    private static final int MAX_TICKS = 80;
    /** Насколько точно Гриша должен приземлиться в центр клетки. */
    private static final double LAND_TOLERANCE = 0.05;
    /** Допуск по высоте приземления. */
    private static final double LAND_VERTICAL_TOLERANCE = 0.05;

    private JumpPhysics() {
    }

    /**
     * Суммарный путь по горизонтали за {@code ticks} тиков, если скорость в первом
     * тике равна 1: 1 + 0.91 + 0.91^2 + ... + 0.91^(ticks-1).
     */
    public static double horizontalSum(int ticks) {
        if (ticks <= 0) {
            return 0.0;
        }
        return (1.0 - Math.pow(HORIZONTAL_DRAG, ticks)) / (1.0 - HORIZONTAL_DRAG);
    }

    /**
     * Сколько тиков (считая текущий) осталось до приземления на уровень {@code targetY},
     * если сейчас ноги на высоте {@code feetY}, а вертикальная скорость равна {@code vy}
     * (именно та, что применится в этот тик). Возвращает -1, если приземление не наступит.
     */
    public static int ticksToLanding(double feetY, double vy, double targetY, double gravity) {
        double y = feetY;
        double v = vy;
        for (int t = 1; t <= MAX_TICKS; t++) {
            y += v;
            v = (v - gravity) * VERTICAL_DRAG;
            if (y <= targetY + 1.0E-9 && v < 0.0) {
                return t;
            }
        }
        return -1;
    }

    /**
     * Проверяет, что управляемый прыжок из точки (sx, sy, sz) в точку (tx, ty, tz)
     * действительно приземлит Гришу в цель: симулируется полёт с подруливанием
     * и упором хитбокса в реальные коллизионные коробки.
     */
    public static boolean canLeap(PathWorld world, double sx, double sy, double sz,
                                  double tx, double ty, double tz) {
        return canSteer(world, sx, sy, sz, JUMP_VELOCITY, tx, ty, tz);
    }

    /**
     * Общая симуляция управляемого полёта/падения: каждый тик горизонтальная скорость
     * задаётся как «остаток пути до центра цели / суммарный путь за оставшиеся тики»
     * (с ограничением {@link #MAX_STEER_SPEED}), затем выполняется перемещение с упором
     * в коробки (вертикаль, потом горизонталь) и применяются гравитация и сопротивление
     * воздуха. {@code initialVy} — вертикальная скорость, которая применится в первом
     * тике (0.42 для прыжка, -0.0784 для падения с края).
     *
     * @return true, если Гриша приземлится точно в центр целевой клетки на высоте {@code ty}
     */
    public static boolean canSteer(PathWorld world, double sx, double sy, double sz, double initialVy,
                                   double tx, double ty, double tz) {
        double x = sx;
        double y = sy;
        double z = sz;
        double vy = initialVy;

        for (int tick = 1; tick <= MAX_TICKS; tick++) {
            int remain = ticksToLanding(y, vy, ty, GRAVITY);
            if (remain <= 0) {
                remain = 1;
            }
            double sum = horizontalSum(remain);
            double vx = clamp((tx - x) / sum, MAX_STEER_SPEED);
            double vz = clamp((tz - z) / sum, MAX_STEER_SPEED);

            // Вертикаль: спуск с упором в поверхность = приземление; упор при подъёме = удар головой.
            double allowedY = clipY(world, x, y, z, vy);
            boolean blockedY = Math.abs(allowedY - vy) > 1.0E-9;
            y += allowedY;
            boolean landed = false;
            if (blockedY) {
                if (vy < 0.0) {
                    landed = true;
                } else {
                    return false; // потолок: прыжок не получится
                }
            }
            if (!landed && y < ty - 1.0E-6 && vy < 0.0) {
                return false; // пролетели ниже цели — приземление не в ту клетку
            }

            // Горизонталь: сначала меньшая ось, затем большая (скольжение вдоль стен).
            // Выполняется и в тик приземления — как в Entity.move, где Y и X/Z обрабатываются
            // в одном вызове collide.
            if (Math.abs(vx) < Math.abs(vz)) {
                z += clipZ(world, x, y, z, vz);
                x += clipX(world, x, y, z, vx);
            } else {
                x += clipX(world, x, y, z, vx);
                z += clipZ(world, x, y, z, vz);
            }

            if (landed) {
                return Math.abs(y - ty) <= LAND_VERTICAL_TOLERANCE
                    && Math.abs(x - tx) <= LAND_TOLERANCE
                    && Math.abs(z - tz) <= LAND_TOLERANCE;
            }

            vy = (vy - GRAVITY) * VERTICAL_DRAG;
        }
        return false;
    }

    /**
     * Допустимое вертикальное смещение хитбокса из (x, y, z) при попытке сдвинуться на {@code dy}.
     * (x,y,z) — позиция ног; хитбокс занимает [x±0.3] × [y, y+HEIGHT] × [z±0.3].
     */
    public static double clipY(PathWorld world, double x, double y, double z, double dy) {
        if (dy == 0.0) {
            return 0.0;
        }
        double minX = x - HALF_WIDTH + EPS;
        double maxX = x + HALF_WIDTH - EPS;
        double minZ = z - HALF_WIDTH + EPS;
        double maxZ = z + HALF_WIDTH - EPS;
        int cx0 = floor(minX);
        int cx1 = floor(maxX);
        int cz0 = floor(minZ);
        int cz1 = floor(maxZ);
        double limit = dy;
        if (dy > 0.0) {
            double top = y + HEIGHT;
            // Заборы и стены имеют высоту 1.5: их коробки лежат в клетке ниже и заходят
            // в следующую клетку, поэтому захватываем на одну клетку ниже.
            int cy0 = floor(top - EPS) - 1;
            int cy1 = floor(top + dy + EPS);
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
                            double by1 = cy + boxes[i + 4];
                            if (by1 <= top + EPS) {
                                continue; // коробка ниже макушки
                            }
                            double by0 = cy + boxes[i + 1];
                            maybeLimitUp(by0, top, dy, limit);
                            double allowed = by0 - top;
                            if (allowed < limit) {
                                limit = Math.max(0.0, allowed);
                            }
                        }
                    }
                }
            }
            return Math.min(dy, limit);
        }
        int cy0 = floor(y + dy - EPS) - 1;
        int cy1 = floor(y + EPS);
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
                        double by1 = cy + boxes[i + 4];
                        if (by1 > y + EPS || by1 <= y + dy - EPS) {
                            continue; // верхняя грань выше ног или ниже желаемой точки
                        }
                        double allowed = by1 - y;
                        if (allowed > limit) {
                            limit = Math.min(0.0, allowed);
                        }
                    }
                }
            }
        }
        return Math.max(dy, limit);
    }

    /** Допустимое смещение по X из (x, y, z) при попытке сдвинуться на {@code dx}. */
    public static double clipX(PathWorld world, double x, double y, double z, double dx) {
        return clipHorizontal(world, x, y, z, dx, true);
    }

    /** Допустимое смещение по Z из (x, y, z) при попытке сдвинуться на {@code dz}. */
    public static double clipZ(PathWorld world, double x, double y, double z, double dz) {
        return clipHorizontal(world, x, y, z, dz, false);
    }

    /**
     * Упор хитбокса при горизонтальном движении вдоль оси X ({@code alongX}) или Z.
     * Препятствием считается коробка, пересекающая хитбокс по высоте и по поперечной оси.
     */
    private static double clipHorizontal(PathWorld world, double x, double y, double z,
                                         double delta, boolean alongX) {
        if (delta == 0.0) {
            return 0.0;
        }
        double along = alongX ? x : z;
        double side = alongX ? z : x;
        double minY = y + EPS;
        double maxY = y + HEIGHT - EPS;
        double minSide = side - HALF_WIDTH + EPS;
        double maxSide = side + HALF_WIDTH - EPS;
        int cy0 = floor(minY) - 1;
        int cy1 = floor(maxY);
        int cs0 = floor(minSide);
        int cs1 = floor(maxSide);
        double front = along + HALF_WIDTH;
        double back = along - HALF_WIDTH;
        int ca0 = delta > 0.0 ? floor(front - EPS) : floor(back + delta - EPS);
        int ca1 = delta > 0.0 ? floor(front + delta + EPS) : floor(back + EPS);
        double limit = delta;
        for (int ca = ca0; ca <= ca1; ca++) {
            int cx = alongX ? ca : 0;
            for (int cs = cs0; cs <= cs1; cs++) {
                for (int cy = cy0; cy <= cy1; cy++) {
                    int cellX = alongX ? ca : cs;
                    int cellZ = alongX ? cs : ca;
                    double[] boxes = world.collisionBoxes(cellX, cy, cellZ);
                    for (int i = 0; i < boxes.length; i += 6) {
                        double by0 = cy + boxes[i + 1];
                        double by1 = cy + boxes[i + 4];
                        if (by1 <= minY || by0 >= maxY) {
                            continue;
                        }
                        double bSide0;
                        double bSide1;
                        double bAlong0;
                        double bAlong1;
                        if (alongX) {
                            bSide0 = cellZ + boxes[i + 2];
                            bSide1 = cellZ + boxes[i + 5];
                            bAlong0 = cellX + boxes[i];
                            bAlong1 = cellX + boxes[i + 3];
                        } else {
                            bSide0 = cellX + boxes[i];
                            bSide1 = cellX + boxes[i + 3];
                            bAlong0 = cellZ + boxes[i + 2];
                            bAlong1 = cellZ + boxes[i + 5];
                        }
                        if (bSide1 <= minSide || bSide0 >= maxSide) {
                            continue;
                        }
                        if (delta > 0.0) {
                            if (bAlong1 <= front + EPS) {
                                continue; // коробка позади
                            }
                            if (bAlong0 <= front + EPS) {
                                limit = Math.min(limit, 0.0);
                            } else {
                                limit = Math.min(limit, bAlong0 - front);
                            }
                        } else {
                            if (bAlong0 >= back - EPS) {
                                continue; // коробка позади
                            }
                            if (bAlong1 >= back - EPS) {
                                limit = Math.max(limit, 0.0);
                            } else {
                                limit = Math.max(limit, bAlong1 - back);
                            }
                        }
                    }
                }
            }
        }
        return delta > 0.0 ? Math.min(delta, limit) : Math.max(delta, limit);
    }

    private static void maybeLimitUp(double boxMinY, double top, double dy, double limit) {
        // вспомогательный метод оставлен пустым: ограничение вычисляется на месте
    }

    private static double clamp(double value, double limit) {
        if (value > limit) {
            return limit;
        }
        if (value < -limit) {
            return -limit;
        }
        return value;
    }

    private static int floor(double value) {
        return (int) Math.floor(value);
    }
}
