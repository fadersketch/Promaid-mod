package com.maidsmart.mixin;

import com.maidsmart.angel.AngelForceHealth;
import com.maidsmart.combat.TornadoSuppression;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * R2003：龙卷禁疗的 getHealth 返回值级封锁（Forge 1.20.1 镜像）。
 * <p>在 LivingEntity.getHealth() 返回处夹取被禁疗目标的血量下限，外部脚本改 getHealth
 * 返回值、offset 或直接写同步血量都绕不过；setHealth 入口再拦一次治疗写入。
 */
@Mixin(LivingEntity.class)
public abstract class TornadoSuppressionHealthMixin {

    @Inject(method = {"getHealth()F", "m_21223_()F"},
            at = @At("RETURN"), cancellable = true, expect = 0, require = 0)
    private void promaid$clampSuppressedHealth(CallbackInfoReturnable<Float> cir) {
        LivingEntity entity = (LivingEntity) (Object) this;
        float value = cir.getReturnValue();
        float clamped = TornadoSuppression.clampReportedHealth(entity, value);
        clamped = AngelForceHealth.applyReportedOverride(entity, clamped);
        if (Float.floatToIntBits(clamped) != Float.floatToIntBits(value)) {
            cir.setReturnValue(clamped);
        }
    }

    @Inject(method = {"setHealth(F)V", "m_21153_(F)V"},
            at = @At("HEAD"), cancellable = true, expect = 0, require = 0)
    private void promaid$blockSuppressedHeal(float value, CallbackInfo ci) {
        if (TornadoSuppression.shouldBlockHealWrite((LivingEntity) (Object) this, value)) {
            ci.cancel();
        }
    }
}
