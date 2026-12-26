package com.maidsmart.mixin;

import com.maidsmart.client.AvachielPlayerGunClient;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * R2078：标记当前正在渲染的 TaCZ 枪械是否为 avachiel:avachiel（NeoForge 1.21.1 镜像）。
 *
 * <p>同时挂 1.1.8 的 6 参数 render 与 1.2.0 的 11 参数完整 render；1.2.0 的短重载
 * 最终都会落到 11 参数方法，线程内深度计允许重载嵌套。TACZ 缺失时 {@link Pseudo}
 * 跳过。
 */
@Pseudo
@Mixin(targets = "com.tacz.guns.client.model.BedrockGunModel", priority = 500, remap = false)
public abstract class AvachielTaczGunMixin {

    @Inject(method = "render(Lcom/mojang/blaze3d/vertex/PoseStack;"
            + "Lnet/minecraft/world/item/ItemStack;"
            + "Lnet/minecraft/world/item/ItemDisplayContext;"
            + "Lnet/minecraft/client/renderer/RenderType;II)V",
            at = @At("HEAD"), require = 0, remap = false)
    private void promaid$avachielEnterGun6(PoseStack poseStack, ItemStack itemStack,
                                           ItemDisplayContext ctx, RenderType renderType,
                                           int light, int overlay, CallbackInfo ci) {
        AvachielPlayerGunClient.enterGunModel(itemStack);
    }

    @Inject(method = "render(Lcom/mojang/blaze3d/vertex/PoseStack;"
            + "Lnet/minecraft/world/item/ItemStack;"
            + "Lnet/minecraft/world/item/ItemDisplayContext;"
            + "Lnet/minecraft/client/renderer/RenderType;II)V",
            at = @At("RETURN"), require = 0, remap = false)
    private void promaid$avachielExitGun6(PoseStack poseStack, ItemStack itemStack,
                                          ItemDisplayContext ctx, RenderType renderType,
                                          int light, int overlay, CallbackInfo ci) {
        AvachielPlayerGunClient.exitGunModel();
    }

    @Inject(method = "render(Lcom/mojang/blaze3d/vertex/PoseStack;"
            + "Lnet/minecraft/world/item/ItemStack;"
            + "Lnet/minecraft/world/item/ItemDisplayContext;"
            + "Lnet/minecraft/client/renderer/RenderType;IIFFFF"
            + "Lnet/minecraft/client/renderer/MultiBufferSource;)V",
            at = @At("HEAD"), require = 0, remap = false)
    private void promaid$avachielEnterGun11(PoseStack poseStack, ItemStack itemStack,
                                            ItemDisplayContext ctx, RenderType renderType,
                                            int light, int overlay, float red, float green,
                                            float blue, float alpha, MultiBufferSource buffers,
                                            CallbackInfo ci) {
        AvachielPlayerGunClient.enterGunModel(itemStack);
    }

    @Inject(method = "render(Lcom/mojang/blaze3d/vertex/PoseStack;"
            + "Lnet/minecraft/world/item/ItemStack;"
            + "Lnet/minecraft/world/item/ItemDisplayContext;"
            + "Lnet/minecraft/client/renderer/RenderType;IIFFFF"
            + "Lnet/minecraft/client/renderer/MultiBufferSource;)V",
            at = @At("RETURN"), require = 0, remap = false)
    private void promaid$avachielExitGun11(PoseStack poseStack, ItemStack itemStack,
                                           ItemDisplayContext ctx, RenderType renderType,
                                           int light, int overlay, float red, float green,
                                           float blue, float alpha, MultiBufferSource buffers,
                                           CallbackInfo ci) {
        AvachielPlayerGunClient.exitGunModel();
    }
}
