package com.grisha.path;

/**
 * Один шаг маршрута: клетка, в которую надо прийти, высота ног внутри клетки
 * ({@code sub}/16 блока) и тип перехода из предыдущей клетки.
 */
public record RouteStep(int x, int y, int z, int sub, MoveType type) {
    /** Шаг на высоте целого блока (sub = 0). */
    public RouteStep(int x, int y, int z, MoveType type) {
        this(x, y, z, 0, type);
    }

    /** Создаёт шаг по абсолютной высоте ног в единицах 1/16 блока. */
    public static RouteStep at(int x, int h16, int z, MoveType type) {
        return new RouteStep(x, Math.floorDiv(h16, 16), z, Math.floorMod(h16, 16), type);
    }

    /** Абсолютная высота ног в единицах 1/16 блока. */
    public int h16() {
        return this.y * 16 + this.sub;
    }

    /** Абсолютная высота ног в блоках. */
    public double feetY() {
        return this.y + this.sub / 16.0;
    }

    public Spot spot() {
        return new Spot(this.x, this.y, this.z, this.sub);
    }

    public enum MoveType {
        /** Обычный шаг по земле в соседнюю клетку (в т.ч. подъём по ступенькам не выше 0.6). */
        WALK,
        /** Прыжок вверх в соседнюю клетку. */
        JUMP_UP,
        /** Спуск вниз (шаг с края) в соседнюю колонку. */
        DROP,
        /** Прыжок через пропасть на ту же высоту. */
        LEAP_FLAT,
        /** Прыжок через пропасть вверх. */
        LEAP_UP,
        /** Прыжок через пропасть вниз. */
        LEAP_DOWN;

        /** Выполняется ли шаг прыжком с управляемым полётом. */
        public boolean isLeap() {
            return this == JUMP_UP || this == LEAP_FLAT || this == LEAP_UP || this == LEAP_DOWN;
        }
    }
}
