package com.grisha.path;

/**
 * Точка, где Гриша стоит ногами: центр клетки (x, z) на высоте {@code y + sub/16} блоков.
 * Позволяет описывать опоры на неполных блоках: плитах (sub = 8), люках (sub = 3),
 * заборах (y+1, sub = 8) и т.п.
 */
public record Spot(int x, int y, int z, int sub) {
    /** Создаёт точку по абсолютной высоте ног в единицах 1/16 блока. */
    public static Spot at(int x, int h16, int z) {
        return new Spot(x, Math.floorDiv(h16, 16), z, Math.floorMod(h16, 16));
    }

    /** Абсолютная высота ног в единицах 1/16 блока. */
    public int h16() {
        return this.y * 16 + this.sub;
    }

    /** Абсолютная высота ног в блоках. */
    public double feetY() {
        return this.y + this.sub / 16.0;
    }

    public double centerX() {
        return this.x + 0.5;
    }

    public double centerZ() {
        return this.z + 0.5;
    }
}
