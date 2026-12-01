package com.maidsmart.mixin;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.maidsmart.combat.SpearCoreCompat;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 【R1220】客户端隐藏长矛蓄力期间的"使用物品"手臂姿态（1.20.1 镜像）。
 *
 * <p>女仆框架 的动画控制器在 {@code isUsingItem()} 时播 {@code use_mainhand:spear}，
 * 而控制器是后注册者覆盖先注册者——use 排在 main 后面，于是 chongci 的手臂永远被
 * 举矛姿态盖掉。长矛蓄力本身要求持续 {@code startUsingItem}，这个姿势会跟着整段
 * 冲锋。只在客户端把 {@code isUsingItem} 报成 false（服务端状态不变，伤害照常结算）。
 */
@Mixin(LivingEntity.class)
public abstract class MaidSpearUsePoseMixin {

    @Inject(method = "m_6117_", at = @At("HEAD"), cancellable = true)
    private void promaid$hideSpearUsePose(CallbackInfoReturnable<Boolean> cir) {
        if (!((Object) this instanceof EntityMaid maid) || !maid.m_9236_().m_5776_()) {
            return;
        }
        try {
            // 【R1293】骑乘（乘客）时不藏：鞍位那套只摆下半身，use_mainhand:spear
            // 正好补上"举矛/突刺"的上半身动作——藏掉就只剩坐着不动。
            if (maid.m_20159_()) {
                return;
            }
            ItemStack use = maid.m_21211_();
            if (!use.m_41619_() && SpearCoreCompat.isSpear(use)) {
                cir.setReturnValue(false);
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("MaidSpearUsePoseMixin", ignored);
        }
    }
}
