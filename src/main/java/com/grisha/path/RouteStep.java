package com.grisha.path;

/** Один шаг маршрута: клетка, в которую надо прийти, и тип перехода из предыдущей клетки. */
public record RouteStep(int x, int y, int z, MoveType type) {
    public enum MoveType {
        /** Обычный шаг по земле в соседнюю клетку на той же высоте. */
        WALK,
        /** Прыжок вверх на соседний блок (+1 по Y). */
        JUMP_UP,
        /** Спуск вниз (шаг с края) на 1..MAX_DROP блоков в соседнюю колонку. */
        DROP,
        /** Прыжок через пропасть на ту же высоту. */
        LEAP_FLAT,
        /** Прыжок через пропасть вверх на 1 блок. */
        LEAP_UP,
        /** Прыжок через пропасть вниз на 1–2 блока. */
        LEAP_DOWN;

        /** Выполняется ли шаг прыжком с управляемым полётом. */
        public boolean isLeap() {
            return this == JUMP_UP || this == LEAP_FLAT || this == LEAP_UP || this == LEAP_DOWN;
        }
    }
}
