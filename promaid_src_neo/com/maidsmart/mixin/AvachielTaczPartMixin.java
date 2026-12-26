package com.maidsmart.mixin;

import com.maidsmart.client.AvachielPlayerGunClient;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * R2078：替换阿瓦契尔枪身期间抑制 TaCZ Bedrock 方块编译，并在 gun_pos 骨骼
 * 变换完成时绘制 Promaid 网格（NeoForge 1.21.1 镜像）。
 *
 * <p>仅在 {@link AvachielPlayerGunClient} 的枪身渲染窗口内生效；瞄具配件模型在
 * 进入 {@code BedrockModel.render} 之前已画完，不受影响。手部 / 枪口 / 抛壳等
 * 功能节点不属于方块编译，照常绘制。TACZ 缺失时 {@link Pseudo} 跳过。
 */
@Pseudo
@Mixin(targets = "com.tacz.guns.client.model.bedrock.BedrockPart", priority = 500, remap = false)
public abstract class AvachielTaczPartMixin {

    @Shadow
    @Final
    public String name;

    @Inject(method = "compile(Lcom/mojang/blaze3d/vertex/PoseStack$Pose;"
            + "Lcom/mojang/blaze3d/vertex/VertexConsumer;IIFFFF)V",
            at = @At("HEAD"), cancellable = true, require = 0, remap = false)
    private void promaid$avachielHideVanillaCubes(PoseStack.Pose pose, VertexConsumer consumer,
                                                  int light, int overlay, float red, float green,
                                                  float blue, float alpha, CallbackInfo ci) {
        if (AvachielPlayerGunClient.hideVanillaGunCubes()) {
            ci.cancel();
        }
    }

    @Inject(method = "translateAndRotateAndScale(Lcom/mojang/blaze3d/vertex/PoseStack;)V",
            at = @At("RETURN"), require = 0, remap = false)
    private void promaid$avachielDrawGunBody(PoseStack poseStack, CallbackInfo ci) {
        if ("gun_pos".equals(this.name) && AvachielPlayerGunClient.hideVanillaGunCubes()) {
            AvachielPlayerGunClient.drawGunBody(poseStack);
        }
    }
}
