package com.maidsmart.mixin;

import com.maidsmart.client.AngelSpearAnimations;
import com.maidsmart.combat.AngelSpearItem;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** R2052：专武长矛命中反馈与挥臂时长。 */
@Mixin(value = LivingEntity.class)
public abstract class AngelSpearLivingEntityClientMixin {

    @Inject(method = "handleEntityEvent", at = @At("HEAD"))
    private void promaid$triggerSpearHitFeedback(byte eventId, CallbackInfo ci) {
        if (eventId == 2) {
            AngelSpearAnimations.triggerHitFeedback();
        }
    }

    @Inject(method = "getCurrentSwingDuration", at = @At("HEAD"), cancellable = true, require = 0)
    private void promaid$spearSwingDuration(CallbackInfoReturnable<Integer> cir) {
        LivingEntity self = (LivingEntity) (Object) this;
        if (self.getMainHandItem().getItem() instanceof AngelSpearItem) {
            cir.setReturnValue(Math.max(1, Math.round(AngelSpearItem.ATTACK_DURATION * 20.0F)));
        }
    }
}
