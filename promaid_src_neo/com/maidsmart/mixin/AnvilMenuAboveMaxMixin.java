package com.maidsmart.mixin;

import com.maidsmart.combat.AngelAnvilContext;
import com.maidsmart.combat.AngelWeaponEnchants;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * R2063：专武通过铁砧 + 附魔书叠加超过原版上限的等级时，取消 createResult 里的
 * getMaxLevel 钳制，让锋利 VI、力量 VI、火焰附加 III 等更高等级可以正常打上。
 * 不在原版 AnvilMenu 上使用 @Redirect，改为设置上下文由 EnchantmentAboveMaxMixin 放行。
 */
@Mixin(AnvilMenu.class)
public abstract class AnvilMenuAboveMaxMixin {

    @Inject(method = "createResult", at = @At("HEAD"))
    private void promaid$detectAngelWeapon(CallbackInfo ci) {
        AnvilMenu menu = (AnvilMenu) (Object) this;
        ItemStack first = menu.getSlot(0).getItem();
        ItemStack second = menu.getSlot(1).getItem();
        AngelAnvilContext.begin(AngelWeaponEnchants.isAngelWeapon(first)
                || AngelWeaponEnchants.isAngelWeapon(second));
    }

    @Inject(method = "createResult", at = @At("RETURN"))
    private void promaid$clearAboveMax(CallbackInfo ci) {
        AngelAnvilContext.end();
    }
}
