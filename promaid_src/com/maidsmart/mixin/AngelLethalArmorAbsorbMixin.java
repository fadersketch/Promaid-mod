package com.maidsmart.mixin;

import com.maidsmart.angel.AngelLethalArmorGuard;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = LivingEntity.class, priority = 500)
public abstract class AngelLethalArmorAbsorbMixin {
    @Shadow
    protected abstract void m_6472_(DamageSource source, float amount);

    @Inject(method = "m_21161_", at = @At("HEAD"), cancellable = true)
    private void promaid$bypassLethalArmor(DamageSource source, float amount,
            CallbackInfoReturnable<Float> cir) {
        if (AngelLethalArmorGuard.shouldBypassArmor(source)) {
            if (!source.m_269533_(net.minecraft.tags.DamageTypeTags.f_268490_)
                    && !com.maidsmart.angel.AngelRules.sparesArmorDurability(source)) {
                this.m_6472_(source, amount);
            }
            cir.setReturnValue(amount);
        }
    }
}
