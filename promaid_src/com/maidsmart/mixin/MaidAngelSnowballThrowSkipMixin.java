package com.maidsmart.mixin;

import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidSnowballTargetTask;
import com.maidsmart.angel.EntityBulletAngel;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * R1438：真正会「拿雪球 + 一直挥臂」的是 {@link MaidSnowballTargetTask}，不是
 * {@code MaidStartSnowballAttacking}（后者只负责选目标）。
 *
 * <p>只要她的攻击目标栏位里有人，女仆框架 的这个任务就会往她空着的手里塞一个雪球
 * （{@code setItemInHand} + {@code pickUpSnowball} 动画），之后每 tick 挥手扔雪球。
 * 她作为 {@code 女仆基类} 子类同样会被安排这张任务，于是战斗/待机时偶尔就"搓雪球"。
 *
 * <p>这里把她的开始条件直接否掉——普通女仆照常打雪仗。
 *
 * <p>【1.20.1 Forge 版】运行时是 SRG 名，{@code Behavior.checkExtraStartConditions}
 * 对应 {@code m_6114_}；参数是 {@code 女仆基类}。
 */
@Mixin(value = MaidSnowballTargetTask.class, remap = false)
public abstract class MaidAngelSnowballThrowSkipMixin {

    @Inject(method = "m_6114_(Lnet/minecraft/server/level/ServerLevel;"
            + "Lnet/minecraft/world/entity/LivingEntity;)Z",
            at = @At("HEAD"), cancellable = true, remap = false)
    private void promaid$skipThrowForAngel(ServerLevel level, LivingEntity maid,
                                           CallbackInfoReturnable<Boolean> cir) {
        if (maid instanceof EntityBulletAngel) {
            cir.setReturnValue(false);
        }
    }
}
