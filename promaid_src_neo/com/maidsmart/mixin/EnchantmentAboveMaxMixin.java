package com.maidsmart.mixin;

import com.maidsmart.combat.AngelAnvilContext;
import net.minecraft.world.item.enchantment.Enchantment;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * R2063：专武通过铁砧 + 附魔书叠加超过原版上限的等级时，取消 getMaxLevel 钳制。
 * 不在原版 AnvilMenu 上使用 @Redirect；通过 ThreadLocal 上下文放行。
 */
@Mixin(Enchantment.class)
public abstract class EnchantmentAboveMaxMixin {

    @Inject(method = "getMaxLevel", at = @At("RETURN"), cancellable = true)
    private void promaid$allowAboveMax(CallbackInfoReturnable<Integer> cir) {
        if (AngelAnvilContext.isActive()) {
            cir.setReturnValue(Integer.MAX_VALUE);
        }
    }
}
