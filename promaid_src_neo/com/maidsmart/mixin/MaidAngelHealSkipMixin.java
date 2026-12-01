package com.maidsmart.mixin;

import com.github.tartaricacid.touhoulittlemaid.entity.ai.brain.task.MaidHealSelfTask;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.maidsmart.angel.EntityBulletAngel;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * R1346：枪弹天使不使用 女仆框架 的「受伤自己找吃的」（NeoForge 镜像）。
 *
 * <p>女仆框架 的 {@code MaidHealSelfTask.start} 会把**整叠**食物从背包搬进手里，
 * 而 {@code DefaultMaidHealSelfMeal.onMaidEat} 只加血、不扣物品；任务结束时
 * {@code backCurrentHandItemStack} 再把整叠塞回背包，塞不下就掉在地上。
 * 她背包里常备 30 个附魔金苹果、又每 20 拍补货，于是「打她一顿 → 满地苹果」。
 *
 * <p>天使本来就有 promaid 的自保补给（{@code SelfPreservationBehavior} 一次只取 1 个），
 * 所以这里对她直接跳过 女仆框架 的这条任务；普通女仆完全不受影响。
 */
@Mixin(value = MaidHealSelfTask.class, remap = false)
public abstract class MaidAngelHealSkipMixin {

    @Inject(method = "start(Lnet/minecraft/server/level/ServerLevel;"
            + "Lcom/github/tartaricacid/touhoulittlemaid/entity/passive/EntityMaid;J)V",
            at = @At("HEAD"), cancellable = true, remap = false)
    private void promaid$skipForAngel(ServerLevel level, EntityMaid maid, long gameTime,
                                      CallbackInfo ci) {
        if (maid instanceof EntityBulletAngel) {
            ci.cancel();
        }
    }
}
