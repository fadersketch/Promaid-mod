package com.maidsmart.mixin;

import com.maidsmart.client.AngelBowGlowClient;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** R2074：记录当前手持物品渲染上下文，让 AngelBowGlowClient 按武器实际渲染矩阵贴合光雾。 */
@Mixin(ItemInHandRenderer.class)
public abstract class AngelWeaponMistHandMixin {

    @Inject(method = "renderItem", at = @At("HEAD"))
    private void promaid$beginWeaponMist(LivingEntity entity, ItemStack stack,
                                         ItemDisplayContext displayContext, boolean leftHand,
                                         PoseStack poseStack, MultiBufferSource buffer, int light,
                                         CallbackInfo ci) {
        AngelBowGlowClient.beginHandRender(entity, stack, leftHand, buffer);
    }

    @Inject(method = "renderItem", at = @At("RETURN"))
    private void promaid$endWeaponMist(LivingEntity entity, ItemStack stack,
                                       ItemDisplayContext displayContext, boolean leftHand,
                                       PoseStack poseStack, MultiBufferSource buffer, int light,
                                       CallbackInfo ci) {
        AngelBowGlowClient.endHandRender();
    }
}
