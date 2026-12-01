package com.maidsmart.mixin;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 【R1179】保守式索敌：挡在 {@code Mob#setTarget} 的入口。
 *
 * <p>攻击类任务（{@code 攻击任务接口}）在开关打开时只接受"正在打她/主人"的目标，
 * 其余一律丢掉——女仆框架 的索敌行为下一拍还会再扫，但每次都会被这里挡回去，等于
 * "不会主动攻击敌对生物"，而不是"清一次又立刻锁回来"的抖动。
 *
 * <p>目标类用 {@link Mob} 而不是 {@link 女仆基类}：{@code m_6710_}（1.21.1 为
 * {@code setTarget}）声明在 {@code Mob} 上，女仆没有覆写；挂在女仆类上会因为
 * "找不到方法"在加载期直接崩。判定里再卡 {@code instanceof 女仆基类}，
 * 其他生物一次指针比较就返回。
 */
@Mixin(Mob.class)
public abstract class MaidConservativeTargetMixin {

    @Inject(method = "m_6710_(Lnet/minecraft/world/entity/LivingEntity;)V",
            at = @At("HEAD"), cancellable = true)
    private void promaid$conservativeTargeting(LivingEntity target, CallbackInfo ci) {
        Object self = this;
        if (self instanceof EntityMaid maid
                && !com.maidsmart.combat.ConservativeTargeting.allows(maid, target)) {
            ci.cancel();
        }
    }
}
