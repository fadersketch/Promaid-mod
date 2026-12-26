package com.maidsmart.mixin;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.maidsmart.angel.AngelRules;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * R2015：Forge 1.20.1 没有 NeoForge 的 ArmorHurtEvent，这里在会真正扣护甲耐久的
 * 两个 {@code hurtArmor} 实现（玩家与女仆框架女仆）入口直接取消。天使来源跳过，
 * 其余来源保持原样；护甲减伤仍在 {@code LivingEntity.m_21161_} 继续计算。
 *
 * <p>不用 {@code @Redirect}：原版方法禁止 Redirect（冲突护栏），@Inject 不会抢走
 * 别的模组对同一条调用的改写。盾牌耐久不在 {@code hurtArmor} 里，不受影响。
 */
@Mixin({Player.class, EntityMaid.class})
public abstract class AngelArmorDurabilityMixin {

    @Inject(method = "m_6472_(Lnet/minecraft/world/damagesource/DamageSource;F)V",
            at = @At("HEAD"), cancellable = true)
    private void promaid$spareAngelArmorDurability(DamageSource source, float amount,
                                                   CallbackInfo ci) {
        if (AngelRules.sparesArmorDurability(source)) {
            ci.cancel();
        }
    }
}
