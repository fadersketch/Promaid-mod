package com.maidsmart.flight;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 每只女仆的「临时单向轨道」：接了「飞过去」之后先算一条绕得开障碍的折线，再逐拍把下一个拐点
 * 当作驾驶目标喂给扫帚 / 直升机。轨道只活在这一趟里（换目标就重算、到点/取消就清掉）。
 *
 * <p>轨道是<b>纯运行时</b>的：不写存档、不碰 NBT，也不改飞行驱动本身——驱动照旧只认"这一拍
 * 往哪儿飞"，我们只是把那个点从终点换成沿折线前移的胡萝卜。所以扫帚的卡墙脱困、危险绕行、
 * 到点收干都不受影响；走完折线就自然回落到终点，由 {@code MaidTravelTarget} 原来的到点判据收尾。
 *
 * <p>鞘翅（飞行跟随）也接这条轨道，并且与扫帚同款：沿曲线纯追踪，
 * 不再"节点→节点"停顿（R1172）；曲线复核不过时才退回节点胡萝卜。
 */
public final class FlightTrack {

    /** 目标挪动超过这个距离 = 换了目的地，重算 */
    private static final double GOAL_EPS = 3.0;
    private static final double CAPTURE_BROOM = 2.2;
    private static final double CAPTURE_VEHICLE = 4.0;
    private static final double CAPTURE_ELYTRA = 6.0;
    /** 规划失败后的冷却（tick）：10 秒内不再重复搜，避免每拍都卡一次主线程 */
    private static final long FAIL_TICKS = 200L;
    private static final int MAX_TRACKS = 256;

    private static final Map<UUID, State> MAP = new HashMap<>();

    private static final class State {
        Vec3 goal;
        List<Vec3> pts;
        int idx = 1;
        long failUntil;
        boolean told;
        double capture = CAPTURE_BROOM;
        /** 扫帚/直升机沿曲线连续前移用的运行态（见 {@link #pursuit}） */
        com.maidsmart.patrol.PatrolCurve.Path curve;
        int hint = -1;
    }

    private FlightTrack() {
    }

    /** 取这一拍该飞的拐点（没有轨道/不需要绕行时原样返回 {@code goal}） */
    public static Vec3 steer(EntityMaid maid, Vec3 goal) {
        return steer(maid, goal, null);
    }

    /**
     * @param from 真正在移动的那个实体（扫帚 / 载具）的位置；null = 自己取（有载具取载具）
     */
    public static Vec3 steer(EntityMaid maid, Vec3 goal, Vec3 from) {
        try {
            if (maid == null || goal == null) {
                return goal;
            }
            Level level = maid.level();
            if (level == null || level.isClientSide()) {
                return goal;
            }
            if (!enabled()) {
                MAP.remove(maid.getUUID());
                return goal;
            }
            Entity mount = maid.getVehicle();
            if (mount != null
                    && com.maidsmart.combat.MaidMountCompat.isFlyingVehicle(mount)
                    && com.maidsmart.combat.MaidMountCompat.isAircraft(mount)) {
                return goal; // 固定翼是速度/俯仰积分，拐点对它没有意义：整条不改
            }
            Vec3 p = from != null ? from : posOf(maid);
            if (p == null) {
                return goal;
            }
            UUID id = maid.getUUID();
            long now = level.getGameTime();
            State st = MAP.get(id);
            if (st == null || st.goal == null || st.goal.distanceTo(goal) > GOAL_EPS) {
                st = new State();
                st.goal = goal;
                MAP.put(id, st);
                if (MAP.size() > MAX_TRACKS) {
                    MAP.clear();
                    MAP.put(id, st);
                }
            }
            if (st.pts == null) {
                if (now < st.failUntil) {
                    return goal;
                }
                plan(maid, st, level, p, now);
                if (st.pts == null) {
                    return goal;
                }
            }
            // R1172：鞘翅「飞过去」改成与扫帚同一套——沿曲线纯追踪（不再是节点→节点）。
            // 曲线复核不过（蹭方块）时退回节点胡萝卜，这是唯一的兜底。
            // R1165：鞘翅不追求贴着折线（它有速度/俯仰物理），只按"节点→节点"飞：
            // 直线被挡时改瞄下一个拐点，到点（捕获半径按鞘翅放宽）再前进。
            if (elytra(maid)) {
                return carrot(maid, st, p);
            }
            return st.curve != null ? pursuit(maid, st, p) : carrot(maid, st, p);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("FlightTrack", ignored);
            return goal;
        }
    }

    /** 取消 / 到点 / 下扫帚 / 换任务：清掉这只女仆的轨道（并通知客户端擦掉那几条线） */
    public static void forget(EntityMaid maid) {
        try {
            if (maid != null) {
                MAP.remove(maid.getUUID());
                com.maidsmart.patrol.PatrolNetworking.sendFlightTrack(maid, List.of(), 0, true);
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("FlightTrack", ignored);
        }
    }

    /* ==================== 规划 ==================== */

    private static void plan(EntityMaid maid, State st, Level level, Vec3 from, long now) {
        Vec3 target = st.goal;
        if (!flyingVehicle(maid) && homeClamped(maid)) {
            // 扫帚链路会把每个目标点夹进工作圈：那就按**夹取后**的点规划，
            // 免得折线被 steerTo 逐点夹回来、越绕越乱。
            Vec3 clamped = com.maidsmart.combat.MaidBroomKit.clampToHome(maid, st.goal);
            if (clamped != null) {
                target = clamped;
            }
        }
        st.capture = captureFor(maid);
        boolean elytra = elytra(maid);
        FlightPathfinder.Body body = bodyFor(maid);
        FlightPathfinder.Result res = elytra
                ? FlightPathfinder.planElytra(level, from, target, body)
                : FlightPathfinder.plan(level, from, target, body);
        if (!res.ok()) {
            st.pts = null;
            st.idx = 1;
            st.failUntil = now + FAIL_TICKS;
            if (!st.told) {
                st.told = true;
                report(maid, res.reason());
            }
            return;
        }
        st.pts = res.points();
        st.idx = 1;
        st.told = false;
        // 扫帚/直升机的"临时单向轨道"：与巡逻航迹同一条 样条工具-Rom 曲线，沿弧长连续推进
        st.curve = curveFor(level, st.pts, body);
        st.hint = -1;
        // R1166：把这趟轨道发给主人客户端，方便肉眼比对（曲线 + 菱形节点）
        com.maidsmart.patrol.PatrolNetworking.sendFlightTrack(maid, st.pts,
                st.curve != null ? -1 : st.idx, false);
        if (st.pts.size() > 2) {
            announce(maid, res.reason());
        }
    }

    /** 绕行成功的一句回执（只在下单那一次发，免得刷屏） */
    private static void announce(EntityMaid maid, String why) {
        String name = com.maidsmart.tool.PromaidLog.nameOf(maid);
        com.maidsmart.tool.PromaidLog.log("飞行绕路", name + " " + why);
        try {
            if (maid.getOwner() instanceof Player player) {
                player.sendSystemMessage(Component.literal("§a✦ " + name + " 已规划绕行路线（" + why
                        + "），按 F3 可查看轨道"));
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("FlightTrack", ignored);
        }
    }

    private static void report(EntityMaid maid, String why) {
        String name = com.maidsmart.tool.PromaidLog.nameOf(maid);
        com.maidsmart.tool.PromaidLog.log("飞行绕路", name + " 找不到可飞的路线：" + why + "（仍按直线尝试）");
        try {
            if (maid.getOwner() instanceof Player player) {
                player.sendSystemMessage(Component.literal("§c⚠ " + name
                        + " 找不到绕得过去的路：" + why + "，仍按直线飞"));
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("FlightTrack", ignored);
        }
    }

    /* ==================== 沿轨道取胡萝卜 ==================== */

    /** 把拐点插成巡逻同款曲线；曲线任何一小段蹭到方块就放弃（退回逐节点，宁可碎也不穿墙） */
    private static com.maidsmart.patrol.PatrolCurve.Path curveFor(
            Level level, List<Vec3> pts, FlightPathfinder.Body body) {
        try {
            com.maidsmart.patrol.PatrolCurve.Path path =
                    new com.maidsmart.patrol.PatrolCurve.Path(pts, false);
            List<Vec3> poly = path.polyline();
            for (int i = 1; i < poly.size(); i++) {
                if (!FlightPathfinder.freeSegment(level, poly.get(i - 1), poly.get(i), body)) {
                    return null;
                }
            }
            return path;
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("FlightTrack", ignored);
            return null;
        }
    }

    /** 扫帚 / 直升机：与巡逻航迹同一套纯追踪，沿曲线连续前移（不在拐点处停顿） */
    private static Vec3 pursuit(EntityMaid maid, State st, Vec3 p) {
        com.maidsmart.patrol.PatrolCurve.Path curve = st.curve;
        if (curve == null || curve.size() < 2) {
            return st.pts.get(Math.min(Math.max(0, st.idx), st.pts.size() - 1));
        }
        int[] hint = {st.hint};
        Vec3 aim = com.maidsmart.patrol.PatrolFlight.trackAim(maid, curve, p, hint);
        st.hint = hint[0];
        if (aim != null) {
            return aim;
        }
        return curve.pointAt(curve.size() - 1);
    }

    private static Vec3 carrot(EntityMaid maid, State st, Vec3 p) {
        List<Vec3> pts = st.pts;
        int last = pts.size() - 1;
        int i = Math.max(1, st.idx);
        int before = i;
        double capture = st.capture;
        while (i < last && reached(p, pts.get(i), pts.get(i + 1), capture)) {
            i++;
        }
        st.idx = i;
        if (i != before) {
            // 换节点了：把"当前节点"同步给客户端（只在这时发，一程最多十几次）
            com.maidsmart.patrol.PatrolNetworking.sendFlightTrack(maid, pts, i, false);
        }
        return pts.get(i);
    }

    /** 进到拐点 capture 格内，或已经越过"过拐点的那张平面"——两种都算过点 */
    private static boolean reached(Vec3 p, Vec3 a, Vec3 b, double capture) {
        if (p.distanceTo(a) <= capture) {
            return true;
        }
        Vec3 ab = b.subtract(a);
        double len2 = ab.dot(ab);
        if (len2 <= 1.0E-6) {
            return false;
        }
        return p.subtract(a).dot(ab) / len2 >= 1.0;
    }

    /* ==================== 小工具 ==================== */

    private static boolean enabled() {
        try {
            return com.maidsmart.config.MaidSmartConfig.COMBAT_FLIGHT_PATH.get();
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("FlightTrack", ignored);
            return false;
        }
    }

    /** 她是不是在驾驶飞行载具（直升机；固定翼已在入口排除） */
    private static boolean flyingVehicle(EntityMaid maid) {
        try {
            Entity mount = maid.getVehicle();
            return mount != null && com.maidsmart.combat.MaidMountCompat.isFlyingVehicle(mount);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("FlightTrack", ignored);
            return false;
        }
    }

    /** 扫帚链路里「工作圈夹取」会不会生效（生效时绕行折线会被逐点夹回圈内，没有意义） */
    private static boolean homeClamped(EntityMaid maid) {
        try {
            if (com.maidsmart.patrol.PatrolFlight.effective(maid) != null) {
                return false; // 巡逻生效时 clampToHome 明确放行
            }
            return com.maidsmart.combat.MaidBroomKit.homeRestricted(maid);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("FlightTrack", ignored);
            return false;
        }
    }

    /** 她是"背着鞘翅自己飞"（没有载具 + 有鞘翅）：鞘翅走斜升式的节点路线 */
    private static boolean elytra(EntityMaid maid) {
        try {
            return maid.getVehicle() == null && com.maidsmart.combat.MaidFlightKit.hasElytra(maid);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("FlightTrack", ignored);
            return false;
        }
    }

    /** 身位：载具最宽；玩家同乘再加宽；鞘翅用她本人；其余按扫帚 */
    private static FlightPathfinder.Body bodyFor(EntityMaid maid) {
        try {
            Entity mount = maid.getVehicle();
            if (mount != null) {
                if (com.maidsmart.combat.MaidMountCompat.isFlyingVehicle(mount)) {
                    return FlightPathfinder.VEHICLE;
                }
                if (hasPlayerPassenger(mount)) {
                    return FlightPathfinder.BROOM_TANDEM;
                }
                return FlightPathfinder.BROOM;
            }
            if (com.maidsmart.combat.MaidFlightKit.hasElytra(maid)) {
                // 武装拴绳下面吊着玩家：玩家也有体积，绕行净空要把玩家一起算进去
                if (com.maidsmart.combat.GunnerTetherManager.hangingPlayer(maid) != null) {
                    return hangingElytra();
                }
                return FlightPathfinder.ELYTRA;
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("FlightTrack", ignored);
        }
        return FlightPathfinder.BROOM;
    }

    /** 武装拴绳下面吊着玩家：玩家也有体积，整条身位要向下延到"玩家脚底再减身高" */
    private static FlightPathfinder.Body hangingElytra() {
        double hang = 2.6;
        try {
            hang = Math.max(0.5, Math.min(6.0,
                    com.maidsmart.config.MaidSmartConfig.COMBAT_TETHER_HANG.get()));
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("FlightTrack", ignored);
        }
        return new FlightPathfinder.Body(1.00, -(hang + 1.8), 1.70, 1.25);
    }

    /** 到点判据（格）：鞘翅转不了急弯，给得最宽 */
    private static double captureFor(EntityMaid maid) {
        try {
            Entity mount = maid.getVehicle();
            if (mount != null && com.maidsmart.combat.MaidMountCompat.isFlyingVehicle(mount)) {
                return CAPTURE_VEHICLE;
            }
            if (mount == null && com.maidsmart.combat.MaidFlightKit.hasElytra(maid)) {
                return CAPTURE_ELYTRA;
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("FlightTrack", ignored);
        }
        return CAPTURE_BROOM;
    }

    /** 扫帚上有没有玩家（同乘时两个乘客并排，整体更宽） */
    private static boolean hasPlayerPassenger(Entity mount) {
        try {
            for (Entity p : mount.getPassengers()) {
                if (p instanceof Player) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("FlightTrack", ignored);
        }
        return false;
    }

    private static Vec3 posOf(EntityMaid maid) {
        Entity mount = maid.getVehicle();
        if (mount != null) {
            return new Vec3(mount.getX(), mount.getY(), mount.getZ());
        }
        return new Vec3(maid.getX(), maid.getY(), maid.getZ());
    }
}
