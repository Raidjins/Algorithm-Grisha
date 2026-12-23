package com.grisha.path;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/**
 * Кэширующая обёртка над {@link PathWorld} на время одного поиска:
 * коробки и опасность клеток читаются из мира не больше одного раза,
 * а стоячие высоты колонок считаются лениво по полосам высотой 4 блока.
 */
public final class SearchWorld implements PathWorld {
    /** Высота полосы кэша стоячих высот в единицах 1/16 блока (4 блока). */
    private static final int BAND = 64;

    private final PathWorld delegate;
    private final Map<Long, double[]> boxes = new HashMap<>();
    private final Map<Long, Boolean> hazards = new HashMap<>();
    private final Map<Long, int[]> bandSpots = new HashMap<>();

    public SearchWorld(PathWorld delegate) {
        this.delegate = delegate;
    }

    private static long cellKey(int x, int y, int z) {
        return (((long) x & 0x3FFFFFFL) << 38)
            | (((long) z & 0x3FFFFFFL) << 12)
            | ((long) y & 0xFFFL);
    }

    private static long bandKey(int x, int z, int band) {
        return (((long) x & 0x3FFFFFFL) << 38)
            | (((long) z & 0x3FFFFFFL) << 12)
            | ((long) band & 0xFFFL);
    }

    @Override
    public double[] collisionBoxes(int x, int y, int z) {
        long key = cellKey(x, y, z);
        double[] value = this.boxes.get(key);
        if (value == null) {
            value = this.delegate.collisionBoxes(x, y, z);
            if (value == null) {
                value = FULL_BOX;
            }
            this.boxes.put(key, value);
        }
        return value;
    }

    @Override
    public boolean isHazard(int x, int y, int z) {
        long key = cellKey(x, y, z);
        Boolean value = this.hazards.get(key);
        if (value == null) {
            value = this.delegate.isHazard(x, y, z);
            this.hazards.put(key, value);
        }
        return value;
    }

    /** Стоячие высоты колонки (x, z) в диапазоне [minH16, maxH16] по возрастанию. */
    @Override
    public int[] standingHeights(int x, int z, int minH16, int maxH16) {
        if (minH16 > maxH16) {
            return new int[0];
        }
        int bandLo = Math.floorDiv(minH16, BAND);
        int bandHi = Math.floorDiv(maxH16, BAND);
        int[] result = new int[8];
        int count = 0;
        for (int band = bandLo; band <= bandHi; band++) {
            int[] all = this.spotsInBand(x, z, band);
            for (int h16 : all) {
                if (h16 < minH16 || h16 > maxH16) {
                    continue;
                }
                if (count == result.length) {
                    result = Arrays.copyOf(result, count * 2);
                }
                result[count++] = h16;
            }
        }
        return count == result.length ? result : Arrays.copyOf(result, count);
    }

    private int[] spotsInBand(int x, int z, int band) {
        long key = bandKey(x, z, band);
        int[] value = this.bandSpots.get(key);
        if (value == null) {
            int base = band * BAND;
            value = PathGeometry.standingHeights(this, x, z, base, base + BAND - 1);
            this.bandSpots.put(key, value);
        }
        return value;
    }
}
