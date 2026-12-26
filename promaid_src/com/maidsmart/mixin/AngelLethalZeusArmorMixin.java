package com.maidsmart.mixin;

import com.maidsmart.angel.AngelLethalArmorGuard;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "heckerpowered.lethal.gameplay.common.item.armor.zeus.ZeusArmor$Companion", remap = false)
public abstract class AngelLethalZeusArmorMixin {
    @Inject(method = "hasFullSet$heckerpowered_lethal_common", at = @At("HEAD"),
            cancellable = true, require = 0)
    private void promaid$ignoreFullSetForAngel(CallbackInfoReturnable<Boolean> cir) {
        if (AngelLethalArmorGuard.isSuppressing()) {
            cir.setReturnValue(false);
        }
    }
}
