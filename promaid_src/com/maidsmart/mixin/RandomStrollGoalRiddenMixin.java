package com.maidsmart.mixin;

import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.goal.RandomStrollGoal;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * "本模组的女仆在骑也别闲逛"。
 */
@Mixin(RandomStrollGoal.class)
public abstract class RandomStrollGoalRiddenMixin {

    /** RandomStrollGoal 持有的那只怪（1.20.1 SRG 名；字段名两版不同，本树见另一份同名类） */
    @Shadow
    @Final
    protected PathfinderMob f_25725_;

    @Inject(method = "m_8036_", at = @At("HEAD"), cancellable = true)
    private void promaid$noStrollWhileMaidDriven(CallbackInfoReturnable<Boolean> cir) {
        if (!com.maidsmart.config.MaidSmartConfig.MISC_DRIVEN_NO_STROLL.get()) {
            return; // 早期内部八百五十九：关 = 回原版（女仆驾驶时坐骑仍会自己溜达）
        }
        try {
            if (com.maidsmart.combat.MaidRideKit.isNoSaddleRideable(this.f_25725_)) {
                return; // 早期内部七百七十：模组仆从坐骑的闲逛归它自己，不拦
            }
            if (com.maidsmart.combat.MaidRideKit.isDriven(this.f_25725_)) {
                cir.setReturnValue(false);
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("RandomStrollGoalRiddenMixin", ignored);
        }
    }
}
