package com.maidsmart.mixin;

import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidStartSnowballAttacking;
import com.maidsmart.angel.EntityBulletAngel;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * R1408：枪弹天使**不参加** 女仆框架 的"打雪仗"。
 *
 * <p>她本身是 {@code 女仆基类} 的子类，女仆框架 会把 {@code MaidStartSnowballAttacking} 一起
 * 装进她的脑行为表：站在雪地上、任务空闲、附近有玩家/女仆时，她也会开始搓雪球。
 * 表现上就是"天使有时会触发女仆拿雪球的事件"，而雪球一旦误中她（或她扔出去打了别人）
 * 又会被当成开战信号，最后演变成她追杀一只正在打雪仗的女仆。
 *
 * <p>这里只拦"她自己当投手"这一半；"雪球误中她"那一半在
 * {@code EntityBulletAngel#hurt} 的零伤害投掷物闸门里。普通女仆完全不受影响。
 *
 * <p>【1.21.1 NeoForge 版】运行时是官方名，{@code Behavior} 的
 * {@code checkExtraStartConditions} 不需要 SRG 映射；Forge 树对应的文件用的是
 * {@code m_6114_}。
 */
@Mixin(value = MaidStartSnowballAttacking.class, remap = false)
public abstract class MaidAngelSnowballSkipMixin {

    @Inject(method = "checkExtraStartConditions(Lnet/minecraft/server/level/ServerLevel;"
            + "Lnet/minecraft/world/entity/LivingEntity;)Z",
            at = @At("HEAD"), cancellable = true, remap = false)
    private void promaid$skipForAngel(ServerLevel level, LivingEntity maid,
                                      CallbackInfoReturnable<Boolean> cir) {
        if (maid instanceof EntityBulletAngel) {
            cir.setReturnValue(false);
        }
    }
}
