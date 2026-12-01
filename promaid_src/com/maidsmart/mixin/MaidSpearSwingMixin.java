package com.maidsmart.mixin;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.maidsmart.combat.SpearAirRaidBehavior;
import com.maidsmart.combat.SpearAttackBehavior;
import com.maidsmart.combat.SpearCoreCompat;
import com.maidsmart.tool.PromaidLog;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 【R1219】长矛蓄力/冲锋期间不播平A挥臂。
 *
 * <p>1.20.1 的 {@code LivingEntity} 只有一参 {@code swing(InteractionHand)}（二参重载是
 * 1.21 才有的），所以这里整条吞掉——长矛的命中动作由 长矛外模 自己的使用动画承担，
 * 平A那一记挥砍本来就要被 {@link SpearAttackBehavior} 作废。
 *
 * <p>只对女仆生效：其它生物照旧走原版。日志按 20 tick 节流，带调用来源，
 * 方便确认还有没有别的链路在摆臂（"拿着长矛跳劈"的取证口）。
 */
@Mixin(LivingEntity.class)
public abstract class MaidSpearSwingMixin {

    @Unique
    private long promaid$lastSwingLog = -1000L;

    @Inject(method = "m_6674_", at = @At("HEAD"), cancellable = true)
    private void promaid$noSwingWhileSpearCharging(InteractionHand hand, CallbackInfo ci) {
        if (!((Object) this instanceof EntityMaid maid) || !promaid$suppress(maid)) {
            return;
        }
        promaid$log(maid);
        ci.cancel();
    }

    private static boolean promaid$suppress(EntityMaid maid) {
        try {
            // R1459：主手不是矛/激流三叉戟就一律放行——长矛链路的状态若因中断没清，不能把
            // 重锤阶段的挥臂也一起按掉（实机表现就是「拿着重锤定住」）。
            if (!SpearCoreCompat.isSpear(maid.m_21205_())
                    && !com.maidsmart.combat.MaidFlightKit.isRiptide(maid.m_21205_())) {
                return false;
            }
            // 【R1294/R1295】骑乘坐骑持矛：原版挥臂只会让上半身乱摆，举矛姿态由 use 那一层负责
            // （不限定任务——「攻击」任务骑马持矛同样不该甩胳膊）
            if (maid.m_20159_()) {
                return true;
            }
            return SpearCoreCompat.isChargingForAnimation(maid)
                    || SpearAttackBehavior.suppressesMelee(maid)
                    || SpearAirRaidBehavior.isActive(maid)
                    || com.maidsmart.combat.MaidTridentSpinBehavior.silencesPlainMelee(maid);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("MaidSpearSwingMixin", ignored);
            return false;
        }
    }

    /** 每 20 tick 最多一条：记录调用来源与当前状态，定位其余手臂动作。 */
    @Unique
    private void promaid$log(EntityMaid maid) {
        try {
            long now = maid.m_9236_().m_46467_();
            if (now - this.promaid$lastSwingLog < 20L) {
                return;
            }
            this.promaid$lastSwingLog = now;
            PromaidLog.log("挥臂诊断", PromaidLog.nameOf(maid) + " swing 拦截"
                    + "｜using=" + maid.m_6117_()
                    + "｜来源=" + promaid$caller());
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("MaidSpearSwingMixin", ignored);
        }
    }

    @Unique
    private static String promaid$caller() {
        try {
            return StackWalker.getInstance().walk(frames -> frames
                    .filter(f -> !f.getClassName().startsWith("com.maidsmart.mixin."))
                    .filter(f -> !f.getClassName().startsWith("java.lang.StackWalker"))
                    .findFirst()
                    .map(f -> f.getClassName() + "#" + f.getMethodName())
                    .orElse("?"));
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("MaidSpearSwingMixin", ignored);
            return "?";
        }
    }
}
