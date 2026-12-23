package com.grisha.path;

/**
 * Абстракция блоков мира для планировщика.
 * Не зависит от классов Minecraft, поэтому алгоритм легко тестировать отдельно.
 *
 * <p>Мир описывается коллизионными коробками блоков, а не только «полный блок / воздух».
 * Это позволяет планировать маршруты по плитам, ступенькам, заборам, люкам, коврам,
 * слоям снега и другим неполным блокам.</p>
 */
public interface PathWorld {
    /** Нет коллизии в клетке. */
    double[] EMPTY_BOXES = new double[0];
    /** Сплошной полный блок [0,1]^3. */
    double[] FULL_BOX = {0.0, 0.0, 0.0, 1.0, 1.0, 1.0};

    /**
     * Коллизионные коробки блока (x, y, z) в локальных координатах [0,1]^3:
     * по 6 чисел на коробку — minX, minY, minZ, maxX, maxY, maxZ.
     * Пустой массив — коллизии нет. Для клеток вне мира или в незагруженных чанках
     * возвращайте {@link #FULL_BOX}, чтобы поиск не строил путь сквозь них.
     *
     * <p>Реализации переопределяют либо этот метод, либо {@link #isPassable(int, int, int)}
     * (как простые тестовые миры из полных блоков).</p>
     */
    default double[] collisionBoxes(int x, int y, int z) {
        return this.isPassable(x, y, z) ? EMPTY_BOXES : FULL_BOX;
    }

    /** Есть ли в клетке жидкость или другая среда, в которую Гриша не заходит. */
    default boolean isHazard(int x, int y, int z) {
        return false;
    }

    /** Проходима ли клетка целиком: нет коллизии и нет жидкости. */
    default boolean isPassable(int x, int y, int z) {
        return !this.isHazard(x, y, z) && this.collisionBoxes(x, y, z).length == 0;
    }

    /** Является ли клетка сплошным полным кубом [0,1]^3. */
    default boolean isSupport(int x, int y, int z) {
        double[] boxes = this.collisionBoxes(x, y, z);
        return boxes.length == 6
            && boxes[0] <= 0.0 && boxes[1] <= 0.0 && boxes[2] <= 0.0
            && boxes[3] >= 1.0 && boxes[4] >= 1.0 && boxes[5] >= 1.0;
    }

    /** Можно ли стоять в клетке на высоте целого блока (ноги на y, под ногами полный блок). */
    default boolean isStandable(int x, int y, int z) {
        return this.isStandingFull(x, y, z);
    }

    private boolean isStandingFull(int x, int y, int z) {
        return this.isPassable(x, y, z) && this.isPassable(x, y + 1, z) && this.isSupport(x, y - 1, z);
    }

    /**
     * Все высоты (в 1/16 блока), на которых можно стоять по центру клетки (x, z),
     * в диапазоне [minH16, maxH16] по возрастанию.
     */
    default int[] standingHeights(int x, int z, int minH16, int maxH16) {
        return PathGeometry.standingHeights(this, x, z, minH16, maxH16);
    }
}
