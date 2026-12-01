package com.maidsmart.mixin;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.maidsmart.combat.MaidFlightKit;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 飞行作战——滑翔时套用女仆的**游泳动画**（= 展翅姿态）。
 * 【为什么必须 mixin 这里】① {@code 女仆基类} 覆写了 {@code isVisuallySwimming()} 为
 * {@code return this.isSwimming()}，**丢了"FALL_FLYING pose 也算"的分支** → 光靠滑翔 pose 不出游泳动画；
 * ② {@code MaidSwimManager.updateSwimming()} 每 tick 在服务端清掉游泳位，不能靠 {@code setSwimming} 硬置。
 * 故在 {@code isVisuallySwimming}（SRG {@code m_6067_}）的 HEAD 按"是否滑翔"直接返回；【不动 pose】
 * {@code setPose(SWIMMING)} 会把判定箱缩到 0.6×0.6，副作用太大。
 * 【判据 = "飞行任务**或**正在滑翔"】早先多问"是不是飞行任务"，而**飞行跟随的女仆并不是飞行任务** → 她滑翔时
 * 模型仍是走路姿态。扫过整个 女仆框架 的 2344 个类，引用该方法的只有 3 个（动画选择谓词 / 游泳动画本体 /
 * {@code 女仆基类} 自己的覆写）——**全是客户端动画**，无一玩法判定读它，故放宽只影响渲染；判据取同步的滑翔位。
 * 【姿态三层同口径】判据进一步改成 {@code isFlightVisual(maid) && !onGround()}——与展翅、前倾**逐字一致**：
 * 空袭里滑翔位是**闪的**（收翅猛击/激流突进/落地都 {@code setGliding(false)}），旧口径下那几拍游泳姿态一掉、
 * 身体回正而翅膀照旧张着、前倾照旧转 = "半立着又被硬掰了俯角"的破碎姿势；三层同进同退后，一轮空袭从起跳到
 * 收手都是俯卧+展翅+前倾，落地立刻全收。本树 SRG {@code m_6067_}/{@code m_21255_}；neo 树官方名。
 */
@Mixin(EntityMaid.class)
public abstract class MaidSwimGlideMixin {

    @Inject(method = "m_6067_()Z", at = @At("HEAD"), cancellable = true)
    private void promaid$glideUsesSwimPose(CallbackInfoReturnable<Boolean> cir) {
        EntityMaid maid = (EntityMaid) (Object) this;
        // 六百一十一：只看"在不在飞"，不再要求"是飞行任务"——原因见类注释
        // 早期内部八百一十一：判据取 isFlightVisual && !onGround，与展翅、前倾同口径。
        // 早期内部八百一十二 / R1181：默认顶游泳位；「滑翔时用鞘翅动画」只在模型真做过
        // elytra_fly 时接管，否则退回游泳动作。判据统一收在 MaidGlideAnimSupport——
        // YSM 皮肤走的是同一个判据的另一个出口（MaidSwimFlagMixin），两处不许各写一份。
        if (com.maidsmart.flight.MaidGlideAnimSupport.glideAsSwim(maid)) {
            cir.setReturnValue(true);
        }
    }
}
