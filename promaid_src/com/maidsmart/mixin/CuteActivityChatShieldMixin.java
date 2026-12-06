package com.maidsmart.mixin;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * R1809：可爱互动（maid_cute_activity）的「聊天栏对话」屏蔽。
 *
 * <p>该模组所有聊天台词最终都走 {@code MaidChatMessage.broadcast(EntityMaid, Component, double)}，
 * 用伪装的聊天类型把女仆名字当发送者广播给附近玩家。R1808 只清了头顶气泡与状态表，
 * 聊天栏那一份照旧发出去（玩家截图：{@code <薇尔缇娅, “枪弹天使”> 呜呜呜…}）。
 *
 * <p>这里是唯一的出口：目标是外模自己的类，模组未安装时混入不会应用（{@code @Pseudo}），
 * 因此不形成编译期或运行期硬依赖。只拦坛天使这个实体；普通女仆手动换成天使模型仍照常。
 */
@Pseudo
@Mixin(targets = "cn.autoforged.maid_cute_activity.MaidChatMessage", remap = false)
public abstract class CuteActivityChatShieldMixin {

    @Inject(method = "broadcast(Lcom/github/tartaricacid/touhoulittlemaid/entity/passive/EntityMaid;"
            + "Lnet/minecraft/network/chat/Component;D)V",
            at = @At("HEAD"), cancellable = true, require = 0)
    private static void promaid$blockAngelChat(EntityMaid maid, Component content, double rangeSq,
                                               CallbackInfo ci) {
        try {
            if (maid instanceof com.maidsmart.angel.EntityBulletAngel) {
                ci.cancel();
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("CuteActivityChatShieldMixin", ignored);
        }
    }
}
