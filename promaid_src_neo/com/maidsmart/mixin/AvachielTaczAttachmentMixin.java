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
 * R2083：阿瓦契尔运行时已用 Promaid 霜翼网格替换整枪（网格自带瞄具），
 * TaCZ 的瞄具配件模型仍会在 BedrockGunModel.render 里提前绘制，造成第一人称
 * 与霜翼网格重合。这里在阿瓦契尔渲染窗口内取消 BedrockAttachmentModel 的可视
 * 绘制；开镜视角与倍率由数据路径提供，不依赖这次模型绘制。
 */
@Pseudo
@Mixin(targets = "com.tacz.guns.client.model.BedrockAttachmentModel",
        priority = 500, remap = false)
public abstract class AvachielTaczAttachmentMixin {

    @Inject(method = "render(Lnet/minecraft/world/item/ItemStack;"
            + "Lnet/minecraft/world/item/ItemStack;"
            + "Lcom/mojang/blaze3d/vertex/PoseStack;"
            + "Lnet/minecraft/world/item/ItemDisplayContext;"
            + "Lnet/minecraft/client/renderer/RenderType;IIF"
            + "Lnet/minecraft/client/renderer/MultiBufferSource;)V",
            at = @At("HEAD"), cancellable = true, require = 0, remap = false)
    private void promaid$avachielHideAttachment(ItemStack attachmentItem,
                                                ItemStack currentGunItem,
                                                PoseStack matrixStack,
                                                ItemDisplayContext ctx,
                                                RenderType renderType,
                                                int light, int overlay, float alpha,
                                                MultiBufferSource buffers,
                                                CallbackInfo ci) {
        if (AvachielPlayerGunClient.isRenderingAvachielGun()
                && !AvachielPlayerGunClient.isScoping(ctx)) {
            ci.cancel();
        }
    }
}
