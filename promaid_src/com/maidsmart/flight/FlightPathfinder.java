package com.maidsmart.flight;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

/**
 * 三维绕行寻路（扫帚 / 直升机）：从当前位置到目标点找一条不被方块挡住的路。
 *
 * <p>先按 0.5 格步长沿直线扫一遍身位盒子，通得过就直接返回两端点——绝大多数飞行走这条快路，
 * 一个节点都不展开。被挡才在两地包围盒外扩（水平 32 / 上 48 / 下 24）的格点上跑 A*
 * （6 邻接、2~3 格步长、节点与时间双预算），最后用视线拉直把折线压成几个拐点。
 *
 * <p>能不能过按碰撞形状判（草/花/火把没有碰撞箱，放行；玻璃板/台阶/栅栏拦住），并且把
 * {@link Body} 描述的身位整体算进去。未加载的区块按"能过"处理：否则远处目标会被误判成无路；
 * 真到那儿被挡时，扫帚自带的卡墙脱困与危险绕行会兜住。
 */
public final class FlightPathfinder {

    /** 身位（相对路径点的局部盒）：半宽、脚下偏移、头顶偏移、离方块的最小余量 */
    public record Body(double halfWidth, double low, double high, double clearance) {
        public Body(double halfWidth, double low, double high) {
            this(halfWidth, low, high, 0.0);
        }

        public Body inflate(double d) {
            return new Body(halfWidth + d, low - d, high + d, clearance);
        }

        /** 外扩出余量后的身位：规划出的拐点必须离任何方块表面至少这么远 */
        public Body padded() {
            return clearance <= 0.0
                    ? this
                    : new Body(halfWidth + clearance, low - clearance, high + clearance, 0.0);
        }
    }

    /**
     * 扫帚：她 0.6×1.5。半宽取 0.8（整宽 1.6）是刻意的——1 格宽的口子只有 1.0，
     * 一定塞不下，避免她"钻一格空子"进去被卡住。余量 0.45：拐点不贴墙面/地面。
     */
    public static final Body BROOM = new Body(0.80, 0.0, 1.55, 0.45);
    /** 玩家同乘扫帚：两个乘客并排（±0.35），整体约 1.3 宽 */
    public static final Body BROOM_TANDEM = new Body(0.90, 0.0, 1.55, 0.55);
    /** 飞行载具（直升机）：机身约 2.7 宽，留到 3.2 格 */
    public static final Body VEHICLE = new Body(1.60, 0.0, 2.10, 0.70);
    /** 鞘翅：她本人 0.6×1.5（翼展不参与碰撞）。余量最大——滑翔需要俯冲/抬头的回旋空间 */
    public static final Body ELYTRA = new Body(0.75, 0.0, 1.70, 1.25);

    /** 规划结论：points 为 null = 没找到；reason 给日志与聊天栏 */
    public record Result(List<Vec3> points, String reason) {
        public boolean ok() {
            return points != null && points.size() >= 2;
        }
    }

    private static final double MARGIN_H = 32.0;
    private static final double MARGIN_UP = 48.0;
    private static final double MARGIN_DOWN = 24.0;
    private static final int MAX_CELLS = 400_000;
    private static final int MAX_NODES = 20_000;
    private static final long MAX_NS = 60_000_000L;
    /** 启发式放大：2.5 = 偏向"先奔着终点去"的加权 A*。绕路只要一条能走的路，不在乎最短 */
    private static final double HEURISTIC_WEIGHT = 2.5;
    private static final double LOS_STEP = 0.5;
    private static final double MAX_SEGMENT = 24.0;
    private static final int CELL_CACHE_CAP = 300_000;
    /** 鞘翅斜升/斜降的最大坡度（竖直 ÷ 水平）：0.6 ≈ 31°，有烟花推进时爬得上去；再陡就成竖直阶梯了 */
    private static final double MAX_CLIMB_SLOPE = 0.6;
    /** 单个拐点最多抬高多少去找"带余量的空位" */
    private static final double NODE_LIFT = 12.0;
    /** 线段两端各让出多少格不要求余量（起降点本来就可能贴地/贴墙） */
    private static final double TAPER = 4.0;

    private FlightPathfinder() {
    }

    /**
     * 规划一条航线。直线可通时返回 {@code [from, to]}（调用方由此保持旧行为）。
     * @param body 她的身位（扫帚 {@link #BROOM} / 载具 {@link #VEHICLE}）
     */
    public static Result plan(Level level, Vec3 from, Vec3 to, Body body) {
        try {
            if (level == null || from == null || to == null || body == null) {
                return new Result(null, "参数缺失");
            }
            if (from.m_82554_(to) < 2.0) {
                return new Result(List.of(from, to), "近在眼前");
            }
            Hit direct = firstHit(level, from, to, body);
            if (direct == null) {
                return new Result(List.of(from, to), "直线可通");
            }
            Search search = new Search(level, from, to, body);
            List<Vec3> raw = search.run();
            if (raw != null) {
                List<Vec3> pts = pull(raw, body, search.step, search.cache, level);
                pts = adjust(level, pts, body, search.cache);
                // 鞘翅：拐点实在清不出净空（密林/矿洞）就宁可走高空的"爬升—平飞—下降"，
                // 也不要把她往贴着方块的拐点上引——那正是"看着近、飞不到"的来源。
                if (body.clearance() >= 1.0 && !cleared(level, pts, body, search.cache)) {
                    List<Vec3> over = ladder(level, from, to, body);
                    if (over != null) {
                        over = adjust(level, over, body, new HashMap<>());
                        return new Result(over, "直线在 " + direct.describe()
                                + " 被挡，拐点净空不足，改从上方越过");
                    }
                }
                return new Result(pts, "直线在 " + direct.describe() + " 被挡，绕行 " + pts.size() + " 段");
            }
            // A* 没找到（多半是搜索预算用完/地形太碎）→ 退一步"爬升—平飞—下降"：
            // 找一层够高的高度，三段都通就按这条走。山脊/城墙/树林这类最常见的挡路它都能过。
            List<Vec3> over = ladder(level, from, to, body);
            if (over != null) {
                over = adjust(level, over, body, new HashMap<>());
                return new Result(over, "直线在 " + direct.describe() + " 被挡，改从上方越过");
            }
            return new Result(null, "绕行没找到路（直线在 " + direct.describe() + " 被挡）");
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("FlightPathfinder", ignored);
            return new Result(null, "寻路异常");
        }
    }

    /**
     * 鞘翅专用：直线可通就直飞；否则用"斜升—平飞—斜降"（节点少、坡度缓，适合滑翔）。
     * 都不行再退回 {@link #plan} 的 A* / 竖梯。
     */
    public static Result planElytra(Level level, Vec3 from, Vec3 to, Body body) {
        try {
            if (level == null || from == null || to == null || body == null) {
                return new Result(null, "参数缺失");
            }
            if (from.m_82554_(to) < 8.0) {
                return plan(level, from, to, body);
            }
            // 鞘翅的"直线可通"要带余量：只是不碰撞不够，贴着树冠/山脊的直线她飞得很难受
            Hit direct = firstHit(level, from, to, body.padded());
            if (direct == null) {
                return new Result(List.of(from, to), "直线可通");
            }
            List<Vec3> cruise = diagonal(level, from, to, body);
            if (cruise != null) {
                return new Result(cruise, "直线在 " + direct.describe() + " 被挡，改从上方斜升越过");
            }
            return plan(level, from, to, body);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("FlightPathfinder", ignored);
            return new Result(null, "寻路异常");
        }
    }

    /**
     * 斜升—平飞—斜降：按最大坡度铺节点（高差越大，爬升段越长，不会出现"10 格内抬 30 格"
     * 这种她根本爬不上去的拐点），逐层抬高巡航高度，整条通就返回。
     */
    private static List<Vec3> diagonal(Level level, Vec3 from, Vec3 to, Body body) {
        Map<Long, Boolean> cache = new HashMap<>();
        double dx = to.f_82479_ - from.f_82479_;
        double dz = to.f_82481_ - from.f_82481_;
        double horiz = Math.sqrt(dx * dx + dz * dz);
        if (horiz < 24.0) {
            return null;
        }
        double ux = dx / horiz;
        double uz = dz / horiz;
        double base = Math.max(from.f_82480_, to.f_82480_);
        double[] offs = {8, 16, 24, 32, 48, 64, 80, 96, 112, 128};
        for (double off : offs) {
            double y = base + off;
            if (y > 316.0) {
                break;
            }
            double runC = Math.max(1.0, (y - from.f_82480_) / MAX_CLIMB_SLOPE);
            double runD = Math.max(1.0, (y - to.f_82480_) / MAX_CLIMB_SLOPE);
            if (runC + runD > horiz - 4.0) {
                // 这条航线不够长，爬不到这个高度（更高只会更陡）——留给 plan() 的 A*/竖梯兜底
                continue;
            }
            Vec3 a = new Vec3(from.f_82479_ + ux * runC, y, from.f_82481_ + uz * runC);
            Vec3 d = new Vec3(to.f_82479_ - ux * runD, y, to.f_82481_ - uz * runD);
            List<Vec3> pts = new ArrayList<>(6);
            pts.add(from);
            pts.add(a);
            double cruise = horiz - runC - runD;
            if (cruise > 6.0) {
                double third = cruise / 3.0;
                pts.add(new Vec3(a.f_82479_ + ux * third, y, a.f_82481_ + uz * third));
                pts.add(new Vec3(a.f_82479_ + ux * third * 2.0, y, a.f_82481_ + uz * third * 2.0));
            }
            pts.add(d);
            pts.add(to);
            // 巡航段按"带余量"核：贴着山脊/树冠飞过去会被拦；爬升/下降段按原身位判，
            // 因为两端本来就贴地/贴墙（她此刻的位置、玩家点的目标）。
            Body pad = body.padded();
            if (!clearPath(level, from, a, body, cache)
                    || !clearPath(level, a, d, pad, cache)
                    || !clearPath(level, d, to, body, cache)) {
                continue;
            }
            List<Vec3> fixed = adjust(level, pts, body, cache);
            if (!cleared(level, fixed, body, cache)) {
                continue; // 这层的拐点挤不出净空，换更高的层
            }
            return fixed;
        }
        return null;
    }

    /* ==================== 视线 / 身位判定 ==================== */
    /** 一处阻挡：位置 + 方块注册名 */
    private record Hit(Vec3 pos, String block) {
        String describe() {
            return String.format(java.util.Locale.ROOT, "%.0f, %.0f, %.0f（%s）",
                    pos.f_82479_, pos.f_82480_, pos.f_82481_, block);
        }
    }

    /** 直线第一处阻挡（两端各让开 1 格，免得"她正贴着方块"被误判成无路） */
    private static Hit firstHit(Level level, Vec3 a, Vec3 b, Body body) {
        return scanSegment(level, a, b, body, new HashMap<>(), 1.0, 1.0);
    }

    /** 整段是否畅通（两端都算） */
    private static boolean clearSegment(Level level, Vec3 a, Vec3 b, Body body,
                                        Map<Long, Boolean> cache) {
        return scanSegment(level, a, b, body, cache, 0.0, 0.0) == null;
    }

    /** 给"曲线化后的临时轨道"复核用：这一小段按身位是否畅通 */
    public static boolean freeSegment(Level level, Vec3 a, Vec3 b, Body body) {
        return clearSegment(level, a, b, body, new HashMap<>());
    }

    private static Hit scanSegment(Level level, Vec3 a, Vec3 b, Body body,
                                   Map<Long, Boolean> cache, double skipA, double skipB) {
        double len = a.m_82554_(b);
        if (len < 1.0E-4) {
            return null;
        }
        double begin = Math.min(skipA, len * 0.45);
        double end = len - Math.min(skipB, len * 0.45);
        if (end <= begin) {
            end = begin;
        }
        int steps = Math.max(1, (int) Math.ceil((end - begin) / LOS_STEP));
        for (int k = 0; k <= steps; k++) {
            double d = begin + (end - begin) * (k / (double) steps);
            Vec3 p = a.m_82549_(b.m_82546_(a).m_82490_(d / len));
            if (!passable(level, p.f_82479_, p.f_82480_, p.f_82481_, body, cache)) {
                return firstSolidCell(level, p, body, cache);
            }
        }
        return null;
    }

    /** 报"到底是哪一格挡住了"——不是采样点自己那一格（采样点常常是空气） */
    private static Hit firstSolidCell(Level level, Vec3 p, Body body, Map<Long, Boolean> cache) {
        int x0 = floor(p.f_82479_ - body.halfWidth());
        int x1 = floor(p.f_82479_ + body.halfWidth());
        int z0 = floor(p.f_82481_ - body.halfWidth());
        int z1 = floor(p.f_82481_ + body.halfWidth());
        int y0 = floor(p.f_82480_ + body.low());
        int y1 = floor(p.f_82480_ + body.high());
        for (int bx = x0; bx <= x1; bx++) {
            for (int bz = z0; bz <= z1; bz++) {
                for (int by = y0; by <= y1; by++) {
                    if (solidCell(level, bx, by, bz, cache)) {
                        return new Hit(new Vec3(bx + 0.5, by + 0.5, bz + 0.5),
                                blockId(level, new BlockPos(bx, by, bz)));
                    }
                }
            }
        }
        return new Hit(p, "?");
    }

    private static String blockId(Level level, BlockPos pos) {
        try {
            BlockState st = level.m_8055_(pos);
            return String.valueOf(net.minecraft.core.registries.BuiltInRegistries.f_256975_
                    .m_7981_(st.m_60734_()));
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("FlightPathfinder", ignored);
            return "?";
        }
    }

    /** 以路径点为中心、把整个身位盒铺进方块网格逐格查碰撞 */
    private static boolean passable(Level level, double x, double y, double z, Body body,
                                    Map<Long, Boolean> cache) {
        int x0 = floor(x - body.halfWidth());
        int x1 = floor(x + body.halfWidth());
        int z0 = floor(z - body.halfWidth());
        int z1 = floor(z + body.halfWidth());
        int y0 = floor(y + body.low());
        int y1 = floor(y + body.high());
        for (int bx = x0; bx <= x1; bx++) {
            for (int bz = z0; bz <= z1; bz++) {
                for (int by = y0; by <= y1; by++) {
                    if (solidCell(level, bx, by, bz, cache)) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    /** 单格是否挡路（带缓存）。未加载的区块按"不挡"处理，见类注释 */
    private static boolean solidCell(Level level, int x, int y, int z, Map<Long, Boolean> cache) {
        long key = cellKey(x, y, z);
        Boolean hit = cache.get(key);
        if (hit != null) {
            return hit;
        }
        boolean solid = false;
        try {
            BlockPos pos = new BlockPos(x, y, z);
            if (level.m_46749_(pos)) {
                BlockState st = level.m_8055_(pos);
                solid = !st.m_60812_(level, pos).m_83281_();
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("FlightPathfinder", ignored);
        }
        if (cache.size() > CELL_CACHE_CAP) {
            cache.clear();
        }
        cache.put(key, solid);
        return solid;
    }

    private static long cellKey(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (y & 0xFFF);
    }

    private static int floor(double v) {
        int i = (int) v;
        return v < i ? i - 1 : i;
    }

    /* ==================== 拐点离方块留余量 ==================== */

    /** 整条折线的中间拐点是否都带余量（首尾不算：起降点可能贴地） */
    private static boolean cleared(Level level, List<Vec3> pts, Body body,
                                   Map<Long, Boolean> cache) {
        Body pad = body.padded();
        for (int i = 1; i + 1 < pts.size(); i++) {
            Vec3 p = pts.get(i);
            if (!passable(level, p.f_82479_, p.f_82480_, p.f_82481_, pad, cache)) {
                return false;
            }
        }
        return true;
    }

    /**
     * 拐点挪到"带余量"的空位：先竖直抬高（平地上最常见的贴地点），抬不出去再在四周找。
     * 候选必须同时满足"带余量"和"前后两段仍通"，否则不采用；一个都没有就保持原地。
     * 首尾不挪：她自己站的位置、玩家点的目标本来就可能在窄处。
     */
    private static List<Vec3> adjust(Level level, List<Vec3> pts, Body body,
                                     Map<Long, Boolean> cache) {
        if (pts.size() <= 2) {
            return pts;
        }
        Body pad = body.padded();
        List<Vec3> out = new ArrayList<>(pts);
        for (int i = 1; i < out.size() - 1; i++) {
            Vec3 orig = out.get(i);
            if (passable(level, orig.f_82479_, orig.f_82480_, orig.f_82481_, pad, cache)) {
                continue; // 已经够余量，别动
            }
            Vec3 q = clearNode(level, orig, pad, out.get(i - 1), out.get(i + 1), body, cache);
            if (q != null) {
                out.set(i, q);
            }
        }
        return out;
    }

    /** 找最近的"带余量且不破坏前后两段"的位置；找不到返回 null */
    private static Vec3 clearNode(Level level, Vec3 p, Body pad, Vec3 prev, Vec3 next,
                                  Body body, Map<Long, Boolean> cache) {
        for (double dy = 0.5; dy <= NODE_LIFT; dy += 0.5) {
            Vec3 q = new Vec3(p.f_82479_, p.f_82480_ + dy, p.f_82481_);
            if (okAt(level, q, pad, prev, next, body, cache)) {
                return q;
            }
        }
        for (double r = 1.0; r <= 8.0; r += 1.0) {
            for (int k = 0; k < 8; k++) {
                double ang = k * Math.PI / 4.0;
                double x = p.f_82479_ + Math.cos(ang) * r;
                double z = p.f_82481_ + Math.sin(ang) * r;
                for (double dy = 0.0; dy <= 3.0; dy += 1.0) {
                    Vec3 q = new Vec3(x, p.f_82480_ + dy, z);
                    if (okAt(level, q, pad, prev, next, body, cache)) {
                        return q;
                    }
                }
            }
        }
        return null;
    }

    private static boolean okAt(Level level, Vec3 q, Body pad, Vec3 prev, Vec3 next,
                                Body body, Map<Long, Boolean> cache) {
        return passable(level, q.f_82479_, q.f_82480_, q.f_82481_, pad, cache)
                && clearSegment(level, prev, q, body, cache)
                && clearSegment(level, q, next, body, cache);
    }

    /**
     * 一整段"中段必须带余量、两端各让 TAPER 格"的净空判定。只判原身位不够——
     * 贴着山脊/树冠擦过去在碰撞上合法，飞起来却过不去。
     */
    private static boolean clearPath(Level level, Vec3 a, Vec3 b, Body body,
                                     Map<Long, Boolean> cache) {
        double len = a.m_82554_(b);
        if (len <= TAPER * 2.0) {
            return clearSegment(level, a, b, body, cache);
        }
        double t = TAPER / len;
        Vec3 a1 = a.m_82549_(b.m_82546_(a).m_82490_(t));
        Vec3 b1 = b.m_82549_(a.m_82546_(b).m_82490_(t));
        return clearSegment(level, a, a1, body, cache)
                && clearSegment(level, a1, b1, body.padded(), cache)
                && clearSegment(level, b1, b, body, cache);
    }

    /* ==================== 直线化 ==================== */

    /** 从后往前找"最远还看得见"的节点，把 A* 的阶梯折线压成少量拐点 */
    private static List<Vec3> pull(List<Vec3> raw, Body body, double step,
                                   Map<Long, Boolean> cache, Level level) {
        List<Vec3> out = new ArrayList<>();
        out.add(raw.get(0));
        int n = raw.size();
        int span = Math.max(2, (int) Math.ceil(MAX_SEGMENT / Math.max(0.5, step)));
        int i = 0;
        int guard = 0;
        while (i < n - 1 && guard++ < 8192) {
            int best = i + 1;
            int maxJ = Math.min(n - 1, i + span);
            for (int j = maxJ; j > i + 1; j--) {
                Vec3 a = raw.get(i);
                Vec3 b = raw.get(j);
                if (a.m_82554_(b) > MAX_SEGMENT) {
                    continue;
                }
                if (clearPath(level, a, b, body, cache)) {
                    best = j;
                    break;
                }
            }
            out.add(raw.get(best));
            i = best;
        }
        return out;
    }

    /* ==================== 格点 A* ==================== */

    private static final int[] DX = {1, -1, 0, 0, 0, 0};
    private static final int[] DY = {0, 0, 1, -1, 0, 0};
    private static final int[] DZ = {0, 0, 0, 0, 1, -1};

    private record OpenNode(double f, int idx) implements Comparable<OpenNode> {
        @Override
        public int compareTo(OpenNode o) {
            int c = Double.compare(f, o.f);
            return c != 0 ? c : Integer.compare(idx, o.idx);
        }
    }

    private static final class Search {
        private final Level level;
        private final Vec3 from;
        private final Vec3 to;
        private final Body body;
        private final double step;
        private final double ox;
        private final double oy;
        private final double oz;
        private final int nx;
        private final int ny;
        private final int nz;
        private final int start;
        private final int goal;
        private final Vec3 goalPos;
        private final float[] g;
        private final int[] parent;
        private final byte[] closed;
        private final Map<Long, Boolean> cache = new HashMap<>();
        private int expanded;

        Search(Level level, Vec3 from, Vec3 to, Body body) {
            this.level = level;
            this.from = from;
            this.to = to;
            this.body = body;
            double s = body.halfWidth() > 1.0 ? 3.0 : 2.0;
            double minX = Math.min(from.f_82479_, to.f_82479_) - MARGIN_H;
            double maxX = Math.max(from.f_82479_, to.f_82479_) + MARGIN_H;
            double minZ = Math.min(from.f_82481_, to.f_82481_) - MARGIN_H;
            double maxZ = Math.max(from.f_82481_, to.f_82481_) + MARGIN_H;
            double minY = Math.max(-64.0, Math.min(from.f_82480_, to.f_82480_) - MARGIN_DOWN);
            double maxY = Math.min(320.0, Math.max(from.f_82480_, to.f_82480_) + MARGIN_UP);
            double lx;
            double ly;
            double lz;
            int lx0;
            int ly0;
            int lz0;
            while (true) {
                lx = Math.floor(minX / s) * s;
                ly = Math.floor(minY / s) * s;
                lz = Math.floor(minZ / s) * s;
                lx0 = (int) Math.ceil((maxX - lx) / s) + 1;
                ly0 = (int) Math.ceil((maxY - ly) / s) + 1;
                lz0 = (int) Math.ceil((maxZ - lz) / s) + 1;
                if ((long) lx0 * ly0 * lz0 <= MAX_CELLS || s >= 8.0) {
                    break;
                }
                s *= 1.5;
            }
            this.step = s;
            this.ox = lx;
            this.oy = ly;
            this.oz = lz;
            this.nx = Math.max(1, lx0);
            this.ny = Math.max(1, ly0);
            this.nz = Math.max(1, lz0);
            int total = this.nx * this.ny * this.nz;
            boolean fits = total > 0 && (long) this.nx * this.ny * this.nz <= MAX_CELLS;
            this.g = new float[fits ? total : 1];
            this.parent = new int[fits ? total : 1];
            this.closed = new byte[fits ? total : 1];
            Arrays.fill(this.g, Float.MAX_VALUE);
            Arrays.fill(this.parent, -1);
            int si = fits ? snap(from) : -1;
            int gi = fits ? snap(to) : -1;
            this.start = si;
            this.goal = gi;
            this.goalPos = gi >= 0 ? posOf(gi) : to;
        }

        List<Vec3> run() {
            if (start < 0 || goal < 0) {
                return null;
            }
            if (start == goal) {
                return new ArrayList<>(List.of(from, to));
            }
            g[start] = 0.0f;
            PriorityQueue<OpenNode> open = new PriorityQueue<>();
            open.add(new OpenNode(h(start), start));
            long deadline = System.nanoTime() + MAX_NS;
            boolean found = false;
            while (!open.isEmpty()) {
                OpenNode cur = open.poll();
                if (closed[cur.idx()] != 0) {
                    continue;
                }
                closed[cur.idx()] = 1;
                if (cur.idx() == goal) {
                    found = true;
                    break;
                }
                if (++expanded > MAX_NODES) {
                    return null;
                }
                if ((expanded & 0xFF) == 0 && System.nanoTime() > deadline) {
                    return null;
                }
                int iz = cur.idx() / (nx * ny);
                int rem = cur.idx() - iz * nx * ny;
                int iy = rem / nx;
                int ix = rem - iy * nx;
                double px = ox + ix * step;
                double py = oy + iy * step;
                double pz = oz + iz * step;
                for (int d = 0; d < 6; d++) {
                    int ax = ix + DX[d];
                    int ay = iy + DY[d];
                    int az = iz + DZ[d];
                    if (ax < 0 || ax >= nx || ay < 0 || ay >= ny || az < 0 || az >= nz) {
                        continue;
                    }
                    int ni = idx(ax, ay, az);
                    if (closed[ni] != 0) {
                        continue;
                    }
                    double qx = ox + ax * step;
                    double qy = oy + ay * step;
                    double qz = oz + az * step;
                    if (!passable(level, qx, qy, qz, body, cache)) {
                        continue;
                    }
                    if (!edgeOpen(px, py, pz, qx, qy, qz)) {
                        continue;
                    }
                    float cost = (float) step + (DY[d] != 0 ? (float) (step * 0.35) : 0.0f);
                    float ng = g[cur.idx()] + cost;
                    if (ng < g[ni]) {
                        g[ni] = ng;
                        parent[ni] = cur.idx();
                        open.add(new OpenNode(ng + h(ni), ni));
                    }
                }
            }
            if (!found) {
                return null;
            }
            return rebuild();
        }

        /** 边中间按 1 格间隔补采样：2 格网格只有中点，3 格网格有 1/3、2/3 两点 */
        private boolean edgeOpen(double x1, double y1, double z1,
                                 double x2, double y2, double z2) {
            int samples = Math.max(2, (int) Math.ceil(step));
            for (int k = 1; k < samples; k++) {
                double t = k / (double) samples;
                if (!passable(level, x1 + (x2 - x1) * t, y1 + (y2 - y1) * t,
                        z1 + (z2 - z1) * t, body, cache)) {
                    return false;
                }
            }
            return true;
        }

        private List<Vec3> rebuild() {
            List<Vec3> rev = new ArrayList<>();
            int i = goal;
            int guard = 0;
            while (i >= 0 && guard++ <= nx * ny * nz) {
                rev.add(posOf(i));
                if (i == start) {
                    break;
                }
                i = parent[i];
            }
            if (i != start) {
                return null;
            }
            List<Vec3> pts = new ArrayList<>(rev.size() + 2);
            pts.add(from);
            for (int k = rev.size() - 1; k >= 0; k--) {
                pts.add(rev.get(k));
            }
            pts.add(to);
            return pts;
        }

        /** 起点/终点格被方块占着时，就近上下找一格可站的点（最多 6 格） */
        private int snap(Vec3 p) {
            int ix = clamp((int) Math.round((p.f_82479_ - ox) / step), 0, nx - 1);
            int iy = clamp((int) Math.round((p.f_82480_ - oy) / step), 0, ny - 1);
            int iz = clamp((int) Math.round((p.f_82481_ - oz) / step), 0, nz - 1);
            if (okNode(ix, iy, iz)) {
                return idx(ix, iy, iz);
            }
            for (int dy = 1; dy <= 6; dy++) {
                for (int sx = -1; sx <= 1; sx++) {
                    for (int sz = -1; sz <= 1; sz++) {
                        if (okNode(ix + sx, iy + dy, iz + sz)) {
                            return idx(ix + sx, iy + dy, iz + sz);
                        }
                        if (okNode(ix + sx, iy - dy, iz + sz)) {
                            return idx(ix + sx, iy - dy, iz + sz);
                        }
                    }
                }
            }
            return -1;
        }

        private boolean okNode(int ix, int iy, int iz) {
            if (ix < 0 || ix >= nx || iy < 0 || iy >= ny || iz < 0 || iz >= nz) {
                return false;
            }
            return passable(level, ox + ix * step, oy + iy * step, oz + iz * step, body, cache);
        }

        private int idx(int ix, int iy, int iz) {
            return (iz * ny + iy) * nx + ix;
        }

        private Vec3 posOf(int i) {
            int iz = i / (nx * ny);
            int rem = i - iz * nx * ny;
            int iy = rem / nx;
            int ix = rem - iy * nx;
            return new Vec3(ox + ix * step, oy + iy * step, oz + iz * step);
        }

        private double h(int i) {
            return posOf(i).m_82554_(goalPos) * HEURISTIC_WEIGHT;
        }
    }

    /**
     * 爬升—平飞—下降：在两地较高者之上逐层试高度，三段都通就返回 4 个点。
     * 便宜（每条候选只做三次直线扫描），山脊、城墙、树冠这类"直线被挡但天空是开的"最常见。
     */
    private static List<Vec3> ladder(Level level, Vec3 from, Vec3 to, Body body) {
        Map<Long, Boolean> cache = new HashMap<>();
        double base = Math.max(from.f_82480_, to.f_82480_);
        double[] offsets = {6, 12, 18, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128};
        for (double off : offsets) {
            double y = base + off;
            if (y > 318.0) {
                break;
            }
            Vec3 up = new Vec3(from.f_82479_, y, from.f_82481_);
            if (!clearPath(level, from, up, body, cache)) {
                continue;
            }
            Vec3 over = new Vec3(to.f_82479_, y, to.f_82481_);
            if (!clearPath(level, up, over, body, cache)) {
                continue;
            }
            if (!clearPath(level, over, to, body, cache)) {
                continue;
            }
            List<Vec3> pts = new ArrayList<>(4);
            pts.add(from);
            pts.add(up);
            pts.add(over);
            pts.add(to);
            return pts;
        }
        return null;
    }

    private static int clamp(int v, int lo, int hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }
}
