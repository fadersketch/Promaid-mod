package com.maidsmart.mixin;

import com.maidsmart.angel.AngelGuard;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * R1483：复活中的天使不许被写成 NaN / 负数 / 0——同 hatmod 破防的 setHealth 层。
 * 官方名与 SRG 名都写，没命中的静默跳过；正常治疗是正数，照常放行。
 */
@Mixin(LivingEntity.class)
public abstract class AngelSetHealthGuardMixin {

    @Inject(method = {"setHealth(F)V", "m_21153_(F)V"},
            at = @At("HEAD"), cancellable = true, expect = 0, require = 0)
    private void promaid$guardAngelHealth(float value, CallbackInfo ci) {
        com.maidsmart.diag.SyncDiag.onSetHealth((LivingEntity) (Object) this, value);
        if (AngelGuard.blockHealth((LivingEntity) (Object) this, value)) {
            ci.cancel();
        }
    }
}
