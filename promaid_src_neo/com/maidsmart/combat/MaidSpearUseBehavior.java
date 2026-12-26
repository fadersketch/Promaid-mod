package com.maidsmart.combat;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.behavior.Behavior;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.util.LandRandomPos;
import net.minecraft.world.phys.Vec3;

import java.util.Collections;
import java.util.Optional;

/**
 * 【R1263】「长矛战斗」任务的核心：照搬 长矛外模 给僵尸的 {@code SpearUseGoal}，
 * 但补上她的短板——**不站桩、不绕圈，进手长（7 格）就把蓄力推到伤害窗口**。
 * <p>接近 → 架矛 → 压上去 → 到 7 格开窗 → 撞 → 命中/收手即后退 → 再来。
 * 行为只属于这个任务：脑里没有 女仆框架 的 {@code 近战任务}。
 */
public final class MaidSpearUseBehavior extends Behavior<EntityMaid> {

    /** 起冲距离平方：留出助跑，让冲刺有速度（伤害吃 look·motion 相对速度） */
    private static final double ENGAGE_SQR = 7.0D * 7.0D;
    /** 起矛最小距离平方：比这还近就先退开取助跑（贴脸起矛没有冲刺距离） */
    private static final double MIN_APPROACH_SQR = 5.0D * 5.0D;

    /** 脱战半径平方：目标跑出 24 格就收手 */
    private static final double LEASH_SQR = 24.0D * 24.0D;
    /** 【R1286】链路启动后的锁敌半径平方：小体型敌人被击飞很远，24 格会直接丢目标。 */
    private static final double LEASH_ACTIVE_SQR = 64.0D * 64.0D;
    /** 【R1287】链路态粘性窗口（拍）：10 秒内没在 64 格范围内再看到敌人才算链路结束。 */
    private static final int ENGAGE_MEMORY_TICKS = 200;
    /** 后撤到的目标距离（格） */
    private static final double RETREAT_DIST = 9.0D;
    /** 后撤硬上限（tick，与 SpearUseGoal 的 MAX_FLEEING_TIME 同款） */
    private static final int RETREAT_MAX_TICKS = 100;
    /** 兜底：离得再远，架矛满这么多拍也强行开窗 */
    private static final int HOLD_TICKS = 16;
    /** 贴着目标这么多拍还没掉血 = 这一轮失败，收手重来 */
    private static final int PRESSED_MAX_TICKS = 6;
    /** 冲刺速度倍率：1.0 = 女仆自己的奔跑速度（不再额外提速） */
    /** 【R1276】长矛链路期间的速度倍率（用户要求 ×1.4）：冲刺、追击、后撤三处同乘。 */
    private static final float SPEAR_SPEED_MULT = 1.4F;
    private static final float RAM_SPEED = 1.0F * SPEAR_SPEED_MULT;
    /** 后撤速度倍率：1.0 = 女仆自己的奔跑速度 */
    private static final float RECOVER_SPEED = 1.0F * SPEAR_SPEED_MULT;
    /** 一次冲刺的上限 */
    private static final int MAX_CHARGE_TICKS = 100;
    /** 冲刺目标点落在敌人身后这么多格：移动控制才会持续给速度 */
    private static final double RAM_LEAD = 1.5D;
    /** 【R1277】追击目标点的刷新间隔（拍）：每拍重发一次会让导航反复重铺路径 → 抽。 */
    private static final int CHASE_REFRESH_TICKS = 6;
    /** 追击目标点（保持若干拍，见 CHASE_REFRESH_TICKS） */
    private double chaseX;
    private double chaseZ;
    private long chaseTick;
    /** 【R1290】直冲推不动的连续拍数 / 之后多久内退回寻路 */
    private int stuckTicks;
    private long navUntil;
    /* ==================== 骑乘档：直线冲锋 ==================== */

    /** 0 接近 / 1 举矛冲锋 / 2 冲过头继续跑一段 */
    private int ridePhase;
    private int rideTicks;
    private int rideStall;
    /** 【R1296】连续"几乎不动"的拍数（用于清掉坐骑的死路） */
    private int rideStuck;
    private double rideStartHp;
    private double rideDirX;
    private double rideDirZ;
    /** 【R1296】冲过头的落点：扎上那一刻按当时的朝向锁 6 格，之后不再重算（重算 = 车头抖） */
    private double rideAimX;
    private double rideAimZ;
    /** 到这个距离（格）就开始举矛冲 */
    private static final double RIDE_START_DIST = 10.0D;
    /** 连续这么多拍几乎不动 = 路走不通，清掉坐骑的"上次喂点"逼它重铺 */
    private static final int RIDE_STUCK_TICKS = 8;
    /** 【R1308】转向容忍：目标偏到当前朝向这么多度以外才重锚（重锚 = A* 重排 = 马头被拽） */
    private static final double RIDE_REGOAL_DEG = 30.0D;
    /** 【R1308】锚点距离（格）：定在她前方这么远，一次规划跑到底 */
    private static final double RIDE_AIM_DIST = 10.0D;
    /** 【R1312】余势段跑多久：30 拍 = 1.5 秒 */
    private static final int RIDE_COAST_TICKS = 30;
    /** 一次冲锋的最长拍数（兜底） */
    private static final int RIDE_CHARGE_MAX_TICKS = 120;
    /** 撞墙判定：连续这么多拍几乎不动 */
    private static final int RIDE_STALL_TICKS = 6;

    /**
     * 【R1285】长矛链路正占着主手（阶段 0/1）的女仆：举盾让位。
     * <p>打完一记的 40 拍持盾窗口会把"使用物品"槽位占住，{@code claimCharge}
     * 因此拒绝架矛——她就在原地愣满整个窗口（反馈："攻击完愣 1-2 秒"）。
     * 链路要主手时盾必须让；后撤段（阶段 2）不在此列，盾照举。
     */
    private static final java.util.Set<java.util.UUID> ENGAGED =
            java.util.concurrent.ConcurrentHashMap.newKeySet();
    /** 【R1287】每只女仆"最后一次链路里还有敌人"的 gameTime（粘性窗口） */
    private static final java.util.Map<java.util.UUID, Long> LAST_ENGAGED =
            new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * 这只女仆是否处于「长矛链路态」：链路真开打过之后的 200 拍（10 秒）内都算——
     * 敌人被弹出去二三十格、行为这一拍停了，也还认（动态锁敌的范围一直铺到 64）。
     */
    public static boolean engaged(EntityMaid maid) {
        if (maid == null) {
            return false;
        }
        java.util.UUID id = maid.getUUID();
        if (ENGAGED.contains(id)) {
            return true;
        }
        Long last = LAST_ENGAGED.get(id);
        if (last == null) {
            return false;
        }
        return maid.level().getGameTime() - last < ENGAGE_MEMORY_TICKS;
    }

    /** 记一次"链路里还有敌人"：把粘性窗口往后推 10 秒。 */
    public static void markEngaged(EntityMaid maid, long gameTime) {
        if (maid == null) {
            return;
        }
        if (LAST_ENGAGED.size() > 256) {
            LAST_ENGAGED.clear();
        }
        LAST_ENGAGED.put(maid.getUUID(), gameTime);
    }

    /** 【R1296】骑乘档正在**由本行为直接驱动坐骑**的女仆（值 = 最后一次喂点的 gameTime） */
    private static final java.util.Map<java.util.UUID, Long> RIDE_DRIVING =
            new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * 这一拍坐骑的走位是不是本行为在管：{@code RideBindManager} 据此让位。
     * <p>用"最后一次喂点"当租约（10 拍内有效）而不是持久标记：行为被任务重设 /
     * 大脑重建时没人来清，标记会永久粘住，坐骑就再也不接跟随指令了。
     */
    public static boolean ridesMount(EntityMaid maid) {
        if (maid == null) {
            return false;
        }
        java.util.UUID id = maid.getUUID();
        Long last = RIDE_DRIVING.get(id);
        if (last == null) {
            return false;
        }
        return maid.level().getGameTime() - last <= 10L;
    }

    /** 0 接近 / 1 架矛冲刺 / 2 后退 */
    private int phase;
    private int fleeTicks;
    private int chargeTicks;
    private int pressedTicks;
    private int probeCd;
    /** 连续几次没能重新架起矛（手被占/物品冷却）：超过阈值才判定这一轮失败 */
    private int reclaimFails;
    private boolean windowForced;
    /** 【R1275】后撤到点后还要站着举盾的拍数（>0 时原地不动，让盾抬起来） */
    private int guardTicks;
    private static final int GUARD_TICKS = 30;
    /** 【R1278】后撤改成"后跳"：两跳之间隔几拍、每跳的水平/垂直初速。 */
    /** 【R1286】后跳初速：一次要撤开好几格（面对大体型打不退的敌人才脱得开身） */
    private static final double HOP_H = 1.10D;
    private static final double HOP_V = 0.55D;
    /**
     * 【R1284】每只女仆"上一次后跳"的 gameTime。
     * <p>以前记在行为实例字段上：大脑重建行为 / 任务被重设都会得到新实例，
     * 锁就清零了，于是又连跳（反馈："还是向后连续跳好几次"）。改成按 UUID 存，
     * 跨实例一样生效。
     */
    private static final java.util.Map<java.util.UUID, Long> LAST_HOP =
            new java.util.concurrent.ConcurrentHashMap<>();
    /** 两次后跳之间的最短间隔（拍）：贴脸时先接着打，不再一拍一跳 */
    private static final int HOP_LOCK_TICKS = 40;
    /** 这一轮冲刺开始时目标的血；掉血 = 戳中了 */
    private double chargeStartHp;
    /** R1884：上一拍看到的 gameTime——面板/暂停后用来发现"大脑漏了几拍"。 */
    private long lastTickAt = -1L;

    private static final org.slf4j.Logger LOGGER = com.mojang.logging.LogUtils.getLogger();

    public MaidSpearUseBehavior() {
        super(Collections.emptyMap(), Integer.MAX_VALUE, Integer.MAX_VALUE);
    }

    @Override
    protected boolean checkExtraStartConditions(ServerLevel level, EntityMaid maid) {
        // 【R1276】太远就收手由任务自己的 StopAttackingIfTargetInvalid 判（见 MaidSpearTask）。
        return this.valid(maid);
    }

    @Override
    protected boolean canStillUse(ServerLevel level, EntityMaid maid, long gameTime) {
        return this.valid(maid);
    }

    @Override
    protected void tick(ServerLevel level, EntityMaid maid, long gameTime) {
        // R1884：打开/关闭女仆面板时 TLM 的 guiOpening 会把大脑整段停掉；本行为实例还在，
        // 但阶段/导航节流都停在旧值上。恢复后的第一拍发现 gameTime 跳了 > 1，就把瞬时走位
        // 状态清干净重来——否则她会停在原地不动（与 R1872 chainDrive 同一类：状态跨面板存活）。
        if (this.lastTickAt >= 0L && gameTime - this.lastTickAt > 1L) {
            this.phase = 0;
            this.fleeTicks = 0;
            this.chargeTicks = 0;
            this.pressedTicks = 0;
            this.guardTicks = 0;
            this.windowForced = false;
            this.navUntil = 0L;
            this.chaseTick = 0L;
            this.stuckTicks = 0;
            this.reclaimFails = 0;
            SpearCoreCompat.stopCharge(maid);
            maid.getNavigation().stop();
            com.maidsmart.tool.PromaidLog.log("长矛恢复",
                    com.maidsmart.tool.PromaidLog.nameOf(maid)
                            + " 面板/暂停后恢复，走位状态已重置");
        }
        this.lastTickAt = gameTime;
        Optional<LivingEntity> found = maid.getBrain().getMemory(MemoryModuleType.ATTACK_TARGET);
        if (found.isEmpty() || !found.get().isAlive()) {
            return;
        }
        LivingEntity target = found.get();
        // 伤害按 look·motion 算相对速度，视线必须咬着目标
        if (!maid.isPassenger()) {
            maid.getLookControl().setLookAt(target, 90.0F, 90.0F); // R1270：移动目标下 30°/tick 会让矛尖追不上
        }
        double distSq = maid.distanceToSqr(target);
        ENGAGED.add(maid.getUUID());
        markEngaged(maid, maid.level().getGameTime());
        // R1798：格挡奖励停手窗口——只走位不接战。停掉蓄力/伤害窗口，远了继续追，
        // 近了后撤拉开；不再像旧版那样把整条长矛任务收掉、人钉在原地。
        if (maid instanceof com.maidsmart.angel.EntityBulletAngel pauseAngel
                && pauseAngel.duelAttackPaused()) {
            SpearCoreCompat.stopCharge(maid);
            this.phase = 0;
            this.chargeTicks = 0;
            this.windowForced = false;
            if (distSq > ENGAGE_SQR) {
                this.chase(maid, target);
            } else {
                this.tickRetreat(level, maid, target, distSq);
            }
            return;
        }
        // 【R1292】只有"骑乘指挥棒绑上去"这一档走这里：她是乘客时位移被鞍位每拍覆写，
        // 自己那套阶段机推不动她。这一段整段交给长矛核心自己的 SpearUseGoal——
        // 高版本僵尸持矛（骑马也照样打）用的就是它，全程只用 navigation，正好接得上
        // "把她的寻路终点喂给坐骑"。下马之后立刻回到下面那套一个字没动的阶段机。
        if (maid.isPassenger()) {
            this.phase = 0;
            this.tickRideCharge(level, maid, target, distSq);
            return;
        }
        if (this.phase == 0) {
            if (distSq > ENGAGE_SQR) {
                this.chase(maid, target);
                return;
            }
            if (recentlyHopped(maid, maid.level().getGameTime())) {
                // 【R1284】刚蹬过：这段先接着打，不再后跳
            } else if (distSq < MIN_APPROACH_SQR) {
                // 【R1268/R1282】贴脸起矛没有助跑段：后跳一次拉开（每轮只蹬一次）
                this.phase = 2;
                this.fleeTicks = 0;
                return;
            }
            if (SpearCoreCompat.claimCharge(maid)) {
                maid.getNavigation().stop();
                this.phase = 1;
                this.fleeTicks = 0;
                this.chargeTicks = 0;
                this.pressedTicks = 0;
                this.windowForced = false;
                this.chargeStartHp = target.getHealth();
                maid.getNavigation().stop();
            } else {
                // 手被吃喝/别的使用动作占着 → 这一拍不架矛，贴着等下一拍
                this.chase(maid, target);
            }
            return;
        }
        if (this.phase == 1) {
            this.tickCharge(level, maid, target, distSq);
            return;
        }
        ENGAGED.remove(maid.getUUID());
        this.tickRetreat(level, maid, target, distSq);
    }

    @Override
    protected void stop(ServerLevel level, EntityMaid maid, long gameTime) {
        SpearCoreCompat.stopCharge(maid);
        maid.getNavigation().stop();
        this.phase = 0;
        this.fleeTicks = 0;
        this.chargeTicks = 0;
        this.pressedTicks = 0;
        this.windowForced = false;
        this.guardTicks = 0;
        ENGAGED.remove(maid.getUUID());
        RIDE_DRIVING.remove(maid.getUUID());
        this.endRideCharge(maid);
    }

    /**
     * 骑乘档的每拍：举矛冲 → **命中后朝那个方向再跑一段** → 收手，重开链路。
     * <p>【R1306】按实测改回"命中驱动"：整轮定长冲（R1305）观感像自己乱跑，命中也不停。
     * 冲锋段每 6 拍重新指向敌人（逐拍换点会画龙），命中或超时就进余势段；
     * 余势段朝"命中那一刻的朝向"直线再跑 1 秒，撞墙/到点收手，随后回接近段重开。
     */
    private void tickRideCharge(ServerLevel level, EntityMaid maid, LivingEntity target, double distSq) {
        net.minecraft.world.entity.Entity mount = maid.getVehicle();
        if (mount == null || !mount.isAlive()) {
            MaidRideKit.setRideCharge(maid, false);
            this.chase(maid, target);
            return;
        }
        RIDE_DRIVING.put(maid.getUUID(), level.getGameTime());
        this.probeRide(level, maid, target, distSq);
        faceTarget(maid, target);
        double dx = target.getX() - maid.getX();
        double dz = target.getZ() - maid.getZ();
        double len = Math.max(0.01D, Math.sqrt(dx * dx + dz * dz));
        Vec3 v = rideVelocity(maid);
        if (this.ridePhase == 0) {
            if (distSq > RIDE_START_DIST * RIDE_START_DIST) {
                MaidRideKit.setRideCharge(maid, false);
                this.feedMount(maid, mount, target.position());
                return;
            }
            this.ridePhase = 1;
            this.rideTicks = 0;
            this.rideStall = 0;
            this.rideStuck = 0;
            this.rideStartHp = target.getHealth();
            this.rideDirX = dx / len;
            this.rideDirZ = dz / len;
            this.reanchorRide(maid, Math.min(24.0D, Math.max(10.0D, len + 8.0D)));
        }
        if (this.ridePhase == 1) {
            this.rideTicks++;
            SpearCoreCompat.claimCharge(maid);
            this.anchorRideGoal(maid, dx, dz, len);
            this.rideStuck = stuckTick(mount, v, this.rideStuck);
            MaidRideKit.setRideCharge(maid, true);
            this.feedMount(maid, mount, new Vec3(this.rideAimX, mount.getY(), this.rideAimZ));
            backdoorHit(level, maid, target, len);
            boolean hit = target.getHealth() < this.rideStartHp;
            if (hit || this.rideTicks > RIDE_CHARGE_MAX_TICKS) {
                // 命中：锁住"此刻朝人"的方向，接下来 1.5 秒沿这条线直跑
                this.rideDirX = dx / len;
                this.rideDirZ = dz / len;
                this.reanchorRide(maid, RIDE_AIM_DIST);
                this.ridePhase = 2;
                this.rideTicks = 0;
                this.rideStall = 0;
            }
            return;
        }
        // 余势段：沿锁死的方向再跑 1.5 秒；撞墙（连续几拍速度归零）提前收
        this.rideTicks++;
        if (v.x * v.x + v.z * v.z < 0.0025D) {
            if (++this.rideStall > RIDE_STALL_TICKS) {
                this.endRideCharge(maid);
                return;
            }
        } else {
            this.rideStall = 0;
        }
        if (this.rideTicks > RIDE_COAST_TICKS) {
            this.endRideCharge(maid);
            return;
        }
        MaidRideKit.setRideCharge(maid, true);
        // 锚点是绝对坐标：喂一次就一直朝它跑，方向与落点都不重算
        this.feedMount(maid, mount, new Vec3(this.rideAimX, mount.getY(), this.rideAimZ));
    }

    /** 把锚点定在"她现在的位置 + 当前朝向 × dist"（绝对坐标，喂一次就跑到底）。 */
    private void reanchorRide(EntityMaid maid, double dist) {
        this.rideAimX = maid.getX() + this.rideDirX * dist;
        this.rideAimZ = maid.getZ() + this.rideDirZ * dist;
    }

    /**
     * 【R1308】冲锋锚点只在两种情况下重算：① 敌人偏到当前朝向 30° 以外；② 锚点已经走到（2 格内）。
     * 其余时间一个绝对点跑到底 —— 每拍/每几拍换点都会让坐骑重铺一次 A*，马头就左右摆。
     */
    private void anchorRideGoal(EntityMaid maid, double dx, double dz, double len) {
        double wantX = dx / len;
        double wantZ = dz / len;
        double adx = this.rideAimX - maid.getX();
        double adz = this.rideAimZ - maid.getZ();
        boolean reached = adx * adx + adz * adz < 4.0D;
        boolean offAxis = this.rideDirX * wantX + this.rideDirZ * wantZ
                < Math.cos(Math.toRadians(RIDE_REGOAL_DEG));
        if (!offAxis && !reached) {
            return;
        }
        this.rideDirX = wantX;
        this.rideDirZ = wantZ;
        this.reanchorRide(maid, Math.min(24.0D, Math.max(10.0D, len + 8.0D)));
    }

    /** 【R1309】瞄准转向限速（度/拍）：偏航 15、俯仰 20 */
    private static final float RIDE_TURN_YAW = 15.0F;
    private static final float RIDE_TURN_PITCH = 20.0F;

    /**
     * 【R1298/R1301/R1304】把她的朝向拧到目标上。
     * <p>矛的命中盒读的是 `getXRot()` + `getYHeadRot()`（长矛外模 `SpearCollision` 字节码），
     * 所以身体、俯仰、头三个一起写；写的时候逐拍限速（R1309），不要一帧拧到位。
     * <p>瞄准点取"身高一半且不超过 0.6"：俯仰总会滞后一点，压低比瞄胸口保险。
     */
    private static void faceTarget(EntityMaid maid, LivingEntity target) {
        try {
            Vec3 eye = maid.getEyePosition();
            double dx = target.getX() - eye.x;
            double dz = target.getZ() - eye.z;
            double dy = target.getY() + Math.min(target.getBbHeight() * 0.5D, 0.6D) - eye.y;
            double flat = Math.max(0.05D, Math.sqrt(dx * dx + dz * dz));
            float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0D);
            float pitch = (float) (-Math.toDegrees(Math.atan2(dy, flat)));
            // 【R1309】三项都逐拍限速：90°/拍的"立刻拧过去"正是头和身体抽搐的来源
            float body = MaidRideKit.turnToward(maid.getYRot(), yaw, RIDE_TURN_YAW);
            maid.setYRot(body);
            maid.setXRot(MaidRideKit.turnToward(maid.getXRot(), pitch, RIDE_TURN_PITCH));
            // 头交给 setLookAt（限速 15/20，单一写入者）；这里再直接写一份只会每拍互相覆盖
            maid.yBodyRot = body;
            maid.yBodyRotO = body;
            maid.getLookControl().setLookAt(target, RIDE_TURN_YAW, RIDE_TURN_PITCH);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidSpearUseBehavior", ignored);
        }
    }

    /**
     * 喂坐骑 + 把它的速度镜像给她。
     * <p>长矛外模 的 `getKnownMovement` 对非玩家只取攻击者自己的 `getDeltaMovement()`，
     * 而乘客的位移每拍都被 `rideTick` 清零——不镜像就永远是"骑在马上冲锋打不出伤害"。
     */
    private void feedMount(EntityMaid maid, net.minecraft.world.entity.Entity mount, Vec3 aim) {
        try {
            maid.setDeltaMovement(mount.getDeltaMovement());
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidSpearUseBehavior", ignored);
        }
        MaidRideKit.feedNavigation(mount, aim, MaidRideKit.speedModifierFor(mount, maid), maid);
        // 【R1311】冲锋/余势段：车头（身体 + 头）朝锚点方向拧一点，和马自己乱转说再见
        MaidRideKit.aimMount(mount, aim, 10.0F);
    }

    /** 连续几拍几乎不动：清掉这只坐骑的"上次喂点"，逼它下一次真去铺一次 A*（死路换一条）。 */
    private static int stuckTick(net.minecraft.world.entity.Entity mount, Vec3 v, int counter) {
        if (v.x * v.x + v.z * v.z >= 0.0025D) {
            return 0;
        }
        if (counter < RIDE_STUCK_TICKS) {
            return counter + 1;
        }
        MaidRideKit.forgetFeed(mount);
        return 0;
    }


    /** 【R1306】后门：贴脸、正朝它、且连续若干拍它一点血没掉时，强行结算一次伤害 */
    private static final java.util.Map<java.util.UUID, Double> BACKDOOR_HP =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Map<java.util.UUID, Long> BACKDOOR_TICK =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Map<java.util.UUID, Long> BACKDOOR_CD =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final double RIDE_BACKDOOR_REACH = 3.5D;
    private static final long RIDE_BACKDOOR_STALE = 10L;
    private static final long RIDE_BACKDOOR_CD_TICKS = 12L;

    /**
     * 低矮单位（小僵尸这类）在命中盒边缘老是擦空；三条都成立时强行补一刀：
     * ① 距离 ≤ 3.5 格且在正前方；② 它连续 10 拍血量没变（长矛外模 自己没打中）；
     * ③ 距上次补刀 ≥ 12 拍。伤害取她自己的攻击力（与原版近战同源）。
     */
    private void backdoorHit(ServerLevel level, EntityMaid maid, LivingEntity target, double len) {
        try {
            if (len > RIDE_BACKDOOR_REACH || !target.isAlive()) {
                return;
            }
            java.util.UUID id = maid.getUUID();
            long now = level.getGameTime();
            double hp = target.getHealth();
            Double last = BACKDOOR_HP.put(id, hp);
            if (last == null || Math.abs(last - hp) > 1.0E-4D) {
                BACKDOOR_TICK.put(id, now);
                return;
            }
            Long since = BACKDOOR_TICK.get(id);
            Long cd = BACKDOOR_CD.get(id);
            if (since == null || now - since < RIDE_BACKDOOR_STALE) {
                return;
            }
            if (cd != null && now - cd < RIDE_BACKDOOR_CD_TICKS) {
                return;
            }
            double yawTo = Math.toDegrees(Math.atan2(target.getZ() - maid.getZ(), target.getX() - maid.getX())) - 90.0D;
            double diff = (maid.getYRot() - yawTo) % 360.0D;
            if (diff > 180.0D) {
                diff -= 360.0D;
            } else if (diff < -180.0D) {
                diff += 360.0D;
            }
            if (Math.abs(diff) > 50.0D) {
                return;
            }
            net.minecraft.world.item.ItemStack stack = maid.getMainHandItem();
            float base = (float) maid.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.ATTACK_DAMAGE);
            float bonus = SpearCoreCompat.speedDamageBonus(maid, target, stack);
            // 1.21.1 的附魔伤害走 modifyDamage 钩子，跟 长矛外模 一样在结算处进来
            net.minecraft.world.damagesource.DamageSource source = maid.damageSources().mobAttack(maid);
            float dmg = net.minecraft.world.item.enchantment.EnchantmentHelper.modifyDamage(
                    level, stack, target, source, base) + bonus;
            target.hurt(source, dmg);
            BACKDOOR_CD.put(id, now);
            BACKDOOR_HP.put(id, (double) target.getHealth());
            com.maidsmart.tool.PromaidLog.log("长矛探针", com.maidsmart.tool.PromaidLog.nameOf(maid)
                    + " 后门补刀 " + f(dmg) + "｜基础=" + f(base) + " 速度+" + f(bonus)
                    + "｜距离=" + f(len) + " 夹角=" + f(diff));
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidSpearUseBehavior", ignored);
        }
    }

    /** 她（或她坐的坐骑）当前的速度：乘客本身的速度被鞍位抹掉，撞墙要看坐骑。 */
    private static Vec3 rideVelocity(EntityMaid maid) {
        try {
            net.minecraft.world.entity.Entity mount = maid.getVehicle();
            if (mount != null) {
                return mount.getDeltaMovement();
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidSpearUseBehavior", ignored);
        }
        return maid.getDeltaMovement();
    }


    /** 【R1297】探针：每只女仆上一拍的血量 / 上一次探针的拍数 / 上一次"跳"的拍数 */
    private static final java.util.Map<java.util.UUID, Double> PROBE_HP =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Map<java.util.UUID, Long> PROBE_LAST =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Map<java.util.UUID, Long> PROBE_JUMP =
            new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * 【R1297】骑乘长矛探针：**只读不写**，每 10 拍一行，掉血/起跳额外单独记。
     * <p>要回答三个问题：① 矛的命中盒是拿她的 {@code getYRot/getXRot} 建的（{@code SpearCollision}），
     * 骑乘时她的身体朝向是谁在管？夹角多大？② 蓄力状态、主手物品到底成不成立？
     * ③ "跳两下"是她自己跳还是坐骑的 {@code JumpControl} 在跳？
     */
    private void probeRide(ServerLevel level, EntityMaid maid, LivingEntity target, double distSq) {
        try {
            java.util.UUID id = maid.getUUID();
            double hp = target.getHealth();
            Double prevHp = PROBE_HP.put(id, hp);
            long now = level.getGameTime();
            if (prevHp != null && hp < prevHp - 1.0E-4D) {
                com.maidsmart.tool.PromaidLog.log("长矛探针", com.maidsmart.tool.PromaidLog.nameOf(maid)
                        + " 掉血 " + f(prevHp) + " -> " + f(hp) + "｜phase=" + this.ridePhase
                        + " 距离=" + f(Math.sqrt(distSq)));
            }
            net.minecraft.world.entity.Entity mount = maid.getVehicle();
            double vy = mount == null ? 0.0D : mount.getDeltaMovement().y;
            double my = maid.getDeltaMovement().y;
            Long lastJump = PROBE_JUMP.get(id);
            if ((Math.abs(vy) > 0.06D || Math.abs(my) > 0.06D)
                    && (lastJump == null || now - lastJump > 4L)) {
                PROBE_JUMP.put(id, now);
                com.maidsmart.tool.PromaidLog.log("长矛探针", com.maidsmart.tool.PromaidLog.nameOf(maid)
                        + " 起跳 坐骑v.y=" + f(vy) + " 她v.y=" + f(my)
                        + " 坐骑落地=" + (mount != null && mount.onGround())
                        + " 她自己落地=" + maid.onGround());
            }
            Long last = PROBE_LAST.get(id);
            if (last != null && now - last < 10L) {
                return;
            }
            PROBE_LAST.put(id, now);
            double yawTo = Math.toDegrees(Math.atan2(target.getZ() - maid.getZ(), target.getX() - maid.getX())) - 90.0D;
            double yawErr = (maid.getYRot() - yawTo) % 360.0D;
            if (yawErr > 180.0D) {
                yawErr -= 360.0D;
            } else if (yawErr < -180.0D) {
                yawErr += 360.0D;
            }
            com.maidsmart.tool.PromaidLog.log("长矛探针", com.maidsmart.tool.PromaidLog.nameOf(maid)
                    + " phase=" + this.ridePhase + " 距离=" + f(Math.sqrt(distSq))
                    + "｜目标hp=" + f(hp) + " 死亡计时=" + target.deathTime + " 存活=" + target.isAlive() + "｜身体朝=" + f(maid.getYRot()) + " 头朝=" + f(maid.getYHeadRot()) + " 目标方位=" + f(yawTo)
                    + " 夹角=" + f(yawErr) + " 俯仰=" + f(maid.getXRot())
                    + "｜坐骑=" + (mount == null ? "null" : mount.getClass().getSimpleName())
                    + " 坐骑v=" + fmt(mount == null ? null : mount.getDeltaMovement())
                    + " 她v=" + fmt(maid.getDeltaMovement())
                    + "｜使用中=" + maid.isUsingItem() + " 蓄力=" + com.maidsmart.combat.SpearCoreCompat.isChargingForAnimation(maid)
                    + " useTicks=" + com.maidsmart.combat.SpearCoreCompat.useTicks(maid)
                    + " 主手=" + maid.getMainHandItem() + " 是矛=" + com.maidsmart.combat.SpearCoreCompat.isSpear(maid.getMainHandItem()));
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidSpearUseBehavior", ignored);
        }
    }

    private static String f(double v) {
        return String.format(java.util.Locale.ROOT, "%.2f", v);
    }

    private static String fmt(Vec3 v) {
        return v == null ? "null" : "(" + f(v.x) + "," + f(v.y) + "," + f(v.z) + ")";
    }

    /** 收这一轮冲锋：放矛、停导航、清"冲锋加速"标记，回到接近段。 */
    private void endRideCharge(EntityMaid maid) {
        SpearCoreCompat.stopCharge(maid);
        MaidRideKit.setRideCharge(maid, false);
        maid.getNavigation().stop();
        this.ridePhase = 0;
        this.rideTicks = 0;
        this.rideStall = 0;
    }

    /**
     * 冲刺段：一路压上去，到 7 格开窗再撞。
     * <p>长矛外模 的伤害要 `usedTicks >= delayTicks`（木矛 15 tick）。等她自己蓄满就只能
     * 吊在远处转圈，观感差；这里到 7 格直接把蓄力推到窗口第一拍，冲的每一拍都有速度，
     * 贴身那一下必定结算。
     */
    private void tickCharge(ServerLevel level, EntityMaid maid, LivingEntity target, double distSq) {
        this.chargeTicks++;
        boolean hit = target.getHealth() < this.chargeStartHp;
        if (hit || this.chargeTicks > MAX_CHARGE_TICKS) {
            if (hit) {
                this.applyFireAspect(maid, target);
                // 【R1275】打完一记先举几秒盾（有盾才有意义），再接着冲
                com.maidsmart.combat.MaidCombatTacticsBehavior.noteSpearHit(maid);
                this.guardTicks = GUARD_TICKS;
            }
            this.endCharge(maid, target, distSq);
            return;
        }
        if (!SpearCoreCompat.isCharging(maid)) {
            // 【R1267】挨打/被推会让原版 stopUsingItem，旧逻辑直接判这一轮失败、后退 9 格再冲——
            // 对着监守者那种能连着打的敌人，她会在"起矛 → 被打断 → 后退"里循环，看着很笨。
            // 这里当场重新架矛接着打，只有连续几次都架不起来才收手。
            if (SpearCoreCompat.claimCharge(maid)) {
                this.chargeTicks = 0;
                this.pressedTicks = 0;
                this.windowForced = false;
                this.chargeStartHp = target.getHealth();
            } else if (++this.reclaimFails > 3) {
                this.endCharge(maid, target, distSq);
                return;
            }
        } else {
            this.reclaimFails = 0;
        }
        this.probe(maid, target, distSq);
        // 【R1279】伤害窗口按她的基础手长（7 格）开：进手长就把窗口点着，一路续到
        // 矛自己的判定距离。**走位链路一个字没动**——还是到矛自己的距离才压上去，
        // 所以不会因为"提前压上"而变弱（反馈："改完反而弱了很多"）。
        double inner = SpearCoreCompat.reach(maid.getMainHandItem());
        if (!this.windowForced) {
            if (distSq <= MaidReach.BASE * MaidReach.BASE
                    && SpearCoreCompat.openDamageWindow(maid)) {
                this.windowForced = true;
            }
        } else if (distSq > inner * inner) {
            SpearCoreCompat.openDamageWindow(maid);
        }
        boolean inRange = distSq <= inner * inner || this.chargeTicks >= HOLD_TICKS;
        if (!inRange) {
            this.chase(maid, target);
            return;
        }
        // R2015：内置替代长矛没有 长矛核心 的 onUseTick 伤害，进入矛长后由内置结算补一记。
        if (SpearCoreCompat.isFallbackSpear(maid.getMainHandItem()) && distSq <= inner * inner) {
            MaidFlightCombatBehavior.spearPathHit(level, maid, target);
            this.applyFireAspect(maid, target);
            MaidCombatTacticsBehavior.noteSpearHit(maid);
            this.guardTicks = GUARD_TICKS;
            this.endCharge(maid, target, distSq);
            return;
        }
        if (distSq < 2.0D && ++this.pressedTicks > PRESSED_MAX_TICKS) {
            this.endCharge(maid, target, distSq);
            return;
        }
        // 【R1289】贴身还在往外走 = 这一冲已经穿过身位：收矛进后撤段。
        // 不这么办，下一拍移动控制的目标点落在她背后，身体每拍对拧 180°，就是乱转。
        if (distSq < 2.56D) {
            Vec3 mv = maid.getDeltaMovement();
            double ax = target.getX() - maid.getX();
            double az = target.getZ() - maid.getZ();
            if (mv.x * ax + mv.z * az < 0.0D) {
                this.endCharge(maid, target, distSq);
                return;
            }
        }
        this.ram(maid, target);
    }

    private void endCharge(EntityMaid maid, LivingEntity target, double distSq) {
        SpearCoreCompat.stopCharge(maid);
        this.phase = 2;
        this.fleeTicks = 0;
        this.pressedTicks = 0;
        this.reclaimFails = 0;
        this.windowForced = false;
    }

    private boolean valid(EntityMaid maid) {
        if (!SpearCoreCompat.isSpear(maid.getMainHandItem())) {
            return false;
        }
        Optional<LivingEntity> found = maid.getBrain().getMemory(MemoryModuleType.ATTACK_TARGET);
        return found.isPresent() && found.get().isAlive()
                && maid.distanceToSqr(found.get()) <= (engaged(maid) ? LEASH_ACTIVE_SQR : LEASH_SQR);
    }

    /** 【R1284】这只女仆是不是刚后跳过（跨实例的同一把锁）。 */
    private static boolean recentlyHopped(EntityMaid maid, long now) {
        if (maid == null) {
            return false;
        }
        Long last = LAST_HOP.get(maid.getUUID());
        return last != null && now - last < HOP_LOCK_TICKS;
    }

    /**
     * 追击：**看得见就直冲**（移动控制朝目标，每拍刷新，不走寻路）。
     * <p>【R1290】以前远距离追击走寻路、每 6 拍重铺一次：长路径上 A* 的首段来回换边，
     * 身体跟着左右拧——反馈就是"向敌人冲锋的时候完全是在乱转"。看得见的目标根本不需要
     * 寻路，直线压上去即可；只有隔墙/被挡住或直冲推不动（卡了 10 拍）才退回寻路。
     */
    private void chase(EntityMaid maid, LivingEntity target) {
        long now = maid.level().getGameTime();
        Vec3 v = maid.getDeltaMovement();
        // 【R1291】骑乘时她是乘客：移动控制推不动她（鞍位每拍覆写位置），只有"寻路终点"
        // 会被 RideBindManager 转给坐骑 —— 所以这一档一律走寻路。
        boolean straight = !maid.isPassenger() && maid.hasLineOfSight(target) && now >= this.navUntil;
        if (straight) {
            if (v.x * v.x + v.z * v.z < 0.0025D) {
                if (++this.stuckTicks > 10) {
                    // 直冲推不动（栅栏/台阶卡住）：接下来 40 拍照旧寻路，绕过去再回来直冲
                    this.navUntil = now + 40L;
                    this.stuckTicks = 0;
                    straight = false;
                }
            } else {
                this.stuckTicks = 0;
            }
        }
        if (straight) {
            maid.getNavigation().stop();
            double dx = target.getX() - maid.getX();
            double dz = target.getZ() - maid.getZ();
            double len = Math.sqrt(dx * dx + dz * dz);
            if (len < 0.1D) {
                return; // 贴在一起了：交给 ram / 阶段机处理，别在这里除零
            }
            // 落点永远在目标**前方** 1~6 格（不是目标本身）：女仆移动控制 只有精确到
            // 2.5e-7 才算到达，落点放在身上她会绕着它转圈；放在前方她就一直朝那边冲。
            double lead = Math.min(6.0D, Math.max(1.0D, len - 1.0D));
            double tx = target.getX() + dx / len * lead;
            double tz = target.getZ() + dz / len * lead;
            maid.getMoveControl().setWantedPosition(tx, maid.getY(), tz, (double) SPEAR_SPEED_MULT);
            this.chaseX = target.getX();
            this.chaseZ = target.getZ();
            this.chaseTick = now;
            return;
        }
        double dx = target.getX() - this.chaseX;
        double dz = target.getZ() - this.chaseZ;
        if (now - this.chaseTick < CHASE_REFRESH_TICKS && dx * dx + dz * dz <= 4.0D) {
            return;
        }
        this.chaseX = target.getX();
        this.chaseZ = target.getZ();
        this.chaseTick = now;
        maid.getNavigation().moveTo(this.chaseX, maid.getY(), this.chaseZ, (double) SPEAR_SPEED_MULT);
    }

    /** 冲刺：移动控制把目标点放在敌人身后 1.5 格，每一拍都有速度（伤害吃相对速度）。 */
    private void ram(EntityMaid maid, LivingEntity target) {
        if (maid.isPassenger()) {
            // 【R1291】骑乘：冲锋改成"让坐骑朝她目标的前方走"，见 chase 的导航档
            this.chase(maid, target);
            return;
        }
        // 【R1268】长矛核心的「突进」(长矛外模:lunge) 是直接 push 一下；我们每 tick 都设移动控制
        // 会把那股推力当场抹平，看起来就像突进没生效。她已经带着明显速度时这一拍就别插手。
        Vec3 v = maid.getDeltaMovement();
        if (Math.sqrt(v.x * v.x + v.z * v.z) > 0.5D) {
            return;
        }
        // 【R1277】冲刺这一段的位移只归移动控制：阶段 0 留下的导航路径如果还在跑，
        // 它每拍会按路径再改一次移动控制 —— 两套控制打架，表现就是抽搐、乱晃。
        maid.getNavigation().stop();
        double dx = target.getX() - maid.getX();
        double dz = target.getZ() - maid.getZ();
        double len = Math.max(0.01D, Math.sqrt(dx * dx + dz * dz));
        // 【R1289】前导点只在还隔着 3 格以上时用：近了还指 1.5 格"身后"，一旦冲过
        // 身位，目标点就落到她自己背后——移动控制每拍把她 180° 拧回来，看着就是原地乱转。
        double lead = len > 3.0D ? RAM_LEAD : 0.0D;
        double tx = target.getX() + dx / len * lead;
        double tz = target.getZ() + dz / len * lead;
        maid.getMoveControl().setWantedPosition(tx, maid.getY(), tz, RAM_SPEED);
    }

    /**
     * 【R1268】女仆版火焰附加。
     * <p>长矛外模 的命中连带效果走 {@code stack.hurtEnemy(target, player)}，而那一句只在
     * {@code attacker instanceof Player} 里调用 —— 女仆拿长矛时锋利/击退有效、火焰附加没有。
     * 这里在"确认戳中（目标掉血）"的那一拍按附魔等级补点燃：每级 4 秒。
     */
    private void applyFireAspect(EntityMaid maid, LivingEntity target) {
        try {
            int level = net.minecraft.world.item.enchantment.EnchantmentHelper.getItemEnchantmentLevel(
                    maid.level().registryAccess()
                            .registryOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT)
                            .getHolderOrThrow(net.minecraft.world.item.enchantment.Enchantments.FIRE_ASPECT),
                    maid.getMainHandItem());
            if (level > 0 && !target.isOnFire()) {
                target.setRemainingFireTicks(level * 4 * 20);
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidSpearUseBehavior", ignored);
        }
    }

    /** 每 20 tick 一行：架矛没伤害时靠它定位（蓄到第几 tick、有没有强行开窗、目标掉没掉血）。 */
    private void probe(EntityMaid maid, LivingEntity target, double distSq) {
        if (--this.probeCd > 0) {
            return;
        }
        this.probeCd = 20;
        LOGGER.info("spear-probe: charge={} forced={} dist={} used={} hp={}",
                this.chargeTicks, this.windowForced, String.format("%.1f", Math.sqrt(distSq)),
                SpearCoreCompat.useTicks(maid), String.format("%.1f", target.getHealth()));
    }


        /**
     * 后撤段：**与远程战术同款的"背离自弹"** —— 每拍沿"她→目标"的反方向续推，走直线。
     * <p>先试过 A* 寻路到"背离 9 格"的随机落点：随机落点 + 绕障碍，轨迹是散的反倒撤不出去；
     * 每拍重算更是走两步停一下。自弹方向只有一条（背离目标），推力与衰减窗口与远程风筝
     * 共用 {@link com.maidsmart.combat.MaidInterdictionPush#burstAway} 那一份实现。
     */
    private void tickRetreat(ServerLevel level, EntityMaid maid, LivingEntity target, double distSq) {
        double dist = Math.sqrt(distSq);
        long now = maid.level().getGameTime();
        if (recentlyHopped(maid, now)) {
            // 【R1287】刚蹬出去、还在飞行段：举盾、不导航、也**不切回接近**——切回去
            // 导航当场把她朝敌人拽回来，一跳只落两三格（反馈："只跳个两三格"）。
            com.maidsmart.combat.MaidCombatTacticsBehavior.noteSpearRetreat(maid);
            maid.getNavigation().stop();
            if (!maid.onGround() && this.fleeTicks < RETREAT_MAX_TICKS) {
                this.fleeTicks++;
                return;
            }
            this.phase = 0;
            return;
        }
        if (dist >= RETREAT_DIST - 0.5D && this.guardTicks > 0) {
            // 【R1275】退到位了先站住：盾抬起来这几秒就是"攻击完补一记持盾"的窗口
            this.guardTicks--;
            com.maidsmart.combat.MaidInterdictionPush.dropWindow(maid);
            maid.getNavigation().stop();
            return;
        }
        if (++this.fleeTicks > RETREAT_MAX_TICKS || dist >= RETREAT_DIST - 0.5D) {
            this.phase = 0;
            this.guardTicks = 0;
            return;
        }
        // 【R1277】拉开距离这一段全程举盾（有盾才有意义）
        com.maidsmart.combat.MaidCombatTacticsBehavior.noteSpearRetreat(maid);
        maid.getNavigation().stop(); // 后撤这一段不走寻路，位移由下面的后跳给
        // 【R1278/R1282】后撤 = 朝背离方向"蹬一次"：贴地滑步拉不开身位，
        // 而连蹬好几次会把她蹬到天上（反馈："向后连续跳好几次，跳得起飞"）。
        // 蹬完立刻回阶段 0（不站定），40 拍内不再起第二跳。
        if (LAST_HOP.size() > 256) {
            LAST_HOP.clear();
        }
        LAST_HOP.put(maid.getUUID(), now);
        double dx = maid.getX() - target.getX();
        double dz = maid.getZ() - target.getZ();
        double len = Math.max(0.01D, Math.sqrt(dx * dx + dz * dz));
        maid.setDeltaMovement(new Vec3(dx / len * HOP_H, HOP_V, dz / len * HOP_H));
        maid.hasImpulse = true;
    }
}
