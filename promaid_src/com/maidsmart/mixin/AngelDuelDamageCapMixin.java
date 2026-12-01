package com.maidsmart.mixin;

import com.maidsmart.angel.AngelRules;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * R1478：把切磋强度限伤放到 LivingEntity.hurt 的入口，赶在无敌帧差分与 lastHurt 写入之前。
 * 只由 AngelRules 判断“天使打玩家/玩家阵营”；其它伤害原样返回。
 */
@Mixin(value = LivingEntity.class, priority = 500)
public abstract class AngelDuelDamageCapMixin {

    @ModifyVariable(method = "m_6469_", at = @At("HEAD"), argsOnly = true, index = 2)
    private float promaid$capDuelDamage(float amount, DamageSource source) {
        return AngelRules.capDuelIncomingDamage((LivingEntity) (Object) this, source, amount);
    }
}
