package com.maidsmart.combat;

import com.github.tartaricacid.touhoulittlemaid.api.task.IAttackTask;
import com.github.tartaricacid.touhoulittlemaid.api.task.IMaidTask;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.maidsmart.angel.EntityBulletAngel;
import net.minecraft.world.entity.LivingEntity;

/**
 * R1365：任务侧「这个目标能不能打」的统一判据。
 *
 * <p>女仆框架 的 {@code 攻击任务接口.canAttack} 把 {@code Player} 一律排除（保护主人与玩家），
 * 而枪弹天使的挑战模式里**挑战者本人**就是合法目标。自定义伤害链路（激流旋转、
 * TNT 投掷、重锤范围、空袭近战）以前各自直接调 {@code atk.canAttack}，于是这些
 * 玩法对玩家永远不结算——玩家站着不动也打不出伤害。
 *
 * <p>统一走这里之后：普通女仆一字不差（玩家仍然打不到），只有天使的挑战者会放行。
 */
public final class MaidTargetRules {

    private MaidTargetRules() {
    }

    public static boolean canAttack(EntityMaid maid, LivingEntity target) {
        if (maid == null || target == null) {
            return false;
        }
        // R1620：天使的目标判据必须整体接管——旧版判 false 后还会落回任务自己的 canAttack，
        // 魔女/友军又被任务放回来（投弹、TNT、龙卷齐射都从这里拿目标）。
        if (maid instanceof EntityBulletAngel angel) {
            return angel.canAttack(target);
        }
        IMaidTask task = maid.getTask();
        return !(task instanceof IAttackTask attackTask) || attackTask.canAttack(maid, target);
    }
}
