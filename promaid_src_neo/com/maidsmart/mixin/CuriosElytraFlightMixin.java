package com.maidsmart.mixin;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.maidsmart.combat.CuriosElytraCompat;
import com.maidsmart.combat.MaidFlightKit;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * R2056：原版 updateFallFlying 每拍只读胸甲槽，Curios 鞘翅插槽里的鞘翅
 * 会让滑翔位（共享标志 7）每拍被清掉，表现为一飞起来就慢慢落下。
 * 这里只读地把女仆胸甲局部变量替换成 Curios 里找到的可用鞘翅，
 * 让原版滑翔闸门与耐久结算照常工作；没有 Curios 鞘翅时保持原栈。
 */
@Mixin(LivingEntity.class)
public abstract class CuriosElytraFlightMixin {

    @ModifyVariable(method = "updateFallFlying", at = @At("STORE"), ordinal = 0)
    private ItemStack promaid$curiosElytraChest(ItemStack original) {
        try {
            if (((Object) this) instanceof EntityMaid maid) {
                if (!MaidFlightKit.isElytraLike(original, maid)) {
                    ItemStack curio = CuriosElytraCompat.findElytra(maid,
                            s -> MaidFlightKit.isElytraLike(s, maid));
                    if (curio != null) {
                        return curio;
                    }
                }
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("CuriosElytraFlightMixin", ignored);
        }
        return original;
    }
}
