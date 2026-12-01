package com.maidsmart.combat;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.maidsmart.config.MaidSmartConfig;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.behavior.Behavior;
import net.minecraft.world.entity.ai.util.LandRandomPos;
import net.minecraft.world.phys.Vec3;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 【R1219】攻击模式下的长矛冲锋（1.20.1 镜像）。
 *
 * <p>把 女仆框架 每 20 tick 的那一记平A换成持续蓄力；伤害/疲劳由 长矛外模 的
 * {@code onUseTick} 自己结算，本行为只管举矛、走向与拉开。
 *
 * <p>【先打后撤】发现目标 → 举矛冲锋 → **造成伤害后**按原方向再冲 4 tick →
 * 套用既有"边打边退"后撤段跑出范围 → 再压回去冲锋。全程保持
 * {@code startUsingItem}（长矛自己到时限收手也立刻续上，含后撤段）；仅目标
 * 丢失/死亡、离开 24 格脱战半径、切任务或关开关时才在 {@link #m_6732_} 里收矛。
 *
 * <p>【为什么 1.20.1 还要一条单独的链路】空袭那条只在"已点火起飞"后接管；
 * 地面接战原本走 女仆框架 的普通挥砍——长矛因此被当成剑一下一下戳（玩家口径
 * "拿着长矛跳劈"）。本行为补的正是地面这一档。
 */
public final class SpearAttackBehavior extends Behavior<EntityMaid> {

    /** 接敌/起蓄距离（格）——高版本持矛僵尸的同一口径 */
    private static final double ENGAGE_RANGE = 10.0;
    private static final double ENGAGE_SQR = ENGAGE_RANGE * ENGAGE_RANGE;
    /** 追击/后撤的脱战半径（格）——所有相位统一用它，避免 12 格边界把链路反复 stop/start */
    private static final double REENGAGE_RANGE = 24.0;
    private static final double REENGAGE_SQR = REENGAGE_RANGE * REENGAGE_RANGE;
    /** 追击基础速度（乘在导航速度上） */
    private static final double CHASE_SPEED = 1.0;
    /** 骑乘时的速度倍数 */
    private static final double MOUNTED_SPEED = 2.0;
    /** 命中后按原方向继续冲锋的时长（3 tick = 0.15 秒）：只让这一枪的矢量走完，随即后撤 */
    private static final int HIT_HOLD_TICKS = 3;
    /** 后撤至少走这么久，避免起步就被判"已经跑够" */
    private static final int RETREAT_MIN_TICKS = 10;
    /**
     * 后撤硬上限（tick）。【R1230】18 → 60：长矛的伤害吃的是撞上去那一下的**相对速度**，
     * 退半步就回头只能撞出个零头；3 秒是跑出助跑跑道的窗口。
     */
    private static final int RETREAT_MAX_TICKS = 60;
    /** 后撤水平距离（格）：【R1230】4 → 14——这就是助跑跑道的长度 */
    private static final double RETREAT_DISTANCE = 14.0;
    /**
     * 后撤"跑够了"的判定距离（格）。【R1230】3 → 10：退到接敌距离之外才有加速空间，
     * 从更近的地方回头等于"贴脸顶一下"，那一下没有相对速度。
     */
    private static final double RETREAT_DONE_RANGE = 10.0;
    private static final double RETREAT_DONE_SQR = RETREAT_DONE_RANGE * RETREAT_DONE_RANGE;
    /** 【R1230】挑后撤落点时按这个角度步长左右各扫 4 档，取净空最长的那条 */
    private static final double RETREAT_SCAN_STEP = Math.toRadians(20.0);
    /** 【R1230】前路探针长度（格）：跑远途中前方这么远有方块就立即折返 */
    private static final double RETREAT_PROBE = 1.6;
    /** 【R1230】连续这么多拍几乎没挪窝 = 被挡住，立即折返 */
    private static final int RETREAT_STUCK_TICKS = 6;
    /**
     * 后撤期间的移速加成（+45% 基数）。步行后撤走 {@code MoveControl.strafe}，
     * 它的速度倍数固定 1.0（字节码实证），所以"退得更快"只能靠属性修饰符。
     */
    /** 【R1231】0.45 → 1.10：长矛要靠跑道撞出伤害，同速追兵下 +45% 常常退不出去。 */
    private static final double RETREAT_SPEED_BOOST = 1.10;
    private static final UUID RETREAT_BOOST_ID = UUID.nameUUIDFromBytes(
            "maid_smart:spear_retreat_boost".getBytes(java.nio.charset.StandardCharsets.UTF_8));

    private enum Phase { OPENING, APPROACH, CHARGING, AFTER_HIT, RETREAT }

    private static final class State {
        Phase phase = Phase.APPROACH;
        int holdTicks;
        int retreatTicks;
        Vec3 chargeDir;
        Vec3 awayPos;
        int lastHurtStamp;
        /** 【R1185】后撤段用的"最近一次被谁打中"时间戳——只在后撤段比对，挨打不打断后撤 */
        int lastRetreatHurt;
        boolean reengaging;
        /** 【R1230】后撤段的位置快照与停滞计数：连续几拍没挪窝 = 被方块挡住 */
        double lastRetreatX;
        double lastRetreatZ;
        int stuckTicks;
        /** 【R1237】本轮冲锋的接触伤害是否已经结算过（每轮冲锋只结算一次） */
        boolean contactHit;
    }

    /** 行为实例由 女仆框架 的 core 行为表共享，每个女仆的状态按 UUID 分表 */
    private static final Map<UUID, State> STATES = new HashMap<>();

    /** 【R1236】探针限频表：每只每 20 拍最多一行 */
    private static final Map<UUID, Long> PROBE_LAST = new HashMap<>();

    public SpearAttackBehavior() {
        // 与其它常驻 core 行为同款：min/max 都取 MAX_VALUE，避免 tryStart 里
        // max-min+1 溢出成负数（0/MAX_VALUE 会抛 Bound must be positive）。
        super(Collections.emptyMap(), Integer.MAX_VALUE, Integer.MAX_VALUE);
    }

    @Override
    protected boolean m_6114_(ServerLevel level, EntityMaid maid) {
        if (!com.maidsmart.ProMaidExtension.combatTacticsAllowed(maid)) {
            return false;
        }
        // 【R1244】地面长矛的攻击逻辑回退到 1.3.3：那一版的 jar 里根本没有 SpearAttackBehavior，
        // 近战交回 女仆框架 自己 + 长矛外模 的蓄力结算；本链路整条关掉。
        // 动画（chongci 举矛姿态）与空袭长矛链路（SpearAirRaidBehavior）都不受影响。
        return false;
    }

    @Override
    protected boolean m_6737_(ServerLevel level, EntityMaid maid, long gameTime) {
        if (!com.maidsmart.ProMaidExtension.combatTacticsAllowed(maid)) {
            return false;
        }
        if (!isEnabled(maid)) {
            return false;
        }
        LivingEntity target = currentTarget(maid);
        if (target == null || !target.m_6084_() || target.m_9236_() != level) {
            return false;
        }
        if (FriendlyFireGuard.isFriendly(maid, target)) {
            return false;
        }
        // 所有相位统一 24 格脱战：旧版 CHARGING 只给 12 格，后撤/目标被击退到 12 格
        // 外就 stop，下一 tick 又重新 start 进 OPENING，实机就是"冲锋—自己解除—再拉开"。
        return maid.m_20280_(target) <= REENGAGE_SQR;
    }

    @Override
    protected void m_6735_(ServerLevel level, EntityMaid maid, long gameTime) {
        MaidFlightCombatBehavior.suppressVanillaMelee(maid);
        State state = STATES.computeIfAbsent(maid.m_20148_(), k -> new State());
        state.phase = Phase.APPROACH;
        state.holdTicks = 0;
        state.retreatTicks = 0;
        state.chargeDir = null;
        state.awayPos = null;
        state.lastRetreatHurt = 0;
        state.reengaging = false;
        LivingEntity target = currentTarget(maid);
        if (target != null) {
            state.lastHurtStamp = target.m_21213_();
            // 开局就贴脸（<10 格）：先举矛拉开，给长矛冲锋留出加速距离
            if (maid.m_20280_(target) < ENGAGE_SQR) {
                state.phase = Phase.OPENING;
                state.awayPos = retreatPos(maid, target);
                log(maid, "贴脸先拉开（距敌 " + fmt(Math.sqrt(maid.m_20280_(target))) + " 格）");
            } else {
                log(maid, "举矛起手（距敌 " + fmt(Math.sqrt(maid.m_20280_(target))) + " 格）");
            }
            SpearCoreCompat.claimCharge(maid);
            SpearCoreCompat.holdMaxCharge(maid);
        }
    }

    @Override
    protected void m_6725_(ServerLevel level, EntityMaid maid, long gameTime) {
        // 冲锋期间长矛是唯一攻击：女仆框架 的近战行为整条按住（否则它会 swing + doHurtTarget，
        // 既有挥臂动画又会把 长矛外模 的冲锋伤害顶成普通平A）。
        MaidFlightCombatBehavior.suppressVanillaMelee(maid);
        // 玩家把手槽里的矛拿走 / 换成另一把：先让原版 useItem 与主手对齐
        SpearCoreCompat.guardStaleUse(maid);
        LivingEntity target = currentTarget(maid);
        State state = STATES.computeIfAbsent(maid.m_20148_(), k -> new State());
        if (target == null || !target.m_6084_()) {
            SpearCoreCompat.stopCharge(maid);
            return;
        }
        // 吃喝优先：她正在用食物/药水时，本行为这一拍连朝向和寻路都不抢，让原版使用
        // 动作完整走完；结束后的下一 tick 再续矛。冲锋是并行链路，不是抢占。
        if (maid.m_6117_() && !SpearCoreCompat.isCharging(maid)) {
            return;
        }
        // 【R1233】跑开段（开局拉开 / 命中后撤）与"举矛冲锋"两套姿态互斥：
        // 这一段要的是**跑道**，矛先收起来、身体朝落点跑。以前这里每 tick 都 holdMaxCharge
        // 并且让后撤段 faceTarget——相位里那句"收矛转身"下一行就被掰回来了，
        // 于是玩家看到的永远是"举着矛倒着走"，跑不开也冲不起来。
        boolean runway = state.phase == Phase.OPENING || state.phase == Phase.RETREAT;
        if (runway) {
            SpearCoreCompat.stopCharge(maid);
        } else {
            // 满冲锋：长矛外模 到 damageEndTick 会自己收手；每 tick 把使用进度钉在伤害窗口末尾
            SpearCoreCompat.holdMaxCharge(maid);
        }
        // 与长矛自己的结算同向：它只看视线与当前速度。
        // 开局拉开 / 后撤 **不能**看目标：一边朝目标看、一边往背离目标的方向寻路，
        // 移动控制每 tick 按身体朝向算速度 → 原地打转好几圈才冲。
        if (runway) {
            if (state.awayPos == null) {
                state.awayPos = retreatPos(maid, target);
            }
            faceToward(maid, state.awayPos);
        } else if (state.phase == Phase.AFTER_HIT && state.chargeDir != null) {
            // 【R1238】命中后那 3 拍是"沿命中方向继续冲出"：身体也要朝那个方向。
            // 只看目标的话，头盯着敌人、人却沿冲量滑开——玩家看到的就是"倒着走"。
            faceToward(maid, maid.m_20182_().m_82549_(state.chargeDir.m_82490_(5.0)));
        } else {
            maid.m_21563_().m_24960_(target, 30.0f, 30.0f);
        }
        double speed = CHASE_SPEED * (maid.m_20159_() ? MOUNTED_SPEED : 1.0);
        probe(maid, target, state, gameTime);

        // 只在"已经举矛冲锋"的段吃伤害事件：APPROACH 还没起手，别人打掉的血不算她命中；
        // 后撤/保持段里再被蹭到也不延长，否则会在原地反复折返
        if (state.phase == Phase.CHARGING) {
            // 【R1237】命中结算改成"我们自己的接触判定"为主：长矛外模 的蓄力伤害要求进度**跨过**
            // 伤害窗口那一 tick，而 holdMaxCharge 把进度钉在窗口末尾，于是它永远不会再触发——
            // 探针实证：贴脸 17 秒、蓄力满、目标 `目标戳=0 / 归因=无`，一次伤害都没有。
            // 这里按空袭链路同一口径补判（spearPathHit，含速度增伤），命中就进 AFTER_HIT。
            boolean touched = false;
            if (!state.contactHit && maid.m_20280_(target) <= 4.0) {
                touched = MaidFlightCombatBehavior.spearPathHit(level, maid, target);
                state.contactHit = touched;
                if (touched) {
                    state.lastHurtStamp = target.m_21213_();
                }
            }
            if (touched || tookDamage(maid, target, state)) {
                state.phase = Phase.AFTER_HIT;
                state.holdTicks = HIT_HOLD_TICKS;
                state.chargeDir = chargeDirection(maid, target);
                state.reengaging = false;
                log(maid, "长矛命中（距敌 " + fmt(Math.sqrt(maid.m_20280_(target)))
                        + " 格" + (touched ? "，接触结算" : "") + "）→ 同向保持后撤");
            }
        }

        // 后撤/开局拉开这两段临时加速（离开即摘，见 setRetreatBoost）
        setRetreatBoost(maid, state.phase == Phase.RETREAT || state.phase == Phase.OPENING);

        switch (state.phase) {
            case OPENING:
                // 开局贴脸：转身跑到接敌距离外，再回头架矛进入正常冲锋
                // 【R1232】这一段的目的是跑道，矛先收起来（跑起来才快）
                SpearCoreCompat.stopCharge(maid);
                state.retreatTicks++;
                if (state.retreatTicks > RETREAT_MAX_TICKS) {
                    state.phase = Phase.APPROACH;
                    state.awayPos = null;
                    state.retreatTicks = 0;
                    state.reengaging = true;
                    return;
                }
                // 后撤落点不可达（墙角 / 背后是墙）时寻路会立刻 isDone，旧版要空转到
                // RETREAT_MAX_TICKS（3 秒）——玩家看到的就是"原地转好几圈"。
                if (state.retreatTicks >= 20 && maid.m_21573_().m_26571_()
                        && maid.m_20280_(target) < RETREAT_DONE_SQR) {
                    state.phase = Phase.APPROACH;
                    state.awayPos = null;
                    state.retreatTicks = 0;
                    state.reengaging = true;
                    return;
                }
                if (state.retreatTicks >= RETREAT_MIN_TICKS
                        && maid.m_20280_(target) >= RETREAT_DONE_SQR) {
                    state.phase = Phase.APPROACH;
                    state.awayPos = null;
                    state.retreatTicks = 0;
                    state.reengaging = true;
                    return;
                }
                if (state.awayPos == null) {
                    state.awayPos = retreatPos(maid, target);
                }
                faceToward(maid, state.awayPos); // 【R1232】转身跑，别倒着走
                driveAway(maid, state.awayPos, speed);
                break;
            case APPROACH:
                // 后撤段刻意没收矛：回到 APPROACH 时她可能还在蓄力，此时直接算进入冲锋
                if (SpearCoreCompat.isCharging(maid) || SpearCoreCompat.claimCharge(maid)) {
                    state.phase = Phase.CHARGING;
                    state.reengaging = false;
                    state.contactHit = false; // 【R1237】新一轮冲锋，接触结算重新计
                    // 【R1232】架矛转身：冲之前先把身体转回目标——跑开那一段是背对着它的。
                    faceTarget(maid, target);
                    // 从这里开始才算"本轮冲锋"：重置伤害基线
                    state.lastHurtStamp = target.m_21213_();
                    SpearCoreCompat.holdMaxCharge(maid);
                    log(maid, "进入冲锋（距敌 " + fmt(Math.sqrt(maid.m_20280_(target))) + " 格）");
                }
                moveTo(maid, target.m_20182_(), speed);
                break;
            case CHARGING:
                // 断开了就续：长矛自己到时限收手也立刻再举，全程巅峰冲锋
                ensureCharging(maid);
                moveTo(maid, target.m_20182_(), speed);
                break;
            case AFTER_HIT:
                ensureCharging(maid);
                // 按命中那一刻的方向继续冲锋（不是继续追着目标转向）
                Vec3 dir = state.chargeDir;
                if (dir == null) {
                    dir = chargeDirection(maid, target);
                }
                Vec3 anchor = maid.m_20182_().m_82549_(dir.m_82490_(5.0));
                moveTo(maid, new Vec3(anchor.f_82479_, maid.m_20186_(), anchor.f_82481_), speed);
                if (--state.holdTicks <= 0) {
                    beginRetreat(maid, target, state);
                }
                break;
            case RETREAT:
                // 【R1232】收矛跑开：这一段的目的是**跑道**，不是边打边退。举着矛倒着走
                // （MoveControl.strafe 的速度倍数固定 1.0）既慢又难看，跑道也跑不出来；
                // 现在把矛收了、身体转向落点跑过去，跑够距离再回头架矛。
                SpearCoreCompat.stopCharge(maid);
                state.retreatTicks++;
                // 【R1230】跑远途中前路被方块挡住 / 连续几拍挪不动 → 立即折返：
                // 长矛的伤害靠撞上去那一下的相对速度，贴在墙上磨不如马上回头重新助跑。
                if (state.retreatTicks >= 4
                        && (retreatBlocked(maid, state.awayPos) || stalled(maid, state))) {
                    foldBack(maid, state, "后撤受阻（前方有方块 / 挪不动）→ 立即折返重新助跑");
                    return;
                }
                // 后撤段挨打不打断、不缩短：被追兵擦一下就浪费掉后撤窗口，等于永远拉不开。
                // 挨打 → 重算落点 + 把已用时长压回最低值（最多再走一个完整窗口）。
                int hurtStamp = maid.m_21213_();
                if (hurtStamp > state.lastRetreatHurt) {
                    state.lastRetreatHurt = hurtStamp;
                    state.awayPos = retreatPos(maid, target);
                    state.retreatTicks = Math.min(state.retreatTicks, RETREAT_MIN_TICKS);
                }
                boolean escaped = maid.m_20280_(target) >= RETREAT_DONE_SQR;
                // 步行用"离落点已很近"代替 isDone（后撤段改走 STRAFE）；骑乘保持原导航口径。
                boolean nearAway = state.awayPos != null
                        && maid.m_20182_().m_82546_(state.awayPos).m_82553_() < 4.0;
                if (!escaped && state.retreatTicks >= RETREAT_MIN_TICKS
                        && (maid.m_20159_() ? maid.m_21573_().m_26571_() : nearAway)
                        && state.retreatTicks <= RETREAT_MAX_TICKS - 10) {
                    state.awayPos = retreatPos(maid, target);
                }
                boolean arrival = maid.m_20159_() ? maid.m_21573_().m_26571_() : nearAway;
                if (state.awayPos == null
                        || (state.retreatTicks >= RETREAT_MIN_TICKS && escaped && arrival)
                        || state.retreatTicks > RETREAT_MAX_TICKS) {
                    state.phase = Phase.APPROACH;
                    state.awayPos = null;
                    state.retreatTicks = 0;
                    state.reengaging = true;
                    return;
                }
                // 【R1232】转身跑：身体朝落点，直接跑过去（骑乘同样交给导航——
                // 坐骑的位移本来就由 RideBindManager 读导航终点）。
                faceToward(maid, state.awayPos);
                driveAway(maid, state.awayPos, speed);
                break;
            default:
                break;
        }
    }

    @Override
    protected void m_6732_(ServerLevel level, EntityMaid maid, long gameTime) {
        // 目标丢失 / 切任务 / 开关关闭：这才收矛
        setRetreatBoost(maid, false);
        SpearCoreCompat.stopCharge(maid);
        STATES.remove(maid.m_20148_());
        maid.m_21573_().m_26573_();
        // 骑乘时位移由坐骑执行：她自己的导航停了，坐骑那边也要收油，
        // 否则会出现"她已脱战、马还在按上一拍的目标跑"。
        try {
            if (maid.m_20159_() && maid.m_20202_() != null) {
                MaidRideKit.stopNavigation(maid.m_20202_());
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("SpearAttackBehavior", ignored);
        }
    }

    /**
     * 走位：她自己走路；骑在坐骑上时把同一个点同时喂给坐骑的寻路。
     *
     * <p>只写她自己的导航不够：坐骑的位移依赖 RideBindManager 每拍读她导航的**终点**
     * 再转达。一旦她这一拍的路被判 done / 终点为空，坐骑就收油原地站着——实机表现
     * 就是"打一下之后坐在马上不动"。这里直接喂坐骑，绕开那次转达的空窗。
     */
    private static void moveTo(EntityMaid maid, Vec3 point, double speed) {
        try {
            maid.m_21573_().m_26519_(point.f_82479_, point.f_82480_, point.f_82481_, speed);
            if (maid.m_20159_() && maid.m_20202_() != null) {
                net.minecraft.world.entity.Entity mount = maid.m_20202_();
                MaidRideKit.feedNavigation(mount, point,
                        MaidRideKit.speedModifierFor(mount, maid), maid);
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("SpearAttackBehavior", ignored);
        }
    }

    /** 主手长矛 + 攻击模式 + 开关打开：任务/装备切换后本条链路立即让位。 */
    public static boolean isEnabled(EntityMaid maid) {
        try {
            if (maid == null || !MaidSmartConfig.COMBAT_SPEAR_CHARGE.get()) {
                return false;
            }
            if (!SpearCoreCompat.isSpear(maid.m_21205_())) {
                return false;
            }
            return maid.getTask() != null
                    && "touhou_little_maid:attack".equals(maid.getTask().getUid().toString());
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("SpearAttackBehavior", ignored);
            return false;
        }
    }

    private static boolean canStart(EntityMaid maid) {
        if (!isEnabled(maid)) {
            return false;
        }
        LivingEntity target = currentTarget(maid);
        return target != null && target.m_6084_()
                && !FriendlyFireGuard.isFriendly(maid, target)
                && maid.m_20280_(target) <= ENGAGE_SQR;
    }

    /**
     * 目标读取：先看 女仆框架 的 {@code getTarget()}，为空时回退到 brain 的 ATTACK_TARGET。
     * 女仆框架 的索敌每 tick 会重写/擦除记忆，单看一个口会在两拍之间闪空——行为一旦 stop
     * 再 start 就会重进 OPENING，实机表现同样是"反复冲锋—拉开"。
     */
    private static LivingEntity currentTarget(EntityMaid maid) {
        try {
            LivingEntity target = maid.m_5448_();
            if (target == null) {
                target = maid.m_6274_()
                        .m_21952_(net.minecraft.world.entity.ai.memory.MemoryModuleType.f_26372_)
                        .orElse(null);
            }
            return target;
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("SpearAttackBehavior", ignored);
            return maid.m_5448_();
        }
    }

    /**
     * 本行为是否正在独占移动：源头取消 女仆框架 的走位目标，并让战术走位让位。
     * 只要状态表里还有她且任务/装备仍成立就算——后撤段同样不能被 女仆框架 拽回。
     */
    public static boolean takesOverMovement(EntityMaid maid) {
        return maid != null && STATES.containsKey(maid.m_20148_()) && isEnabled(maid);
    }

    /** 持矛时那一记平A整记作废（挥砍动画与伤害都不走），伤害只由长矛冲锋结算。 */
    public static boolean suppressesMelee(EntityMaid maid) {
        // 【R1291】骑乘时她是乘客：冲锋位移被鞍位抹掉，伤害结算也就没了 ——
        // 这一记别吞，交还原版近战（手里仍是长矛，伤害按武器结算）。
        if (maid != null && maid.m_20159_()) {
            return false;
        }
        // 目标读取必须和 tick 同口径：女仆框架 每 tick 会重写/擦除 getTarget，
        // 只读 getTarget 会漏掉"记忆里还有目标"的那几拍，挥臂就从缝里漏出来。
        LivingEntity target = maid == null ? null : currentTarget(maid);
        return isEnabled(maid) && target != null
                && target.m_6084_() && !FriendlyFireGuard.isFriendly(maid, target);
    }

    /**
     * 续矛：主手空闲时立刻举矛；她正在吃喝则本 tick 跳过（claimCharge 不抢 useItem），
     * 原版使用动作结束后的下一 tick 自动续满。冲锋与吃喝因此是并行链路，不互相打断。
     */
    private static void ensureCharging(EntityMaid maid) {
        if (!SpearCoreCompat.isCharging(maid)) {
            SpearCoreCompat.claimCharge(maid);
        }
        SpearCoreCompat.holdMaxCharge(maid);
    }

    /**
     * 这一 tick 目标是否**被她的长矛**打中：只看原版受伤归因（长矛外模 的矛伤伤害源就是她）。
     * 不用"血量下降"兜底——别的怪/队友打掉的血也会降，旧版因此在她还没冲到时就误判命中。
     */
    private static boolean tookDamage(EntityMaid maid, LivingEntity target, State state) {
        int stamp = target.m_21213_();
        boolean hit = stamp != state.lastHurtStamp && target.m_21214_() == maid;
        state.lastHurtStamp = stamp;
        return hit;
    }

    /** 命中那一刻的冲锋方向：优先用她当前实际位移，静止时才退回"她→目标"的水平方向。 */
    private static Vec3 chargeDirection(EntityMaid maid, LivingEntity target) {
        Vec3 velocity = maid.m_20184_();
        Vec3 dir = new Vec3(velocity.f_82479_, 0.0, velocity.f_82481_);
        if (dir.m_82553_() > 1.0E-4) {
            return dir.m_82541_();
        }
        dir = target.m_20182_().m_82546_(maid.m_20182_());
        dir = new Vec3(dir.f_82479_, 0.0, dir.f_82481_);
        if (dir.m_82553_() < 1.0E-4) {
            return new Vec3(0.0, 0.0, 1.0);
        }
        return dir.m_82541_();
    }

    /** 既有"边打边退"的后撤段：找一个背离目标、可站立的落点。**不收矛**。 */
    private static void beginRetreat(EntityMaid maid, LivingEntity target, State state) {
        state.phase = Phase.RETREAT;
        state.retreatTicks = 0;
        state.chargeDir = null;
        state.awayPos = retreatPos(maid, target);
        state.lastRetreatHurt = maid.m_21213_();
        state.lastRetreatX = maid.m_20185_();
        state.lastRetreatZ = maid.m_20189_();
        state.stuckTicks = 0;
        log(maid, "后撤拉开（距敌 " + fmt(Math.sqrt(maid.m_20280_(target))) + " 格，跑道 "
                + fmt(maid.m_20182_().m_82546_(state.awayPos).m_82556_()) + " 格）");
    }

    /**
     * 【R1239】跑开段直接推 MoveControl，不经过导航：探针实证——RETREAT 里 `距敌` 从 3.8 掉到 0.4、
     * `落点` 却始终十几格，说明她根本没往落点走。原因是 女仆框架 自己的"走向目标"行为每 tick 重新下发
     * 导航目标，把我们那条后撤路径顶掉了。这里清掉导航、直接给 MoveControl 一个"去落点"的期望位置，
     * 谁都抢不走。
     */
    private static void driveAway(EntityMaid maid, Vec3 away, double speed) {
        try {
            // 【R1240】把 女仆框架 自己那条"走向目标"也压住：它每 tick 往 WALK_TARGET 里写目标点，
            // 我们清了导航它下一拍又会重新下发，于是她一边被我们推着后退、一边被它拉回目标，
            // 就是玩家看到的"反复卡住、鬼畜"。这里每拍连同 WALK_TARGET 一起清。
            maid.m_6274_().m_21936_(net.minecraft.world.entity.ai.memory.MemoryModuleType.f_26370_);
            maid.m_21573_().m_26573_();
            // 【R1243】位移交给战术里那套已经在用的"退一步"（直连导航），不再自己推速度：
            // 之前自己写 moveControl / 写 deltaMovement，都会和 女仆框架 的移动执行链打架，
            // 表现就是"人转过去了、还在往原方向滑"。
            MaidCombatTacticsBehavior.stepBackTo(maid, away, (float) Math.max(0.6, speed));
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("SpearAttackBehavior", ignored);
        }
    }

    /** 面朝本次移动的落点（不是目标）——开局拉开用它，避免"看目标 + 往反方向走"原地打转。 */
    private static void faceToward(EntityMaid maid, Vec3 point) {
        double dx = point.f_82479_ - maid.m_20185_();
        double dz = point.f_82481_ - maid.m_20189_();
        if (dx * dx + dz * dz < 1.0E-4) {
            return;
        }
        float yaw = (float) (Math.atan2(dz, dx) * (180.0 / Math.PI)) - 90.0f;
        maid.m_146922_(yaw);
        maid.m_5618_(yaw);
        maid.f_19859_ = yaw;
        maid.m_21563_().m_24950_(point.f_82479_, maid.m_20188_(), point.f_82481_, 360.0f, 360.0f);
    }

    /**
     * 【R1236】长矛链路探针：每 20 拍一行，把「为什么打中之后不后撤」的每个判定量印出来——
     * 相位、蓄力、目标挨打时间戳与**归因**、后撤拍数、落点距离、停滞计数。
     * 关键看两列：`目标戳` 与 `上次戳` 一直不变 = 那一枪根本没被记成"她打的"；
     * 或者 `归因` 不是「她」= 长矛外模 的伤害源没挂在她身上（`tookDamage` 会永远为 false）。
     */
    private static void probe(EntityMaid maid, LivingEntity target, State state, long gameTime) {
        try {
            UUID id = maid.m_20148_();
            Long last = PROBE_LAST.get(id);
            if (last != null && gameTime - last < 20L) {
                return;
            }
            PROBE_LAST.put(id, gameTime);
            String by;
            try {
                LivingEntity src = target.m_21214_();
                by = src == null ? "无" : (src == maid ? "她" : src.m_6095_().toString());
            } catch (Throwable ignored) {
                com.maidsmart.diag.Diag.swallow("SpearAttackBehavior", ignored);
                by = "?";
            }
            log(maid, "[探针] 相位=" + state.phase
                    + " 距敌=" + fmt(Math.sqrt(maid.m_20280_(target)))
                    + " 蓄力=" + SpearCoreCompat.isCharging(maid)
                    + " 使用中=" + maid.m_6117_()
                    + " 目标戳=" + target.m_21213_()
                    + " 上次戳=" + state.lastHurtStamp
                    + " 归因=" + by
                    + " 后撤拍=" + state.retreatTicks
                    + " 落点=" + (state.awayPos == null ? "无"
                            : fmt(Math.sqrt(maid.m_20182_().m_82546_(state.awayPos).m_82553_())))
                    + " 僵=" + state.stuckTicks);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("SpearAttackBehavior", ignored);
        }
    }

    /** 命中后撤：身体与头都锁在敌人身上（倒退走由 {@link #backpedal} 负责）。 */
    private static void faceTarget(EntityMaid maid, LivingEntity target) {
        double dx = target.m_20185_() - maid.m_20185_();
        double dz = target.m_20189_() - maid.m_20189_();
        if (dx * dx + dz * dz < 1.0E-4) {
            return;
        }
        float yaw = (float) (Math.atan2(dz, dx) * (180.0 / Math.PI)) - 90.0f;
        maid.m_146922_(yaw);
        maid.m_5616_(yaw);
        maid.m_5618_(yaw);
        maid.f_19859_ = yaw;
        maid.m_21563_().m_24960_(target, 360.0f, 360.0f);
    }

    /** 后撤/开局拉开期间挂一枚移速修饰符；其余相位立刻摘掉（幂等，状态不变时不动）。 */
    private static void setRetreatBoost(EntityMaid maid, boolean on) {
        try {
            net.minecraft.world.entity.ai.attributes.AttributeInstance inst =
                    maid.m_21051_(net.minecraft.world.entity.ai.attributes.Attributes.f_22279_);
            if (inst == null) {
                return;
            }
            boolean has = inst.m_22111_(RETREAT_BOOST_ID) != null;
            if (on && !has) {
                inst.m_22118_(new net.minecraft.world.entity.ai.attributes.AttributeModifier(
                        RETREAT_BOOST_ID, "maid_smart:spear_retreat_boost", RETREAT_SPEED_BOOST,
                        net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.MULTIPLY_BASE));
            } else if (!on && has) {
                inst.m_22120_(RETREAT_BOOST_ID);
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("SpearAttackBehavior", ignored);
        }
    }

    /**
     * 倒着退向 away：不再让导航按撤退方向掰身体（那会把刚锁到敌人身上的朝向拧走），
     * 改用 MoveControl 的 STRAFE——身体朝敌人、输入反向，走出来就是"面朝敌人后撤"。
     */
    private static void backpedal(EntityMaid maid, LivingEntity target, Vec3 away) {
        Vec3 dir = new Vec3(away.f_82479_ - maid.m_20185_(), 0.0, away.f_82481_ - maid.m_20189_());
        if (dir.m_82553_() < 1.0E-4) {
            maid.m_21573_().m_26573_();
            return;
        }
        dir = dir.m_82541_();
        Vec3 fwd = new Vec3(target.m_20185_() - maid.m_20185_(), 0.0,
                target.m_20189_() - maid.m_20189_());
        if (fwd.m_82553_() < 1.0E-4) {
            fwd = new Vec3(0.0, 0.0, 1.0);
        } else {
            fwd = fwd.m_82541_();
        }
        // 世界方向 → 身体坐标系：forward 朝敌人为正（撤退时是负值），strafe 右侧为正。
        double forward = dir.f_82479_ * fwd.f_82479_ + dir.f_82481_ * fwd.f_82481_;
        double strafe = dir.f_82479_ * (-fwd.f_82481_) + dir.f_82481_ * fwd.f_82479_;
        maid.m_21573_().m_26573_();
        maid.m_21566_().m_24988_((float) forward, (float) strafe);
    }

    /**
     * 背离目标的落点。【R1230】先按"净空最长"挑方向：长矛的伤害吃的是撞击时的相对速度，
     * 所以退的方向必须跑得开——贴墙后退等于没退。挑不出像样跑道时退回原来的随机背离落点。
     */
    private static Vec3 retreatPos(EntityMaid maid, LivingEntity target) {
        double bonus = maid.m_20159_() ? 2.0 : 0.0;
        double maxRun = RETREAT_DISTANCE + bonus;
        Vec3 away = new Vec3(maid.m_20185_() - target.m_20185_(), 0.0,
                maid.m_20189_() - target.m_20189_());
        if (away.m_82553_() < 1.0E-4) {
            away = new Vec3(1.0, 0.0, 0.0);
        }
        away = away.m_82541_();
        double bestScore = -1.0E9;
        double bestRun = 0.0;
        double bestDx = away.f_82479_;
        double bestDz = away.f_82481_;
        for (int i = -4; i <= 4; i++) {
            double angle = RETREAT_SCAN_STEP * i;
            double cos = Math.cos(angle);
            double sin = Math.sin(angle);
            double dx = away.f_82479_ * cos - away.f_82481_ * sin;
            double dz = away.f_82479_ * sin + away.f_82481_ * cos;
            double run = clearRunway(maid, dx, dz, maxRun);
            // 同分优先"正后方"：越歪越不划算（绕到侧面等于没拉开）
            double score = run - Math.abs(i) * 0.25;
            if (score > bestScore) {
                bestScore = score;
                bestRun = run;
                bestDx = dx;
                bestDz = dz;
            }
        }
        if (bestRun < 3.0) {
            Vec3 fallback = LandRandomPos.m_148521_(maid, (int) Math.round(maxRun), 7, target.m_20182_());
            if (fallback != null) {
                return fallback;
            }
        }
        double reach = Math.min(maxRun, Math.max(4.0, bestRun));
        return new Vec3(maid.m_20185_() + bestDx * reach, maid.m_20186_(),
                maid.m_20189_() + bestDz * reach);
    }

    /** 【R1230】沿 (dx, dz) 逐 0.5 格探身位盒，返回一路无阻挡的净空长度（格）。 */
    private static double clearRunway(EntityMaid maid, double dx, double dz, double max) {
        try {
            net.minecraft.world.phys.AABB box = maid.m_20191_();
            for (double d = 0.5; d <= max; d += 0.5) {
                if (!maid.m_9236_().m_45756_(maid, box.m_82310_(dx * d, 0.0, dz * d))) {
                    return d - 0.5;
                }
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("SpearAttackBehavior", ignored);
        }
        return max;
    }

    /** 【R1230】跑远时前方这么远内有方块 = 这条跑道断了，立即折返。 */
    private static boolean retreatBlocked(EntityMaid maid, Vec3 away) {
        if (away == null) {
            return false;
        }
        double dx = away.f_82479_ - maid.m_20185_();
        double dz = away.f_82481_ - maid.m_20189_();
        double len = Math.sqrt(dx * dx + dz * dz);
        if (len < 1.0E-4) {
            return false;
        }
        return clearRunway(maid, dx / len, dz / len, RETREAT_PROBE) < RETREAT_PROBE - 1.0E-4;
    }

    /** 【R1230】连续 {@link #RETREAT_STUCK_TICKS} 拍几乎没挪窝 = 被挡住（贴墙 / 卡拐角）。 */
    private static boolean stalled(EntityMaid maid, State state) {
        double moved = Math.abs(maid.m_20185_() - state.lastRetreatX)
                + Math.abs(maid.m_20189_() - state.lastRetreatZ);
        state.lastRetreatX = maid.m_20185_();
        state.lastRetreatZ = maid.m_20189_();
        state.stuckTicks = moved < 0.04 ? state.stuckTicks + 1 : 0;
        return state.stuckTicks >= RETREAT_STUCK_TICKS;
    }

    /** 【R1230】后撤段提前收手：立刻回到 APPROACH，把剩下的距离换成助跑。 */
    private static void foldBack(EntityMaid maid, State state, String why) {
        state.phase = Phase.APPROACH;
        state.awayPos = null;
        state.retreatTicks = 0;
        state.stuckTicks = 0;
        state.reengaging = true;
        log(maid, why);
    }

    /** 任务切换/传送/卸下时的状态清理（蓄力本身由调用方先 stopCharge）。 */
    public static void forget(UUID maidId) {
        if (maidId != null) {
            STATES.remove(maidId);
        }
    }

    private static void log(EntityMaid maid, String message) {
        try {
            com.maidsmart.tool.PromaidLog.log("长矛冲锋",
                    com.maidsmart.tool.PromaidLog.nameOf(maid) + " " + message);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("SpearAttackBehavior", ignored);
        }
    }

    private static String fmt(double v) {
        return String.format(java.util.Locale.ROOT, "%.1f", v);
    }

    public static void clearAll() {
        STATES.clear();
    }
}
