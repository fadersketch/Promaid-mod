package com.maidsmart.mixin;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * ── 需求原文 ──
 * "某些整合包，对于无主的女仆会有一些额外的特殊效果。我们这个 mod 不能够阻碍他们。
 * 所以我需要做一个很大的降级处理。对于无主女仆，promaid 所做的一切改动全都不生效，
 */
@Mixin(net.minecraft.world.entity.ai.behavior.Behavior.class)
public abstract class BehaviorOwnerlessGateMixin {

    /** 起手闸：无主女仆 → 本模组的任何行为都不许 start */
    @Inject(method = "tryStart", at = @At("HEAD"), cancellable = true)
    private void maidsmart$gateOwnerlessStart(ServerLevel level, LivingEntity entity, long gameTime,
                                              CallbackInfoReturnable<Boolean> cir) {
        if (!com.maidsmart.tool.MaidScope.promaidBehavior(this)) {
            return;
        }
        if (!(entity instanceof EntityMaid maid) || com.maidsmart.tool.MaidScope.owned(maid)) {
            return;
        }
        com.maidsmart.tool.MaidScope.noteDowngrade(maid);
        cir.setReturnValue(false);
    }

    /** 续跑闸：跑到一半（认领被撤掉等）也要停 */
    @Inject(method = "canStillUse", at = @At("HEAD"), cancellable = true)
    private void maidsmart$gateOwnerlessContinue(ServerLevel level, LivingEntity entity, long gameTime,
                                                 CallbackInfoReturnable<Boolean> cir) {
        if (!com.maidsmart.tool.MaidScope.promaidBehavior(this)) {
            return;
        }
        if (!(entity instanceof EntityMaid maid) || com.maidsmart.tool.MaidScope.owned(maid)) {
            return;
        }
        cir.setReturnValue(false);
    }
}
