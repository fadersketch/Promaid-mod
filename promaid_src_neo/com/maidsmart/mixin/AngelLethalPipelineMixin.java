package com.maidsmart.mixin;

import com.maidsmart.angel.AngelLethalArmorGuard;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "heckerpowered.lethal.mixin.impl.DamagePipelineImpl", remap = false)
public abstract class AngelLethalPipelineMixin {
    @Inject(method = "hurtPlayer", at = @At("HEAD"), require = 0)
    private static void promaid$enterLethalArmorBypass(LivingEntity entity, DamageSource source,
            float amount, @Coerce Object original, CallbackInfoReturnable<Boolean> cir) {
        AngelLethalArmorGuard.enter(entity, source);
    }

    @Inject(method = "hurtPlayer", at = @At("RETURN"), require = 0)
    private static void promaid$exitLethalArmorBypass(CallbackInfoReturnable<Boolean> cir) {
        AngelLethalArmorGuard.exit();
    }
}
