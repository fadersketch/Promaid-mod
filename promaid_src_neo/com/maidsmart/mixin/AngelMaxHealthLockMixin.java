package com.maidsmart.mixin;

import com.maidsmart.angel.EntityBulletAngel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.Attributes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * R2035：固定天使最大生命值——血量与属性查询都在入口返回本模组配置值，
 * 外部修改器/事件改不动；每拍再由实体逻辑清理 MAX_HEALTH 修改器。
 */
@Mixin(value = LivingEntity.class, priority = 500)
public abstract class AngelMaxHealthLockMixin {

    @Inject(method = {"getMaxHealth()F", "m_21233_()F"},
            at = @At("HEAD"), cancellable = true, expect = 0, require = 0)
    private void promaid$lockAngelMaxHealth(CallbackInfoReturnable<Float> cir) {
        if ((Object) this instanceof EntityBulletAngel) {
            cir.setReturnValue(EntityBulletAngel.lockedMaxHealth());
        }
    }

    @Inject(method = {
            "getAttributeValue(Lnet/minecraft/world/entity/ai/attributes/Attribute;)D",
            "m_21133_(Lnet/minecraft/world/entity/ai/attributes/Attribute;)D"},
            at = @At("HEAD"), cancellable = true, expect = 0, require = 0)
    private void promaid$lockAngelMaxHealthValue(Attribute attribute,
                                                 CallbackInfoReturnable<Double> cir) {
        if (attribute == Attributes.MAX_HEALTH && (Object) this instanceof EntityBulletAngel) {
            cir.setReturnValue((double) EntityBulletAngel.lockedMaxHealth());
        }
    }

    @Inject(method = {
            "getAttributeBaseValue(Lnet/minecraft/world/entity/ai/attributes/Attribute;)D",
            "m_21172_(Lnet/minecraft/world/entity/ai/attributes/Attribute;)D"},
            at = @At("HEAD"), cancellable = true, expect = 0, require = 0)
    private void promaid$lockAngelMaxHealthBase(Attribute attribute,
                                                CallbackInfoReturnable<Double> cir) {
        if (attribute == Attributes.MAX_HEALTH && (Object) this instanceof EntityBulletAngel) {
            cir.setReturnValue((double) EntityBulletAngel.lockedMaxHealth());
        }
    }
}
