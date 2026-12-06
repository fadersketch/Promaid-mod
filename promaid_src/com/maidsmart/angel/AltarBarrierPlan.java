package com.maidsmart.angel;

import java.util.ArrayList;
import java.util.List;

/**
 * R1814：中央场地屏障带的纯几何计算。
 *
 * <p>输入是 y=7 一层玻璃地板的列坐标，输出凸包内的列掩码；不依赖 Minecraft 类，
 * 两棵源码树逐字节一致，便于离线核对和后续契约测试。
 */
public final class AltarBarrierPlan {

    private AltarBarrierPlan() {
    }

    /** 计算结果：列掩码、玻璃列数、凸包顶点数。 */
    public static final class Plan {
        public final boolean[] mask;
        public final int glassColumns;
        public final int hullVertices;

        Plan(boolean[] mask, int glassColumns, int hullVertices) {
            this.mask = mask;
            this.glassColumns = glassColumns;
            this.hullVertices = hullVertices;
        }
    }

    /**
     * 以 {@code z * sx + x} 为下标，计算玻璃地板凸包覆盖的列。
     *
     * <p>玻璃列少于 3 列时无法围出场地，返回全 false，避免误填。
     */
    public static Plan plan(int sx, int sz, boolean[] glassColumns) {
        boolean[] mask = new boolean[Math.max(0, sx * sz)];
        if (sx <= 0 || sz <= 0 || glassColumns == null) {
            return new Plan(mask, 0, 0);
        }
        List<int[]> points = new ArrayList<>();
        int count = 0;
        for (int i = 0; i < glassColumns.length && i < mask.length; i++) {
            if (glassColumns[i]) {
                points.add(new int[]{i % sx, i / sx});
                count++;
            }
        }
        List<int[]> hull = convexHull(points);
        if (hull.size() >= 3) {
            for (int z = 0; z < sz; z++) {
                for (int x = 0; x < sx; x++) {
                    if (inside(hull, x, z)) {
                        mask[z * sx + x] = true;
                    }
                }
            }
        }
        return new Plan(mask, count, hull.size());
    }

    private static List<int[]> convexHull(List<int[]> input) {
        if (input.size() <= 1) {
            return new ArrayList<>(input);
        }
        List<int[]> pts = new ArrayList<>(input);
        pts.sort((a, b) -> a[0] != b[0] ? Integer.compare(a[0], b[0])
                : Integer.compare(a[1], b[1]));
        List<int[]> unique = new ArrayList<>(pts.size());
        for (int[] p : pts) {
            if (unique.isEmpty()) {
                unique.add(p);
                continue;
            }
            int[] last = unique.get(unique.size() - 1);
            if (last[0] != p[0] || last[1] != p[1]) {
                unique.add(p);
            }
        }
        if (unique.size() <= 2) {
            return unique;
        }
        List<int[]> lower = new ArrayList<>();
        for (int[] p : unique) {
            while (lower.size() >= 2
                    && cross(lower.get(lower.size() - 2), lower.get(lower.size() - 1), p) <= 0L) {
                lower.remove(lower.size() - 1);
            }
            lower.add(p);
        }
        List<int[]> upper = new ArrayList<>();
        for (int i = unique.size() - 1; i >= 0; i--) {
            int[] p = unique.get(i);
            while (upper.size() >= 2
                    && cross(upper.get(upper.size() - 2), upper.get(upper.size() - 1), p) <= 0L) {
                upper.remove(upper.size() - 1);
            }
            upper.add(p);
        }
        lower.remove(lower.size() - 1);
        upper.remove(upper.size() - 1);
        lower.addAll(upper);
        return lower;
    }

    private static long cross(int[] o, int[] a, int[] b) {
        return (long) (a[0] - o[0]) * (b[1] - o[1])
                - (long) (a[1] - o[1]) * (b[0] - o[0]);
    }

    private static boolean inside(List<int[]> hull, int x, int z) {
        boolean inside = false;
        for (int i = 0, j = hull.size() - 1; i < hull.size(); j = i++) {
            int xi = hull.get(i)[0];
            int zi = hull.get(i)[1];
            int xj = hull.get(j)[0];
            int zj = hull.get(j)[1];
            if (((zi > z) != (zj > z))
                    && (x < (double) (xj - xi) * (z - zi) / (zj - zi) + xi)) {
                inside = !inside;
            }
        }
        return inside;
    }
}
