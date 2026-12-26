package com.maidsmart.flight;

import com.github.tartaricacid.touhoulittlemaid.api.entity.IMaid;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.maidsmart.combat.MaidFlightKit;
import com.maidsmart.combat.SpearCoreCompat;
import com.maidsmart.config.MaidSmartConfig;
import net.minecraft.world.phys.Vec3;

import java.util.Collections;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 【R1212】战斗动作动画：模型包里的 {@code chongci}（持矛冲锋）与 {@code fuchong}（鞘翅俯冲）。
 *
 * <p>【为什么需要】动画是死数据：女仆框架 的状态表（death / sleep / swim / … / walk / idle 共 20 档）
 * 里没有这两档，模型包做了也永远不会被播——上一版滑翔只能套游泳，就是这个原因。这里照
 * {@code fly} / {@code elytra_fly} 的老路注册两个同名状态，模型包不用改一行。
 *
 * <p>【判据只用客户端看得到的东西】滑翔位（共享 flag 7）、俯仰角、竖直速度、主手物品、
 * 乘客与坐姿、任务类型。空袭链路的 CIRCLE / SWOOP / POST 是服务端状态表，客户端读不到——
 * 用「低头 + 下坠」近似俯冲，不为它单开一套同步通道。
 *
 * <p>【失败安全】每条状态都先问「这个模型真有这条动画吗」：没有就恒 false，照旧播
 * swim / 走路。否则 女仆框架 取不到动画会让模型掉回绑定姿势（elytra_fly 那次实机现场）。
 */
public final class MaidCombatAnimState {

    /** 模型包里的俯冲动画名（与 YSM 玩家侧同名） */
    public static final String ANIM_DIVE = "fuchong";

    /** 模型包里的持矛冲锋动画名 */
    public static final String ANIM_CHARGE = "chongci";

    /** 【R1300】骑乘专用的上半身持矛姿势（随 jar 分发，从 chongci 里剥掉腿得到的） */
    public static final String ANIM_CHARGE_RIDE = "chongci_ride";

    /** 俯冲判定：俯角超过这个值（度）。平飞接近 0，俯冲通常 40~70 */
    private static final float DIVE_PITCH = 18.0f;

    /** 俯冲判定：竖直速度低于这个值（格/tick） */
    private static final double DIVE_FALL = -0.05;

    /** 冲锋判定：水平速度不低于这个值（格/tick）；走路约 0.1 */
    private static final double CHARGE_SPEED = 0.08;

    /** 【R1262】空袭档在空中判冲锋用的总速度（飞起来本来就比走路快） */
    private static final double AIR_CHARGE_SPEED = 0.12;

    private MaidCombatAnimState() {
    }

    /** 此刻算不算俯冲（只看身体姿态，不看模型有没有动画、不看配置）。 */
    public static boolean isDiving(EntityMaid maid) {
        try {
            if (maid == null || !MaidFlightKit.isGliding(maid)) {
                return false;
            }
            if (maid.onGround() || maid.isPassenger()) {
                return false;
            }
            if (maid.getXRot() < DIVE_PITCH) {
                return false;
            }
            return maid.getDeltaMovement().y < DIVE_FALL;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidCombatAnimState", ignored);
            return false;
        }
    }

    /** 模型自己的俯冲动画此刻是否真的在播（配置 + 姿态 + 模型有这条动画）。 */
    public static boolean diveAnimActive(EntityMaid maid) {
        try {
            if (maid == null || !MaidSmartConfig.MISC_DIVE_ANIM.get() || !isDiving(maid)) {
                return false;
            }
            if (!MaidGlideAnimSupport.hasAnimation(maid, ANIM_DIVE)) {
                // 【R1219】姿态对了却播不了 = 模型没这条动画；留一条能照着改的日志
                MaidGlideAnimSupport.noteMissingCombatAnim(maid, ANIM_DIVE);
                return false;
            }
            return true;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidCombatAnimState", ignored);
            return false;
        }
    }

    /** 女仆框架 每 tick 问一次：她该播 fuchong 吗。 */
    public static boolean shouldPlayDive(IMaid maid) {
        return maid != null && maid.asEntity() instanceof EntityMaid m && diveAnimActive(m);
    }

    /** 女仆框架 每 tick 问一次：她该播 chongci 吗（战斗任务 + 主手持矛 + 在地上跑动）。 */
    public static boolean shouldPlayCharge(IMaid maid) {
        return chargeAnimActive(maid);
    }

    /**
     * 【R1220】chongci 此刻是否该独占动作：判据全成立 + 模型真有这条动画。
     *
     * <p>动画控制器闸（use / hold_mainhand / swing）也问这一个口——女仆框架 的控制器是
     * **后注册者覆盖先注册者**，而 use/hold 排在 main 后面；不让位的话，蓄力期间手臂
     * 会被 {@code use_mainhand:spear} 的举矛姿态盖掉，chongci 只剩身体和腿。
     */
    public static boolean chargeAnimActive(IMaid maid) {
        try {
            if (maid == null || !(maid.asEntity() instanceof EntityMaid m) || !chargeConditions(m)) {
                return false;
            }
            if (!MaidGlideAnimSupport.hasAnimation(m, ANIM_CHARGE)) {
                // 【R1219】判据都成立却播不了 = 模型没这条动画；留一条能照着改的日志
                MaidGlideAnimSupport.noteMissingCombatAnim(m, ANIM_CHARGE);
                return false;
            }
            return true;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidCombatAnimState", ignored);
            return false;
        }
    }


    /**
     * 【R1300】骑乘持矛的上半身姿势能不能播：原版与模型包**都没有**长矛动作（chongci 是我们自己
     * 注入的），所以骑乘时既不能指望 {@code use_mainhand:spear}，也不能让位了事——那会露出
     * 走/跑的手臂。这里改用我们自己的 {@code chongci_ride}（只有 UpBody/头/双臂，腿留给鞍位）。
     */
    public static boolean chargeRideActive(EntityMaid m) {
        try {
            if (m == null || !MaidSmartConfig.MISC_SPEAR_CHARGE_ANIM.get()) {
                return false;
            }
            if (!m.level().isClientSide()) {
                return false;
            }
            if (!m.isPassenger() || !SpearCoreCompat.isSpear(m.getMainHandItem())) {
                return false;
            }
            if (!MaidGlideAnimSupport.hasAnimation(m, ANIM_CHARGE_RIDE)) {
                MaidGlideAnimSupport.noteMissingCombatAnim(m, ANIM_CHARGE_RIDE);
                return false;
            }
            return true;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidCombatAnimState", ignored);
            return false;
        }
    }

    /**
     * 【R1267】只问"该不该播冲锋"这条判据本身，**不碰模型动画表**。
     * <p>{@code glideAsSwim} 是每帧、每实体都会被问一次的（{@code isVisuallySwimming}），
     * 而 {@link #chargeAnimActive} 会去查 GeckoLib 动画表、模型没这条动画时还会尝试注入骨架
     * ——那份开销不能放在每帧路径上（空袭飞行时就是每帧都在走）。
     */
    public static boolean chargePoseRequested(EntityMaid m) {
        try {
            return m != null && chargeConditions(m);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidCombatAnimState", ignored);
            return false;
        }
    }

    /** 冲锋判据里除"模型有没有这条动画"之外的全部条件（主判据与诊断共用一份）。 */
    private static boolean chargeConditions(EntityMaid m) {
        if (!MaidSmartConfig.MISC_SPEAR_CHARGE_ANIM.get()) {
            return false;
        }
        if (!m.level().isClientSide()) {
            return false;
        }
        // 【R1260】chongci 只在「长矛战斗」任务与空袭链路播；「攻击」任务持矛 = 原版，不干涉
        boolean airRaid = com.maidsmart.combat.SpearAirRaidBehavior.isActive(m)
                || com.maidsmart.combat.MaidFlightKit.isFlightTask(m);
        // 【R1603】近战空袭长矛：空中全程用专门姿势——不查速度、不让位俯冲/滑翔，
        // 平地持矛/举矛/挥矛那一套其他姿势一律不调用；落地才回到原有地面口径。
        // 【R1625】命中后 enterPost 解除幻翼态、空中惯性冲锋/下落的整段窗口也继续锁——
        // 旧版只在幻翼态里锁，命中之后空中被 女仆框架 的跑步姿势顶上来（实机复现）。
        if (airRaid && !m.onGround() && !m.isPassenger() && !m.isMaidInSittingPose()
                && !m.isInWater()
                && (SpearCoreCompat.isSpear(m.getMainHandItem())
                    || com.maidsmart.combat.MaidFlightKit.isRiptide(m.getMainHandItem()))) {
            return true;
        }
        if (diveAnimActive(m)) {
            return false;
        }
        // 【R1262/R1612】空袭档空中只有滑翔（幻翼态）或激流突进放行（空袭长矛 / 激流三叉戟
        // 那一套）；幻翼态解除后的下落不再播冲锋——这个姿势的前提是落地
        if (!m.onGround() && (!airRaid || !(MaidFlightKit.isGliding(m)
                || com.maidsmart.combat.MaidFlightKit.isRiptide(m.getMainHandItem())))) {
            return false;
        }
        // 【R1274】这里绝不能调 isSwimming()——它被 MaidGlideAnimSupport 的 mixin 劫持，
        // 而那条劫持又会回到 chargePoseRequested → 无限递归（StackOverflow 崩客户端）。
        // 用 isInWater()：语义等价（真在水里），且没有任何本模组注入。
        if (m.isPassenger() || m.isMaidInSittingPose() || m.isInWater()) {
            return false;
        }
        if (MaidFlightKit.isGliding(m) && !airRaid) {
            return false;
        }
        if (!com.maidsmart.combat.MaidSpearTask.isSpearTask(m) && !airRaid) {
            return false;
        }
        // 长矛核心的矛；空袭档里把「激流三叉戟」当第二种矛（与它自己的旋转突进同一件东西）
        boolean spearLike = SpearCoreCompat.isSpear(m.getMainHandItem())
                || (airRaid && MaidFlightKit.isRiptide(m.getMainHandItem()));
        if (!spearLike) {
            return false;
        }
        Vec3 v = m.getDeltaMovement();
        double horizontal = Math.sqrt(v.x * v.x + v.z * v.z);
        if (!m.onGround()) {
            double total = Math.sqrt(horizontal * horizontal + v.y * v.y);
            return total >= AIR_CHARGE_SPEED;
        }
        return horizontal >= CHARGE_SPEED;
    }
    /** 【R1612】幻翼态解除后的空中下落窗：空袭档、主手矛/激流、还没落地——地面口径的
     *  长矛姿势（平地持矛/举矛/挥矛）前提是落地，落地前由 R1220 三层让位一并拦下。 */
    public static boolean airSpearFallActive(EntityMaid m) {
        try {
            if (m == null || !MaidSmartConfig.MISC_SPEAR_CHARGE_ANIM.get()
                    || !m.level().isClientSide()) {
                return false;
            }
            if (m.onGround() || m.isPassenger() || m.isMaidInSittingPose() || m.isInWater()) {
                return false;
            }
            boolean airRaid = com.maidsmart.combat.SpearAirRaidBehavior.isActive(m)
                    || MaidFlightKit.isFlightTask(m);
            if (!airRaid || MaidFlightKit.isGliding(m)) {
                return false;
            }
            return SpearCoreCompat.isSpear(m.getMainHandItem())
                    || MaidFlightKit.isRiptide(m.getMainHandItem());
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidCombatAnimState", ignored);
            return false;
        }
    }

    /** 【R1213】YSM 渲染的女仆在俯冲这一拍要不要让出游泳位。
     *
     * <p>YSM 硬编码了一份 女仆框架 女仆动画状态表（elytra_fly / swim_stand / gomoku 都在它 jar 里），
     * 不读我们注册的新状态——fuchong 到不了它。能做的是俯冲时别把 isVisuallySwimming 顶成
     * true，让 YSM 按自己的规则选 elytra_fly。
     *
     * <p>模型在 女仆框架 动画表里说明是本模组自己渲染，走 diveAnimActive 那条，不在这里让位。
     */
    public static boolean ysmDiveYield(EntityMaid maid) {
        try {
            if (maid == null || !MaidSmartConfig.MISC_DIVE_ANIM.get() || !isDiving(maid)) {
                return false;
            }
            if (MaidGlideAnimSupport.inTlmAnimationTable(maid)) {
                return false;
            }
            if (!net.neoforged.fml.ModList.get().isLoaded("yes_steve_model")) {
                return false;
            }
            noteYsmYield(maid.getModelId());
            return true;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidCombatAnimState", ignored);
            return false;
        }
    }

    private static final Set<String> YSM_LOGGED =
            Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());

    private static void noteYsmYield(String modelId) {
        if (modelId != null && YSM_LOGGED.add(modelId)) {
            com.maidsmart.tool.PromaidLog.log("战斗动画",
                    "模型 " + modelId + " 由 YSM 渲染（不在 TLM 动画表里）→ 俯冲时让位，"
                            + "播 YSM 自己的 elytra_fly；fuchong/chongci 两条新状态对这套渲染无效");
        }
    }


    /** R2056：winefox 系列 / 枪弹天使皮肤在远程空袭飞行时使用 Boss 7 段射箭姿势。 */
    public static final String ANIM_FLIGHT_BOW_DRAW = "flight_bow_draw";
    public static final String ANIM_FLIGHT_BOW_FIRE = "flight_bow_fire";

    private static final java.util.Map<Integer, Long> FLIGHT_BOW_SHOT_UNTIL =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Map<Integer, Boolean> FLIGHT_BOW_SWING_SEEN =
            new java.util.concurrent.ConcurrentHashMap<>();

    public static boolean flightBowModel(EntityMaid maid) {
        try {
            if (maid == null) {
                return false;
            }
            String id = maid.getModelId();
            if (id == null || id.isEmpty()) {
                return false;
            }
            String lower = id.toLowerCase(java.util.Locale.ROOT);
            return lower.equals("maid_smart:bullet_angel_maid")
                    || lower.contains("winefox");
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("MaidCombatAnimState", ignored);
            return false;
        }
    }

    /** 只判姿态/装备/模型，不查 GeckoAnim 表——供 glideAsSwim 每帧路径用。 */
    public static boolean flightBowPoseRequested(EntityMaid m) {
        try {
            if (m == null || !m.level().isClientSide()) {
                return false;
            }
            if (!MaidFlightKit.isRangedTask(m) || !MaidFlightKit.isGliding(m)) {
                return false;
            }
            if (m.onGround() || m.isPassenger() || m.isMaidInSittingPose()) {
                return false;
            }
            net.minecraft.world.item.ItemStack stack = m.getMainHandItem();
            if (!(stack.getItem() instanceof net.minecraft.world.item.BowItem)) {
                return false;
            }
            return flightBowModel(m);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("MaidCombatAnimState", ignored);
            return false;
        }
    }

    /** 飞行射箭姿势真的能播（模型有 draw/fire 两条动画，缺则让位回普通滑翔）。 */
    public static boolean flightBowPoseActive(EntityMaid m) {
        try {
            if (!flightBowPoseRequested(m)) {
                return false;
            }
            return MaidGlideAnimSupport.hasAnimation(m, ANIM_FLIGHT_BOW_DRAW)
                    && MaidGlideAnimSupport.hasAnimation(m, ANIM_FLIGHT_BOW_FIRE);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("MaidCombatAnimState", ignored);
            return false;
        }
    }

    private static boolean flightBowShotActive(EntityMaid m, boolean swinging) {
        try {
            int id = m.getId();
            long now = m.level().getGameTime();
            boolean prev = Boolean.TRUE.equals(FLIGHT_BOW_SWING_SEEN.get(id));
            if (swinging && !prev) {
                FLIGHT_BOW_SHOT_UNTIL.put(id, now + 19L);
            }
            if (swinging) {
                FLIGHT_BOW_SWING_SEEN.put(id, Boolean.TRUE);
            } else {
                FLIGHT_BOW_SWING_SEEN.remove(id);
            }
            Long until = FLIGHT_BOW_SHOT_UNTIL.get(id);
            if (until == null) {
                return false;
            }
            if (now > until) {
                FLIGHT_BOW_SHOT_UNTIL.remove(id);
                return false;
            }
            return true;
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("MaidCombatAnimState", ignored);
            return false;
        }
    }

    public static boolean shouldPlayFlightBowFire(IMaid maid) {
        try {
            if (!(maid != null && maid.asEntity() instanceof EntityMaid m)
                    || !flightBowPoseActive(m)) {
                return false;
            }
            net.minecraft.world.item.ItemStack stack = m.getMainHandItem();
            if (com.maidsmart.combat.MaidFlightRangedTask.isMachineGunBow(m, stack)) {
                return false; // 机枪箭与 Boss 7 相同：保持拉弓姿势，不播单发后坐
            }
            if (!MaidGlideAnimSupport.hasAnimation(m, ANIM_FLIGHT_BOW_FIRE)) {
                return false;
            }
            return flightBowShotActive(m, m.swinging);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("MaidCombatAnimState", ignored);
            return false;
        }
    }

    public static boolean shouldPlayFlightBowDraw(IMaid maid) {
        try {
            if (!(maid != null && maid.asEntity() instanceof EntityMaid m)
                    || !flightBowPoseActive(m)) {
                return false;
            }
            return MaidGlideAnimSupport.hasAnimation(m, ANIM_FLIGHT_BOW_DRAW);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("MaidCombatAnimState", ignored);
            return false;
        }
    }

}
