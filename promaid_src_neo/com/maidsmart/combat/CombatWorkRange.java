package com.maidsmart.combat;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;

/**
 * ── 需求原文 ──
 * "还有近战战斗时由于超出工作范围而被传送回来，然后就这么来回循环。感觉可以改成
 *  战斗状态临时扩圈把范围改大些，回到常态再用正常设置的工作范围。"
 */
public final class CombatWorkRange {

    private CombatWorkRange() {
    }

    /**
     * 临时扩圈的目标值（格）。0 = 关闭本功能；默认 15——比默认工作范围（12 格）略大一圈，
     * 够她追出工位接战，又不会被拽进几十格外的乱战（早期内部六百二十三 由 32 调小）。
     */
    public static int expandRadius() {
        try {
            return com.maidsmart.config.MaidSmartConfig.COMBAT_WORK_RANGE.get();
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("CombatWorkRange", ignored);
            return 0;
        }
    }

    /**
     * 圈半径的最终读数（mixin 的出口值）：接战中且配置开启 → 取大者，否则原样。
     * 早期内部九百一十三【接战翻倍】：接战时**传送判定半径直接翻倍**（{@code 常态 × 2}）——
     * 旧口径 {@code max(常态, 15)} 在常态半径 ≥15 时形同没扩，追出去照样被传送回来。
     * **home 模式（{@code hasRestriction}）恒原样（早期内部九百一十四）**：那道圈是死规矩，接战也不扩。
     * 「接管走位」关掉时战斗口径停用：只有本模组自有驱动（自保/空袭/扫帚/自由飞/喂目标）在开她时扩圈。
     * 任何异常 → 原样返回（这个 getter 被 女仆框架 各处高频调用，绝不能抛）。
     */
    public static float radius(EntityMaid maid, float normal) {
        try {
            if (maid == null || expandRadius() <= 0) {
                return normal;
            }
            if (maid.level() == null || maid.level().isClientSide()) {
                return normal; // 客户端：画出来的圈保持玩家设置（见类文档）
            }
            if (maid.hasRestriction() && !(maid instanceof com.maidsmart.angel.EntityBulletAngel)) {
                return normal; // home：圈是最大活动范围，接战也不扩（天使是 Boss，没有"家"这一说）
            }
            boolean combat = inCombat(maid);
            // 【R1398】女仆框架 的 攻击任务.farAway 把这个读数当"目标算不算太远"的阈值：
            // 天使没有 owner、常态半径是 -1（扩圈后只有 15），所以目标一到 ≈15 格就被
            // StopAttackingIfTargetInvalid 清掉——激流还没起手，索敌先没了。能追的单位给
            // 真正的追击半径：天使 192、攻击任务持三叉戟 128（与 AngelTargeting.HOLD /
            // MaidTridentSpinBehavior.HOLD_RANGE 同一口径）。
            if (combat) {
                float chase = chaseRadius(maid);
                if (chase > 0.0f) {
                    return Math.max(normal, chase);
                }
            }
            if (!com.maidsmart.config.MaidSmartConfig.COMBAT_TAKE_OVER_MOVEMENT.get()) {
                // 早期内部九百九十三【接管走位·关】：战斗口径的扩圈停用——只有本模组自有驱动
                //（自保/空袭/扫帚/自由飞/喂目标）在开她时才扩，其余全按常态半径
                return chainDriverActive(maid) ? Math.max(normal * 2f, expandRadius()) : normal;
            }
            return combat ? Math.max(normal * 2f, expandRadius()) : normal;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("CombatWorkRange", ignored);
            return normal;
        }
    }

    /**
     * 【R1398】"追击半径"（格）：女仆框架 的 {@code 攻击任务.farAway} 用它判"目标太远就丢掉"，
     * 而常态读数对天使是 -1、对跟随女仆是工作圈。天使 192、攻击任务持三叉戟 128；
     * 0 = 不适用（沿用旧口径）。home 模式在调用点已经排除。
     */
    private static float chaseRadius(EntityMaid maid) {
        if (maid instanceof com.maidsmart.angel.EntityBulletAngel) {
            return 192.0f;
        }
        if (maid.getMainHandItem().getItem() instanceof net.minecraft.world.item.TridentItem
                && maid.getTask() instanceof com.github.tartaricacid.touhoulittlemaid.api.task.IAttackTask) {
            return 128.0f;
        }
        return 0.0f;
    }

    /**
     * 她"正在接战"吗——决定要不要临时扩圈（任一命中即算）：
     * <ol>
     *   <li><b>脑里有活动目标</b>：{@code ATTACK_TARGET} 记忆在、且目标还活着
     *       （女仆框架 攻击任务与我们的战术/空袭全走这条记忆，是"正在打"最准的信号）；</li>
     *   <li><b>实体层目标</b>：{@code Mob.getTarget()} 非空且活着（女仆框架/原版任务写的那份，
     *       与上面那条互为兜底——两边任一没写全都不影响判定）；</li> <li><b>自保中</b>：自保会话标记在（自保本身就是"在危险里"，此时更不该被圈拽回去）；</li> <li><b>刚交过手</b>：最近 {@value #RECENT_COMBAT_TICKS} tick 内她打过东西或挨过打 （覆盖"目标刚被打死/刚丢掉，人还在圈外"的那几秒——否则最后那一下必然触发传送）。</li> </ol> 全部只读，异常一律按"没在接战"处理（宁可少扩一次圈，也不要凭异常把圈放大）。
     */
    public static boolean inCombat(EntityMaid maid) {
        try {
            var brain = maid.getBrain();
            if (brain != null) {
                net.minecraft.world.entity.LivingEntity t = brain
                        .getMemory(net.minecraft.world.entity.ai.memory.MemoryModuleType.ATTACK_TARGET)
                        .orElse(null);
                if (t != null && t.isAlive()) {
                    return true; // ATTACK_TARGET
                }
            }
            net.minecraft.world.entity.LivingEntity mt = maid.getTarget();
            if (mt != null && mt.isAlive()) {
                return true; // Mob.getTarget
            }
            if (maid.getPersistentData().getBoolean(
                    com.maidsmart.combat.SelfPreservationBehavior.PRESERVE_TAG)) {
                return true; // 自保会话中
            }
            int now = maid.tickCount;
            // 【初生女仆不算"刚交过手"】两个时间戳字段初值是 0，`now - 0 < 100` 在她出生的
            // 头 100 tick 里恒成立——不挡住的话，一只刚召出来（还带着工作圈）的女仆会被
            // 白扩 5 秒圈。加上"时间戳本身要非 0"这一条即可。
            if (now < RECENT_COMBAT_TICKS) {
                return false;
            }
            int lastHurt = maid.getLastHurtByMobTimestamp();   // 最近挨打
            int lastAttack = maid.getLastHurtMobTimestamp();   // 最近打人
            return (lastHurt > 0 && now - lastHurt < RECENT_COMBAT_TICKS)
                    || (lastAttack > 0 && now - lastAttack < RECENT_COMBAT_TICKS);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("CombatWorkRange", ignored);
            return false;
        }
    }

    /** "刚交过手"的窗口（tick）：5 秒——目标丢掉/被打死后还有 5 秒不算"脱离战斗"，
     *  足够她走回圈内（走不回去也该被传送，那是常态半径的职责） */
    private static final int RECENT_COMBAT_TICKS = 100;

    /**
     * 早期内部九百九十一【接敌口径】：她自己**有攻击欲望**吗——脑里的 {@code ATTACK_TARGET}
     * 记忆或实体层 {@code getTarget()}，活着、且不是主人/友军（女仆框架 打雪仗会把主人写进
     * ATTACK_TARGET，那种"目标"不算接敌）。**不含**"最近 5 秒挨打/打人"这类事后窗口与
     * 自保标记——那些是 {@link #inCombat}（扩圈用）的口径，本方法只回答"她此刻在打谁"。
     */
    public static boolean hasAttackDesire(EntityMaid maid) {
        return attackDesireTarget(maid) != null;
    }

    /** 同 {@link #hasAttackDesire}，但把她此刻认的那个敌人一并给出（没有就 null）——
     *  敌袭语音（「有敌人靠近了！离我 X 格」）要用它报距离。 */
    public static net.minecraft.world.entity.LivingEntity attackDesireTarget(EntityMaid maid) {
        try {
            var brain = maid.getBrain();
            if (brain != null) {
                net.minecraft.world.entity.LivingEntity t = brain
                        .getMemory(net.minecraft.world.entity.ai.memory.MemoryModuleType.ATTACK_TARGET)
                        .orElse(null);
                if (t != null && t.isAlive() && !FriendlyFireGuard.isFriendly(maid, t)) {
                    return t;
                }
            }
            net.minecraft.world.entity.LivingEntity mt = maid.getTarget();
            if (mt != null && mt.isAlive() && !FriendlyFireGuard.isFriendly(maid, mt)) {
                return mt;
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("CombatWorkRange", ignored);
        }
        return null;
    }

    /**
     * 早期内部九百九十一【接敌才接管】：本模组的**战斗驱动器**此刻在不在开她（= 走位独占是否正当）：
     * 战术在跑 / 自保在跑 / 喂的目标还在脑里 / 扫帚或空袭在空中 / 仿创造飞行在控。都是「真的在
     * 驱动」的瞬时状态、不含事后窗口——敌人一清、驱动器一停，判据当 tick 变 false，走位立即
     * 交还 女仆框架 原版。「接管走位」关掉时战斗腿（战术）直接不成立（见 MaidWorkTags），本判据
     * 只剩自有内容那几条腿——战斗扩圈也只在它们成立时保留（见 radius）。
     */
    public static boolean chainDriverActive(EntityMaid maid) {
        try {
            return MaidCombatTacticsBehavior.isActive(maid)
                    || maid.getPersistentData().getBoolean(SelfPreservationBehavior.PRESERVE_TAG)
                    || NeutralThreatDriver.drivingFedTarget(maid)
                    || MaidBroomKit.isBroomAirborne(maid)
                    || MaidFlightKit.isFlightAirborne(maid)
                    || com.maidsmart.flight.MaidFreeFlightController.isControlling(maid);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("CombatWorkRange", ignored);
            return false;
        }
    }

    /**
     * 她"算在接战"的**第一条命中的依据**（诊断用：自检/排查"圈怎么变大了"时把这条打进日志）。
     * 返回：{@code ATTACK_TARGET} / {@code getTarget} / {@code 自保中} / {@code 最近挨打} /
     * {@code 最近打人} / {@code 无}。
     */
    public static String combatReason(EntityMaid maid) {
        try {
            var brain = maid.getBrain();
            if (brain != null) {
                net.minecraft.world.entity.LivingEntity t = brain
                        .getMemory(net.minecraft.world.entity.ai.memory.MemoryModuleType.ATTACK_TARGET)
                        .orElse(null);
                if (t != null && t.isAlive()) {
                    return "ATTACK_TARGET";
                }
            }
            net.minecraft.world.entity.LivingEntity mt = maid.getTarget();
            if (mt != null && mt.isAlive()) {
                return "getTarget";
            }
            if (maid.getPersistentData().getBoolean(
                    com.maidsmart.combat.SelfPreservationBehavior.PRESERVE_TAG)) {
                return "自保中";
            }
            int now = maid.tickCount;
            if (now < RECENT_COMBAT_TICKS) {
                return "无";
            }
            int lastHurt = maid.getLastHurtByMobTimestamp();
            if (lastHurt > 0 && now - lastHurt < RECENT_COMBAT_TICKS) {
                return "最近挨打";
            }
            int lastAttack = maid.getLastHurtMobTimestamp();
            if (lastAttack > 0 && now - lastAttack < RECENT_COMBAT_TICKS) {
                return "最近打人";
            }
            return "无";
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("CombatWorkRange", ignored);
            return "?";
        }
    }

    /**
     * 与 {@link #combatReason} 同口径，但把"是谁"一并写出来（滞留探针用）：
     * {@code ATTACK_TARGET:Zombie} / {@code 最近挨打(1.2秒前):Wolf} / {@code 无}。
     * 只报实体类名——显示名要额外过一遍 Component 链，诊断里不需要。
     */
    public static String combatProbeDesc(EntityMaid maid) {
        try {
            var brain = maid.getBrain();
            if (brain != null) {
                net.minecraft.world.entity.LivingEntity t = brain
                        .getMemory(net.minecraft.world.entity.ai.memory.MemoryModuleType.ATTACK_TARGET)
                        .orElse(null);
                if (t != null && t.isAlive()) {
                    return "ATTACK_TARGET:" + t.getClass().getSimpleName();
                }
            }
            net.minecraft.world.entity.LivingEntity mt = maid.getTarget();
            if (mt != null && mt.isAlive()) {
                return "getTarget:" + mt.getClass().getSimpleName();
            }
            if (maid.getPersistentData().getBoolean(
                    com.maidsmart.combat.SelfPreservationBehavior.PRESERVE_TAG)) {
                return "自保中";
            }
            int now = maid.tickCount;
            if (now < RECENT_COMBAT_TICKS) {
                return "无";
            }
            int lastHurt = maid.getLastHurtByMobTimestamp();
            if (lastHurt > 0 && now - lastHurt < RECENT_COMBAT_TICKS) {
                return "最近挨打(" + secs(now - lastHurt) + "秒前):" + nameOf(maid.getLastHurtByMob());
            }
            int lastAttack = maid.getLastHurtMobTimestamp();
            if (lastAttack > 0 && now - lastAttack < RECENT_COMBAT_TICKS) {
                return "最近打人(" + secs(now - lastAttack) + "秒前):" + nameOf(maid.getLastHurtMob());
            }
            return "无";
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("CombatWorkRange", ignored);
            return "?";
        }
    }

    /** 剩余窗口的秒数（一位小数）——诊断串用 */
    private static String secs(int ticks) {
        return String.valueOf(Math.round(ticks / 2.0) / 10.0);
    }

    /** 实体的类名（诊断串用，null 记 "null"；不碰显示名/类型注册表） */
    private static String nameOf(net.minecraft.world.entity.Entity e) {
        return e == null ? "null" : e.getClass().getSimpleName();
    }
}
