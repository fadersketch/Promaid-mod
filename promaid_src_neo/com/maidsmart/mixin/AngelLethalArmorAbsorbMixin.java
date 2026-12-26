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
    protected abstract void hurtArmor(DamageSource source, float amount);

    @Inject(method = "getDamageAfterArmorAbsorb", at = @At("HEAD"), cancellable = true)
    private void promaid$bypassLethalArmor(DamageSource source, float amount,
            CallbackInfoReturnable<Float> cir) {
        if (AngelLethalArmorGuard.shouldBypassArmor(source)) {
            if (!source.is(net.minecraft.tags.DamageTypeTags.BYPASSES_ARMOR)
                    && !com.maidsmart.angel.AngelRules.sparesArmorDurability(source)) {
                this.hurtArmor(source, amount);
            }
            cir.setReturnValue(amount);
        }
    }
}
