package com.maidsmart.mixin;

import com.maidsmart.client.AvachielPlayerGunClient;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.item.ItemDisplayContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * R2091：阿瓦契尔已由 Promaid 霜翼开枪特效接管，屏蔽 TaCZ 旧枪口焰，
 * 避免两套开火特效叠加导致与天使开枪不一致。仅客户端加载；TACZ 缺失时 @Pseudo 跳过。
 */
@Pseudo
@Mixin(targets = "com.tacz.guns.client.model.functional.MuzzleFlashRender",
        priority = 500, remap = false)
public abstract class AvachielTaczMuzzleFlashMixin {

    @Inject(method = "render(Lcom/mojang/blaze3d/vertex/PoseStack;"
            + "Lcom/mojang/blaze3d/vertex/VertexConsumer;"
            + "Lnet/minecraft/world/item/ItemDisplayContext;II"
            + "Lnet/minecraft/client/renderer/MultiBufferSource;)V",
            at = @At("HEAD"), cancellable = true, require = 0, remap = false)
    private void promaid$avachielHideTaczFlash(PoseStack poseStack, VertexConsumer consumer,
                                              ItemDisplayContext ctx, int light, int overlay,
                                              MultiBufferSource buffers, CallbackInfo ci) {
        if (AvachielPlayerGunClient.isRenderingAvachielGun()) {
            ci.cancel();
        }
    }
}
