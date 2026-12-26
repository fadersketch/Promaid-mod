package com.maidsmart.mixin;

import com.maidsmart.client.AvachielPlayerGunClient;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.item.ItemDisplayContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * R2078：在 TaCZ Bedrock 模型渲染前后准备阿瓦契尔枪身替换上下文（NeoForge 1.21.1 镜像）。
 *
 * <p>同时挂 1.1.8 的 9 参数 render 与 1.2.0 的带 MultiBufferSource 10 参数 render；
 * 两条路径都通过 {@link AvachielPlayerGunClient} 的线程内深度计去重，且只对
 * {@code BedrockGunModel} 生效（配件模型 {@code BedrockAttachmentModel} 继承
 * 同一 render，需保持配件与瞄具镜片照常绘制）。TACZ 缺失时 {@link Pseudo} 跳过。
 */
@Pseudo
@Mixin(targets = "com.tacz.guns.client.model.bedrock.BedrockModel", priority = 500, remap = false)
public abstract class AvachielTaczRenderMixin {

    @Inject(method = "render(Lcom/mojang/blaze3d/vertex/PoseStack;"
            + "Lnet/minecraft/world/item/ItemDisplayContext;"
            + "Lnet/minecraft/client/renderer/RenderType;IIFFFF)V",
            at = @At("HEAD"), require = 0, remap = false)
    private void promaid$avachielBeginRender9(PoseStack poseStack, ItemDisplayContext ctx,
                                              RenderType renderType, int light, int overlay,
                                              float red, float green, float blue, float alpha,
                                              CallbackInfo ci) {
        AvachielPlayerGunClient.beginGunRender(this, ctx, light, overlay,
                red, green, blue, alpha, null);
    }

    @Inject(method = "render(Lcom/mojang/blaze3d/vertex/PoseStack;"
            + "Lnet/minecraft/world/item/ItemDisplayContext;"
            + "Lnet/minecraft/client/renderer/RenderType;IIFFFF)V",
            at = @At("RETURN"), require = 0, remap = false)
    private void promaid$avachielEndRender9(PoseStack poseStack, ItemDisplayContext ctx,
                                            RenderType renderType, int light, int overlay,
                                            float red, float green, float blue, float alpha,
                                            CallbackInfo ci) {
        AvachielPlayerGunClient.endGunRender(this);
    }

    @Inject(method = "render(Lcom/mojang/blaze3d/vertex/PoseStack;"
            + "Lnet/minecraft/world/item/ItemDisplayContext;"
            + "Lnet/minecraft/client/renderer/RenderType;IIFFFF"
            + "Lnet/minecraft/client/renderer/MultiBufferSource;)V",
            at = @At("HEAD"), require = 0, remap = false)
    private void promaid$avachielBeginRender10(PoseStack poseStack, ItemDisplayContext ctx,
                                               RenderType renderType, int light, int overlay,
                                               float red, float green, float blue, float alpha,
                                               MultiBufferSource buffers, CallbackInfo ci) {
        AvachielPlayerGunClient.beginGunRender(this, ctx, light, overlay,
                red, green, blue, alpha, buffers);
    }

    @Inject(method = "render(Lcom/mojang/blaze3d/vertex/PoseStack;"
            + "Lnet/minecraft/world/item/ItemDisplayContext;"
            + "Lnet/minecraft/client/renderer/RenderType;IIFFFF"
            + "Lnet/minecraft/client/renderer/MultiBufferSource;)V",
            at = @At("RETURN"), require = 0, remap = false)
    private void promaid$avachielEndRender10(PoseStack poseStack, ItemDisplayContext ctx,
                                             RenderType renderType, int light, int overlay,
                                             float red, float green, float blue, float alpha,
                                             MultiBufferSource buffers, CallbackInfo ci) {
        AvachielPlayerGunClient.endGunRender(this);
    }
}
