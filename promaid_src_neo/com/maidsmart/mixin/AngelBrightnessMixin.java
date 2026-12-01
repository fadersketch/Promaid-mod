package com.maidsmart.mixin;

import com.maidsmart.angel.EntityBulletAngel;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * R1482：天使自身始终按满亮渲染——夜间/洞穴里皮肤不再变暗。
 * R1694：切磋里的风灵也用同一套满亮口径——模型自己发亮，不是描边。
 * 只改渲染用的 packed light（getPackedLightCoords 的返回值），不改世界光照、
 * 不铺光源方块；其余实体和方块完全不受影响。
 */
@Mixin(EntityRenderer.class)
public abstract class AngelBrightnessMixin {

    @Inject(method = "getPackedLightCoords", at = @At("HEAD"), cancellable = true)
    private void promaid$angelFullbright(Entity entity, float partialTick,
            CallbackInfoReturnable<Integer> cir) {
        if (entity instanceof EntityBulletAngel
                || entity instanceof com.maidsmart.angel.AngelRegistry.WindSpirit) {
            cir.setReturnValue(0xF000F0);
        }
    }
}

/**
 * R1512：娃娃外模 的「果冻动画」——娃娃 10 格内的任何 Mob 都会被客户端
 * {@code DollRenderer.applyAnimation} 压成上下弹跳的果冻。枪弹天使不该参与这套表演：
 * 渲染前直接取消这一条，只对她生效，普通生物与玩家照旧。
 *
 * <p>软目标：娃娃外模 不在时 {@code @Pseudo} + {@code require = 0} 静默跳过。
 * {@code animateEntity} 是静态方法，回调必须同为 static（否则 APPLY 阶段直接崩）。
 * 与 {@link AngelBrightnessMixin} 同文件，避免为一个小补丁新增源文件。
 */
@Pseudo
@Mixin(targets = "com.friendswine.client.FriendsWineClient", priority = 4000, remap = false)
abstract class FriendswineJellyMixin {

    @Inject(method = "animateEntity", at = @At("HEAD"), cancellable = true,
            require = 0, remap = false)
    private static void promaid$skipJelly(net.minecraft.world.entity.LivingEntity entity,
                                          float partialTick,
                                          com.mojang.blaze3d.vertex.PoseStack poseStack,
                                          CallbackInfo ci) {
        // R1520：只在 1~9 段压掉果冻动画；0 段照旧吃朋友的酒（弹跳/晃动）
        if (entity instanceof EntityBulletAngel angel && angel.getPhase().combat()) {
            ci.cancel();
        }
    }
}
