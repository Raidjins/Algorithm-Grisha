package com.grisha.path;

/**
 * Абстракция блоков мира для планировщика пути.
 * Не зависит от классов Minecraft, поэтому алгоритм легко тестировать отдельно.
 */
public interface PathWorld {
    /** Можно ли пройти клетку (x, y, z): нет коллизии и нет жидкости. */
    boolean isPassable(int x, int y, int z);

    /** Является ли клетка (x, y, z) полным твёрдым блоком-опорой. */
    boolean isSupport(int x, int y, int z);

    /** Можно ли стоять в клетке: ноги и голова свободны, под ногами полная опора. */
    default boolean isStandable(int x, int y, int z) {
        return this.isPassable(x, y, z) && this.isPassable(x, y + 1, z) && this.isSupport(x, y - 1, z);
    }
}
