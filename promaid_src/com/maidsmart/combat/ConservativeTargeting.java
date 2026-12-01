package com.maidsmart.combat;

import com.github.tartaricacid.touhoulittlemaid.api.task.IAttackTask;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.world.entity.LivingEntity;

/**
 * 【R1179】保守式索敌（配置 {@code combat.conservativeTargeting}，默认关）。
 *
 * <p>玩家口径："开启此功能后女仆处于 攻击任务接口 时只会攻击，不会再主动攻击敌对生物。"
 * 也就是说：攻击类任务不再替玩家主动找怪，只打**已经在打我们**的目标（她或主人被锁定、
 * 或 5 秒内被它打出过正伤害），以及**主人正在打的怪**、**她自己已经锁定的目标**——
 * 护主、自卫、跟打照旧，主动开战不做。
 *
 * <p>落点在 {@link com.maidsmart.mixin.MaidConservativeTargetMixin}：{@code Mob#setTarget}
 * 的入口。所有索敌链（女仆框架 原版任务、模组任务、我们的自动索敌）最终都写到这一个字段，
 * 在这里挡掉等于"谁想给她塞一个非防卫目标都没门"，不需要逐条链路改。
 * <p>只认 {@code 攻击任务接口}：非攻击任务里的护主/自保目标不受影响（那些本来就是防卫）。
 */
public final class ConservativeTargeting {

    /** 最近 5 秒内动过手才算“正在打”（100 tick）。 */
    private static final int RECENT_TICKS = 100;

    private ConservativeTargeting() {
    }

    /** 这个目标允许她锁定吗？ */
    public static boolean allows(EntityMaid maid, LivingEntity target) {
        if (target == null || !active(maid)) {
            return true;
        }
        try {
            if (LiveThreat.attackingUs(maid, target)) {
                return true; // 它正在锁着她/主人，或刚打出过正伤害：反击与护主
            }
            LivingEntity owner = maid.m_269323_();
            if (owner != null && recentlyHit(owner, target)) {
                return true; // 主人 5 秒内打过它：跟着主人打
            }
            if (recentlyHit(maid, target)) {
                return true; // 她自己 5 秒内打过它：不主动换目标
            }
            return maid.m_21188_() == target; // 它刚打过她（原版旧账字段兜底）
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("ConservativeTargeting", ignored);
            return true; // 任何判定异常都放行——宁可多打，不可把她锁死
        }
    }

    /** 这个实体 5 秒内是否打过 target（m_21214_ = 最近打的怪，m_21215_ = 时间戳）。 */
    private static boolean recentlyHit(LivingEntity attacker, LivingEntity target) {
        int stamp = attacker.m_21215_();
        return stamp > 0
                && attacker.f_19797_ - stamp <= RECENT_TICKS
                && attacker.m_21214_() == target;
    }

    /** 开关开着、且她此刻是攻击类任务。 */
    public static boolean active(EntityMaid maid) {
        try {
            return maid != null
                    && com.maidsmart.config.MaidSmartConfig.COMBAT_CONSERVATIVE_TARGETING.get()
                    && maid.getTask() instanceof IAttackTask;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("ConservativeTargeting", ignored);
            return false;
        }
    }
}
