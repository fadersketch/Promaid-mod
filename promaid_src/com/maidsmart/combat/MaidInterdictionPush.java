package com.maidsmart.combat;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

/**
 * 远程「禁止火把式」自弹：敌人进圈就把女仆自己朝背离方向弹开，每 N tick 最多一次。
 *
 * 只弹自己、不弹敌人；落点先做已加载 / 世界底 / 岩浆 / 无地面检查，不合格就不弹——
 * 「不会弹到虚空」由这道闸兜住，宁可这一轮不弹也不要把她送进虚空。
 */
public final class MaidInterdictionPush {
    private static final java.util.Map<java.util.UUID, Long> NEXT =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    /** 【R1275】一次给速度只够挪一格多：她的移动控制下一拍就把水平速度拉回走路速度，
     *  所以连推几拍，实际退开才够三格左右。 */
    private static final int PUSH_TICKS = 6;
    /** 弹开落点探测距离（格）——与"约三格"的观感一致。 */
    private static final double PUSH_DIST = 3.0;
    private record Push(long until, double dx, double dz) {
    }
    private static final java.util.Map<java.util.UUID, Push> WINDOW =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    private MaidInterdictionPush() {
    }

    /** 敌人是否在圈内且冷却已好；是则施加一次背离速度并记冷却，返回 true。 */
    /** 远程战术的自弹（带开关、触发半径与冷却闸）。 */
    public static boolean tryPush(EntityMaid maid, LivingEntity threat, ServerLevel level, boolean flying) {
        return push(maid, threat, level, flying, true, false);
    }

    /**
     * 【R1276】长矛后撤专用的"弹开"：推力与衰减窗口和远程战术是同一份实现，
     * 但**不看**开关 / 触发半径 / 冷却——后撤本身就是"要拉开距离"，由调用方决定何时推；
     * 同时**不抬升**（起跳会把人弹上天，后撤只要贴地退）。
     * 落点安全闸照旧（不把她推进岩浆或虚空）。
     */
    /** 撤掉正在生效的弹开窗口（后撤到位、要站着举盾时用）。 */
    public static void dropWindow(EntityMaid maid) {
        if (maid != null) {
            WINDOW.remove(maid.m_20148_());
        }
    }

    public static boolean burstAway(EntityMaid maid, LivingEntity threat, ServerLevel level) {
        return push(maid, threat, level, false, false, true);
    }

    private static boolean push(EntityMaid maid, LivingEntity threat, ServerLevel level,
                                boolean flying, boolean gated, boolean noLift) {
        try {
            if (maid == null || threat == null || !threat.m_6084_() || level == null) {
                return false;
            }
            if (gated && !com.maidsmart.config.MaidSmartConfig.COMBAT_PUSH_AWAY_ENABLE.get()) {
                return false;
            }
            // 【R1275】弹开窗口优先：窗口里每拍都按背离方向给水平速度（竖直速度不动），
            // 连推 PUSH_TICKS 拍才够三格——单拍那一下会被她自己的移动控制当场抹掉。
            long now = level.m_46467_();
            java.util.UUID selfId = maid.m_20148_();
            Push win = WINDOW.get(selfId);
            if (win != null) {
                if (now < win.until()) {
                    double sp = com.maidsmart.config.MaidSmartConfig.COMBAT_PUSH_AWAY_STRENGTH.get();
                    maid.m_20256_(new Vec3(win.dx() * sp,
                            maid.m_20184_().f_82480_, win.dz() * sp));
                    return true;
                }
                WINDOW.remove(selfId);
            }
            if (gated) {
                double r = com.maidsmart.config.MaidSmartConfig.COMBAT_PUSH_AWAY_RADIUS.get();
                if (maid.m_20280_(threat) > r * r) {
                    return false;
                }
                Long next = NEXT.get(maid.m_20148_());
                if (next != null && now < next) {
                    return false;
                }
            }
            double dx = maid.m_20185_() - threat.m_20185_();
            double dz = maid.m_20189_() - threat.m_20189_();
            double len = Math.sqrt(dx * dx + dz * dz);
            if (len < 1.0E-4) {
                Vec3 look = maid.m_20154_();
                dx = -look.f_82479_;
                dz = -look.f_82481_;
                len = Math.sqrt(dx * dx + dz * dz);
                if (len < 1.0E-4) {
                    return false;
                }
            }
            dx /= len;
            dz /= len;
            double tx = maid.m_20185_() + dx * PUSH_DIST;
            double tz = maid.m_20189_() + dz * PUSH_DIST;
            if (!safe(level, maid, tx, tz, flying)) {
                return false;
            }
            double strength = com.maidsmart.config.MaidSmartConfig.COMBAT_PUSH_AWAY_STRENGTH.get();
            // 【R1277】后撤用的自弹不起跳：贴地滑出去，不要"飞起来"
            double up = noLift ? 0.0D
                    : com.maidsmart.config.MaidSmartConfig.COMBAT_PUSH_AWAY_UP.get();
            maid.m_20256_(new Vec3(dx * strength, up, dz * strength));
            WINDOW.put(selfId, new Push(now + PUSH_TICKS, dx, dz));
            if (gated) {
                NEXT.put(selfId, now
                        + com.maidsmart.config.MaidSmartConfig.COMBAT_PUSH_AWAY_COOLDOWN.get());
            }
            return true;
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("MaidInterdictionPush", t);
            return false;
        }
    }

    /** 落点安全：已加载、不贴世界底、不是岩浆；地面模式还要求脚下 12 格内有可站立方块。 */
    private static boolean safe(ServerLevel level, EntityMaid maid, double x, double z, boolean flying) {
        BlockPos pos = new BlockPos((int) Math.floor(x),
                (int) Math.floor(maid.m_20186_() + 0.5), (int) Math.floor(z));
        if (!level.m_46805_(pos)) {
            return false;
        }
        if (pos.m_123342_() <= level.m_141937_() + 2) {
            return false;
        }
        if (level.m_6425_(pos).m_205070_(net.minecraft.tags.FluidTags.f_13132_)) {
            return false;
        }
        if (flying) {
            return true;
        }
        BlockPos p = pos;
        for (int dy = 0; dy <= 12; dy++) {
            if (!level.m_8055_(p).m_60812_(level, p).m_83281_()) {
                return true;
            }
            p = p.m_7494_();
        }
        return false;
    }
}
