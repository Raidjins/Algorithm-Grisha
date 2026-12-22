package com.grisha.path;

/**
 * Чистая математика прыжка сущности Minecraft (без зависимостей от классов игры).
 * Используется и планировщиком (симуляция траектории прыжка), и самим Гришей
 * (расчёт скорости отрыва и подруливание в полёте).
 *
 * <p>Модель полёта повторяет ванильную ({@code LivingEntity.travelInAir} в 26.2}):
 * каждый тик позиция сдвигается на текущую скорость (с упором в блоки: сначала по Y,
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
    /** Высота хитбокса Гриши. */
    public static final double HEIGHT = 1.8;

    private static final int MAX_TICKS = 80;
    private static final double EPS = 1.0E-4;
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
     * действительно приземлит Гришу в цель.
     *
     * <p>Симулируется ровно то, что делает исполнитель в {@code GrishaEntity}: каждый тик
     * горизонтальная скорость задаётся как «остаток пути до центра цели / суммарный путь
     * за оставшиеся тики» (с ограничением {@link #MAX_STEER_SPEED}), затем выполняется
     * перемещение с упором в блоки (вертикаль, потом горизонталь) и применяются
     * гравитация и сопротивление воздуха.</p>
     *
     * @return true, если Гриша приземлится точно в центр целевой клетки на высоте {@code ty}
     */
    public static boolean canLeap(PathWorld world, double sx, double sy, double sz,
                                  double tx, double ty, double tz) {
        double x = sx;
        double y = sy;
        double z = sz;
        double vy = JUMP_VELOCITY;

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

    /** Допустимое вертикальное смещение из (x, y, z) при попытке сдвинуться на {@code dy}. */
    private static double clipY(PathWorld world, double x, double y, double z, double dy) {
        if (dy == 0.0) {
            return 0.0;
        }
        int x0 = floor(x - HALF_WIDTH + EPS);
        int x1 = floor(x + HALF_WIDTH - EPS);
        int z0 = floor(z - HALF_WIDTH + EPS);
        int z1 = floor(z + HALF_WIDTH - EPS);
        double limit = dy;
        if (dy > 0.0) {
            double top = y + HEIGHT;
            int cy0 = ceil(top - EPS);
            int cy1 = floor(top + dy + EPS);
            for (int cy = cy0; cy <= cy1; cy++) {
                for (int cz = z0; cz <= z1; cz++) {
                    for (int cx = x0; cx <= x1; cx++) {
                        if (!world.isPassable(cx, cy, cz)) {
                            limit = Math.min(limit, Math.max(0.0, cy - top));
                        }
                    }
                }
            }
            return Math.min(dy, limit);
        }
        // Движение вниз: блокируют блоки, верхняя грань которых (cy + 1) лежит на пути.
        int k0 = ceil(y + dy);
        int k1 = floor(y + EPS);
        for (int k = k0; k <= k1; k++) {
            int cy = k - 1;
            for (int cz = z0; cz <= z1; cz++) {
                for (int cx = x0; cx <= x1; cx++) {
                    if (!world.isPassable(cx, cy, cz)) {
                        limit = Math.max(limit, Math.min(0.0, k - y));
                    }
                }
            }
        }
        return Math.max(dy, limit);
    }

    /** Допустимое смещение по X из (x, y, z) при попытке сдвинуться на {@code dx}. */
    private static double clipX(PathWorld world, double x, double y, double z, double dx) {
        if (dx == 0.0) {
            return 0.0;
        }
        int y0 = floor(y + EPS);
        int y1 = floor(y + HEIGHT - EPS);
        int z0 = floor(z - HALF_WIDTH + EPS);
        int z1 = floor(z + HALF_WIDTH - EPS);
        double limit = dx;
        if (dx > 0.0) {
            double front = x + HALF_WIDTH;
            int cx0 = ceil(front - EPS);
            int cx1 = floor(front + dx + EPS);
            for (int cx = cx0; cx <= cx1; cx++) {
                for (int cy = y0; cy <= y1; cy++) {
                    for (int cz = z0; cz <= z1; cz++) {
                        if (!world.isPassable(cx, cy, cz)) {
                            limit = Math.min(limit, Math.max(0.0, cx - front));
                        }
                    }
                }
            }
            return Math.min(dx, limit);
        }
        double back = x - HALF_WIDTH;
        int k0 = ceil(back + dx);
        int k1 = floor(back + EPS);
        for (int k = k0; k <= k1; k++) {
            int cx = k - 1;
            for (int cy = y0; cy <= y1; cy++) {
                for (int cz = z0; cz <= z1; cz++) {
                    if (!world.isPassable(cx, cy, cz)) {
                        limit = Math.max(limit, Math.min(0.0, k - back));
                    }
                }
            }
        }
        return Math.max(dx, limit);
    }

    /** Допустимое смещение по Z из (x, y, z) при попытке сдвинуться на {@code dz}. */
    private static double clipZ(PathWorld world, double x, double y, double z, double dz) {
        if (dz == 0.0) {
            return 0.0;
        }
        int y0 = floor(y + EPS);
        int y1 = floor(y + HEIGHT - EPS);
        int x0 = floor(x - HALF_WIDTH + EPS);
        int x1 = floor(x + HALF_WIDTH - EPS);
        double limit = dz;
        if (dz > 0.0) {
            double front = z + HALF_WIDTH;
            int cz0 = ceil(front - EPS);
            int cz1 = floor(front + dz + EPS);
            for (int cz = cz0; cz <= cz1; cz++) {
                for (int cy = y0; cy <= y1; cy++) {
                    for (int cx = x0; cx <= x1; cx++) {
                        if (!world.isPassable(cx, cy, cz)) {
                            limit = Math.min(limit, Math.max(0.0, cz - front));
                        }
                    }
                }
            }
            return Math.min(dz, limit);
        }
        double back = z - HALF_WIDTH;
        int k0 = ceil(back + dz);
        int k1 = floor(back + EPS);
        for (int k = k0; k <= k1; k++) {
            int cz = k - 1;
            for (int cy = y0; cy <= y1; cy++) {
                for (int cx = x0; cx <= x1; cx++) {
                    if (!world.isPassable(cx, cy, cz)) {
                        limit = Math.max(limit, Math.min(0.0, k - back));
                    }
                }
            }
        }
        return Math.max(dz, limit);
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

    private static int ceil(double value) {
        return (int) Math.ceil(value);
    }
}
