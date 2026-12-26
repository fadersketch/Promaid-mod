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
 * R2091：阿瓦契尔按天使开枪口径渲染，屏蔽 TaCZ 内置 AWP 抛壳模型，
 * 避免枪身替换后仍从旧枪模节点抛出弹壳。仅客户端加载；TACZ 缺失时 @Pseudo 跳过。
 */
@Pseudo
@Mixin(targets = "com.tacz.guns.client.model.functional.ShellRender",
        priority = 500, remap = false)
public abstract class AvachielTaczShellMixin {

    @Inject(method = "render(Lcom/mojang/blaze3d/vertex/PoseStack;"
            + "Lcom/mojang/blaze3d/vertex/VertexConsumer;"
            + "Lnet/minecraft/world/item/ItemDisplayContext;II"
            + "Lnet/minecraft/client/renderer/MultiBufferSource;)V",
            at = @At("HEAD"), cancellable = true, require = 0, remap = false)
    private void promaid$avachielHideTaczShell(PoseStack poseStack, VertexConsumer consumer,
                                              ItemDisplayContext ctx, int light, int overlay,
                                              MultiBufferSource buffers, CallbackInfo ci) {
        if (AvachielPlayerGunClient.isRenderingAvachielGun()) {
            ci.cancel();
        }
    }
}
