package com.maidsmart.mixin;

import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.goal.RandomLookAroundGoal;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 「本模组的女仆骑着的时候，别让坐骑自己左顾右盼」。
 * <p>玩家骑马时原版不会出现"马头自己乱转"，靠的是 {@code hasControllingPassenger()} 为真——
 * 而 {@code AbstractHorse.getControllingPassenger()} 只认第一乘客是 {@code Player}，
 * 女仆当乘客时它恒为 {@code null}（与 {@link RandomStrollGoalRiddenMixin} 同一个事实）。
 * 于是坐骑的 {@code RandomLookAroundGoal}（马/驴/骆驼的 goal 表里都有）照常跑，
 * 每几秒随机挑一个方向转头 —— 坐骑看起来就是"马头在乱动"。
 * <p>判据与闲逛那条完全同源：{@link com.maidsmart.combat.MaidRideKit#isDriven}，
 * 模组仆从坐骑（无鞍可骑仆从）排除；不满足则原版行为一个字节不动。
 */
@Mixin(RandomLookAroundGoal.class)
public abstract class RandomLookAroundGoalRiddenMixin {

    /** RandomLookAroundGoal 持有的那只怪（1.20.1 SRG 名） */
    @Shadow
    @Final
    private Mob f_25715_;

    @Inject(method = "m_8036_", at = @At("HEAD"), cancellable = true)
    private void promaid$noLookAroundWhileMaidDriven(CallbackInfoReturnable<Boolean> cir) {
        if (!com.maidsmart.config.MaidSmartConfig.MISC_DRIVEN_NO_STROLL.get()) {
            return;
        }
        try {
            if (com.maidsmart.combat.MaidRideKit.isNoSaddleRideable(this.f_25715_)) {
                return;
            }
            if (com.maidsmart.combat.MaidRideKit.isDriven(this.f_25715_)) {
                cir.setReturnValue(false);
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("RandomLookAroundGoalRiddenMixin", ignored);
        }
    }
}
